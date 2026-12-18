# 意栖（yiqi）产品重定位与架构演进路线图

> **意有所栖，行有所归**
> 跨 Android + Windows 双平台的个人四域（想法 · 待办 · 习惯 · 记事）工具，坚持**离线优先 + 完整本地备份 + 自托管账号同步**。

历史单机迁移记录见 `docs/legacy.md` 与 `docs/phase-a.md` ~ `docs/phase-d.md`（v0.1 ~ v0.2 已完成双端基础三域闭环）。本文档定义 **v1.0 产品重定位与完整技术方案**。

---

## 一、产品重定位：四域正交模型

针对 v0.2 中「无日期待办与附件想法双表割裂」「待办混入长期重复导致逾期堆积焦虑」两个核心痛点，产品升级为职责严格正交的**四域模型**：

| 域 | 核心定位 | 时间属性 | 核心交互与能力 | 与其他域的边界与流转 |
|---|---|---|---|---|
| **想法（Ideas）** | 临时的灵感 / 想法 | 无排期（按捕获时间倒序） | 随手秒记（文字、按住说话录音、Windows `Ctrl+Alt+Y` 全局速记浮条与 `Ctrl+V` 贴图） | 暂存池；可一键**转待办**（定日期）、**转习惯**（设周期）或**归档进记事**（带走全部附件） |
| **待办（Tasks）** | 准备**固定日期**要做的事情 | 强日期绑定（`due` 必填，可选 `end` 时段） | 智能分组（今天/最近7天/计划/已完成）、日历月/周/日时间轴、优先级、子任务、**双端闹钟级强提醒**、**项目三层视图**（项目 → 主任务 → 子任务，待排期主任务仅在项目视图） | **移除重复规则**（周期性事项一律归习惯）；不再允许无日期游离态（未定日期退回「想法」；项目内允许待排期） |
| **习惯（Habits）** | 长久的规律的做事 | 周期循环（每天 / 每周指定星期 / 每周 N 次） | 单次打勾或计次打卡（如喝水 8 杯）、早/中/晚时段分组、未达标按需提醒、连续坚持（Streak）与月历/热力图、暂停归档 | **隔天自动翻篇，绝不生成逾期任务堆积列表**；靠正向连续记录驱动长期自律 |
| **记事（Notes）** | 长久保存的任意内容 | 长期沉淀（按置顶与更新时间） | Keep 式双列卡片 + Markdown 正文 + 自定义分类清单（色轮+20图标、置顶、排序）+ **图片 / 视频 / 录音**三大多媒体附件 | 知识与素材终点站；双端均支持图片画廊、视频播放、原生录音与应用内波形回放 |

---

## 二、整体系统架构（四模块同仓）

```
┌─ shared（KMP 核心层：Android 与 Windows 一份业务代码）───────────────────┐
│  core/QuickAdd      中文日期/时间/区间/优先级自然语言解析                │
│  core/HabitMath     习惯周期判定、当日待打卡筛选、连续 Streak 与热力图   │
│  core/TaskGrouper   固定日期待办分组（逾期/今天/明天/未来7天/计划/完成） │
│  core/Reminds       提醒触发时刻计算（待办准点/贪睡 + 习惯当日未达标提醒）│
│  notes/IdeaActions  想法独立存储及向「待办 / 习惯 / 记事」三向事务转化   │
│  db/YiqiDatabase    SQLDelight 2.x 统一 Schema（全表 UUID + 墓碑 + 时间戳）│
│  backup/Backup      离线 ZIP 完整导入导出（data.json + media/，向下兼容）│
│  sync/SyncEngine    增量 Push/Pull 状态机、LWW 裁决、SHA-256 媒体队列    │
└──────────────────────────────────────────────────────────────────────────┘
       ↓ 客户端驱动与平台层                          ↕ HTTP JSON + Media Stream
┌─ androidApp ─────────────┐  ┌─ desktopApp (Windows) ──┐  ┌─ server (yiqi-sync) ──────┐
│ 底部胶囊四栏：           │  │ 宽屏侧栏四分区：        │  │ Kotlin JVM 17 轻量服务端  │
│ 想法 / 待办 / 习惯 / 记事│  │ 想法/待办/习惯/记事清单 │  │ SQLite (WAL) 多租户分区   │
│ AlarmManager 锁屏强提醒  │  │ 托盘常驻 + 置顶强提醒窗 │  │ 邮箱密码鉴权 + 设备配对   │
│ MediaRecorder 语音与视频 │  │ 全局热键 + 原生录音回放 │  │ server_seq 单调增量游标   │
│ SAF 备份导出导入         │  │ MSI 品牌安装包          │  │ SHA-256 内容寻址媒体仓    │
└──────────────────────────┘  └─────────────────────────┘  └───────────────────────────┘
```

**架构铁律（延续并强化）**：
1. **单机零依赖可用**：不配置服务器、不登录账号时，所有四域功能、强提醒、自动滚动备份与手动 ZIP 导入导出 100% 离线可用，绝不弹窗打扰。
2. **同步「事实」，不同步「派生状态」**：服务端只同步业务实体与打卡记录；闹钟句柄、系统通知、托盘状态、统计缓存均由各端在落库后本地计算与重排。
3. **离线构建友好**：客户端 HTTP 与服务端优先复用 JDK 17 标准库（`HttpURLConnection` / `jdk.httpserver`）与已入 `.gradle-user` 缓存的 `kotlinx-serialization-json`、`sqlite-jdbc`，在纯 `--offline` 环境下即可直接编译、单测与打包 Docker 镜像。

---

## 三、数据库模型演进与平滑迁移（SQLDelight Schema v9 · `1.sqm`–`8.sqm`）

### 3.1 核心表结构（Schema v9 · 12 张同步事实表 + 内部表 `app_meta`）

`SchemaMigrations.CURRENT_VERSION = 9L`，历史迁移脚本 `1.sqm`–`8.sqm` 保持不变（`4.sqm` 四域基座、`5.sqm` 项目表、`6.sqm` 多级子任务 `subs.parent_id`、`7.sqm` 状态看板/关联记事/模板、`8.sqm` 内部表 `app_meta` 保存旧版误删/解绑保护 UUID，不参与同步）。参与同步的事实表共 **12 张**：`projects`、`lists`、`ideas`、`tasks`、`reminders`、`subs`、`habits`、`habit_logs`、`notes`、`attachments`、`project_notes`、`project_templates`。

所有同步事实表统一具备同步三元组：`uuid TEXT NOT NULL`（跨端唯一身份）、`updated_at INTEGER NOT NULL`（客户端修改毫秒时间戳，用于 LWW 裁决）、`deleted INTEGER NOT NULL DEFAULT 0`（0=在册，>0=软删毫秒墓碑）。

1. **`ideas`（独立想法表）**
   - 列：`_id`, `content`, `created`, `deleted`, `uuid`, `updated_at`
   - 解决旧版 `tasks(due=null)` 与 `notes(list_id=null)` 双表拼凑的历史包袱；附件通过 `attachments.idea` 直接挂载。
2. **`projects`（项目表，v6 新增、v7 扩展 `default_view`）**
   - 列：`_id`, `title`, `description`, `color`, `icon`, `target_date`（可空目标日 `YYYYMMDD`）, `status`（`0=进行中, 1=已完成, 2=已归档`）, `pin`, `sort`, `created`, `deleted`, `uuid`, `updated_at`, `default_view`（`TEXT NOT NULL DEFAULT 'list'`，取值为 `list` / `kanban` / `calendar` / `priority` / `graph`）
   - 待办域内的一级显式结构化视图（不新增第五顶层域）：项目 → 主任务（`tasks.project_id`）→ 多级子任务（`subs.parent_id`）。空项目合法存在；项目按「置顶 → sort 升序 → created 倒序」排序，支持手动拖拽排序。
3. **`tasks`（固定日期待办表 + 项目主任务，v7 扩展状态看板列）**
   - 列：`_id`, `title`, `note`, `due`（普通待办业务层强制非空；`project_id != null` 的项目主任务允许 `due = NULL` 待排期）, `"end"`, `priority`, `done`, `completed`, `created`, `project_id`（v6 新增，指向 `projects._id`）, `sort`（v6 新增，项目内排序）, `deleted`, `uuid`, `updated_at`, `exec_status`（v7 新增，`0=待处理 / 1=进行中 / 2=等待反馈 / 3=已完成`，与 `done` 严格联动）, `follow_up_date`（v7 新增，等待反馈的下次跟进日期，可空，仅展示于看板/详情，绝不改排期与提醒；旧列 `series/slot/list_id/private/remind` 物理保留以兼容旧备份读取，新业务不再写入）。
   - 待排期主任务（`due = NULL && done = 0`）只出现在项目视图，不进入「今天 / 最近 7 天 / 计划 / 日历」，也不触发提醒；排期后由 `TaskTime` 与 `TaskReschedule` 事务规则并入日程并保留/同步提醒。`exec_status` 归一化规则：`done != 0` 强制 `3`；未完成仅允许 `0/1/2`，非法值回落 `0`。
   - 配套子表：`reminders`（补 `deleted` 墓碑列）、`subs`（多级子任务，含 `parent_id`、`priority`、`sort`、`deleted` 墓碑列）。
4. **`habits`（习惯定义表）**
   - 列：
     - `_id`, `title`, `description`, `icon`, `color`
     - `period_tag`（`0=任意时段, 1=晨间, 2=午间, 3=晚间`）
     - `freq_type`（`1=每天 DAILY, 2=每周指定星期 WEEKLY_DAYS, 3=每周定额次数 WEEKLY_QUOTA`）
     - `freq_value`（`WEEKLY_DAYS` 时为周一位掩码 `bit0..bit6`，如工作日=`31`；`WEEKLY_QUOTA` 时为每周目标天数 `1..7`）
     - `target_count`（单日目标次数，默认 `1`；`>1` 为计次型习惯如「喝水 8 杯」）
     - `unit`（计次单位，默认 `'次'`，可填 `'杯'/'页'/'分钟'`）
     - `remind_time`（可空，存本地一天内分钟偏移 `hour * 60 + minute`，仅在应执行且当日未达标时触发）
     - `start_date`（`YYYYMMDD` 整数，起算日期）、`archived`（`0=进行中, 1=已归档暂停`）、`sort`
     - `created`, `deleted`, `uuid`, `updated_at`
5. **`habit_logs`（习惯打卡记录表）**
   - 列：`_id`, `habit`（本地外键）, `habit_uuid`（同步自然外键）, `log_date`（本地自然日 `YYYYMMDD`，跨时区不漂移）, `count`（当日已完成次数）, `memo`（打卡短评）, `created`, `deleted`, `uuid`, `updated_at`
   - 唯一索引：`UNIQUE(habit, log_date)`——同一习惯同一自然日仅一条聚合行，天然幂等。
6. **`project_notes`（v7 新增 · 项目-记事双向关联表）**
   - 列：`_id`, `project_id`（指向 `projects._id`）, `note_id`（指向 `notes._id`）, `created`, `deleted`, `uuid`, `updated_at`
   - 索引：`sync_uuid_project_notes(uuid) WHERE uuid IS NOT NULL`、`UNIQUE project_notes_pair(project_id, note_id)`、`project_notes_project(project_id)`、`project_notes_note(note_id)`
   - 策略：关联幂等（同项目同记事再次关联复活原行）；项目/记事软删不删除对方与附件，仅联动软删关联行；删除项目或记事时同步软删关联关系并在回收站恢复时按墓碑时间戳恢复。
7. **`project_templates`（v7 新增 · 自定义项目模板表）**
   - 列：`_id`, `title`, `description`, `color`, `icon`, `payload_json`（`TEXT NOT NULL DEFAULT '{}'`，序列化模板视图/目标日相对偏移/主任务与多级子任务/相对排期 `dayOffset`/提醒偏移，不含 `_id`、UUID、完成态或已删记录）, `created`, `deleted`, `uuid`, `updated_at`
   - 索引：`sync_uuid_project_templates(uuid) WHERE uuid IS NOT NULL`；内置 6 套模板（软件开发、客户交付、学习计划、家庭装修、旅行准备、空白项目）由 `ProjectTemplates.BUILT_IN` 常量提供，不落库。
8. **`lists` / `notes` / `attachments`（记事域增强）**
   - `attachments` 扩展列：`idea INTEGER`（支持想法挂语音/图片，`note` 改为可空）、`sha256 TEXT NOT NULL DEFAULT ''`（文件内容寻址指纹）、`deleted INTEGER NOT NULL DEFAULT 0`（软删墓碑）。

### 3.2 存量数据零丢失自动迁移规则

升级至新 Schema（以及导入旧版 v0.1/v0.2 备份 ZIP）时，在单事务内自动执行以下数据归位：
1. **无日期待办 → 想法**：`tasks` 中 `due IS NULL AND done = 0 AND deleted = 0 AND project_id IS NULL` 的条目（连同其子任务拼入正文）自动迁入 `ideas` 表，原行标记软删或清理；**项目内待排期主任务（`project_id != null`）绝不迁入想法**，保持原样。自 Schema v5 起（并在 v8/v9 中沿用），已升级库重复启动时对「无日期无项目但带未删子任务」的历史待办启用保护（`preserveUndatedTasksWithSubs`），不再硬删迁入想法。
2. **未归类闪念记事 → 想法**：`notes` 中 `list_id IS NULL AND deleted = 0` 的条目迁入 `ideas` 表，其关联的 `attachments` 自动改挂 `idea = new_idea_id`（语音速记与贴图无缝保留）。
3. **重复规则 `series` → 习惯**：
   - 将在册 `series(deleted = 0)` 自动转换为对应频率的 `habits`（每天→`DAILY`；每周→按 `start` 所在星期转为 `WEEKLY_DAYS`；每月→转为习惯或保留说明，默认提醒时间取 `start` 的本地时分）；
   - 清理 `tasks` 中尚未发生且未完成的预展开实例（`series IS NOT NULL AND done = 0`），**保留所有已完成的历史实例（`done = 1`）**并将其实例的 `series/slot` 置空转为普通历史已完成记录，历史成就绝不丢失。
4. **桌面端驱动版本号统一**：修复 `JdbcSqliteDriver` 此前未写入 `PRAGMA user_version` 的历史遗留，升级后双端统一通过 `user_version` 管理迁移幂等。
5. **v8/v9 迁移与读时兼容**：`openAndMigrate` 幂等处理 `user_version = 0`（区分新建库与历史未打版本号桌面库）、`1..8 -> 9`，拒绝 `user_version > 9`；升级旧库前先用 `VACUUM INTO` 生成一致性快照并校验，失败即阻止迁移；每次打开归一 `tasks.end = 0` 为 `NULL` 并修复 `done <-> exec_status` 不一致行；12 张同步事实表缺失 UUID 自动回填。启动**不再执行**破坏性 `cleanupLegacyProjects`，旧版「有子任务即项目」的待办仅通过 `ProjectActions.previewLegacyTasksToProjects` / `convertLegacyTasksToProjects` 手动预览转换。

---

## 四、习惯统计与提醒规则（`HabitMath`）

1. **今日应打卡判定**：
   - `DAILY`：每天均需打卡；
   - `WEEKLY_DAYS`：当天星期命中 `freq_value` 位掩码即需打卡；
   - `WEEKLY_QUOTA`：本周已完成达标天数 `< freq_value` 时展示在「今日待打卡」，本周一旦提前修满（如周四已完成满 3 次），周五~周日归入「本周已达标」折叠区（仍允许超额加练打卡）。
2. **连续坚持（Streak）口径**：
   - `DAILY` / `WEEKLY_DAYS`：按**计划执行日**倒推连续达标次数（`WEEKLY_DAYS` 的非计划休息日自动跳过、不断签；若今天尚未结束且未打卡，Streak 继承截至上一个计划日的连续数，不提前清零）。
   - `WEEKLY_QUOTA`：按自然周统计连续达标周数（或累计达标总天数双指标展示）。
3. **智能提醒（不打扰原则）**：
   - 区别于待办的死板闹钟，习惯提醒触发前实时查库：若 `todayLog.count >= habit.target_count` 或 `habit.archived == 1`，静默跳过本次提醒并重排下一有效日。

---

## 五、离线备份与自托管账号同步架构

### 5.1 离线备份（Backup v19 与兼容）

- ZIP 结构保持 `data.json + media/`（`app = "yiqi"`, `format = 1`, **`Backup.SCHEMA = 19`**，含 `db_schema = 9` 与可选 `protection` 保护 UUID）：v15 新增 `projects` 与 `tasks.project_id/sort`，v16 为 `subs` 补齐 `parent_id/priority`（多级子任务与优先级），v17 新增 `projects.default_view`、`tasks.exec_status/follow_up_date`、`project_notes` 与 `project_templates`，v18/v19 增加旧版误删/解绑保护与内部元数据。
- `Backup.TABLES` 覆盖 `lists`、`ideas`、`habits`、`habit_logs`、`series`、`projects`、`tasks`、`reminders`、`subs`、`tags`、`notes`、`attachments`、`project_notes`、`project_templates`；导出时包含全部未永久物理清除的媒体文件。
- **向下兼容承诺**：`Backup.importFrom` 支持导入旧版 `schema = 13`–`18` 的 ZIP/JSON 备份——缺 `projects.default_view` / `tasks.exec_status` / `follow_up_date` / `project_notes` / `project_templates` 时安全落默认值，并强制修复 `done <-> exec_status` 一致性；`schema <= 13` 导入后自动运行 `DataMigrator.migrate` 完成四域数据归位，其余旧版本运行 `backfillUuidsInTx` 补齐 UUID 与缺失指纹。
- **整包加密**：手动导出可选口令（PBKDF2-HMAC-SHA256 + AES-256-GCM，覆盖 `data.json` 与全部媒体），导入自动识别加密包并提示密码；密码错误或篡改不破坏目标库；每日滚动自动备份保持明文并参与滚动清理（默认保留最近 7 份），回收站软删超过 30 天自动清理。

### 5.2 账号与认证体系（`:server` 模块）

- **账号注册与登录**：`邮箱 + 密码`（服务端使用 PBKDF2-HMAC-SHA256 + 随机盐哈希存储，自托管免配外部第三方服务即可开箱即用；预留可选 SMTP 验证码重置密码接口）。
- **多设备会话管理**：登录签发短效 `access_token`（HMAC-SHA256 签名）+ 按设备绑定的长效 `refresh_token`（记录 `device_id`、`device_name` 如 `Windows 11 Desktop` / `Pixel 9`、最近同步时间），支持在设置页查看在线设备并远程注销单台设备。
- **服务端数据隔离**：服务端 SQLite 表全部以 `(account_id, uuid)` 为联合主键，严格隔离多账号数据。

### 5.3 增量同步协议（协议 v2 · `server_seq` 游标 + LWW 裁决）

为避免客户端本地时钟偏差导致按时间戳增量拉取漏数据，采用**「服务端单调序号拉取 + 客户端时间戳裁决」**双时钟机制：

1. **协议 v2 与混用保护**：客户端 Push 报文携带 `protocol_version = 2`（`SyncEngine.SYNC_PROTOCOL_VERSION`）。服务端 `SyncService` 识别 `protocol_version < 2` 且 `device_id` 以 `windows-` 开头或 `device_name` 含 `windows` 的旧版 Windows 客户端：拒绝其 `projects` 删除墓碑（`deleted > 0` 且服务端原行为存活）与 `tasks.project_uuid = null` 解绑请求并返回云端存活行，同时放行其保留原 `project_uuid` 的普通任务字段编辑；新版协议与 Android 客户端显式删除项目/解绑任务正常生效。
2. **传输外键 UUID 化**：同步报文绝不传输本地自增 `_id`；`habit_logs` 传 `habit_uuid`，`notes` 传 `list_uuid`，`reminders`/`subs` 传 `task_uuid`，`subs.parent` 传 `parent_uuid`，`attachments` 传 `note_uuid` / `idea_uuid`，`tasks` 传 `project_uuid`，`project_notes` 传 `project_uuid` / `note_uuid`；`projects` 等父表优先落库，父行未到达时任务、子任务、提醒、关联记事等挂起为 DEFERRED，待父行到达后自动重放落库。各端落库时映射为本地 `_id`。
3. **同步流程（单次事务闭环）**：
   - **Step 1 · Pull**：`GET /api/v1/sync/pull?since_seq={last_pulled_seq}&limit=500`，按 `server_seq` 升序拉取云端变更集（12 张同步事实表），客户端逐行执行 LWW 合并（远端 `updated_at > local.updated_at` 时覆盖本地），更新 `last_pulled_seq`。
   - **Step 2 · Push**：收集本地 `dirty = 1`（或 `updated_at > last_pushed_at`）的变更行，批量 `POST /api/v1/sync/push`；服务端对每行比较 `incoming.updated_at >= stored.updated_at`，胜出者写入并分配新 `server_seq`，返回最新游标与被服务端拒绝（远端更新）的行供客户端对齐；`project_notes` 按 `(project_id, note_id)` 业务唯一键与 UUID 做确定性收敛。
   - **Step 3 · 首次登录安全合并**：若未同步过的设备已有本地离线数据，首次登录前**强制自动生成一份本地 `pre-sync-*.zip` 备份**，随后将本地全量存量标记为待推送与云端双向合并（绝不清空本地库）。
   - **Step 4 · 本地副作用刷新**：Pull 有变更落库后，自动重排本机闹钟/提醒巡检并刷新 UI `dataVersion`。

### 5.4 冲突处理矩阵

| 冲突场景 | 裁决规则 |
|---|---|
| 两端修改同一条记录（想法/待办/习惯/记事/清单） | 行级 LWW：`updated_at` 较大者胜出；相同时间戳以字典序较大 `uuid`/服务端既有值稳定裁决 |
| 一端删除（软删墓碑 `deleted > 0`），一端编辑 | 同样比较 `updated_at`：删除更晚则软删胜出；重编辑更晚则复活并保留新内容 |
| 两端在同一天对同一习惯打卡 | 以 `(habit_uuid, log_date)` 为业务唯一键合并；比较 `updated_at` LWW（离线并发同秒内取 `MAX(count)` 防止漏计次） |
| 记事所属清单在另一端已被软删 | 记事保留，所属清单回落至固定 `UNFILED_LIST_UUID`（「未分类」） |

### 5.5 媒体附件同步（图片 / 视频 / 录音）

1. **内容寻址去重**：附件写入本地 `media/` 时计算 `SHA-256` 存入 `attachments.sha256`。
2. **异步非阻塞上下行**：
   - 文本与结构化元数据先行毫秒级同步，卡片立即可见；
   - **上传**：客户端调 `POST /api/v1/media/exists` 批量查询缺失的 `sha256`，仅对服务端未持有的文件执行 `PUT /api/v1/media/{sha256}` 流式上传（校验字节长度与哈希一致后原子落盘）；
   - **下载**：拉取到含未知本地文件的 `attachments` 行后，后台队列调用 `GET /api/v1/media/{sha256}` 下载至本地临时文件，校验 `SHA-256` 通过后移入 `media/`，UI 自动刷新缩略图/波形。

---

## 六、分阶段实施路线

### 已完成基线（v0.1 ~ v0.2）
- [x] **阶段 A · 技术验证**：KMP + Compose Desktop 中文 IME + `QuickAdd` 25 用例 JVM 单测（`docs/phase-a.md`）。
- [x] **阶段 B · 共享核心**：SQLDelight 初版 Schema、`Recurrence`、`Reminds`、`Backup` ZIP 往返测试（`docs/phase-b.md`）。
- [x] **阶段 C · Android 端 v0.2**：柔彩 UI、「小栖」矢量角色、粒子消散动效、`AlarmManager` 锁屏强提醒、记事图片/视频/录音（`docs/phase-c.md`）。
- [x] **阶段 D · Windows 端 v0.2**：宽屏布局、单实例托盘常驻、置顶强提醒窗、全局热键速记浮条、品牌化中文 MSI 安装包（`docs/phase-d.md`）。

### 新定位演进阶段（v0.3 → v1.0）

> **v1.0 状态（2026-11）**：阶段 E/F/G/H 均已实现并跑通离线验证——`:shared:jvmTest`（含 SyncEngine × 真实 `:server` 集成）、`:server:test`、`e2e` 分层验收（共享核心 / 服务端 HTTP / 打包产物）全部通过；已产出签名 `yiqi-1.0.apk` 与品牌化 `yiqi-1.0.msi`。本机未安装 Docker，容器镜像构建未实测，但 `Dockerfile` / `docker-compose.yml` 已通过产物契约检查，服务端本地发行包可直接运行。

1. **阶段 E · 四域数据基座与共享核心（`shared` 模块）** ✅
   - 编写 SQLDelight `4.sqm` 迁移脚本与 `ideas.sq` / `habits.sq` / `habit_logs.sq`，补齐全部子表墓碑、`sha256` 与 `JdbcSqliteDriver` `user_version` 机制；
   - 实现存量数据自动归位迁移器（无日期待办+未分类闪念→`ideas`，`series`→`habits`）并配完整迁移单测；
   - 实现 `HabitMath`（三种频率判定、计次/单次打卡、连续 Streak、月历/热力图矩阵）与新版 `IdeaActions`（想法三向转化）、升级 `Backup` v14（含旧备份自动转换），全量 `:shared:jvmTest --offline` 跑绿。

2. **阶段 F · 双端四域界面重构与多媒体对齐（`androidApp` + `desktopApp`）** ✅
   - **导航升级**：Android 底部悬浮胶囊升为 4 Tab（想法/待办/习惯/记事）；Windows 左侧栏升为四域分区；全局搜索（`Ctrl+K`）覆盖四域；回收站支持四域分类恢复与清理；
   - **想法域**：切换至独立 `ideas` 表，提供「转待办 / 转习惯 / 归入记事」清晰流转入口；
   - **待办域**：强制固定日期（默认今天），移除重复规则 UI，新增「退回想法」操作；
   - **习惯域**：今日打卡主页（按早/中/晚分组、单次勾选与 `+1` 计次圆环进度）、习惯编辑器、习惯详情统计页（连续天数卡片 + 月度打卡日历 + 年度热力图）、未达标智能提醒接入两端闹钟/巡检器；
   - **记事域**：收敛聚焦图片/视频/录音三类媒体，Windows 端补齐原生麦克风录音与应用内音频波形播放器，实现双端录音格式互通直播。

3. **阶段 G · 自建轻量同步服务端（新增 `:server` 模块）** ✅
   - 建立 `:server` Gradle 模块（`io.github.wufei.yiqi.server`，纯离线可编译运行）；
   - 实现服务端 SQLite 存储（账号表、设备令牌表、9 张同步实体表 + 全局 `server_seq` 序列、媒体元数据表）；
   - 实现 REST API：`/api/v1/auth/*`（注册/登录/刷新/设备列表/踢下线）、`/api/v1/sync/pull` & `/api/v1/sync/push`、`/api/v1/media/*`（秒传检查/流式上传/流式下载）；
   - 编写服务端集成测试（多设备并发 Push/Pull、时钟偏移漏拉防护、LWW 冲突裁决、媒体哈希校验）与一键部署 `Dockerfile` / `docker-compose.yml`。

4. **阶段 H · 双端账号与云同步闭环（`shared` + `androidApp` + `desktopApp`）** ✅
   - 在 `shared` 实现 `SyncEngine`（服务器地址可配置、首次同步自动本地备份兜底、前后台触发与定时自动同步、媒体异步传输队列、离线队列重试）；
   - Android 与 Windows 设置页新增「账号与数据同步」专区（服务器配置、注册/登录、同步状态与最近同步时间、立即同步、设备管理、退出登录保留本地数据）；
   - 双端 + 服务端联调实测（想法秒记同步、待办排期提醒联动、习惯跨端打卡幂等、记事图片/视频/录音双向秒传回放），打包发布 `yiqi-1.0.apk` 与 `yiqi-1.0.msi`。

5. **阶段 I · 项目（项目 → 主任务 → 子任务）三层结构（`shared` + `server` + 双端）** ✅（2026-12）
   - **共享层**：SQLDelight Schema v6（`5.sqm`：新增 `projects` 表、`tasks.project_id/sort` 列与 `tasks_project` 索引），`ProjectMath`（加权进度：完成计满权、未完成按子任务比例、总进度 = sum/totalTasks）与 `ProjectActions`（项目 CRUD、主/子任务事务、排期联动提醒、删除双策略与同墓碑联动恢复）进 `shared`；`DataMigrator` 排除项目主任务，待排期主任务绝不迁入想法；
   - **备份与同步**：Backup v15（`projects` 表 + `tasks.project_id/sort`，旧 `schema <= 14` 备份向下兼容）；SyncEngine 与 `:server` 全量支持 `projects`（`TABLE_PRIORITY` 父表优先、`tasks.project_uuid` 解析不到时 DEFERRED 挂起重放）；服务端对存量 `yiqi-server.db` 用 `PRAGMA table_info` 幂等补列；
   - **双端 UI**：Windows 侧栏「待办」分区新增项目入口与活跃项目快捷列表（右键管理），`ProjectsPane` 提供总览双列卡片与单项目三层树形大纲（快添条、快捷排期菜单、子任务行内编辑、子任务全勾选一键完成主任务提示）；Android 抽屉同名入口 + `ProjectsScreen`（总览/详情/编辑 BottomSheet）；已排期主任务在「今天 / 最近 7 天 / 计划 / 日历」显示可点击彩色项目胶囊，编辑器支持「所属项目」与「暂不排期」；回收站与全局搜索接入项目。

### v1.1 发布收口（2026-12-10）
- [x] `:shared:jvmTest`、`:server:test` 全绿；`e2e -Mode artifacts -Tier all` 产物验收 12/12 通过。
- [x] 产出签名 `yiqi-1.1.apk`（versionCode 11）、品牌化 `yiqi-1.1.msi` 与 `yiqi-1.1.0-portable-win-x64.zip`，均附 SHA-256。
- [x] `e2e/artifacts-e2e.ps1` 版本号改为从 `gradle.properties` 推导，不再写死 1.0，后续版本可直接复用。

### v1.0 验收与发布收口（2026-11-27）
- [x] `:shared:jvmTest`、`:server:test`、`:desktopApp:test` 全绿；`e2e -Mode all` 服务端 12/12、产物 12/12。
- [x] Android 浅色 / 深色 / 蓝橙绿三档强调色巡检，P0/P1 清单逐项打勾（记录见 `docs/android-ui-ux-polish.md`）。
- [x] Windows 1440×900 四域布局、想法秒记、待办内联添加、记事分栏核验（记录见 `docs/desktop-ui-ux-polish.md`）。
- [x] 修复桌面端内联快速添加 `end = 0` 导致任务不进分组、显示「–08:00」的问题；补齐数据库打开、备份导入、同步收发的归一与回归用例。
- [x] 重新产出签名 `yiqi-1.0.apk` 与品牌化 `yiqi-1.0.msi`。
- [ ] Docker 镜像构建与 `docker compose up` 实测（本机未安装 Docker，仅完成产物契约检查）。

### v1.2 发布收口（2026-12-11）
- [x] 同步可靠性：冲突覆盖可观测、设备远程注销自动清会话、失败退避与失败状态持久化。
- [x] 备份加密：可选密码 PBKDF2-HMAC-SHA256 + AES-256-GCM 整包加密，双端导入密码流程。
- [x] 桌面端：已有待办编辑与习惯详情改右栏抽屉，托盘菜单补齐「查看今日待办 / 立即同步」。
- [x] 产出签名 `yiqi-1.2.apk`（versionCode 12）、`yiqi-1.2.msi` 与 `yiqi-1.2.0-portable-win-x64.zip`。

> **下一步候选（v1.3）**：Android 后台定时同步（WorkManager）、Android 接收系统分享入想法、Docker 镜像与 `docker compose up` 实测、3D 桌宠 MToon 材质与弹簧骨碰撞体（见 `docs/pet3d.md`）、桌面透明便签组件与自绘标题栏。

---

## 七、Windows 端全面优化演进（Phase 1–6）

Windows 桌面端围绕数据安全、多项目模型、自适应 UI、执行效率与性能完成 Phase 1–6 六轮迭代，当前主线已完成（`231ba151102ea9e347d1e7547bad1c67bea3c098`）：

| 阶段 | 主题 | 完成状态与主要产出 |
|---|---|---|
| Phase 1 | 项目安全与时间口径 | ✅ 移除破坏性 `cleanupLegacyProjects`；保护带子任务的无日期待办；`TaskTime` 统一时间状态与 DST 安全；`TaskReschedule` 单事务改期；`Reminds.replace` 幂等与单 JOIN 巡检；小窗口挤压保护与覆盖式抽屉雏形；服务端协议 v2 混用保护 |
| Phase 2 | 显式多项目模型 | ✅ 项目读自 `projects` 表、空项目/置顶/排序/三态流转；待规划主任务严格隔离；多级子任务与主任务进度分离；旧版「有子任务待办」手动预览转换；项目-记事关联与模板基础模型 |
| Phase 3 | 响应式界面与色彩系统 | ✅ 最小 `840 × 580`、四档自适应断点与 `520dp` 内容保护；6dp 拖拽调宽与「恢复默认布局」；`DesignTokens` 与 `WCAG 2.1` 自动对比度引擎；双密度待办列表与 9 段式详情抽屉；全局搜索防抖与稳定 key |
| Phase 4 | 今日待办与执行效率 | ✅ 今日重点（最多 3 项按日过期）、5 分区与三分组；未来 7 天 7 日分组与跨日拖拽改期；14 项行菜单、批量多选与 30 步撤销；组合筛选栏；`QuickAdd.parseRich` 与 `#` 项目联想 |
| Phase 5 | 项目五大视图与增强能力 | ✅ Schema v9 / Backup v19 / 12 张同步表；列表/状态看板/日历/优先级/4 层连接图为项目默认视图；等待反馈跟进日期；6 套内置模板与自定义模板；项目-记事双向关联；连接图视口裁剪与聚焦高亮 |
| Phase 6 | 性能优化与兼容回归 | ✅ 消除 N+1、`DesktopDataCache` 快照与后台 `preload`；全迭代深树与 O(N) 环检测；500 层深树零栈溢出；`Phase6PerformanceTest` 与 `Phase6DataCompatTest` 基线；全量 515/515 测试通过（`desktopApp` 136 / `shared` 363 / `server` 16） |

### 文档索引

- [Windows 端多项目管理指南](windows-project-management.md)：四域边界、项目生命周期、待规划隔离、五大视图、模板、项目-记事关联与删除/归档规则。
- [Windows 端 UI 设计与交互规范（Phase 3–6）](windows-ui-guidelines.md)：窗口断点、拖拽布局、设计令牌、WCAG 色彩、快捷键、性能基线与已知限制。
- [Windows 端数据迁移与跨端兼容性指南](windows-migration.md)：Schema v4/v6/v7/v8/v11 → v9、`cleanupLegacyProjects` 移除、Backup v13–v19、协议 v2 混用保护与双端并发收敛。
- [Windows 桌面端 UI 与交互设计规范（历史基线）](desktop-ui-ux-polish.md)：v1.0 / v1.2 视觉与验收记录。
