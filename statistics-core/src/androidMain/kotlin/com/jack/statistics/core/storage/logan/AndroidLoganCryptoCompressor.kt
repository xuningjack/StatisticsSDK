package com.jack.statistics.core.storage.logan

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

public actual object LoganCryptoCompressor {
    public actual fun deflate(raw: ByteArray): ByteArray {
        if (raw.isEmpty()) return ByteArray(0)
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        val output = ByteArrayOutputStream(raw.size)
        val buffer = ByteArray(4096)
        try {
            deflater.setInput(raw)
            deflater.finish()
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count > 0) output.write(buffer, 0, count) else break
            }
        } finally {
            deflater.end()
        }
        return output.toByteArray()
    }

    public actual fun inflate(compressed: ByteArray, expectedRawLength: Int): ByteArray {
        if (compressed.isEmpty()) return ByteArray(0)
        val inflater = Inflater()
        val output = ByteArrayOutputStream(expectedRawLength.coerceAtLeast(64))
        val buffer = ByteArray(4096)
        try {
            inflater.setInput(compressed)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count > 0) {
                    output.write(buffer, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
        } finally {
            inflater.end()
        }
        return output.toByteArray()
    }

    public actual fun encryptAes128(plain: ByteArray, key16: ByteArray, iv16: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key16, "AES"), IvParameterSpec(iv16))
        return cipher.doFinal(plain)
    }

    public actual fun decryptAes128(cipher: ByteArray, key16: ByteArray, iv16: ByteArray): ByteArray {
        val aes = Cipher.getInstance("AES/CBC/PKCS5Padding")
        aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(key16, "AES"), IvParameterSpec(iv16))
        return aes.doFinal(cipher)
    }

    public actual fun gzip(raw: ByteArray): ByteArray {
        if (raw.isEmpty()) return ByteArray(0)
        val baos = ByteArrayOutputStream(raw.size)
        GZIPOutputStream(baos).use { it.write(raw) }
        return baos.toByteArray()
    }
}
