package com.jack.statistics.core.storage.logan

import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCBlockSizeAES128
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.compress2
import platform.zlib.compressBound
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2
import platform.zlib.uncompress
import platform.zlib.z_stream

/**
 * iOS 原生 zlib 压缩与 CommonCrypto AES-128-CBC 加解密实现（与 Android/JVM 字节流 100% 互通）。
 */
public actual object LoganCryptoCompressor {

    public actual fun deflate(raw: ByteArray): ByteArray {
        if (raw.isEmpty()) return ByteArray(0)
        val bound = compressBound(raw.size.convert()).toInt().coerceAtLeast(64)
        val out = ByteArray(bound)
        return memScoped {
            val destLen = alloc<ULongVar>()
            destLen.value = bound.convert()
            val status = raw.usePinned { srcPinned ->
                out.usePinned { dstPinned ->
                    compress2(
                        dstPinned.addressOf(0).reinterpret(),
                        destLen.ptr,
                        srcPinned.addressOf(0).reinterpret(),
                        raw.size.convert(),
                        Z_DEFAULT_COMPRESSION
                    )
                }
            }
            require(status == Z_OK) { "iOS zlib compress2 failed: $status" }
            out.copyOf(destLen.value.toInt())
        }
    }

    public actual fun inflate(compressed: ByteArray, expectedRawLength: Int): ByteArray {
        if (compressed.isEmpty()) return ByteArray(0)
        val cap = expectedRawLength.coerceAtLeast(compressed.size * 4).coerceAtLeast(64)
        val out = ByteArray(cap)
        return memScoped {
            val destLen = alloc<ULongVar>()
            destLen.value = cap.convert()
            val status = compressed.usePinned { srcPinned ->
                out.usePinned { dstPinned ->
                    uncompress(
                        dstPinned.addressOf(0).reinterpret(),
                        destLen.ptr,
                        srcPinned.addressOf(0).reinterpret(),
                        compressed.size.convert()
                    )
                }
            }
            require(status == Z_OK) { "iOS zlib uncompress failed: $status" }
            out.copyOf(destLen.value.toInt())
        }
    }

    public actual fun encryptAes128(plain: ByteArray, key16: ByteArray, iv16: ByteArray): ByteArray =
        ccCrypt(kCCEncrypt, plain, key16, iv16)

    public actual fun decryptAes128(cipher: ByteArray, key16: ByteArray, iv16: ByteArray): ByteArray =
        ccCrypt(kCCDecrypt, cipher, key16, iv16)

    public actual fun gzip(raw: ByteArray): ByteArray {
        if (raw.isEmpty()) return ByteArray(0)
        return memScoped {
            val stream = alloc<z_stream>()
            val initRc = deflateInit2(
                stream.ptr,
                Z_DEFAULT_COMPRESSION,
                Z_DEFLATED,
                15 + 16, // gzip header + trailer
                8,
                Z_DEFAULT_STRATEGY
            )
            require(initRc == Z_OK) { "iOS gzip deflateInit2 failed: $initRc" }
            val out = ByteArray(raw.size + 64)
            try {
                raw.usePinned { srcPinned ->
                    out.usePinned { dstPinned ->
                        stream.next_in = srcPinned.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_in = raw.size.convert()
                        stream.next_out = dstPinned.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_out = out.size.convert()
                        val rc = deflate(stream.ptr, Z_FINISH)
                        require(rc == Z_STREAM_END || rc == Z_OK) { "iOS gzip deflate failed: $rc" }
                    }
                }
                out.copyOf(stream.total_out.toInt())
            } finally {
                deflateEnd(stream.ptr)
            }
        }
    }

    private fun ccCrypt(
        operation: UInt,
        input: ByteArray,
        key16: ByteArray,
        iv16: ByteArray
    ): ByteArray {
        val outCapacity = input.size + kCCBlockSizeAES128.toInt()
        val out = ByteArray(outCapacity)
        return memScoped {
            val moved = alloc<ULongVar>()
            val status = input.usePinned { inPinned ->
                key16.usePinned { keyPinned ->
                    iv16.usePinned { ivPinned ->
                        out.usePinned { outPinned ->
                            CCCrypt(
                                operation,
                                kCCAlgorithmAES,
                                kCCOptionPKCS7Padding,
                                keyPinned.addressOf(0),
                                key16.size.convert(),
                                ivPinned.addressOf(0),
                                inPinned.addressOf(0),
                                input.size.convert(),
                                outPinned.addressOf(0),
                                outCapacity.convert(),
                                moved.ptr
                            )
                        }
                    }
                }
            }
            require(status == kCCSuccess) { "iOS CCCrypt failed: $status" }
            out.copyOf(moved.value.toInt())
        }
    }
}
