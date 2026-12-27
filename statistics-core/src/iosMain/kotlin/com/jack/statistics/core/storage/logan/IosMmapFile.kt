package com.jack.statistics.core.storage.logan

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.posix.MAP_FAILED
import platform.posix.MAP_SHARED
import platform.posix.MS_SYNC
import platform.posix.O_APPEND
import platform.posix.O_CREAT
import platform.posix.O_RDWR
import platform.posix.O_WRONLY
import platform.posix.PROT_READ
import platform.posix.PROT_WRITE
import platform.posix.close
import platform.posix.ftruncate
import platform.posix.memcpy
import platform.posix.mmap
import platform.posix.msync
import platform.posix.munmap
import platform.posix.open
import platform.posix.write

/**
 * iOS POSIX mmap / msync 原生内存映射文件实现。
 */
public actual class PlatformMmapFile actual constructor(
    private val directoryPath: String,
    private val mmapFileName: String,
    private val mmapSizeBytes: Int
) {
    private val fileManager = NSFileManager.defaultManager
    private var fd: Int = -1
    private var mappedPtr: COpaquePointer? = null

    public actual fun openOrCreate(): Boolean {
        fileManager.createDirectoryAtPath(
            path = directoryPath,
            withIntermediateDirectories = true,
            attributes = null,
            error = null
        )
        val fullPath = "$directoryPath/$mmapFileName"
        val openedFd = open(fullPath, O_RDWR or O_CREAT, 0x1A4) // 0644
        if (openedFd < 0) return false
        if (ftruncate(openedFd, mmapSizeBytes.toLong()) != 0) {
            close(openedFd)
            return false
        }
        val ptr = mmap(
            null,
            mmapSizeBytes.convert(),
            PROT_READ or PROT_WRITE,
            MAP_SHARED,
            openedFd,
            0
        )
        if (ptr == null || ptr == MAP_FAILED) {
            close(openedFd)
            return false
        }
        fd = openedFd
        mappedPtr = ptr
        return true
    }

    public actual fun readMmapBytes(offset: Int, length: Int): ByteArray {
        val ptr = mappedPtr ?: return ByteArray(0)
        if (length <= 0 || offset < 0 || offset + length > mmapSizeBytes) return ByteArray(0)
        val out = ByteArray(length)
        val src = ptr.reinterpret<ByteVar>() + offset
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, length.convert())
        }
        return out
    }

    public actual fun writeMmapBytes(offset: Int, data: ByteArray) {
        val ptr = mappedPtr ?: return
        if (data.isEmpty() || offset < 0 || offset + data.size > mmapSizeBytes) return
        val dest = ptr.reinterpret<ByteVar>() + offset
        data.usePinned { pinned ->
            memcpy(dest, pinned.addressOf(0), data.size.convert())
        }
    }

    public actual fun syncMmap() {
        val ptr = mappedPtr ?: return
        msync(ptr, mmapSizeBytes.convert(), MS_SYNC)
    }

    public actual fun closeMmap() {
        mappedPtr?.let { ptr ->
            msync(ptr, mmapSizeBytes.convert(), MS_SYNC)
            munmap(ptr, mmapSizeBytes.convert())
        }
        if (fd >= 0) {
            close(fd)
        }
        mappedPtr = null
        fd = -1
    }

    public actual fun appendSegment(segmentName: String, data: ByteArray): Long {
        if (data.isEmpty()) return segmentSize(segmentName)
        val path = "$directoryPath/$segmentName"
        val segFd = open(path, O_WRONLY or O_CREAT or O_APPEND, 0x1A4)
        if (segFd >= 0) {
            try {
                data.usePinned { pinned ->
                    write(segFd, pinned.addressOf(0), data.size.convert())
                }
            } finally {
                close(segFd)
            }
        }
        return segmentSize(segmentName)
    }

    public actual fun readSegment(segmentName: String): ByteArray {
        val path = "$directoryPath/$segmentName"
        val data = NSData.dataWithContentsOfFile(path) ?: return ByteArray(0)
        return data.toByteArray()
    }

    public actual fun segmentSize(segmentName: String): Long {
        val path = "$directoryPath/$segmentName"
        val attrs = fileManager.attributesOfItemAtPath(path, error = null) ?: return 0L
        val num = attrs[NSFileSize] as? NSNumber
        return num?.longLongValue ?: 0L
    }

    public actual fun listSegments(prefix: String, suffix: String): List<SegmentFileInfo> {
        val items = fileManager.contentsOfDirectoryAtPath(directoryPath, error = null) ?: return emptyList()
        val result = mutableListOf<SegmentFileInfo>()
        for (item in items) {
            val name = item as? String ?: continue
            if (!name.startsWith(prefix) || !name.endsWith(suffix)) continue
            val path = "$directoryPath/$name"
            val attrs = fileManager.attributesOfItemAtPath(path, error = null)
            val size = (attrs?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
            val modDate = attrs?.get(NSFileModificationDate) as? NSDate
            val modMs = ((modDate?.timeIntervalSince1970 ?: 0.0) * 1000.0).toLong()
            result += SegmentFileInfo(name, size, modMs)
        }
        return result
    }

    public actual fun deleteFile(fileName: String): Boolean {
        val path = "$directoryPath/$fileName"
        if (!fileManager.fileExistsAtPath(path)) return true
        return fileManager.removeItemAtPath(path, error = null)
    }

    public actual fun readCursorText(cursorFileName: String): String? {
        val path = "$directoryPath/$cursorFileName"
        if (!fileManager.fileExistsAtPath(path)) return null
        return NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
    }

    public actual fun writeCursorText(cursorFileName: String, content: String) {
        val path = "$directoryPath/$cursorFileName"
        @Suppress("CAST_NEVER_SUCCEEDS")
        (content as NSString).writeToFile(
            path = path,
            atomically = true,
            encoding = NSUTF8StringEncoding,
            error = null
        )
    }

    public actual fun deleteAllInDirectory() {
        closeMmap()
        val items = fileManager.contentsOfDirectoryAtPath(directoryPath, error = null) ?: return
        for (item in items) {
            val name = item as? String ?: continue
            fileManager.removeItemAtPath("$directoryPath/$name", error = null)
        }
    }

    private fun NSData.toByteArray(): ByteArray {
        val len = length.toInt()
        if (len <= 0) return ByteArray(0)
        val out = ByteArray(len)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), bytes, len.convert())
        }
        return out
    }
}
