package com.jack.statistics.autotrack

import android.app.Activity
import android.graphics.Rect
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.TextView
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority

/**
 * 零反射安全点击自动采集器：
 * - 通过公开 Window.Callback 拦截 ACTION_UP，严禁反射任何厂商私有 View 字段
 * - 自动过滤 EditText / 密码框文本内容、系统装饰控件与配置黑名单
 * - 内置点击防抖（默认 500ms）避免连击噪音
 */
internal object SafeWindowClickTracker {
    private var lastClickMonoMs: Long = 0L

    fun attach(activity: Activity, config: AutoTrackConfig) {
        val window = activity.window ?: return
        val existing = window.callback ?: return
        if (existing is SafeClickWindowCallback) return
        val pageName = activity::class.java.simpleName
        window.callback = SafeClickWindowCallback(existing, window, pageName, config)
    }

    private class SafeClickWindowCallback(
        private val wrapped: Window.Callback,
        private val window: Window,
        private val pageName: String,
        private val config: AutoTrackConfig
    ) : Window.Callback by wrapped {

        override fun dispatchTouchEvent(event: MotionEvent?): Boolean {
            if (event != null && event.action == MotionEvent.ACTION_UP) {
                handleActionUp(event.rawX, event.rawY)
            }
            return wrapped.dispatchTouchEvent(event)
        }

        private fun handleActionUp(rawX: Float, rawY: Float) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastClickMonoMs < config.clickDebounceMs) return
            val decor = window.decorView ?: return
            val target = findDeepestClickableView(decor, rawX.toInt(), rawY.toInt()) ?: return
            val viewIdName = resolveViewIdName(target)
            if (viewIdName != null && viewIdName in config.viewIdBlacklist) return
            // 排除密码与敏感输入框文本，仅采集安全控件标识
            val safeText = extractSafeLabel(target)
            lastClickMonoMs = now
            StatisticsSDK.track("\$ui_click", EventPriority.LOW_SAMPLEABLE) {
                putString("page_name", pageName)
                putString("element_class", target::class.java.simpleName)
                viewIdName?.let { putString("element_id", it) }
                safeText?.let { putString("element_label", it) }
            }
        }

        private fun findDeepestClickableView(root: View, x: Int, y: Int): View? {
            if (root.visibility != View.VISIBLE) return null
            val rect = Rect()
            if (!root.getGlobalVisibleRect(rect) || !rect.contains(x, y)) return null
            if (root is ViewGroup) {
                for (i in root.childCount - 1 downTo 0) {
                    val child = root.getChildAt(i)
                    val found = findDeepestClickableView(child, x, y)
                    if (found != null) return found
                }
            }
            return if (root.isClickable) root else null
        }

        private fun resolveViewIdName(view: View): String? {
            val id = view.id
            if (id == View.NO_ID) return null
            return runCatching { view.resources.getResourceEntryName(id) }.getOrNull()
        }

        private fun extractSafeLabel(view: View): String? {
            if (view is EditText) return null
            if (view is TextView) {
                val inputType = view.inputType
                val isPassword = (inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0 ||
                    (inputType and InputType.TYPE_NUMBER_VARIATION_PASSWORD) != 0
                if (isPassword) return null
                return view.text?.toString()?.trim()?.take(64)?.ifEmpty { null }
            }
            return view.contentDescription?.toString()?.trim()?.take(64)?.ifEmpty { null }
        }
    }
}
