package com.jack.statistics.api

import com.jack.statistics.api.model.EventValue

/**
 * 强类型事件属性构建器 DSL，支持链式与 Lambda 风格。
 */
public class EventPropertiesBuilder {
    private val map: LinkedHashMap<String, EventValue> = LinkedHashMap()

    public fun putString(key: String, value: String?): EventPropertiesBuilder = apply {
        if (value != null) {
            map[key] = EventValue.Str(value)
        }
    }

    public fun putLong(key: String, value: Long): EventPropertiesBuilder = apply {
        map[key] = EventValue.Int64(value)
    }

    public fun putInt(key: String, value: Int): EventPropertiesBuilder = apply {
        map[key] = EventValue.Int64(value.toLong())
    }

    public fun putDouble(key: String, value: Double): EventPropertiesBuilder = apply {
        if (!value.isNaN() && !value.isInfinite()) {
            map[key] = EventValue.Float64(value)
        }
    }

    public fun putBoolean(key: String, value: Boolean): EventPropertiesBuilder = apply {
        map[key] = EventValue.Bool(value)
    }

    public fun putStringList(key: String, values: List<String>): EventPropertiesBuilder = apply {
        map[key] = EventValue.StrArray(values.toList())
    }

    public fun putValue(key: String, value: EventValue): EventPropertiesBuilder = apply {
        map[key] = value
    }

    public fun build(): Map<String, EventValue> = map.toMap()
}
