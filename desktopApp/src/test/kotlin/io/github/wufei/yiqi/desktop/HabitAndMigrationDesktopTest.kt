package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.YiqiDatabase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HabitAndMigrationDesktopTest {

    private val now = 1_800_000_000_000L

    private fun createV1Schema(driver: JdbcSqliteDriver) {
        val ddl = listOf(
            "CREATE TABLE lists (_id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, color INTEGER NOT NULL, icon INTEGER NOT NULL DEFAULT 0, grp TEXT NOT NULL DEFAULT '', sort INTEGER NOT NULL DEFAULT 0, pin INTEGER NOT NULL DEFAULT 0, default_kind INTEGER NOT NULL DEFAULT 0, uuid TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX sync_uuid_lists ON lists(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE series (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, note TEXT NOT NULL, priority INTEGER NOT NULL, private INTEGER NOT NULL, start INTEGER NOT NULL, frequency INTEGER NOT NULL, interval INTEGER NOT NULL, until_time INTEGER, zone TEXT NOT NULL, notify INTEGER NOT NULL, cursor INTEGER NOT NULL DEFAULT 0, list_id INTEGER, minutes TEXT NOT NULL DEFAULT '', uuid TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX sync_uuid_series ON series(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE tasks (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, due INTEGER, remind INTEGER, note TEXT NOT NULL DEFAULT '', priority INTEGER NOT NULL DEFAULT 0, private INTEGER NOT NULL DEFAULT 0, series INTEGER, slot INTEGER, completed INTEGER, list_id INTEGER, \"end\" INTEGER, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX task_occurrence ON tasks(series, slot)",
            "CREATE UNIQUE INDEX sync_uuid_tasks ON tasks(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE reminders (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, minutes INTEGER NOT NULL, snooze INTEGER, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX sync_uuid_reminders ON reminders(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE subs (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX sync_uuid_subs ON subs(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE tags (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, tag TEXT NOT NULL, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX tag_once ON tags(task, tag)",
            "CREATE UNIQUE INDEX sync_uuid_tags ON tags(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE notes (_id INTEGER PRIMARY KEY AUTOINCREMENT, list_id INTEGER, title TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '', url TEXT, created INTEGER NOT NULL, updated INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE INDEX notes_list ON notes(list_id)",
            "CREATE INDEX notes_updated ON notes(updated)",
            "CREATE UNIQUE INDEX sync_uuid_notes ON notes(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE attachments (_id INTEGER PRIMARY KEY AUTOINCREMENT, note INTEGER NOT NULL, path TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL DEFAULT 0, duration INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE INDEX attachments_note ON attachments(note)",
            "CREATE UNIQUE INDEX sync_uuid_attachments ON attachments(uuid) WHERE uuid IS NOT NULL",
        )
        ddl.forEach { driver.execute(null, it, 0, null) }
    }

    private fun seedV4Data(driver: JdbcSqliteDriver) {
        driver.execute(null, "INSERT INTO lists (name, color, default_kind) VALUES ('工作', 1, 2)", 0, null)
        // 重复规则 + 已完成历史实例 + 未完成实例
        driver.execute(
            null,
            "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify, subs_json) VALUES ('早起喝水', '300ml', 0, 0, 1796083200000, 1, 1, 'Asia/Shanghai', 1, '[\"温水\"]')",
            0,
            null,
        )
        driver.execute(
            null,
            "INSERT INTO tasks (title, done, created, due, series, slot, completed) VALUES ('早起喝水', 1, 100, 200, 1, 1, 250)",
            0,
            null,
        )
        driver.execute(
            null,
            "INSERT INTO tasks (title, done, created, due, series, slot) VALUES ('早起喝水', 0, 100, 300, 1, 2)",
            0,
            null,
        )
        // 带截止日期的普通待办 + reminder + sub（验证 uuid 回填）
        driver.execute(
            null,
            "INSERT INTO tasks (title, done, created, due) VALUES ('固定待办', 0, 100, 400)",
            0,
            null,
        )
        driver.execute(null, "INSERT INTO reminders (task, minutes) VALUES (3, 15)", 0, null)
        driver.execute(null, "INSERT INTO subs (task, title) VALUES (3, '准备资料')", 0, null)
        // 无日期待办 -> 迁移至 ideas
        driver.execute(
            null,
            "INSERT INTO tasks (title, done, created, due, note) VALUES ('无日期灵感', 0, 120, NULL, '补充细节')",
            0,
            null,
        )
        // 归档记事 + 未分类闪念及附件 -> 未分类记事迁移至 ideas
        driver.execute(
            null,
            "INSERT INTO notes (list_id, title, body, created, updated) VALUES (1, '归档记事', '正文', 100, 100)",
            0,
            null,
        )
        driver.execute(
            null,
            "INSERT INTO notes (list_id, title, body, created, updated) VALUES (NULL, '闪念标题', '闪念内容', 150, 150)",
            0,
            null,
        )
        driver.execute(
            null,
            "INSERT INTO attachments (note, path, mime, size) VALUES (1, 'keep.jpg', 'image/jpeg', 100)",
            0,
            null,
        )
        driver.execute(
            null,
            "INSERT INTO attachments (note, path, mime, size) VALUES (2, 'idea-audio.wav', 'audio/wav', 256)",
            0,
            null,
        )
    }

    private fun countMissingUuids(driver: JdbcSqliteDriver, table: String): Long =
        driver.executeQuery(
            identifier = null,
            sql = "SELECT COUNT(*) FROM $table WHERE uuid IS NULL OR uuid = ''",
            mapper = { cursor ->
                QueryResult.Value(if (cursor.next().value) (cursor.getLong(0) ?: 0L) else 0L)
            },
            parameters = 0,
            binders = null,
        ).value

    @Test
    fun `monthCalendar handles December without off-by-one crash and marks 35 cells accurately`() {
        val habit = Habits(
            _id = 1L,
            title = "每日阅读",
            description = "",
            icon = 0L,
            color = 0xFF4778E8L,
            period_tag = HabitMath.PeriodTag.EVENING.toLong(),
            freq_type = HabitMath.FreqType.DAILY.toLong(),
            freq_value = 1L,
            target_count = 1L,
            unit = "次",
            remind_time = null,
            start_date = 20261201L,
            archived = 0L,
            sort = 0L,
            created = now,
            deleted = 0L,
            uuid = "habit-dec-1",
            updated_at = now,
        )
        val logs = listOf(
            Habit_logs(
                _id = 1L,
                habit = 1L,
                habit_uuid = "habit-dec-1",
                log_date = 20261225L,
                count = 1L,
                memo = "",
                created = now,
                deleted = 0L,
                uuid = "log-dec-25",
                updated_at = now,
            ),
        )
        val today = LocalDate(2026, 12, 25)
        val cells = HabitMath.monthCalendar(habit, logs, today.year, today.month.number, today)

        assertEquals(35, cells.size)
        assertEquals(LocalDate(2026, 11, 30), cells.first().date)
        assertEquals(LocalDate(2027, 1, 3), cells.last().date)
        assertEquals(31, cells.count { it.inMonth })
        assertFalse(cells.first().inMonth)
        assertFalse(cells.last().inMonth)

        val dec25 = cells.first { it.date == today }
        assertTrue(dec25.inMonth)
        assertTrue(dec25.completed)
        assertFalse(dec25.beforeStart)
        assertFalse(dec25.isFuture)

        val dec26 = cells.first { it.date == LocalDate(2026, 12, 26) }
        assertTrue(dec26.inMonth)
        assertTrue(dec26.isFuture)
        assertFalse(dec26.completed)
    }

    @Test
    fun `openAndMigrate upgrades v4 user_version=4 to v6 and backfills all 10 synced tables`() {
        verifyUpgradeToV6(initialUserVersion = 4L)
    }

    @Test
    fun `openAndMigrate upgrades legacy user_version=0 v4 desktop db to v6 idempotently`() {
        verifyUpgradeToV6(initialUserVersion = 0L)
    }

    private fun verifyUpgradeToV6(initialUserVersion: Long) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            createV1Schema(driver)
            YiqiDatabase.Schema.migrate(driver, 1L, 4L).value
            SchemaMigrations.writeUserVersion(driver, initialUserVersion)
            seedV4Data(driver)

            val db = SchemaMigrations.openAndMigrate(driver, now, runDataMigration = true)
            assertEquals(7L, SchemaMigrations.readUserVersion(driver))
            assertTrue(SchemaMigrations.tableExists(driver, "ideas"))
            assertTrue(SchemaMigrations.tableExists(driver, "habits"))
            assertTrue(SchemaMigrations.tableExists(driver, "habit_logs"))
            assertTrue(SchemaMigrations.tableExists(driver, "projects"))
            assertTrue("project_id" in SchemaMigrations.tableColumns(driver, "tasks"))
            assertTrue("sort" in SchemaMigrations.tableColumns(driver, "tasks"))

            // 1. series -> habits，且未完成重复实例被清理、已完成实例保留
            val habits = db.yiqi.habitsQueries.selectActiveHabits().executeAsList()
            assertEquals(1, habits.size)
            assertEquals("早起喝水", habits.single().title)
            val allSeries = db.yiqi.seriesQueries.selectAllSeries().executeAsList()
            assertTrue(allSeries.all { it.deleted != 0L })

            val remainingTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            assertEquals(2, remainingTasks.size)
            val doneHistory = remainingTasks.first { it.title == "早起喝水" }
            assertEquals(1L, doneHistory.done)
            assertNull(doneHistory.series)
            assertNull(doneHistory.slot)

            // 2. 无日期待办与未分类闪念均迁移到 ideas，且附件改挂 idea
            val ideas = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
            assertEquals(2, ideas.size)
            assertTrue(ideas.any { it.content.contains("无日期灵感") })
            val migratedNoteIdea = ideas.first { it.content.contains("闪念标题") }
            val ideaAtts = db.yiqi.attachmentsQueries.selectForIdea(migratedNoteIdea._id).executeAsList()
            assertEquals(1, ideaAtts.size)
            assertEquals("idea-audio.wav", ideaAtts.single().path)
            assertNull(ideaAtts.single().note)

            // 仅剩归档记事在 notes 中
            val notes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            assertEquals(1, notes.size)
            assertEquals("归档记事", notes.single().title)

            // 3. 插入一条无 uuid 的 habit_logs 并再次运行 backfillUuids，验证 10 张同步表全量有 uuid
            db.yiqi.habit_logsQueries.insertLog(
                habit = habits.single()._id,
                habit_uuid = "",
                log_date = 20261225L,
                count = 1L,
                memo = "",
                created = now,
                uuid = null,
                updated_at = 0L,
            )
            assertEquals(1, SchemaMigrations.backfillUuids(db, now + 100L))

            val syncedTables = listOf(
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
            for (table in syncedTables) {
                assertEquals(0L, countMissingUuids(driver, table), "Table $table still has missing uuids")
            }
            val log = db.yiqi.habit_logsQueries.selectAllLogs().executeAsList().single()
            assertEquals(habits.single().uuid, log.habit_uuid)
        } finally {
            driver.close()
        }
    }
}
