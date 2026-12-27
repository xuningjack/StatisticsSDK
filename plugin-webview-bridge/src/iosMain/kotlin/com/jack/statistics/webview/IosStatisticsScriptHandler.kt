package com.jack.statistics.webview

import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.darwin.NSObject

public const val IOS_STATISTICS_BRIDGE_HANDLER_NAME: String = "StatisticsBridge"

/**
 * iOS WKWebView ScriptMessageHandler 安全挂载器。
 */
public class IosStatisticsScriptHandler(
    allowedOrigins: Set<String>
) : NSObject(), WKScriptMessageHandlerProtocol {

    private val processor = JsBridgeMessageProcessor(allowedOrigins)

    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage
    ) {
        val rawJson = didReceiveScriptMessage.body as? String ?: return
        val originObj = didReceiveScriptMessage.frameInfo.securityOrigin
        val portPart = if (originObj.port != 0L) ":${originObj.port}" else ""
        val origin = "${originObj.protocol}://${originObj.host}$portPart"
        processor.process(origin, rawJson)
    }
}
