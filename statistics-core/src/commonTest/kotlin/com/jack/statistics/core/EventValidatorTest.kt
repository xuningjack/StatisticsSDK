package com.jack.statistics.core

import com.jack.statistics.api.ValidationConfig
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.model.TrackEvent
import com.jack.statistics.core.engine.EventValidator
import com.jack.statistics.core.engine.PiiSanitizerInterceptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EventValidatorTest {

    @Test
    fun rejectsInvalidEventNamesAndAcceptsValidAndSystemNames() {
        val validator = EventValidator(ValidationConfig())

        assertFalse(validator.validate("InvalidCamelCase", emptyMap()).isValid)
        assertFalse(validator.validate("123_start_num", emptyMap()).isValid)
        assertFalse(validator.validate("a", emptyMap()).isValid)
        assertFalse(validator.validate("bad-event!", emptyMap()).isValid)

        assertTrue(validator.validate("order_pay_success", emptyMap()).isValid)
        assertTrue(validator.validate("\$app_start", emptyMap()).isValid)
    }

    @Test
    fun enforcesNumericTypeLockingAndStringTruncation() {
        val validator = EventValidator(
            ValidationConfig(maxPropertyCount = 3, maxStringLength = 10, maxArraySize = 2)
        )

        val first = validator.validate(
            "checkout_submit",
            mapOf(
                "price" to EventValue.Int64(199),
                "note" to EventValue.Str("0123456789ABCDEF"),
                "tags" to EventValue.StrArray(listOf("a", "b", "c")),
                "extra_dropped" to EventValue.Bool(true)
            )
        )
        assertTrue(first.isValid)
        assertEquals(3, first.sanitizedProperties.size)
        val noteVal = (first.sanitizedProperties["note"] as EventValue.Str).value
        assertTrue(noteVal.startsWith("0123456789") && noteVal.endsWith("...[TRUNCATED]"))
        assertEquals(2, (first.sanitizedProperties["tags"] as EventValue.StrArray).value.size)

        // 同一属性已锁定为 Int64，后续传入 Float64 应拒绝以防数仓冲突
        val second = validator.validate(
            "checkout_submit",
            mapOf("price" to EventValue.Float64(19.99))
        )
        assertTrue(second.isValid)
        assertFalse("price" in second.sanitizedProperties)
        assertTrue(second.warnings.any { it.contains("Numeric type mismatch") })
    }

    @Test
    fun masksSensitiveKeysAndPiiPatterns() {
        val sanitizer = PiiSanitizerInterceptor(ValidationConfig(enablePiiAutoMask = true))
        val event = TrackEvent(
            eventId = "e1",
            eventName = "user_feedback",
            clientTimeMs = 1000L,
            calibratedTimeMs = 1000L,
            monotonicElapsedMs = 10L,
            sessionId = "s1",
            seqId = 1L,
            source = "test",
            distinctId = "anon_1",
            properties = mapOf(
                "user_mobile" to EventValue.Str("13800138000"),
                "comment" to EventValue.Str("Contact 13912345678 or alice@example.com")
            )
        )
        val cleaned = sanitizer.intercept(event)
        assertEquals("***MASKED***", (cleaned.properties["user_mobile"] as EventValue.Str).value)
        val comment = (cleaned.properties["comment"] as EventValue.Str).value
        assertFalse(comment.contains("13912345678"))
        assertFalse(comment.contains("alice@example.com"))
        assertTrue(comment.contains("139****5678"))
        assertTrue(comment.contains("al***@example.com"))
    }
}
