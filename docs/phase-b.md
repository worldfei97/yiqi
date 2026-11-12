# 阶段 B · shared 补齐记录

2026-11-13 执行完毕。Recurrence / Reminds / Backup(ZIP) / SQLDelight schema 全部落进 shared，旧版 `CoreInstrumentation` 的 DB 断言改写为 JVM 单测（57/57 全绿）+ 仪器层骨架（编译通过，实跑留待阶段 C）。

## 结果一览

| 项 | 结果 |
|---|---|
| SQLDelight 2.4.1 接入，八表 schema + 同步地基列 | ✅ 两目标编译通过 |
| Recurrence（occurrence 月末/DST 数学 + expand 展开逻辑） | ✅ 全绿 |
| Reminds（parse/join/label + load/replace） | ✅ 全绿 |
| Backup ZIP（data.json + media/，兼容旧 schema 8–11） | ✅ 往返 + 旧版可读 + 拒绝分支全绿 |
| 旧库 v11→v12 迁移 DDL + 对齐验证 | ✅ 数据保留、新列可用、SQLDelight 查询照常 |
| 仪器层（androidApp androidTest + android-driver） | ✅ 编译通过（CoreInstrumentation.kt） |

测试：`shared:jvmTest` **57/57**（QuickAdd 26 + Recurrence 7 + Expand 6 + Reminds 3 + RemindsDb 6 + Backup 7 + 迁移 2）。

## schema v12（基线）与同步地基

以旧库 v11 为起点，八表全部追加：

- `uuid TEXT`——行身份；**重复实例不发 uuid**，按 `(series, slot)` 唯一索引幂等去重（旧版设计的优点，延续）。
- `updated_at INTEGER NOT NULL DEFAULT 0`——LWW 裁决字段。
- `lists`/`series` 补 `deleted` 墓碑（旧版只有 tasks/notes 有软删）。
- 每表 `CREATE UNIQUE INDEX sync_uuid_<表> ON <表>(uuid) WHERE uuid IS NOT NULL`（部分索引，实例任务的 NULL 不占位）。

旧库升级：`db/LegacyMigrations.kt` 持有 11→12 的 ALTER/索引 DDL；新安装由 SQLDelight 直接建基线，升级安装沿用旧 DB 文件时先 apply（阶段 C 接 AndroidSqliteDriver 时挂上，然后把 user_version 对齐）。迁移测试用旧 onCreate 的原始 DDL 建 v11 库验证：数据保留、新列可写、uuid 唯一索引生效、expand 照常。

## 踩坑记录

1. **SqlDriver 在 `app.cash.sqldelight.db` 包**，不是根包；`kotlin.math.floorDiv` 在 commonMain import 却解析失败（stdlib 明明有，原因未查清），内联四行实现绕开。
2. **kotlinx-datetime 0.8 的 `LocalDateTime.plus(Int, unit)` 变私有**：月份算术改走 `LocalDate.plus(DatePeriod)`；但 kotlinx 的 DatePeriod 加月对 2月31日 的行为不赌（语义未考证），月末钳制用自写的 `plusMonths`（floorDiv/mod + daysInMonth，与 java.time 逐位对齐）。
3. **SQLDelight 写语句返回"受影响行数"**：`INSERT OR IGNORE` 被吞时返回 0——expand 用它判断"真正新插入"，新插入才取 `selectInstanceId(series, slot)` 补提醒（旧版用 insertWithOnConflict 返回 -1 判断，语义等价但更直白）。
4. **生成属性保留 snake_case**（`until_time`、`list_id`、`_id`），Kotlin 关键字转义加下划线（`private_`）；`end` 列在 .sq 里必须写成 `"end"` 才能过 SQLDelight 解析器。
5. **`execute` 的 binder 是接收者式 lambda**：`bindLong(...)` 直接调在隐式 receiver 上，传 `{ stmt -> ... }` 反而不匹配。
6. **测试侧教训（本轮 7 条失败全是测试自己的 bug，实现零改）**：SQLDelight 查询参数按 SQL 列序排列，`markCompleted(completed, updated_at, _id)` 想当然按 (_id, …) 传就静默不生效；`assertEquals` 对 ByteArray 比引用恒假，要用 `contentEquals`；xerial 的 `SQLiteException` 是受检异常，`assertFailsWith` 要抓 `java.sql.SQLException`。
7. **备份的 alive 计数语义**：迁移冒烟里"活任务总数"要把迁移带来的旧行和后续插入都数上，写 check 前先数清。

## 结构

```
shared/src/
├── commonMain/
│   ├── kotlin/io/github/wufei/yiqi/
│   │   ├── core/  QuickAdd · Recurrence(occurrence+expand) · Reminds
│   │   └── db/    Db(驱动+库持有者) · LegacyMigrations · YiqiDatabase(生成)
│   └── sqldelight/io/github/wufei/yiqi/db/  八表 .sq（CREATE + 具名查询）
├── jvmCommon/kotlin/io/github/wufei/yiqi/backup/  Backup.kt（java.util.zip + kotlinx JSON）
├── commonTest/  QuickAddTest · RecurrenceTest · RemindsTest（纯逻辑）
└── jvmTest/     RecurrenceExpandTest · RemindsDbTest · BackupTest · LegacyMigrationTest（内存 JDBC 库）
```

`jvmCommon` 是手工中间源集（androidMain/jvmMain 同为 JVM 共用），随 KGP 会打一条 dependsOn 警告，无害。

## 备份格式结论

`format=1` 不变；`schema` 常量升到 12（新基线）。导入端：`schema > 12` 拒绝、旧 8–11 仍可读（动态插行，缺列落默认值）；`app≠yiqi` 或缺 tasks 表拒绝。`settings` 节原样透传（偏好键的落盘是平台层职责）。安全副本（pre-import zip）由调用方先 export 一次再传入路径回执。

## 命令

```bash
... gradle.bat -p "F:\20_projects\yiqi" :shared:jvmTest :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest :desktopApp:compileKotlin --offline
```

仪器层实跑（阶段 C，需模拟器 + 密钥流程）：主包 release 覆盖安装保数据，测试 APK 同密钥重签后 `am instrument -w io.github.wufei.yiqi.test/io.github.wufei.yiqi.android.CoreInstrumentation`。
