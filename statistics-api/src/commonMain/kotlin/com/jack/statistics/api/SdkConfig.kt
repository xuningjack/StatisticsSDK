package com.jack.statistics.api

import com.jack.statistics.api.model.MultiProcessMode
import com.jack.statistics.api.model.OverflowPolicy
import com.jack.statistics.api.model.PrivacyMode
import com.jack.statistics.api.model.StorageBackendType
import com.jack.statistics.api.spi.DeviceIdProvider
import com.jack.statistics.api.spi.EventStorageEngine
import com.jack.statistics.api.spi.RemoteConfigProvider
import com.jack.statistics.api.spi.RequestSigner

public data class StorageConfig(
    public val backendType: StorageBackendType = StorageBackendType.LOGAN_MMAP,
    public val storageDirPath: String? = null,
    public val encryptionKey16: ByteArray? = null,
    public val encryptionIv16: ByteArray? = null,
    public val mmapBufferSizeBytes: Int = 128 * 1024,
    public val maxSingleFileBytes: Long = 2L * 1024 * 1024,
    public val maxTotalDiskBytes: Long = 30L * 1024 * 1024,
    public val retentionDays: Int = 7,
    public val customEngineFactory: (() -> EventStorageEngine)? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StorageConfig) return false
        return backendType == other.backendType &&
            storageDirPath == other.storageDirPath &&
            encryptionKey16.contentEquals(other.encryptionKey16) &&
            encryptionIv16.contentEquals(other.encryptionIv16) &&
            mmapBufferSizeBytes == other.mmapBufferSizeBytes &&
            maxSingleFileBytes == other.maxSingleFileBytes &&
            maxTotalDiskBytes == other.maxTotalDiskBytes &&
            retentionDays == other.retentionDays &&
            customEngineFactory == other.customEngineFactory
    }

    override fun hashCode(): Int {
        var result = backendType.hashCode()
        result = 31 * result + (storageDirPath?.hashCode() ?: 0)
        result = 31 * result + (encryptionKey16?.contentHashCode() ?: 0)
        result = 31 * result + (encryptionIv16?.contentHashCode() ?: 0)
        result = 31 * result + mmapBufferSizeBytes
        result = 31 * result + maxSingleFileBytes.hashCode()
        result = 31 * result + maxTotalDiskBytes.hashCode()
        result = 31 * result + retentionDays
        result = 31 * result + (customEngineFactory?.hashCode() ?: 0)
        return result
    }
}

public data class QueueConfig(
    public val maxMemoryQueueSize: Int = 1000,
    public val unconsentedBufferSize: Int = 200,
    public val overflowPolicy: OverflowPolicy = OverflowPolicy.DROP_OLDEST,
    public val samplingRates: Map<String, Double> = emptyMap(),
    public val dedupWindowMs: Long = 0L
)

public data class UploadConfig(
    public val batchSizeThreshold: Int = 30,
    public val flushIntervalMs: Long = 15_000L,
    public val flushOnBackground: Boolean = true,
    public val flushOnWifiAvailable: Boolean = true,
    public val maxBatchEventsPerRequest: Int = 50,
    public val baseRetryDelayMs: Long = 2_000L,
    public val maxRetryCount: Int = 5,
    public val weakNetworkMultiplier: Int = 3,
    public val gzipMinBytes: Int = 1024
)

public data class ValidationConfig(
    public val maxPropertyCount: Int = 100,
    public val maxStringLength: Int = 1024,
    public val maxArraySize: Int = 50,
    public val maxArrayElementLength: Int = 256,
    public val enablePiiAutoMask: Boolean = true,
    public val sensitiveKeyBlacklist: Set<String> = setOf("phone", "mobile", "id_card", "idcard", "password", "passwd", "token", "secret")
)

public data class SdkConfig(
    public val appId: String,
    public val appVersion: String,
    public val channel: String,
    public val serverUrl: String,
    public val isDebug: Boolean = false,
    public val initialPrivacyMode: PrivacyMode = PrivacyMode.UNCONSENTED_BASIC,
    public val enableIdentityLinkOnLogin: Boolean = true,
    public val multiProcessMode: MultiProcessMode = MultiProcessMode.MAIN_PROCESS_ONLY,
    public val storageConfig: StorageConfig = StorageConfig(),
    public val queueConfig: QueueConfig = QueueConfig(),
    public val uploadConfig: UploadConfig = UploadConfig(),
    public val validationConfig: ValidationConfig = ValidationConfig(),
    public val deviceIdProvider: DeviceIdProvider? = null,
    public val requestSigner: RequestSigner? = null,
    public val remoteConfigProvider: RemoteConfigProvider? = null
)
