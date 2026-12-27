package com.jack.statistics.api

import android.app.Application
import android.content.Context
import kotlin.concurrent.Volatile

/**
 * Android ApplicationContext 安全容器（仅持有全局 ApplicationContext）。
 */
public object AndroidContextHolder {
    @Volatile
    private var appContext: Application? = null

    public fun attach(context: Context) {
        val app = context.applicationContext as? Application
        if (app != null) {
            appContext = app
        }
    }

    public fun getApplication(): Application? = appContext

    public fun requireApplication(): Application =
        appContext ?: error("Android Application context not attached. Call StatisticsCore.install(application) first.")
}
