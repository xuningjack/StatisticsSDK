package com.jack.statistics.core

import com.jack.statistics.api.StorageConfig
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.model.StorageBackendType
import com.jack.statistics.api.model.TrackEvent
import com.jack.statistics.core.monitor.SdkSelfMonitor
import com.jack.statistics.core.platform.createDefaultPlatformEnvironment
import com.jack.statistics.core.storage.logan.LoganFrameCodec
import com.jack.statistics.core.storage.logan.LoganMmapStorageEngine
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoganMmapStorageEngineTest {

    private val testKey16 = "0123456789ABCDEF".encodeToByteArray()
    private val testIv16 = "FEDCBA9876543210".encodeToByteArray()

    @Test
    fun encodesDecodesAndSkipsCorruptedFrames() {
        val raw1 = """{"event":"a","v":1}""".encodeToByteArray()
        val raw2 = """{"event":"b","v":2}""".encodeToByteArray()
        val frame1 = LoganFrameCodec.encodeFrame(raw1, testKey16, testIv16)
        val frame2 = LoganFrameCodec.encodeFrame(raw2, testKey16, testIv16)

        // 在两个合法帧中间注入损坏噪声字节
        val noise = byteArrayOf(0x7F, 0x55, 0x01, 0x00, 0x00, 0x00, 0x02, 0x22)
        val combined = frame1 + noise + frame2

        var corruptCount = 0
        val (decoded, nextOffset) = LoganFrameCodec.decodeBatchFromOffset(
            buffer = combined,
            startOffset = 0,
            maxFrames = 10,
            maxBytes = 1024 * 1024,
            key16 = testKey16,
            iv16 = testIv16,
            onCorruptedFrame = { corruptCount++ }
        )
        assertEquals(2, decoded.size)
        assertEquals("""{"event":"a","v":1}""", decoded[0].decodeToString())
        assertEquals("""{"event":"b","v":2}""", decoded[1].decodeToString())
        assertEquals(combined.size, nextOffset)
        assertTrue(corruptCount >= 1)
    }

    @Test
    fun persistsEncryptedEventsRecoversUnflushedMmapAndAdvancesCursor() = runTest {
        val env = createDefaultPlatformEnvironment()
        val testDir = "${env.defaultStorageDir()}/test_logan_${env.randomUuid()}"
        val monitor = SdkSelfMonitor()
        val storageCfg = StorageConfig(
            backendType = StorageBackendType.LOGAN_MMAP,
            storageDirPath = testDir,
            encryptionKey16 = testKey16,
            encryptionIv16 = testIv16,
            mmapBufferSizeBytes = 32 * 1024
        )

        // 写入 3 条事件但故意不调 flushBuffer()，模拟进程突然退出后重新启动
        val engine1 = LoganMmapStorageEngine(
            directoryPath = testDir,
            config = storageCfg,
            clockEpochMs = { 1_750_000_000_000L },
            selfMonitor = monitor
        )
        engine1.initialize()
        for (i in 1..3) {
            assertTrue(engine1.append(sampleEvent(i)))
        }

        // 启动新实例，验证自动从 mmap 脏页恢复全部 3 条加密压缩事件
        val engine2 = LoganMmapStorageEngine(
            directoryPath = testDir,
            config = storageCfg,
            clockEpochMs = { 1_750_000_001_000L },
            selfMonitor = monitor
        )
        engine2.initialize()

        val batch1 = engine2.peekBatch(maxCount = 2)
        assertNotNull(batch1)
        assertEquals(2, batch1.events.size)
        assertEquals("evt_1", batch1.events[0].eventName)
        assertEquals("evt_2", batch1.events[1].eventName)
        engine2.ackBatch(batch1.batchId)

        val batch2 = engine2.peekBatch(maxCount = 5)
        assertNotNull(batch2)
        assertEquals(1, batch2.events.size)
        assertEquals("evt_3", batch2.events[0].eventName)
        engine2.ackBatch(batch2.batchId)

        assertNull(engine2.peekBatch(maxCount = 5))
        engine2.clearAll()
        engine2.close()
    }

    private fun sampleEvent(index: Int): TrackEvent = TrackEvent(
        eventId = "id_$index",
        eventName = "evt_$index",
        clientTimeMs = 1_750_000_000_000L + index,
        calibratedTimeMs = 1_750_000_000_000L + index,
        monotonicElapsedMs = 100L + index,
        sessionId = "sess_1",
        seqId = index.toLong(),
        source = "test",
        distinctId = "anon_test",
        properties = mapOf("index" to EventValue.Int64(index.toLong()))
    )
}
