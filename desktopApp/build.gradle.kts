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
    implementation("org.jetbrains.compose.foundation:foundation:1.9.0")
}

compose.desktop.application {
    mainClass = "io.github.wufei.yiqi.desktop.MainKt"
    nativeDistributions {
        targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi)
        packageName = "yiqi"
        packageVersion = "0.1.0"
        vendor = "wufei"
    }
}
