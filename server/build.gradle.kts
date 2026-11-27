import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

group = "io.github.wufei.yiqi"
version = providers.gradleProperty("yiqi.packageVersion").orElse("0.2.0").get()

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.xerial:sqlite-jdbc:3.53.4.0")

    testImplementation(kotlin("test-junit"))
}

application {
    mainClass.set("io.github.wufei.yiqi.server.MainKt")
    applicationName = "yiqi-sync"
}

tasks.test {
    useJUnit()
}
