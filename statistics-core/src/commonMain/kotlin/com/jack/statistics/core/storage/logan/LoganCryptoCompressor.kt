package com.jack.statistics.core.storage.logan

/**
 * 跨平台流式压缩与 AES-128 加密原语（Android/JVM 使用 Deflater + javax.crypto，iOS 使用 zlib + CommonCrypto）。
 */
public expect object LoganCryptoCompressor {
    public fun deflate(raw: ByteArray): ByteArray
    public fun inflate(compressed: ByteArray, expectedRawLength: Int): ByteArray
    public fun encryptAes128(plain: ByteArray, key16: ByteArray, iv16: ByteArray): ByteArray
    public fun decryptAes128(cipher: ByteArray, key16: ByteArray, iv16: ByteArray): ByteArray
    public fun gzip(raw: ByteArray): ByteArray
}
