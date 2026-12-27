package com.jack.statistics.webview

import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

public enum class BridgeProcessOutcome {
    FORWARDED,
    REJECTED_UNTRUSTED_ORIGIN,
    REJECTED_DUPLICATE_MSG_ID,
    REJECTED_INVALID_PAYLOAD
}

/**
 * WebView H5 / 小程序 JSBridge 跨端消息安全处理器：
 * 1. 强制校验当前 WebView 页面 Origin 域名白名单，防止恶意三方网页注入脏埋点
 * 2. 基于 msg_id 的有界 LRU 队列，拦截前端重渲染重复派发与跨端循环调用
 * 3. 解析强类型属性并附加 $source="h5_bridge" 交由 StatisticsSDK 统一补齐端侧公共字段上报
 */
public class JsBridgeMessageProcessor(
    allowedOrigins: Set<String>,
    private val maxDedupCacheSize: Int = 256,
    private val forwarder: (String, Map<String, EventValue>, EventPriority) -> Unit = { name, props, prio ->
        StatisticsSDK.track(name, prio) {
            for ((k, v) in props) {
                putValue(k, v)
            }
        }
    }
) {
    private val normalizedAllowedOrigins: Set<String> = allowedOrigins.map { it.lowercase().trimEnd('/') }.toSet()
    private val seenMessageIds: LinkedHashSet<String> = LinkedHashSet()
    private val json = Json { ignoreUnknownKeys = true }

    public fun process(currentOrigin: String?, rawJsonMessage: String): BridgeProcessOutcome {
        val origin = currentOrigin?.lowercase()?.trimEnd('/')
        if (origin.isNullOrBlank() || origin !in normalizedAllowedOrigins) {
            return BridgeProcessOutcome.REJECTED_UNTRUSTED_ORIGIN
        }

        val root = runCatching { json.parseToJsonElement(rawJsonMessage).jsonObject }.getOrNull()
            ?: return BridgeProcessOutcome.REJECTED_INVALID_PAYLOAD

        val bridgeVersion = root["bridge_v"]?.jsonPrimitive?.intOrNull ?: 1
        if (bridgeVersion != 1) return BridgeProcessOutcome.REJECTED_INVALID_PAYLOAD

        val msgId = root["msg_id"]?.jsonPrimitive?.content?.trim()
        if (msgId.isNullOrEmpty()) return BridgeProcessOutcome.REJECTED_INVALID_PAYLOAD
        if (!recordMessageIdIfNew(msgId)) {
            return BridgeProcessOutcome.REJECTED_DUPLICATE_MSG_ID
        }

        val eventName = root["event"]?.jsonPrimitive?.content?.trim()
        if (eventName.isNullOrEmpty()) return BridgeProcessOutcome.REJECTED_INVALID_PAYLOAD

        val propsObj = root["properties"] as? JsonObject
        val convertedProps = LinkedHashMap<String, EventValue>()
        convertedProps["\$source"] = EventValue.Str("h5_bridge")
        convertedProps["\$h5_origin"] = EventValue.Str(origin)

        if (propsObj != null) {
            for ((key, elem) in propsObj) {
                when (elem) {
                    is JsonPrimitive -> {
                        if (elem.isString) {
                            convertedProps[key] = EventValue.Str(elem.content)
                        } else {
                            elem.booleanOrNull?.let { convertedProps[key] = EventValue.Bool(it) }
                                ?: elem.longOrNull?.let { convertedProps[key] = EventValue.Int64(it) }
                                ?: elem.doubleOrNull?.let { convertedProps[key] = EventValue.Float64(it) }
                        }
                    }
                    is JsonArray -> {
                        val strList = elem.mapNotNull { (it as? JsonPrimitive)?.content }
                        convertedProps[key] = EventValue.StrArray(strList)
                    }
                    else -> Unit // 忽略嵌套对象，遵循大前端扁平属性规范
                }
            }
        }

        val priority = when (root["priority"]?.jsonPrimitive?.content?.lowercase()) {
            "immediate" -> EventPriority.IMMEDIATE
            "low" -> EventPriority.LOW_SAMPLEABLE
            else -> EventPriority.NORMAL
        }

        forwarder(eventName, convertedProps, priority)
        return BridgeProcessOutcome.FORWARDED
    }

    private fun recordMessageIdIfNew(msgId: String): Boolean {
        if (msgId in seenMessageIds) return false
        seenMessageIds.add(msgId)
        if (seenMessageIds.size > maxDedupCacheSize) {
            val first = seenMessageIds.firstOrNull()
            if (first != null) seenMessageIds.remove(first)
        }
        return true
    }
}
