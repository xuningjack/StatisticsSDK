package com.jack.statistics.autotrack

import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority

/**
 * 跨平台前后台会话状态机（吸收 jackanalyse start/quit 会话采集逻辑）。
 */
public class SessionTracker {
    private var aliveCount: Int = 0
    private var foregroundStartMs: Long = 0L

    public fun onPageStarted(monotonicNowMs: Long) {
        if (aliveCount == 0) {
            foregroundStartMs = monotonicNowMs
            StatisticsSDK.notifyAppForeground()
            StatisticsSDK.track("\$app_start", EventPriority.NORMAL) {
                putLong("session_start_mono_ms", monotonicNowMs)
            }
        }
        aliveCount++
    }

    public fun onPageStopped(monotonicNowMs: Long) {
        if (aliveCount <= 0) return
        aliveCount--
        if (aliveCount == 0) {
            val durationMs = (monotonicNowMs - foregroundStartMs).coerceAtLeast(0L)
            StatisticsSDK.track("\$app_end", EventPriority.NORMAL) {
                putLong("session_duration_ms", durationMs)
            }
            StatisticsSDK.notifyAppBackground()
        }
    }
}
