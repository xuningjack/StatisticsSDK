package com.jack.statistics.api.spi

/**
 * 广告标识实体（OAID / GAID / IDFA），由宿主在用户同意隐私政策后安全提供。
 */
public data class AdvertisingIdInfo(
    public val type: String,
    public val value: String
)

/**
 * 外部合规设备广告标识提供器，SDK 本体不主动读取硬件标识或申请额外系统权限。
 */
public fun interface DeviceIdProvider {
    public suspend fun fetchAdvertisingId(): AdvertisingIdInfo?
}
