package com.jack.statistics.api.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 强类型埋点属性值，杜绝随意嵌套大对象以及整数/浮点数混用导致的数据口径不一致。
 */
@Serializable
public sealed interface EventValue {
    @Serializable
    @SerialName("str")
    public data class Str(public val value: String) : EventValue

    @Serializable
    @SerialName("i64")
    public data class Int64(public val value: Long) : EventValue

    @Serializable
    @SerialName("f64")
    public data class Float64(public val value: Double) : EventValue

    @Serializable
    @SerialName("bool")
    public data class Bool(public val value: Boolean) : EventValue

    @Serializable
    @SerialName("str_arr")
    public data class StrArray(public val value: List<String>) : EventValue
}
