import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

// 签名材料不入库：keystore.properties + yiqi.keystore 放仓库根目录时 assembleRelease
// 自动出可安装的签名包；缺材料只出未签名包，debug 构建不受影响（见 docs/legacy.md）。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

val yiqiVersion = providers.gradleProperty("yiqi.version").get()
val yiqiVersionCode = providers.gradleProperty("yiqi.versionCode").get().toInt()

android {
    namespace = "io.github.wufei.yiqi.android"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.wufei.yiqi"
        minSdk = 26
        targetSdk = 35
        versionCode = yiqiVersionCode
        versionName = yiqiVersion
        testInstrumentationRunner = "io.github.wufei.yiqi.android.CoreInstrumentation"
    }
    if (keystorePropsFile.exists()) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            if (keystorePropsFile.exists()) signingConfig = signingConfigs.getByName("release")
        }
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
    implementation("org.jetbrains.compose.ui:ui:1.13.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
    implementation("org.jetbrains.compose.material3:material3:1.13.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("app.cash.sqldelight:android-driver:2.4.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    androidTestImplementation("app.cash.sqldelight:android-driver:2.4.1")
}

// 统一正式包命名：assembleRelease 后自动生成 yiqi-<version>.apk
tasks.matching { it.name == "assembleRelease" }.configureEach {
    doLast {
        val releaseDir = layout.buildDirectory.dir("outputs/apk/release").get().asFile
        val src = File(releaseDir, "androidApp-release.apk")
        if (src.isFile) {
            src.copyTo(File(releaseDir, "yiqi-$yiqiVersion.apk"), overwrite = true)
        }
    }
}
