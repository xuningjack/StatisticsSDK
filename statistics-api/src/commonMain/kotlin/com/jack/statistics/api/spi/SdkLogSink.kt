package com.jack.statistics.api.spi

import com.jack.statistics.api.model.TrackEvent

public enum class SdkLogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR
}

/**
 * SDK 内部日志、校验告警与调试实时流订阅接口（供 :statistics-debug 悬浮窗或宿主日志系统接入）。
 */
public interface SdkLogSink {
    public fun onLog(level: SdkLogLevel, tag: String, message: String)
    public fun onEventCaptured(event: TrackEvent, accepted: Boolean, reason: String? = null) {}
    public fun onSelfMonitorSnapshot(metrics: Map<String, Long>) {}
}
