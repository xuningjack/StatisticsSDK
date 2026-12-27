package com.jack.statistics.netcheck

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import platform.Foundation.NSProcessInfo
import platform.darwin.inet_ntop
import platform.darwin.inet_pton
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.EINPROGRESS
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.INET6_ADDRSTRLEN
import platform.posix.IPPROTO_ICMP
import platform.posix.IPPROTO_IP
import platform.posix.IP_TTL
import platform.posix.O_NONBLOCK
import platform.posix.POLLIN
import platform.posix.POLLOUT
import platform.posix.SOCK_DGRAM
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.addrinfo
import platform.posix.close
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getsockopt
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recvfrom
import platform.posix.sendto
import platform.posix.setsockopt
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6
import platform.posix.socket
import platform.posix.socklen_tVar

/**
 * iOS 原生沙盒合规网络诊断执行器（零 Shell 调用，100% 符合 App Store 规范）：
 * - DNS 全量解析：POSIX getaddrinfo 遍历链表 + inet_ntop 提取全部 IPv4/IPv6
 * - TCP Ping：非阻塞 socket + poll 精确超时控制
 * - ICMP Ping：iOS 非特权 SOCK_DGRAM + IPPROTO_ICMP Socket（受限时自动降级 TCP Ping）
 * - Traceroute：非特权 SOCK_DGRAM + IPPROTO_ICMP 配合 setsockopt(IP_TTL) 逐跳探测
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

    public actual suspend fun dnsLookup(host: String): DnsLookupResult = memScoped {
        val hints = alloc<addrinfo>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        val resPtr = alloc<CPointerVar<addrinfo>>()

        val startMs = nowMs()
        val rc = getaddrinfo(host, null, hints.ptr, resPtr.ptr)
        val latencyMs = (nowMs() - startMs).coerceAtLeast(0L)
        if (rc != 0 || resPtr.value == null) {
            return@memScoped DnsLookupResult(
                host = host,
                ips = emptyList(),
                latencyMs = latencyMs,
                success = false,
                errorMessage = "getaddrinfo failed ($rc)"
            )
        }

        val ips = LinkedHashSet<String>()
        val ipBuf = allocArray<ByteVar>(INET6_ADDRSTRLEN)
        var node = resPtr.value
        while (node != null) {
            val info = node.pointed
            val addr = info.ai_addr
            if (addr != null) {
                val formatted = when (info.ai_family) {
                    AF_INET -> {
                        val v4 = addr.reinterpret<sockaddr_in>().pointed
                        inet_ntop(AF_INET, v4.sin_addr.ptr, ipBuf, INET6_ADDRSTRLEN.convert())?.toKString()
                    }
                    AF_INET6 -> {
                        val v6 = addr.reinterpret<sockaddr_in6>().pointed
                        inet_ntop(AF_INET6, v6.sin6_addr.ptr, ipBuf, INET6_ADDRSTRLEN.convert())?.toKString()
                    }
                    else -> null
                }
                if (!formatted.isNullOrEmpty()) ips += formatted
            }
            node = info.ai_next
        }
        freeaddrinfo(resPtr.value)

        DnsLookupResult(
            host = host,
            ips = ips.toList(),
            latencyMs = latencyMs,
            success = ips.isNotEmpty()
        )
    }

    public actual suspend fun tcpPing(
        host: String,
        port: Int,
        count: Int,
        timeoutMs: Int
    ): TcpPingResult {
        val dns = dnsLookup(host)
        val ip = dns.ips.firstOrNull()
        if (ip == null) {
            return TcpPingResult(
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
        for (i in 0 until count) {
            currentCoroutineContext().ensureActive()
            val rtt = probeSingleTcp(ip, port, timeoutMs)
            if (rtt >= 0L) {
                rtts += rtt
                consecutiveFailures = 0
            } else {
                consecutiveFailures++
                if (consecutiveFailures >= 2 && rtts.isEmpty()) break
            }
        }
        val succeeded = rtts.size
        val lossPct = ((count - succeeded).toDouble() / count.coerceAtLeast(1)) * 100.0
        return TcpPingResult(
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
            errorMessage = if (succeeded == 0) "TCP connect failed or timed out" else null
        )
    }

    public actual suspend fun ping(
        host: String,
        count: Int,
        timeoutMs: Int,
        fallbackTcpPort: Int
    ): PingResult {
        val dns = dnsLookup(host)
        val ipv4 = dns.ips.firstOrNull { !it.contains(":") }
        if (ipv4 != null) {
            val rtts = mutableListOf<Double>()
            for (seq in 1..count) {
                currentCoroutineContext().ensureActive()
                val probe = sendIcmpProbeIpv4(ipv4, ttl = 64, seq = seq, timeoutMs = timeoutMs)
                if (probe != null && !probe.timedOut && probe.rttMs != null) {
                    rtts += probe.rttMs
                }
            }
            if (rtts.isNotEmpty()) {
                val lossPct = ((count - rtts.size).toDouble() / count.coerceAtLeast(1)) * 100.0
                return PingResult(
                    host = host,
                    resolvedIp = ipv4,
                    attempts = count,
                    received = rtts.size,
                    packetLossPercent = lossPct.coerceIn(0.0, 100.0),
                    minRttMs = rtts.minOrNull() ?: -1.0,
                    avgRttMs = rtts.average(),
                    maxRttMs = rtts.maxOrNull() ?: -1.0,
                    mode = PingMode.ICMP,
                    rawSummary = "iOS ICMP Echo $ipv4: ${rtts.size}/$count received"
                )
            }
        }

        val fallback = tcpPing(host, fallbackTcpPort, count, timeoutMs)
        return PingResult(
            host = host,
            resolvedIp = fallback.resolvedIp ?: ipv4,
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
    ): TraceRouteResult {
        val startMs = nowMs()
        val dns = dnsLookup(host)
        val ipv4 = dns.ips.firstOrNull { !it.contains(":") }
        if (ipv4 == null) {
            return TraceRouteResult(
                host = host,
                targetIp = dns.ips.firstOrNull(),
                maxHops = maxHops,
                reachedTarget = false,
                hops = emptyList(),
                totalDurationMs = (nowMs() - startMs).coerceAtLeast(0L),
                errorMessage = dns.errorMessage ?: "IPv4 target required for iOS non-privileged ICMP traceroute"
            )
        }

        val hops = mutableListOf<TraceRouteHop>()
        var reached = false
        for (ttl in 1..maxHops) {
            currentCoroutineContext().ensureActive()
            val hop = sendIcmpProbeIpv4(ipv4, ttl = ttl, seq = ttl, timeoutMs = timeoutMs)
                ?: TraceRouteHop(hop = ttl, ip = null, rttMs = null, reachedTarget = false, timedOut = true)
            hops += hop
            onHop?.invoke(hop)
            if (hop.reachedTarget) {
                reached = true
                break
            }
        }
        return TraceRouteResult(
            host = host,
            targetIp = ipv4,
            maxHops = maxHops,
            reachedTarget = reached,
            hops = hops,
            totalDurationMs = (nowMs() - startMs).coerceAtLeast(0L)
        )
    }

    private fun probeSingleTcp(ip: String, port: Int, timeoutMs: Int): Long = memScoped {
        val hints = alloc<addrinfo>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        val resPtr = alloc<CPointerVar<addrinfo>>()
        if (getaddrinfo(ip, port.toString(), hints.ptr, resPtr.ptr) != 0 || resPtr.value == null) {
            return@memScoped -1L
        }
        val first = resPtr.value!!.pointed
        val sock = socket(first.ai_family, first.ai_socktype, first.ai_protocol)
        if (sock < 0) {
            freeaddrinfo(resPtr.value)
            return@memScoped -1L
        }
        try {
            val flags = fcntl(sock, F_GETFL, 0)
            fcntl(sock, F_SETFL, flags or O_NONBLOCK)

            val startMs = nowMs()
            val rc = connect(sock, first.ai_addr, first.ai_addrlen)
            val connected = if (rc == 0) {
                true
            } else if (errno == EINPROGRESS) {
                val pfd = alloc<pollfd>()
                pfd.fd = sock
                pfd.events = POLLOUT.convert()
                val pollRc = poll(pfd.ptr, 1u, timeoutMs)
                if (pollRc > 0) {
                    val soErr = alloc<IntVar>()
                    val errLen = alloc<socklen_tVar>()
                    errLen.value = sizeOf<IntVar>().convert()
                    getsockopt(sock, SOL_SOCKET, SO_ERROR, soErr.ptr, errLen.ptr)
                    soErr.value == 0
                } else {
                    false
                }
            } else {
                false
            }
            if (connected) (nowMs() - startMs).coerceAtLeast(0L) else -1L
        } finally {
            close(sock)
            freeaddrinfo(resPtr.value)
        }
    }

    private fun sendIcmpProbeIpv4(
        targetIpv4: String,
        ttl: Int,
        seq: Int,
        timeoutMs: Int
    ): TraceRouteHop? = memScoped {
        val sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_ICMP)
        if (sock < 0) return@memScoped null
        try {
            val ttlVar = alloc<IntVar>()
            ttlVar.value = ttl
            setsockopt(sock, IPPROTO_IP, IP_TTL, ttlVar.ptr, sizeOf<IntVar>().convert())

            val dest = alloc<sockaddr_in>()
            dest.sin_len = sizeOf<sockaddr_in>().convert()
            dest.sin_family = AF_INET.convert()
            dest.sin_port = 0u
            if (inet_pton(AF_INET, targetIpv4, dest.sin_addr.ptr) != 1) {
                return@memScoped null
            }

            // 构造 16 字节标准 ICMP Echo Request (type=8, code=0)
            val packet = ByteArray(16)
            packet[0] = 8 // ICMP Echo Request
            packet[1] = 0 // Code 0
            val id = 0x5354 // "ST"
            packet[4] = ((id ushr 8) and 0xFF).toByte()
            packet[5] = (id and 0xFF).toByte()
            packet[6] = ((seq ushr 8) and 0xFF).toByte()
            packet[7] = (seq and 0xFF).toByte()
            val csum = NetDiagUtils.internetChecksum(packet).toInt()
            packet[2] = ((csum ushr 8) and 0xFF).toByte()
            packet[3] = (csum and 0xFF).toByte()

            val startNs = nowNano()
            val sent = packet.usePinned { pinned ->
                sendto(
                    sock,
                    pinned.addressOf(0),
                    packet.size.convert(),
                    0,
                    dest.ptr.reinterpret<sockaddr>(),
                    sizeOf<sockaddr_in>().convert()
                )
            }
            if (sent < 0) {
                return@memScoped TraceRouteHop(ttl, null, null, reachedTarget = false, timedOut = true)
            }

            val pfd = alloc<pollfd>()
            pfd.fd = sock
            pfd.events = POLLIN.convert()
            val ready = poll(pfd.ptr, 1u, timeoutMs)
            if (ready <= 0) {
                return@memScoped TraceRouteHop(ttl, null, null, reachedTarget = false, timedOut = true)
            }

            val recvBuf = ByteArray(512)
            val fromAddr = alloc<sockaddr_in>()
            val fromLen = alloc<socklen_tVar>()
            fromLen.value = sizeOf<sockaddr_in>().convert()
            val received = recvBuf.usePinned { pinned ->
                recvfrom(
                    sock,
                    pinned.addressOf(0),
                    recvBuf.size.convert(),
                    0,
                    fromAddr.ptr.reinterpret<sockaddr>(),
                    fromLen.ptr
                )
            }
            val rttMs = ((nowNano() - startNs) / 1_000_000.0).coerceAtLeast(0.0)
            if (received <= 0) {
                return@memScoped TraceRouteHop(ttl, null, null, reachedTarget = false, timedOut = true)
            }

            val ipBuf = allocArray<ByteVar>(INET6_ADDRSTRLEN)
            val responderIp = inet_ntop(AF_INET, fromAddr.sin_addr.ptr, ipBuf, INET6_ADDRSTRLEN.convert())?.toKString()
            val reached = responderIp == targetIpv4
            TraceRouteHop(
                hop = ttl,
                ip = responderIp,
                rttMs = rttMs,
                reachedTarget = reached,
                timedOut = false
            )
        } finally {
            close(sock)
        }
    }

    private fun nowMs(): Long = (NSProcessInfo.processInfo.systemUptime * 1000.0).toLong()
    private fun nowNano(): Long = (NSProcessInfo.processInfo.systemUptime * 1_000_000_000.0).toLong()
}
