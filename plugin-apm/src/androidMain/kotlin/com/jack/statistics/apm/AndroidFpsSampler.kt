package com.jack.statistics.apm

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import kotlin.concurrent.Volatile

/**
 * Android Choreographer 实时帧率与掉帧率采样器（仅在主线程轻量计数，按窗口汇总上报）。
 */
internal class AndroidFpsSampler {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var running = false
    private var windowStartNs = 0L
    private var frameCount = 0
    private var jankFrames = 0
    private var lastFrameNs = 0L

    @Volatile
    var latestFps: Double = 60.0
        private set

    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (windowStartNs == 0L) {
                windowStartNs = frameTimeNanos
                lastFrameNs = frameTimeNanos
            } else {
                val frameGapMs = (frameTimeNanos - lastFrameNs) / 1_000_000L
                if (frameGapMs > 32L) {
                    jankFrames++
                }
                lastFrameNs = frameTimeNanos
                frameCount++
                val windowElapsedNs = frameTimeNanos - windowStartNs
                if (windowElapsedNs >= 5_000_000_000L) {
                    val fps = (frameCount * 1_000_000_000.0) / windowElapsedNs.toDouble()
                    latestFps = fps.coerceIn(0.0, 120.0)
                    StatisticsSDK.track("\$apm_fps", EventPriority.LOW_SAMPLEABLE) {
                        putDouble("fps", latestFps)
                        putLong("jank_frames", jankFrames.toLong())
                        putLong("sampled_frames", frameCount.toLong())
                    }
                    windowStartNs = frameTimeNanos
                    frameCount = 0
                    jankFrames = 0
                }
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun start() {
        mainHandler.post {
            if (running) return@post
            running = true
            windowStartNs = 0L
            frameCount = 0
            jankFrames = 0
            Choreographer.getInstance().postFrameCallback(callback)
        }
    }

    fun stop() {
        mainHandler.post {
            running = false
            Choreographer.getInstance().removeFrameCallback(callback)
        }
    }
}
