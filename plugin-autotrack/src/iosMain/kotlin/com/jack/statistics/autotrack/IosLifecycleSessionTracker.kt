package com.jack.statistics.autotrack

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.darwin.NSObjectProtocol

/**
 * iOS UIApplication 前后台会话自动追踪绑定器。
 */
public actual class PlatformAutoTrackBinder actual constructor(
    private val config: AutoTrackConfig
) {
    private val sessionTracker = SessionTracker()
    private var fgObserver: NSObjectProtocol? = null
    private var bgObserver: NSObjectProtocol? = null

    public actual fun bind() {
        if (!config.enableSessionTracking) return
        val center = NSNotificationCenter.defaultCenter
        if (fgObserver == null) {
            fgObserver = center.addObserverForName(
                name = UIApplicationDidBecomeActiveNotification,
                `object` = null,
                queue = null
            ) {
                val monoMs = (NSProcessInfo.processInfo.systemUptime * 1000.0).toLong()
                sessionTracker.onPageStarted(monoMs)
            }
        }
        if (bgObserver == null) {
            bgObserver = center.addObserverForName(
                name = UIApplicationDidEnterBackgroundNotification,
                `object` = null,
                queue = null
            ) {
                val monoMs = (NSProcessInfo.processInfo.systemUptime * 1000.0).toLong()
                sessionTracker.onPageStopped(monoMs)
            }
        }
    }

    public actual fun unbind() {
        val center = NSNotificationCenter.defaultCenter
        fgObserver?.let { center.removeObserver(it) }
        bgObserver?.let { center.removeObserver(it) }
        fgObserver = null
        bgObserver = null
    }
}
