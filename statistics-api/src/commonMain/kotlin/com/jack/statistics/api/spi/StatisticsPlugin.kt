package com.jack.statistics.api.spi

import com.jack.statistics.api.SdkConfig
import com.jack.statistics.api.model.PrivacyMode

/**
 * 可选功能插件生命周期协议（供 :plugin-autotrack / :plugin-apm / :plugin-netcheck 实现）。
 */
public interface StatisticsPlugin {
    public val name: String
    public fun onInstall(config: SdkConfig, privacyMode: PrivacyMode)
    public fun onPrivacyModeChanged(mode: PrivacyMode) {}
    public fun onShutdown() {}
}
