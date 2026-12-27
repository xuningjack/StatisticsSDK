package com.jack.statistics.core.engine

import com.jack.statistics.api.ValidationConfig
import com.jack.statistics.api.model.EventValue

public data class ValidationResult(
    val isValid: Boolean,
    val sanitizedProperties: Map<String, EventValue> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val rejectReason: String? = null
)

/**
 * 大前端统一口径数据校验器：
 * 1. 强约束事件名与属性名正则 (长度 2..64，仅允许小写字母/数字/下划线，内置事件允许 $ 开头)
 * 2. 强约束属性数量上限与字符串/数组长度上限，超限截断并输出明确告警
 * 3. 会话内锁定同名数值属性的类型 (Int64 vs Float64)，防止数仓字段类型冲突
 */
public class EventValidator(
    private val config: ValidationConfig
) {
    private enum class NumericKind { INT64, FLOAT64 }

    private val lockedNumericTypes: MutableMap<String, NumericKind> = LinkedHashMap()

    public fun validate(
        eventName: String,
        rawProperties: Map<String, EventValue>
    ): ValidationResult {
        if (!isValidEventName(eventName)) {
            return ValidationResult(
                isValid = false,
                rejectReason = "Invalid event name '$eventName'. Must match ^[a-z][a-z0-9_]{1,63}$ (or system event starting with '$')."
            )
        }

        val warnings = mutableListOf<String>()
        val sanitized = LinkedHashMap<String, EventValue>()

        for ((key, value) in rawProperties) {
            if (sanitized.size >= config.maxPropertyCount) {
                warnings += "Property count exceeded limit (${config.maxPropertyCount}); dropped '$key'."
                continue
            }
            if (!isValidPropertyKey(key)) {
                warnings += "Dropped invalid property key '$key'."
                continue
            }
            if (key in RESERVED_KEYS) {
                warnings += "Dropped reserved property key '$key'."
                continue
            }

            when (value) {
                is EventValue.Str -> {
                    if (value.value.length > config.maxStringLength) {
                        val truncated = value.value.take(config.maxStringLength) + TRUNCATED_SUFFIX
                        sanitized[key] = EventValue.Str(truncated)
                        warnings += "Property '$key' exceeded ${config.maxStringLength} chars and was truncated."
                    } else {
                        sanitized[key] = value
                    }
                }
                is EventValue.Int64 -> {
                    val existing = lockedNumericTypes[key]
                    if (existing == null) {
                        lockedNumericTypes[key] = NumericKind.INT64
                        sanitized[key] = value
                    } else if (existing == NumericKind.INT64) {
                        sanitized[key] = value
                    } else {
                        warnings += "Numeric type mismatch for '$key': locked as Float64, received Int64; converted safely."
                        sanitized[key] = EventValue.Float64(value.value.toDouble())
                    }
                }
                is EventValue.Float64 -> {
                    if (value.value.isNaN() || value.value.isInfinite()) {
                        warnings += "Dropped non-finite Float64 for '$key'."
                        continue
                    }
                    val existing = lockedNumericTypes[key]
                    if (existing == null) {
                        lockedNumericTypes[key] = NumericKind.FLOAT64
                        sanitized[key] = value
                    } else if (existing == NumericKind.FLOAT64) {
                        sanitized[key] = value
                    } else {
                        warnings += "Numeric type mismatch for '$key': locked as Int64, received Float64; dropped to protect schema."
                    }
                }
                is EventValue.Bool -> sanitized[key] = value
                is EventValue.StrArray -> {
                    val limited = value.value.take(config.maxArraySize).map { elem ->
                        if (elem.length > config.maxArrayElementLength) {
                            elem.take(config.maxArrayElementLength) + TRUNCATED_SUFFIX
                        } else {
                            elem
                        }
                    }
                    if (value.value.size > config.maxArraySize) {
                        warnings += "Array property '$key' exceeded ${config.maxArraySize} items and was truncated."
                    }
                    sanitized[key] = EventValue.StrArray(limited)
                }
            }
        }

        return ValidationResult(
            isValid = true,
            sanitizedProperties = sanitized,
            warnings = warnings
        )
    }

    public fun convertRawMap(raw: Map<String, Any?>): Map<String, EventValue> {
        val result = LinkedHashMap<String, EventValue>(raw.size)
        for ((k, v) in raw) {
            if (v == null) continue
            when (v) {
                is EventValue -> result[k] = v
                is String -> result[k] = EventValue.Str(v)
                is Boolean -> result[k] = EventValue.Bool(v)
                is Byte -> result[k] = EventValue.Int64(v.toLong())
                is Short -> result[k] = EventValue.Int64(v.toLong())
                is Int -> result[k] = EventValue.Int64(v.toLong())
                is Long -> result[k] = EventValue.Int64(v)
                is Float -> if (!v.isNaN() && !v.isInfinite()) result[k] = EventValue.Float64(v.toDouble())
                is Double -> if (!v.isNaN() && !v.isInfinite()) result[k] = EventValue.Float64(v)
                is Iterable<*> -> {
                    val list = v.mapNotNull { it?.toString() }
                    result[k] = EventValue.StrArray(list)
                }
                else -> {
                    // 禁止随意嵌套超大对象，仅提取受限字符串描述
                    result[k] = EventValue.Str(v.toString().take(config.maxStringLength))
                }
            }
        }
        return result
    }

    private fun isValidEventName(name: String): Boolean {
        if (name.length !in 2..64) return false
        return if (name.startsWith("$")) {
            SYSTEM_NAME_REGEX.matches(name)
        } else {
            USER_NAME_REGEX.matches(name)
        }
    }

    private fun isValidPropertyKey(key: String): Boolean {
        if (key.length !in 1..64) return false
        return if (key.startsWith("$")) {
            SYSTEM_NAME_REGEX.matches(key)
        } else {
            PROPERTY_KEY_REGEX.matches(key)
        }
    }

    public companion object {
        private val USER_NAME_REGEX = Regex("^[a-z][a-z0-9_]{1,63}$")
        private val SYSTEM_NAME_REGEX = Regex("^\\$[a-z_][a-z0-9_]{1,62}$")
        private val PROPERTY_KEY_REGEX = Regex("^[a-z][a-z0-9_]{0,63}$")
        private const val TRUNCATED_SUFFIX = "...[TRUNCATED]"
        private val RESERVED_KEYS = setOf(
            "event_id", "event", "client_time_ms", "calibrated_time_ms",
            "distinct_id", "user_id", "sdk_version"
        )
    }
}
