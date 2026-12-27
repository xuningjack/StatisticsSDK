package com.jack.statistics.core.storage.logan

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Android 原生 FileChannel.map(MappedByteBuffer) 存储原语，
 * 零第三方老旧 32 位 .so，完全兼容 Android 15+ 16KB Page Size 要求。
 */
public actual class PlatformMmapFile actual constructor(
    private val directoryPath: String,
    private val mmapFileName: String,
    private val mmapSizeBytes: Int
) {
    private val dir = File(directoryPath)
    private var raf: RandomAccessFile? = null
    private var channel: FileChannel? = null
    private var mapped: MappedByteBuffer? = null

    public actual fun openOrCreate(): Boolean {
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, mmapFileName)
            val randomAccess = RandomAccessFile(file, "rw")
            if (randomAccess.length() < mmapSizeBytes.toLong()) {
                randomAccess.setLength(mmapSizeBytes.toLong())
            }
            val ch = randomAccess.channel
            mapped = ch.map(FileChannel.MapMode.READ_WRITE, 0L, mmapSizeBytes.toLong())
            raf = randomAccess
            channel = ch
            true
        }.getOrDefault(false)
    }

    public actual fun readMmapBytes(offset: Int, length: Int): ByteArray {
        val buf = mapped ?: return ByteArray(0)
        if (length <= 0 || offset < 0 || offset + length > mmapSizeBytes) return ByteArray(0)
        val out = ByteArray(length)
        buf.position(offset)
        buf.get(out)
        return out
    }

    public actual fun writeMmapBytes(offset: Int, data: ByteArray) {
        val buf = mapped ?: return
        if (data.isEmpty() || offset < 0 || offset + data.size > mmapSizeBytes) return
        buf.position(offset)
        buf.put(data)
    }

    public actual fun syncMmap() {
        runCatching { mapped?.force() }
    }

    public actual fun closeMmap() {
        runCatching { mapped?.force() }
        runCatching { channel?.close() }
        runCatching { raf?.close() }
        mapped = null
        channel = null
        raf = null
    }

    public actual fun appendSegment(segmentName: String, data: ByteArray): Long {
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, segmentName)
        FileOutputStream(file, true).use { fos ->
            fos.write(data)
            fos.flush()
        }
        return file.length()
    }

    public actual fun readSegment(segmentName: String): ByteArray {
        val file = File(dir, segmentName)
        return if (file.exists()) file.readBytes() else ByteArray(0)
    }

    public actual fun segmentSize(segmentName: String): Long {
        val file = File(dir, segmentName)
        return if (file.exists()) file.length() else 0L
    }

    public actual fun listSegments(prefix: String, suffix: String): List<SegmentFileInfo> {
        val files = dir.listFiles() ?: return emptyList()
        return files
            .filter { it.isFile && it.name.startsWith(prefix) && it.name.endsWith(suffix) }
            .map { SegmentFileInfo(it.name, it.length(), it.lastModified()) }
    }

    public actual fun deleteFile(fileName: String): Boolean {
        val file = File(dir, fileName)
        return !file.exists() || file.delete()
    }

    public actual fun readCursorText(cursorFileName: String): String? {
        val file = File(dir, cursorFileName)
        return if (file.exists()) runCatching { file.readText() }.getOrNull() else null
    }

    public actual fun writeCursorText(cursorFileName: String, content: String) {
        if (!dir.exists()) dir.mkdirs()
        val tmp = File(dir, "$cursorFileName.tmp")
        val target = File(dir, cursorFileName)
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    public actual fun deleteAllInDirectory() {
        closeMmap()
        dir.listFiles()?.forEach { it.delete() }
    }
}
