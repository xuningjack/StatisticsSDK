package com.jack.statistics.core.platform

import kotlinx.cinterop.useContents
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSDate
import platform.Foundation.NSLocale
import platform.Foundation.NSLog
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTimeZone
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.currentLocale
import platform.Foundation.localTimeZone
import platform.Foundation.localeIdentifier
import platform.Foundation.secondsFromGMT
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIDevice
import platform.UIKit.UIScreen

/**
 * iOS 原生端侧合规环境实现（基于 Foundation / UIKit）。
 */
public class IosPlatformEnvironment : PlatformEnvironment {
    override val sourceTag: String = "native_ios"

    private val defaults = NSUserDefaults.standardUserDefaults
    private val _networkFlow = MutableStateFlow(NetworkType.WIFI)
    override val networkTypeFlow: StateFlow<NetworkType> = _networkFlow

    public fun updateNetworkType(type: NetworkType) {
        _networkFlow.value = type
    }

    override fun currentEpochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    override fun monotonicElapsedMillis(): Long =
        (NSProcessInfo.processInfo.systemUptime * 1000.0).toLong()

    override fun randomUuid(): String = NSUUID().UUIDString

    override fun currentProcessName(): String = NSProcessInfo.processInfo.processName

    override fun isMainProcess(): Boolean = true

    override fun defaultStorageDir(): String {
        val dirs = NSSearchPathForDirectoriesInDomains(
            NSApplicationSupportDirectory,
            NSUserDomainMask,
            true
        )
        val base = dirs.firstOrNull() as? String ?: "/tmp"
        return "$base/statistics_logan"
    }

    override fun collectSafeDeviceSnapshot(): PlatformDeviceSnapshot {
        val device = UIDevice.currentDevice
        val bounds = UIScreen.mainScreen.bounds
        val scale = UIScreen.mainScreen.scale
        val (w, h) = bounds.useContents {
            (size.width * scale).toInt() to (size.height * scale).toInt()
        }
        val tzOffsetMin = (NSTimeZone.localTimeZone.secondsFromGMT / 60L).toInt()
        return PlatformDeviceSnapshot(
            packageName = NSBundle.mainBundle.bundleIdentifier ?: "unknown",
            os = "ios",
            osVersion = device.systemVersion,
            deviceBrand = "Apple",
            deviceModel = device.model,
            screenWidth = w,
            screenHeight = h,
            locale = NSLocale.currentLocale.localeIdentifier,
            timezoneOffsetMin = tzOffsetMin
        )
    }

    override fun readKv(key: String): String? = defaults.stringForKey(KEY_PREFIX + key)

    override fun writeKv(key: String, value: String?) {
        if (value == null) {
            defaults.removeObjectForKey(KEY_PREFIX + key)
        } else {
            defaults.setObject(value, forKey = KEY_PREFIX + key)
        }
    }

    override fun clearAllKv() {
        val dict = defaults.dictionaryRepresentation()
        for (k in dict.keys) {
            val keyStr = k as? String ?: continue
            if (keyStr.startsWith(KEY_PREFIX)) {
                defaults.removeObjectForKey(keyStr)
            }
        }
    }

    override fun logPlatform(level: String, tag: String, message: String) {
        NSLog("[%@] [%@] %@", level, tag, message)
    }

    private companion object {
        const val KEY_PREFIX = "com.jack.statistics.kv."
    }
}

public actual fun createDefaultPlatformEnvironment(): PlatformEnvironment = IosPlatformEnvironment()
