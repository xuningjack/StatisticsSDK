package com.jack.statistics.sample

import android.app.Application
import com.jack.statistics.api.SdkConfig
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.StorageConfig
import com.jack.statistics.api.UploadConfig
import com.jack.statistics.api.model.PrivacyMode
import com.jack.statistics.api.model.StorageBackendType
import com.jack.statistics.api.spi.AdvertisingIdInfo
import com.jack.statistics.apm.ApmConfig
import com.jack.statistics.apm.StatisticsApmPlugin
import com.jack.statistics.autotrack.AutoTrackConfig
import com.jack.statistics.autotrack.AutoTrackPlugin
import com.jack.statistics.core.StatisticsCore
import com.jack.statistics.core.install

/**
 * 演示隐私合规两阶段初始化：
 * Application.onCreate 仅执行非阻塞 preInit()，不采集敏感信息、不建盘、不联网；
 * 待用户在界面点击同意隐私政策后再调用 setPrivacyMode(CONSENTED_FULL) + start()。
 */
class SampleApplication : Application() {

    lateinit var apmPlugin: StatisticsApmPlugin
        private set

    val mockReporter = MockCollectReporter()

    override fun onCreate() {
        super.onCreate()
        StatisticsCore.install(this)

        // 运行时动态生成或安全下发密钥（示例演示用，生产请由安全服务下发）
        val sampleAesKey16 = "StatisticsDemo16".encodeToByteArray()
        val sampleAesIv16 = "InitVector123456".encodeToByteArray()

        StatisticsSDK.preInit(
            SdkConfig(
                appId = "demo_kmp_app",
                appVersion = "1.0.0",
                channel = "google_play",
                serverUrl = "https://collect.example.com/v1/events",
                isDebug = true,
                initialPrivacyMode = PrivacyMode.UNCONSENTED_BASIC,
                storageConfig = StorageConfig(
                    backendType = StorageBackendType.LOGAN_MMAP,
                    encryptionKey16 = sampleAesKey16,
                    encryptionIv16 = sampleAesIv16
                ),
                uploadConfig = UploadConfig(
                    batchSizeThreshold = 5,
                    flushIntervalMs = 10_000L
                ),
                deviceIdProvider = {
                    // 仅在用户同意隐私政策后才会被回调执行
                    AdvertisingIdInfo(type = "gaid", value = "sample-gaid-0000-1111")
                }
            )
        )

        StatisticsSDK.addReporter(mockReporter)

        val autoTrack = AutoTrackPlugin(
            AutoTrackConfig(
                enableSessionTracking = true,
                enablePageViewTracking = true,
                enableClickTracking = false
            )
        )
        apmPlugin = StatisticsApmPlugin(
            ApmConfig(
                enableFpsSampler = true,
                enableResourceSampler = true,
                enableMainThreadLagMonitor = true
            )
        )
        StatisticsSDK.installPlugin(autoTrack)
        StatisticsSDK.installPlugin(apmPlugin)

        // 记录隐私同意前的冷启动阶段埋点（自动进入内存暂存队列）
        apmPlugin.startLaunchTrace("sample_cold_launch").recordStep("application_on_create")
    }
}
