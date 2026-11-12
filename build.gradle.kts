// 版本组合（2026-11 实测）：
// - Kotlin 2.2.21；AGP 8.7.3 与离线 Gradle 8.9 已在旧工作区缓存内。
// - CMP 取 1.9.0：androidx compose 1.12.x 线要求 AGP 9.1+，CMP 1.10–1.12 与 AGP 8.7 不兼容；
//   1.9.0 的 material3 恰好还是同版号（1.10 起 material3 拆独立版本线，与 CMP 版号脱钩）。
// - 升 AGP 需连 Gradle 一起升（AGP 8.8+ 要 Gradle 8.10+）。
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("com.android.library") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.2.21" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
    id("org.jetbrains.compose") version "1.9.0" apply false
    id("app.cash.sqldelight") version "2.4.1" apply false
}
