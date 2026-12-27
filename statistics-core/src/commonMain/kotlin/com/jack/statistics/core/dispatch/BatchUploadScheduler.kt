package com.jack.statistics.core.dispatch

import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.UploadConfig
import com.jack.statistics.api.model.CommonEnvelopeContext
import com.jack.statistics.api.model.EventBatchPayload
import com.jack.statistics.api.spi.EventReporter
import com.jack.statistics.api.spi.EventStorageEngine
import com.jack.statistics.api.spi.ReportResult
import com.jack.statistics.core.engine.TimeCalibrator
import com.jack.statistics.core.monitor.SdkSelfMonitor
import com.jack.statistics.core.platform.NetworkType
import com.jack.statistics.core.platform.PlatformEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 组合策略批量上报调度器：
 * - 攒够 batchSizeThreshold 条立即触发
 * - 定时 flushIntervalMs 触发（弱网自动按 weakNetworkMultiplier 降频）
 * - 切后台、切换至 Wi-Fi、IMMEDIATE 高优事件即时触发
 * - 指数退避重试，HTTP 400 永久错误直接确认跳过防死循环耗电
 */
public class BatchUploadScheduler(
    private val scope: CoroutineScope,
    private val uploadConfig: UploadConfig,
    private val env: PlatformEnvironment,
    private val timeCalibrator: TimeCalibrator,
    private val selfMonitor: SdkSelfMonitor,
    private val storageProvider: () -> EventStorageEngine,
    private val reportersProvider: () -> List<EventReporter>,
    private val envelopeBuilder: () -> CommonEnvelopeContext,
    private val isUploadAllowed: () -> Boolean,
    private val onLog: (String) -> Unit
) {
    private val backoff = ExponentialBackoffPolicy(
        baseDelayMs = uploadConfig.baseRetryDelayMs,
        maxRetryCount = uploadConfig.maxRetryCount,
        weakNetworkMultiplier = uploadConfig.weakNetworkMultiplier
    )

    private var timerJob: Job? = null
    private var networkObserverJob: Job? = null
    private var retryJob: Job? = null
    private var isUploading: Boolean = false
    private var effectiveFlushIntervalMs: Long = uploadConfig.flushIntervalMs

    public fun start() {
        if (timerJob == null) {
            timerJob = scope.launch {
                while (isActive) {
                    val net = env.networkTypeFlow.value
                    val interval = if (net.isWeak) {
                        effectiveFlushIntervalMs * uploadConfig.weakNetworkMultiplier.coerceAtLeast(1)
                    } else {
                        effectiveFlushIntervalMs
                    }
                    delay(interval.coerceAtLeast(1_000L))
                    if (isUploadAllowed() && net != NetworkType.OFFLINE) {
                        drainAvailableBatches(reason = "periodic_timer")
                    }
                }
            }
        }
        if (networkObserverJob == null && uploadConfig.flushOnWifiAvailable) {
            networkObserverJob = scope.launch {
                var prev: NetworkType = env.networkTypeFlow.value
                env.networkTypeFlow.collect { current ->
                    if (prev != NetworkType.WIFI && current == NetworkType.WIFI && isUploadAllowed()) {
                        backoff.onSuccess()
                        triggerUploadNow("wifi_connected")
                    }
                    prev = current
                }
            }
        }
    }

    public fun updateFlushInterval(intervalMs: Long) {
        if (intervalMs >= 1_000L) {
            effectiveFlushIntervalMs = intervalMs
        }
    }

    public fun stop() {
        timerJob?.cancel()
        timerJob = null
        networkObserverJob?.cancel()
        networkObserverJob = null
        retryJob?.cancel()
        retryJob = null
    }

    public fun triggerUploadNow(reason: String) {
        if (!isUploadAllowed()) return
        scope.launch {
            drainAvailableBatches(reason)
        }
    }

    public suspend fun drainAvailableBatches(reason: String) {
        if (isUploading || !isUploadAllowed()) return
        val net = env.networkTypeFlow.value
        if (net == NetworkType.OFFLINE) {
            onLog("Skip upload ($reason): network is OFFLINE")
            return
        }
        val reporters = reportersProvider()
        if (reporters.isEmpty()) return

        isUploading = true
        try {
            val storage = storageProvider()
            var loops = 0
            while (loops < MAX_DRAIN_LOOPS_PER_TRIGGER && isUploadAllowed()) {
                loops++
                val batch = storage.peekBatch(maxCount = uploadConfig.maxBatchEventsPerRequest) ?: break
                val nowEpoch = env.currentEpochMillis()
                val nowMonotonic = env.monotonicElapsedMillis()
                val payload = EventBatchPayload(
                    sdkVersion = StatisticsSDK.SDK_VERSION,
                    sentAtMs = timeCalibrator.calibratedTimeMillis(nowEpoch, nowMonotonic),
                    timeCalibrated = timeCalibrator.isCalibrated(),
                    common = envelopeBuilder(),
                    events = batch.events
                )

                var anyRetryableFailure: ReportResult.RetryableFailure? = null
                var anyPermanentFailure: ReportResult.PermanentFailure? = null
                var primarySucceeded = false

                for ((idx, reporter) in reporters.withIndex()) {
                    when (val result = reporter.report(payload)) {
                        is ReportResult.Success -> {
                            result.serverTimeMs?.let { svrTime ->
                                timeCalibrator.syncServerTime(svrTime, env.monotonicElapsedMillis())
                            }
                            if (idx == 0) primarySucceeded = true
                        }
                        is ReportResult.RetryableFailure -> {
                            if (idx == 0) anyRetryableFailure = result
                        }
                        is ReportResult.PermanentFailure -> {
                            if (idx == 0) anyPermanentFailure = result
                        }
                    }
                }

                when {
                    primarySucceeded -> {
                        storage.ackBatch(batch.batchId)
                        backoff.onSuccess()
                        selfMonitor.increment(SdkSelfMonitor.UPLOAD_BATCH_SUCCESS)
                        onLog("Uploaded batch ${batch.batchId} (${batch.events.size} events) via $reason")
                    }
                    anyPermanentFailure != null -> {
                        storage.ackBatch(batch.batchId)
                        selfMonitor.increment(SdkSelfMonitor.UPLOAD_BATCH_PERMANENT_FAIL)
                        onLog("Dropped permanent failed batch ${batch.batchId}: ${anyPermanentFailure.message}")
                    }
                    anyRetryableFailure != null -> {
                        storage.nackBatch(batch.batchId)
                        backoff.onFailure()
                        selfMonitor.increment(SdkSelfMonitor.UPLOAD_BATCH_RETRYABLE_FAIL)
                        onLog("Retryable failure on ${batch.batchId}: ${anyRetryableFailure.message} (attempt=${backoff.currentFailures()})")
                        if (!backoff.shouldPauseAfterFailure()) {
                            scheduleRetry(anyRetryableFailure.retryAfterMs)
                        }
                        break
                    }
                }
            }
        } finally {
            isUploading = false
        }
    }

    private fun scheduleRetry(serverRetryAfterMs: Long?) {
        retryJob?.cancel()
        val delayMs = backoff.nextDelayMillis(
            isWeakNetwork = env.networkTypeFlow.value.isWeak,
            serverRetryAfterMs = serverRetryAfterMs
        )
        retryJob = scope.launch {
            delay(delayMs)
            drainAvailableBatches("backoff_retry")
        }
    }

    private companion object {
        const val MAX_DRAIN_LOOPS_PER_TRIGGER = 20
    }
}
