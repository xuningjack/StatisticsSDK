package com.jack.statistics.netcheck

/**
 * 网络节点连通性诊断报告。
 */
public data class NetDiagnosisReport(
    public val host: String,
    public val port: Int,
    public val resolvedIp: String?,
    public val dnsLatencyMs: Long,
    public val tcpConnectLatencyMs: Long,
    public val reachable: Boolean,
    public val errorMessage: String? = null
)

public expect object PlatformNetDiagExecutor {
    public suspend fun diagnose(host: String, port: Int, timeoutMs: Int): NetDiagnosisReport
}
