package com.jack.statistics.webview

import com.jack.statistics.api.model.EventValue
import kotlin.test.Test
import kotlin.test.assertEquals

class JsBridgeMessageProcessorTest {

    @Test
    fun enforcesOriginWhitelistAndMessageIdDeduplication() {
        val forwarded = mutableListOf<Pair<String, Map<String, EventValue>>>()
        val processor = JsBridgeMessageProcessor(
            allowedOrigins = setOf("https://h5.jack.com"),
            forwarder = { name, props, _ -> forwarded += name to props }
        )

        val validJson = """
            {"bridge_v":1,"msg_id":"m_001","event":"h5_coupon_click","properties":{"coupon_id":"c_99","amount":500}}
        """.trimIndent()

        // 1. 拒绝非白名单三方域名
        assertEquals(
            BridgeProcessOutcome.REJECTED_UNTRUSTED_ORIGIN,
            processor.process("https://evil.example.net", validJson)
        )
        assertEquals(0, forwarded.size)

        // 2. 放行白名单域名并透传强类型属性
        assertEquals(
            BridgeProcessOutcome.FORWARDED,
            processor.process("https://h5.jack.com", validJson)
        )
        assertEquals(1, forwarded.size)
        assertEquals("h5_coupon_click", forwarded[0].first)
        assertEquals(EventValue.Str("h5_bridge"), forwarded[0].second["\$source"])
        assertEquals(EventValue.Int64(500L), forwarded[0].second["amount"])

        // 3. 拦截相同 msg_id 重复上报
        assertEquals(
            BridgeProcessOutcome.REJECTED_DUPLICATE_MSG_ID,
            processor.process("https://h5.jack.com", validJson)
        )
        assertEquals(1, forwarded.size)
    }
}
