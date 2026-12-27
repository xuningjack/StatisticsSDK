package com.jack.statistics.api.spi

/**
 * 可选请求签名器 SPI：由业务运行时注入签名逻辑，避免密钥硬编码在 SDK 内。
 */
public fun interface RequestSigner {
    public fun sign(body: ByteArray, timestampMs: Long): Map<String, String>
}
