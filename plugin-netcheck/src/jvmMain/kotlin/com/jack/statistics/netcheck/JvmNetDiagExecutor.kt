package com.jack.statistics.netcheck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

public actual object PlatformNetDiagExecutor {
    public actual suspend fun diagnose(host: String, port: Int, timeoutMs: Int): NetDiagnosisReport =
        withContext(Dispatchers.IO) {
            var resolvedIp: String? = null
            var dnsLatencyMs = -1L
            var tcpLatencyMs = -1L
            try {
                val dnsStart = System.nanoTime()
                val address = InetAddress.getByName(host)
                dnsLatencyMs = (System.nanoTime() - dnsStart) / 1_000_000L
                resolvedIp = address.hostAddress

                val tcpStart = System.nanoTime()
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address, port), timeoutMs)
                }
                tcpLatencyMs = (System.nanoTime() - tcpStart) / 1_000_000L
                NetDiagnosisReport(
                    host = host,
                    port = port,
                    resolvedIp = resolvedIp,
                    dnsLatencyMs = dnsLatencyMs,
                    tcpConnectLatencyMs = tcpLatencyMs,
                    reachable = true
                )
            } catch (e: Throwable) {
                NetDiagnosisReport(
                    host = host,
                    port = port,
                    resolvedIp = resolvedIp,
                    dnsLatencyMs = dnsLatencyMs,
                    tcpConnectLatencyMs = tcpLatencyMs,
                    reachable = false,
                    errorMessage = e.message ?: e::class.simpleName
                )
            }
        }
}
