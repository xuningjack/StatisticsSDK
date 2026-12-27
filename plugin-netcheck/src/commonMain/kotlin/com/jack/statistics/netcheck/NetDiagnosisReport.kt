package com.jack.statistics.netcheck

public enum class PingMode(public val wireName: String) {
    ICMP("icmp"),
    TCP_FALLBACK("tcp_fallback")
}

/**
 * 全量 DNS 解析诊断结果（吸收原 DfgaSDK DomainUtils 能力）。
 */
public data class DnsLookupResult(
    public val host: String,
    public val ips: List<String>,
    public val latencyMs: Long,
    public val success: Boolean,
    public val errorMessage: String? = null
)

/**
 * 多次 TCP 端口握手探测结果（吸收原 DfgaSDK NetTelnet 能力）。
 */
public data class TcpPingResult(
    public val host: String,
    public val port: Int,
    public val resolvedIp: String?,
    public val attempts: Int,
    public val succeeded: Int,
    public val packetLossPercent: Double,
    public val minRttMs: Double,
    public val avgRttMs: Double,
    public val maxRttMs: Double,
    public val rttSamplesMs: List<Long>,
    public val errorMessage: String? = null
)

/**
 * ICMP Ping 诊断结果（支持受限环境自动降级 TCP Ping，吸收原 DfgaSDK PingGameServerUtils 能力）。
 */
public data class PingResult(
    public val host: String,
    public val resolvedIp: String?,
    public val attempts: Int,
    public val received: Int,
    public val packetLossPercent: Double,
    public val minRttMs: Double,
    public val avgRttMs: Double,
    public val maxRttMs: Double,
    public val mode: PingMode,
    public val rawSummary: String = "",
    public val errorMessage: String? = null
)

/**
 * Traceroute 单跳路由结果。
 */
public data class TraceRouteHop(
    public val hop: Int,
    public val ip: String?,
    public val rttMs: Double?,
    public val reachedTarget: Boolean,
    public val timedOut: Boolean
)

/**
 * Traceroute 逐跳路由追踪诊断结果（吸收原 DfgaSDK NetTraceRoute 能力）。
 */
public data class TraceRouteResult(
    public val host: String,
    public val targetIp: String?,
    public val maxHops: Int,
    public val reachedTarget: Boolean,
    public val hops: List<TraceRouteHop>,
    public val totalDurationMs: Long,
    public val errorMessage: String? = null
)

/**
 * 综合连通性快速诊断报告（DNS + 单次 TCP 探测）。
 */
public data class NetDiagnosisReport(
    public val host: String,
    public val port: Int,
    public val resolvedIp: String?,
    public val allResolvedIps: List<String> = listOfNotNull(resolvedIp),
    public val dnsLatencyMs: Long,
    public val tcpConnectLatencyMs: Long,
    public val reachable: Boolean,
    public val errorMessage: String? = null
)

public expect object PlatformNetDiagExecutor {
    public suspend fun diagnose(host: String, port: Int, timeoutMs: Int): NetDiagnosisReport
    public suspend fun dnsLookup(host: String): DnsLookupResult
    public suspend fun tcpPing(host: String, port: Int, count: Int, timeoutMs: Int): TcpPingResult
    public suspend fun ping(host: String, count: Int, timeoutMs: Int, fallbackTcpPort: Int): PingResult
    public suspend fun traceRoute(
        host: String,
        maxHops: Int,
        timeoutMs: Int,
        onHop: ((TraceRouteHop) -> Unit)?
    ): TraceRouteResult
}
