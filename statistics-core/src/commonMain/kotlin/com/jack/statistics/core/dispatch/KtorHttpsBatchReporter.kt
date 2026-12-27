package com.jack.statistics.core.dispatch

import com.jack.statistics.api.model.EventBatchPayload
import com.jack.statistics.api.spi.EventReporter
import com.jack.statistics.api.spi.ReportResult
import com.jack.statistics.api.spi.RequestSigner
import com.jack.statistics.core.storage.logan.LoganCryptoCompressor
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * 默认自研 HTTPS 批量上报器：
 * - 非 Debug 强制校验证书与 https:// 协议
 * - 超过阈值自动开启 GZIP 请求体压缩
 * - 支持外部 RequestSigner 运行时签名（零硬编码密钥）
 * - 自动提取服务端响应时间戳用于 TimeCalibrator 校准
 */
public class KtorHttpsBatchReporter(
    private val endpointProvider: () -> String,
    private val isDebug: Boolean,
    private val gzipMinBytes: Int = 1024,
    private val requestSigner: RequestSigner? = null,
    private val httpClient: HttpClient = HttpClient(),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) : EventReporter {

    override val name: String = "KtorHttpsBatchReporter"

    override suspend fun report(payload: EventBatchPayload): ReportResult {
        val url = endpointProvider().trim()
        if (url.isEmpty()) {
            return ReportResult.PermanentFailure(code = -1, message = "Empty serverUrl")
        }
        if (!isDebug && !url.startsWith("https://", ignoreCase = true)) {
            return ReportResult.PermanentFailure(
                code = -2,
                message = "Insecure HTTP blocked in release mode: $url"
            )
        }

        val rawBytes = json.encodeToString(payload).encodeToByteArray()
        val useGzip = rawBytes.size >= gzipMinBytes
        val wireBody = if (useGzip) LoganCryptoCompressor.gzip(rawBytes) else rawBytes
        val signHeaders = requestSigner?.sign(wireBody, payload.sentAtMs).orEmpty()

        return runCatching {
            val response = httpClient.post(url) {
                contentType(ContentType.Application.Json)
                if (useGzip) {
                    header(HttpHeaders.ContentEncoding, "gzip")
                }
                header("X-SDK-Version", payload.sdkVersion)
                for ((k, v) in signHeaders) {
                    header(k, v)
                }
                setBody(wireBody)
            }
            val code = response.status.value
            val bodyText = runCatching { response.bodyAsText() }.getOrDefault("")
            val serverTimeMs = extractServerTime(bodyText, response.headers["X-Server-Time-Ms"])
            when (code) {
                in 200..299 -> ReportResult.Success(serverTimeMs = serverTimeMs)
                429, in 500..599 -> {
                    val retryAfterSec = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()
                    ReportResult.RetryableFailure(
                        code = code,
                        message = "Server temporary error ($code)",
                        retryAfterMs = retryAfterSec?.times(1000L)
                    )
                }
                in 400..499 -> ReportResult.PermanentFailure(
                    code = code,
                    message = "Client payload rejected ($code): ${bodyText.take(120)}"
                )
                else -> ReportResult.RetryableFailure(code = code, message = "Unexpected HTTP $code")
            }
        }.getOrElse { error ->
            ReportResult.RetryableFailure(
                code = -100,
                message = error.message ?: "Network error"
            )
        }
    }

    private fun extractServerTime(bodyText: String, headerValue: String?): Long? {
        headerValue?.toLongOrNull()?.let { return it }
        if (bodyText.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(bodyText).jsonObject
            obj["server_time_ms"]?.jsonPrimitive?.longOrNull
        }.getOrNull()
    }
}
