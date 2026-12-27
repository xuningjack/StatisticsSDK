package com.jack.statistics.core.storage.logan

/**
 * 美团 Logan 启发式二进制分帧协议编解码器：
 * 单帧结构: [0x01 (1B)] + [payloadLen (4B)] + [rawLen (4B)] + [crc32 (4B)] + [payload] + [0x00 (1B)]
 * 处理管线: JSON UTF-8 -> Deflate 先压缩 -> 可选 AES-128 后加密 -> 帧封装 + CRC32 校验。
 */
public object LoganFrameCodec {
    public const val FRAME_START: Byte = 0x01
    public const val FRAME_END: Byte = 0x00
    public const val HEADER_SIZE: Int = 1 + 4 + 4 + 4
    public const val TRAILER_SIZE: Int = 1
    public const val OVERHEAD_SIZE: Int = HEADER_SIZE + TRAILER_SIZE

    public data class DecodedFrame(
        val rawUtf8Bytes: ByteArray,
        val nextOffset: Int
    )

    public fun encodeFrame(
        rawUtf8Bytes: ByteArray,
        key16: ByteArray?,
        iv16: ByteArray?
    ): ByteArray {
        val compressed = LoganCryptoCompressor.deflate(rawUtf8Bytes)
        val payload = if (key16 != null && iv16 != null && key16.size == 16 && iv16.size == 16) {
            LoganCryptoCompressor.encryptAes128(compressed, key16, iv16)
        } else {
            compressed
        }
        val crc = crc32(payload)
        val out = ByteArray(OVERHEAD_SIZE + payload.size)
        out[0] = FRAME_START
        writeIntBe(out, 1, payload.size)
        writeIntBe(out, 5, rawUtf8Bytes.size)
        writeIntBe(out, 9, crc)
        payload.copyInto(out, destinationOffset = HEADER_SIZE)
        out[out.size - 1] = FRAME_END
        return out
    }

    /**
     * 从指定偏移量开始解码最多 maxFrames 帧；遇到损坏帧自动扫描下一个 0x01 帧头自愈。
     */
    public fun decodeBatchFromOffset(
        buffer: ByteArray,
        startOffset: Int,
        maxFrames: Int,
        maxBytes: Int,
        key16: ByteArray?,
        iv16: ByteArray?,
        onCorruptedFrame: () -> Unit = {}
    ): Pair<List<ByteArray>, Int> {
        val frames = mutableListOf<ByteArray>()
        var offset = startOffset.coerceAtLeast(0)
        var accumulatedBytes = 0
        val useEncryption = key16 != null && iv16 != null && key16.size == 16 && iv16.size == 16

        while (offset < buffer.size && frames.size < maxFrames && accumulatedBytes < maxBytes) {
            if (buffer[offset] != FRAME_START) {
                onCorruptedFrame()
                offset = findNextFrameStart(buffer, offset + 1)
                continue
            }
            if (offset + OVERHEAD_SIZE > buffer.size) {
                onCorruptedFrame()
                offset = buffer.size
                break
            }
            val payloadLen = readIntBe(buffer, offset + 1)
            val rawLen = readIntBe(buffer, offset + 5)
            val expectedCrc = readIntBe(buffer, offset + 9)

            if (payloadLen <= 0 || rawLen <= 0 || rawLen > MAX_RAW_FRAME_BYTES ||
                offset + OVERHEAD_SIZE + payloadLen > buffer.size
            ) {
                onCorruptedFrame()
                offset = findNextFrameStart(buffer, offset + 1)
                continue
            }

            val endByteIndex = offset + HEADER_SIZE + payloadLen
            if (buffer[endByteIndex] != FRAME_END) {
                onCorruptedFrame()
                offset = findNextFrameStart(buffer, offset + 1)
                continue
            }

            val payload = buffer.copyOfRange(offset + HEADER_SIZE, endByteIndex)
            if (crc32(payload) != expectedCrc) {
                onCorruptedFrame()
                offset = findNextFrameStart(buffer, offset + 1)
                continue
            }

            val raw = runCatching {
                val compressed = if (useEncryption) {
                    LoganCryptoCompressor.decryptAes128(payload, key16!!, iv16!!)
                } else {
                    payload
                }
                LoganCryptoCompressor.inflate(compressed, rawLen)
            }.getOrNull()

            if (raw == null) {
                onCorruptedFrame()
                offset = findNextFrameStart(buffer, offset + 1)
                continue
            }

            frames += raw
            accumulatedBytes += raw.size
            offset = endByteIndex + 1
        }
        return frames to offset
    }

    private fun findNextFrameStart(buffer: ByteArray, from: Int): Int {
        var i = from
        while (i < buffer.size) {
            if (buffer[i] == FRAME_START) return i
            i++
        }
        return buffer.size
    }

    public fun writeIntBe(dest: ByteArray, offset: Int, value: Int) {
        dest[offset] = ((value ushr 24) and 0xFF).toByte()
        dest[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        dest[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        dest[offset + 3] = (value and 0xFF).toByte()
    }

    public fun readIntBe(src: ByteArray, offset: Int): Int {
        return ((src[offset].toInt() and 0xFF) shl 24) or
            ((src[offset + 1].toInt() and 0xFF) shl 16) or
            ((src[offset + 2].toInt() and 0xFF) shl 8) or
            (src[offset + 3].toInt() and 0xFF)
    }

    /** 标准 IEEE 802.3 CRC32（纯 Kotlin 跨平台零依赖实现）。 */
    public fun crc32(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (i in offset until (offset + length)) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) {
                    (crc ushr 1) xor 0xEDB88320.toInt()
                } else {
                    crc ushr 1
                }
            }
        }
        return crc xor 0xFFFFFFFF.toInt()
    }

    private const val MAX_RAW_FRAME_BYTES = 4 * 1024 * 1024
}
