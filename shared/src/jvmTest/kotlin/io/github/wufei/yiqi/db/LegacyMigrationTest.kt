package io.github.wufei.yiqi.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** 旧 app 0.23（DB v11）→ 新基线 v12：迁移 DDL 与 schema 必须严格对齐，旧数据原样保留。 */
class LegacyMigrationTest {

    private val v11Ddl = listOf(
        "CREATE TABLE tasks (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, due INTEGER, remind INTEGER, note TEXT NOT NULL DEFAULT '', priority INTEGER NOT NULL DEFAULT 0, private INTEGER NOT NULL DEFAULT 0, series INTEGER, slot INTEGER, completed INTEGER, list_id INTEGER, end INTEGER, deleted INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE series (_id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL,note TEXT NOT NULL,priority INTEGER NOT NULL,private INTEGER NOT NULL,start INTEGER NOT NULL,frequency INTEGER NOT NULL,interval INTEGER NOT NULL,until_time INTEGER,zone TEXT NOT NULL,notify INTEGER NOT NULL,cursor INTEGER NOT NULL DEFAULT 0,list_id INTEGER,minutes TEXT NOT NULL DEFAULT '')",
        "CREATE UNIQUE INDEX task_occurrence ON tasks(series,slot)",
        "CREATE TABLE lists (_id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, color INTEGER NOT NULL, icon INTEGER NOT NULL DEFAULT 0, grp TEXT NOT NULL DEFAULT '', sort INTEGER NOT NULL DEFAULT 0, pin INTEGER NOT NULL DEFAULT 0, default_kind INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE subs (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE tags (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, tag TEXT NOT NULL)",
        "CREATE UNIQUE INDEX tag_once ON tags(task, tag)",
        "CREATE TABLE reminders (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, minutes INTEGER NOT NULL, snooze INTEGER)",
        "CREATE TABLE notes (_id INTEGER PRIMARY KEY AUTOINCREMENT, list_id INTEGER, title TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '', url TEXT, created INTEGER NOT NULL, updated INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE attachments (_id INTEGER PRIMARY KEY AUTOINCREMENT, note INTEGER NOT NULL, path TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL DEFAULT 0, duration INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0)",
        "CREATE INDEX notes_list ON notes(list_id)",
        "CREATE INDEX notes_updated ON notes(updated)",
        "CREATE INDEX attachments_note ON attachments(note)",
        "PRAGMA user_version=11",
    )

    @Test fun `旧库升级后数据保留且新列可用`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        v11Ddl.forEach { driver.execute(null, it, 0, null) }
        driver.execute(null, "INSERT INTO tasks (title, created, due) VALUES ('旧任务', 1, 2)", 0, null)
        driver.execute(null, "INSERT INTO lists (name, color) VALUES ('Work', 4)", 0, null)

        LegacyMigrations.apply(driver)
        val db = Db(driver)

        val t = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
        assertEquals("旧任务", t.title)
        assertNull(t.uuid)
        assertEquals(0L, t.updated_at)
        assertEquals("Work", db.yiqi.listsQueries.selectAllLists().executeAsList().single().name)

        // 新列可写、uuid 唯一索引生效
        db.yiqi.tasksQueries.insertOneOff("新任务", "", 0, 0, 5, null, null, null, "u1", 5)
        assertFailsWith<java.sql.SQLException> {
            db.yiqi.tasksQueries.insertOneOff("重复", "", 0, 0, 6, null, null, null, "u1", 6)
        }
        // 补跑 expand 在迁移后的库上照常工作
        RecurrenceExpandSmoke(db)
    }

    @Test fun `迁移语句与基线 schema 列对齐`() {
        // 每张表迁移后各插一行全默认值，任何列错位都会在这里炸
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        v11Ddl.forEach { driver.execute(null, it, 0, null) }
        LegacyMigrations.apply(driver)
        val db = Db(driver)
        db.yiqi.listsQueries.insertList("l", 0, 0, 1L, null, 0L)
        db.yiqi.seriesQueries.insertSeries("s", "", 0, 0, 0, 1, 1, null, "UTC", 0, 0, null, "")
        db.yiqi.tasksQueries.insertOneOff("t", "", 0, 0, 0, null, null, null, null, 0)
        db.yiqi.remindersQueries.insertForTask(1, 0)
        db.yiqi.subsQueries.insertSub(1, "sub", 0, 0)
        db.yiqi.tagsQueries.insertTag(1, "tag")
        db.yiqi.notesQueries.insertNote(null, "n", "b", null, 0, 0, null, 0)
        db.yiqi.attachmentsQueries.insertAttachment(1, "p", "text/plain", 0, 0, 0)
    }
}

/** 迁移后的库上跑一遍展开冒烟：5 条实例 + 旧任务 + uuid 测试的新任务 = 7 条活任务。 */
private fun RecurrenceExpandSmoke(db: Db) {
    db.yiqi.seriesQueries.insertSeries("Repeat", "", 0, 1, 1_800_000_000_000L, 1, 1, 1_800_000_000_000L + 86_400_000L * 4, "UTC", 0, 0, null, "")
    io.github.wufei.yiqi.core.Recurrence.expand(db, 1_800_000_000_000L)
    check(db.yiqi.tasksQueries.countAliveTasks().executeAsOne() == 7L)
}
