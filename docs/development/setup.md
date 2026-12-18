# 开发环境

## 1. 工具链

- **JDK 17**：通过 `JAVA_HOME` 指定（项目以 Temurin OpenJDK 17.0.20.1 验证）。
- **Android SDK**：通过 `ANDROID_HOME` 或根目录 `local.properties` 的 `sdk.dir=...` 指定；需要 `compileSdk 35` 与 `build-tools 35`。
- **Gradle**：统一使用仓库根目录 `gradlew` / `gradlew.bat`（Gradle 8.9）。离线环境可设置 `GRADLE_USER_HOME` 并附加 `--offline`。
- **版本组合**：Kotlin 2.2.21 / Compose Multiplatform 1.9.0 / AGP 8.7.3 / material3 1.9.0 / SQLDelight 2.4.1（版本兼容坑见 [docs/phase-a.md](../phase-a.md)）。
- **可选**：WiX Toolset 3.11+（构建品牌化中文 MSI，`WIX_PATH` 或 `PATH`）；Python 3（运行 `scripts/yaml_check.py`）；`actionlint`（可选，CI 中若安装会自动运行）。

## 2. 四个 Gradle 模块

| 模块 | 作用 | 关键入口 |
|---|---|---|
| `shared` | 跨端业务核心（KMP：`commonMain` / `jvmCommon` / `androidMain` / `jvmMain`） | `QuickAdd`、`HabitMath`、`TaskGrouper`、`TaskTime`、`TaskReschedule`、`TaskActions`、`Reminds`、`IdeaActions`、`ProjectMath`、`ProjectActions`、`ProjectTemplates`、`TaskEditMerge`、`SubtaskEditing`、`TaskDraftRecovery`、SQLDelight Schema v9 与迁移、`Backup`（schema 19）、`SyncEngine`（协议 v2） |
| `androidApp` | Android 客户端（Jetpack Compose + Material 3，`minSdk 26` / `targetSdk 35`） | `MainActivity`、`TasksScreen`、`ProjectsScreen`、`Reminders`（`AlarmManager` 锁屏强提醒）、`NoteEditorSheet` |
| `desktopApp` | Windows 桌面客户端（Compose for Desktop、托盘常驻、全局热键、原生录音回放、2.5D 桌宠、VRM 3D、MSI 打包） | `Main.kt`、`DesktopApp`、`TasksPane`、`ProjectsPane`、`ProjectQuadrantViews`、`CalendarPane`、`NotesPane`、`SettingsAndTrashPanes` |
| `server` | 自托管 `yiqi-sync` 服务端（Kotlin JVM 17 + `jdk.httpserver` + SQLite WAL） | `Main.kt`、`YiqiServer`、`AuthService`、`SyncService`、`MediaService`、`ServerConfig` |

目录约定：`androidApp/src`、`desktopApp/src`、`server/src`、`shared/src`；`desktopApp/libs` 存放离线构建所需的本地 JAR（见[第三方说明](../../THIRD_PARTY_NOTICES.md)）；`design` 存放图标源稿与公开展示图；`e2e` 存放分层验收脚本与夹具。

## 3. 最小构建命令

```powershell
# 共享核心 JVM 单测
.\gradlew.bat :shared:jvmTest

# 服务端测试
.\gradlew.bat :server:test

# Windows 桌面端测试
.\gradlew.bat :desktopApp:test

# Android Debug 构建
.\gradlew.bat :androidApp:assembleDebug

# Windows 桌面可分发目录 / 服务端运行分发包
.\gradlew.bat :desktopApp:createDistributable
.\gradlew.bat :server:installDist

# 离线环境示例
.\gradlew.bat :desktopApp:test --offline
```

## 4. 运行与调试

- 桌面端：`.\gradlew.bat :desktopApp:run`。数据默认写入 `%APPDATA%\yiqi\`；调试或自动化请把 `APPDATA` 指向隔离目录，避免接触真实用户数据。
- 服务端：`server\build\install\yiqi-sync\bin\yiqi-sync.bat`，默认 `0.0.0.0:8742`、数据目录 `./data`。详见[服务端部署与升级](../self-hosting/deployment.md)。
- Android：用 Android Studio 或 `:androidApp:assembleDebug` 安装到模拟器/真机；建议 Android 15（API 35）AVD。**不要使用 AGP 的 `connected` 任务**，它会卸载重装并清空数据（见[测试与验证](testing.md)）。

## 5. 代码组织约定

- 业务规则只写一份，放 `shared` 并配 JVM 单测；平台差异走 `expect/actual`（闹钟、通知、录音与音频播放、开机自启、偏好存储）。
- `desktopApp` 中与 Compose 无关的纯逻辑（如选择、撤销、快捷键解析、项目象限分桶）拆到同包独立文件，便于 JVM 测试与离屏 Compose 测试。
- 数据库列 `snake_case`，类名 `PascalCase`，环境变量 `SCREAMING_SNAKE`，Gradle 模块 camelCase。
- 不升级依赖版本、不改包名与签名配置，除非任务明确要求并同步更新文档与测试。
