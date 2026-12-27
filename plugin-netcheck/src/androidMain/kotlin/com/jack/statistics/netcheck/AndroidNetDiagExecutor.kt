package com.jack.statistics.netcheck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Android 原生安全网络诊断执行器：
 * - DNS 全量 IP 解析 (InetAddress.getAllByName)
 * - 多次 TCP 握手测速 (吸收 NetTelnet 连续超时保护)
 * - 安全参数化 ProcessBuilder ICMP Ping (受限 ROM 自动平滑降级 TCP Ping)
 * - 参数化逐跳 TTL Traceroute (支持协程取消与逐跳回调)
 */
public actual object PlatformNetDiagExecutor {

    public actual suspend fun diagnose(host: String, port: Int, timeoutMs: Int): NetDiagnosisReport {
        val dns = dnsLookup(host)
        if (!dns.success || dns.ips.isEmpty()) {
            return NetDiagnosisReport(
                host = host,
                port = port,
                resolvedIp = null,
                allResolvedIps = emptyList(),
                dnsLatencyMs = dns.latencyMs,
                tcpConnectLatencyMs = -1L,
                reachable = false,
                errorMessage = dns.errorMessage ?: "DNS lookup failed"
            )
        }
        val tcp = tcpPing(dns.ips.first(), port, count = 1, timeoutMs = timeoutMs)
        return NetDiagnosisReport(
            host = host,
            port = port,
            resolvedIp = dns.ips.first(),
            allResolvedIps = dns.ips,
            dnsLatencyMs = dns.latencyMs,
            tcpConnectLatencyMs = tcp.rttSamplesMs.firstOrNull() ?: -1L,
            reachable = tcp.succeeded > 0,
            errorMessage = tcp.errorMessage
        )
    }

    public actual suspend fun dnsLookup(host: String): DnsLookupResult = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        try {
            val addresses = InetAddress.getAllByName(host)
            val latencyMs = (System.nanoTime() - startNs) / 1_000_000L
            val ips = addresses.mapNotNull { it.hostAddress }.distinct()
            DnsLookupResult(
                host = host,
                ips = ips,
                latencyMs = latencyMs,
                success = ips.isNotEmpty()
            )
        } catch (e: Throwable) {
            val latencyMs = (System.nanoTime() - startNs) / 1_000_000L
            DnsLookupResult(
                host = host,
                ips = emptyList(),
                latencyMs = latencyMs,
                success = false,
                errorMessage = e.message ?: e::class.simpleName
            )
        }
    }

    public actual suspend fun tcpPing(
        host: String,
        port: Int,
        count: Int,
        timeoutMs: Int
    ): TcpPingResult = withContext(Dispatchers.IO) {
        val dns = dnsLookup(host)
        val ip = dns.ips.firstOrNull()
        if (ip == null) {
            return@withContext TcpPingResult(
                host = host,
                port = port,
                resolvedIp = null,
                attempts = count,
                succeeded = 0,
                packetLossPercent = 100.0,
                minRttMs = -1.0,
                avgRttMs = -1.0,
                maxRttMs = -1.0,
                rttSamplesMs = emptyList(),
                errorMessage = dns.errorMessage ?: "DNS lookup failed"
            )
        }

        val rtts = mutableListOf<Long>()
        var consecutiveFailures = 0
        var lastError: String? = null
        val address = InetAddress.getByName(ip)

        for (i in 0 until count) {
            currentCoroutineContext().ensureActive()
            val startNs = System.nanoTime()
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address, port), timeoutMs)
                }
                val rttMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                rtts += rttMs
                consecutiveFailures = 0
            } catch (e: Throwable) {
                lastError = e.message ?: e::class.simpleName
                consecutiveFailures++
                if (consecutiveFailures >= 2 && rtts.isEmpty()) break
            }
        }

        val succeeded = rtts.size
        val lossPct = ((count - succeeded).toDouble() / count.coerceAtLeast(1)) * 100.0
        TcpPingResult(
            host = host,
            port = port,
            resolvedIp = ip,
            attempts = count,
            succeeded = succeeded,
            packetLossPercent = lossPct.coerceIn(0.0, 100.0),
            minRttMs = rtts.minOrNull()?.toDouble() ?: -1.0,
            avgRttMs = if (rtts.isNotEmpty()) rtts.average() else -1.0,
            maxRttMs = rtts.maxOrNull()?.toDouble() ?: -1.0,
            rttSamplesMs = rtts,
            errorMessage = if (succeeded == 0) lastError else null
        )
    }

    public actual suspend fun ping(
        host: String,
        count: Int,
        timeoutMs: Int,
        fallbackTcpPort: Int
    ): PingResult = withContext(Dispatchers.IO) {
        val dns = dnsLookup(host)
        val ip = dns.ips.firstOrNull()
        val timeoutSec = ((timeoutMs + 999) / 1000).coerceIn(1, 10)
        val target = ip ?: host

        val cmdResult = runSafePingCommand(
            args = listOf("ping", "-c", count.toString(), "-W", timeoutSec.toString(), target),
            maxWaitMs = (timeoutSec * count * 1000L) + 3_000L
        )

        if (cmdResult != null && cmdResult.isNotBlank()) {
            val metrics = NetDiagUtils.parsePingOutput(cmdResult, count)
            if (metrics.received > 0 || metrics.packetLossPercent < 100.0) {
                return@withContext PingResult(
                    host = host,
                    resolvedIp = ip,
                    attempts = count,
                    received = metrics.received,
                    packetLossPercent = metrics.packetLossPercent,
                    minRttMs = metrics.minRttMs,
                    avgRttMs = metrics.avgRttMs,
                    maxRttMs = metrics.maxRttMs,
                    mode = PingMode.ICMP,
                    rawSummary = cmdResult.lines().takeLast(3).joinToString(" | ").take(300)
                )
            }
        }

        // 若 ROM / SELinux 或网络防火墙禁止 ICMP，平滑降级至 TCP Ping
        val fallback = tcpPing(host, fallbackTcpPort, count, timeoutMs)
        PingResult(
            host = host,
            resolvedIp = fallback.resolvedIp ?: ip,
            attempts = fallback.attempts,
            received = fallback.succeeded,
            packetLossPercent = fallback.packetLossPercent,
            minRttMs = fallback.minRttMs,
            avgRttMs = fallback.avgRttMs,
            maxRttMs = fallback.maxRttMs,
            mode = PingMode.TCP_FALLBACK,
            rawSummary = "ICMP unavailable; fell back to TCP:$fallbackTcpPort",
            errorMessage = fallback.errorMessage
        )
    }

    public actual suspend fun traceRoute(
        host: String,
        maxHops: Int,
        timeoutMs: Int,
        onHop: ((TraceRouteHop) -> Unit)?
    ): TraceRouteResult = withContext(Dispatchers.IO) {
        val totalStartNs = System.nanoTime()
        val dns = dnsLookup(host)
        val targetIp = dns.ips.firstOrNull()
        if (targetIp == null) {
            return@withContext TraceRouteResult(
                host = host,
                targetIp = null,
                maxHops = maxHops,
                reachedTarget = false,
                hops = emptyList(),
                totalDurationMs = (System.nanoTime() - totalStartNs) / 1_000_000L,
                errorMessage = dns.errorMessage ?: "DNS lookup failed"
            )
        }

        val timeoutSec = ((timeoutMs + 999) / 1000).coerceIn(1, 5)
        val hops = mutableListOf<TraceRouteHop>()
        var reached = false

        for (ttl in 1..maxHops) {
            currentCoroutineContext().ensureActive()
            val output = runSafePingCommand(
                args = listOf("ping", "-c", "1", "-t", ttl.toString(), "-W", timeoutSec.toString(), targetIp),
                maxWaitMs = (timeoutSec * 1000L) + 1_500L
            ).orEmpty()

            var hop = NetDiagUtils.parseTraceHopOutput(ttl, output, targetIp)
            // 如果拿到中间路由 IP 但第一条 TTL-exceeded 输出不含 RTT，追加一次单包测量该跳 RTT
            if (!hop.timedOut && hop.ip != null && hop.rttMs == null && !hop.reachedTarget) {
                val rttOutput = runSafePingCommand(
                    args = listOf("ping", "-c", "1", "-W", timeoutSec.toString(), hop.ip!!),
                    maxWaitMs = (timeoutSec * 1000L) + 1_000L
                ).orEmpty()
                val parsed = NetDiagUtils.parsePingOutput(rttOutput, 1)
                if (parsed.avgRttMs >= 0.0) {
                    hop = hop.copy(rttMs = parsed.avgRttMs)
                }
            }

            hops += hop
            onHop?.invoke(hop)
            if (hop.reachedTarget) {
                reached = true
                break
            }
        }

        TraceRouteResult(
            host = host,
            targetIp = targetIp,
            maxHops = maxHops,
            reachedTarget = reached,
            hops = hops,
            totalDurationMs = (System.nanoTime() - totalStartNs) / 1_000_000L
        )
    }

    private fun runSafePingCommand(args: List<String>, maxWaitMs: Long): String? {
        return runCatching {
            val process = ProcessBuilder(args)
                .redirectErrorStream(true)
                .start()
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    sb.appendLine(line)
                    line = reader.readLine()
                }
            }
            if (!process.waitFor(maxWaitMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
            }
            sb.toString()
        }.getOrNull()
    }
}
