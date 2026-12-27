package com.jack.statistics.autotrack

import com.jack.statistics.api.SdkConfig
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.PrivacyMode
import com.jack.statistics.api.spi.StatisticsPlugin

/**
 * 自动采集风控配置（支持黑白名单、点击防抖、曝光口径与按需开关）。
 */
public data class AutoTrackConfig(
    public val enableSessionTracking: Boolean = true,
    public val enablePageViewTracking: Boolean = true,
    public val enableClickTracking: Boolean = false,
    public val enableExposureTracking: Boolean = false,
    public val clickDebounceMs: Long = 500L,
    public val exposureMinVisibleRatio: Float = 0.5f,
    public val exposureMinStayMs: Long = 500L,
    public val pageBlacklist: Set<String> = emptySet(),
    public val pageWhitelist: Set<String> = emptySet(),
    public val viewIdBlacklist: Set<String> = emptySet()
)

public expect class PlatformAutoTrackBinder(config: AutoTrackConfig) {
    public fun bind()
    public fun unbind()
}

public class AutoTrackPlugin(
    public val autoTrackConfig: AutoTrackConfig = AutoTrackConfig()
) : StatisticsPlugin {

    override val name: String = "AutoTrackPlugin"
    private var binder: PlatformAutoTrackBinder? = null

    override fun onInstall(config: SdkConfig, privacyMode: PrivacyMode) {
        if (privacyMode == PrivacyMode.CONSENTED_FULL) {
            ensureBound()
        }
    }

    override fun onPrivacyModeChanged(mode: PrivacyMode) {
        if (mode == PrivacyMode.CONSENTED_FULL) {
            ensureBound()
        } else if (mode == PrivacyMode.OPT_OUT) {
            onShutdown()
        }
    }

    override fun onShutdown() {
        binder?.unbind()
        binder = null
    }

    private fun ensureBound() {
        if (binder == null) {
            val instance = PlatformAutoTrackBinder(autoTrackConfig)
            instance.bind()
            binder = instance
        }
    }
}

internal fun AutoTrackConfig.shouldTrackPage(pageName: String): Boolean {
    if (pageName.isBlank()) return false
    if (pageName in pageBlacklist) return false
    if (pageWhitelist.isNotEmpty() && pageName !in pageWhitelist) return false
    return true
}

internal fun emitPageViewEvent(pageName: String, containerType: String) {
    StatisticsSDK.track("\$page_view") {
        putString("page_name", pageName)
        putString("container_type", containerType)
    }
}
