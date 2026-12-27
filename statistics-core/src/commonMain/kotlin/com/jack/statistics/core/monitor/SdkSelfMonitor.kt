package com.jack.statistics.core.monitor

import kotlin.concurrent.Volatile

/**
 * SDK 自监控指标聚合器：追踪队列溢出、校验丢弃、损坏帧跳过、上报成功/失败次数，
 * 可通过 StatisticsSDK.getSelfMonitorSnapshot() 读取或周期性产出 $_sdk_health 监控事件。
 */
public class SdkSelfMonitor {
    private val counters: MutableMap<String, Long> = LinkedHashMap()

    @Volatile
    private var snapshotCache: Map<String, Long> = emptyMap()

    public fun increment(metricName: String, delta: Long = 1L) {
        val next = (counters[metricName] ?: 0L) + delta
        counters[metricName] = next
        snapshotCache = counters.toMap()
    }

    public fun snapshot(): Map<String, Long> = snapshotCache

    public fun reset() {
        counters.clear()
        snapshotCache = emptyMap()
    }

    public companion object {
        public const val EVENTS_ACCEPTED: String = "events_accepted"
        public const val EVENTS_INVALID_DROPPED: String = "events_invalid_dropped"
        public const val EVENTS_SAMPLED_OUT: String = "events_sampled_out"
        public const val EVENTS_DEDUP_DROPPED: String = "events_dedup_dropped"
        public const val EVENTS_INTERCEPTED_DROPPED: String = "events_intercepted_dropped"
        public const val QUEUE_OVERFLOW_DROPPED: String = "queue_overflow_dropped"
        public const val STORAGE_WRITE_ERRORS: String = "storage_write_errors"
        public const val STORAGE_CORRUPTED_FRAMES: String = "storage_corrupted_frames"
        public const val STORAGE_DEGRADED_TO_MEMORY: String = "storage_degraded_to_memory"
        public const val UPLOAD_BATCH_SUCCESS: String = "upload_batch_success"
        public const val UPLOAD_BATCH_RETRYABLE_FAIL: String = "upload_batch_retryable_fail"
        public const val UPLOAD_BATCH_PERMANENT_FAIL: String = "upload_batch_permanent_fail"
    }
}
