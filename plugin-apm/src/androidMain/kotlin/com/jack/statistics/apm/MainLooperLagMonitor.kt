package com.jack.statistics.apm

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Printer
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority

/**
 * 主线程 Looper 消息耗时卡顿监测器（吸收 JackMetrics LaggyLooperPrinter 思想）。
 */
internal class MainLooperLagMonitor(
    private val lagThresholdMs: Long
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dispatchStartMs: Long = 0L
    private var currentMessageHeader: String = ""

    private val printer = Printer { msg ->
        if (msg.startsWith(">>>>> Dispatching to")) {
            dispatchStartMs = SystemClock.elapsedRealtime()
            currentMessageHeader = msg.take(120)
        } else if (msg.startsWith("<<<<< Finished to") && dispatchStartMs > 0L) {
            val costMs = SystemClock.elapsedRealtime() - dispatchStartMs
            dispatchStartMs = 0L
            if (costMs >= lagThresholdMs) {
                StatisticsSDK.track("\$apm_ui_lag", EventPriority.LOW_SAMPLEABLE) {
                    putLong("lag_duration_ms", costMs)
                    putString("looper_msg", currentMessageHeader)
                }
            }
        }
    }

    fun start() {
        mainHandler.post {
            Looper.getMainLooper().setMessageLogging(printer)
        }
    }

    fun stop() {
        mainHandler.post {
            Looper.getMainLooper().setMessageLogging(null)
        }
    }
}
