# 意栖（yiqi）

> 意有所栖，行有所归

跨 **Android + Windows** 双平台的个人效率与记录工具，基于 Kotlin Multiplatform 与 Compose Multiplatform 构建。坚持**离线优先 + 完整本地备份 + 自托管账号同步**：不登录、不配置服务器也能完整使用四域功能与强提醒。

## 四域正交模型

- **想法（Ideas）**：临时的灵感/想法。零负担快速捕获（文字、图片/拍照、按住说话录音、Windows `Ctrl+Alt+Y` 全局速记浮条与 `Ctrl+V` 贴图），可一键**转待办 / 转习惯 / 归入记事**（附件随记事完整保留），也可转入项目成为项目主任务。
- **待办（Tasks）**：准备在**固定日期**要做的事情。必带日期、可选时段、**高 / 中 / 低**三档优先级与**多级子任务**，支持自定义提醒偏移或关闭提醒、日历月/周/日时间轴（Windows 端默认周视图）与双端闹钟级强提醒；不再混入长期重复，未定日期可**退回想法**。Windows 端采用**独立多项目模型**：项目是「待办」域内的显式一等对象（`projects` 表，空项目也可存在，不再以「是否有子任务」隐式判定），支持**列表 / 状态看板 / 日历 / 优先级三象限 / 4 层连接图**五大视图持久化、待规划主任务（无日期未完成）仅在项目内管理而不进入「今天 / 未来 7 天 / 计划 / 日历」也不触发提醒，内置 6 套项目模板与自定义模板、项目-记事双向关联；今日视图支持「今日重点」、5 分区 / 三分组、未来 7 天跨日拖拽改期、`QuickAdd` 富解析（`#项目`、`!高/!中/!低` 与中文日期时段）、批量多选操作与 30 步撤销，并在「今天 / 计划」中保留当日已完成项以便随时取消勾选。
- **习惯（Habits）**：长久的规律的事。每天 / 每周指定星期 / 每周 N 次，单次勾选或计次打卡（如喝水 8 杯），早/中/晚分组、未达标智能提醒、连续天数（Streak）、月度补打日历与年度热力图；**隔天自动翻篇，不堆积逾期焦虑**。
- **记事（Notes）**：长久保存的任意内容。自定义分类清单（色轮 + 20 图标、置顶排序）、Markdown 正文，聚焦**图片 / 视频 / 录音**三大多媒体附件，双端画廊、播放与原生录音互通。

## 核心能力

- **双端强提醒**：Android 系统闹钟级锁屏全屏提醒、可调响铃/仅震动与后台守护；Windows 单实例托盘常驻、置顶强提醒窗、休眠唤醒补发与开机自启。
- **柔和纸感界面与 2.5D 桌宠**：8 档强调色、跟随系统深浅色、「小栖」矢量角色互动，以及动态/静态双动效与原生粒子消散；Windows 桌面端采用暖调纸感分层、WCAG 2.1 自动对比度色彩系统（强调色与四域糖果色安全文本/容器/边框）、`840 × 580` 起四档自适应三栏、可拖拽侧栏/详情抽屉与双密度待办列表；内置 6 位 2.5D 高清手办桌宠（DeepSeek / Claude / GPT / Gemini / Qwen / 豆包），支持自定义间隔/每日定时提醒、番茄专注钟、任务栏漫步、拖到窗口上沿就坐并跟随/被遮挡、全屏自动隐身、透明区点击穿透、全局视线跟随与拖拽甩动惯性；可导入 VRM 模型切换 3D 角色（骨骼姿态、弹簧骨、眨眼表情、轮廓描边），以及待办/习惯气泡双向联动。
- **离线逃生通道**：本地 SQLite 永远是一等数据源（Schema v9，12 张同步事实表 + app_meta）；ZIP 整库备份（`data.json + media/`，`Backup.SCHEMA = 19`，含项目、多级子任务、状态看板、关联记事与模板）双端互通，向下兼容旧版 `schema = 13`–`16` 备份，可选口令整包加密（PBKDF2-HMAC-SHA256 + AES-256-GCM，含媒体文件），另有每日滚动自动备份与回收站 30 天自动清理。
- **自托管账号同步**：仓库内 `server` 模块提供邮箱密码注册登录、设备管理与 `server_seq` 单调游标增量同步（LWW 冲突裁决，12 张同步事实表全量覆盖，乱序到达自动挂起重放），媒体按 SHA-256 内容寻址秒传去重；首次同步前自动生成 `pre-sync-*.zip` 本地兜底备份，退出登录保留本地数据。同步协议为 **v2**（`protocol_version = 2`）：服务端对 `protocol_version < 2` 的旧版 Windows 客户端拒绝传播项目删除墓碑与任务解绑，同时放行其普通任务编辑，避免混用客户端时污染其他端项目数据。

恢复旧版 Windows 备份时，如果同步结果提示“旧版记录待确认”，请让仍有完整项目的设备同步一次，再在恢复设备上同步。可疑的项目删除、自动解绑的任务及其步骤和提醒会先保留在本机。没有其他设备时，可核对旧任务后手动指定项目。详情见[旧库升级和备份恢复](docs/windows-migration.md)。

## 技术栈与模块结构

- `shared`：跨端业务核心（QuickAdd、HabitMath、TaskGrouper、TaskTime/TaskReschedule、TaskActions、Reminds、IdeaActions、ProjectMath/ProjectActions/ProjectTemplates、SQLDelight Schema v9 与迁移、Backup v19、SyncEngine）及 JVM 单元/集成测试。
- `androidApp`：Android 客户端（Jetpack Compose + Material 3，`minSdk = 26`，`targetSdk = 35`）。
- `desktopApp`：Windows 桌面客户端（Compose for Desktop、托盘常驻、全局热键、原生录音/波形回放、2.5D 桌面桌宠与自定义提醒、MSI 打包）。
- `server`：`yiqi-sync` 轻量自托管服务端（Kotlin JVM 17 + `jdk.httpserver` + SQLite WAL），含 `Dockerfile` 与 `docker-compose.yml`。
- `e2e`：分层验收脚本（共享核心 / 服务端 HTTP / 打包产物）与旧版备份、音频等夹具。
- `design`：应用图标源稿与多端导出工具；`docs`：路线图与各阶段开发记录。

## 构建与测试

### 环境要求

- **JDK 17**（配置 `JAVA_HOME`）
- **Android SDK**（构建 Android 端需配置 `ANDROID_HOME` 或在根目录创建 `local.properties`，包含 `compileSdk = 35`）
- **Android 正式包签名（可选）**：复制 [keystore.properties.example](keystore.properties.example) 为 `keystore.properties` 并配置自己的 `.keystore`；缺少签名材料时 `:androidApp:assembleRelease` 仅产出未签名包，不影响 `:androidApp:assembleDebug`
- **Windows MSI 打包（可选）**：安装 WiX Toolset 3.11+ 并将其 `bin` 加入 `PATH` 或设置 `WIX_PATH`
- **离线构建（可选）**：本地依赖缓存完备时可附加 `--offline`

```powershell
# 共享核心 + 同步引擎集成测试（含 Schema v9 / 1.sqm–8.sqm 迁移、HabitMath、ProjectMath/ProjectActions/ProjectTemplates、Backup v19、SyncEngine × :server）
.\gradlew.bat :shared:jvmTest

# 服务端单元与 HTTP 集成测试
.\gradlew.bat :server:test

# Windows 桌面端单元测试
.\gradlew.bat :desktopApp:test

# 双端分层验收（可用 -Mode shared|server|artifacts 分项执行，离线环境可附加 -Offline）
powershell -ExecutionPolicy Bypass -File e2e\run-e2e.ps1 -Mode all

# Android 调试包 / 正式包（配置 keystore.properties 后自动签名产出 yiqi-1.4.apk）
.\gradlew.bat :androidApp:assembleDebug
.\gradlew.bat :androidApp:assembleRelease

# Windows 桌面端运行 / 本地可分发包
.\gradlew.bat :desktopApp:run
.\gradlew.bat :desktopApp:createDistributable

# Windows 品牌化中文 MSI（需本机已安装 WiX 3.11+ 或设置 WIX_PATH）
$env:JAVA_TOOL_OPTIONS='-Dcompose.desktop.application.downloadWix=false'
.\gradlew.bat :desktopApp:packageYiqiMsi
```

服务端本地运行与容器部署：

```powershell
.\gradlew.bat :server:installDist
server\build\install\yiqi-sync\bin\yiqi-sync.bat   # 默认 0.0.0.0:8742，数据目录 ./data
```

```bash
docker compose up -d   # 映射 8742 端口与 ./data 持久化卷
```

常用环境变量：`YIQI_HOST` / `YIQI_PORT` / `YIQI_DATA_DIR` / `YIQI_JWT_SECRET` / `YIQI_ACCESS_TTL_MS` / `YIQI_REFRESH_TTL_MS` / `YIQI_MAX_MEDIA_BYTES`。

## 相关文档

- [产品与架构演进路线图](docs/roadmap.md)
- [Windows 端多项目管理指南](docs/windows-project-management.md)
- [Windows 端 UI 设计与交互规范（Phase 3–6）](docs/windows-ui-guidelines.md)
- [Windows 端数据迁移与跨端兼容性指南](docs/windows-migration.md)
- [Windows 桌面端 UI 与交互设计规范](docs/desktop-ui-ux-polish.md)
- [3D 桌宠渲染（VRM）架构与取舍](docs/pet3d.md)
- [图标规范](design/README.md)
- [历史遗产与踩坑记录](docs/legacy.md)
- [阶段 A](docs/phase-a.md) · [阶段 B](docs/phase-b.md) · [阶段 C](docs/phase-c.md) · [阶段 D](docs/phase-d.md)

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
