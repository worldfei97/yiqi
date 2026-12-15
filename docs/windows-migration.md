# Windows 端数据迁移与跨端兼容性指南

> **适用版本**：数据库 Schema v8（`SchemaMigrations.CURRENT_VERSION = 8L`）、离线备份 `Backup.SCHEMA = 17`、自托管同步协议 v2（`protocol_version = 2`）。
> **配套文档**：[Windows 端多项目管理指南](windows-project-management.md)、[Windows 端 UI 设计与交互规范（Phase 3–6）](windows-ui-guidelines.md)、[产品与架构演进路线图](roadmap.md)。

---

## 一、数据库 Schema 升级（v4 / v6 / v7 / v11 → v8）

### 1.1 版本矩阵与升级入口

`SchemaMigrations.openAndMigrate(driver, nowMillis, runDataMigration = true)` 是双端与桌面旧库统一入口，升级路径完全幂等：

| 来源形态 | 判定方式 | 升级行为 |
|---|---|---|
| 全新建库 | `user_version == 0` 且不存在 `tasks` 表 | 直接 `Schema.create` 建出 v8 全表与索引，写入 `PRAGMA user_version = 8` |
| 桌面 v4 / v6 / v7 旧库 | `0 < user_version < 8` | 走 `YiqiDatabase.Schema.migrate(driver, userVersion, 8)`，随后写入 `user_version = 8` |
| 历史未打版本号桌面库（`user_version = 0` 且已有 `tasks`） | 逐列/逐表探测结构 | 按缺失项幂等补齐：无 `uuid` 先 `LegacyMigrations.apply`，再依次检测并执行 `1→2`（`notes.body_format`）、`2→3`（`notes.pin`）、`3→4`（`series.subs_json`）、`4→5`（`ideas`）、`5→6`（`projects`）、`6→7`（`subs.parent_id`），最后 `ensureV8Schema` 补齐 v8 新增列/表/索引并写版本 8 |
| 旧版 Android v11 库（无 `uuid`/软删/项目列，`user_version = 0`） | 同上，逐项探测 | 不假设列存在，按 `sqlite_master` / `PRAGMA table_info` 逐列补齐，保留既有任务/记事/子任务等数据并可继续新建项目、多级子任务、提醒 |
| `user_version == 8` | 已是当前版本 | 仅执行打开后的数据归一与 UUID 回填检查 |
| `user_version > 8` | 来自更新版本 | 抛出 `IllegalStateException` 拒绝降级打开，防止损坏更高版本数据 |

### 1.2 v7 → v8 增量内容（`7.sqm`）

- `projects` 新增 `default_view TEXT NOT NULL DEFAULT 'list'`。
- `tasks` 新增 `exec_status INTEGER NOT NULL DEFAULT 0`，并将 `done <> 0` 的历史行回填为 `3`（已完成）；新增 `follow_up_date INTEGER`。
- 新建 `project_notes`（含 `sync_uuid_project_notes` 唯一索引、`project_notes_pair` 唯一索引、`project_notes_project` / `project_notes_note` 索引）。
- 新建 `project_templates`（含 `sync_uuid_project_templates` 唯一索引）。
- 历史迁移脚本 `1.sqm`–`6.sqm` 保持原样，**不修改、不重排**；旧桌面库由 `ensureV8Schema` 以「先探测再 `ALTER TABLE` / `CREATE TABLE`」方式幂等补齐同样结构，避免重复执行报错。

### 1.3 打开时数据归一与多重启幂等

每次 `openAndMigrate` 在加锁/单事务语义下执行：

1. `normalizeTaskEnds`：将历史桌面内联快速添加遗留的 `tasks.end = 0` 归一为 `NULL`，避免被当成 `1970-01-01 08:00` 参与提醒/同步。
2. `normalizeTaskExecStatuses`：修正 `done` 与 `exec_status` 不一致行（`done != 0` 强制 `3`；`done = 0` 且 `exec_status = 3` 回落 `0`），且不触碰正常行的 `updated_at`。
3. `DataMigrator.migrate` 或 `backfillUuids`：
   - `preserveUndatedTasksWithSubs` 在 `user_version >= 5` 或「历史未打版本号但此前已有 `projects` 表」时为 `true`：**带至少一条未删子任务的无日期无项目待办不再硬删迁入想法**，防止老桌面/旧版本解绑后的多级子任务树在重复启动时丢失；
   - 项目主任务（`project_id != null`）无论是否有日期都不迁入想法；
   - 仅为空 UUID 的 12 张同步事实表行补齐 UUID v4 与初始 `updated_at`，并回填 `habit_logs.habit_uuid`。
4. `Phase6DataCompatTest` 覆盖：v4 / v6 / v7 与 v11 旧库升级后表、列、索引、数据、UUID 与新写入能力完整；同一文件库连续重启 5 次（首次 + 4 次重开）后项目/任务/子任务/提醒/记事/关联/模板及 UUID 签名完全一致，`default_view`、提醒分钟集合原样保持。

---

## 二、为何彻底移除 `cleanupLegacyProjects`

早期 Windows 端为清理历史「隐式项目」数据，曾在启动时执行 `cleanupLegacyProjects`：把项目软删、将任务 `project_uuid` 置空并同步墓碑。该逻辑在显式多项目模型下具有破坏性：

- 用户通过正式「新建项目」创建的项目与关联任务在启动时被误删/解绑；
- 破坏性墓碑通过同步传播到其他已升级客户端，造成跨端项目丢失；
- 与回收站和 LWW「删除更晚胜出」规则叠加后难以恢复。

Phase 1 安全修复（提交 `5a6c16e`「stop legacy project cleanup and guard mixed-client sync」）后：

- 启动路径**不再执行任何自动清理项目/解绑任务的逻辑**；
- 项目只能由用户显式删除（删除双模式）或归档；
- `DataMigrator` 增加带未删子任务保护，旧版无日期待办仅通过手动入口转换（见第四节）；
- 服务端增加协议 v2 混用保护，阻止仍未升级的旧版 Windows 客户端把项目墓碑和任务解绑写入云端（见第五节）。

---

## 三、恢复被旧逻辑误删的项目并重新挂接任务

如果历史版本曾误删项目或解绑任务，升级至当前版本后按以下路径人工恢复（全部为本地操作，不修改任何隐藏文件）：

1. **先升级并停止旧客户端**：所有 Windows 机器升级到携带协议 v2 的新版客户端；旧客户端即使仍在线，其项目删除/任务解绑推送也会被服务端拒绝，避免再次覆盖恢复结果。
2. **从回收站恢复项目**：进入侧栏「回收站」→ 项目分类 → 找到被软删的项目 → 点击「恢复」。`ProjectActions.restoreProject` 会将项目 `deleted` 置 0 并恢复对应 `project_notes` 关联行；关联记事与多媒体附件从未被删除，恢复后原样可见。
3. **重新挂接未丢失任务**：
   - 旧逻辑通常只将任务 `project_id` 置空而保留任务、子任务与提醒；在「待办」视图用搜索/筛选找到这些任务，使用 `Shift` / `Ctrl` 多选 → 行菜单「移至项目…」或项目页批量移动入口 → 选择恢复后的项目（`ProjectActions.moveTasksToProject` 单事务重挂并分配 `sort`，支持撤销）；
   - 若任务本身也进入回收站，先在回收站恢复任务（`restore` 保留子任务、提醒与附件）；若项目为模式 B「同墓碑软删」，恢复项目时可选择联动恢复同墓碑主任务并保持 `project_id`；
   - 待规划未完成任务移出/移入时若尚未设置日期，请先通过项目日历待规划栏或任务编辑器补齐日期（移出项目时无日期任务会被跳过并提示）。
4. **恢复旧版无项目待办**：如果任务没有日期、没有项目但带有子任务，当前版本启动不会硬删它们；可在「项目」总览页点击「旧版待办转项目 (N)」手动预览并转换（见下一节）。
5. **校验**：确认项目视图中的主任务/子任务层级、提醒偏移、关联记事与附件完整；正常同步后其他端会通过 LWW 拉取恢复后的存活项目与重挂任务。

---

## 四、旧版「有子任务但无项目」待办手动转项目

旧版曾约定「添加子任务的待办自动视为项目」，导致大量带子任务待办没有正式 `projects` 记录。当前机制：

1. **候选发现**：`ExplicitProjectModel.findLegacySubtaskTasks(allTasks, allSubs, aliveProjectIds)` 找出「有子任务且无存活项目归属」的未删待办；项目页右上显示「旧版待办转项目 (N)」。
2. **只读预览**：`ProjectActions.previewLegacyTasksToProjects(db, taskIds)` 返回每条的标题、是否已在项目、子任务总数与已完成数、是否有提醒、任务是否已完成；对话框展示并可全选/逐条勾选。
3. **单事务转换**：`ProjectActions.convertLegacyTasksToProjects(db, selectedIds, defaultColor, nowMillis)`：
   - 为每条符合条件待办创建一个同名新项目（新项目 UUID v4、进行中状态、追加到项目末尾）；
   - 将待办回挂为该项目主任务（`project_id` 指向新项目、`sort = 1`）；
   - **严格幂等**：已归属存活项目、不存在或已软删的任务进入 `skippedTaskIds` 跳过；
   - 冲突清理：绝不改动任务完成记录、完成时间、日期、优先级、UUID、子任务、提醒（不产生重复提醒），也不改变其是否已排期。
4. **后续整理**：转换后可在项目详情合并项目、编辑名称/颜色/默认视图，或把任务批量移至其他项目；此过程不产生重复系列，也不触发数据迁移器。

---

## 五、离线备份兼容性矩阵（Backup v13–v17）

`Backup.SCHEMA = 17L`，ZIP 内为 `data.json + media/`，也可直接导入纯 JSON 备份。导入在单事务内清空并按 `TABLES` 动态插行，媒体先写入临时目录校验后再替换，失败不半途覆盖。

| 备份来源 | 明文 ZIP / JSON | 可选口令加密包（PBKDF2-HMAC-SHA256 + AES-256-GCM） | 自动滚动备份（明文） |
|---|---|---|---|
| `schema = 17`（当前） | ✅ 完整还原项目/主任务/多级子任务/状态看板/关联记事/模板/提醒/媒体 | ✅ 导入自动识别并提示输入口令；错误口令或篡改抛错且目标库保持不变 | ✅ `yiqi-auto-*.zip` 明文，可正常导入 |
| `schema = 14`–`16` | ✅ 缺 `projects.default_view` 落 `list`，缺 `tasks.exec_status` 按 `done` 归一，缺 `follow_up_date`/`project_notes`/`project_templates` 安全留空；强制修正 `done <-> exec_status` | ✅ 支持（旧版本导出加密包同样可导入） | 同明文规则 |
| `schema = 13` 及更早 | ✅ 导入后运行 `DataMigrator.migrate` 完成四域归位（无日期待办/未归类记事→想法、`series`→`habits`、附件改挂、补 UUID） | ✅ 同上 | 同明文规则 |
| `schema > 17` | ❌ 拒绝并提示「备份来自更新版本」 | ❌ 解密后同样拒绝 | — |
| 非法/缺 `data.json` 或 `tasks` | ❌ 明确报错，不破坏目标库 | ❌ 无法解密或解密后校验失败 | — |

补充规则：

- `Backup.TABLES` 覆盖 `lists`、`ideas`、`habits`、`habit_logs`、`series`、`projects`、`tasks`、`reminders`、`subs`、`tags`、`notes`、`attachments`、`project_notes`、`project_templates`；媒体的 `attachments.sha256` 缺失时在随包有媒体字节时自动补齐内容指纹。
- `schema <= 13` 走 `DataMigrator.migrate`；`schema >= 14` 走 `SchemaMigrations.backfillUuidsInTx` 补齐 UUID 与 `habit_logs.habit_uuid`，不会误删带子任务的历史待办。
- **加密策略**：手动导出可选择口令整包加密，自动滚动备份永远保持明文（密码不落盘）；解密仅在导入时内存中进行。导入前/恢复前/首次同步前生成的安全副本 `pre-import-*` / `pre-restore-*` / `pre-sync-*` 与自动备份同目录并参与滚动保留（默认 `maxKeep = 7` 份）。
- 回收站软删超过 30 天由 `TrashAutoPurge` 自动清理（保留天数可配置），清理时连带移除子任务/提醒/关联行与不再被引用且无归属的媒体文件。

---

## 六、同步协议 v2 与旧版 Windows 客户端混用保护

### 6.1 协议版本与旧客户端识别

- 新版客户端 Push 报文固定携带 `protocol_version = 2`（`SyncEngine.SYNC_PROTOCOL_VERSION`）。
- 服务端 `SyncService.push` 解析 `protocol_version`（缺省按 `1` 处理），满足以下条件即判定为**旧版 Windows 客户端**：
  - `protocol_version < 2`，且
  - `device_id` 以 `windows-` 开头（忽略大小写，桌面端默认生成 `windows-<uuid>`），或设备表中的 `device_name` 包含 `windows`（忽略大小写）。
- Android 客户端（设备 ID 非 `windows-`、设备名不含 Windows）即使未携带 `protocol_version` 也不被视为旧版 Windows 客户端，其显式删除项目/解绑任务正常放行。

### 6.2 旧版 Windows 客户端的拒绝保护规则

| 旧版客户端（`protocol_version < 2` 且 Windows 设备）推送内容 | 服务端处理 |
|---|---|
| `projects` 删除墓碑（`deleted > 0` 且服务端原行存活 `deleted == 0`） | **拒绝**该行，返回云端存活原行进入 `rejected`，不写入墓碑、不分配新 `server_seq` |
| `tasks` 将非空 `project_uuid` 置空（`project_uuid = null`/空） | **拒绝**该行，返回云端原行（保留原 `project_uuid`）进入 `rejected`，不解除任务归属 |
| `tasks` 保留原 `project_uuid` 的普通编辑（标题/备注/日期/完成态等） | **放行**，按正常 LWW 处理 |
| 新版协议 v2 客户端或 Android 客户端的项目删除/任务解绑/普通写入 | 正常按 LWW 生效 |
| `lists` 固定 `UNFILED_LIST_UUID` 的删除墓碑 | 服务端自愈保护：原行不存在时以存活重建、已删时复活并返回，防止「未分类」清单丢失 |

对应集成测试（`YiqiServerIntegrationTest.legacyWindowsClientCannotDeleteProjectsOrUnlinkProjectTasks`、`Phase6DataCompatTest` 第 16 项）覆盖：仅凭 `device_id` 或仅凭 `device_name` 识别、旧客户端两行均被拒绝返回存活原行、旧客户端普通编辑放行、新版协议 2 与 Android 显式删除/解绑成功。

### 6.3 双端并发 LWW 与冲突可观测

- 服务端 Push 对同一 `(account_id, table, uuid)` 按 `updated_at` 裁决：`incoming.updated_at > stored.updated_at` 接受并分配新 `server_seq`；小于则拒绝并返回服务端行；相等时比较规范化 `(deleted, data)` 负载，大者胜出，否则拒绝（幂等相同则接受但不产生新序号）。
- 客户端 Pull 同样按 LWW 合并：仅当远端 `updated_at` 更新（或相等允许别名收敛）才覆盖本地；本地有未推送改动的行若被远端较新覆盖，会累加「覆盖本地 N 处」并持久化最近冲突条数/时间，设置页可见。
- `habit_logs` 特殊合并：业务唯一键 `(habit_uuid, log_date)`；同一逻辑日存在不同 UUID 时收敛为服务端规范 UUID 并返回 `canonical_uuid`；两端并发时间差 `< 1000 ms` 且均未删时取 `MAX(count)` 合并（不视为覆盖），其余按 LWW。
- `project_notes` 以 `(project_id, note_id)` 唯一索引做确定性收敛（先比 `updated_at` 再比 `uuid` 字典序），两端最终保留同一行且不触发唯一索引冲突。
- 首次同步前本地已有数据时自动生成 `pre-sync-*.zip` 兜底；失败退避（5 → 10 → 30 → 60 分钟）并持久化失败原因/次数；刷新令牌 401/403 视为设备远程注销并清除本地会话。

### 6.4 乱序到达与延迟挂起重放（DEFERRED）

同步报文只传业务 UUID 不传本地 `_id`，拉取到的行按依赖解析为本地外键；若父行尚未到达，不丢弃也不报错，而是进入 `SyncState.deferred` 挂起，本轮跳过，下轮拉取/推送时重放：

| 子表变更 | 依赖父 UUID | 未解析时 |
|---|---|---|
| `tasks` | `project_uuid`（非空时） | DEFERRED，等 `projects` 到达后回填 `project_id` |
| `subs` | `task_uuid`、`parent_uuid` | 任务或父/子任务顺序乱序均挂起，父行到达后重建多级 `parent_id` |
| `reminders` | `task_uuid` | 挂起，任务到达后绑定 |
| `project_notes` | `project_uuid`、`note_uuid` | 任一端未到达都挂起，双方到达后恢复关联 |
| `attachments` | `note_uuid` / `idea_uuid` | 挂起，父记事/想法到达后绑定并触发媒体下载队列 |
| `habit_logs` | `habit_uuid` | 挂起，习惯到达后按逻辑键落库 |
| `project_templates`、`lists`、`ideas`、`habits`、`notes`、`projects` | 无父依赖 | 按 LWW 直接落库 |

`Phase6DataCompatTest` 覆盖乱序批次：首轮可能 `pulled = 0` 且全部挂起不崩溃，父行到达后的下一轮自动重放并完整还原项目、主任务、多级子任务、提醒与关联记事；同步后双端与备份导入均通过 UUID 非空唯一、无孤儿外键、父子可达无环的完整性断言。

---

## 七、升级检查清单

- [ ] 升级前在旧客户端「设置 → 备份」手动导出一份明文备份并妥善保存（升到 v8 后旧客户端可能无法读取新库）。
- [ ] 确认所有 Windows 端升级到协议 v2 版本后再执行多端同步，避免旧端写入被拒绝产生困惑（旧端会收到云端存活行并最终被新版数据对齐）。
- [ ] 升级后打开回收站检查是否有历史误删项目/任务，按第三节恢复并批量移至项目。
- [ ] 项目页若出现「旧版待办转项目 (N)」提示，预览确认后手动转换；不要重复转换（已归属任务自动跳过）。
- [ ] 验证项目默认视图、状态看板执行状态/跟进日期、关联记事与模板数据完整；必要时用本地备份导入新库验证。
