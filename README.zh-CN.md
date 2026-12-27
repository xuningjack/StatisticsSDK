# StatisticsSDK

[English](./README.md) | **简体中文**

**StatisticsSDK** 是一套基于 **Kotlin Multiplatform (KMP)** 架构的跨平台统一埋点、APM 性能观测与网络诊断 SDK（支持 **Android `minSdk 24+` / `compileSdk 36`**、**iOS `14.0+`** 及 **JVM**，纯 Kotlin `commonMain` 预留 `JS/Wasm` 扩展）。

核心设计原则：**稳定、低侵入、主线程零阻塞、性能可控、双端隐私合规（同一套纯净产物同时满足国内各大应用市场与 Google Play 上架规范）、高可扩展、与 H5/小程序多端口径严格对齐**。

---

## 一、项目全景功能模块图

```mermaid
flowchart TB
    subgraph Entry["1. 对外 API 与隐私合规门面层 (:statistics-api)"]
        API_Facade["StatisticsSDK 唯一门面\ntrack / setUserProfile / setSuperProperties / login / logout / flush"]
        API_Privacy["两阶段隐私合规状态机\npreInit (UNCONSENTED_BASIC) -> start (CONSENTED_FULL) / OPT_OUT"]
        API_SPI["可扩展 SPI 契约\nEventStorageEngine / EventReporter / EventInterceptor / DeviceIdProvider / RequestSigner / RemoteConfigProvider"]
    end

    subgraph Plugins["2. 可选业务与可观测插件层（按需引入、零侵入解耦）"]
        P_Auto[":plugin-autotrack\n前后台会话 ($app_start/$app_end)\nActivity & Fragment 页面采集\n零反射安全点击 (过滤密码框/防抖)\n与 H5 口径一致的曝光判定器"]
        P_Compose[":plugin-autotrack-compose\nTrackScreenEffect 页面路由追踪\nModifier.trackClick() 声明式点击\nModifier.trackExposure() 复用感知曝光"]
        P_APM[":plugin-apm\n冷/热启动与自定义分段测速\nFPS 帧率与掉帧分布采样\n自身进程内存 & CPU 时间采样\n主线程 Looper 卡顿监测\n显式 OkHttp 流量 & 大图告警"]
        P_Net[":plugin-netcheck\n接口正常/异常质量打点 ($net_quality)\n全量 DNS IP 解析测速 ($net_dns)\n多次 TCP 握手测速 ($net_tcp_ping)\n安全 ICMP Ping + TCP 自动降级 ($net_ping)\n逐跳 TTL 路由追踪 ($net_traceroute)"]
        P_Web[":plugin-webview-bridge\nAndroid JavascriptInterface\niOS WKScriptMessageHandler\nOrigin 域名白名单 & msg_id LRU 去重"]
        P_Debug[":statistics-debug (仅 Debug 引入)\n零悬浮窗权限应用内实时看板\n事件流抓包 / 非法校验标红 / 自监控计数"]
    end

    subgraph Core["3. 跨平台核心异步引擎层 (:statistics-core)"]
        C_Queue["主线程无锁有界 Channel (<0.05ms)\n专用后台单线程协程串行消费\n队列溢出保护 (DROP_OLDEST / DROP_NEWEST)"]
        C_Gov["数据治理与安全脱敏管线\n事件名/属性键正则强校验与超长截断\n数值类型一致性锁定 (Int64 vs Float64)\n内置 PII 脱敏 (手机号 / 身份证 / 邮箱)"]
        C_Ctx["上下文合并与时间口径对齐\n四级属性优先级合并器\ndistinct_id & user_id 切换关联 ($identify)\n单调时钟 + 服务端时间防篡改校正\n事件级采样 / 短窗去重 / SDK 自监控"]
    end

    subgraph Data["4. 可配置存储与批量调度上报层 (:statistics-core)"]
        S_Logan["LOGAN_MMAP (默认主力)\nAndroid MappedByteBuffer / iOS POSIX mmap\n先 Deflate 压缩 -> 后 AES-128 加密 -> CRC32 分帧\n异常退出自动恢复 / 游标确认 / 7天&30MB滚动清理"]
        S_Mem["MEMORY_ONLY & CUSTOM SPI\n隐私未授权暂存 / 磁盘满无感降级\n支持注入自定义 EventStorageEngine"]
        D_Sched["BatchUploadScheduler 组合调度\n触发：满 N 条 / 定时 T 秒 / 退后台 / Wi-Fi 恢复 / IMMEDIATE\n指数退避重试 + 随机抖动 + 弱网 3 倍降频"]
        D_Rep["内置与可切换上报器\nKtorHttpsBatchReporter (强制 HTTPS + GZIP + 签名)\nPostHogBatchReporter (/batch/)\n支持多上报器并发分发"]
    end

    subgraph Sample["5. 示例与验收宿主 (:sample-android)"]
        Demo["Compose 交互验证控制台\n隐私开关 / 手动与 Compose 埋点 / APM 测速 / DNS+Ping+Traceroute / 本地模拟网关"]
    end

    Demo --> Entry
    Demo --> Plugins
    P_Auto & P_Compose & P_APM & P_Net & P_Web --> API_Facade
    P_Debug -.->|SdkLogSink| API_SPI
    Entry --> C_Queue --> C_Gov --> C_Ctx
    C_Ctx --> S_Logan & S_Mem
    S_Logan & S_Mem --> D_Sched --> D_Rep
```

---

## 二、模块架构与按需依赖矩阵

| 模块 | 类型 | 必选 / 可选 | 职责说明 |
| :--- | :--- | :---: | :--- |
| `:statistics-api` | KMP (`android`, `ios`, `jvm`) | **必选** | 对外唯一门面 `StatisticsSDK`、强类型属性 `EventValue`、配置模型与扩展 SPI（`explicitApi()`，零内部实现暴露） |
| `:statistics-core` | KMP (`android`, `ios`, `jvm`) | **必选** | 主线程无锁入队总线、事件强校验、PII 敏感脱敏、单调时钟时间校正、`LOGAN_MMAP` / `MEMORY_ONLY` 可配置存储、组合批量上报与指数退避重试 |
| `:plugin-autotrack` | KMP (`android`, `ios`, `jvm`) | 可选 | 前后台会话 (`$app_start`/`$app_end`)、Activity/Fragment 页面采集、零反射安全点击与列表曝光判定（零 Compose 依赖） |
| `:plugin-autotrack-compose` | Android Library | 可选 | Jetpack Compose 页面追踪 `TrackScreenEffect` 与声明式 `Modifier.trackClick()` / `Modifier.trackExposure()` |
| `:plugin-apm` | KMP (`android`, `ios`, `jvm`) | 可选 | 冷/热启动分段测速 `SpeedMeterTask`、FPS/自身进程内存与 CPU 采样、主线程卡顿监控、显式 OkHttp 流量与大图告警 |
| `:plugin-netcheck` | KMP (`android`, `ios`, `jvm`) | 可选 | 网络请求质量打点 (`$net_quality`)、全量 DNS 解析 (`$net_dns`)、多次 TCP Ping (`$net_tcp_ping`)、ICMP Ping + 自动 TCP 降级 (`$net_ping`) 与逐跳 Traceroute (`$net_traceroute`) |
| `:plugin-webview-bridge` | KMP (`android`, `ios`, `jvm`) | 可选 | H5 / 小程序 WebView JSBridge（Origin 域名白名单校验 + `msg_id` LRU 去重防回环） |
| `:statistics-debug` | Android Library | 仅 Debug | 零悬浮窗权限应用内实时调试看板（建议 `debugImplementation` 引入，Release 体积为 0） |
| `:sample-android` | Android App | 示例工程 | 全功能交互验证控制台与进程内模拟网关 |

---

## 三、快速接入指南

### 3.1 Gradle 依赖配置（Android 宿主）

```kotlin
dependencies {
    implementation("com.jack.statistics:statistics-api:1.0.0")
    implementation("com.jack.statistics:statistics-core:1.0.0")

    // 以下功能插件按业务需要自由组合引入
    implementation("com.jack.statistics:plugin-autotrack:1.0.0")
    implementation("com.jack.statistics:plugin-autotrack-compose:1.0.0")
    implementation("com.jack.statistics:plugin-apm:1.0.0")
    implementation("com.jack.statistics:plugin-netcheck:1.0.0")
    implementation("com.jack.statistics:plugin-webview-bridge:1.0.0")

    // 仅 Debug 构建引入，Release 零包体积增量
    debugImplementation("com.jack.statistics:statistics-debug:1.0.0")
}
```

### 3.2 两阶段隐私合规初始化（国内 & Google Play 双合规）

#### 阶段 1：`Application.onCreate()` 懒加载预初始化（耗时 `< 1ms`，零敏感读取、零建盘、零联网）

```kotlin
class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        StatisticsCore.install(this)

        StatisticsSDK.preInit(
            SdkConfig(
                appId = "your_app_id",
                appVersion = BuildConfig.VERSION_NAME,
                channel = "google_play", // 或国内渠道如 "huawei" / "xiaomi"
                serverUrl = "https://collect.your-domain.com/v1/events",
                isDebug = BuildConfig.DEBUG,
                initialPrivacyMode = PrivacyMode.UNCONSENTED_BASIC,
                storageConfig = StorageConfig(
                    backendType = StorageBackendType.LOGAN_MMAP, // 可一键切换 MEMORY_ONLY / CUSTOM
                    encryptionKey16 = runtimeInjectedKey16,      // 切勿在源码硬编码密钥
                    encryptionIv16 = runtimeInjectedIv16,
                    mmapBufferSizeBytes = 128 * 1024,
                    maxTotalDiskBytes = 30L * 1024 * 1024,
                    retentionDays = 7
                ),
                deviceIdProvider = {
                    // 仅在用户点击同意隐私政策且调用 start() 后才会被异步触发
                    AdvertisingIdInfo(type = "gaid", value = fetchGaidSafely())
                }
            )
        )
    }
}
```

#### 阶段 2：用户点击“同意隐私政策”后正式启动

```kotlin
// 用户同意隐私协议后：激活 LOGAN_MMAP 持久化、自动将暂存事件转存并开启组合上报调度
StatisticsSDK.setPrivacyMode(PrivacyMode.CONSENTED_FULL)
StatisticsSDK.start()

// 用户撤回隐私同意或关闭个性化统计：立即停采、停报、清缓存并轮换匿名 ID
StatisticsSDK.setPrivacyMode(PrivacyMode.OPT_OUT, clearLocalDataOnOptOut = true)
```

### 3.3 手动埋点、公共属性与身份关联

```kotlin
// 1. 强类型手动埋点（推荐，编译期约束避免 int/double 混用及嵌套超大对象）
StatisticsSDK.track("order_pay_confirm", priority = EventPriority.IMMEDIATE) {
    putLong("amount_cent", 19900L)
    putDouble("discount_rate", 0.85)
    putString("currency", "USD")
    putBoolean("is_vip", true)
    putStringList("coupon_ids", listOf("c_101", "c_205"))
}

// 2. 设置全局公共属性 & 动态公共属性
StatisticsSDK.setSuperProperties {
    putString("ab_bucket", "checkout_v2")
}
StatisticsSDK.registerDynamicSuperProperties {
    mapOf("member_level" to EventValue.Int64(currentMemberLevel()))
}

// 3. 匿名 -> 登录关联 & 登出防串号
StatisticsSDK.login(userId = "u_8899001")
StatisticsSDK.setUserProfile(setOnce = false) {
    putString("plan", "pro")
}
StatisticsSDK.logout(regenerateAnonymousId = true)
```

### 3.4 iOS（Swift）调用示例

```swift
// 初始化后通过桥接入口或直接调用 Kotlin 导出对象
IosStatisticsBridge.shared.setPrivacyConsent(consented: true)
IosStatisticsBridge.shared.trackEvent(
    eventName: "home_banner_click",
    properties: ["banner_id": "b_01", "position": 1],
    immediate: false
)
IosStatisticsBridge.shared.login(userId: "u_8899001")
```

---

## 四、可选插件与扩展能力使用指南

### 4.1 自动采集与 Jetpack Compose 插件

```kotlin
// 基础自动采集（页面、会话、可选点击）
StatisticsSDK.installPlugin(
    AutoTrackPlugin(
        AutoTrackConfig(
            enableSessionTracking = true,
            enablePageViewTracking = true,
            enableClickTracking = false, // 核心指标建议手动埋点，自动点击按需开启
            pageBlacklist = setOf("SplashActivity")
        )
    )
)

// Compose 声明式页面、点击与曝光埋点
@Composable
fun ProductCard(skuId: String) {
    TrackScreenEffect(pageName = "ProductDetail")
    Box(
        modifier = Modifier
            .trackExposure(exposureKey = "sku_$skuId", minVisibleRatio = 0.5f, minStayMs = 500L)
            .trackClick(elementId = "buy_btn", pageName = "ProductDetail") {
                onBuyClicked(skuId)
            }
    ) { /* UI */ }
}
```

### 4.2 APM 性能监控与全套网络诊断（DNS / TCP Ping / ICMP Ping / Traceroute）

```kotlin
// 1. 安装 APM 插件（FPS / 内存 / CPU / 主线程卡顿）
val apm = StatisticsApmPlugin(ApmConfig(lagThresholdMs = 300L))
StatisticsSDK.installPlugin(apm)

// 2. 冷启动分段测速
val launchTask = apm.startLaunchTrace("app_cold_launch")
launchTask.recordStep("sdk_ready")
launchTask.recordStep("first_frame")
launchTask.report()

// 3. 显式挂载 OkHttp 流量与大图告警拦截器（零字节码插桩）
val okHttpClient = OkHttpClient.Builder()
    .addInterceptor(OkHttpTrafficAndBigImageInterceptor(bigImageThresholdBytes = 512 * 1024L))
    .build()

// 4. 接口请求质量打点 ($net_quality)
StatisticsNetCheck.trackNetQuality(urlPath = "/api/v1/order", statusCode = 200, latencyMs = 118L)

// 5. 全量 DNS 解析测速 ($net_dns，返回所有 IPv4/IPv6 地址)
val dns = StatisticsNetCheck.dnsLookup("api.your-domain.com")

// 6. 多次 TCP 握手测速 ($net_tcp_ping，统计丢包率与 min/avg/max RTT)
val tcp = StatisticsNetCheck.tcpPing(host = "api.your-domain.com", port = 443, count = 4)

// 7. 安全跨平台 ICMP Ping（受限环境自动降级 TCP Ping，$net_ping）
//    - Android：白名单校验 + 参数化 ProcessBuilder 防注入，ROM 限制时自动回退 TCP Ping
//    - iOS：沙盒合规非特权 SOCK_DGRAM + IPPROTO_ICMP Socket（零 Shell 调用），受限时回退 TCP Ping
val ping = StatisticsNetCheck.ping(host = "api.your-domain.com", count = 4, fallbackTcpPort = 443)

// 8. 逐跳 TTL 路由追踪（支持实时跳数回调与协程取消，$net_traceroute）
val trace = StatisticsNetCheck.traceRoute(
    host = "api.your-domain.com",
    maxHops = 20,
    onHop = { hop -> println("Hop ${hop.hop}: ${hop.ip ?: "*"} (${hop.rttMs ?: "-"} ms)") }
)
```

### 4.3 WebView H5 埋点桥接（防循环与白名单校验）

```kotlin
// Android 端挂载受信任域名白名单
AndroidStatisticsJsBridge.attach(webView, allowedOrigins = setOf("https://h5.your-domain.com"))
```

H5 页面发送消息（探知 `window.StatisticsBridge` 存在后关闭 H5 直连上报，防止双倍计数）：
```javascript
if (window.StatisticsBridge) {
  window.StatisticsBridge.postMessage(JSON.stringify({
    bridge_v: 1,
    msg_id: "h5_" + Date.now() + "_" + Math.random().toString(36).slice(2),
    event: "h5_coupon_claim",
    priority: "normal",
    properties: { coupon_id: "c_2026", amount: 500 }
  }));
}
```

### 4.4 自定义上报器、存储引擎与拦截器

```kotlin
// 切换为 PostHog 上报协议（或注册多个上报器并发分发）
StatisticsSDK.addReporter(
    PostHogBatchReporter(hostUrl = "https://us.i.posthog.com", apiKey = runtimeApiKey)
)

// 注册业务自定义事件拦截器（返回 null 表示过滤丢弃）
StatisticsSDK.addInterceptor { event ->
    if (event.eventName.startsWith("debug_only_")) null else event
}
```

---

## 五、本地构建与测试验收命令

> 在 `StatisticsSDK/` 根目录下执行（确保 `local.properties` 已配置正确的 `sdk.dir`）：

```bash
# 1. 运行跨平台核心、桥接与网络诊断单元测试
./gradlew jvmTest

# 2. 编译全部 Android 模块并构建示例验证 App (Debug APK)
./gradlew :sample-android:assembleDebug

# 3. 编译 iOS 原生目标（macOS + Xcode 环境）
./gradlew compileKotlinIosSimulatorArm64 compileKotlinIosArm64
```

---

## 六、数据校验规范速查

| 校验维度 | 默认规则 | 违规处理 |
| :--- | :--- | :--- |
| 事件名 | `^[a-z][a-z0-9_]{1,63}$`（内置系统事件以 `$` 开头） | 直接丢弃，Debug 输出错误日志并累计自监控指标 |
| 属性键 | `^[a-z][a-z0-9_]{0,63}$`，禁止覆盖系统保留键 | 丢弃该非法字段并打印警告 |
| 数量与长度 | 单事件 `<= 100` 属性；字符串 `<= 1024` 字符；数组 `<= 50` 项 | 超限自动截断并标记 `...[TRUNCATED]` |
| 数值一致性 | 会话内同名属性锁定 `Int64` / `Float64` | 防止整数与浮点数混传破坏数仓 Schema |
| PII 敏感脱敏 | 默认开启敏感键名黑名单 + 手机号/身份证/邮箱正则掩码 | 自动替换为安全掩码后再落盘上报 |
