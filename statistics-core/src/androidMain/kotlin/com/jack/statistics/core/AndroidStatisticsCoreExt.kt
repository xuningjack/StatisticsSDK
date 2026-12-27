package com.jack.statistics.core

import android.app.Application
import com.jack.statistics.api.AndroidContextHolder
import com.jack.statistics.core.engine.DefaultStatisticsEngine
import com.jack.statistics.core.platform.AndroidPlatformEnvironment

/**
 * Android 宿主一键安装核心引擎便捷扩展。
 */
public fun StatisticsCore.install(application: Application): DefaultStatisticsEngine {
    AndroidContextHolder.attach(application)
    return install(AndroidPlatformEnvironment(application))
}
