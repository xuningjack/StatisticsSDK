package com.jack.statistics.apm

import android.os.SystemClock

public actual class PlatformApmController actual constructor(
    private val config: ApmConfig
) {
    private val fpsSampler = AndroidFpsSampler()
    private val resourceSampler = AndroidResourceSampler(config.resourceSampleIntervalMs)
    private val lagMonitor = MainLooperLagMonitor(config.lagThresholdMs)

    public actual fun start() {
        if (config.enableFpsSampler) fpsSampler.start()
        if (config.enableResourceSampler) resourceSampler.start()
        if (config.enableMainThreadLagMonitor) lagMonitor.start()
    }

    public actual fun stop() {
        fpsSampler.stop()
        resourceSampler.stop()
        lagMonitor.stop()
    }

    public actual fun currentMonotonicMs(): Long = SystemClock.elapsedRealtime()

    public actual fun latestFps(): Double = fpsSampler.latestFps
}
