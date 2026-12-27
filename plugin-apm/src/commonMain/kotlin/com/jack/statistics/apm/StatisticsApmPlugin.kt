package com.jack.statistics.apm

import com.jack.statistics.api.SdkConfig
import com.jack.statistics.api.model.PrivacyMode
import com.jack.statistics.api.spi.StatisticsPlugin

public data class ApmConfig(
    public val enableFpsSampler: Boolean = true,
    public val enableResourceSampler: Boolean = true,
    public val enableMainThreadLagMonitor: Boolean = true,
    public val resourceSampleIntervalMs: Long = 30_000L,
    public val lagThresholdMs: Long = 300L,
    public val bigImageThresholdBytes: Long = 512 * 1024L
)

public expect class PlatformApmController(config: ApmConfig) {
    public fun start()
    public fun stop()
    public fun currentMonotonicMs(): Long
    public fun latestFps(): Double
}

/**
 * APM 性能观测插件（启动测速、FPS、自身进程内存/CPU、主线程卡顿、显式网络流量与大图告警）。
 */
public class StatisticsApmPlugin(
    public val apmConfig: ApmConfig = ApmConfig()
) : StatisticsPlugin {

    override val name: String = "StatisticsApmPlugin"
    private val controller = PlatformApmController(apmConfig)
    private var launchTask: SpeedMeterTask? = null

    override fun onInstall(config: SdkConfig, privacyMode: PrivacyMode) {
        if (privacyMode == PrivacyMode.CONSENTED_FULL) {
            controller.start()
        }
    }

    override fun onPrivacyModeChanged(mode: PrivacyMode) {
        when (mode) {
            PrivacyMode.CONSENTED_FULL -> controller.start()
            PrivacyMode.OPT_OUT, PrivacyMode.UNCONSENTED_BASIC -> controller.stop()
        }
    }

    override fun onShutdown() {
        controller.stop()
    }

    public fun startLaunchTrace(name: String = "app_cold_launch"): SpeedMeterTask {
        val task = SpeedMeterTask(name, clockMonotonicMs = { controller.currentMonotonicMs() })
        launchTask = task
        return task
    }

    public fun recordLaunchStep(stepName: String) {
        launchTask?.recordStep(stepName)
    }

    public fun finishLaunchTrace() {
        launchTask?.report()
    }

    public fun createSpeedMeter(taskName: String): SpeedMeterTask =
        SpeedMeterTask(taskName, clockMonotonicMs = { controller.currentMonotonicMs() })

    public fun getLatestFps(): Double = controller.latestFps()
}
