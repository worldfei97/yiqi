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
    implementation("org.jetbrains.compose.material3:material3:1.13.0")
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    implementation("app.cash.sqldelight:sqlite-driver:2.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("net.java.dev.jna:jna-platform-jpms:5.19.1")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0")

    // 3D 桌宠渲染（实验）：libGDX 离屏渲染，帧读回后画进现有透明窗
    implementation("com.badlogicgames.gdx:gdx:1.14.2")
    implementation("com.badlogicgames.gdx:gdx-backend-lwjgl3:1.14.2")
    // gdx-gltf 只在 JitPack 上，318KB，直接收进 libs 以保证离线可构建
    implementation(files("libs/gdx-gltf-2.3.0.jar"))
    runtimeOnly("com.badlogicgames.gdx:gdx-platform:1.13.1:natives-desktop")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

val yiqiVersion = providers.gradleProperty("yiqi.version").get()
val yiqiPackageVersion = providers.gradleProperty("yiqi.packageVersion").get()

tasks.processResources {
    inputs.property("yiqiVersion", yiqiVersion)
    filesMatching("yiqi-version.txt") {
        expand("version" to yiqiVersion)
    }
}

compose.desktop.application {
    mainClass = "io.github.wufei.yiqi.desktop.MainKt"
    // 实验开关：-Ppet3d=1 / -Pvrm=<path> 时启动即开 3D 模式（仅调试用，默认关闭）
    jvmArgs += listOf(
        "-Dyiqi.pet3d=" + providers.gradleProperty("pet3d").getOrElse("0"),
        "-Dyiqi.vrm=" + providers.gradleProperty("vrm").getOrElse(""),
        "-Dyiqi.pose=" + providers.gradleProperty("pose").getOrElse(""),
        "-Dyiqi.blink=" + providers.gradleProperty("blink").getOrElse("0"),
    )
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
                "--add-modules", "java.base,java.desktop,java.logging,java.sql,java.naming,java.management,jdk.crypto.ec,jdk.unsupported,jdk.httpserver",
                "--strip-debug", "--no-header-files", "--no-man-pages",
                "--output", out.absolutePath,
            )
        }
    }
}

// 品牌化中文 MSI 安装包：基于 createDistributable 产物走自定义 WiX 3 向导，
// 修复默认 jpackage MSI 无品牌界面/无图标/应用名显示为 yiqi 而非「意栖」的问题。
tasks.register("packageYiqiMsi") {
    group = "compose desktop"
    description = "Build branded Chinese MSI installer (Product Name = 意栖, custom wizard artwork & icons)"
    dependsOn("createDistributable")
    doLast {
        val wixDir = listOfNotNull(
            System.getenv("WIX_PATH")?.takeIf { it.isNotBlank() }?.let(::File),
            System.getenv("WIX")?.takeIf { it.isNotBlank() }?.let { File(it, "bin") },
            System.getenv("PATH")
                ?.split(File.pathSeparator)
                ?.firstOrNull { File(it, "candle.exe").isFile }
                ?.let(::File),
            File("C:\\Program Files (x86)\\WiX Toolset v3.11\\bin"),
        ).firstOrNull { File(it, "candle.exe").isFile }
            ?: error("WiX Toolset v3.11 not found (candle.exe). Install WiX 3.11+ or set WIX_PATH.")
        val javaBin = File(System.getProperty("java.home"), "bin/java.exe")
        val appDir = layout.buildDirectory.dir("compose/binaries/main/app/yiqi").get().asFile
        val workDir = layout.buildDirectory.dir("installer").get().asFile.apply { mkdirs() }
        val msiDir = layout.buildDirectory.dir("compose/binaries/main/msi").get().asFile.apply { mkdirs() }
        val installerSrc = file("installer")
        val iconFile = file("icons/yiqi.ico")
        val shortVersion = yiqiPackageVersion.removeSuffix(".0")
        val msiOut = File(msiDir, "yiqi-$shortVersion.msi")
        val harvestedWxs = File(workDir, "harvested.wxs")

        // 1. 生成品牌位图（dialog.bmp 493x312 + banner.bmp 493x58）
        exec {
            commandLine(
                javaBin.absolutePath,
                File(installerSrc, "GenInstallerArt.java").absolutePath,
                workDir.absolutePath,
                yiqiPackageVersion,
            )
        }
        // 2. 收集 app-image 除 yiqi.exe 外的全部文件
        exec {
            commandLine(
                File(wixDir, "heat.exe").absolutePath,
                "dir", appDir.absolutePath,
                "-nologo",
                "-cg", "YiqiAppFiles",
                "-dr", "INSTALLDIR",
                "-gg", "-sfrag", "-srd", "-sreg", "-suid",
                "-t", File(installerSrc, "exclude-exe.xslt").absolutePath,
                "-var", "var.AppDir",
                "-out", harvestedWxs.absolutePath,
            )
        }
        // 3. 编译 WiX 源码
        exec {
            commandLine(
                File(wixDir, "candle.exe").absolutePath,
                "-nologo",
                "-arch", "x64",
                "-ext", "WixUIExtension",
                "-ext", "WixUtilExtension",
                "-dAppVersion=$yiqiPackageVersion",
                "-dAppDir=${appDir.absolutePath}",
                "-dIconPath=${iconFile.absolutePath}",
                "-dArtDir=${workDir.absolutePath}",
                "-out", "${workDir.absolutePath}\\",
                File(installerSrc, "yiqi.wxs").absolutePath,
                harvestedWxs.absolutePath,
            )
        }
        // 4. 链接生成中文品牌 MSI（per-user 安装到 LocalAppData\Programs\yiqi，关闭 ICE38/64/91 误报）
        exec {
            commandLine(
                File(wixDir, "light.exe").absolutePath,
                "-nologo",
                "-ext", "WixUIExtension",
                "-ext", "WixUtilExtension",
                "-cultures:zh-cn",
                "-sice:ICE38",
                "-sice:ICE64",
                "-sice:ICE91",
                "-out", msiOut.absolutePath,
                File(workDir, "yiqi.wixobj").absolutePath,
                File(workDir, "harvested.wixobj").absolutePath,
            )
        }
        logger.lifecycle("Branded MSI written to ${msiOut.absolutePath}")
    }
}
