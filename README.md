# StatisticsSDK

**English** | [简体中文](./README.zh-CN.md)

**StatisticsSDK** is a cross-platform unified analytics and observability SDK built with **Kotlin Multiplatform (KMP)**, targeting **Android (`minSdk 24+` / `compileSdk 36`)**, **iOS (`14.0+`)**, and **JVM**, with a pure Kotlin `commonMain` core ready for future `JS/Wasm` expansion.

Core design principles: **stability, low intrusion, zero main-thread blocking, controllable performance, dual-market privacy compliance (a single clean artifact compliant with both Mainland China app stores and Google Play), high extensibility, and strict schema alignment with Web/Mini-Program analytics**.

---

## 1. Module Architecture & Optional Dependencies

| Module | Platform Targets | Required / Optional | Responsibility |
| :--- | :--- | :---: | :--- |
| `:statistics-api` | KMP (`android`, `ios`, `jvm`) | **Required** | Single public facade `StatisticsSDK`, strongly-typed `EventValue` DSL, configuration models, and extensible SPIs (`explicitApi()`, zero internal leaks) |
| `:statistics-core` | KMP (`android`, `ios`, `jvm`) | **Required** | Lock-free main-thread enqueueing, strict event validation, PII auto-masking, monotonic server time calibration, pluggable `LOGAN_MMAP` / `MEMORY_ONLY` storage, batch scheduling & exponential backoff |
| `:plugin-autotrack` | KMP (`android`, `ios`, `jvm`) | Optional | Foreground/background sessions (`$app_start`/`$app_end`), Activity/Fragment page tracking, reflection-free safe click & list exposure state machine (zero Compose dependency) |
| `:plugin-autotrack-compose` | Android Library | Optional | Jetpack Compose declarative screen tracking (`TrackScreenEffect`) and `Modifier.trackClick()` / `Modifier.trackExposure()` |
| `:plugin-apm` | KMP (`android`, `ios`, `jvm`) | Optional | Cold/warm launch & custom `SpeedMeterTask`, FPS/process memory/CPU sampling, main-thread Looper lag monitoring, explicit OkHttp traffic & large-image alerting |
| `:plugin-netcheck` | KMP (`android`, `ios`, `jvm`) | Optional | Request quality tracking (`$net_quality`) and on-demand DNS / TCP handshake connectivity diagnostics (`$net_diagnosis`) |
| `:plugin-webview-bridge` | KMP (`android`, `ios`, `jvm`) | Optional | H5 / Mini-Program WebView JSBridge with strict Origin allowlist validation and `msg_id` LRU deduplication |
| `:statistics-debug` | Android Library | Debug Only | Permission-free in-app debug floating inspector (use `debugImplementation` for zero Release footprint) |
| `:sample-android` | Android App | Sample | Interactive verification dashboard with in-process mock collector |

---

## 2. Quick Start

### 2.1 Gradle Dependencies (Android Host)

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

### 2.2 Two-Phase Privacy-Compliant Initialization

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

### 2.3 Manual Tracking, Super Properties & Identity Management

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

### 2.4 iOS (Swift) Usage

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

## 3. Optional Plugins & Extensibility

### 3.1 Auto-Tracking & Jetpack Compose Plugin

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

### 3.2 APM Observability & Network Diagnostics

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

// 4. Request quality tracking & on-demand DNS/TCP connectivity diagnostics
StatisticsNetCheck.trackNetQuality(urlPath = "/api/v1/order", statusCode = 200, latencyMs = 118L)
val report = StatisticsNetCheck.diagnoseAndTrack(host = "api.your-domain.com", port = 443)
```

### 3.3 WebView H5 Bridge (Origin Allowlist & Deduplication)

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

### 3.4 Pluggable Reporters, Storage & Custom Interceptors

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

## 4. Local Build & Verification Commands

Run inside `StatisticsSDK/` (ensure `local.properties` points to your local Android SDK):

```bash
# 1. Run cross-platform unit tests (validation, PII masking, time calibration, Logan mmap encryption & recovery, backoff, JSBridge)
./gradlew jvmTest

# 2. Build all Android modules and assemble the sample verification APK
./gradlew :sample-android:assembleDebug

# 3. Compile native iOS targets (macOS + Xcode required)
./gradlew compileKotlinIosSimulatorArm64 compileKotlinIosArm64
```

---

## 5. Data Validation & Governance Rules

| Dimension | Default Rule | Enforcement Behavior |
| :--- | :--- | :--- |
| Event Name | `^[a-z][a-z0-9_]{1,63}$` (system events start with `$`) | Dropped with explicit error log & self-monitor counter increment |
| Property Key | `^[a-z][a-z0-9_]{0,63}$`, reserved keys disallowed | Invalid key dropped with warning log |
| Quota & Length | `<= 100` properties/event; string `<= 1024` chars; array `<= 50` items | Automatically truncated with `...[TRUNCATED]` suffix & warning |
| Numeric Consistency | Per-key numeric kind (`Int64` vs `Float64`) locked per session | Prevents integer/float schema conflicts in downstream warehouses |
| PII Protection | Built-in sensitive key blocklist + phone / ID card / email regex masking | Automatically masked before storage and network transmission |
