package com.jack.statistics.api.model

/**
 * 内存入队通道满载时的溢出保护策略。
 */
public enum class OverflowPolicy {
    /** 淘汰最旧事件，优先保留最新产生的业务事件 */
    DROP_OLDEST,

    /** 丢弃新进入事件，保持先入队列的顺序完整 */
    DROP_NEWEST
}
