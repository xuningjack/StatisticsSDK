package com.jack.statistics.core.storage.logan

import com.jack.statistics.api.StorageConfig
import com.jack.statistics.api.model.TrackEvent
import com.jack.statistics.api.spi.EventStorageEngine
import com.jack.statistics.api.spi.StoredEventBatch
import com.jack.statistics.core.monitor.SdkSelfMonitor
import com.jack.statistics.core.storage.memory.MemoryRingStorageEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 基于美团 Logan 实践的跨平台可配置存储引擎 (LOGAN_MMAP)：
 * 1. 写入直落 mmap 内存映射缓冲页 (头部 LGN1 + validLength + CRC32)，系统内核负责脏页回写；
 * 2. 流式先 Deflate 压缩、后 AES-128 加密分帧封装，磁盘密文存储且体积极小；
 * 3. 启动自动恢复未归档的 mmap 缓冲帧，按天/2MB 分片滚动与游标确认删除；
 * 4. 极端磁盘异常自动无感降级至 MemoryRingStorageEngine 保障业务不中断。
 */
public class LoganMmapStorageEngine(
    private val directoryPath: String,
    private val config: StorageConfig,
    private val clockEpochMs: () -> Long,
    private val selfMonitor: SdkSelfMonitor? = null,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) : EventStorageEngine {

    private val mmapSize = config.mmapBufferSizeBytes.coerceAtLeast(16 * 1024)
    private val flushWatermark = mmapSize / 2
    private val mmapFile = PlatformMmapFile(
        directoryPath = directoryPath,
        mmapFileName = MMAP_BUFFER_FILE,
        mmapSizeBytes = mmapSize
    )

    private var degradedFallback: MemoryRingStorageEngine? = null
    private var initialized: Boolean = false
    private var mmapValidBytes: Int = 0
    private var activeSegmentName: String? = null
    private var segmentSeqCounter: Int = 0
    private var estimatedPendingCount: Int = 0

    private data class CursorState(val segmentName: String, val byteOffset: Int)
    private data class InflightState(
        val batchId: String,
        val nextCursor: CursorState,
        val eventCount: Int
    )

    private var cursor: CursorState? = null
    private var inflight: InflightState? = null
    private var batchSeq: Long = 0L

    override suspend fun initialize() {
        if (initialized) return
        val ok = runCatching { mmapFile.openOrCreate() }.getOrDefault(false)
        if (!ok) {
            activateFallback()
            initialized = true
            return
        }
        // 1. 检查并自动恢复上次进程退出时 mmap 映射区未归档的有效帧
        recoverPendingMmapBuffer()
        // 2. 加载消费游标与现有分片列表
        cursor = parseCursor(mmapFile.readCursorText(CURSOR_FILE))
        val existingSegments = listSortedSegments()
        activeSegmentName = existingSegments.lastOrNull()?.name
        segmentSeqCounter = existingSegments.size
        // 3. 启动期清理过期及超配额分片
        trimExpiredAndOverQuota()
        initialized = true
    }

    override suspend fun append(event: TrackEvent): Boolean {
        if (!initialized) initialize()
        degradedFallback?.let { return it.append(event) }

        return runCatching {
            val rawUtf8 = json.encodeToString(event).encodeToByteArray()
            val frame = LoganFrameCodec.encodeFrame(
                rawUtf8Bytes = rawUtf8,
                key16 = config.encryptionKey16,
                iv16 = config.encryptionIv16
            )

            // 若单帧过大或剩余映射区放不下，先将当前 mmap 缓冲刷入正式分片文件
            if (MMAP_HEADER_SIZE + mmapValidBytes + frame.size > mmapSize) {
                flushMmapToActiveSegment()
            }

            if (MMAP_HEADER_SIZE + frame.size > mmapSize) {
                // 极端超大单条直接落盘归档分片
                val seg = ensureWritableSegment(frame.size.toLong())
                mmapFile.appendSegment(seg, frame)
            } else {
                mmapFile.writeMmapBytes(MMAP_HEADER_SIZE + mmapValidBytes, frame)
                mmapValidBytes += frame.size
                writeMmapHeader(mmapValidBytes)
                if (mmapValidBytes >= flushWatermark) {
                    flushMmapToActiveSegment()
                }
            }
            estimatedPendingCount++
            true
        }.getOrElse {
            selfMonitor?.increment(SdkSelfMonitor.STORAGE_WRITE_ERRORS)
            false
        }
    }

    override suspend fun peekBatch(maxCount: Int, maxBytes: Int): StoredEventBatch? {
        if (!initialized) initialize()
        degradedFallback?.let { return it.peekBatch(maxCount, maxBytes) }
        if (inflight != null) return null

        // 读取前先把 mmap 缓冲帧归档，确保最新写入事件立即可被批量上报
        flushMmapToActiveSegment()

        val segments = listSortedSegments()
        if (segments.isEmpty()) return null

        val currentCursor = resolveStartCursor(segments) ?: return null
        val startIndex = segments.indexOfFirst { it.name == currentCursor.segmentName }.takeIf { it >= 0 } ?: 0

        for (idx in startIndex until segments.size) {
            val seg = segments[idx]
            val offset = if (seg.name == currentCursor.segmentName) currentCursor.byteOffset else 0
            if (offset >= seg.sizeBytes.toInt()) {
                // 该分片已读完，若不是最后一个活跃分片则清理并继续下一片
                if (seg.name != activeSegmentName) {
                    mmapFile.deleteFile(seg.name)
                }
                continue
            }

            val rawSegBytes = mmapFile.readSegment(seg.name)
            val (decodedRawList, nextOffset) = LoganFrameCodec.decodeBatchFromOffset(
                buffer = rawSegBytes,
                startOffset = offset,
                maxFrames = maxCount.coerceAtLeast(1),
                maxBytes = maxBytes.coerceAtLeast(4096),
                key16 = config.encryptionKey16,
                iv16 = config.encryptionIv16,
                onCorruptedFrame = { selfMonitor?.increment(SdkSelfMonitor.STORAGE_CORRUPTED_FRAMES) }
            )

            val events = decodedRawList.mapNotNull { bytes ->
                runCatching { json.decodeFromString<TrackEvent>(bytes.decodeToString()) }.getOrNull()
            }

            if (events.isEmpty()) {
                // 全片损坏或空白，推进游标跳过避免卡死
                cursor = CursorState(seg.name, nextOffset)
                persistCursor(cursor!!)
                continue
            }

            batchSeq++
            val batchId = "${seg.name}_${offset}_$batchSeq"
            inflight = InflightState(
                batchId = batchId,
                nextCursor = CursorState(seg.name, nextOffset),
                eventCount = events.size
            )
            return StoredEventBatch(batchId = batchId, events = events)
        }
        return null
    }

    override suspend fun ackBatch(batchId: String) {
        degradedFallback?.let {
            it.ackBatch(batchId)
            return
        }
        val state = inflight ?: return
        if (state.batchId != batchId) return

        cursor = state.nextCursor
        persistCursor(state.nextCursor)
        estimatedPendingCount = (estimatedPendingCount - state.eventCount).coerceAtLeast(0)
        inflight = null

        // 若该分片已读至文件尾，释放空间并滚动清理
        val segSize = mmapFile.segmentSize(state.nextCursor.segmentName)
        if (state.nextCursor.byteOffset >= segSize.toInt()) {
            val segs = listSortedSegments()
            if (segs.size > 1 || state.nextCursor.segmentName != activeSegmentName) {
                mmapFile.deleteFile(state.nextCursor.segmentName)
            } else if (mmapValidBytes == 0) {
                // 单分片全部上报完毕且当前 mmap 无新帧，重置空分片防止文件无限增长
                mmapFile.deleteFile(state.nextCursor.segmentName)
                activeSegmentName = null
                cursor = null
                mmapFile.writeCursorText(CURSOR_FILE, "")
            }
        }
    }

    override suspend fun nackBatch(batchId: String) {
        degradedFallback?.let {
            it.nackBatch(batchId)
            return
        }
        if (inflight?.batchId == batchId) {
            inflight = null
        }
    }

    override suspend fun flushBuffer() {
        degradedFallback?.let { return }
        if (!initialized) return
        flushMmapToActiveSegment()
        mmapFile.syncMmap()
    }

    override suspend fun trimExpiredAndOverQuota() {
        degradedFallback?.let {
            it.trimExpiredAndOverQuota()
            return
        }
        val nowMs = clockEpochMs()
        val expireThresholdMs = nowMs - config.retentionDays.coerceAtLeast(1) * MILLIS_PER_DAY
        val segments = listSortedSegments().toMutableList()

        // 1. 删除过期分片（保留当前正在 inflight 读取的分片避免竞态）
        val inflightSeg = inflight?.nextCursor?.segmentName
        val iterator = segments.iterator()
        while (iterator.hasNext()) {
            val seg = iterator.next()
            if (seg.name != inflightSeg && seg.lastModifiedEpochMs in 1 until expireThresholdMs) {
                mmapFile.deleteFile(seg.name)
                if (seg.name == activeSegmentName) activeSegmentName = null
                if (seg.name == cursor?.segmentName) cursor = null
                iterator.remove()
            }
        }

        // 2. 超过总磁盘配额（默认 30MB）时淘汰最旧分片
        var totalBytes = segments.sumOf { it.sizeBytes }
        while (totalBytes > config.maxTotalDiskBytes && segments.size > 1) {
            val oldest = segments.removeAt(0)
            if (oldest.name == inflightSeg) continue
            mmapFile.deleteFile(oldest.name)
            totalBytes -= oldest.sizeBytes
            if (oldest.name == cursor?.segmentName) {
                cursor = null
            }
        }
    }

    override suspend fun clearAll() {
        degradedFallback?.let {
            it.clearAll()
            return
        }
        mmapValidBytes = 0
        inflight = null
        cursor = null
        activeSegmentName = null
        estimatedPendingCount = 0
        if (initialized) {
            writeMmapHeader(0)
            mmapFile.syncMmap()
            mmapFile.deleteAllInDirectory()
            mmapFile.openOrCreate()
            writeMmapHeader(0)
        }
    }

    override suspend fun pendingCount(): Int {
        degradedFallback?.let { return it.pendingCount() }
        return estimatedPendingCount
    }

    public fun close() {
        if (degradedFallback == null && initialized) {
            runCatching {
                flushMmapToActiveSegment()
                mmapFile.syncMmap()
                mmapFile.closeMmap()
            }
        }
    }

    private fun activateFallback() {
        selfMonitor?.increment(SdkSelfMonitor.STORAGE_DEGRADED_TO_MEMORY)
        degradedFallback = MemoryRingStorageEngine(selfMonitor = selfMonitor)
    }

    private fun recoverPendingMmapBuffer() {
        val header = mmapFile.readMmapBytes(0, MMAP_HEADER_SIZE)
        if (header.size < MMAP_HEADER_SIZE) {
            writeMmapHeader(0)
            return
        }
        val magicMatch = header[0] == MAGIC[0] && header[1] == MAGIC[1] &&
            header[2] == MAGIC[2] && header[3] == MAGIC[3]
        if (!magicMatch) {
            writeMmapHeader(0)
            return
        }
        val validLen = LoganFrameCodec.readIntBe(header, 4)
        val expectedCrc = LoganFrameCodec.readIntBe(header, 8)
        if (validLen > 0 && MMAP_HEADER_SIZE + validLen <= mmapSize) {
            val body = mmapFile.readMmapBytes(MMAP_HEADER_SIZE, validLen)
            if (LoganFrameCodec.crc32(body) == expectedCrc) {
                val seg = ensureWritableSegment(validLen.toLong())
                mmapFile.appendSegment(seg, body)
                estimatedPendingCount += 1
            } else {
                selfMonitor?.increment(SdkSelfMonitor.STORAGE_CORRUPTED_FRAMES)
            }
        }
        mmapValidBytes = 0
        writeMmapHeader(0)
        mmapFile.syncMmap()
    }

    private fun flushMmapToActiveSegment() {
        if (mmapValidBytes <= 0) return
        val data = mmapFile.readMmapBytes(MMAP_HEADER_SIZE, mmapValidBytes)
        val seg = ensureWritableSegment(data.size.toLong())
        mmapFile.appendSegment(seg, data)
        mmapValidBytes = 0
        writeMmapHeader(0)
        mmapFile.syncMmap()
    }

    private fun writeMmapHeader(validLen: Int) {
        val header = ByteArray(MMAP_HEADER_SIZE)
        MAGIC.copyInto(header, 0)
        LoganFrameCodec.writeIntBe(header, 4, validLen)
        val crc = if (validLen > 0) {
            val body = mmapFile.readMmapBytes(MMAP_HEADER_SIZE, validLen)
            LoganFrameCodec.crc32(body)
        } else {
            0
        }
        LoganFrameCodec.writeIntBe(header, 8, crc)
        mmapFile.writeMmapBytes(0, header)
    }

    private fun ensureWritableSegment(incomingBytes: Long): String {
        val current = activeSegmentName
        if (current != null) {
            val currentSize = mmapFile.segmentSize(current)
            if (currentSize + incomingBytes <= config.maxSingleFileBytes) {
                return current
            }
        }
        segmentSeqCounter++
        val dayBucket = clockEpochMs() / MILLIS_PER_DAY
        val seqStr = segmentSeqCounter.toString().padStart(6, '0')
        val created = "${SEGMENT_PREFIX}${dayBucket}_${seqStr}$SEGMENT_SUFFIX"
        activeSegmentName = created
        return created
    }

    private fun listSortedSegments(): List<SegmentFileInfo> =
        mmapFile.listSegments(SEGMENT_PREFIX, SEGMENT_SUFFIX).sortedBy { it.name }

    private fun resolveStartCursor(segments: List<SegmentFileInfo>): CursorState? {
        val saved = cursor
        if (saved != null && segments.any { it.name == saved.segmentName }) {
            return saved
        }
        val first = segments.firstOrNull() ?: return null
        return CursorState(first.name, 0)
    }

    private fun parseCursor(text: String?): CursorState? {
        if (text.isNullOrBlank()) return null
        val parts = text.trim().split("|")
        if (parts.size != 2) return null
        val offset = parts[1].toIntOrNull() ?: return null
        return CursorState(parts[0], offset.coerceAtLeast(0))
    }

    private fun persistCursor(state: CursorState) {
        mmapFile.writeCursorText(CURSOR_FILE, "${state.segmentName}|${state.byteOffset}")
    }

    private companion object {
        val MAGIC = byteArrayOf('L'.code.toByte(), 'G'.code.toByte(), 'N'.code.toByte(), '1'.code.toByte())
        const val MMAP_HEADER_SIZE = 12
        const val MMAP_BUFFER_FILE = "logan_mmap.buf"
        const val CURSOR_FILE = "logan.cursor"
        const val SEGMENT_PREFIX = "logan_seg_"
        const val SEGMENT_SUFFIX = ".bin"
        const val MILLIS_PER_DAY = 86_400_000L
    }
}
