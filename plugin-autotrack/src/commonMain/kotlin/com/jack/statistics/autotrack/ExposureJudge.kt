package com.jack.statistics.autotrack

/**
 * 与 H5 IntersectionObserver 口径严格对齐的跨端曝光判定状态机：
 * - 仅当元素可见面积比例 >= minVisibleRatio 且连续停留 >= minStayMs 时判定为有效曝光；
 * - 同一曝光键 (exposureKey) 在未完全离开视口前仅触发一次，解决 RecyclerView / LazyColumn 复用重复上报。
 */
public class ExposureJudge(
    private val minVisibleRatio: Float = 0.5f,
    private val minStayMs: Long = 500L
) {
    private data class ItemState(
        var firstVisibleAtMs: Long? = null,
        var reportedInCurrentAppearance: Boolean = false
    )

    private val states: MutableMap<String, ItemState> = LinkedHashMap()

    /**
     * 更新元素可见度状态，返回 true 表示本次满足曝光条件应当上报 $ui_exposure。
     */
    public fun onVisibilitySample(
        exposureKey: String,
        visibleRatio: Float,
        monotonicNowMs: Long
    ): Boolean {
        val state = states.getOrPut(exposureKey) { ItemState() }
        if (visibleRatio < minVisibleRatio) {
            state.firstVisibleAtMs = null
            if (visibleRatio <= 0f) {
                state.reportedInCurrentAppearance = false
            }
            return false
        }
        if (state.reportedInCurrentAppearance) return false
        val start = state.firstVisibleAtMs
        if (start == null) {
            state.firstVisibleAtMs = monotonicNowMs
            if (minStayMs <= 0L) {
                state.reportedInCurrentAppearance = true
                return true
            }
            return false
        }
        if (monotonicNowMs - start >= minStayMs) {
            state.reportedInCurrentAppearance = true
            return true
        }
        return false
    }

    public fun onDetached(exposureKey: String) {
        states.remove(exposureKey)
    }

    public fun clear() {
        states.clear()
    }
}
