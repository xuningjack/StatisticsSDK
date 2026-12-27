# StatisticsSDK

**English** | [简体中文](./README.zh-CN.md)

**StatisticsSDK** is a cross-platform unified analytics, APM observability, and network diagnostics SDK built with **Kotlin Multiplatform (KMP)**, targeting **Android (`minSdk 24+` / `compileSdk 36`)**, **iOS (`14.0+`)**, and **JVM**, with a pure Kotlin `commonMain` core ready for future `JS/Wasm` expansion.

Core design principles: **stability, low intrusion, zero main-thread blocking, controllable performance, dual-market privacy compliance (a single clean artifact compliant with both Mainland China app stores and Google Play), high extensibility, and strict schema alignment with Web/Mini-Program analytics**.

---

## 1. Project Functional Module Map

```mermaid
flowchart TB
    subgraph Entry["1. Public API & Compliance Facade (:statistics-api)"]
        API_Facade["StatisticsSDK Singleton\ntrack / setUserProfile / setSuperProperties / login / logout / flush"]
        API_Privacy["Two-Phase Privacy State Machine\npreInit (UNCONSENTED_BASIC) -> start (CONSENTED_FULL) / OPT_OUT"]
        API_SPI["Extensible SPIs\nEventStorageEngine / EventReporter / EventInterceptor / DeviceIdProvider / RequestSigner / RemoteConfigProvider"]
    end

    subgraph Plugins["2. Optional Feature Plugins (Pick & Pay Only What You Need)"]
        P_Auto[":plugin-autotrack\nSessions ($app_start/$app_end)\nActivity & Fragment Page Views\nReflection-Free Safe Click\nH5-Aligned Exposure Judge"]
        P_Compose[":plugin-autotrack-compose\nTrackScreenEffect\nModifier.trackClick()\nModifier.trackExposure()"]
        P_APM[":plugin-apm\nLaunch & Custom SpeedMeter\nFPS & Jank Sampling\nProcess Memory & CPU\nMain Looper Lag Monitor\nOkHttp Traffic & Big Image Alert"]
        P_Net[":plugin-netcheck\nRequest Quality ($net_quality)\nFull DNS Lookup ($net_dns)\nMulti-Attempt TCP Ping ($net_tcp_ping)\nICMP Ping + TCP Fallback ($net_ping)\nHop-by-Hop Traceroute ($net_traceroute)"]
        P_Web[":plugin-webview-bridge\nAndroid JavascriptInterface\niOS WKScriptMessageHandler\nOrigin Allowlist & msg_id LRU Dedup"]
        P_Debug[":statistics-debug (Debug Only)\nZero-Permission In-App Floating Panel\nLive Event Stream & Validation Alerts"]
    end

    subgraph Core["3. Core Async Engine (:statistics-core)"]
        C_Queue["Lock-Free Bounded Channel (<0.05ms Main Thread)\nSingle-Thread Background Coroutine Worker\nOverflow Protection (DROP_OLDEST / DROP_NEWEST)"]
        C_Gov["Data Governance Pipeline\nRegex Event/Key Validation & Truncation\nNumeric Type Locking (Int64 vs Float64)\nBuilt-in PII Auto-Masking (Phone / ID / Email)"]
        C_Ctx["Context & Alignment\n4-Tier Property Merger\ndistinct_id & user_id Linking ($identify)\nMonotonic Server Time Calibration\nEvent Sampling, Dedup & Self-Monitoring"]
    end

    subgraph Data["4. Pluggable Storage & Delivery Layer (:statistics-core)"]
        S_Logan["LOGAN_MMAP (Default)\nAndroid MappedByteBuffer / iOS POSIX mmap\nDeflate Compress -> AES-128 Encrypt -> CRC32 Frames\nAuto Recovery, Cursor ACK & 7d/30MB Rolling Cleanup"]
        S_Mem["MEMORY_ONLY & CUSTOM SPI\nPre-Consent Ring Buffer / Disk-Full Fallback\nCustom EventStorageEngine Factory"]
        D_Sched["BatchUploadScheduler & Backoff\nTriggers: Batch N / Timer T / Background / Wi-Fi / IMMEDIATE\nExponential Backoff + Jitter + Weak-Network Throttling"]
        D_Rep["Built-in & Custom Reporters\nKtorHttpsBatchReporter (HTTPS + GZIP + Sign)\nPostHogBatchReporter (/batch/)\nCustom Multi-Reporter Fan-Out"]
    end

    subgraph Sample["5. Verification Host (:sample-android)"]
        Demo["Compose Verification Dashboard\nPrivacy Flow / Manual & Compose Tracking / APM / DNS+Ping+Traceroute / Mock Collector"]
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

## 2. Module Overview & Optional Dependencies

| Module | Platform Targets | Required / Optional | Responsibility |
| :--- | :--- | :---: | :--- |
| `:statistics-api` | KMP (`android`, `ios`, `jvm`) | **Required** | Single public facade `StatisticsSDK`, strongly-typed `EventValue` DSL, configuration models, and extensible SPIs (`explicitApi()`, zero internal leaks) |
| `:statistics-core` | KMP (`android`, `ios`, `jvm`) | **Required** | Lock-free main-thread enqueueing, strict event validation, PII auto-masking, monotonic server time calibration, pluggable `LOGAN_MMAP` / `MEMORY_ONLY` storage, batch scheduling & exponential backoff |
| `:plugin-autotrack` | KMP (`android`, `ios`, `jvm`) | Optional | Foreground/background sessions (`$app_start`/`$app_end`), Activity/Fragment page tracking, reflection-free safe click & list exposure state machine (zero Compose dependency) |
| `:plugin-autotrack-compose` | Android Library | Optional | Jetpack Compose declarative screen tracking (`TrackScreenEffect`) and `Modifier.trackClick()` / `Modifier.trackExposure()` |
| `:plugin-apm` | KMP (`android`, `ios`, `jvm`) | Optional | Cold/warm launch & custom `SpeedMeterTask`, FPS/process memory/CPU sampling, main-thread Looper lag monitoring, explicit OkHttp traffic & large-image alerting |
| `:plugin-netcheck` | KMP (`android`, `ios`, `jvm`) | Optional | Request quality tracking (`$net_quality`), full DNS lookup (`$net_dns`), multi-attempt TCP Ping (`$net_tcp_ping`), ICMP Ping with automatic TCP fallback (`$net_ping`), and hop-by-hop Traceroute (`$net_traceroute`) |
| `:plugin-webview-bridge` | KMP (`android`, `ios`, `jvm`) | Optional | H5 / Mini-Program WebView JSBridge with strict Origin allowlist validation and `msg_id` LRU deduplication |
| `:statistics-debug` | Android Library | Debug Only | Permission-free in-app debug floating inspector (use `debugImplementation` for zero Release footprint) |
| `:sample-android` | Android App | Sample | Interactive verification dashboard with in-process mock collector |

---

## 3. Quick Start

### 3.1 Gradle Dependencies (Android Host)

```kotlin
dependencies {
    implementation("com.jack.statistics:statistics-api:1.0.0")
    implementation("com.jack.statistics:statistics-core:1.0.0")

    // Optional plugins — add only what your app needs
    implementation("com.jack.statistics:plugin-autotrack:1.0.0")
    implementation("com.jack.statistics:plugin-autotrack-compose:1.0.0")
    implementation("com.jack.statistics:plugin-apm:1.0.0")
    implementation("com.jack.statistics:plugin-netcheck:1.0.0")
    implementation("com.jack.statistics:plugin-webview-bridge:1.0.0")

    // Debug only — 0 KB impact on Release builds
    debugImplementation("com.jack.statistics:statistics-debug:1.0.0")
}
```

### 3.2 Two-Phase Privacy-Compliant Initialization

#### Phase 1: Lazy `preInit()` in `Application.onCreate()` (`< 1ms`, zero sensitive device reads, zero disk I/O, zero network calls)

```kotlin
class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        StatisticsCore.install(this)

        StatisticsSDK.preInit(
            SdkConfig(
                appId = "your_app_id",
                appVersion = BuildConfig.VERSION_NAME,
                channel = "google_play", // or domestic store channel e.g. "huawei" / "xiaomi"
                serverUrl = "https://collect.your-domain.com/v1/events",
                isDebug = BuildConfig.DEBUG,
                initialPrivacyMode = PrivacyMode.UNCONSENTED_BASIC,
                storageConfig = StorageConfig(
                    backendType = StorageBackendType.LOGAN_MMAP, // switchable to MEMORY_ONLY / CUSTOM
                    encryptionKey16 = runtimeInjectedKey16,      // never hardcode secrets in source
                    encryptionIv16 = runtimeInjectedIv16,
                    mmapBufferSizeBytes = 128 * 1024,
                    maxTotalDiskBytes = 30L * 1024 * 1024,
                    retentionDays = 7
                ),
                deviceIdProvider = {
                    // Invoked asynchronously ONLY after user privacy consent and start()
                    AdvertisingIdInfo(type = "gaid", value = fetchGaidSafely())
                }
            )
        )
    }
}
```

#### Phase 2: Activate Persistence & Reporting After User Consent

```kotlin
// Call after user accepts the privacy policy: activates LOGAN_MMAP persistence,
// drains pre-consent buffered events, and starts batch upload scheduling
StatisticsSDK.setPrivacyMode(PrivacyMode.CONSENTED_FULL)
StatisticsSDK.start()

// Opt-out / consent revocation: stops collection & uploads immediately, clears local data and rotates anonymous ID
StatisticsSDK.setPrivacyMode(PrivacyMode.OPT_OUT, clearLocalDataOnOptOut = true)
```

### 3.3 Manual Tracking, Super Properties & Identity Management

```kotlin
// 1. Strongly-typed event tracking (prevents mixed int/double types and oversized nested objects)
StatisticsSDK.track("order_pay_confirm", priority = EventPriority.IMMEDIATE) {
    putLong("amount_cent", 19900L)
    putDouble("discount_rate", 0.85)
    putString("currency", "USD")
    putBoolean("is_vip", true)
    putStringList("coupon_ids", listOf("c_101", "c_205"))
}

// 2. Static & dynamic super properties (attached to all events)
StatisticsSDK.setSuperProperties {
    putString("ab_bucket", "checkout_v2")
}
StatisticsSDK.registerDynamicSuperProperties {
    mapOf("member_level" to EventValue.Int64(currentMemberLevel()))
}

// 3. Anonymous-to-authenticated linking ($identify) & safe logout
StatisticsSDK.login(userId = "u_8899001")
StatisticsSDK.setUserProfile(setOnce = false) {
    putString("plan", "pro")
}
StatisticsSDK.logout(regenerateAnonymousId = true)
```

### 3.4 iOS (Swift) Usage

```swift
IosStatisticsBridge.shared.setPrivacyConsent(consented: true)
IosStatisticsBridge.shared.trackEvent(
    eventName: "home_banner_click",
    properties: ["banner_id": "b_01", "position": 1],
    immediate: false
)
IosStatisticsBridge.shared.login(userId: "u_8899001")
```

---

## 4. Optional Plugins & Extensibility

### 4.1 Auto-Tracking & Jetpack Compose Plugin

```kotlin
// Core auto-tracking (sessions, page views, optional reflection-free click tracking)
StatisticsSDK.installPlugin(
    AutoTrackPlugin(
        AutoTrackConfig(
            enableSessionTracking = true,
            enablePageViewTracking = true,
            enableClickTracking = false, // prefer manual tracking for core business metrics
            pageBlacklist = setOf("SplashActivity")
        )
    )
)

// Declarative Compose screen, click & exposure tracking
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

### 4.2 APM Observability & Full Network Diagnostics (DNS / TCP Ping / ICMP Ping / Traceroute)

```kotlin
// 1. Install APM plugin (FPS / process memory & CPU / main-thread lag)
val apm = StatisticsApmPlugin(ApmConfig(lagThresholdMs = 300L))
StatisticsSDK.installPlugin(apm)

// 2. Launch & custom staged latency tracing
val launchTask = apm.startLaunchTrace("app_cold_launch")
launchTask.recordStep("sdk_ready")
launchTask.recordStep("first_frame")
launchTask.report()

// 3. Explicit OkHttp traffic & large-image interceptor (zero bytecode instrumentation)
val okHttpClient = OkHttpClient.Builder()
    .addInterceptor(OkHttpTrafficAndBigImageInterceptor(bigImageThresholdBytes = 512 * 1024L))
    .build()

// 4. Request quality tracking ($net_quality)
StatisticsNetCheck.trackNetQuality(urlPath = "/api/v1/order", statusCode = 200, latencyMs = 118L)

// 5. Full DNS resolution ($net_dns)
val dns = StatisticsNetCheck.dnsLookup("api.your-domain.com")

// 6. Multi-attempt TCP handshake probing ($net_tcp_ping)
val tcp = StatisticsNetCheck.tcpPing(host = "api.your-domain.com", port = 443, count = 4)

// 7. Safe cross-platform ICMP Ping with automatic TCP fallback ($net_ping)
//    - Android: sanitized ProcessBuilder (blocks shell injection) + TCP fallback on restricted ROMs
//    - iOS: sandbox-safe non-privileged SOCK_DGRAM + IPPROTO_ICMP socket + TCP fallback
val ping = StatisticsNetCheck.ping(host = "api.your-domain.com", count = 4, fallbackTcpPort = 443)

// 8. Hop-by-hop TTL Traceroute with live hop callback ($net_traceroute)
val trace = StatisticsNetCheck.traceRoute(
    host = "api.your-domain.com",
    maxHops = 20,
    onHop = { hop -> println("Hop ${hop.hop}: ${hop.ip ?: "*"} (${hop.rttMs ?: "-"} ms)") }
)
```

### 4.3 WebView H5 Bridge (Origin Allowlist & Deduplication)

```kotlin
// Attach trusted origins on Android WebView
AndroidStatisticsJsBridge.attach(webView, allowedOrigins = setOf("https://h5.your-domain.com"))
```

From H5 pages (disable direct H5 HTTP reporting when `window.StatisticsBridge` is detected to prevent duplicate events):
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

### 4.4 Pluggable Reporters, Storage & Custom Interceptors

```kotlin
// Switch to or fan-out to PostHog-compatible /batch/ endpoint without touching business calls
StatisticsSDK.addReporter(
    PostHogBatchReporter(hostUrl = "https://us.i.posthog.com", apiKey = runtimeApiKey)
)

// Register custom event filter / mutator (return null to drop event)
StatisticsSDK.addInterceptor { event ->
    if (event.eventName.startsWith("debug_only_")) null else event
}
```

---

## 5. Local Build & Verification Commands

Run inside `StatisticsSDK/` (ensure `local.properties` points to your local Android SDK):

```bash
# 1. Run cross-platform unit tests (validation, PII masking, time calibration, Logan mmap, backoff, JSBridge, NetCheck)
./gradlew jvmTest

# 2. Build all Android modules and assemble the sample verification APK
./gradlew :sample-android:assembleDebug

# 3. Compile native iOS targets (macOS + Xcode required)
./gradlew compileKotlinIosSimulatorArm64 compileKotlinIosArm64
```

---

## 6. Data Validation & Governance Rules

| Dimension | Default Rule | Enforcement Behavior |
| :--- | :--- | :--- |
| Event Name | `^[a-z][a-z0-9_]{1,63}$` (system events start with `$`) | Dropped with explicit error log & self-monitor counter increment |
| Property Key | `^[a-z][a-z0-9_]{0,63}$`, reserved keys disallowed | Invalid key dropped with warning log |
| Quota & Length | `<= 100` properties/event; string `<= 1024` chars; array `<= 50` items | Automatically truncated with `...[TRUNCATED]` suffix & warning |
| Numeric Consistency | Per-key numeric kind (`Int64` vs `Float64`) locked per session | Prevents integer/float schema conflicts in downstream warehouses |
| PII Protection | Built-in sensitive key blocklist + phone / ID card / email regex masking | Automatically masked before storage and network transmission |
