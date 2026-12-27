plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.jack.statistics.sample"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jack.statistics.sample"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":statistics-api"))
    implementation(project(":statistics-core"))
    implementation(project(":plugin-autotrack"))
    implementation(project(":plugin-autotrack-compose"))
    implementation(project(":plugin-apm"))
    implementation(project(":plugin-netcheck"))
    implementation(project(":plugin-webview-bridge"))
    debugImplementation(project(":statistics-debug"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
}
