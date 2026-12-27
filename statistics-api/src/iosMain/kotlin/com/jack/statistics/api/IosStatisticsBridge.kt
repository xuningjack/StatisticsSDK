package com.jack.statistics.api

import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.PrivacyMode

/**
 * iOS Swift / Objective-C 便捷桥接封装，消除 Kotlin 泛型 Lambda 在 Swift 侧的调用摩擦。
 */
public object IosStatisticsBridge {
    public fun trackEvent(
        eventName: String,
        properties: Map<String, Any?> = emptyMap(),
        immediate: Boolean = false
    ) {
        StatisticsSDK.trackMap(
            eventName = eventName,
            properties = properties,
            priority = if (immediate) EventPriority.IMMEDIATE else EventPriority.NORMAL
        )
    }

    public fun setPrivacyConsent(consented: Boolean) {
        StatisticsSDK.setPrivacyMode(
            if (consented) PrivacyMode.CONSENTED_FULL else PrivacyMode.OPT_OUT
        )
    }

    public fun login(userId: String) {
        StatisticsSDK.login(userId)
    }

    public fun logout(regenerateAnonymousId: Boolean = false) {
        StatisticsSDK.logout(regenerateAnonymousId)
    }

    public fun flush() {
        StatisticsSDK.flush()
    }
}
