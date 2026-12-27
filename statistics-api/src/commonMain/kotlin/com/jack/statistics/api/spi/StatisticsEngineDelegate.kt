package com.jack.statistics.api.spi

import com.jack.statistics.api.SdkConfig
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.model.PrivacyMode

/**
 * API 层与 Core 核心引擎层的内部解耦委托契约。
 */
public interface StatisticsEngineDelegate {
    public fun preInit(config: SdkConfig)
    public fun start()
    public fun setPrivacyMode(mode: PrivacyMode, clearLocalDataOnOptOut: Boolean)
    public fun getPrivacyMode(): PrivacyMode
    public fun enable()
    public fun disable()
    public fun isEnabled(): Boolean
    public fun track(eventName: String, properties: Map<String, EventValue>, priority: EventPriority)
    public fun trackMap(eventName: String, properties: Map<String, Any?>, priority: EventPriority)
    public fun login(userId: String)
    public fun logout(regenerateAnonymousId: Boolean)
    public fun resetAnonymousIdAndClearData()
    public fun getDistinctId(): String
    public fun getUserId(): String?
    public fun setUserProfile(properties: Map<String, EventValue>, setOnce: Boolean)
    public fun setSuperProperties(properties: Map<String, EventValue>)
    public fun unregisterSuperProperty(key: String)
    public fun clearSuperProperties()
    public fun registerDynamicSuperProperties(provider: () -> Map<String, EventValue>)
    public fun installPlugin(plugin: StatisticsPlugin)
    public fun addInterceptor(interceptor: EventInterceptor)
    public fun addReporter(reporter: EventReporter)
    public fun registerLogSink(sink: SdkLogSink)
    public fun flush()
    public fun onAppForeground()
    public fun onAppBackground()
    public fun getSelfMonitorSnapshot(): Map<String, Long>
}
