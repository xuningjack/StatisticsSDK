package com.jack.statistics.api.model

/**
 * 双端隐私合规状态机（适配国内《个人信息保护法》与 Google Play User Data Policy）。
 */
public enum class PrivacyMode {
    /**
     * 未获用户明确同意阶段：严禁读取设备标识或敏感端侧信息，严禁建盘或发起网络请求，
     * 仅允许在内存环形队列暂存无标识基础事件。
     */
    UNCONSENTED_BASIC,

    /**
     * 用户已同意隐私政策阶段：启用本地持久化存储、外部合规注入的 OAID/GAID/IDFA 及正常网络上报。
     */
    CONSENTED_FULL,

    /**
     * 用户撤回同意或主动关闭个性化统计：立即停止采集与上报，按配置清理本地缓存与匿名 ID。
     */
    OPT_OUT
}
