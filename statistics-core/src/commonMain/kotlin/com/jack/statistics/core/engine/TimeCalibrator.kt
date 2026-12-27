package com.jack.statistics.core.engine

import kotlin.concurrent.Volatile

/**
 * 基于服务端时间戳 + 系统单调时钟 (elapsedRealtime / systemUptime) 的时间校正器。
 * 即使运行期间设备系统时间被用户修改，calibratedTimeMs 依然严格保持单调正确。
 */
public class TimeCalibrator {
    @Volatile
    private var syncedServerTimeMs: Long? = null

    @Volatile
    private var syncedMonotonicMs: Long = 0L

    public fun isCalibrated(): Boolean = syncedServerTimeMs != null

    public fun syncServerTime(serverTimeMs: Long, currentMonotonicMs: Long) {
        if (serverTimeMs <= 0L) return
        syncedServerTimeMs = serverTimeMs
        syncedMonotonicMs = currentMonotonicMs
    }

    public fun calibratedTimeMillis(clientEpochMs: Long, currentMonotonicMs: Long): Long {
        val baseServer = syncedServerTimeMs ?: return clientEpochMs
        val elapsedDelta = (currentMonotonicMs - syncedMonotonicMs).coerceAtLeast(0L)
        return baseServer + elapsedDelta
    }
}
