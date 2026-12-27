package com.jack.statistics.core.storage.logan

public data class SegmentFileInfo(
    val name: String,
    val sizeBytes: Long,
    val lastModifiedEpochMs: Long
)

/**
 * 跨平台 mmap 内存映射缓冲与分片文件存储原语。
 * Android/JVM 基于 FileChannel.map(MappedByteBuffer)，iOS 基于 POSIX mmap/msync。
 */
public expect class PlatformMmapFile(
    directoryPath: String,
    mmapFileName: String,
    mmapSizeBytes: Int
) {
    public fun openOrCreate(): Boolean
    public fun readMmapBytes(offset: Int, length: Int): ByteArray
    public fun writeMmapBytes(offset: Int, data: ByteArray)
    public fun syncMmap()
    public fun closeMmap()

    public fun appendSegment(segmentName: String, data: ByteArray): Long
    public fun readSegment(segmentName: String): ByteArray
    public fun segmentSize(segmentName: String): Long
    public fun listSegments(prefix: String, suffix: String): List<SegmentFileInfo>
    public fun deleteFile(fileName: String): Boolean

    public fun readCursorText(cursorFileName: String): String?
    public fun writeCursorText(cursorFileName: String, content: String)
    public fun deleteAllInDirectory()
}
