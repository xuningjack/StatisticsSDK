package com.jack.statistics.apm

import android.os.Debug
import android.os.Process
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android 自身进程内存与进程 CPU 时间周期采样器（零 /proc 越权扫描）。
 */
internal class AndroidResourceSampler(
    private val intervalMs: Long
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = scope.launch {
            while (isActive) {
                delay(intervalMs.coerceAtLeast(5_000L))
                collectOnce()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun collectOnce() {
        val rt = Runtime.getRuntime()
        val javaUsedKb = (rt.totalMemory() - rt.freeMemory()) / 1024L
        val javaMaxKb = rt.maxMemory() / 1024L
        val nativeAllocatedKb = Debug.getNativeHeapAllocatedSize() / 1024L
        val cpuMs = Process.getElapsedCpuTime()
        StatisticsSDK.track("\$apm_resource", EventPriority.LOW_SAMPLEABLE) {
            putLong("java_used_kb", javaUsedKb)
            putLong("java_max_kb", javaMaxKb)
            putLong("native_heap_kb", nativeAllocatedKb)
            putLong("process_cpu_ms", cpuMs)
        }
    }
}
