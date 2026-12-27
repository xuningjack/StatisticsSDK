package com.jack.statistics.core

import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.core.engine.DefaultStatisticsEngine
import com.jack.statistics.core.platform.PlatformEnvironment
import com.jack.statistics.core.platform.createDefaultPlatformEnvironment

/**
 * Core 模块装配引导器：将 DefaultStatisticsEngine 绑定到对外唯一门面 StatisticsSDK。
 */
public object StatisticsCore {
    public fun install(
        platformEnvironment: PlatformEnvironment = createDefaultPlatformEnvironment()
    ): DefaultStatisticsEngine {
        val engine = DefaultStatisticsEngine(env = platformEnvironment)
        StatisticsSDK.bindEngine(engine)
        return engine
    }
}
