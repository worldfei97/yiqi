import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

android {
    namespace = "io.github.wufei.yiqi.android"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.wufei.yiqi"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "io.github.wufei.yiqi.android.CoreInstrumentation"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
    }
    // lifecycle-lint 的 NonNullableMutableLiveDataDetector 与 Kotlin 2.2.x 分析 API 不兼容，
    // lintVital 崩溃（IncompatibleClassChangeError）；只禁这一个探测器。
    lint {
        disable += "NullSafeMutableLiveData"
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":shared"))
    implementation("org.jetbrains.compose.ui:ui:1.9.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.9.0")
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("app.cash.sqldelight:android-driver:2.4.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    androidTestImplementation("app.cash.sqldelight:android-driver:2.4.1")
}
