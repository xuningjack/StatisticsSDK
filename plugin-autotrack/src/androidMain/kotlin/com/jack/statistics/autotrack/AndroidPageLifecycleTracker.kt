package com.jack.statistics.autotrack

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import com.jack.statistics.api.AndroidContextHolder

/**
 * Android Activity & AndroidX Fragment 页面与前后台会话自动采集器。
 * 回调中仅提取页面名称字符串快照，不长期缓存页面对象引用。
 */
public actual class PlatformAutoTrackBinder actual constructor(
    private val config: AutoTrackConfig
) {
    private val sessionTracker = SessionTracker()
    private var lifecycleCallbacks: Application.ActivityLifecycleCallbacks? = null

    private val fragmentCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentResumed(fm: FragmentManager, f: Fragment) {
            if (!config.enablePageViewTracking) return
            val name = f::class.java.simpleName
            if (config.shouldTrackPage(name)) {
                emitPageViewEvent(pageName = name, containerType = "androidx_fragment")
            }
        }
    }

    public actual fun bind() {
        val app = AndroidContextHolder.getApplication() ?: return
        if (lifecycleCallbacks != null) return

        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (config.enablePageViewTracking && activity is FragmentActivity) {
                    activity.supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentCallbacks, true)
                }
                if (config.enableClickTracking) {
                    SafeWindowClickTracker.attach(activity, config)
                }
            }

            override fun onActivityStarted(activity: Activity) {
                if (config.enableSessionTracking) {
                    sessionTracker.onPageStarted(SystemClock.elapsedRealtime())
                }
            }

            override fun onActivityResumed(activity: Activity) {
                if (!config.enablePageViewTracking) return
                val name = activity::class.java.simpleName
                if (config.shouldTrackPage(name)) {
                    emitPageViewEvent(pageName = name, containerType = "android_activity")
                }
            }

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) {
                if (config.enableSessionTracking) {
                    sessionTracker.onPageStopped(SystemClock.elapsedRealtime())
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                if (activity is FragmentActivity) {
                    activity.supportFragmentManager.unregisterFragmentLifecycleCallbacks(fragmentCallbacks)
                }
            }
        }

        app.registerActivityLifecycleCallbacks(callbacks)
        lifecycleCallbacks = callbacks
    }

    public actual fun unbind() {
        val app = AndroidContextHolder.getApplication()
        lifecycleCallbacks?.let { app?.unregisterActivityLifecycleCallbacks(it) }
        lifecycleCallbacks = null
    }
}
