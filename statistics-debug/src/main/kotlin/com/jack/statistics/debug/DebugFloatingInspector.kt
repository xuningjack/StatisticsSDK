package com.jack.statistics.debug

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jack.statistics.api.StatisticsSDK
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 零悬浮窗权限应用内实时调试面板（仅通过 debugImplementation 引入，Release 包体增量为 0）：
 * 实时展示入队事件、非法事件校验标红告警与 SDK 自监控指标计数。
 */
public class DebugFloatingInspector(
    public val buffer: DebugEventBuffer = DebugEventBuffer()
) {
    private var scope: CoroutineScope? = null
    private var collectJob: Job? = null
    private var overlayRoot: View? = null
    private var expanded: Boolean = false

    public fun registerWithSdk() {
        StatisticsSDK.registerLogSink(buffer)
    }

    public fun attachToActivity(activity: Activity) {
        detach()
        val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content) ?: return

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val bg = GradientDrawable().apply {
                setColor(Color.argb(220, 22, 27, 34))
                cornerRadius = 24f
            }
            background = bg
            setPadding(20, 14, 20, 14)
        }

        val header = TextView(activity).apply {
            text = "Stats Debug (0)"
            setTextColor(Color.WHITE)
            textSize = 12f
        }

        val detailView = TextView(activity).apply {
            setTextColor(Color.LTGRAY)
            textSize = 11f
            visibility = View.GONE
        }

        val scrollView = ScrollView(activity).apply {
            addView(detailView)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                380
            )
        }

        header.setOnClickListener {
            expanded = !expanded
            scrollView.visibility = if (expanded) View.VISIBLE else View.GONE
            detailView.visibility = if (expanded) View.VISIBLE else View.GONE
        }

        container.addView(header)
        container.addView(scrollView)

        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = 120
            marginEnd = 24
        }

        contentRoot.addView(container, params)
        overlayRoot = container

        val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = uiScope
        collectJob = uiScope.launch {
            buffer.eventsFlow.collect { list ->
                val rejectedCount = list.count { !it.accepted }
                header.text = "Stats Debug (${list.size} | Err:$rejectedCount)"
                detailView.text = list.take(25).joinToString("\n") { rec ->
                    val flag = if (rec.accepted) "[OK]" else "[REJECT]"
                    val tail = rec.reason ?: rec.propertiesPreview
                    "$flag ${rec.eventName}: $tail"
                }
            }
        }
    }

    public fun detach() {
        collectJob?.cancel()
        collectJob = null
        scope = null
        val view = overlayRoot
        (view?.parent as? ViewGroup)?.removeView(view)
        overlayRoot = null
    }
}
