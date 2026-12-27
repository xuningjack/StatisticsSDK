package com.jack.statistics.api.spi

import com.jack.statistics.api.model.TrackEvent

/**
 * 本地存储批次句柄。
 */
public data class StoredEventBatch(
    public val batchId: String,
    public val events: List<TrackEvent>
)

/**
 * 可配置事件存储引擎 SPI（支持 LOGAN_MMAP / MEMORY_ONLY / CUSTOM）。
 */
public interface EventStorageEngine {
    public suspend fun initialize()
    public suspend fun append(event: TrackEvent): Boolean
    public suspend fun peekBatch(maxCount: Int, maxBytes: Int = 512 * 1024): StoredEventBatch?
    public suspend fun ackBatch(batchId: String)
    public suspend fun nackBatch(batchId: String)
    public suspend fun flushBuffer()
    public suspend fun trimExpiredAndOverQuota()
    public suspend fun clearAll()
    public suspend fun pendingCount(): Int
}
