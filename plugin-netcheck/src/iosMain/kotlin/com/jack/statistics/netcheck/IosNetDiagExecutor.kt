package com.jack.statistics.netcheck

import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSProcessInfo
import platform.posix.AF_UNSPEC
import platform.posix.SOCK_STREAM
import platform.posix.addrinfo
import platform.posix.close
import platform.posix.connect
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.socket

/**
 * iOS POSIX getaddrinfo + socket connect 连通性诊断实现。
 */
public actual object PlatformNetDiagExecutor {
    public actual suspend fun diagnose(host: String, port: Int, timeoutMs: Int): NetDiagnosisReport {
        return memScoped {
            val hints = alloc<addrinfo>()
            hints.ai_family = AF_UNSPEC
            hints.ai_socktype = SOCK_STREAM
            val resPtr = alloc<CPointerVar<addrinfo>>()

            val dnsStart = nowMs()
            val gaiRc = getaddrinfo(host, port.toString(), hints.ptr, resPtr.ptr)
            val dnsLatency = (nowMs() - dnsStart).coerceAtLeast(0L)
            if (gaiRc != 0 || resPtr.value == null) {
                return@memScoped NetDiagnosisReport(
                    host = host,
                    port = port,
                    resolvedIp = null,
                    dnsLatencyMs = dnsLatency,
                    tcpConnectLatencyMs = -1L,
                    reachable = false,
                    errorMessage = "DNS resolution failed ($gaiRc)"
                )
            }

            val first = resPtr.value!!.pointed
            val tcpStart = nowMs()
            val sock = socket(first.ai_family, first.ai_socktype, first.ai_protocol)
            val connected = if (sock >= 0) {
                val rc = connect(sock, first.ai_addr, first.ai_addrlen)
                close(sock)
                rc == 0
            } else {
                false
            }
            val tcpLatency = (nowMs() - tcpStart).coerceAtLeast(0L)
            freeaddrinfo(resPtr.value)

            NetDiagnosisReport(
                host = host,
                port = port,
                resolvedIp = host,
                dnsLatencyMs = dnsLatency,
                tcpConnectLatencyMs = if (connected) tcpLatency else -1L,
                reachable = connected,
                errorMessage = if (connected) null else "TCP connect failed"
            )
        }
    }

    private fun nowMs(): Long = (NSProcessInfo.processInfo.systemUptime * 1000.0).toLong()
}
