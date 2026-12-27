package com.jack.statistics.webview

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Android WebView JSBridge 安全挂载器：
 * H5 调用 window.StatisticsBridge.postMessage(jsonString) 即可无缝转发给端侧统一上报。
 */
public class AndroidStatisticsJsBridge(
    private val webView: WebView,
    allowedOrigins: Set<String>
) {
    private val processor = JsBridgeMessageProcessor(allowedOrigins)
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    public fun postMessage(rawJson: String): String {
        val origin = readCurrentOriginSafely()
        val outcome = processor.process(origin, rawJson)
        return outcome.name
    }

    private fun readCurrentOriginSafely(): String? {
        var url: String? = null
        if (Looper.myLooper() == Looper.getMainLooper()) {
            url = webView.url
        } else {
            val latch = CountDownLatch(1)
            mainHandler.post {
                url = runCatching { webView.url }.getOrNull()
                latch.countDown()
            }
            latch.await(200L, TimeUnit.MILLISECONDS)
        }
        val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return null
        val scheme = parsed.scheme ?: return null
        val host = parsed.host ?: return null
        val portPart = if (parsed.port != -1) ":${parsed.port}" else ""
        return "$scheme://$host$portPart"
    }

    public companion object {
        public const val JS_BRIDGE_NAME: String = "StatisticsBridge"

        public fun attach(webView: WebView, allowedOrigins: Set<String>): AndroidStatisticsJsBridge {
            val bridge = AndroidStatisticsJsBridge(webView, allowedOrigins)
            webView.addJavascriptInterface(bridge, JS_BRIDGE_NAME)
            return bridge
        }

        public fun detach(webView: WebView) {
            webView.removeJavascriptInterface(JS_BRIDGE_NAME)
        }
    }
}
