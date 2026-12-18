package io.github.wufei.yiqi.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver

/**
 * 统一数据库 Schema 版本管理（Android `AndroidSqliteDriver` 与桌面 `JdbcSqliteDriver` 共用口径）：
 * - 新建库：直接 `Schema.create` 并写入 `PRAGMA user_version = 8`；
 * - 历史桌面库（`user_version == 0` 但表已存在）：按 `sqlite_master` / `PRAGMA table_info` 渐进补齐缺失列与 `4.sqm`–`7.sqm`；
 * - 常规版本号库（`0 < user_version < 8`）：走 `YiqiDatabase.Schema.migrate`；
 * - 补齐 12 张同步事实表的 `uuid` 与 `habit_logs.habit_uuid`。
 */
object SchemaMigrations {

    /** 客户端数据库版本：v9 新增内部元数据表 `app_meta`（一次性迁移标记与旧版误删保护）。 */
    const val CURRENT_VERSION: Long = 9L
    const val UNFILED_LIST_UUID = "7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e"

    internal val SYNCED_TABLES = listOf(
        "projects",
        "lists",
        "ideas",
        "tasks",
        "reminders",
        "subs",
        "habits",
        "habit_logs",
        "notes",
        "attachments",
        "project_notes",
        "project_templates",
    )

    fun readUserVersion(driver: SqlDriver): Long =
        driver.executeQuery(
            identifier = null,
            sql = "PRAGMA user_version",
            mapper = { cursor ->
                QueryResult.Value(if (cursor.next().value) (cursor.getLong(0) ?: 0L) else 0L)
            },
            parameters = 0,
            binders = null,
        ).value

    fun writeUserVersion(driver: SqlDriver, version: Long) {
        driver.execute(null, "PRAGMA user_version = $version", 0, null)
    }

    fun tableExists(driver: SqlDriver, tableName: String): Boolean =
        driver.executeQuery(
            identifier = null,
            sql = "SELECT 1 FROM sqlite_master WHERE type='table' AND name = ? LIMIT 1",
            mapper = { cursor -> QueryResult.Value(cursor.next().value) },
            parameters = 1,
            binders = { bindString(0, tableName) },
        ).value

    fun tableColumns(driver: SqlDriver, tableName: String): Set<String> =
        driver.executeQuery(
            identifier = null,
            sql = "PRAGMA table_info($tableName)",
            mapper = { cursor ->
                val cols = LinkedHashSet<String>()
                while (cursor.next().value) {
                    cursor.getString(1)?.let(cols::add)
                }
                QueryResult.Value(cols)
            },
            parameters = 0,
            binders = null,
        ).value

    /**
     * 打开并升级到 v8：
     * - 幂等处理 `user_version == 0`（新建 vs 历史未打版本号桌面库）、`1..7 -> 8`；
     * - 校验并拒绝 `user_version > 8`；
     * - 可选执行 `DataMigrator.migrate`（默认开启）或仅执行 `backfillUuids`。
     */
    fun openAndMigrate(
        driver: SqlDriver,
        nowMillis: Long,
        runDataMigration: Boolean = true,
    ): Db {
        val userVersion = readUserVersion(driver)
        val hasTasks = tableExists(driver, "tasks")
        val hadProjectsBefore = tableExists(driver, "projects")

        when {
            userVersion > CURRENT_VERSION -> {
                throw IllegalStateException("数据库版本过高（$userVersion > $CURRENT_VERSION），请升级应用")
            }
            userVersion == 0L && !hasTasks -> {
                YiqiDatabase.Schema.create(driver).value
                writeUserVersion(driver, CURRENT_VERSION)
            }
            userVersion == 0L && hasTasks -> {
                if ("uuid" !in tableColumns(driver, "tasks")) {
                    LegacyMigrations.apply(driver)
                }
                if ("body_format" !in tableColumns(driver, "notes")) {
                    YiqiDatabase.Schema.migrate(driver, 1L, 2L).value
                }
                if ("pin" !in tableColumns(driver, "notes")) {
                    YiqiDatabase.Schema.migrate(driver, 2L, 3L).value
                }
                if ("subs_json" !in tableColumns(driver, "series")) {
                    YiqiDatabase.Schema.migrate(driver, 3L, 4L).value
                }
                if (!tableExists(driver, "ideas")) {
                    YiqiDatabase.Schema.migrate(driver, 4L, 5L).value
                }
                if (!tableExists(driver, "projects")) {
                    YiqiDatabase.Schema.migrate(driver, 5L, 6L).value
                }
                if ("parent_id" !in tableColumns(driver, "subs")) {
                    YiqiDatabase.Schema.migrate(driver, 6L, 7L).value
                }
                ensureV8Schema(driver)
                ensureAppMeta(driver)
                writeUserVersion(driver, CURRENT_VERSION)
            }
            userVersion == 8L -> {
                // v8 有两种历史结构：正式 1.2 的 v8 与开发版的同号 v8（含 pending 等差异）。
                // 逐列/逐表探测补齐 v8 缺失结构与 app_meta，再落到 v9；绝不重复 ALTER。
                ensureV8Schema(driver)
                ensureAppMeta(driver)
                writeUserVersion(driver, CURRENT_VERSION)
            }
            userVersion in 1L until CURRENT_VERSION -> {
                YiqiDatabase.Schema.migrate(driver, userVersion, CURRENT_VERSION).value
                writeUserVersion(driver, CURRENT_VERSION)
            }
            userVersion == CURRENT_VERSION -> Unit
        }

        val db = Db(driver)
        if (tableExists(driver, "tasks")) {
            normalizeTaskEnds(driver)
            normalizeTaskExecStatuses(driver)
        }
        // 仅对旧版本升级/历史库运行一次性旧版清理取证（普通打开 v9 不重复识别，避免误伤合法删除）
        if (userVersion < CURRENT_VERSION && tableExists(driver, "projects")) {
            LegacyDataGuard.detectAndProtect(db, nowMillis)
            // 历史开发版同号 v8 带 pending 列：这些任务属于旧版待规划保护，先登记保护避免被迁移吞掉
            if ("pending" in tableColumns(driver, "tasks")) {
                LegacyDataGuard.protectLegacyPendingTasks(db)
            }
        } else if (userVersion == CURRENT_VERSION) {
            LegacyDataGuard.rememberCleanupBases(db)
        }
        if (runDataMigration) {
            // 旧版 v0.2/v4 首次升级仍按既有契约把无日期清单迁入想法；
            // 已升级到 v5+/v7/v8（含已有 projects 表的历史桌面库）的重复启动必须保护带未删子任务的任务，防止二次启动硬删。
            val preserveUndatedWithSubs = userVersion >= 5L || (userVersion == 0L && (!hasTasks || hadProjectsBefore))
            DataMigrator.migrate(db, nowMillis, preserveUndatedTasksWithSubs = preserveUndatedWithSubs)
        } else {
            backfillUuids(db, nowMillis)
        }
        return db
    }

    private fun ensureAppMeta(driver: SqlDriver) {
        if (!tableExists(driver, "app_meta")) {
            driver.execute(
                null,
                "CREATE TABLE IF NOT EXISTS app_meta (key TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)",
                0,
                null,
            )
        }
    }

    /**
     * 对 `user_version == 0` 的历史库逐项幂等补齐 v8 结构：
     * 每一列/每张表都先探测再执行，绝不重复 `ALTER TABLE` 导致失败。
     */
    private fun ensureV8Schema(driver: SqlDriver) {
        val projectCols = tableColumns(driver, "projects")
        if ("default_view" !in projectCols) {
            driver.execute(null, "ALTER TABLE projects ADD COLUMN default_view TEXT NOT NULL DEFAULT 'list'", 0, null)
        }
        val taskCols = tableColumns(driver, "tasks")
        if ("exec_status" !in taskCols) {
            driver.execute(null, "ALTER TABLE tasks ADD COLUMN exec_status INTEGER NOT NULL DEFAULT 0", 0, null)
            driver.execute(null, "UPDATE tasks SET exec_status = 3 WHERE done <> 0", 0, null)
        }
        if ("follow_up_date" !in taskCols) {
            driver.execute(null, "ALTER TABLE tasks ADD COLUMN follow_up_date INTEGER", 0, null)
        }
        if (!tableExists(driver, "project_notes")) {
            driver.execute(
                null,
                """
                CREATE TABLE project_notes (
                  _id INTEGER PRIMARY KEY AUTOINCREMENT,
                  project_id INTEGER NOT NULL,
                  note_id INTEGER NOT NULL,
                  created INTEGER NOT NULL,
                  deleted INTEGER NOT NULL DEFAULT 0,
                  uuid TEXT,
                  updated_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
                0,
                null,
            )
        }
        driver.execute(null, "CREATE UNIQUE INDEX IF NOT EXISTS sync_uuid_project_notes ON project_notes(uuid) WHERE uuid IS NOT NULL", 0, null)
        driver.execute(null, "CREATE UNIQUE INDEX IF NOT EXISTS project_notes_pair ON project_notes(project_id, note_id)", 0, null)
        driver.execute(null, "CREATE INDEX IF NOT EXISTS project_notes_project ON project_notes(project_id)", 0, null)
        driver.execute(null, "CREATE INDEX IF NOT EXISTS project_notes_note ON project_notes(note_id)", 0, null)
        if (!tableExists(driver, "project_templates")) {
            driver.execute(
                null,
                """
                CREATE TABLE project_templates (
                  _id INTEGER PRIMARY KEY AUTOINCREMENT,
                  title TEXT NOT NULL,
                  description TEXT NOT NULL DEFAULT '',
                  color INTEGER NOT NULL,
                  icon INTEGER NOT NULL DEFAULT 0,
                  payload_json TEXT NOT NULL DEFAULT '{}',
                  created INTEGER NOT NULL,
                  deleted INTEGER NOT NULL DEFAULT 0,
                  uuid TEXT,
                  updated_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
                0,
                null,
            )
        }
        driver.execute(null, "CREATE UNIQUE INDEX IF NOT EXISTS sync_uuid_project_templates ON project_templates(uuid) WHERE uuid IS NOT NULL", 0, null)
    }

    /**
     * 历史数据修正：桌面端内联快速添加曾把「无结束时间」写成 0，
     * 统一归一为 NULL，避免被当成 1970-01-01 08:00 参与展示、提醒与同步。
     */
    fun normalizeTaskEnds(driver: SqlDriver): Long =
        driver.execute(null, "UPDATE tasks SET \"end\" = NULL WHERE \"end\" = 0", 0, null).value

    /**
     * 历史数据修正：修复 `done` 与 `exec_status` 不一致的异常行（不触碰正常行的 `updated_at`）。
     * 返回本次修复的行数。
     */
    fun normalizeTaskExecStatuses(driver: SqlDriver): Long =
        driver.execute(
            null,
            """
            UPDATE tasks
            SET exec_status = CASE WHEN done <> 0 THEN 3 ELSE 0 END
            WHERE (done <> 0 AND exec_status <> 3) OR (done = 0 AND exec_status = 3)
            """.trimIndent(),
            0,
            null,
        ).value

    /**
     * 为 12 张同步事实表补齐缺失的 UUID v4 与初始 `updated_at`，并回填 `habit_logs.habit_uuid`。
     * 返回本次新生成 UUID 的行数。
     */
    fun backfillUuids(db: Db, nowMillis: Long): Int {
        var filled = 0
        db.yiqi.transaction {
            filled += backfillUuidsInTx(db, nowMillis)
        }
        return filled
    }

    internal fun backfillUuidsInTx(db: Db, nowMillis: Long): Int {
        var filled = 0
        for (table in SYNCED_TABLES) {
            val missingIds = db.driver.executeQuery(
                identifier = null,
                sql = "SELECT _id FROM $table WHERE uuid IS NULL OR uuid = ''",
                mapper = { cursor ->
                    val ids = ArrayList<Long>()
                    while (cursor.next().value) {
                        cursor.getLong(0)?.let(ids::add)
                    }
                    QueryResult.Value(ids)
                },
                parameters = 0,
                binders = null,
            ).value

            for (id in missingIds) {
                val uuid = randomUuid()
                db.driver.execute(
                    identifier = null,
                    sql = "UPDATE $table SET uuid = ?, updated_at = CASE WHEN updated_at = 0 THEN ? ELSE updated_at END WHERE _id = ?",
                    parameters = 3,
                    binders = {
                        bindString(0, uuid)
                        bindLong(1, nowMillis)
                        bindLong(2, id)
                    },
                )
                filled++
            }
        }

        db.driver.execute(
            identifier = null,
            sql = """
                UPDATE habit_logs
                SET habit_uuid = COALESCE((SELECT uuid FROM habits WHERE habits._id = habit_logs.habit), '')
                WHERE habit_uuid = ''
            """.trimIndent(),
            parameters = 0,
            binders = null,
        )
        return filled
    }
}
