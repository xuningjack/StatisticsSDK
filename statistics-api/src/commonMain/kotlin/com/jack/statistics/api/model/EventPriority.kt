package com.jack.statistics.api.model

/**
 * 事件优先级：决定采样资格与上报调度紧急度。
 */
public enum class EventPriority {
    /** 高频低价值事件（如滚动、曝光），允许参与事件级采样与队列溢出优先淘汰 */
    LOW_SAMPLEABLE,

    /** 默认业务事件，按批量/定时/退后台策略正常上报 */
    NORMAL,

    /** 核心转化事件（如支付确认、登录关联），立即落盘并触发即时上报 */
    IMMEDIATE
}
