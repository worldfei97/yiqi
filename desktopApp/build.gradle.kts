import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    implementation("app.cash.sqldelight:sqlite-driver:2.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    implementation("com.dorkbox:Notify:4.5")
    implementation("com.dorkbox:SystemTray:4.4")
    implementation("net.java.dev.jna:jna-platform-jpms:5.13.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.9.0")
}

val yiqiPackageVersion = "0.1.0"

tasks.processResources {
    inputs.property("yiqiPackageVersion", yiqiPackageVersion)
    filesMatching("yiqi-version.txt") {
        expand("version" to yiqiPackageVersion)
    }
}

compose.desktop.application {
    mainClass = "io.github.wufei.yiqi.desktop.MainKt"
    nativeDistributions {
        targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi)
        packageName = "yiqi"
        packageVersion = yiqiPackageVersion
        vendor = "wufei"
        windows {
            iconFile = file("icons/yiqi.ico")
            menuGroup = "意栖"
            shortcut = true
            perUserInstall = true
            upgradeUuid = "8f4b3e2a-9c1d-4e5b-a6f0-123456789abc"
        }
    }
}

// 插件 1.9.0 的 jlink 模块写死为 base/desktop/logging/crypto.ec，缺 java.sql 会让
// SQLDelight JDBC 在打包版启动即 NoClassDefFoundError；modules 属性不生效，故在任务后重链补模块。
tasks.matching { it.name == "createRuntimeImage" }.configureEach {
    doLast {
        val out = layout.buildDirectory.dir("compose/tmp/main/runtime").get().asFile
        val jlink = File(System.getProperty("java.home"), "bin/jlink.exe")
        delete(out)
        exec {
            commandLine(
                jlink.absolutePath,
                "--add-modules", "java.base,java.desktop,java.logging,java.sql,java.naming,java.management,jdk.crypto.ec,jdk.unsupported",
                "--strip-debug", "--no-header-files", "--no-man-pages", "--strip-native-commands",
                "--output", out.absolutePath,
            )
        }
    }
}
