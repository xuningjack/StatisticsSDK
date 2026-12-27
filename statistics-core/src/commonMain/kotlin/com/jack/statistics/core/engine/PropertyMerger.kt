package com.jack.statistics.core.engine

import com.jack.statistics.api.model.EventValue

/**
 * 属性合并器：严格遵守 静态公共属性 < 动态公共属性 < 单事件属性 的覆盖优先级。
 */
public class PropertyMerger {
    private val superProperties: MutableMap<String, EventValue> = LinkedHashMap()
    private val dynamicProviders: MutableList<() -> Map<String, EventValue>> = mutableListOf()

    public fun putSuperProperties(properties: Map<String, EventValue>) {
        superProperties.putAll(properties)
    }

    public fun removeSuperProperty(key: String) {
        superProperties.remove(key)
    }

    public fun clearSuperProperties() {
        superProperties.clear()
    }

    public fun addDynamicProvider(provider: () -> Map<String, EventValue>) {
        dynamicProviders += provider
    }

    public fun merge(eventProperties: Map<String, EventValue>): Map<String, EventValue> {
        if (superProperties.isEmpty() && dynamicProviders.isEmpty()) {
            return eventProperties
        }
        val merged = LinkedHashMap<String, EventValue>(superProperties.size + eventProperties.size + 8)
        merged.putAll(superProperties)
        for (provider in dynamicProviders) {
            val dynamic = runCatching { provider() }.getOrNull()
            if (!dynamic.isNullOrEmpty()) {
                merged.putAll(dynamic)
            }
        }
        merged.putAll(eventProperties)
        return merged
    }
}
