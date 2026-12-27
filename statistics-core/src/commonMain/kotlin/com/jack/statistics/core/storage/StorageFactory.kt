package com.jack.statistics.core.storage

import com.jack.statistics.api.SdkConfig
import com.jack.statistics.api.model.MultiProcessMode
import com.jack.statistics.api.model.StorageBackendType
import com.jack.statistics.api.spi.EventStorageEngine
import com.jack.statistics.core.monitor.SdkSelfMonitor
import com.jack.statistics.core.platform.PlatformEnvironment
import com.jack.statistics.core.storage.logan.LoganMmapStorageEngine
import com.jack.statistics.core.storage.memory.MemoryRingStorageEngine

/**
 * 可配置存储引擎装配工厂（支持 LOGAN_MMAP / MEMORY_ONLY / CUSTOM 无缝切换）。
 */
public object StorageFactory {
    public fun create(
        config: SdkConfig,
        env: PlatformEnvironment,
        selfMonitor: SdkSelfMonitor
    ): EventStorageEngine {
        val storageCfg = config.storageConfig
        return when (storageCfg.backendType) {
            StorageBackendType.LOGAN_MMAP -> {
                val baseDir = storageCfg.storageDirPath ?: env.defaultStorageDir()
                val processTag = if (config.multiProcessMode == MultiProcessMode.SUBPROCESS_ISOLATED_DIR) {
                    sanitizeProcessTag(env.currentProcessName())
                } else {
                    "main"
                }
                val isolatedDir = "${baseDir.trimEnd('/')}/$processTag"
                LoganMmapStorageEngine(
                    directoryPath = isolatedDir,
                    config = storageCfg,
                    clockEpochMs = { env.currentEpochMillis() },
                    selfMonitor = selfMonitor
                )
            }
            StorageBackendType.MEMORY_ONLY -> MemoryRingStorageEngine(
                maxCapacity = config.queueConfig.maxMemoryQueueSize,
                overflowPolicy = config.queueConfig.overflowPolicy,
                selfMonitor = selfMonitor
            )
            StorageBackendType.CUSTOM -> {
                storageCfg.customEngineFactory?.invoke()
                    ?: MemoryRingStorageEngine(
                        maxCapacity = config.queueConfig.maxMemoryQueueSize,
                        overflowPolicy = config.queueConfig.overflowPolicy,
                        selfMonitor = selfMonitor
                    )
            }
        }
    }

    private fun sanitizeProcessTag(processName: String): String {
        val cleaned = processName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return cleaned.ifBlank { "main" }
    }
}
