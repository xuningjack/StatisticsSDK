package com.jack.statistics.autotrack

import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue

/**
 * Android View / RecyclerView 复用感知曝光追踪辅助器（与 H5 曝光口径一致）。
 */
public object AndroidViewExposureTracker {
    private val judge = ExposureJudge(minVisibleRatio = 0.5f, minStayMs = 500L)

    public fun bindViewExposure(
        view: View,
        exposureKey: String,
        properties: Map<String, EventValue> = emptyMap()
    ) {
        val scrollListener = ViewTreeObserver.OnScrollChangedListener {
            evaluate(view, exposureKey, properties)
        }
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.viewTreeObserver.addOnScrollChangedListener(scrollListener)
                evaluate(v, exposureKey, properties)
            }

            override fun onViewDetachedFromWindow(v: View) {
                v.viewTreeObserver.removeOnScrollChangedListener(scrollListener)
                judge.onDetached(exposureKey)
                v.removeOnAttachStateChangeListener(this)
            }
        }
        view.addOnAttachStateChangeListener(attachListener)
        if (view.isAttachedToWindow) {
            view.viewTreeObserver.addOnScrollChangedListener(scrollListener)
            evaluate(view, exposureKey, properties)
        }
    }

    private fun evaluate(view: View, exposureKey: String, properties: Map<String, EventValue>) {
        val ratio = computeVisibleRatio(view)
        val shouldEmit = judge.onVisibilitySample(
            exposureKey = exposureKey,
            visibleRatio = ratio,
            monotonicNowMs = SystemClock.elapsedRealtime()
        )
        if (shouldEmit) {
            StatisticsSDK.track("\$ui_exposure", EventPriority.LOW_SAMPLEABLE) {
                putString("exposure_key", exposureKey)
                putDouble("visible_ratio", ratio.toDouble())
                for ((k, v) in properties) {
                    putValue(k, v)
                }
            }
        }
    }

    private fun computeVisibleRatio(view: View): Float {
        if (!view.isShown || view.width <= 0 || view.height <= 0) return 0f
        val rect = Rect()
        if (!view.getGlobalVisibleRect(rect)) return 0f
        val visibleArea = rect.width().toFloat() * rect.height().toFloat()
        val totalArea = view.width.toFloat() * view.height.toFloat()
        return (visibleArea / totalArea).coerceIn(0f, 1f)
    }
}
