package com.jack.statistics.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jack.statistics.api.StatisticsSDK
import com.jack.statistics.api.model.EventPriority
import com.jack.statistics.api.model.EventValue
import com.jack.statistics.api.model.PrivacyMode
import com.jack.statistics.autotrack.compose.TrackScreenEffect
import com.jack.statistics.autotrack.compose.trackClick
import com.jack.statistics.autotrack.compose.trackExposure
import com.jack.statistics.netcheck.StatisticsNetCheck
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SampleApplication
        app.apmPlugin.recordLaunchStep("main_activity_created")

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SampleDashboard(app)
                }
            }
        }
        app.apmPlugin.finishLaunchTrace()
    }
}

@Composable
private fun SampleDashboard(app: SampleApplication) {
    TrackScreenEffect(pageName = "SampleDashboard")

    val scope = rememberCoroutineScope()
    val uploadedLogs by app.mockReporter.uploadedLogs.collectAsState()
    var statusText by remember {
        mutableStateOf("Privacy=${StatisticsSDK.getPrivacyMode()} | DistinctId=${StatisticsSDK.getDistinctId().take(18)}")
    }

    fun refreshStatus(prefix: String = "") {
        val snap = StatisticsSDK.getSelfMonitorSnapshot()
        statusText = "$prefix\nPrivacy=${StatisticsSDK.getPrivacyMode()} | User=${StatisticsSDK.getUserId() ?: "anon"} | Monitor=$snap"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("StatisticsSDK KMP 验证控制台", style = MaterialTheme.typography.titleLarge)
        Text(statusText, style = MaterialTheme.typography.bodySmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                StatisticsSDK.setPrivacyMode(PrivacyMode.CONSENTED_FULL)
                StatisticsSDK.start()
                refreshStatus("已同意隐私并启动 LOGAN_MMAP")
            }) { Text("同意隐私并启动") }

            Button(onClick = {
                StatisticsSDK.setPrivacyMode(PrivacyMode.OPT_OUT, clearLocalDataOnOptOut = true)
                refreshStatus("已撤回隐私并清空缓存")
            }) { Text("撤回隐私") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                StatisticsSDK.track("order_pay_confirm", EventPriority.IMMEDIATE) {
                    putLong("amount_cent", 9900L)
                    putString("currency", "CNY")
                    putString("user_mobile", "13800138000") // 验证 PII 自动掩码
                }
                refreshStatus("已发送核心订单事件(含PII脱敏测试)")
            }) { Text("触发手动埋点") }

            Button(onClick = {
                StatisticsSDK.track("BadEventName!") // 触发校验拦截演示
                refreshStatus("已触发非法事件校验测试")
            }) { Text("测试非法事件") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                StatisticsSDK.login("u_10086")
                refreshStatus("已登录 u_10086 并发送 \$identify")
            }) { Text("登录关联") }

            Button(onClick = {
                StatisticsSDK.logout(regenerateAnonymousId = true)
                refreshStatus("已登出并轮换匿名 ID")
            }) { Text("登出换ID") }

            Button(onClick = {
                StatisticsSDK.flush()
                refreshStatus("已主动触发 Flush 上报")
            }) { Text("立即上报") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    val report = StatisticsNetCheck.diagnoseAndTrack("example.com", 443, 2500)
                    refreshStatus("网络诊断: reachable=${report.reachable}, dns=${report.dnsLatencyMs}ms, tcp=${report.tcpConnectLatencyMs}ms")
                }
            }) { Text("网络连通性诊断") }

            Card(
                modifier = Modifier
                    .trackExposure(exposureKey = "promo_banner_1")
                    .trackClick(
                        elementId = "promo_banner_1",
                        pageName = "SampleDashboard",
                        properties = mapOf("slot" to EventValue.Str("top_card"))
                    ) {
                        refreshStatus("已触发 Compose 声明式点击埋点")
                    }
            ) {
                Text("Compose 点击&曝光卡", modifier = Modifier.padding(12.dp))
            }
        }

        Text("本地模拟网关已收到的批量上报报文 (${uploadedLogs.size}):", style = MaterialTheme.typography.titleSmall)
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(uploadedLogs) { logEntry ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(logEntry, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
