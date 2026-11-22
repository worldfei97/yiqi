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
            // TimeZone 出现在 QuickAdd.parse 的公开签名里，必须 api 外露
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.8.0")
            api("app.cash.sqldelight:runtime:2.4.1")
        }
        jvmCommon.dependencies {
            implementation("org.jetbrains.compose.material3:material3:1.9.0")
            implementation("org.jetbrains.compose.foundation:foundation:1.9.0")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.9.3")
            implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.1.21")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation("app.cash.sqldelight:sqlite-driver:2.4.1")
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
