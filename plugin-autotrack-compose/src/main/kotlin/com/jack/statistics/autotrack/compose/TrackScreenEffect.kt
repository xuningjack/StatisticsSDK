package com.jack.statistics.autotrack.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventValue

/**
 * Compose 声明式页面自动采集效应：适配任意路由栈（Navigation Compose / 自定义状态路由）。
 */
@Composable
public fun TrackScreenEffect(
    pageName: String,
    properties: Map<String, EventValue> = emptyMap()
) {
    LaunchedEffect(pageName) {
        StatisticsSDK.track("\$page_view") {
            putString("page_name", pageName)
            putString("container_type", "jetpack_compose")
            for ((k, v) in properties) {
                putValue(k, v)
            }
        }
    }
    DisposableEffect(pageName) {
        val enterTimeMs = android.os.SystemClock.elapsedRealtime()
        onDispose {
            val stayMs = (android.os.SystemClock.elapsedRealtime() - enterTimeMs).coerceAtLeast(0L)
            StatisticsSDK.track("\$page_leave") {
                putString("page_name", pageName)
                putString("container_type", "jetpack_compose")
                putLong("stay_duration_ms", stayMs)
            }
        }
    }
}
