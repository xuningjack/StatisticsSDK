package com.jack.statistics.core.engine

import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue
import kotlin.random.Random

/**
 * 采样限流器与短时间窗口重复事件去重器。
 */
public class SamplerAndDeduplicator(
    initialSamplingRates: Map<String, Double>,
    private val dedupWindowMs: Long,
    private val random: Random = Random.Default
) {
    private val samplingRates: MutableMap<String, Double> = initialSamplingRates.toMutableMap()
    private val blockedEvents: MutableSet<String> = mutableSetOf()
    private val recentSignatures: LinkedHashMap<Int, Long> = LinkedHashMap()

    public fun updateRemoteRules(
        samplingOverrides: Map<String, Double>,
        blocked: Set<String>
    ) {
        samplingRates.putAll(samplingOverrides)
        blockedEvents.clear()
        blockedEvents.addAll(blocked)
    }

    public fun isBlocked(eventName: String): Boolean = eventName in blockedEvents

    public fun shouldSampleIn(eventName: String, priority: EventPriority): Boolean {
        if (priority == EventPriority.IMMEDIATE) return true
        val rate = samplingRates[eventName] ?: return true
        if (rate >= 1.0) return true
        if (rate <= 0.0) return false
        return random.nextDouble() < rate
    }

    public fun isDuplicate(
        eventName: String,
        properties: Map<String, EventValue>,
        monotonicNowMs: Long
    ): Boolean {
        if (dedupWindowMs <= 0L) return false
        val signature = 31 * eventName.hashCode() + properties.hashCode()
        val lastMs = recentSignatures[signature]
        if (lastMs != null && (monotonicNowMs - lastMs) < dedupWindowMs) {
            return true
        }
        recentSignatures[signature] = monotonicNowMs
        if (recentSignatures.size > MAX_DEDUP_ENTRIES) {
            val iterator = recentSignatures.entries.iterator()
            var removed = 0
            while (iterator.hasNext() && removed < MAX_DEDUP_ENTRIES / 4) {
                val entry = iterator.next()
                if (monotonicNowMs - entry.value >= dedupWindowMs || removed < 16) {
                    iterator.remove()
                    removed++
                }
            }
        }
        return false
    }

    private companion object {
        const val MAX_DEDUP_ENTRIES = 512
    }
}
