package com.jack.statistics.core

import com.jack.statistics.api.SdkConfig
import com.jack.statistics.api.StorageConfig
import com.jack.statistics.api.UploadConfig
import com.jack.statistics.api.model.EventBatchPayload
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.model.PrivacyMode
import com.jack.statistics.api.model.StorageBackendType
import com.jack.statistics.api.spi.EventReporter
import com.jack.statistics.api.spi.ReportResult
import com.jack.statistics.core.dispatch.ExponentialBackoffPolicy
import com.jack.statistics.core.engine.DefaultStatisticsEngine
import com.jack.statistics.core.monitor.SdkSelfMonitor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BatchUploadAndRetryTest {

    @Test
    fun exponentialBackoffScalesAndPausesAtMaxRetries() {
        val policy = ExponentialBackoffPolicy(
            baseDelayMs = 2_000L,
            maxRetryCount = 3,
            weakNetworkMultiplier = 3,
            random = Random(42)
        )
        assertEquals(1, policy.onFailure())
        val delay1 = policy.nextDelayMillis(isWeakNetwork = false)
        assertTrue(delay1 in 1600L..2400L)

        assertEquals(2, policy.onFailure())
        val weakDelay2 = policy.nextDelayMillis(isWeakNetwork = true)
        assertTrue(weakDelay2 >= 9_000L)

        policy.onFailure()
        policy.onFailure()
        assertTrue(policy.shouldPauseAfterFailure())

        policy.onSuccess()
        assertEquals(0, policy.currentFailures())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun buffersEventsBeforePrivacyConsentAndUploadsAfterStart() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val env = FakeTestEnv()
        val uploadedBatches = mutableListOf<EventBatchPayload>()

        val mockReporter = object : EventReporter {
            override val name: String = "TestReporter"
            override suspend fun report(payload: EventBatchPayload): ReportResult {
                uploadedBatches += payload
                return ReportResult.Success(serverTimeMs = 1_800_000_000_000L)
            }
        }

        val engine = DefaultStatisticsEngine(
            env = env,
            workerDispatcher = dispatcher,
            defaultReporterFactory = { _, _ -> mockReporter }
        )

        engine.preInit(
            SdkConfig(
                appId = "test_app",
                appVersion = "1.0.0",
                channel = "google_play",
                serverUrl = "https://collect.example.com/v1/events",
                initialPrivacyMode = PrivacyMode.UNCONSENTED_BASIC,
                storageConfig = StorageConfig(backendType = StorageBackendType.MEMORY_ONLY),
                uploadConfig = UploadConfig(batchSizeThreshold = 2, flushIntervalMs = 60_000L)
            )
        )

        // 隐私未同意阶段仅暂存，不触发上报
        engine.track("pre_consent_event", mapOf("step" to EventValue.Int64(1)), EventPriority.IMMEDIATE)
        runCurrent()
        assertEquals(0, uploadedBatches.size)

        // 模拟用户点击同意隐私政策并启动 SDK
        engine.setPrivacyMode(PrivacyMode.CONSENTED_FULL, clearLocalDataOnOptOut = true)
        engine.start()
        runCurrent()

        assertTrue(uploadedBatches.isNotEmpty())
        assertEquals("pre_consent_event", uploadedBatches.first().events.first().eventName)
        assertEquals(1L, engine.getSelfMonitorSnapshot()[SdkSelfMonitor.UPLOAD_BATCH_SUCCESS])
        engine.shutdown()
    }
}
