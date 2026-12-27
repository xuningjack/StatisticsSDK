package com.jack.statistics.api.spi

import com.jack.statistics.api.model.TrackEvent

/**
 * 自定义事件过滤器/拦截器：返回修改后的事件继续管线，返回 null 表示过滤丢弃该事件。
 */
public fun interface EventInterceptor {
    public fun intercept(event: TrackEvent): TrackEvent?
}
