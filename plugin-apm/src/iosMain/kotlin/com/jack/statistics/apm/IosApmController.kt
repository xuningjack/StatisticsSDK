package com.jack.statistics.apm

import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.Foundation.NSProcessInfo

/**
 * iOS 原生 APM 控制器（基于 NSProcessInfo 单调时钟与资源采样）。
 */
public actual class PlatformApmController actual constructor(
    private val config: ApmConfig
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var resourceJob: Job? = null

    public actual fun start() {
        if (config.enableResourceSampler && resourceJob == null) {
            resourceJob = scope.launch {
                while (isActive) {
                    delay(config.resourceSampleIntervalMs.coerceAtLeast(5_000L))
                    val totalMemKb = (NSProcessInfo.processInfo.physicalMemory / 1024uL).toLong()
                    StatisticsSDK.track("\$apm_resource", EventPriority.LOW_SAMPLEABLE) {
                        putLong("device_physical_mem_kb", totalMemKb)
                        putLong("active_processors", NSProcessInfo.processInfo.activeProcessorCount.toLong())
                    }
                }
            }
        }
    }

    public actual fun stop() {
        resourceJob?.cancel()
        resourceJob = null
    }

    public actual fun currentMonotonicMs(): Long =
        (NSProcessInfo.processInfo.systemUptime * 1000.0).toLong()

    public actual fun latestFps(): Double = 60.0
}
