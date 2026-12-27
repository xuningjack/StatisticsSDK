package com.jack.statistics.apm

import android.os.SystemClock
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 标准显式 OkHttp 流量与大图监控拦截器（低侵入，零字节码黑盒插桩，吸收 JackMetrics BigImageMonitor）。
 */
public class OkHttpTrafficAndBigImageInterceptor(
    private val bigImageThresholdBytes: Long = 512 * 1024L
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val startMs = SystemClock.elapsedRealtime()
        val reqBytes = runCatching { request.body?.contentLength() ?: 0L }.getOrDefault(0L).coerceAtLeast(0L)

        val response = chain.proceed(request)
        val latencyMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
        val respBytes = response.body?.contentLength()?.coerceAtLeast(0L) ?: 0L
        val contentType = response.header("Content-Type").orEmpty()
        val sanitizedUrl = "${request.url.scheme}://${request.url.host}${request.url.encodedPath}"

        StatisticsSDK.track("\$apm_net_traffic", EventPriority.LOW_SAMPLEABLE) {
            putString("url_path", sanitizedUrl)
            putString("method", request.method)
            putLong("status_code", response.code.toLong())
            putLong("latency_ms", latencyMs)
            putLong("rx_bytes", respBytes)
            putLong("tx_bytes", reqBytes)
        }

        if (contentType.startsWith("image/", ignoreCase = true) && respBytes >= bigImageThresholdBytes) {
            StatisticsSDK.track("\$apm_big_image", EventPriority.NORMAL) {
                putString("image_url", sanitizedUrl)
                putString("mime_type", contentType)
                putLong("image_bytes", respBytes)
                putLong("threshold_bytes", bigImageThresholdBytes)
            }
        }
        return response
    }
}
