package com.jack.statistics.autotrack.compose

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.autotrack.ExposureJudge
import kotlinx.coroutines.delay

/**
 * Compose 低侵入声明式点击埋点 Modifier（内置防抖）。
 */
public fun Modifier.trackClick(
    elementId: String,
    pageName: String = "",
    debounceMs: Long = 500L,
    properties: Map<String, EventValue> = emptyMap(),
    onClick: () -> Unit
): Modifier = composed {
    var lastClickMs by remember(elementId) { mutableLongStateOf(0L) }
    clickable {
        val now = SystemClock.elapsedRealtime()
        if (now - lastClickMs >= debounceMs) {
            lastClickMs = now
            StatisticsSDK.track("\$ui_click", EventPriority.LOW_SAMPLEABLE) {
                putString("element_id", elementId)
                if (pageName.isNotEmpty()) putString("page_name", pageName)
                putString("container_type", "jetpack_compose")
                for ((k, v) in properties) {
                    putValue(k, v)
                }
            }
        }
        onClick()
    }
}

/**
 * Compose 列表复用感知曝光 Modifier（与 H5 曝光口径一致：默认可见 >=50% 且停留 >=500ms）。
 */
public fun Modifier.trackExposure(
    exposureKey: String,
    minVisibleRatio: Float = 0.5f,
    minStayMs: Long = 500L,
    properties: Map<String, EventValue> = emptyMap()
): Modifier = composed {
    val judge = remember(exposureKey, minVisibleRatio, minStayMs) {
        ExposureJudge(minVisibleRatio = minVisibleRatio, minStayMs = minStayMs)
    }
    var visibleRatio by remember(exposureKey) { mutableFloatStateOf(0f) }

    LaunchedEffect(exposureKey, visibleRatio >= minVisibleRatio) {
        if (visibleRatio >= minVisibleRatio) {
            judge.onVisibilitySample(exposureKey, visibleRatio, SystemClock.elapsedRealtime())
            if (minStayMs > 0L) delay(minStayMs)
            if (visibleRatio >= minVisibleRatio &&
                judge.onVisibilitySample(exposureKey, visibleRatio, SystemClock.elapsedRealtime())
            ) {
                StatisticsSDK.track("\$ui_exposure", EventPriority.LOW_SAMPLEABLE) {
                    putString("exposure_key", exposureKey)
                    putDouble("visible_ratio", visibleRatio.toDouble())
                    putString("container_type", "jetpack_compose")
                    for ((k, v) in properties) {
                        putValue(k, v)
                    }
                }
            }
        } else {
            judge.onVisibilitySample(exposureKey, visibleRatio, SystemClock.elapsedRealtime())
        }
    }

    DisposableEffect(exposureKey) {
        onDispose { judge.onDetached(exposureKey) }
    }

    onGloballyPositioned { coords ->
        val size = coords.size
        if (size.width <= 0 || size.height <= 0) {
            visibleRatio = 0f
        } else {
            val bounds = coords.boundsInWindow()
            val visibleArea = (bounds.width.coerceAtLeast(0f) * bounds.height.coerceAtLeast(0f))
            val totalArea = (size.width.toFloat() * size.height.toFloat())
            visibleRatio = (visibleArea / totalArea).coerceIn(0f, 1f)
        }
    }
}
