package com.jack.statistics.core.dispatch

import com.jack.statistics.api.model.EventBatchPayload
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.spi.EventReporter
import com.jack.statistics.api.spi.ReportResult
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 可选 PostHog 标准 /batch/ 协议兼容上报器（零额外 SDK 依赖，跨 Android/iOS 通用）。
 */
public class PostHogBatchReporter(
    private val hostUrl: String,
    private val apiKey: String,
    private val httpClient: HttpClient = HttpClient(),
    private val json: Json = Json { encodeDefaults = true }
) : EventReporter {

    override val name: String = "PostHogBatchReporter"

    override suspend fun report(payload: EventBatchPayload): ReportResult {
        if (!hostUrl.startsWith("https://", ignoreCase = true)) {
            return ReportResult.PermanentFailure(-2, "PostHog host must use HTTPS")
        }
        val bodyJson = buildJsonObject {
            put("api_key", apiKey)
            put("batch", buildJsonArray {
                for (evt in payload.events) {
                    add(buildJsonObject {
                        put("event", evt.eventName)
                        put("distinct_id", evt.userId ?: evt.distinctId)
                        put("timestamp", evt.calibratedTimeMs)
                        put("properties", buildJsonObject {
                            put("\$lib", "statistics-kmp")
                            put("\$lib_version", payload.sdkVersion)
                            put("\$os", payload.common.os)
                            put("\$os_version", payload.common.osVersion)
                            put("\$app_version", payload.common.appVersion)
                            put("\$channel", payload.common.channel)
                            for ((k, v) in evt.properties) {
                                when (v) {
                                    is EventValue.Str -> put(k, v.value)
                                    is EventValue.Int64 -> put(k, v.value)
                                    is EventValue.Float64 -> put(k, v.value)
                                    is EventValue.Bool -> put(k, v.value)
                                    is EventValue.StrArray -> put(k, JsonArray(v.value.map { JsonPrimitive(it) }))
                                }
                            }
                        })
                    })
                }
            })
        }
        val endpoint = "${hostUrl.trimEnd('/')}/batch/"
        return runCatching {
            val response = httpClient.post(endpoint) {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), bodyJson))
            }
            when (val code = response.status.value) {
                in 200..299 -> ReportResult.Success()
                429, in 500..599 -> ReportResult.RetryableFailure(code, "PostHog retryable error $code")
                else -> ReportResult.PermanentFailure(code, "PostHog rejected batch $code")
            }
        }.getOrElse {
            ReportResult.RetryableFailure(-100, it.message ?: "PostHog network error")
        }
    }
}
