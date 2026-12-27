package com.jack.statistics.core.platform

import kotlinx.coroutines.flow.StateFlow

public data class PlatformDeviceSnapshot(
    val packageName: String,
    val os: String,
    val osVersion: String,
    val deviceBrand: String,
    val deviceModel: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val locale: String,
    val timezoneOffsetMin: Int
)

public enum class NetworkType(public val wireName: String, public val isWeak: Boolean = false) {
    WIFI("wifi", false),
    CELLULAR_5G("5g", false),
    CELLULAR_4G("4g", false),
    CELLULAR_3G("3g", true),
    CELLULAR_2G("2g", true),
    OFFLINE("offline", true),
    UNKNOWN("unknown", false)
}

/**
 * 跨平台端侧能力抽象：严格遵循隐私合规，仅在授权后读取基础展示字段与网络状态。
 */
public interface PlatformEnvironment {
    public val sourceTag: String
    public fun currentEpochMillis(): Long
    public fun monotonicElapsedMillis(): Long
    public fun randomUuid(): String
    public fun currentProcessName(): String
    public fun isMainProcess(): Boolean
    public fun defaultStorageDir(): String
    public fun collectSafeDeviceSnapshot(): PlatformDeviceSnapshot
    public val networkTypeFlow: StateFlow<NetworkType>
    public fun readKv(key: String): String?
    public fun writeKv(key: String, value: String?)
    public fun clearAllKv()
    public fun logPlatform(level: String, tag: String, message: String)
}

public expect fun createDefaultPlatformEnvironment(): PlatformEnvironment
