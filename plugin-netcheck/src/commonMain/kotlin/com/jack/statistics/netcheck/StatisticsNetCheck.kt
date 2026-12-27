package com.jack.statistics.netcheck

import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue

/**
 * 网络请求质量打点与主动连通性诊断插件（吸收 DfgaSDK NetCheck / uploadNetCorrect / uploadNetError）。
 */
public object StatisticsNetCheck {

    /** 记录单次业务网络请求的正常或异常质量指标 ($net_quality) */
    public fun trackNetQuality(
        urlPath: String,
        statusCode: Int,
        latencyMs: Long,
        errorCode: String? = null,
        netLib: String = "okhttp",
        extra: Map<String, EventValue> = emptyMap()
    ) {
        val isSuccess = statusCode in 200..399 && errorCode.isNullOrEmpty()
        StatisticsSDK.track(
            eventName = "\$net_quality",
            priority = if (isSuccess) EventPriority.LOW_SAMPLEABLE else EventPriority.NORMAL
        ) {
            putString("url_path", urlPath.take(512))
            putLong("status_code", statusCode.toLong())
            putLong("latency_ms", latencyMs.coerceAtLeast(0L))
            putBoolean("is_success", isSuccess)
            putString("net_lib", netLib)
            errorCode?.let { putString("error_code", it) }
            for ((k, v) in extra) {
                putValue(k, v)
            }
        }
    }

    /** 主动执行 DNS 解析 + TCP 握手诊断，并自动产出标准诊断事件 ($net_diagnosis) */
    public suspend fun diagnoseAndTrack(
        host: String,
        port: Int = 443,
        timeoutMs: Int = 3_000,
        reportEvent: Boolean = true
    ): NetDiagnosisReport {
        val report = PlatformNetDiagExecutor.diagnose(host, port, timeoutMs)
        if (reportEvent) {
            StatisticsSDK.track("\$net_diagnosis", EventPriority.NORMAL) {
                putString("diag_host", report.host)
                putLong("diag_port", report.port.toLong())
                report.resolvedIp?.let { putString("resolved_ip", it) }
                putLong("dns_latency_ms", report.dnsLatencyMs)
                putLong("tcp_latency_ms", report.tcpConnectLatencyMs)
                putBoolean("reachable", report.reachable)
                report.errorMessage?.let { putString("error_msg", it.take(256)) }
            }
        }
        return report
    }
}
