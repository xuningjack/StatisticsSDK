package com.jack.statistics.apm

import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue

/**
 * 跨平台冷/热启动与业务关键链路分段测速器（吸收 JackMetrics MetricsSpeedMeterTask）。
 */
public class SpeedMeterTask(
    public val taskName: String,
    private val clockMonotonicMs: () -> Long,
    startMonotonicMs: Long = clockMonotonicMs()
) {
    private val startMs: Long = startMonotonicMs
    private val steps: MutableMap<String, Long> = LinkedHashMap()
    private var reported: Boolean = false
    private var disabled: Boolean = false

    public fun recordStep(stepName: String, timeoutMs: Long = 30_000L): SpeedMeterTask = apply {
        if (disabled || reported) return@apply
        val elapsed = (clockMonotonicMs() - startMs).coerceAtLeast(0L)
        if (elapsed <= timeoutMs) {
            steps[stepName] = elapsed
        }
    }

    public fun disable() {
        disabled = true
    }

    public fun report(extraTags: Map<String, EventValue> = emptyMap()) {
        if (disabled || reported || steps.isEmpty()) return
        reported = true
        val totalMs = steps.values.maxOrNull() ?: 0L
        StatisticsSDK.track("\$apm_speed_meter", EventPriority.NORMAL) {
            putString("task_name", taskName)
            putLong("total_duration_ms", totalMs)
            for ((step, duration) in steps) {
                putLong("step_$step", duration)
            }
            for ((k, v) in extraTags) {
                putValue(k, v)
            }
        }
    }
}
