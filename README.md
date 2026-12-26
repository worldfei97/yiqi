# 意栖（yiqi）

> **意有所栖，行有所归**

<img src="design/icon.svg" width="88" align="right" alt="意栖应用图标">

意栖是一款跨 **Windows 与 Android** 的个人效率与记录工具（想法 · 待办 · 习惯 · 记事），基于 Kotlin Multiplatform 与 Compose Multiplatform 构建。它坚持**离线优先**：无需注册、不配置服务器也能完整使用；数据保存在本机并支持完整离线备份，需要多端同步时可选用仓库内自带的轻量自托管服务端。

[![CI](https://github.com/worldfei97/yiqi/actions/workflows/ci.yml/badge.svg)](https://github.com/worldfei97/yiqi/actions/workflows/ci.yml)
[![源码版本](https://img.shields.io/badge/source-1.0.0-4778E8)](CHANGELOG.md)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Platform](https://img.shields.io/badge/platform-Windows%20%7C%20Android-4778E8)

**入门**：[文档导航](docs/README.md) · [Windows 入门与多项目实例](docs/user/windows-getting-started.md) · [备份与迁移](docs/user/backup-and-migration.md) · [从源码运行](#开发与构建) · **反馈**：[提交 Issue](https://github.com/worldfei97/yiqi/issues) · [English README](README_EN.md)

## 版本提示

> **意栖 1.0.0 是首个正式版，安装包尚未发布。** 正式发布后，此处将提供 Windows 安装包、便携包和 Android APK 的下载入口。现在可以[从源码运行](#开发与构建)。
>
> ⚠️ **请勿用早期测试版打开已有项目。** 公开的 Windows v1.1.0 便携包与 v1.2.0 标签都早于本次版本编号调整，启动时可能解绑任务、软删除项目。操作前请保留独立 ZIP 备份。详见[备份与迁移](docs/user/backup-and-migration.md)、[Windows 迁移指南](docs/windows-migration.md)和[变更日志](CHANGELOG.md)。

## 产品展示（1.0.0）

以下画面来自 Windows 版意栖，使用虚构的项目与日程演示日常操作。

![Windows 主界面：今天与多项目侧栏](design/showcase/windows-main.png)

*Windows 主界面：今天待办、四域侧栏与我的项目。*

![项目状态看板](design/showcase/windows-project-kanban.png)

*项目状态看板：待处理 / 进行中 / 等待反馈 / 已完成四列。*

![项目连接图](design/showcase/windows-project-graph.png)

*项目连接图：全部项目 → 项目 → 主任务 → 多级子任务的层级关系。*

## 一个示例：从想法到日历

以「家庭搬家」为例，在 Windows 端可以这样走完一遍：

1. **捕获想法**：在「想法」里输入或语音记下「联系搬家公司」，一键转为待办并转入项目「家庭搬家」，先留作**待排期**。
2. **转项目待排期任务**：待排期主任务只停留在项目内，不会挤进「今天 / 未来 7 天 / 计划 / 日历」，也不会响提醒。
3. **拆步骤**：把「确认周六搬家车辆」拆成「核对搬运清单」与「确认旧居电梯使用时间」等步骤，可继续拆多级子任务。
4. **安排日期**：确定时间后点「+ 排期」选择周六 09:00；此时任务才进入日程与日历。
5. **日历查看**：在「日历视图」的周/日/月时间轴中查看当天安排；项目日历底部还提供待规划栏，一键批量排期。
6. **关联记事**：在项目详情关联或新建「搬家费用清单」记事，保存报价单图片；项目归档或删除（按所选模式）都不会删除关联记事与附件。

**另一类示例**：在「产品发布」工作项目里用状态看板推进「待处理 / 进行中 / 等待反馈 / 已完成」，「等待反馈」可设置跟进日期（只展示，不改排期或提醒）；在「读书与学习」里用每周固定时段的课程任务搭配 Markdown 读书笔记；旅行准备、家庭装修、客户交付等可直接从 6 套内置模板创建。个人生活、工作与学习都可以使用同一套项目模型。

## 四项核心功能

| 域 | 定位 | 主要能力 |
|---|---|---|
| **想法（Ideas）** | 临时的灵感 / 想法 | 文字、图片/拍照、按住说话录音、Windows `Ctrl+Alt+Y` 全局速记浮条与 `Ctrl+V` 贴图；一键转待办 / 转习惯 / 归入记事或项目主任务 |
| **待办（Tasks）** | 有确定日期要做的事 | **普通待办必带日期**，可选时段、高中低优先级与多级子任务、自定义提醒偏移；Windows 端独立多项目模型：项目列表 / 状态看板 / 日历 / 优先级三象限 / 4 层连接图五种持久化默认视图，**项目任务可待排期**，未排期不进入日程与提醒；今日重点、5 分区、未来 7 天拖拽改期、组合筛选、批量多选与 30 步撤销 |
| **习惯（Habits）** | 长久的规律的事 | 每天 / 每周指定星期 / 每周 N 次、单次或计次目标（如喝水 8 杯）、按时段分组、连续天数、月度补打日历与年度热力图；**隔天自动翻篇，不堆积逾期焦虑** |
| **记事（Notes）** | 长久保存的任意内容 | 自定义分类清单、置顶、Markdown 正文，聚焦**图片 / 视频 / 录音**三大多媒体附件，双端画廊、播放与原生录音互通 |

其他能力：

- **双端强提醒**：Android 系统闹钟级锁屏全屏提醒、可调响铃/仅震动与后台守护；Windows 单实例托盘常驻、置顶强提醒窗、休眠唤醒补发与开机自启。
- **柔和纸感界面与桌宠**：8 档强调色、跟随系统深浅色；Windows 端 `840 × 580` 起四档自适应三栏、可拖拽侧栏/详情抽屉、精简导航与按需筛选、项目概览折叠与「关联记事」资料抽屉、记事专注写作模式（`Ctrl+Shift+F`）、7 分类设置导航、WCAG 2.1 自动对比度色彩系统、双密度待办列表；内置 6 位 2.5D 桌宠（支持自定义提醒、番茄专注钟、任务栏漫步、窗口就坐、全局视线跟随）与可导入 VRM 的 3D 角色（实验，仅 Windows）。
- **离线逃生通道**：本地 SQLite 永远是一等数据源（Schema v9，12 张同步事实表 + 内部表 `app_meta`）；ZIP 整库备份（`data.json + media/`，`Backup.SCHEMA = 19`）双端互通，向下兼容 `schema = 13`–`18`，可选用口令整包加密（PBKDF2-HMAC-SHA256 + AES-256-GCM，含媒体），每日滚动自动备份（默认保留 7 份），回收站 30 天自动清理。
- **升级与恢复保护**：Windows 打开旧库前自动生成 `pre-upgrade-*` 一致性快照并校验，失败则阻止迁移；导入旧备份或升级时会识别旧版清理造成的项目墓碑/任务解绑并保护，同步时不会把误删传播到其他设备。

## 平台差异

| 能力 | Windows 桌面端 | Android 客户端 |
|---|---|---|
| 界面形态 | 三栏自适应桌面外壳、可拖拽侧栏/详情抽屉、双密度列表、全局搜索防抖 | 底部胶囊四栏触摸界面、抽屉清单（底部常驻同步状态）、底部弹层/全屏写作编辑器、全局搜索防抖 |
| 多项目管理 | 完整五大视图、模板、项目-记事双向关联、批量移动与撤销 | 列表/状态/优先级三视图、内置与自定义项目模板、项目-记事双向关联、多级子任务树、执行状态与跟进日 |
| 提醒 | 托盘常驻、置顶强提醒窗、休眠唤醒补发、全局热键 `Ctrl+Alt+Y` | `AlarmManager` 闹钟级锁屏全屏提醒、单 JOIN 异步重排、后台守护与维护同步 |
| 多媒体 | 原生录音与波形回放、截图贴图 | 拍照/录音/视频选择、接收系统分享（文字/图片）直入想法、单/双列记事视图、正文查找与全屏写作 |
| 特色能力 | 2.5D 桌宠、VRM 3D 角色（实验）、品牌化中文 MSI、便携包 | 轻量单机、Android 系统通知、桌面快捷方式（记一笔/新建待办）、待办筛选/今日重点/撤销条 |
| 数据契约 | 同一 `shared`：Schema v9、Backup v19、同步协议 v2 | 同左 |

Windows 端编辑记事时，缩窄窗口会收起记事列表并保留草稿，点击「返回记事列表」可切回列表。编辑待办期间新建或切换待办，如有未保存的修改，意栖会先询问是否放弃。已完成页仍可按「有子任务」筛选。

Windows 保存待办时，会一并保存尚未按回车添加的下级子任务。退回想法前可选择是否保留修改，从托盘退出时会检查待办和记事草稿。月历在窄窗口下采用上下布局，日视图中点击重叠的任务组可查看并编辑每条待办。

Windows 端还支持记事 1.8 秒防抖自动保存、Markdown 正文撤销/重做与分栏滚动同步、标题大纲与字数/阅读时长统计、全局快捷键 `Ctrl+5/6/,`（项目/日历/设置）、待办排序与批量复制/取消完成、重做（`Ctrl+Y` / `Ctrl+Shift+Z`）、日历键盘快捷键（`←/→`、`T`、`1/2/3`、`Ctrl+N`）、全局搜索关键词高亮与最近搜索、回收站搜索与 30 天清理倒计时、强提醒「查看待办」与队列计数，以及设置页滚动自动备份一键恢复列表。

## 离线备份与可选自托管同步

- **离线优先**：不登录、不部署服务器也可使用全部四域、提醒与本地备份。
- **ZIP 离线备份**：手动导出明文或口令加密 ZIP，包含项目、多级子任务、状态看板、关联记事、模板与媒体；导入前自动生成 `pre-import-*` 兜底副本，媒体先写临时目录校验再替换，失败不破坏原库。
- **账号同步（可选）**：仓库内 `server` 模块（`yiqi-sync`）提供邮箱密码注册登录、设备管理与 `server_seq` 单调游标增量同步（LWW 冲突裁决、乱序挂起重放），媒体按 SHA-256 内容寻址去重；首次同步前自动生成 `pre-sync-*.zip`，写入失败时暂停合并。同步协议为 **v2**，服务端拒绝旧版 Windows 客户端传播项目删除墓碑与任务解绑。
- 部署方式见[服务端部署与升级](docs/self-hosting/deployment.md)，架构见[架构总览](docs/architecture/overview.md)。

## 技术栈与模块

- **Kotlin Multiplatform**：`shared` / `androidApp` / `desktopApp` / `server` 四个 Gradle 模块。
- **UI**：Compose Multiplatform（Android 上为 Jetpack Compose，Windows 上为 Compose Desktop）。
- **数据库**：SQLDelight 2.x（SQL 即源码，客户端两平台一份 schema）；服务端 SQLite（WAL 模式）。
- **序列化**：kotlinx.serialization；ZIP 备份与 HTTP 增量同步共用一套跨端契约。
- **业务层只写一份**：QuickAdd 中文自然语言解析、HabitMath、TaskGrouper、TaskTime、TaskReschedule、TaskActions、Reminds、ProjectMath/ProjectActions/ProjectTemplates、TaskEditMerge、SubtaskEditing、Backup、SyncEngine 全部在 `shared` 并配 JVM 单测。
- **平台差异**走 `expect/actual`：闹钟、通知、录音与音频播放、开机自启、偏好存储。

```text
shared/      跨端业务核心、SQLDelight Schema v9、Backup v19、SyncEngine v2
androidApp/  Android 客户端（Jetpack Compose）
desktopApp/  Windows 桌面客户端（Compose Desktop、托盘、桌宠、MSI）
server/      yiqi-sync 自托管服务端（Kotlin JVM 17 + SQLite WAL）
e2e/         分层验收脚本与离线夹具
design/      图标源稿、生成工具与公开展示图
docs/        用户 / 自托管 / 开发 / 架构 / 历史归档文档
scripts/     文档与 YAML 检查、本地统一验证、发布演练脚本
```

## 开发与构建

环境要求：JDK 17（`JAVA_HOME`）、Android SDK（`ANDROID_HOME` 或 `local.properties`，需 `compileSdk 35` / `build-tools 35`）、Gradle Wrapper 8.9。版本组合：Kotlin 2.2.21 / Compose Multiplatform 1.9.0 / AGP 8.7.3 / material3 1.9.0 / SQLDelight 2.4.1。离线环境可加 `--offline`。

```powershell
# 共享核心 JVM 单测（Schema v9 / Backup v19 / SyncEngine 等）
.\gradlew.bat :shared:jvmTest

# 服务端测试 / Windows 桌面端测试
.\gradlew.bat :server:test
.\gradlew.bat :desktopApp:test

# Android Debug 包
.\gradlew.bat :androidApp:assembleDebug

# 运行 Windows 桌面端 / 构建免安装可分发包（exe + app + runtime）
.\gradlew.bat :desktopApp:run
.\gradlew.bat :desktopApp:createDistributable

# 自托管服务端运行分发包
.\gradlew.bat :server:installDist

# 本地统一验证入口（文档检查、YAML 检查、Gradle、e2e、发布演练）
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify.ps1
```

- 完整环境、调试与离线构建：[开发环境](docs/development/setup.md)
- 测试分层、本地验证入口、仪器测试纪律与已验证范围：[测试与验证](docs/development/testing.md)
- Windows MSI、签名 APK、便携 ZIP、草稿发布工作流与命名约定：[发布流程](docs/development/release.md)
- 贡献规范：[CONTRIBUTING.md](CONTRIBUTING.md)；安全反馈：[SECURITY.md](SECURITY.md)；第三方说明：[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

## 文档

- [文档导航](docs/README.md)
- 普通用户：[Windows 入门与多项目实例](docs/user/windows-getting-started.md) · [备份与迁移](docs/user/backup-and-migration.md) · [多项目管理指南](docs/windows-project-management.md) · [迁移与跨端兼容性](docs/windows-migration.md)
- 自托管者：[服务端部署与升级](docs/self-hosting/deployment.md)
- 贡献者：[开发环境](docs/development/setup.md) · [测试与验证](docs/development/testing.md) · [发布流程](docs/development/release.md) · [架构总览](docs/architecture/overview.md) · [Windows UI 规范（Phase 3–6）](docs/windows-ui-guidelines.md) · [Windows UI/UX 优化说明](docs/desktop-ui-refinement.md)
- 历史归档：[历史文档索引](docs/archive/README.md) · [路线图](docs/roadmap.md) · [3D 桌宠渲染](docs/pet3d.md)

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。第三方组件与资源见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
