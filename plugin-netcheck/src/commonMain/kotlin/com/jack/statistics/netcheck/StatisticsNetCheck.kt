package com.jack.statistics.netcheck

import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue

/**
 * 网络请求质量打点与全套主动诊断插件（完整覆盖 DNS / TCP Ping / ICMP Ping / Traceroute）：
 * - 接口质量打点 ($net_quality)
 * - 全量 DNS 解析 ($net_dns)
 * - 多次 TCP 握手探测 ($net_tcp_ping)
 * - 安全 ICMP Ping 及受限环境自动 TCP 降级 ($net_ping)
 * - 逐跳 TTL 路由追踪 ($net_traceroute)
 * - 快速综合诊断 ($net_diagnosis)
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

    /** 全量 DNS 解析（返回所有解析到的 IPv4/IPv6 地址与解析耗时），可选自动上报 $net_dns */
    public suspend fun dnsLookup(
        host: String,
        reportEvent: Boolean = true
    ): DnsLookupResult {
        val cleanHost = host.trim()
        if (!NetDiagUtils.isValidHost(cleanHost)) {
            return DnsLookupResult(cleanHost, emptyList(), -1L, false, "Invalid host syntax")
        }
        val result = PlatformNetDiagExecutor.dnsLookup(cleanHost)
        if (reportEvent) {
            StatisticsSDK.track("\$net_dns", EventPriority.NORMAL) {
                putString("diag_host", result.host)
                putStringList("resolved_ips", result.ips)
                putLong("dns_latency_ms", result.latencyMs)
                putBoolean("is_success", result.success)
                result.errorMessage?.let { putString("error_msg", it.take(256)) }
            }
        }
        return result
    }

    /** 多次 TCP 握手探测（类 Telnet 测速，统计丢包率及 min/avg/max RTT），可选自动上报 $net_tcp_ping */
    public suspend fun tcpPing(
        host: String,
        port: Int = 443,
        count: Int = 4,
        timeoutMs: Int = 3_000,
        reportEvent: Boolean = true
    ): TcpPingResult {
        val cleanHost = host.trim()
        val safeCount = count.coerceIn(1, 20)
        if (!NetDiagUtils.isValidHost(cleanHost)) {
            return TcpPingResult(cleanHost, port, null, safeCount, 0, 100.0, -1.0, -1.0, -1.0, emptyList(), "Invalid host syntax")
        }
        val result = PlatformNetDiagExecutor.tcpPing(cleanHost, port, safeCount, timeoutMs.coerceAtLeast(300))
        if (reportEvent) {
            StatisticsSDK.track("\$net_tcp_ping", EventPriority.NORMAL) {
                putString("diag_host", result.host)
                putLong("diag_port", result.port.toLong())
                result.resolvedIp?.let { putString("resolved_ip", it) }
                putLong("attempts", result.attempts.toLong())
                putLong("succeeded", result.succeeded.toLong())
                putDouble("packet_loss_pct", result.packetLossPercent)
                putDouble("min_rtt_ms", result.minRttMs)
                putDouble("avg_rtt_ms", result.avgRttMs)
                putDouble("max_rtt_ms", result.maxRttMs)
                result.errorMessage?.let { putString("error_msg", it.take(256)) }
            }
        }
        return result
    }

    /** 安全跨平台 Ping（优先 ICMP，受限 ROM/网络自动降级 TCP Ping），可选自动上报 $net_ping */
    public suspend fun ping(
        host: String,
        count: Int = 4,
        timeoutMs: Int = 3_000,
        fallbackTcpPort: Int = 443,
        reportEvent: Boolean = true
    ): PingResult {
        val cleanHost = host.trim()
        val safeCount = count.coerceIn(1, 10)
        if (!NetDiagUtils.isValidHost(cleanHost)) {
            return PingResult(cleanHost, null, safeCount, 0, 100.0, -1.0, -1.0, -1.0, PingMode.ICMP, "", "Invalid host syntax")
        }
        val result = PlatformNetDiagExecutor.ping(cleanHost, safeCount, timeoutMs.coerceAtLeast(500), fallbackTcpPort)
        if (reportEvent) {
            StatisticsSDK.track("\$net_ping", EventPriority.NORMAL) {
                putString("diag_host", result.host)
                result.resolvedIp?.let { putString("resolved_ip", it) }
                putString("ping_mode", result.mode.wireName)
                putLong("attempts", result.attempts.toLong())
                putLong("received", result.received.toLong())
                putDouble("packet_loss_pct", result.packetLossPercent)
                putDouble("min_rtt_ms", result.minRttMs)
                putDouble("avg_rtt_ms", result.avgRttMs)
                putDouble("max_rtt_ms", result.maxRttMs)
                result.errorMessage?.let { putString("error_msg", it.take(256)) }
            }
        }
        return result
    }

    /** 安全跨平台 Traceroute 逐跳路由追踪（默认上限 20 跳，最大 30 跳），可选自动上报 $net_traceroute */
    public suspend fun traceRoute(
        host: String,
        maxHops: Int = 20,
        timeoutMs: Int = 2_000,
        onHop: ((TraceRouteHop) -> Unit)? = null,
        reportEvent: Boolean = true
    ): TraceRouteResult {
        val cleanHost = host.trim()
        val safeMaxHops = maxHops.coerceIn(1, 30)
        if (!NetDiagUtils.isValidHost(cleanHost)) {
            return TraceRouteResult(cleanHost, null, safeMaxHops, false, emptyList(), 0L, "Invalid host syntax")
        }
        val result = PlatformNetDiagExecutor.traceRoute(cleanHost, safeMaxHops, timeoutMs.coerceAtLeast(500), onHop)
        if (reportEvent) {
            val hopSummary = result.hops.map { h ->
                val ipText = h.ip ?: "*"
                val rttText = h.rttMs?.let { "${it}ms" } ?: "timeout"
                "${h.hop}:$ipText($rttText)"
            }
            StatisticsSDK.track("\$net_traceroute", EventPriority.NORMAL) {
                putString("diag_host", result.host)
                result.targetIp?.let { putString("target_ip", it) }
                putLong("hop_count", result.hops.size.toLong())
                putBoolean("reached_target", result.reachedTarget)
                putLong("total_duration_ms", result.totalDurationMs)
                putStringList("hops", hopSummary)
                result.errorMessage?.let { putString("error_msg", it.take(256)) }
            }
        }
        return result
    }

    /** 主动执行 DNS 解析 + TCP 握手快速综合诊断，并自动产出标准诊断事件 ($net_diagnosis) */
    public suspend fun diagnoseAndTrack(
        host: String,
        port: Int = 443,
        timeoutMs: Int = 3_000,
        reportEvent: Boolean = true
    ): NetDiagnosisReport {
        val cleanHost = host.trim()
        val report = if (!NetDiagUtils.isValidHost(cleanHost)) {
            NetDiagnosisReport(cleanHost, port, null, emptyList(), -1L, -1L, false, "Invalid host syntax")
        } else {
            PlatformNetDiagExecutor.diagnose(cleanHost, port, timeoutMs)
        }
        if (reportEvent) {
            StatisticsSDK.track("\$net_diagnosis", EventPriority.NORMAL) {
                putString("diag_host", report.host)
                putLong("diag_port", report.port.toLong())
                report.resolvedIp?.let { putString("resolved_ip", it) }
                putStringList("resolved_ips", report.allResolvedIps)
                putLong("dns_latency_ms", report.dnsLatencyMs)
                putLong("tcp_latency_ms", report.tcpConnectLatencyMs)
                putBoolean("reachable", report.reachable)
                report.errorMessage?.let { putString("error_msg", it.take(256)) }
            }
        }
        return report
    }
}
