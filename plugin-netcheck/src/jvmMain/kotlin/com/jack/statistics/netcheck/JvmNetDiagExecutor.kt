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
 * JVM 安全网络诊断执行器（供桌面/服务端环境与跨平台单元测试使用）。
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
                rtts += ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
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
        val target = ip ?: host
        val isMac = System.getProperty("os.name").orEmpty().contains("Mac", ignoreCase = true)
        val args = if (isMac) {
            listOf("ping", "-c", count.toString(), "-W", timeoutMs.toString(), target)
        } else {
            val sec = ((timeoutMs + 999) / 1000).coerceIn(1, 10)
            listOf("ping", "-c", count.toString(), "-W", sec.toString(), target)
        }
        val output = runSafeCommand(args, (timeoutMs.toLong() * count) + 3_000L)
        if (!output.isNullOrBlank()) {
            val metrics = NetDiagUtils.parsePingOutput(output, count)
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
                    rawSummary = output.lines().takeLast(3).joinToString(" | ").take(300)
                )
            }
        }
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
        val isMac = System.getProperty("os.name").orEmpty().contains("Mac", ignoreCase = true)
        val hops = mutableListOf<TraceRouteHop>()
        var reached = false

        for (ttl in 1..maxHops) {
            currentCoroutineContext().ensureActive()
            val args = if (isMac) {
                listOf("ping", "-c", "1", "-m", ttl.toString(), "-W", timeoutMs.toString(), targetIp)
            } else {
                val sec = ((timeoutMs + 999) / 1000).coerceIn(1, 5)
                listOf("ping", "-c", "1", "-t", ttl.toString(), "-W", sec.toString(), targetIp)
            }
            val output = runSafeCommand(args, timeoutMs.toLong() + 1_500L).orEmpty()
            val hop = NetDiagUtils.parseTraceHopOutput(ttl, output, targetIp)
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

    private fun runSafeCommand(args: List<String>, maxWaitMs: Long): String? {
        return runCatching {
            val process = ProcessBuilder(args).redirectErrorStream(true).start()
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
