package com.jack.statistics.core.platform

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.jack.statistics.api.AndroidContextHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Android 端侧合规环境实现：
 * - 零敏感权限申请、零硬件唯一标识 (IMEI/MAC/SSID/BSSID) 采集、零已安装应用列表扫描
 * - 使用 ConnectivityManager.NetworkCallback 监听网络状态（不调用已废弃的 Telephony 敏感接口）
 */
public class AndroidPlatformEnvironment(
    private val app: Application
) : PlatformEnvironment {

    override val sourceTag: String = "native_android"

    private val prefs by lazy {
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _networkFlow = MutableStateFlow(NetworkType.UNKNOWN)
    override val networkTypeFlow: StateFlow<NetworkType> = _networkFlow

    private val networkCallbackRegistered = lazy {
        registerNetworkCallbackSafely()
    }

    override fun currentEpochMillis(): Long = System.currentTimeMillis()

    override fun monotonicElapsedMillis(): Long = SystemClock.elapsedRealtime()

    override fun randomUuid(): String = UUID.randomUUID().toString()

    override fun currentProcessName(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Application.getProcessName()
        }
        val pid = Process.myPid()
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val proc = am?.runningAppProcesses?.firstOrNull { it.pid == pid }
        return proc?.processName ?: app.packageName
    }

    override fun isMainProcess(): Boolean = currentProcessName() == app.packageName

    override fun defaultStorageDir(): String =
        File(app.filesDir, "statistics_logan").absolutePath

    override fun collectSafeDeviceSnapshot(): PlatformDeviceSnapshot {
        // 仅在隐私授权后的 start() 阶段激活网络监听与基础展示属性采集
        networkCallbackRegistered.value
        val dm = app.resources.displayMetrics
        val locale = Locale.getDefault()
        val tzOffsetMin = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        return PlatformDeviceSnapshot(
            packageName = app.packageName,
            os = "android",
            osVersion = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString(),
            deviceBrand = Build.BRAND ?: "unknown",
            deviceModel = Build.MODEL ?: "unknown",
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            locale = "${locale.language}-${locale.country}",
            timezoneOffsetMin = tzOffsetMin
        )
    }

    override fun readKv(key: String): String? = prefs.getString(key, null)

    override fun writeKv(key: String, value: String?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(key) else editor.putString(key, value)
        editor.apply()
    }

    override fun clearAllKv() {
        prefs.edit().clear().apply()
    }

    override fun logPlatform(level: String, tag: String, message: String) {
        when (level) {
            "ERROR" -> Log.e(tag, message)
            "WARN" -> Log.w(tag, message)
            "INFO" -> Log.i(tag, message)
            else -> Log.d(tag, message)
        }
    }

    private fun registerNetworkCallbackSafely(): Boolean {
        return runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            _networkFlow.value = resolveCurrentNetwork(cm)
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _networkFlow.value = resolveCurrentNetwork(cm)
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    _networkFlow.value = mapCapabilities(capabilities)
                }

                override fun onLost(network: Network) {
                    _networkFlow.value = resolveCurrentNetwork(cm)
                }
            })
            true
        }.getOrDefault(false)
    }

    private fun resolveCurrentNetwork(cm: ConnectivityManager): NetworkType {
        val active = cm.activeNetwork ?: return NetworkType.OFFLINE
        val caps = cm.getNetworkCapabilities(active) ?: return NetworkType.UNKNOWN
        return mapCapabilities(caps)
    }

    private fun mapCapabilities(caps: NetworkCapabilities): NetworkType {
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkType.OFFLINE
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                if (caps.linkDownstreamBandwidthKbps in 1..2048) {
                    NetworkType.CELLULAR_3G
                } else {
                    NetworkType.CELLULAR_4G
                }
            }
            else -> NetworkType.UNKNOWN
        }
    }

    private companion object {
        const val PREFS_NAME = "com.jack.statistics.kv"
    }
}

public actual fun createDefaultPlatformEnvironment(): PlatformEnvironment =
    AndroidPlatformEnvironment(AndroidContextHolder.requireApplication())
