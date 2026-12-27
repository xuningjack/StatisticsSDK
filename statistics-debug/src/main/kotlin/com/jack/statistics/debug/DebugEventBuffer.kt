package com.jack.statistics.debug

import com.jack.statistics.api.model.TrackEvent
import com.jack.statistics.api.spi.SdkLogLevel
import com.jack.statistics.api.spi.SdkLogSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

public data class DebugEventRecord(
    val eventName: String,
    val accepted: Boolean,
    val reason: String?,
    val timestampMs: Long,
    val propertiesPreview: String
)

/**
 * Debug 实时事件流与 SDK 自监控快照内存环形缓冲区（仅保留最近 200 条）。
 */
public class DebugEventBuffer(
    private val maxEntries: Int = 200
) : SdkLogSink {

    private val lock = Any()
    private val records = ArrayDeque<DebugEventRecord>(maxEntries)

    private val _eventsFlow = MutableStateFlow<List<DebugEventRecord>>(emptyList())
    public val eventsFlow: StateFlow<List<DebugEventRecord>> = _eventsFlow

    private val _monitorFlow = MutableStateFlow<Map<String, Long>>(emptyMap())
    public val monitorFlow: StateFlow<Map<String, Long>> = _monitorFlow

    override fun onLog(level: SdkLogLevel, tag: String, message: String) = Unit

    override fun onEventCaptured(event: TrackEvent, accepted: Boolean, reason: String?) {
        val preview = event.properties.entries.take(5).joinToString(", ") { "${it.key}=${it.value}" }
        val item = DebugEventRecord(
            eventName = event.eventName,
            accepted = accepted,
            reason = reason,
            timestampMs = event.calibratedTimeMs,
            propertiesPreview = preview
        )
        synchronized(lock) {
            if (records.size >= maxEntries) records.removeFirst()
            records.addLast(item)
            _eventsFlow.value = records.toList().reversed()
        }
    }

    override fun onSelfMonitorSnapshot(metrics: Map<String, Long>) {
        _monitorFlow.value = metrics
    }

    public fun clear() {
        synchronized(lock) {
            records.clear()
            _eventsFlow.value = emptyList()
        }
    }
}
