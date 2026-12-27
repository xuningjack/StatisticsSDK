package com.jack.statistics.api.model

/**
 * 可配置存储后端类型。
 */
public enum class StorageBackendType {
    /** 基于美团 Logan 实践：mmap 内存映射缓冲 + 流式 Deflate 压缩 + AES-128 加密 + 分片游标 */
    LOGAN_MMAP,

    /** 固定容量环形内存缓冲（用于隐私未授权暂存、极端磁盘降级与单元测试） */
    MEMORY_ONLY,

    /** 业务方通过 StorageConfig.customEngineFactory 注入的自定义存储实现 */
    CUSTOM
}
