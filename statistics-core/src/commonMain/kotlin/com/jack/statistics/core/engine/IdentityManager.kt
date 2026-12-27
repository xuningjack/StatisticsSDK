package com.jack.statistics.core.engine

import com.jack.statistics.core.platform.PlatformEnvironment
import kotlin.concurrent.Volatile

/**
 * distinct_id（匿名 ID）与 user_id（账号 ID）全生命周期管理。
 * 支持隐私授权后持久化、登录关联、登出安全解绑与一键重置。
 */
public class IdentityManager(
    private val env: PlatformEnvironment
) {
    @Volatile
    private var cachedDistinctId: String = "anon_${env.randomUuid()}"

    @Volatile
    private var cachedUserId: String? = null

    private var persistenceEnabled: Boolean = false

    public fun enablePersistence() {
        persistenceEnabled = true
        val savedDistinct = env.readKv(KEY_DISTINCT_ID)
        if (!savedDistinct.isNullOrBlank()) {
            cachedDistinctId = savedDistinct
        } else {
            env.writeKv(KEY_DISTINCT_ID, cachedDistinctId)
        }
        val savedUser = env.readKv(KEY_USER_ID)
        if (!savedUser.isNullOrBlank() && cachedUserId == null) {
            cachedUserId = savedUser
        } else if (cachedUserId != null) {
            env.writeKv(KEY_USER_ID, cachedUserId)
        }
    }

    public fun getDistinctId(): String = cachedDistinctId

    public fun getUserId(): String? = cachedUserId

    /**
     * 绑定登录用户，返回是否发生了新的账号关联（用于决定是否产出 $identify 关联事件）。
     */
    public fun login(userId: String): Boolean {
        val trimmed = userId.trim()
        if (trimmed.isEmpty()) return false
        val changed = cachedUserId != trimmed
        cachedUserId = trimmed
        if (persistenceEnabled) {
            env.writeKv(KEY_USER_ID, trimmed)
        }
        return changed
    }

    /**
     * 退出登录，可选轮换全新匿名 distinct_id 避免多人共用设备产生行为串号。
     */
    public fun logout(regenerateAnonymousId: Boolean) {
        cachedUserId = null
        if (persistenceEnabled) {
            env.writeKv(KEY_USER_ID, null)
        }
        if (regenerateAnonymousId) {
            resetAnonymousId()
        }
    }

    public fun resetAnonymousId(): String {
        val fresh = "anon_${env.randomUuid()}"
        cachedDistinctId = fresh
        cachedUserId = null
        if (persistenceEnabled) {
            env.writeKv(KEY_DISTINCT_ID, fresh)
            env.writeKv(KEY_USER_ID, null)
        }
        return fresh
    }

    private companion object {
        const val KEY_DISTINCT_ID = "stats_distinct_id"
        const val KEY_USER_ID = "stats_user_id"
    }
}
