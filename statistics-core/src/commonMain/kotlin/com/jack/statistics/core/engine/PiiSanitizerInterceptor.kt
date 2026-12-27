package com.jack.statistics.core.engine

import com.jack.statistics.api.ValidationConfig
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.model.TrackEvent
import com.jack.statistics.api.spi.EventInterceptor

/**
 * 内置 PII 敏感信息脱敏拦截器：
 * 1. 命中敏感键名黑名单（phone/mobile/id_card/password/token 等）直接掩码
 * 2. 正则扫描普通字符串值中的中国大陆手机号、18 位身份证号与电子邮箱并执行安全脱敏
 */
public class PiiSanitizerInterceptor(
    private val config: ValidationConfig
) : EventInterceptor {

    override fun intercept(event: TrackEvent): TrackEvent {
        if (!config.enablePiiAutoMask || event.properties.isEmpty()) return event
        var modified = false
        val cleaned = LinkedHashMap<String, EventValue>(event.properties.size)
        for ((key, value) in event.properties) {
            val lowerKey = key.lowercase()
            val isBlacklisted = config.sensitiveKeyBlacklist.any { lowerKey.contains(it) }
            if (isBlacklisted) {
                cleaned[key] = EventValue.Str(MASKED_SENSITIVE)
                modified = true
                continue
            }
            when (value) {
                is EventValue.Str -> {
                    val masked = maskString(value.value)
                    if (masked != value.value) {
                        cleaned[key] = EventValue.Str(masked)
                        modified = true
                    } else {
                        cleaned[key] = value
                    }
                }
                is EventValue.StrArray -> {
                    var arrChanged = false
                    val newList = value.value.map { elem ->
                        val m = maskString(elem)
                        if (m != elem) arrChanged = true
                        m
                    }
                    if (arrChanged) {
                        cleaned[key] = EventValue.StrArray(newList)
                        modified = true
                    } else {
                        cleaned[key] = value
                    }
                }
                else -> cleaned[key] = value
            }
        }
        return if (modified) event.copy(properties = cleaned) else event
    }

    private fun maskString(input: String): String {
        var out = input
        out = ID_CARD_REGEX.replace(out) { m ->
            val v = m.value
            "${v.take(3)}***********${v.takeLast(4)}"
        }
        out = CN_PHONE_REGEX.replace(out) { m ->
            val v = m.value
            "${v.take(3)}****${v.takeLast(4)}"
        }
        out = EMAIL_REGEX.replace(out) { m ->
            val parts = m.value.split("@")
            val user = parts[0]
            val maskedUser = if (user.length <= 2) "***" else "${user.take(2)}***"
            "$maskedUser@${parts[1]}"
        }
        return out
    }

    private companion object {
        const val MASKED_SENSITIVE = "***MASKED***"
        val ID_CARD_REGEX = Regex("\\b[1-9]\\d{5}(19|20)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])\\d{3}[0-9Xx]\\b")
        val CN_PHONE_REGEX = Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)")
        val EMAIL_REGEX = Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b")
    }
}
