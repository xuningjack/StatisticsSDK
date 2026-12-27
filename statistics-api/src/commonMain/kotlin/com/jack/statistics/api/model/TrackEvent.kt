package com.jack.statistics.api.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 标准化不可变埋点事件模型（KMP 全端统一协议，与 H5/小程序字段对齐）。
 */
@Serializable
public data class TrackEvent(
    @SerialName("event_id")
    public val eventId: String,
    @SerialName("event")
    public val eventName: String,
    @SerialName("client_time_ms")
    public val clientTimeMs: Long,
    @SerialName("calibrated_time_ms")
    public val calibratedTimeMs: Long,
    @SerialName("monotonic_elapsed_ms")
    public val monotonicElapsedMs: Long,
    @SerialName("session_id")
    public val sessionId: String,
    @SerialName("seq_id")
    public val seqId: Long,
    @SerialName("source")
    public val source: String,
    @SerialName("distinct_id")
    public val distinctId: String,
    @SerialName("user_id")
    public val userId: String? = null,
    @SerialName("properties")
    public val properties: Map<String, EventValue> = emptyMap()
)

/**
 * 上报公共环境上下文（端侧自动补全）。
 */
@Serializable
public data class CommonEnvelopeContext(
    @SerialName("app_id")
    public val appId: String,
    @SerialName("package_name")
    public val packageName: String,
    @SerialName("app_version")
    public val appVersion: String,
    @SerialName("channel")
    public val channel: String,
    @SerialName("os")
    public val os: String,
    @SerialName("os_version")
    public val osVersion: String,
    @SerialName("device_brand")
    public val deviceBrand: String,
    @SerialName("device_model")
    public val deviceModel: String,
    @SerialName("screen_width")
    public val screenWidth: Int,
    @SerialName("screen_height")
    public val screenHeight: Int,
    @SerialName("network")
    public val network: String,
    @SerialName("locale")
    public val locale: String,
    @SerialName("timezone_offset_min")
    public val timezoneOffsetMin: Int,
    @SerialName("distinct_id")
    public val distinctId: String,
    @SerialName("user_id")
    public val userId: String? = null,
    @SerialName("ad_id_type")
    public val adIdType: String? = null,
    @SerialName("ad_id")
    public val adId: String? = null
)

/**
 * 批量上报请求报文模型。
 */
@Serializable
public data class EventBatchPayload(
    @SerialName("schema_version")
    public val schemaVersion: String = "1.0",
    @SerialName("sdk_version")
    public val sdkVersion: String,
    @SerialName("sent_at_ms")
    public val sentAtMs: Long,
    @SerialName("time_calibrated")
    public val timeCalibrated: Boolean,
    @SerialName("common")
    public val common: CommonEnvelopeContext,
    @SerialName("events")
    public val events: List<TrackEvent>
)
