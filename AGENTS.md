# 意栖（yiqi）

安卓 + Windows 双平台的个人待办/记事工具。前身是 `F:\01-Program\TickTick` 的安卓单机版（Java，已冻结于 v0.23），本仓库是 Kotlin Multiplatform 重写版。

## 产品定位

- 提醒为主：待办、重复规则、精确闹钟是核心链路；记事（Keep 式）负责长期保存的任意内容，可带图片/视频/录音附件。
- 单机优先：备份文件永远是逃生通道；同步、账号是后置能力（见 docs/roadmap.md 的同步章节）。
- 显示名一律「意栖」，标语「想法有落脚处」。

## 技术栈（已定，勿翻案）

- Kotlin Multiplatform：`shared` / `androidApp` / `desktopApp` 三模块。
- UI：Compose Multiplatform（Android 上即 Jetpack Compose）。
- 数据库：SQLDelight 2.x——SQL 即源码，两平台一份 schema；Android 与桌面各自接驱动。
- 序列化：kotlinx.serialization——备份格式就是未来的同步协议，必须放在 shared。
- 业务层只写一份：QuickAdd 中文自然语言解析、Recurrence 月末/夏令时数学、Reminds 提醒偏移，全部进 shared 并配 JVM 单测。
- 平台差异走 expect/actual：闹钟（AlarmManager vs 托盘常驻 + ScheduledExecutor）、通知、开机自启、偏好存储。
- 应用图标：源稿 `design/icon.svg`（1024 设计坐标）；Android 前景矢量按 ×108/1024 手写同坐标，桌面 ico/托盘/窗口 PNG 由 `design/tools/GenIcon.java` 生成——改图标需三处同步，见 `design/README.md`。

## 命名规范

- 仓库/目录/可执行/URL：全小写，复合词 kebab（`yiqi`、`yiqi-sync`）。
- 包名/applicationId：`io.github.wufei.yiqi`（待定稿，确定后全文替换）。
- Gradle 模块名：camelCase（`shared` / `androidApp` / `desktopApp`）。
- DB 表列：snake_case；类名 PascalCase；环境变量 SCREAMING_SNAKE。
- 只有给人看的名字才用大写和中文；被 clone、import、脚本引用的名字一律小写。

## 迁移路线

见 `docs/roadmap.md`（四阶段路线、第一步验证批、风险清单、同步与账号规划）。当前状态：**A、B、C、D 四阶段全部完成**（C 第二批同日清零 defer：样式面板/置顶/拖排/批量/折叠/搜索/周日时间轴/记事媒体/强调色/图标/记一笔/备份 SAF 端到端/开机恢复；D-3 清单管理/开机自启/全局热键，MSI 74.3MB）——各批记录见 `docs/phase-a.md` / `phase-b.md` / `phase-c.md` / `phase-d.md`。下一步：同步与账号（roadmap 后置能力），以及后台冻结场景提醒兜底（WorkManager/前台服务）评估，见 `docs/phase-c.md` 已知问题 #1。

## 构建环境（沿用旧工作区，绝对路径引用）

- JDK 17：`C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot\`
- Android SDK：`F:\01-Program\TickTick\.android-sdk`（platform-tools / emulator / build-tools 35 齐全；择机可挪到中立位置如 `F:\20_projects\tools`，挪了记得改这里）
- 离线 Gradle：`F:\01-Program\TickTick\.tools\gradle-8.9\bin\gradle.bat`，配 `GRADLE_USER_HOME=F:\01-Program\TickTick\.gradle-user` 可完全离线构建
- 本仓库构建在上述命令后加 `-p "F:\20_projects\yiqi"`；版本组合 Kotlin 2.2.21 / CMP 1.9.0 / AGP 8.7.3 / material3 1.9.0，KMP 依赖已一次性入 `.gradle-user` 缓存，恒可 `--offline`（版本坑见 `docs/phase-a.md`）
- 桌面 MSI 打包的 WiX 在 `F:\20_projects\tools\wix3`（nuget `Wix` 3.11.2 解压，github 资产被网络重置）：`WIX_PATH=F:\20_projects\tools\wix3 JAVA_TOOL_OPTIONS="-Dcompose.desktop.application.downloadWix=false" gradle.bat :desktopApp:packageMsi`（见 `docs/phase-d.md`）
- 模拟器：AVD「ReminderTest」（Android 15），emulator 在 SDK 目录内
- 构建命令一律 `--offline`（依赖已在 .gradle-user 缓存）

## 验证纪律（从旧项目继承）

- 改动必须编译 + 测试后再交付；测试失败要如实报告，不许跳过。
- 业务层测试放 shared 的 JVM 单测（旧项目 QuickAdd 25 用例、Recurrence 月末/DST 用例全部平移过来），毫秒级跑，不依赖模拟器。
- 仪器测试流程：主包用 `yiqi.keystore` 出 release 覆盖安装保数据（debug 包对 release 机器会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`）；测试 APK 用同一密钥重签（apksigner）后 `am instrument`。**不要用 AGP 的 connected 任务——它会卸载重装清数据。**
- adb 脚本一律带 `MSYS_NO_PATHCONV=1`（Git Bash 会改写 /sdcard 路径）；`uiautomator dump` 要等转场动画结束，过渡帧里只有半个界面。
- 验收截图只在验收当时用，不入仓（`.gitignore` 挡住根目录与 docs 下的 png）；文档里出现的截图文件名仅作记录标识，不是可打开的附件。
- 完整踩坑记录见 `docs/legacy.md`（历届「已执行的验证」条目里的踩坑段）。

## 与旧仓库的关系

- 旧仓库 `F:\01-Program\TickTick` 已冻结（tag `v0.23-frozen`），不再开发，只做紧急修复参考。
- 文档遗产已整体复制到 `docs/legacy.md`（旧 README：重复规则语义、备份协议、验证记录、全部踩坑）。
- 数据迁移：新版本读写同一备份格式（ZIP：`data.json + media/`，`app=yiqi`），旧库 v11 结构作为新 schema 的起点；首次安装可用备份导入迁移，或直接升级安装沿用 DB 文件。
