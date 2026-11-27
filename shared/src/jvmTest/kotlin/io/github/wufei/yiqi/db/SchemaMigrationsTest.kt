package io.github.wufei.yiqi.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SchemaMigrationsTest {

    private val now = 1_800_000_000_000L

    private fun createV1Baseline(driver: JdbcSqliteDriver) {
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

    @Test fun `全新建库直接落 v5 并写入 PRAGMA user_version = 5`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            assertEquals(5L, YiqiDatabase.Schema.version)
            val db = SchemaMigrations.openAndMigrate(driver, now)
            assertEquals(5L, SchemaMigrations.readUserVersion(driver))
            assertTrue(SchemaMigrations.tableExists(driver, "ideas"))
            assertTrue(SchemaMigrations.tableExists(driver, "habits"))
            assertTrue(SchemaMigrations.tableExists(driver, "habit_logs"))

            val attCols = SchemaMigrations.tableColumns(driver, "attachments")
            assertTrue(setOf("note", "idea", "sha256", "deleted", "uuid", "updated_at").all { it in attCols })
            assertTrue("deleted" in SchemaMigrations.tableColumns(driver, "reminders"))
            assertTrue("deleted" in SchemaMigrations.tableColumns(driver, "subs"))
            assertTrue("deleted" in SchemaMigrations.tableColumns(driver, "tags"))

            // 附件 note 允许为 NULL（可只挂 idea）
            db.yiqi.ideasQueries.insertIdea("带图想法", now, "i-1", now)
            val ideaId = db.yiqi.ideasQueries.selectIdeaIdByUuid("i-1").executeAsOne()
            db.yiqi.attachmentsQueries.insertIdeaAttachment(ideaId, "a.png", "image/png", 10L, 0L, 0L, "deadbeef", "att-1", now)
            val att = db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().single()
            assertNull(att.note)
            assertEquals(ideaId, att.idea)
            assertEquals("deadbeef", att.sha256)
        } finally {
            driver.close()
        }
    }

    @Test fun `桌面旧库 user_version=0 且已是 v4 表结构时平滑升至 v5 无重复列报错`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // 模拟 v0.2 桌面端已跑完 1->4 迁移但 user_version 仍为 0 的库
            createV1Baseline(driver)
            YiqiDatabase.Schema.migrate(driver, 1L, 4L).value
            SchemaMigrations.writeUserVersion(driver, 0L)

            driver.execute(null, "INSERT INTO lists (name, color, default_kind) VALUES ('工作', 1, 2)", 0, null)
            driver.execute(null, "INSERT INTO notes (list_id, title, body, created, updated) VALUES (1, '旧笔记', '正文', 100, 100)", 0, null)
            driver.execute(null, "INSERT INTO attachments (note, path, mime, size) VALUES (1, 'pic.jpg', 'image/jpeg', 42)", 0, null)

            val db = SchemaMigrations.openAndMigrate(driver, now)
            assertEquals(5L, SchemaMigrations.readUserVersion(driver))

            val att = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single()
            assertEquals(1L, att.note)
            assertNull(att.idea)
            assertEquals("", att.sha256)
            assertEquals(0L, att.deleted)
            assertFalse(att.uuid.isNullOrBlank())

            // 再次打开严格幂等
            val dbAgain = SchemaMigrations.openAndMigrate(driver, now + 1000)
            assertEquals(5L, SchemaMigrations.readUserVersion(driver))
            assertEquals(1, dbAgain.yiqi.notesQueries.selectAllNotes().executeAsList().size)
        } finally {
            driver.close()
        }
    }

    @Test fun `user_version 1至4 按版本号迁移到 v5`() {
        for (startVersion in 1L..4L) {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                createV1Baseline(driver)
                if (startVersion > 1L) {
                    YiqiDatabase.Schema.migrate(driver, 1L, startVersion).value
                }
                SchemaMigrations.writeUserVersion(driver, startVersion)

                val db = SchemaMigrations.openAndMigrate(driver, now)
                assertEquals(5L, SchemaMigrations.readUserVersion(driver))
                assertTrue(SchemaMigrations.tableExists(driver, "ideas"))
                assertTrue("deleted" in SchemaMigrations.tableColumns(driver, "reminders"))
                assertTrue("idea" in SchemaMigrations.tableColumns(driver, "attachments"))
                // 唯一索引校验
                db.yiqi.ideasQueries.insertIdea("想法", now, "dup-u", now)
                assertFailsWith<java.sql.SQLException> {
                    db.yiqi.ideasQueries.insertIdea("重复uuid", now, "dup-u", now)
                }
            } finally {
                driver.close()
            }
        }
    }

    @Test fun `user_version 大于 5 时拒绝降级打开`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            YiqiDatabase.Schema.create(driver).value
            SchemaMigrations.writeUserVersion(driver, 99L)
            assertFailsWith<IllegalStateException> {
                SchemaMigrations.openAndMigrate(driver, now)
            }
        } finally {
            driver.close()
        }
    }

    @Test fun `backfillUuids 为 9 张表与 habit_logs_habit_uuid 补全且保留已有值`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            YiqiDatabase.Schema.create(driver).value
            val db = Db(driver)

            db.yiqi.listsQueries.insertList("清单", 1L, 0L, 1L, null, 0L)
            db.yiqi.ideasQueries.insertIdea("想法", 10L, null, 0L)
            db.yiqi.tasksQueries.insertOneOff("待办", "", 0L, 0L, 10L, 20L, null, null, null, 0L)
            db.yiqi.remindersQueries.insertForTask(1L, 0L)
            db.yiqi.subsQueries.insertSub(1L, "子任务", 0L, 0L)
            db.yiqi.habitsQueries.insertHabit("习惯", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 0L, 10L, null, 0L)
            db.yiqi.habit_logsQueries.insertLog(1L, "", 20261125L, 1L, "", 10L, null, 0L)
            db.yiqi.notesQueries.insertNote(1L, "记事", "", null, 10L, 10L, null, 0L)
            db.yiqi.attachmentsQueries.insertAttachment(1L, "a.png", "image/png", 1L, 0L, 0L)

            // 预置已有 uuid 与 updated_at 的行，验证不会被覆盖
            db.yiqi.ideasQueries.insertIdea("已有UUID", 10L, "fixed-uuid", 777L)

            val filled = SchemaMigrations.backfillUuids(db, now)
            assertEquals(9, filled)
            assertEquals(0, SchemaMigrations.backfillUuids(db, now + 1000))

            val habit = db.yiqi.habitsQueries.selectHabitById(1L).executeAsOne()
            val log = db.yiqi.habit_logsQueries.selectAllLogs().executeAsList().single()
            assertFalse(habit.uuid.isNullOrBlank())
            assertEquals(habit.uuid, log.habit_uuid)

            val kept = db.yiqi.ideasQueries.selectAllIdeas().executeAsList().first { it.content == "已有UUID" }
            assertEquals("fixed-uuid", kept.uuid)
            assertEquals(777L, kept.updated_at)

            // habit_log_day 唯一约束生效
            assertFailsWith<java.sql.SQLException> {
                db.yiqi.habit_logsQueries.insertLog(1L, habit.uuid!!, 20261125L, 2L, "", 11L, "hl-dup", 11L)
            }
        } finally {
            driver.close()
        }
    }

    @Test fun `历史 end=0 的任务在打开时归一为 NULL`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            db.yiqi.tasksQueries.insertOneOff(
                "旧任务", "", 0L, 0L, now, now + 3_600_000L, 0L, null, "t-zero-end", now,
            )
            assertEquals(1L, SchemaMigrations.normalizeTaskEnds(driver))
            val task = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-zero-end" }
            assertNull(task.end)
            // 幂等：再次执行不再改行
            assertEquals(0L, SchemaMigrations.normalizeTaskEnds(driver))
        } finally {
            driver.close()
        }
    }
}
