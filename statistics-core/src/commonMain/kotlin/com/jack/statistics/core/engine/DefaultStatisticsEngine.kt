package com.jack.statistics.core.engine

import com.jack.statistics.api.SdkConfig
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.CommonEnvelopeContext
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.model.MultiProcessMode
import com.jack.statistics.api.model.OverflowPolicy
import com.jack.statistics.api.model.PrivacyMode
import com.jack.statistics.api.model.TrackEvent
import com.jack.statistics.api.spi.AdvertisingIdInfo
import com.jack.statistics.api.spi.EventInterceptor
import com.jack.statistics.api.spi.EventReporter
import com.jack.statistics.api.spi.EventStorageEngine
import com.jack.statistics.api.spi.SdkLogLevel
import com.jack.statistics.api.spi.SdkLogSink
import com.jack.statistics.api.spi.StatisticsEngineDelegate
import com.jack.statistics.api.spi.StatisticsPlugin
import com.jack.statistics.core.dispatch.BatchUploadScheduler
import com.jack.statistics.core.dispatch.KtorHttpsBatchReporter
import com.jack.statistics.core.monitor.SdkSelfMonitor
import com.jack.statistics.core.platform.PlatformDeviceSnapshot
import com.jack.statistics.core.platform.PlatformEnvironment
import com.jack.statistics.core.storage.StorageFactory
import com.jack.statistics.core.storage.memory.MemoryRingStorageEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/**
 * StatisticsSDK 核心引擎实现：
 * - 主线程调用仅做无锁 Channel.trySend 入队，耗时 < 0.05ms
 * - 所有校验、脱敏、属性合并、压缩加密落盘、批量网络上报全部在专用后台单线程协程串行执行
 * - 完整落实两阶段隐私状态机 (preInit -> start)、远程灰度配置与 SDK 自监控
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class DefaultStatisticsEngine(
    private val env: PlatformEnvironment,
    workerDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val defaultReporterFactory: ((SdkConfig, () -> String) -> EventReporter)? = null
) : StatisticsEngineDelegate {

    private val workerScope = CoroutineScope(SupervisorJob() + workerDispatcher)
    private val selfMonitor = SdkSelfMonitor()
    private val identityManager = IdentityManager(env)
    private val timeCalibrator = TimeCalibrator()
    private val propertyMerger = PropertyMerger()

    private val interceptors = mutableListOf<EventInterceptor>()
    private val reporters = mutableListOf<EventReporter>()
    private val plugins = mutableListOf<StatisticsPlugin>()
    private val logSinks = mutableListOf<SdkLogSink>()

    @Volatile
    private var config: SdkConfig? = null

    @Volatile
    private var privacyMode: PrivacyMode = PrivacyMode.UNCONSENTED_BASIC

    @Volatile
    private var enabled: Boolean = true

    @Volatile
    private var started: Boolean = false

    @Volatile
    private var blockedByProcessPolicy: Boolean = false

    @Volatile
    private var serverUrlOverride: String? = null

    private var validator: EventValidator? = null
    private var sampler: SamplerAndDeduplicator? = null
    private var unconsentedBuffer: MemoryRingStorageEngine? = null
    private var activeStorage: EventStorageEngine? = null
    private var scheduler: BatchUploadScheduler? = null

    private var cachedDeviceSnapshot: PlatformDeviceSnapshot? = null
    private var cachedAdId: AdvertisingIdInfo? = null
    private var sessionId: String = "sess_${env.randomUuid()}"
    private var seqId: Long = 0L

    private var commandChannel: Channel<EngineCommand>? = null

    private sealed interface EngineCommand {
        data object Start : EngineCommand
        data class SetPrivacyMode(val mode: PrivacyMode, val clearOnOptOut: Boolean) : EngineCommand
        data class Track(
            val eventName: String,
            val properties: Map<String, EventValue>,
            val priority: EventPriority,
            val clientEpochMs: Long,
            val monotonicMs: Long
        ) : EngineCommand
        data class TrackRawMap(
            val eventName: String,
            val properties: Map<String, Any?>,
            val priority: EventPriority,
            val clientEpochMs: Long,
            val monotonicMs: Long
        ) : EngineCommand
        data class Login(val userId: String) : EngineCommand
        data class Logout(val regenerateAnonymousId: Boolean) : EngineCommand
        data object ResetAll : EngineCommand
        data class SetUserProfile(val properties: Map<String, EventValue>, val setOnce: Boolean) : EngineCommand
        data class SetSuperProps(val properties: Map<String, EventValue>) : EngineCommand
        data class RemoveSuperProp(val key: String) : EngineCommand
        data object ClearSuperProps : EngineCommand
        data class RegisterDynamicSuper(val provider: () -> Map<String, EventValue>) : EngineCommand
        data class AddInterceptor(val interceptor: EventInterceptor) : EngineCommand
        data class AddReporter(val reporter: EventReporter) : EngineCommand
        data class InstallPlugin(val plugin: StatisticsPlugin) : EngineCommand
        data object Flush : EngineCommand
        data object AppForeground : EngineCommand
        data object AppBackground : EngineCommand
    }

    override fun preInit(config: SdkConfig) {
        if (this.config != null) {
            emitLog(SdkLogLevel.WARN, "preInit called more than once; ignored.")
            return
        }
        this.config = config
        this.privacyMode = config.initialPrivacyMode
        this.blockedByProcessPolicy =
            config.multiProcessMode == MultiProcessMode.MAIN_PROCESS_ONLY && !env.isMainProcess()

        if (blockedByProcessPolicy) {
            emitLog(SdkLogLevel.INFO, "Subprocess '${env.currentProcessName()}' skipped by MAIN_PROCESS_ONLY policy.")
            return
        }

        val eventValidator = EventValidator(config.validationConfig)
        this.validator = eventValidator
        this.sampler = SamplerAndDeduplicator(
            initialSamplingRates = config.queueConfig.samplingRates,
            dedupWindowMs = config.queueConfig.dedupWindowMs
        )
        this.unconsentedBuffer = MemoryRingStorageEngine(
            maxCapacity = config.queueConfig.unconsentedBufferSize,
            overflowPolicy = config.queueConfig.overflowPolicy,
            selfMonitor = selfMonitor
        )
        if (config.validationConfig.enablePiiAutoMask) {
            interceptors += PiiSanitizerInterceptor(config.validationConfig)
        }

        val overflowStrategy = when (config.queueConfig.overflowPolicy) {
            OverflowPolicy.DROP_OLDEST -> BufferOverflow.DROP_OLDEST
            OverflowPolicy.DROP_NEWEST -> BufferOverflow.DROP_LATEST
        }
        val channel = Channel<EngineCommand>(
            capacity = config.queueConfig.maxMemoryQueueSize.coerceAtLeast(16),
            onBufferOverflow = overflowStrategy,
            onUndeliveredElement = {
                selfMonitor.increment(SdkSelfMonitor.QUEUE_OVERFLOW_DROPPED)
            }
        )
        this.commandChannel = channel
        workerScope.launch {
            for (cmd in channel) {
                runCatching { processCommand(cmd) }.onFailure { err ->
                    emitLog(SdkLogLevel.ERROR, "Engine command error: ${err.message}")
                }
            }
        }
        emitLog(SdkLogLevel.INFO, "StatisticsSDK preInit complete (privacyMode=$privacyMode).")
    }

    override fun start() {
        enqueue(EngineCommand.Start)
    }

    override fun setPrivacyMode(mode: PrivacyMode, clearLocalDataOnOptOut: Boolean) {
        privacyMode = mode
        enqueue(EngineCommand.SetPrivacyMode(mode, clearLocalDataOnOptOut))
    }

    override fun getPrivacyMode(): PrivacyMode = privacyMode

    override fun enable() {
        enabled = true
    }

    override fun disable() {
        enabled = false
    }

    override fun isEnabled(): Boolean = enabled && !blockedByProcessPolicy && privacyMode != PrivacyMode.OPT_OUT

    override fun track(eventName: String, properties: Map<String, EventValue>, priority: EventPriority) {
        if (!isEnabled()) return
        enqueue(
            EngineCommand.Track(
                eventName = eventName,
                properties = properties,
                priority = priority,
                clientEpochMs = env.currentEpochMillis(),
                monotonicMs = env.monotonicElapsedMillis()
            )
        )
    }

    override fun trackMap(eventName: String, properties: Map<String, Any?>, priority: EventPriority) {
        if (!isEnabled()) return
        // 在调用线程浅拷贝 Map，避免外部后续修改可变 Map
        val safeCopy = LinkedHashMap<String, Any?>(properties)
        enqueue(
            EngineCommand.TrackRawMap(
                eventName = eventName,
                properties = safeCopy,
                priority = priority,
                clientEpochMs = env.currentEpochMillis(),
                monotonicMs = env.monotonicElapsedMillis()
            )
        )
    }

    override fun login(userId: String) {
        enqueue(EngineCommand.Login(userId))
    }

    override fun logout(regenerateAnonymousId: Boolean) {
        enqueue(EngineCommand.Logout(regenerateAnonymousId))
    }

    override fun resetAnonymousIdAndClearData() {
        enqueue(EngineCommand.ResetAll)
    }

    override fun getDistinctId(): String = identityManager.getDistinctId()

    override fun getUserId(): String? = identityManager.getUserId()

    override fun setUserProfile(properties: Map<String, EventValue>, setOnce: Boolean) {
        if (!isEnabled()) return
        enqueue(EngineCommand.SetUserProfile(properties, setOnce))
    }

    override fun setSuperProperties(properties: Map<String, EventValue>) {
        enqueue(EngineCommand.SetSuperProps(properties))
    }

    override fun unregisterSuperProperty(key: String) {
        enqueue(EngineCommand.RemoveSuperProp(key))
    }

    override fun clearSuperProperties() {
        enqueue(EngineCommand.ClearSuperProps)
    }

    override fun registerDynamicSuperProperties(provider: () -> Map<String, EventValue>) {
        enqueue(EngineCommand.RegisterDynamicSuper(provider))
    }

    override fun installPlugin(plugin: StatisticsPlugin) {
        enqueue(EngineCommand.InstallPlugin(plugin))
    }

    override fun addInterceptor(interceptor: EventInterceptor) {
        enqueue(EngineCommand.AddInterceptor(interceptor))
    }

    override fun addReporter(reporter: EventReporter) {
        enqueue(EngineCommand.AddReporter(reporter))
    }

    override fun registerLogSink(sink: SdkLogSink) {
        logSinks += sink
    }

    override fun flush() {
        enqueue(EngineCommand.Flush)
    }

    override fun onAppForeground() {
        enqueue(EngineCommand.AppForeground)
    }

    override fun onAppBackground() {
        enqueue(EngineCommand.AppBackground)
    }

    override fun getSelfMonitorSnapshot(): Map<String, Long> = selfMonitor.snapshot()

    /** 优雅关闭引擎、定时器与后台协程作用域（用于测试释放或宿主退出清理）。 */
    public fun shutdown() {
        scheduler?.stop()
        scheduler = null
        for (plugin in plugins) {
            runCatching { plugin.onShutdown() }
        }
        commandChannel?.close()
        commandChannel = null
        workerScope.cancel()
        started = false
    }

    private fun enqueue(cmd: EngineCommand) {
        if (blockedByProcessPolicy) return
        val ch = commandChannel ?: return
        val result = ch.trySend(cmd)
        if (!result.isSuccess) {
            selfMonitor.increment(SdkSelfMonitor.QUEUE_OVERFLOW_DROPPED)
        }
    }

    private suspend fun processCommand(cmd: EngineCommand) {
        val cfg = config ?: return
        when (cmd) {
            is EngineCommand.Start -> handleStart(cfg)
            is EngineCommand.SetPrivacyMode -> handlePrivacyChange(cfg, cmd.mode, cmd.clearOnOptOut)
            is EngineCommand.Track -> handleTrack(cfg, cmd.eventName, cmd.properties, cmd.priority, cmd.clientEpochMs, cmd.monotonicMs)
            is EngineCommand.TrackRawMap -> {
                val converted = validator?.convertRawMap(cmd.properties).orEmpty()
                handleTrack(cfg, cmd.eventName, converted, cmd.priority, cmd.clientEpochMs, cmd.monotonicMs)
            }
            is EngineCommand.Login -> {
                val changed = identityManager.login(cmd.userId)
                if (changed && cfg.enableIdentityLinkOnLogin) {
                    val props = mapOf(
                        "original_distinct_id" to EventValue.Str(identityManager.getDistinctId()),
                        "linked_user_id" to EventValue.Str(cmd.userId.trim())
                    )
                    handleTrack(
                        cfg = cfg,
                        eventName = "\$identify",
                        rawProps = props,
                        priority = EventPriority.IMMEDIATE,
                        clientEpochMs = env.currentEpochMillis(),
                        monotonicMs = env.monotonicElapsedMillis()
                    )
                }
            }
            is EngineCommand.Logout -> identityManager.logout(cmd.regenerateAnonymousId)
            is EngineCommand.ResetAll -> {
                identityManager.resetAnonymousId()
                unconsentedBuffer?.clearAll()
                activeStorage?.clearAll()
                env.clearAllKv()
                emitLog(SdkLogLevel.INFO, "Anonymous ID reset and all local cached events cleared.")
            }
            is EngineCommand.SetUserProfile -> {
                val eventName = if (cmd.setOnce) "\$user_set_once" else "\$user_set"
                handleTrack(
                    cfg = cfg,
                    eventName = eventName,
                    rawProps = cmd.properties,
                    priority = EventPriority.NORMAL,
                    clientEpochMs = env.currentEpochMillis(),
                    monotonicMs = env.monotonicElapsedMillis()
                )
            }
            is EngineCommand.SetSuperProps -> propertyMerger.putSuperProperties(cmd.properties)
            is EngineCommand.RemoveSuperProp -> propertyMerger.removeSuperProperty(cmd.key)
            is EngineCommand.ClearSuperProps -> propertyMerger.clearSuperProperties()
            is EngineCommand.RegisterDynamicSuper -> propertyMerger.addDynamicProvider(cmd.provider)
            is EngineCommand.AddInterceptor -> interceptors += cmd.interceptor
            is EngineCommand.AddReporter -> reporters += cmd.reporter
            is EngineCommand.InstallPlugin -> {
                plugins += cmd.plugin
                cmd.plugin.onInstall(cfg, privacyMode)
            }
            is EngineCommand.Flush -> {
                activeStorage?.flushBuffer()
                scheduler?.drainAvailableBatches("manual_flush")
            }
            is EngineCommand.AppForeground -> {
                sessionId = "sess_${env.randomUuid()}"
            }
            is EngineCommand.AppBackground -> {
                activeStorage?.flushBuffer()
                if (cfg.uploadConfig.flushOnBackground) {
                    scheduler?.drainAvailableBatches("app_background")
                }
            }
        }
    }

    private suspend fun handleStart(cfg: SdkConfig) {
        if (privacyMode != PrivacyMode.CONSENTED_FULL) {
            emitLog(SdkLogLevel.WARN, "start() deferred: privacyMode is $privacyMode (waiting for CONSENTED_FULL).")
            return
        }
        if (started) return

        identityManager.enablePersistence()
        cachedDeviceSnapshot = env.collectSafeDeviceSnapshot()

        val storage = StorageFactory.create(cfg, env, selfMonitor)
        storage.initialize()
        activeStorage = storage

        if (reporters.isEmpty()) {
            val defaultReporter = defaultReporterFactory?.invoke(cfg) { serverUrlOverride ?: cfg.serverUrl }
                ?: KtorHttpsBatchReporter(
                    endpointProvider = { serverUrlOverride ?: cfg.serverUrl },
                    isDebug = cfg.isDebug,
                    gzipMinBytes = cfg.uploadConfig.gzipMinBytes,
                    requestSigner = cfg.requestSigner
                )
            reporters += defaultReporter
        }

        // 将隐私同意前暂存在内存中的无标识基础事件迁移至正式持久化存储
        val preConsentedEvents = unconsentedBuffer?.drainAll().orEmpty()
        for (evt in preConsentedEvents) {
            val patched = evt.copy(
                distinctId = identityManager.getDistinctId(),
                userId = identityManager.getUserId()
            )
            storage.append(patched)
        }

        val uploadScheduler = BatchUploadScheduler(
            scope = workerScope,
            uploadConfig = cfg.uploadConfig,
            env = env,
            timeCalibrator = timeCalibrator,
            selfMonitor = selfMonitor,
            storageProvider = { activeStorage ?: storage },
            reportersProvider = { reporters.toList() },
            envelopeBuilder = { buildCommonEnvelope(cfg) },
            isUploadAllowed = { isEnabled() && started && privacyMode == PrivacyMode.CONSENTED_FULL },
            onLog = { msg -> emitLog(SdkLogLevel.DEBUG, msg) }
        )
        scheduler = uploadScheduler
        uploadScheduler.start()
        started = true

        // 异步获取外部合规 OAID / GAID / IDFA（不阻塞启动流程）
        cfg.deviceIdProvider?.let { provider ->
            workerScope.launch {
                cachedAdId = runCatching { provider.fetchAdvertisingId() }.getOrNull()
            }
        }
        // 异步拉取远程灰度配置（支持线上动态关停、调采样率、换域名）
        cfg.remoteConfigProvider?.let { remoteProvider ->
            workerScope.launch {
                val remote = runCatching { remoteProvider.fetchRemoteConfig() }.getOrNull()
                if (remote != null) {
                    enabled = remote.enabled
                    serverUrlOverride = remote.serverUrlOverride
                    sampler?.updateRemoteRules(remote.eventSamplingOverrides, remote.blockedEvents)
                    remote.flushIntervalMsOverride?.let { uploadScheduler.updateFlushInterval(it) }
                    emitLog(SdkLogLevel.INFO, "Applied remote SDK config: enabled=${remote.enabled}")
                }
            }
        }

        if (preConsentedEvents.isNotEmpty()) {
            uploadScheduler.triggerUploadNow("post_consent_drain")
        }
        emitLog(SdkLogLevel.INFO, "StatisticsSDK started (storage=${cfg.storageConfig.backendType}).")
    }

    private suspend fun handlePrivacyChange(cfg: SdkConfig, mode: PrivacyMode, clearOnOptOut: Boolean) {
        privacyMode = mode
        for (plugin in plugins) {
            runCatching { plugin.onPrivacyModeChanged(mode) }
        }
        when (mode) {
            PrivacyMode.CONSENTED_FULL -> {
                if (!started) handleStart(cfg)
            }
            PrivacyMode.OPT_OUT -> {
                scheduler?.stop()
                started = false
                cachedAdId = null
                if (clearOnOptOut) {
                    unconsentedBuffer?.clearAll()
                    activeStorage?.clearAll()
                    identityManager.resetAnonymousId()
                    env.clearAllKv()
                }
                emitLog(SdkLogLevel.INFO, "Privacy mode switched to OPT_OUT (cleared=$clearOnOptOut).")
            }
            PrivacyMode.UNCONSENTED_BASIC -> {
                scheduler?.stop()
                started = false
                cachedAdId = null
            }
        }
    }

    private suspend fun handleTrack(
        cfg: SdkConfig,
        eventName: String,
        rawProps: Map<String, EventValue>,
        priority: EventPriority,
        clientEpochMs: Long,
        monotonicMs: Long
    ) {
        if (!isEnabled()) return
        val v = validator ?: return
        val s = sampler ?: return

        if (s.isBlocked(eventName)) {
            emitLog(SdkLogLevel.DEBUG, "Event '$eventName' blocked by remote config.")
            return
        }

        val mergedProps = propertyMerger.merge(rawProps)
        val validation = v.validate(eventName, mergedProps)
        for (warn in validation.warnings) {
            emitLog(SdkLogLevel.WARN, "[Validation] $eventName: $warn")
        }
        if (!validation.isValid) {
            selfMonitor.increment(SdkSelfMonitor.EVENTS_INVALID_DROPPED)
            emitLog(SdkLogLevel.ERROR, "[Validation] Rejected: ${validation.rejectReason}")
            notifyCaptureSinks(
                TrackEvent(
                    eventId = env.randomUuid(),
                    eventName = eventName,
                    clientTimeMs = clientEpochMs,
                    calibratedTimeMs = clientEpochMs,
                    monotonicElapsedMs = monotonicMs,
                    sessionId = sessionId,
                    seqId = seqId,
                    source = env.sourceTag,
                    distinctId = identityManager.getDistinctId(),
                    userId = identityManager.getUserId(),
                    properties = mergedProps
                ),
                accepted = false,
                reason = validation.rejectReason
            )
            return
        }

        if (!s.shouldSampleIn(eventName, priority)) {
            selfMonitor.increment(SdkSelfMonitor.EVENTS_SAMPLED_OUT)
            return
        }

        if (s.isDuplicate(eventName, validation.sanitizedProperties, monotonicMs)) {
            selfMonitor.increment(SdkSelfMonitor.EVENTS_DEDUP_DROPPED)
            return
        }

        seqId++
        var event: TrackEvent? = TrackEvent(
            eventId = env.randomUuid(),
            eventName = eventName,
            clientTimeMs = clientEpochMs,
            calibratedTimeMs = timeCalibrator.calibratedTimeMillis(clientEpochMs, monotonicMs),
            monotonicElapsedMs = monotonicMs,
            sessionId = sessionId,
            seqId = seqId,
            source = env.sourceTag,
            distinctId = identityManager.getDistinctId(),
            userId = identityManager.getUserId(),
            properties = validation.sanitizedProperties
        )

        for (interceptor in interceptors) {
            val current = event ?: break
            event = runCatching { interceptor.intercept(current) }.getOrDefault(current)
        }

        val finalEvent = event
        if (finalEvent == null) {
            selfMonitor.increment(SdkSelfMonitor.EVENTS_INTERCEPTED_DROPPED)
            return
        }

        val storage = if (started && privacyMode == PrivacyMode.CONSENTED_FULL) {
            activeStorage
        } else {
            unconsentedBuffer
        } ?: return

        val written = storage.append(finalEvent)
        if (written) {
            selfMonitor.increment(SdkSelfMonitor.EVENTS_ACCEPTED)
            notifyCaptureSinks(finalEvent, accepted = true, reason = null)
            if (started && privacyMode == PrivacyMode.CONSENTED_FULL) {
                val pending = storage.pendingCount()
                if (priority == EventPriority.IMMEDIATE || pending >= cfg.uploadConfig.batchSizeThreshold) {
                    scheduler?.triggerUploadNow(
                        if (priority == EventPriority.IMMEDIATE) "immediate_priority" else "batch_threshold"
                    )
                }
            }
        }
    }

    private fun buildCommonEnvelope(cfg: SdkConfig): CommonEnvelopeContext {
        val snap = cachedDeviceSnapshot ?: env.collectSafeDeviceSnapshot().also { cachedDeviceSnapshot = it }
        return CommonEnvelopeContext(
            appId = cfg.appId,
            packageName = snap.packageName,
            appVersion = cfg.appVersion,
            channel = cfg.channel,
            os = snap.os,
            osVersion = snap.osVersion,
            deviceBrand = snap.deviceBrand,
            deviceModel = snap.deviceModel,
            screenWidth = snap.screenWidth,
            screenHeight = snap.screenHeight,
            network = env.networkTypeFlow.value.wireName,
            locale = snap.locale,
            timezoneOffsetMin = snap.timezoneOffsetMin,
            distinctId = identityManager.getDistinctId(),
            userId = identityManager.getUserId(),
            adIdType = cachedAdId?.type,
            adId = cachedAdId?.value
        )
    }

    private fun notifyCaptureSinks(event: TrackEvent, accepted: Boolean, reason: String?) {
        val monitorSnapshot = selfMonitor.snapshot()
        for (sink in logSinks) {
            runCatching {
                sink.onEventCaptured(event, accepted, reason)
                sink.onSelfMonitorSnapshot(monitorSnapshot)
            }
        }
    }

    private fun emitLog(level: SdkLogLevel, message: String) {
        val debugEnabled = config?.isDebug == true
        if (debugEnabled || level == SdkLogLevel.ERROR || level == SdkLogLevel.WARN) {
            env.logPlatform(level.name, TAG, message)
        }
        for (sink in logSinks) {
            runCatching { sink.onLog(level, TAG, message) }
        }
    }

    private companion object {
        const val TAG = "StatisticsSDK"
    }
}
