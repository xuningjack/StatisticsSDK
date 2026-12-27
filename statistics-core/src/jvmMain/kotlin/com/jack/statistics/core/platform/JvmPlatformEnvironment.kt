package com.jack.statistics.core.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * JVM 平台环境实现（用于跨平台公共单测与服务端/桌面端调试）。
 */
public class JvmPlatformEnvironment(
    private val baseStorageDir: String = File(System.getProperty("java.io.tmpdir"), "statistics_logan_jvm").absolutePath,
    private val processName: String = "jvm_main",
    private val mainProcess: Boolean = true
) : PlatformEnvironment {

    override val sourceTag: String = "native_jvm"

    private val kvStore = LinkedHashMap<String, String>()
    private val _networkFlow = MutableStateFlow(NetworkType.WIFI)
    override val networkTypeFlow: StateFlow<NetworkType> = _networkFlow

    public fun setNetworkTypeForTest(type: NetworkType) {
        _networkFlow.value = type
    }

    override fun currentEpochMillis(): Long = System.currentTimeMillis()

    override fun monotonicElapsedMillis(): Long = System.nanoTime() / 1_000_000L

    override fun randomUuid(): String = UUID.randomUUID().toString()

    override fun currentProcessName(): String = processName

    override fun isMainProcess(): Boolean = mainProcess

    override fun defaultStorageDir(): String = baseStorageDir

    override fun collectSafeDeviceSnapshot(): PlatformDeviceSnapshot {
        val locale = Locale.getDefault()
        return PlatformDeviceSnapshot(
            packageName = "com.jack.statistics.jvm",
            os = "jvm",
            osVersion = System.getProperty("java.version") ?: "17",
            deviceBrand = "jvm",
            deviceModel = System.getProperty("os.name") ?: "unknown",
            screenWidth = 1080,
            screenHeight = 1920,
            locale = "${locale.language}-${locale.country}",
            timezoneOffsetMin = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        )
    }

    override fun readKv(key: String): String? = kvStore[key]

    override fun writeKv(key: String, value: String?) {
        if (value == null) kvStore.remove(key) else kvStore[key] = value
    }

    override fun clearAllKv() {
        kvStore.clear()
    }

    override fun logPlatform(level: String, tag: String, message: String) {
        println("[$level][$tag] $message")
    }
}

public actual fun createDefaultPlatformEnvironment(): PlatformEnvironment = JvmPlatformEnvironment()
