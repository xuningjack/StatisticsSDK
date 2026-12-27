package com.jack.statistics.netcheck

/**
 * 网络诊断公共安全校验与跨平台 Ping / Traceroute 输出解析器。
 */
public object NetDiagUtils {
    private val SAFE_HOST_REGEX = Regex("^[a-zA-Z0-9._:-]{1,253}$")
    private val PACKET_LOSS_REGEX = Regex("([0-9]+(?:\\.[0-9]+)?)%\\s*packet\\s*loss", RegexOption.IGNORE_CASE)
    private val RTT_LINE_REGEX = Regex("time[=<]\\s*([0-9]+(?:\\.[0-9]+)?)\\s*ms", RegexOption.IGNORE_CASE)
    private val RTT_SUMMARY_REGEX = Regex(
        "(?:min/avg/max(?:/[a-z-]+)?)\\s*=\\s*([0-9.]+)/([0-9.]+)/([0-9.]+)",
        RegexOption.IGNORE_CASE
    )
    private val FROM_UPPER_IP_REGEX = Regex("From\\s+(?:[^\\s(]+\\s*\\()?([0-9]{1,3}(?:\\.[0-9]{1,3}){3})")
    private val FROM_LOWER_IP_REGEX = Regex("from\\s+(?:[^\\s(]+\\s*\\()?([0-9]{1,3}(?:\\.[0-9]{1,3}){3})")

    /**
     * 严格白名单校验 Host（域名 / IPv4 / IPv6），彻底杜绝任何 Shell 命令注入。
     */
    public fun isValidHost(host: String): Boolean {
        val trimmed = host.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("-")) return false
        return SAFE_HOST_REGEX.matches(trimmed)
    }

    public data class ParsedPingMetrics(
        val received: Int,
        val packetLossPercent: Double,
        val minRttMs: Double,
        val avgRttMs: Double,
        val maxRttMs: Double
    )

    /**
     * 解析标准 Linux / Android / macOS ping 命令输出，兼容不同系统格式差异。
     */
    public fun parsePingOutput(rawOutput: String, attempts: Int): ParsedPingMetrics {
        val safeAttempts = attempts.coerceAtLeast(1)
        val rtts = RTT_LINE_REGEX.findAll(rawOutput)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .toList()

        val summaryMatch = RTT_SUMMARY_REGEX.find(rawOutput)
        val minRtt = summaryMatch?.groupValues?.get(1)?.toDoubleOrNull() ?: rtts.minOrNull() ?: -1.0
        val avgRtt = summaryMatch?.groupValues?.get(2)?.toDoubleOrNull()
            ?: if (rtts.isNotEmpty()) rtts.average() else -1.0
        val maxRtt = summaryMatch?.groupValues?.get(3)?.toDoubleOrNull() ?: rtts.maxOrNull() ?: -1.0

        val received = rtts.size.coerceAtMost(safeAttempts)
        val lossFromRegex = PACKET_LOSS_REGEX.find(rawOutput)?.groupValues?.get(1)?.toDoubleOrNull()
        val packetLoss = lossFromRegex ?: (((safeAttempts - received).toDouble() / safeAttempts) * 100.0)

        return ParsedPingMetrics(
            received = received,
            packetLossPercent = packetLoss.coerceIn(0.0, 100.0),
            minRttMs = minRtt,
            avgRttMs = avgRtt,
            maxRttMs = maxRtt
        )
    }

    /**
     * 解析单跳 TTL ping 输出，提取中间路由器 IP 或目标节点到达状态。
     */
    public fun parseTraceHopOutput(
        hop: Int,
        rawOutput: String,
        targetIp: String?
    ): TraceRouteHop {
        val intermediateMatch = FROM_UPPER_IP_REGEX.find(rawOutput)
        val replyMatch = FROM_LOWER_IP_REGEX.find(rawOutput)
        val rtt = RTT_LINE_REGEX.find(rawOutput)?.groupValues?.get(1)?.toDoubleOrNull()

        val hasTtlExceeded = rawOutput.contains("Time to live exceeded", ignoreCase = true) ||
            rawOutput.contains("exceeded", ignoreCase = true)

        return when {
            replyMatch != null && !hasTtlExceeded -> {
                val ip = replyMatch.groupValues[1]
                val reached = targetIp == null || ip == targetIp || rtt != null
                TraceRouteHop(
                    hop = hop,
                    ip = ip,
                    rttMs = rtt,
                    reachedTarget = reached,
                    timedOut = false
                )
            }
            intermediateMatch != null -> {
                val ip = intermediateMatch.groupValues[1]
                TraceRouteHop(
                    hop = hop,
                    ip = ip,
                    rttMs = rtt,
                    reachedTarget = targetIp != null && ip == targetIp && !hasTtlExceeded,
                    timedOut = false
                )
            }
            else -> TraceRouteHop(
                hop = hop,
                ip = null,
                rttMs = null,
                reachedTarget = false,
                timedOut = true
            )
        }
    }

    /** 计算标准 RFC 1071 16-bit Internet Checksum（供 iOS 原生 ICMP Echo 报文使用）。 */
    public fun internetChecksum(bytes: ByteArray): UShort {
        var sum = 0L
        var i = 0
        while (i < bytes.size - 1) {
            val high = (bytes[i].toInt() and 0xFF) shl 8
            val low = bytes[i + 1].toInt() and 0xFF
            sum += (high or low).toLong()
            i += 2
        }
        if (i < bytes.size) {
            sum += ((bytes[i].toInt() and 0xFF) shl 8).toLong()
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toUShort()
    }
}
