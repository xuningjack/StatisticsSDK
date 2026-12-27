package com.jack.statistics.core

import com.jack.statistics.api.model.EventValue
import com.jack.statistics.core.engine.IdentityManager
import com.jack.statistics.core.engine.PropertyMerger
import com.jack.statistics.core.platform.NetworkType
import com.jack.statistics.core.platform.PlatformDeviceSnapshot
import com.jack.statistics.core.platform.PlatformEnvironment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PropertyMergerAndIdentityTest {

    @Test
    fun mergesSuperDynamicAndEventPropertiesWithCorrectPrecedence() {
        val merger = PropertyMerger()
        merger.putSuperProperties(
            mapOf(
                "env" to EventValue.Str("prod"),
                "tier" to EventValue.Str("free")
            )
        )
        merger.addDynamicProvider {
            mapOf(
                "tier" to EventValue.Str("vip"),
                "ab_group" to EventValue.Str("exp_b")
            )
        }
        val merged = merger.merge(
            mapOf("ab_group" to EventValue.Str("override_local"))
        )
        assertEquals(EventValue.Str("prod"), merged["env"])
        assertEquals(EventValue.Str("vip"), merged["tier"])
        assertEquals(EventValue.Str("override_local"), merged["ab_group"])
    }

    @Test
    fun managesDistinctIdAndUserIdAcrossLoginLogoutAndReset() {
        val env = FakeTestEnv()
        val idMgr = IdentityManager(env)
        val initialAnon = idMgr.getDistinctId()
        assertTrue(initialAnon.startsWith("anon_"))
        assertNull(idMgr.getUserId())

        idMgr.enablePersistence()
        assertTrue(idMgr.login("user_42"))
        assertEquals("user_42", idMgr.getUserId())
        assertEquals(initialAnon, idMgr.getDistinctId())

        idMgr.logout(regenerateAnonymousId = true)
        assertNull(idMgr.getUserId())
        assertNotEquals(initialAnon, idMgr.getDistinctId())
    }
}

internal class FakeTestEnv(
    private val storageDir: String = "/tmp/stats_test_fake"
) : PlatformEnvironment {
    override val sourceTag: String = "test"
    var epochMs: Long = 1_700_000_000_000L
    var monotonicMs: Long = 10_000L
    private var uuidSeq = 0
    private val kv = LinkedHashMap<String, String>()
    override val networkTypeFlow: StateFlow<NetworkType> = MutableStateFlow(NetworkType.WIFI)

    override fun currentEpochMillis(): Long = epochMs
    override fun monotonicElapsedMillis(): Long = monotonicMs
    override fun randomUuid(): String = "uuid-${++uuidSeq}"
    override fun currentProcessName(): String = "test_main"
    override fun isMainProcess(): Boolean = true
    override fun defaultStorageDir(): String = storageDir
    override fun collectSafeDeviceSnapshot(): PlatformDeviceSnapshot = PlatformDeviceSnapshot(
        packageName = "com.jack.test",
        os = "test",
        osVersion = "1.0",
        deviceBrand = "brand",
        deviceModel = "model",
        screenWidth = 1080,
        screenHeight = 2400,
        locale = "zh-CN",
        timezoneOffsetMin = 480
    )
    override fun readKv(key: String): String? = kv[key]
    override fun writeKv(key: String, value: String?) {
        if (value == null) kv.remove(key) else kv[key] = value
    }
    override fun clearAllKv() = kv.clear()
    override fun logPlatform(level: String, tag: String, message: String) = Unit
}
