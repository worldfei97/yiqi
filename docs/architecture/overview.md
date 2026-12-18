# 架构总览

## 1. 模块与数据流

```mermaid
flowchart LR
    subgraph Clients["客户端（Kotlin Multiplatform）"]
        A["androidApp<br/>Jetpack Compose · AlarmManager"]
        D["desktopApp (Windows)<br/>Compose Desktop · 托盘 / 全局热键 / 桌宠"]
        S["shared<br/>四域业务 · SQLDelight Schema v9<br/>Backup v19 · SyncEngine v2"]
    end
    subgraph Server["自托管（可选）"]
        SRV["server: yiqi-sync<br/>jdk.httpserver · SQLite WAL<br/>/api/v1/meta · /api/v1/auth · /api/v1/sync"]
    end
    FS1[("本地 SQLite<br/>%APPDATA%\\yiqi\\tasks.db / Android 私有目录")]
    BK[("ZIP 离线备份<br/>data.json + media/ · AES-256-GCM 可选")]
    MEDIA[("媒体文件<br/>SHA-256 内容寻址")]

    A --> S
    D --> S
    S --> FS1
    S --> BK
    S --> MEDIA
    A <-->|"HTTP JSON + Media<br/>协议 v2 · server_seq + LWW"| SRV
    D <-->|"HTTP JSON + Media<br/>协议 v2 · server_seq + LWW"| SRV
    SRV --> SRVDB[("服务端 SQLite<br/>yiqi-server.db + 媒体")]
```

架构原则：

1. **离线优先**：本地 SQLite 永远是一等数据源；未登录、未部署服务端时四域功能、提醒、自动滚动备份与手动 ZIP 导入导出完整可用。
2. **同步事实，不同步派生状态**：闹钟句柄、通知、托盘状态、统计缓存由各端落库后本地计算；服务端只保存 12 张同步事实表与媒体。
3. **业务层只写一份**：QuickAdd、HabitMath、TaskGrouper、TaskTime、TaskReschedule、TaskActions、Reminds、IdeaActions、ProjectMath/ProjectActions/ProjectTemplates、TaskEditMerge、SubtaskEditing、TaskDraftRecovery、Backup、SyncEngine 全部在 `shared`，配 JVM 单测。
4. **平台差异走 expect/actual**：闹钟（Android `AlarmManager` 锁屏全屏提醒 vs Windows 托盘常驻 + `ScheduledExecutor` 置顶强提醒）、通知、录音与音频播放、开机自启、偏好存储。

## 2. 当前契约版本

| 契约 | 当前值 | 源码位置 |
|---|---|---|
| 应用版本 | `1.0.0`（versionCode 14） | `gradle.properties` |
| 数据库 Schema | v9（`1.sqm`–`8.sqm`；`app_meta` 为内部表，不参与同步） | `SchemaMigrations.CURRENT_VERSION = 9L` |
| 离线备份 | `Backup.SCHEMA = 19`（`data.json + media/`，兼容 schema 13–18） | `shared/.../backup/Backup.kt` |
| 同步协议 | v2（`protocol_version = 2`、`min_protocol = 2`、每轮 `/api/v1/meta` 校验） | `SyncEngine.SYNC_PROTOCOL_VERSION`、`YiqiServer.PROTOCOL_VERSION` |

## 3. 四域正交模型

- **想法（Ideas）**：独立 `ideas` 表；支持文字、语音、贴图附件；一键转待办 / 习惯 / 记事或项目主任务。
- **待办（Tasks）**：普通待办必带日期；项目内主任务可 `due = NULL` 待排期，不进入日程分组与提醒巡检；项目是待办域内的一等对象（`projects` 表），支持列表 / 状态看板 / 日历 / 优先级三象限 / 4 层连接图五种持久化视图；`exec_status` 与 `done` 严格联动，`follow_up_date` 仅展示跟进日期。
- **习惯（Habits）**：每天 / 每周指定星期 / 每周 N 次；计次目标、连续天数、月度补打与年度热力图；隔天翻篇。
- **记事（Notes）**：自定义清单、置顶、Markdown 正文、图片 / 视频 / 录音附件；可与项目双向关联（`project_notes`）。

## 4. 数据流与同步

```mermaid
sequenceDiagram
    participant C as 客户端 (SyncEngine)
    participant M as 服务端 /api/v1/meta
    participant S as 服务端 /api/v1/sync
    C->>C: 首次同步前生成 pre-sync-*.zip（失败则暂停合并）
    C->>M: GET /api/v1/meta（每轮，不缓存）
    M-->>C: protocol=2, min_protocol=2
    C->>S: Pull（携带 server_seq 游标）
    S-->>C: 变更行（父表优先，乱序挂起重放）
    C->>C: 本地 LWW / MAX 合并，统计覆盖条数
    C->>S: Push（protocol_version=2，受保护任务带 project_keep）
    S-->>C: 分配新 server_seq 并合并
```

- **旧包恢复保护**：升级旧库或导入 `schema < 19` 备份时，按稳定 UUID 识别旧版清理造成的项目墓碑/任务解绑并写入 `app_meta`；受保护项目不推送删除墓碑，受保护任务推送 `project_keep=true` 保留服务端归属；用户显式移动/解绑/删除/恢复时清除保护。
- **升级前闸门**：桌面端打开 `user_version < 9` 的旧库前 `VACUUM INTO` 快照并校验 `quick_check`、版本与行数，失败即阻止迁移。
- **编辑器合并**：`TaskEditMerge` 字段级补丁 + `SubtaskEditing` 快照差分，避免无修改保存覆盖另一端并发变更；`TaskDraftRecovery` 合并无基线旧草稿。
- **备份安全**：导入前校验并单事务写入；媒体先临时目录校验后替换；拒绝 `schema > 19`。

## 5. 平台分工

| 能力 | Android | Windows |
|---|---|---|
| UI | Jetpack Compose 底部四栏触摸界面 | Compose Desktop 三栏自适应外壳、`840×580` 起四档断点、可拖拽侧栏/详情抽屉、双密度列表 |
| 项目 | 项目列表与基础视图 | 五视图（列表/状态看板/日历/优先级/连接图）、模板、项目-记事关联、批量移动与撤销 |
| 提醒 | `AlarmManager` 锁屏全屏提醒、后台守护 | 托盘常驻、置顶强提醒窗、休眠唤醒补发、全局热键 `Ctrl+Alt+Y` |
| 特色 | 系统分享/SAF 备份导入导出 | 2.5D 桌宠、VRM 3D 角色（实验）、原生录音与波形回放、品牌化中文 MSI |
| 共享 | 同一套 `shared` 业务、Schema v9、Backup v19、协议 v2 | 同左 |

## 6. 相关文档

- [Windows 端多项目管理指南](../windows-project-management.md)
- [Windows 端 UI 设计与交互规范（Phase 3–6）](../windows-ui-guidelines.md)
- [Windows 端数据迁移与跨端兼容性指南](../windows-migration.md)
- [3D 桌宠渲染（VRM）](../pet3d.md)
- [服务端部署与升级](../self-hosting/deployment.md)
