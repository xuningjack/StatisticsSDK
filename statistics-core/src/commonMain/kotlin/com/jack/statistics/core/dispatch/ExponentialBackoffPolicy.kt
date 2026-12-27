package com.jack.statistics.core.dispatch

import kotlin.math.min
import kotlin.random.Random

/**
 * 指数退避重试与弱网降频计算器：
 * 连续失败时按 base * 2^(attempt-1) 并叠加 +/-20% 随机抖动，防止雪崩与无限循环耗电。
 */
public class ExponentialBackoffPolicy(
    private val baseDelayMs: Long = 2_000L,
    private val maxRetryCount: Int = 5,
    private val maxDelayMs: Long = 64_000L,
    private val weakNetworkMultiplier: Int = 3,
    private val random: Random = Random.Default
) {
    private var consecutiveFailures: Int = 0

    public fun onSuccess() {
        consecutiveFailures = 0
    }

    public fun onFailure(): Int {
        consecutiveFailures++
        return consecutiveFailures
    }

    public fun currentFailures(): Int = consecutiveFailures

    public fun shouldPauseAfterFailure(): Boolean = consecutiveFailures > maxRetryCount

    public fun nextDelayMillis(isWeakNetwork: Boolean, serverRetryAfterMs: Long? = null): Long {
        if (serverRetryAfterMs != null && serverRetryAfterMs > 0L) {
            return serverRetryAfterMs.coerceAtMost(maxDelayMs * 2)
        }
        val shift = (consecutiveFailures - 1).coerceIn(0, 10)
        val exponential = min(baseDelayMs * (1L shl shift), maxDelayMs)
        val jitterFactor = 0.8 + random.nextDouble() * 0.4
        val jittered = (exponential * jitterFactor).toLong()
        return if (isWeakNetwork) {
            jittered * weakNetworkMultiplier.coerceAtLeast(1)
        } else {
            jittered
        }
    }
}
