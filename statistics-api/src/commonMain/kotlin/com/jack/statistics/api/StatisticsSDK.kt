package com.jack.statistics.api

import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.model.PrivacyMode
import com.jack.statistics.api.spi.EventInterceptor
import com.jack.statistics.api.spi.EventReporter
import com.jack.statistics.api.spi.SdkLogSink
import com.jack.statistics.api.spi.StatisticsEngineDelegate
import com.jack.statistics.api.spi.StatisticsPlugin
import kotlin.concurrent.Volatile

/**
 * StatisticsSDK 业务唯一对外入口（极简门面，零内部实现暴露）。
 */
public object StatisticsSDK {
    public const val SDK_VERSION: String = "1.0.0"

    @Volatile
    private var delegate: StatisticsEngineDelegate? = null

    /** 由 :statistics-core 或自定义测试替身绑定底层核心引擎。 */
    public fun bindEngine(engine: StatisticsEngineDelegate) {
        delegate = engine
    }

    public fun isEngineBound(): Boolean = delegate != null

    public fun preInit(config: SdkConfig) {
        requireDelegate().preInit(config)
    }

    public fun start() {
        requireDelegate().start()
    }

    public fun setPrivacyMode(mode: PrivacyMode, clearLocalDataOnOptOut: Boolean = true) {
        requireDelegate().setPrivacyMode(mode, clearLocalDataOnOptOut)
    }

    public fun getPrivacyMode(): PrivacyMode =
        delegate?.getPrivacyMode() ?: PrivacyMode.UNCONSENTED_BASIC

    public fun enable() {
        delegate?.enable()
    }

    public fun disable() {
        delegate?.disable()
    }

    public fun isEnabled(): Boolean = delegate?.isEnabled() ?: false

    public fun track(
        eventName: String,
        priority: EventPriority = EventPriority.NORMAL,
        block: (EventPropertiesBuilder.() -> Unit)? = null
    ) {
        val props = if (block != null) {
            EventPropertiesBuilder().apply(block).build()
        } else {
            emptyMap()
        }
        delegate?.track(eventName, props, priority)
    }

    public fun trackMap(
        eventName: String,
        properties: Map<String, Any?> = emptyMap(),
        priority: EventPriority = EventPriority.NORMAL
    ) {
        delegate?.trackMap(eventName, properties, priority)
    }

    public fun login(userId: String) {
        delegate?.login(userId)
    }

    public fun logout(regenerateAnonymousId: Boolean = false) {
        delegate?.logout(regenerateAnonymousId)
    }

    public fun resetAnonymousIdAndClearData() {
        delegate?.resetAnonymousIdAndClearData()
    }

    public fun getDistinctId(): String = delegate?.getDistinctId().orEmpty()

    public fun getUserId(): String? = delegate?.getUserId()

    public fun setUserProfile(setOnce: Boolean = false, block: EventPropertiesBuilder.() -> Unit) {
        val props = EventPropertiesBuilder().apply(block).build()
        delegate?.setUserProfile(props, setOnce)
    }

    public fun setSuperProperties(block: EventPropertiesBuilder.() -> Unit) {
        val props = EventPropertiesBuilder().apply(block).build()
        delegate?.setSuperProperties(props)
    }

    public fun unregisterSuperProperty(key: String) {
        delegate?.unregisterSuperProperty(key)
    }

    public fun clearSuperProperties() {
        delegate?.clearSuperProperties()
    }

    public fun registerDynamicSuperProperties(provider: () -> Map<String, EventValue>) {
        delegate?.registerDynamicSuperProperties(provider)
    }

    public fun installPlugin(plugin: StatisticsPlugin) {
        delegate?.installPlugin(plugin)
    }

    public fun addInterceptor(interceptor: EventInterceptor) {
        delegate?.addInterceptor(interceptor)
    }

    public fun addReporter(reporter: EventReporter) {
        delegate?.addReporter(reporter)
    }

    public fun registerLogSink(sink: SdkLogSink) {
        delegate?.registerLogSink(sink)
    }

    public fun flush() {
        delegate?.flush()
    }

    public fun notifyAppForeground() {
        delegate?.onAppForeground()
    }

    public fun notifyAppBackground() {
        delegate?.onAppBackground()
    }

    public fun getSelfMonitorSnapshot(): Map<String, Long> =
        delegate?.getSelfMonitorSnapshot() ?: emptyMap()

    private fun requireDelegate(): StatisticsEngineDelegate =
        delegate ?: error("StatisticsSDK engine is not bound. Call StatisticsCore.install(...) before preInit().")
}
