# 意栖（yiqi）

安卓 + Windows 双平台的个人效率与记录工具（想法 · 待办 · 习惯 · 记事），支持离线完整备份与自托管账号同步。

## 产品定位

- **四域正交模型**（职责清晰、互不越界）：
  - **想法（Ideas）**：临时的灵感/想法——零负担快速捕获（文字/语音/贴图），暂存后可一键转化为待办、习惯或归档进记事。
  - **待办（Tasks）**：准备**固定日期**要做的事情——确定性单次日程（必带日期，支持日历月/周/日时间轴与闹钟级强提醒），不含周期重复。
  - **习惯（Habits）**：长久的规律的做事——支持每天 / 每周指定星期 / 每周 N 次、单次或计次目标（如喝水 8 杯）、按需定时提醒、连续天数（Streak）与打卡日历/热力图；**隔天翻篇，绝不堆积逾期焦虑**。
  - **记事（Notes）**：长久保存的任意内容——自定义分类清单、置顶、Markdown 正文，聚焦**图片 / 视频 / 录音**三大多媒体附件双端互通。
- **离线优先 + 账号同步双轨**：本地 SQLite 永远是一等数据源，未登录即可完整使用；ZIP 离线备份（含媒体文件）与滚动自动备份永远是逃生通道；通过仓库内自建轻量服务端（`server`）提供多端账号登录、增量同步（`server_seq` + LWW）与媒体 SHA-256 去重同步（详见 `docs/roadmap.md`）。
- 显示名一律「意栖」，标语「意有所栖，行有所归」。

## 技术栈

- Kotlin Multiplatform：`shared` / `androidApp` / `desktopApp` / `server` 四模块。
- UI：Compose Multiplatform（Android 上即 Jetpack Compose，Windows 上为 Compose Desktop）。
- 数据库：SQLDelight 2.x——SQL 即源码，客户端两平台一份 schema；Android 与桌面各自接驱动；服务端基于 SQLite（WAL 模式）同构存储。
- 序列化：kotlinx.serialization——ZIP 离线备份与 HTTP 增量同步共用一套跨端数据契约，全部放在 `shared`。
- 业务层只写一份：QuickAdd 中文自然语言解析、HabitMath 习惯周期与连续打卡统计、Reminds 提醒偏移、Backup 离线备份、SyncEngine 增量同步引擎，全部进 `shared` 并配 JVM 单测。
- 平台差异走 expect/actual：闹钟（AlarmManager vs 托盘常驻 + ScheduledExecutor）、通知、录音与音频播放、开机自启、偏好存储。
- 应用图标：源稿 `design/icon.svg`（1024 设计坐标）；Android 前景矢量按 ×108/1024 手写同坐标，桌面 ico/托盘/窗口 PNG 由 `design/tools/GenIcon.java` 生成——改图标需三处同步，见 `design/README.md`。

## 命名规范

- 仓库/目录/可执行/URL：全小写，复合词 kebab（`yiqi`、`yiqi-sync`）。
- 包名/applicationId：`io.github.wufei.yiqi`（待定稿，确定后全文替换）。
- Gradle 模块名：camelCase（`shared` / `androidApp` / `desktopApp` / `server`）。
- DB 表列：snake_case；类名 PascalCase；环境变量 SCREAMING_SNAKE。
- 只有给人看的名字才用大写和中文；被 clone、import、脚本引用的名字一律小写。

## 构建环境

- JDK 17：`C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot\`
- Android SDK：`F:\01-Program\TickTick\.android-sdk`（platform-tools / emulator / build-tools 35 齐全；择机可挪到中立位置如 `F:\20_projects\tools`，挪了记得改这里）
- 离线 Gradle：`F:\01-Program\TickTick\.tools\gradle-8.9\bin\gradle.bat`，配 `GRADLE_USER_HOME=F:\01-Program\TickTick\.gradle-user` 可完全离线构建
- 本仓库构建在上述命令后加 `-p "F:\20_projects\yiqi"`；版本组合 Kotlin 2.2.21 / CMP 1.9.0 / AGP 8.7.3 / material3 1.9.0，KMP 依赖已一次性入 `.gradle-user` 缓存，恒可 `--offline`（版本坑见 `docs/phase-a.md`）
- 桌面 MSI 打包的 WiX 在 `F:\20_projects\tools\wix3`（nuget `Wix` 3.11.2 解压，github 资产被网络重置）：`WIX_PATH=F:\20_projects\tools\wix3 JAVA_TOOL_OPTIONS="-Dcompose.desktop.application.downloadWix=false" gradle.bat :desktopApp:packageMsi`（见 `docs/phase-d.md`）
- 模拟器：AVD「ReminderTest」（Android 15），emulator 在 SDK 目录内
- 构建命令一律 `--offline`（依赖已在 .gradle-user 缓存）

## 验证纪律

- 改动必须编译 + 测试后再交付；测试失败要如实报告，不许跳过。
- 业务层测试放 shared 的 JVM 单测（旧项目 QuickAdd 25 用例、Recurrence 月末/DST 用例全部平移过来），毫秒级跑，不依赖模拟器。
- 仪器测试流程：主包用 `yiqi.keystore` 出 release 覆盖安装保数据（debug 包对 release 机器会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`）；测试 APK 用同一密钥重签（apksigner）后 `am instrument`。**不要用 AGP 的 connected 任务——它会卸载重装清数据。**
- adb 脚本一律带 `MSYS_NO_PATHCONV=1`（Git Bash 会改写 /sdcard 路径）；`uiautomator dump` 要等转场动画结束，过渡帧里只有半个界面。
- 验收截图只在验收当时用，不入仓（`.gitignore` 挡住根目录与 docs 下的 png）；文档里出现的截图文件名仅作记录标识，不是可打开的附件。
