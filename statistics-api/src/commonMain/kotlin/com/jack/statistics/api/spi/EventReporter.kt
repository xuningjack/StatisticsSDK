package com.jack.statistics.api.spi

import com.jack.statistics.api.model.EventBatchPayload

/**
 * 单次批量上报结果，用于驱动指数退避重试或永久错误快速跳过。
 */
public sealed interface ReportResult {
    public data class Success(public val serverTimeMs: Long? = null) : ReportResult

    public data class RetryableFailure(
        public val code: Int,
        public val message: String,
        public val retryAfterMs: Long? = null
    ) : ReportResult

    public data class PermanentFailure(
        public val code: Int,
        public val message: String
    ) : ReportResult
}

/**
 * 上报器抽象 SPI：业务可无缝切换自研 HTTPS 网关、PostHog 或其他后端，无需改动埋点调用代码。
 */
public interface EventReporter {
    public val name: String
    public suspend fun report(payload: EventBatchPayload): ReportResult
}
