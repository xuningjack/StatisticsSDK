package com.jack.statistics.api.spi

/**
 * 远程灰度配置模型：支持线上无需发版一键降级、调整采样率或切换上报地址。
 */
public data class RemoteSdkConfig(
    public val enabled: Boolean = true,
    public val serverUrlOverride: String? = null,
    public val eventSamplingOverrides: Map<String, Double> = emptyMap(),
    public val blockedEvents: Set<String> = emptySet(),
    public val flushIntervalMsOverride: Long? = null
)

public fun interface RemoteConfigProvider {
    public suspend fun fetchRemoteConfig(): RemoteSdkConfig?
}
