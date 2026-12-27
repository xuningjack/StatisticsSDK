package com.jack.statistics.netcheck

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetDiagParserAndValidatorTest {

    @Test
    fun rejectsShellInjectionAndAcceptsValidHosts() {
        assertFalse(NetDiagUtils.isValidHost(""))
        assertFalse(NetDiagUtils.isValidHost("-c 1 127.0.0.1"))
        assertFalse(NetDiagUtils.isValidHost("example.com; rm -rf /"))
        assertFalse(NetDiagUtils.isValidHost("example.com && whoami"))
        assertFalse(NetDiagUtils.isValidHost("example.com | cat /etc/passwd"))
        assertFalse(NetDiagUtils.isValidHost("example.com\$(id)"))

        assertTrue(NetDiagUtils.isValidHost("api.example.com"))
        assertTrue(NetDiagUtils.isValidHost("127.0.0.1"))
        assertTrue(NetDiagUtils.isValidHost("2001:4860:4860::8888"))
    }

    @Test
    fun parsesLinuxAndMacOsPingOutputsAccurately() {
        val androidPingOutput = """
            PING 93.184.216.34 (93.184.216.34) 56(84) bytes of data.
            64 bytes from 93.184.216.34: icmp_seq=1 ttl=56 time=22.4 ms
            64 bytes from 93.184.216.34: icmp_seq=2 ttl=56 time=25.6 ms
            64 bytes from 93.184.216.34: icmp_seq=4 ttl=56 time=30.0 ms
            --- 93.184.216.34 ping statistics ---
            4 packets transmitted, 3 received, 25% packet loss, time 3004ms
            rtt min/avg/max/mdev = 22.400/26.000/30.000/3.120 ms
        """.trimIndent()

        val parsed = NetDiagUtils.parsePingOutput(androidPingOutput, attempts = 4)
        assertEquals(3, parsed.received)
        assertEquals(25.0, parsed.packetLossPercent, 0.01)
        assertEquals(22.4, parsed.minRttMs, 0.01)
        assertEquals(26.0, parsed.avgRttMs, 0.01)
        assertEquals(30.0, parsed.maxRttMs, 0.01)
    }

    @Test
    fun parsesTracerouteIntermediateTargetAndTimeoutHops() {
        val midHopOutput = "From 192.168.1.1 icmp_seq=1 Time to live exceeded"
        val midHop = NetDiagUtils.parseTraceHopOutput(1, midHopOutput, targetIp = "93.184.216.34")
        assertEquals("192.168.1.1", midHop.ip)
        assertFalse(midHop.reachedTarget)
        assertFalse(midHop.timedOut)

        val finalHopOutput = "64 bytes from 93.184.216.34: icmp_seq=1 ttl=55 time=18.5 ms"
        val finalHop = NetDiagUtils.parseTraceHopOutput(5, finalHopOutput, targetIp = "93.184.216.34")
        assertEquals("93.184.216.34", finalHop.ip)
        assertEquals(18.5, finalHop.rttMs)
        assertTrue(finalHop.reachedTarget)
        assertFalse(finalHop.timedOut)

        val timeoutHop = NetDiagUtils.parseTraceHopOutput(2, "Request timeout for icmp_seq 0", targetIp = "93.184.216.34")
        assertNull(timeoutHop.ip)
        assertTrue(timeoutHop.timedOut)
        assertFalse(timeoutHop.reachedTarget)
    }

    @Test
    fun resolvesLocalhostDnsAndValidatesChecksum() = runTest {
        val dns = StatisticsNetCheck.dnsLookup("127.0.0.1", reportEvent = false)
        assertTrue(dns.success)
        assertTrue(dns.ips.contains("127.0.0.1"))

        val packet = ByteArray(16)
        packet[0] = 8
        packet[4] = 0x53
        packet[5] = 0x54
        packet[7] = 0x01
        val checksum = NetDiagUtils.internetChecksum(packet)
        packet[2] = ((checksum.toInt() ushr 8) and 0xFF).toByte()
        packet[3] = (checksum.toInt() and 0xFF).toByte()
        // 带校验和的完整报文再做一次 RFC1071 校验应为 0
        assertEquals(0u.toUShort(), NetDiagUtils.internetChecksum(packet))
    }
}
