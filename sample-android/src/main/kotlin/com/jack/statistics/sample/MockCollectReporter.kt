package com.jack.statistics.sample

import com.jack.statistics.api.model.EventBatchPayload
import com.jack.statistics.api.spi.EventReporter
import com.jack.statistics.api.spi.ReportResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 进程内回环验证上报器：无需真实远程服务器即可在 Sample UI 中直观查看完整批量上报 JSON 与服务端时间校准效果。
 */
class MockCollectReporter : EventReporter {
    override val name: String = "MockCollectReporter"

    private val json = Json { prettyPrint = true; encodeDefaults = true }
    private val _uploadedLogs = MutableStateFlow<List<String>>(emptyList())
    val uploadedLogs: StateFlow<List<String>> = _uploadedLogs

    override suspend fun report(payload: EventBatchPayload): ReportResult {
        val summary = "Batch(${payload.events.size} events, calibrated=${payload.timeCalibrated}, os=${payload.common.os}): " +
            payload.events.joinToString { it.eventName }
        val pretty = json.encodeToString(payload).take(800)
        _uploadedLogs.value = (listOf("$summary\n$pretty") + _uploadedLogs.value).take(20)
        return ReportResult.Success(serverTimeMs = System.currentTimeMillis())
    }
}
