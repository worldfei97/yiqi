import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
    id("app.cash.sqldelight")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm() {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    // androidMain 与 jvmMain 同为 JVM，共用 java.util.zip 等能力（Backup）。
    sourceSets {
        val jvmCommon by creating {
            dependsOn(commonMain.get())
        }
        androidMain.get().dependsOn(jvmCommon)
        jvmMain.get().dependsOn(jvmCommon)

        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
            // TimeZone 出现在 QuickAdd.parse 的公开签名里，必须 api 外露
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.9.0")
            api("app.cash.sqldelight:runtime:2.4.1")
        }
        jvmCommon.dependencies {
            implementation("org.jetbrains.compose.material3:material3:1.13.0")
            implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.9.3")
            implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.5.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation("app.cash.sqldelight:sqlite-driver:2.4.1")
            // 同步引擎集成测试直接启动仓库内 :server（同 JVM、同 kotlinx-serialization 版本）
            implementation(project(":server"))
        }
    }
}

sqldelight {
    databases {
        create("YiqiDatabase") {
            packageName.set("io.github.wufei.yiqi.db")
        }
    }
}

android {
    namespace = "io.github.wufei.yiqi.shared"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
    }
}
