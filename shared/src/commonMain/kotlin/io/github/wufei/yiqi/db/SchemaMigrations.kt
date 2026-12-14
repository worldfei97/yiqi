package io.github.wufei.yiqi.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver

/**
 * 统一数据库 Schema 版本管理（Android `AndroidSqliteDriver` 与桌面 `JdbcSqliteDriver` 共用口径）：
 * - 新建库：直接 `Schema.create` 并写入 `PRAGMA user_version = 7`；
 * - 历史桌面库（`user_version == 0` 但表已存在）：按 `sqlite_master` / `PRAGMA table_info` 渐进补齐缺失列与 `4.sqm`/`5.sqm`/`6.sqm`；
 * - 常规版本号库（`0 < user_version < 7`）：走 `YiqiDatabase.Schema.migrate`；
 * - 补齐 10 张同步事实表的 `uuid` 与 `habit_logs.habit_uuid`。
 */
object SchemaMigrations {

    const val CURRENT_VERSION: Long = 7L
    const val UNFILED_LIST_UUID = "7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e"

    private val SYNCED_TABLES = listOf(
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
     * 打开并升级到 v7：
     * - 幂等处理 `user_version == 0`（新建 vs 历史未打版本号桌面库）、`1..6 -> 7`；
     * - 校验并拒绝 `user_version > 7`；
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
                writeUserVersion(driver, CURRENT_VERSION)
            }
            userVersion in 1L until CURRENT_VERSION -> {
                YiqiDatabase.Schema.migrate(driver, userVersion, CURRENT_VERSION).value
                writeUserVersion(driver, CURRENT_VERSION)
            }
            userVersion == CURRENT_VERSION -> Unit
        }

        val db = Db(driver)
        if (tableExists(driver, "tasks")) normalizeTaskEnds(driver)
        if (runDataMigration) {
            // 旧版 v0.2/v4 首次升级仍按既有契约把无日期清单迁入想法；
            // 已升级到 v5+/v7（含已有 projects 表的历史桌面库）的重复启动必须保护带未删子任务的任务，防止二次启动硬删。
            val preserveUndatedWithSubs = userVersion >= 5L || (userVersion == 0L && (!hasTasks || hadProjectsBefore))
            DataMigrator.migrate(db, nowMillis, preserveUndatedTasksWithSubs = preserveUndatedWithSubs)
        } else {
            backfillUuids(db, nowMillis)
        }
        return db
    }

    /**
     * 历史数据修正：桌面端内联快速添加曾把「无结束时间」写成 0，
     * 统一归一为 NULL，避免被当成 1970-01-01 08:00 参与展示、提醒与同步。
     */
    fun normalizeTaskEnds(driver: SqlDriver): Long =
        driver.execute(null, "UPDATE tasks SET \"end\" = NULL WHERE \"end\" = 0", 0, null).value

    /**
     * 为 10 张同步事实表补齐缺失的 UUID v4 与初始 `updated_at`，并回填 `habit_logs.habit_uuid`。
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
