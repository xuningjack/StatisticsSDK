package com.jack.statistics.core.storage.memory

import com.jack.statistics.api.model.OverflowPolicy
import com.jack.statistics.api.model.TrackEvent
import com.jack.statistics.api.spi.EventStorageEngine
import com.jack.statistics.api.spi.StoredEventBatch
import com.jack.statistics.core.monitor.SdkSelfMonitor

/**
 * 固定容量环形内存存储引擎：
 * 用于隐私政策未同意前的无标识暂存、磁盘空间耗尽自动降级以及纯内存单元测试。
 */
public class MemoryRingStorageEngine(
    private val maxCapacity: Int = 1000,
    private val overflowPolicy: OverflowPolicy = OverflowPolicy.DROP_OLDEST,
    private val selfMonitor: SdkSelfMonitor? = null
) : EventStorageEngine {

    private val queue: ArrayDeque<TrackEvent> = ArrayDeque(minOf(maxCapacity, 128))
    private var inflightBatchId: String? = null
    private var inflightCount: Int = 0
    private var batchSeq: Long = 0L

    override suspend fun initialize() {
        // 内存存储无需磁盘初始化
    }

    override suspend fun append(event: TrackEvent): Boolean {
        if (queue.size >= maxCapacity) {
            selfMonitor?.increment(SdkSelfMonitor.QUEUE_OVERFLOW_DROPPED)
            when (overflowPolicy) {
                OverflowPolicy.DROP_OLDEST -> {
                    if (inflightCount == 0 && queue.isNotEmpty()) {
                        queue.removeFirst()
                    } else if (queue.size > inflightCount) {
                        queue.removeAt(inflightCount)
                    } else {
                        return false
                    }
                }
                OverflowPolicy.DROP_NEWEST -> return false
            }
        }
        queue.addLast(event)
        return true
    }

    override suspend fun peekBatch(maxCount: Int, maxBytes: Int): StoredEventBatch? {
        if (inflightBatchId != null || queue.isEmpty()) return null
        val count = minOf(maxCount.coerceAtLeast(1), queue.size)
        val batchEvents = ArrayList<TrackEvent>(count)
        for (i in 0 until count) {
            batchEvents += queue[i]
        }
        batchSeq++
        val id = "mem_batch_$batchSeq"
        inflightBatchId = id
        inflightCount = count
        return StoredEventBatch(batchId = id, events = batchEvents)
    }

    override suspend fun ackBatch(batchId: String) {
        if (inflightBatchId != batchId) return
        repeat(minOf(inflightCount, queue.size)) {
            queue.removeFirst()
        }
        inflightBatchId = null
        inflightCount = 0
    }

    override suspend fun nackBatch(batchId: String) {
        if (inflightBatchId != batchId) return
        inflightBatchId = null
        inflightCount = 0
    }

    override suspend fun flushBuffer() {
        // 内存模式无缓冲刷盘动作
    }

    override suspend fun trimExpiredAndOverQuota() {
        while (queue.size > maxCapacity && inflightCount == 0) {
            queue.removeFirst()
        }
    }

    override suspend fun clearAll() {
        queue.clear()
        inflightBatchId = null
        inflightCount = 0
    }

    override suspend fun pendingCount(): Int = queue.size

    public fun drainAll(): List<TrackEvent> {
        val all = queue.toList()
        queue.clear()
        inflightBatchId = null
        inflightCount = 0
        return all
    }
}
