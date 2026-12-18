@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.YiqiDatabase
import io.github.wufei.yiqi.db.memDb
import io.github.wufei.yiqi.server.ServerConfig
import io.github.wufei.yiqi.server.ServerDatabase
import io.github.wufei.yiqi.server.YiqiServer
import io.github.wufei.yiqi.sync.SyncEngine
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/**
 * Phase 5 共享业务层验收：
 * Schema v7 -> v8、项目进度 5.3、状态看板不变式、项目模板、项目关联记事、
 * Backup v17、SyncEngine 双设备同步与服务端存量库升级。
 */
class Phase5ProjectCapabilitiesTest {

    private val now = 1_800_000_000_000L

    // ------------------------------------------------------------------
    // 1. Schema v7 -> v8 迁移
    // ------------------------------------------------------------------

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

    @Test
    fun `v6 v7 user_version0 均幂等升级到 v8 且已完成任务回填 exec_status=3`() {
        for (mode in listOf("v6", "v7", "v0-v7")) {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                createV1Baseline(driver)
                val target = if (mode == "v6") 6L else 7L
                YiqiDatabase.Schema.migrate(driver, 1L, target).value
                SchemaMigrations.writeUserVersion(driver, if (mode == "v0-v7") 0L else target)
                driver.execute(
                    null,
                    "INSERT INTO projects (title, description, color, icon, status, pin, sort, created, deleted, uuid, updated_at) VALUES ('旧项目', '', 1, 0, 0, 0, 0, 10, 0, 'p-old', 10)",
                    0,
                    null,
                )
                driver.execute(
                    null,
                    "INSERT INTO tasks (title, done, created, updated_at, uuid, project_id) VALUES ('旧已完成', 1, 10, 10, 't-done', 1)",
                    0,
                    null,
                )
                driver.execute(
                    null,
                    "INSERT INTO tasks (title, done, created, updated_at, uuid, project_id) VALUES ('旧未完成', 0, 10, 10, 't-open', 1)",
                    0,
                    null,
                )

                val db = SchemaMigrations.openAndMigrate(driver, now)
                assertEquals(9L, SchemaMigrations.readUserVersion(driver), mode)
                assertEquals(9L, YiqiDatabase.Schema.version)
                assertTrue("default_view" in SchemaMigrations.tableColumns(driver, "projects"))
                assertTrue("exec_status" in SchemaMigrations.tableColumns(driver, "tasks"))
                assertTrue("follow_up_date" in SchemaMigrations.tableColumns(driver, "tasks"))
                assertTrue(SchemaMigrations.tableExists(driver, "project_notes"))
                assertTrue(SchemaMigrations.tableExists(driver, "project_templates"))

                val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().associateBy { it.uuid }
                assertEquals(3L, tasks["t-done"]!!.exec_status)
                assertEquals(0L, tasks["t-open"]!!.exec_status)
                val project = db.yiqi.projectsQueries.selectAllProjects().executeAsList().single()
                assertEquals(ProjectMath.ProjectView.LIST, project.default_view)

                assertNotNull(SchemaMigrations.openAndMigrate(driver, now + 1000))
                assertEquals(9L, SchemaMigrations.readUserVersion(driver))
            } finally {
                driver.close()
            }
        }
    }

    @Test
    fun `v11 旧库升级到 v8 继续执行 4sqm 重建 attachments 使 note 可空且 v8 新结构可用`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val v11Ddl = listOf(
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
                "PRAGMA user_version=0",
            )
            v11Ddl.forEach { driver.execute(null, it, 0, null) }
            driver.execute(
                null,
                "INSERT INTO tasks (title, done, created, due) VALUES ('旧已完成任务', 1, 10, 20)",
                0,
                null,
            )

            val db = SchemaMigrations.openAndMigrate(driver, now)
            assertEquals(9L, SchemaMigrations.readUserVersion(driver))
            val oldTask = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("旧已完成任务", oldTask.title)
            assertEquals(3L, oldTask.exec_status)

            // 4.sqm 必须已重建 attachments：note 可空，可插入只挂想法的附件
            db.yiqi.ideasQueries.insertIdea("带图想法", now, "idea-v11", now)
            val ideaId = db.yiqi.ideasQueries.selectIdeaIdByUuid("idea-v11").executeAsOne()
            db.yiqi.attachmentsQueries.insertIdeaAttachment(
                ideaId, "pic.png", "image/png", 10L, 0L, 0L, "sha-v11", "att-v11", now,
            )
            val attachment = db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().single()
            assertNull(attachment.note)
            assertEquals(ideaId, attachment.idea)

            // 6.sqm 的 subs.parent_id 可写
            db.yiqi.subsQueries.insertSubTree(
                task = oldTask._id,
                parent_id = null,
                title = "父任务",
                done = 0L,
                priority = 2L,
                sort = 1L,
                deleted = 0L,
                uuid = "sub-parent-v11",
                updated_at = now,
            )
            val parentSubId = db.yiqi.subsQueries.selectSubIdByUuid("sub-parent-v11").executeAsOne()
            db.yiqi.subsQueries.insertSubTree(
                task = oldTask._id,
                parent_id = parentSubId,
                title = "子任务",
                done = 0L,
                priority = 3L,
                sort = 2L,
                deleted = 0L,
                uuid = "sub-child-v11",
                updated_at = now,
            )
            val childSub = db.yiqi.subsQueries.selectSubIdByUuid("sub-child-v11")
                .executeAsOne().let { db.yiqi.subsQueries.selectSubById(it).executeAsOne() }
            assertEquals(parentSubId, childSub.parent_id)
            assertEquals(3L, childSub.priority)

            // v8 新表 project_notes / project_templates 可用
            val pid = ProjectActions.createProject(db, "旧库项目", color = 1L, nowMillis = now)!!
            assertEquals(ProjectMath.ProjectView.LIST, db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne().default_view)
            db.yiqi.notesQueries.insertNote(null, "旧库记事", "正文", null, now, now, "note-v11", now)
            val noteId = db.yiqi.notesQueries.selectNoteIdByUuid("note-v11").executeAsOne()
            assertNotNull(ProjectActions.linkNoteToProject(db, pid, noteId, now + 1))
            assertEquals(1, db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().size)
            assertNotNull(ProjectTemplates.saveProjectAsTemplate(db, pid, "旧库模板", nowMillis = now + 2))
            assertEquals(1, db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().size)
        } finally {
            driver.close()
        }
    }

    @Test
    fun `normalizeTaskExecStatuses 只修复异常行且不污染正常行 updated_at`() {
        val db = memDb()
        try {
            db.yiqi.tasksQueries.insertOneOff("正常完成", "", 0L, 0L, 10L, null, null, null, "t-normal-done", 777L)
            val normalId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-normal-done").executeAsOne()
            db.yiqi.tasksQueries.markCompleted(700L, 777L, normalId)

            db.yiqi.tasksQueries.insertOneOff("异常打开", "", 0L, 0L, 10L, null, null, null, "t-bad-open", 555L)
            val badOpenId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-bad-open").executeAsOne()
            db.driver.execute(null, "UPDATE tasks SET done = 0, exec_status = 3, updated_at = 555 WHERE _id = $badOpenId", 0, null)

            db.yiqi.tasksQueries.insertOneOff("异常完成", "", 0L, 0L, 10L, null, null, null, "t-bad-done", 444L)
            val badDoneId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-bad-done").executeAsOne()
            db.driver.execute(null, "UPDATE tasks SET done = 1, exec_status = 1, updated_at = 444 WHERE _id = $badDoneId", 0, null)

            val fixed = SchemaMigrations.normalizeTaskExecStatuses(db.driver)
            assertEquals(2L, fixed)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(badOpenId).executeAsOne().exec_status)
            assertEquals(555L, db.yiqi.tasksQueries.selectTaskById(badOpenId).executeAsOne().updated_at)
            assertEquals(3L, db.yiqi.tasksQueries.selectTaskById(badDoneId).executeAsOne().exec_status)
            assertEquals(444L, db.yiqi.tasksQueries.selectTaskById(badDoneId).executeAsOne().updated_at)
            val normal = db.yiqi.tasksQueries.selectTaskById(normalId).executeAsOne()
            assertEquals(3L, normal.exec_status)
            assertEquals(777L, normal.updated_at)
            assertEquals(0L, SchemaMigrations.normalizeTaskExecStatuses(db.driver))
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 2. 项目进度 5.3 与枚举模型
    // ------------------------------------------------------------------

    @Test
    fun `项目进度按主任务完成比计算 子任务进度独立 删除行不计入 nextTask 规则准确`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "进度项目", color = 1L, nowMillis = now)!!
            val doneTask = ProjectActions.addMainTask(db, pid, "已完成", due = now + 1000, nowMillis = now + 1)!!
            val subsDoneTask = ProjectActions.addMainTask(db, pid, "子任务全完但主任务未完", due = now + 500, nowMillis = now + 2)!!
            val plainOpen = ProjectActions.addMainTask(db, pid, "普通未完成", priority = 0L, nowMillis = now + 3)!!
            val deletedTask = ProjectActions.addMainTask(db, pid, "已删除", nowMillis = now + 4)!!
            ProjectActions.setMainTaskDone(db, doneTask, true, now + 10)
            val s1 = ProjectActions.addSubtask(db, subsDoneTask, "子1", nowMillis = now + 11)!!
            val s2 = ProjectActions.addSubtask(db, subsDoneTask, "子2", nowMillis = now + 12)!!
            ProjectActions.toggleSubtask(db, s1, true, now + 13)
            ProjectActions.toggleSubtask(db, s2, true, now + 14)
            val deletedSub = ProjectActions.addSubtask(db, subsDoneTask, "已删子", nowMillis = now + 15)!!
            ProjectActions.softDeleteSubtask(db, deletedSub, now + 16)
            ProjectActions.softDeleteMainTask(db, deletedTask, now + 17)

            val project = ProjectActions.selectProject(db, pid)!!
            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.project_id == pid }
            val subs = db.yiqi.subsQueries.selectAllSubs().executeAsList().groupBy { it.task }
            val summary = ProjectMath.summarizeProject(project, tasks, subs, TimeZone.UTC, now + 100)
            assertEquals(3, summary.totalTasks, "已删主任务不计入有效主任务")
            assertEquals(1, summary.doneTasks)
            assertEquals(2, summary.openTasks)
            assertTrue(kotlin.math.abs(summary.progress - (1f / 3f)) < 1e-6f)
            assertTrue(kotlin.math.abs(summary.subtaskProgress - 1f) < 1e-6f, "已删子任务不参与子任务进度")
            assertEquals(2, summary.totalSubs)
            assertEquals(2, summary.doneSubs)
            assertFalse(summary.allMainTasksDone)
            assertEquals(subsDoneTask, summary.nextTask?.task?._id)

            val p2 = ProjectActions.createProject(db, "待规划项目", color = 1L, nowMillis = now + 200)!!
            val u1 = ProjectActions.addMainTask(db, p2, "低", priority = 0L, nowMillis = now + 201)!!
            val u2 = ProjectActions.addMainTask(db, p2, "高1", priority = 3L, nowMillis = now + 202)!!
            val u3 = ProjectActions.addMainTask(db, p2, "高2", priority = 3L, nowMillis = now + 203)!!
            val summary2 = ProjectMath.summarizeProject(
                ProjectActions.selectProject(db, p2)!!,
                db.yiqi.tasksQueries.selectTasksByProject(p2).executeAsList(),
                emptyMap(),
                TimeZone.UTC,
                now + 300,
            )
            assertEquals(u2, summary2.nextTask?.task?._id)
            assertEquals(0f, summary2.progress)
            assertFalse(summary2.allMainTasksDone)
            assertNotNull(plainOpen)

            assertEquals(0f, ProjectMath.summarizeProject(ProjectActions.selectProject(db, p2)!!, emptyList(), emptyMap(), TimeZone.UTC, now).progress)
            val completed = ProjectActions.selectProject(db, p2)!!.copy(status = ProjectMath.ProjectStatus.COMPLETED)
            assertEquals(1f, ProjectMath.summarizeProject(completed, emptyList(), emptyMap(), TimeZone.UTC, now).progress)
            ProjectActions.setMainTaskDone(db, u1, true, now + 210)
            ProjectActions.setMainTaskDone(db, u2, true, now + 211)
            ProjectActions.setMainTaskDone(db, u3, true, now + 212)
            val allDoneSummary = ProjectMath.summarizeProject(
                ProjectActions.selectProject(db, p2)!!,
                db.yiqi.tasksQueries.selectTasksByProject(p2).executeAsList(),
                emptyMap(),
                TimeZone.UTC,
                now + 300,
            )
            assertEquals(1f, allDoneSummary.progress)
            assertTrue(allDoneSummary.allMainTasksDone)
            assertEquals(0, allDoneSummary.openTasks)
            assertNull(allDoneSummary.nextTask)

            assertEquals(ProjectMath.TaskExecStatus.DONE, ProjectMath.TaskExecStatus.normalize(0L, 1L))
            assertEquals(ProjectMath.TaskExecStatus.WAITING, ProjectMath.TaskExecStatus.normalize(2L, 0L))
            assertEquals(ProjectMath.TaskExecStatus.TODO, ProjectMath.TaskExecStatus.normalize(3L, 0L))
            assertEquals(ProjectMath.TaskExecStatus.TODO, ProjectMath.TaskExecStatus.normalize(99L, 0L))
            assertEquals(ProjectMath.ProjectView.KANBAN, ProjectMath.ProjectView.normalize("kanban"))
            assertEquals(ProjectMath.ProjectView.LIST, ProjectMath.ProjectView.normalize("bogus"))
            assertEquals(5, ProjectMath.ProjectView.ALL.size)
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 3. 状态看板不变式与项目视图 API
    // ------------------------------------------------------------------

    @Test
    fun `看板四状态切换与等待反馈绝不丢失排期提醒子任务且撤销精确还原`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "看板项目", color = 1L, nowMillis = now)!!
            ProjectActions.setProjectDefaultView(db, pid, "kanban", now + 1)
            assertEquals(ProjectMath.ProjectView.KANBAN, ProjectActions.selectProject(db, pid)!!.default_view)
            ProjectActions.setProjectDefaultView(db, pid, "not-a-view", now + 2)
            assertEquals(ProjectMath.ProjectView.LIST, ProjectActions.selectProject(db, pid)!!.default_view)
            ProjectActions.setProjectDefaultView(db, pid, "kanban", now + 3)

            val due = now + 86_400_000L
            val end = due + 3_600_000L
            val taskId = ProjectActions.addMainTask(
                db, pid, "等待反馈任务", note = "备注", priority = 2L,
                due = due, end = end, nowMillis = now + 10,
            )!!
            Reminds.replace(db, taskId, listOf(5, 30), now + 11)
            val subId = ProjectActions.addSubtask(db, taskId, "子任务", nowMillis = now + 12, priority = 3L)!!
            val remindersBefore = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            val subsBefore = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()

            val follow = now + 2 * 86_400_000L
            assertTrue(ProjectActions.setTaskExecStatus(db, taskId, ProjectMath.TaskExecStatus.IN_PROGRESS, now + 20))
            var t = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(1L, t.exec_status)
            assertEquals(0L, t.done)
            assertNull(t.completed)

            assertTrue(
                ProjectActions.setTaskExecStatus(
                    db, taskId, ProjectMath.TaskExecStatus.WAITING, now + 21,
                    followUpDate = follow, updateFollowUp = true,
                ),
            )
            t = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(ProjectMath.TaskExecStatus.WAITING, t.exec_status)
            assertEquals(0L, t.done)
            assertEquals(follow, t.follow_up_date)
            assertEquals(due, t.due)
            assertEquals(end, t.end)
            assertEquals(2L, t.priority)
            assertEquals(pid, t.project_id)
            assertEquals(listOf(5, 30), Reminds.load(db, taskId), "WAITING 绝不关闭或删除已有提醒")
            assertEquals(remindersBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList())
            assertEquals(subsBefore, db.yiqi.subsQueries.selectForTask(taskId).executeAsList())

            val follow2 = follow + 500L
            assertTrue(ProjectActions.setTaskFollowUpDate(db, taskId, follow2, now + 22))
            t = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(follow2, t.follow_up_date)
            assertEquals(due, t.due)
            assertEquals(end, t.end)
            assertEquals(remindersBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList())

            assertTrue(ProjectActions.setTaskExecStatus(db, taskId, ProjectMath.TaskExecStatus.DONE, now + 30))
            t = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(1L, t.done)
            assertEquals(3L, t.exec_status)
            assertEquals(now + 30, t.completed)
            assertEquals(follow2, t.follow_up_date)

            assertTrue(
                ProjectActions.setTaskExecStatus(
                    db, taskId, ProjectMath.TaskExecStatus.WAITING, now + 31,
                    followUpDate = follow, updateFollowUp = true,
                ),
            )
            t = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(0L, t.done)
            assertNull(t.completed)
            assertEquals(2L, t.exec_status)
            assertEquals(follow, t.follow_up_date)
            assertEquals(due, t.due)
            assertEquals(end, t.end)
            assertEquals(remindersBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList())

            db.yiqi.tasksQueries.markCompleted(now + 40, now + 40, taskId)
            t = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(1L, t.done)
            assertEquals(3L, t.exec_status)
            db.yiqi.tasksQueries.unmarkTask(now + 41, taskId)
            t = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(0L, t.done)
            assertEquals(0L, t.exec_status)

            assertTrue(
                ProjectActions.setTaskExecStatus(
                    db, taskId, ProjectMath.TaskExecStatus.WAITING, now + 50,
                    followUpDate = follow2, updateFollowUp = true,
                ),
            )
            val (count, undo) = TaskActions.setTasksDone(db, listOf(taskId), true, now + 60)
            assertEquals(1, count)
            assertEquals(3L, db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne().exec_status)
            assertEquals(1, TaskActions.undoBatchAction(db, undo, now + 61))
            t = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(0L, t.done)
            assertNull(t.completed)
            assertEquals(ProjectMath.TaskExecStatus.WAITING, t.exec_status)
            assertEquals(follow2, t.follow_up_date)

            assertFalse(ProjectActions.setTaskExecStatus(db, taskId, 9L, now + 70))
            assertTrue(ProjectActions.setTaskExecStatus(db, taskId, ProjectMath.TaskExecStatus.IN_PROGRESS, now + 71))
            val dupId = TaskActions.duplicateTask(db, taskId, now + 72)!!
            val dup = db.yiqi.tasksQueries.selectTaskById(dupId).executeAsOne()
            assertEquals(0L, dup.exec_status, "复制任务默认 TODO")
            assertNull(dup.follow_up_date, "复制任务默认无跟进日期")
            assertEquals(0L, dup.done)
            assertNotNull(subId)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `项目内重排与看板跨栏移动保持非目标列顺序与任务属性`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "重排项目", color = 1L, nowMillis = now)!!
            val otherPid = ProjectActions.createProject(db, "其他项目", color = 1L, nowMillis = now + 1)!!
            val due = now + 90_000_000L
            val end = due + 1_800_000L
            val t1 = ProjectActions.addMainTask(db, pid, "T1", due = due, end = end, nowMillis = now + 10)!!
            val t2 = ProjectActions.addMainTask(db, pid, "T2", nowMillis = now + 11)!!
            val t3 = ProjectActions.addMainTask(db, pid, "T3", nowMillis = now + 12)!!
            val t4 = ProjectActions.addMainTask(db, pid, "T4", nowMillis = now + 13)!!
            val tDeleted = ProjectActions.addMainTask(db, pid, "已删", nowMillis = now + 14)!!
            val tOther = ProjectActions.addMainTask(db, otherPid, "其他项目任务", nowMillis = now + 15)!!

            ProjectActions.setTaskExecStatus(db, t2, ProjectMath.TaskExecStatus.IN_PROGRESS, now + 20)
            ProjectActions.setTaskExecStatus(db, t4, ProjectMath.TaskExecStatus.WAITING, now + 21)
            ProjectActions.setTaskExecStatus(db, t1, ProjectMath.TaskExecStatus.WAITING, now + 22)
            Reminds.replace(db, t1, listOf(5, 15), now + 23)
            val subId = ProjectActions.addSubtask(db, t1, "T1 子任务", nowMillis = now + 24)!!
            ProjectActions.softDeleteMainTask(db, tDeleted, now + 25)

            ProjectActions.reorderProjectTasks(db, pid, listOf(t3, t1, t3, tOther, tDeleted), now + 30)
            val ordered = db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList()
                .sortedWith(compareBy<io.github.wufei.yiqi.db.Tasks> { it.sort }.thenBy { it._id })
            assertEquals(listOf(t3, t1, t2, t4), ordered.map { it._id })
            assertEquals(listOf(1L, 2L, 3L, 4L), ordered.map { it.sort })
            assertEquals(otherPid, db.yiqi.tasksQueries.selectTaskById(tOther).executeAsOne().project_id)
            assertEquals(1L, db.yiqi.tasksQueries.selectTaskById(tOther).executeAsOne().sort, "他项目任务不受重排影响")
            assertTrue(db.yiqi.tasksQueries.selectTaskById(tDeleted).executeAsOne().deleted > 0L)

            val beforeMove = db.yiqi.tasksQueries.selectTaskById(t1).executeAsOne()
            val remBefore = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            val subsBefore = db.yiqi.subsQueries.selectForTask(t1).executeAsList()
            val moved = ProjectActions.moveTaskInKanban(
                db, pid, t2, ProjectMath.TaskExecStatus.WAITING,
                orderedTargetColumnTaskIds = listOf(t2, t4, t1),
                nowMillis = now + 40,
                followUpDate = now + 500_000L,
                updateFollowUp = true,
            )
            assertTrue(moved)
            val t2After = db.yiqi.tasksQueries.selectTaskById(t2).executeAsOne()
            assertEquals(ProjectMath.TaskExecStatus.WAITING, t2After.exec_status)
            assertEquals(0L, t2After.done)
            assertEquals(now + 500_000L, t2After.follow_up_date)

            val afterAll = db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList()
                .sortedWith(compareBy<io.github.wufei.yiqi.db.Tasks> { it.sort }.thenBy { it._id })
            val waitingOrder = afterAll.filter { it.exec_status == ProjectMath.TaskExecStatus.WAITING }.map { it._id }
            assertEquals(listOf(t2, t4, t1), waitingOrder)
            assertEquals(ProjectMath.TaskExecStatus.TODO, afterAll.first { it._id == t3 }.exec_status)

            assertTrue(
                ProjectActions.moveTaskInKanban(
                    db, pid, t1, ProjectMath.TaskExecStatus.IN_PROGRESS,
                    orderedTargetColumnTaskIds = listOf(t1), nowMillis = now + 50,
                ),
            )
            val t1After = db.yiqi.tasksQueries.selectTaskById(t1).executeAsOne()
            assertEquals(ProjectMath.TaskExecStatus.IN_PROGRESS, t1After.exec_status)
            assertEquals(beforeMove.due, t1After.due)
            assertEquals(beforeMove.end, t1After.end)
            assertEquals(due, t1After.due)
            assertEquals(end, t1After.end)
            assertEquals(listOf(5, 15), Reminds.load(db, t1))
            assertEquals(remBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList())
            assertEquals(subsBefore, db.yiqi.subsQueries.selectForTask(t1).executeAsList())
            assertNotNull(subId)

            assertFalse(
                ProjectActions.moveTaskInKanban(
                    db, pid, tOther, ProjectMath.TaskExecStatus.WAITING,
                    emptyList(), now + 60,
                ),
            )
            assertFalse(
                ProjectActions.moveTaskInKanban(
                    db, pid, t3, 99L, emptyList(), now + 61,
                ),
            )
            assertEquals(ProjectMath.TaskExecStatus.TODO, db.yiqi.tasksQueries.selectTaskById(t3).executeAsOne().exec_status)
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 4. 项目模板
    // ------------------------------------------------------------------

    @Test
    fun `六套内置模板结构有效且关键元数据正确`() {
        assertEquals(6, ProjectTemplates.BUILT_IN.size)
        val byKey = ProjectTemplates.BUILT_IN.associateBy { it.key }
        assertEquals(
            setOf("software_dev", "client_delivery", "study_plan", "home_renovation", "travel_prep", "blank"),
            byKey.keys,
        )
        val dev = byKey["software_dev"]!!
        assertEquals("软件开发", dev.title)
        assertEquals(ProjectMath.ProjectView.KANBAN, dev.payload.defaultView)
        assertTrue(dev.payload.tasks.any { it.title.contains("需求评审") })
        assertTrue(dev.payload.tasks.any { it.title.contains("研发") })
        assertTrue(dev.payload.tasks.any { it.title.contains("测试") || it.title.contains("上线") })
        val offsets = dev.payload.tasks.mapNotNull { it.dayOffset }.toSet()
        assertTrue(setOf(1, 3, 5, 7).all { it in offsets })
        assertTrue(dev.payload.tasks.any { task -> task.subtasks.any { it.children.isNotEmpty() } })

        val delivery = byKey["client_delivery"]!!
        assertTrue(delivery.payload.tasks.any { it.execStatus == ProjectMath.TaskExecStatus.WAITING })
        assertTrue(delivery.payload.tasks.any { it.title.contains("需求确认") })
        assertTrue(delivery.payload.tasks.any { it.title.contains("演示") })
        assertTrue(delivery.payload.tasks.any { it.title.contains("尾款") || it.title.contains("归档") })

        val study = byKey["study_plan"]!!
        assertEquals(ProjectMath.ProjectView.LIST, study.payload.defaultView)
        assertTrue(study.payload.tasks.any { it.title.contains("大纲") })
        assertTrue(study.payload.tasks.any { it.title.contains("练习") })
        assertTrue(study.payload.tasks.any { it.title.contains("复盘") })

        assertTrue(byKey["home_renovation"]!!.payload.tasks.isNotEmpty())
        assertTrue(byKey["travel_prep"]!!.payload.tasks.any { it.subtasks.isNotEmpty() })
        assertTrue(byKey["blank"]!!.payload.tasks.isEmpty())

        for (tpl in ProjectTemplates.BUILT_IN) {
            val restored = ProjectTemplates.parsePayload(ProjectTemplates.encodePayload(tpl.payload))
            assertEquals(tpl.payload.tasks.size, restored.tasks.size, tpl.key)
            assertEquals(tpl.payload.defaultView, restored.defaultView, tpl.key)
            assertEquals(tpl.payload.targetDayOffset, restored.targetDayOffset, tpl.key)
        }
    }

    @Test
    fun `保存模板过滤已删项清零完成态不保留原UUID并保留多级深子树`() {
        val db = memDb()
        try {
            val targetDate = TaskTime.localDateOf(now, TimeZone.UTC).plus(DatePeriod(days = 1))
            val pid = ProjectActions.createProject(
                db, "源项目", "源描述", color = 0xFF112233L, icon = 2L,
                targetDate = targetDate.year * 10000L + targetDate.monthNumber * 100L + targetDate.dayOfMonth,
                nowMillis = now,
            )!!
            ProjectActions.setProjectDefaultView(db, pid, ProjectMath.ProjectView.KANBAN, now + 1)

            val doneTask = ProjectActions.addMainTask(db, pid, "已完成任务", due = now + 86_400_000L, nowMillis = now + 2)!!
            ProjectActions.setMainTaskDone(db, doneTask, true, now + 3)
            val waitingTask = ProjectActions.addMainTask(
                db, pid, "等待任务", note = "等待备注", priority = 2L,
                due = now + 86_400_000L, end = now + 86_400_000L + 90 * 60_000L, nowMillis = now + 4,
            )!!
            ProjectActions.setTaskExecStatus(
                db, waitingTask, ProjectMath.TaskExecStatus.WAITING, now + 5,
                followUpDate = now + 999_000L, updateFollowUp = true,
            )
            Reminds.replace(db, waitingTask, listOf(15, 5), now + 6)
            val deletedTask = ProjectActions.addMainTask(db, pid, "已删任务", nowMillis = now + 7)!!
            ProjectActions.softDeleteMainTask(db, deletedTask, now + 8)

            val rootSub = ProjectActions.addSubtask(db, waitingTask, "根子任务", nowMillis = now + 10, priority = 2L, parentId = null)!!
            var parentSub = rootSub
            var lastSub = rootSub
            for (i in 1..300) {
                lastSub = ProjectActions.addSubtask(
                    db, waitingTask, "第${i}层子任务", nowMillis = now + 10 + i,
                    parentId = parentSub, priority = if (i % 2 == 0) 2L else 0L,
                )!!
                parentSub = lastSub
            }
            val deletedSub = ProjectActions.addSubtask(db, waitingTask, "已删子任务", nowMillis = now + 500)!!
            ProjectActions.softDeleteSubtask(db, deletedSub, now + 501)
            val unrelatedSub = ProjectActions.addSubtask(db, waitingTask, "无关子任务", nowMillis = now + 502)!!

            val allTaskUuids = db.yiqi.tasksQueries.selectAllTasks().executeAsList().mapNotNull { it.uuid }
            val allSubUuids = db.yiqi.subsQueries.selectAllSubs().executeAsList().mapNotNull { it.uuid }

            val templateId = ProjectTemplates.saveProjectAsTemplate(
                db, pid, "  我的模板  ", "模板描述", now + 1000, uuid = "tpl-fixed-uuid",
            )!!
            val row = db.yiqi.project_templatesQueries.selectProjectTemplateById(templateId).executeAsOne()
            assertEquals("我的模板", row.title)
            assertEquals("模板描述", row.description)
            assertEquals(0xFF112233L, row.color)
            assertEquals(2L, row.icon)
            assertEquals("tpl-fixed-uuid", row.uuid)
            assertFalse(row.payload_json.contains("\"uuid\""), "模板不得包含任何原始 UUID 字段")
            for (u in allTaskUuids + allSubUuids) {
                assertFalse(row.payload_json.contains(u), "模板 JSON 不得包含原始 UUID $u")
            }

            val payload = ProjectTemplates.parsePayload(row.payload_json)
            assertEquals(ProjectMath.ProjectView.KANBAN, payload.defaultView)
            assertEquals(1, payload.targetDayOffset)
            assertEquals(2, payload.tasks.size, "已删任务不进入模板")
            assertTrue(payload.tasks.none { it.title == "已删任务" })
            val doneItem = payload.tasks.first { it.title == "已完成任务" }
            assertEquals(ProjectMath.TaskExecStatus.TODO, doneItem.execStatus, "已完成任务在模板中归为 TODO")
            val waitItem = payload.tasks.first { it.title == "等待任务" }
            assertEquals(ProjectMath.TaskExecStatus.WAITING, waitItem.execStatus)
            assertEquals(1, waitItem.dayOffset)
            assertEquals(90, waitItem.durationMinutes)
            assertEquals(listOf(5, 15), waitItem.reminderMinutes)
            assertEquals(2, waitItem.priority)
            var depth = 0
            var current = waitItem.subtasks.first { it.title == "根子任务" }
            while (current.children.isNotEmpty()) {
                current = current.children.first()
                depth++
            }
            assertEquals(300, depth)
            assertEquals("第300层子任务", current.title)
            assertTrue(waitItem.subtasks.none { it.title == "已删子任务" })
            assertTrue(waitItem.subtasks.any { it.title == "无关子任务" })
            assertNotNull(unrelatedSub)
            assertNotNull(lastSub)

            assertNull(ProjectTemplates.saveProjectAsTemplate(db, pid, "   ", nowMillis = now + 2000))
            ProjectActions.deleteProject(db, pid, deleteTasks = true, nowMillis = now + 3000)
            assertNull(ProjectTemplates.saveProjectAsTemplate(db, pid, "已删项目模板", nowMillis = now + 3001))

            val summaries = ProjectTemplates.listUserTemplates(db)
            assertEquals(1, summaries.size)
            assertEquals("我的模板", summaries.single().template.title)
            assertEquals(2, summaries.single().taskCount)
            assertTrue(summaries.single().subtaskCount >= 302)
            assertTrue(summaries.single().hasReminders)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `从模板创建项目生成全新UUID保留多级子任务与相对日期且可选提醒`() {
        val db = memDb()
        try {
            val zone = TimeZone.of("America/New_York")
            val anchor = LocalDate(2026, 3, 7)
            val payload = ProjectTemplates.TemplatePayload(
                defaultView = ProjectMath.ProjectView.KANBAN,
                targetDayOffset = 2,
                tasks = listOf(
                    ProjectTemplates.TemplateTaskItem(
                        title = "DST 任务",
                        note = "跨越夏令时",
                        priority = 3L,
                        execStatus = ProjectMath.TaskExecStatus.IN_PROGRESS,
                        dayOffset = 2,
                        startHour = 9,
                        startMinute = 30,
                        durationMinutes = 90,
                        reminderMinutes = listOf(30, 15, 30),
                        sort = 1L,
                        subtasks = listOf(
                            ProjectTemplates.TemplateSubItem(
                                title = "一级", priority = 2L, sort = 1L,
                                children = listOf(
                                    ProjectTemplates.TemplateSubItem(
                                        title = "二级", priority = 0L, sort = 2L,
                                        children = listOf(ProjectTemplates.TemplateSubItem("三级", 3L, 3L)),
                                    ),
                                ),
                            ),
                            ProjectTemplates.TemplateSubItem("兄弟", 0L, 2L),
                        ),
                    ),
                    ProjectTemplates.TemplateTaskItem(
                        title = "待规划任务",
                        priority = 0L,
                        execStatus = ProjectMath.TaskExecStatus.WAITING,
                        dayOffset = null,
                        reminderMinutes = listOf(0),
                        sort = 2L,
                        subtasks = listOf(ProjectTemplates.TemplateSubItem("待规划子任务", 0L, 1L)),
                    ),
                ),
            )

            val projectId = ProjectTemplates.createProjectFromTemplate(
                db = db,
                payload = payload,
                title = "  新项目  ",
                description = "来自模板",
                color = 0xFF445566L,
                icon = 3L,
                anchorDate = anchor,
                zone = zone,
                copyReminders = true,
                nowMillis = now,
            )!!
            val project = ProjectActions.selectProject(db, projectId)!!
            assertEquals("新项目", project.title)
            assertEquals(0xFF445566L, project.color)
            assertEquals(3L, project.icon)
            assertEquals(ProjectMath.ProjectView.KANBAN, project.default_view)
            assertEquals(20260309L, project.target_date)
            assertFalse(project.uuid.isNullOrBlank())
            assertEquals(1, db.yiqi.projectsQueries.selectAllProjects().executeAsList().size)

            val tasks = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
            assertEquals(2, tasks.size)
            val scheduled = tasks.first { it.title == "DST 任务" }
            val expectedDue = LocalDateTime(2026, 3, 9, 9, 30).toInstant(zone).toEpochMilliseconds()
            assertEquals(expectedDue, scheduled.due)
            assertEquals(expectedDue + 90 * 60_000L, scheduled.end)
            assertEquals(0L, scheduled.done)
            assertNull(scheduled.completed)
            assertEquals(ProjectMath.TaskExecStatus.IN_PROGRESS, scheduled.exec_status)
            assertEquals(3L, scheduled.priority)
            assertEquals(listOf(15, 30), Reminds.load(db, scheduled._id))
            val scheduledReminders = db.yiqi.remindersQueries.selectForTask(scheduled._id).executeAsList()
            assertTrue(scheduledReminders.all { !it.uuid.isNullOrBlank() })
            assertTrue(scheduledReminders.all { it.snooze == null })

            val unscheduled = tasks.first { it.title == "待规划任务" }
            assertNull(unscheduled.due)
            assertNull(unscheduled.end)
            assertEquals(ProjectMath.TaskExecStatus.WAITING, unscheduled.exec_status)
            assertTrue(Reminds.load(db, unscheduled._id).isEmpty())

            val scheduledSubs = db.yiqi.subsQueries.selectForTask(scheduled._id).executeAsList()
            assertEquals(4, scheduledSubs.size)
            val rootSub = scheduledSubs.first { it.title == "一级" }
            assertNull(rootSub.parent_id)
            val second = scheduledSubs.first { it.title == "二级" }
            assertEquals(rootSub._id, second.parent_id)
            val third = scheduledSubs.first { it.title == "三级" }
            assertEquals(second._id, third.parent_id)
            assertEquals(3L, third.priority)
            assertEquals(3L, third.sort)
            assertTrue(scheduledSubs.all { it.done == 0L && !it.uuid.isNullOrBlank() })
            assertEquals(4, scheduledSubs.mapNotNull { it.uuid }.toSet().size)
            val unscheduledSubs = db.yiqi.subsQueries.selectForTask(unscheduled._id).executeAsList()
            assertEquals(1, unscheduledSubs.size)
            assertNull(unscheduledSubs.single().parent_id)

            val projectId2 = ProjectTemplates.createProjectFromTemplate(
                db = db,
                payload = payload,
                title = "不复制提醒",
                color = 1L,
                anchorDate = anchor,
                zone = zone,
                copyReminders = false,
                nowMillis = now + 100,
            )!!
            val tasks2 = db.yiqi.tasksQueries.selectTasksByProject(projectId2).executeAsList()
            val scheduled2 = tasks2.first { it.title == "DST 任务" }
            assertNotNull(scheduled2.due)
            assertTrue(Reminds.load(db, scheduled2._id).isEmpty())
            val allRemindersForProject2 = tasks2.flatMap {
                db.yiqi.remindersQueries.selectForTask(it._id).executeAsList()
            }
            assertTrue(allRemindersForProject2.isEmpty(), "copyReminders=false 必须 0 提醒")

            val uuidTasks = (tasks + tasks2).mapNotNull { it.uuid }
            assertTrue(uuidTasks.size == uuidTasks.toSet().size)
            assertNotEquals(project.uuid, ProjectActions.selectProject(db, projectId2)!!.uuid)
            val allSubUuids = (scheduledSubs + unscheduledSubs + tasks2.flatMap {
                db.yiqi.subsQueries.selectForTask(it._id).executeAsList()
            }).mapNotNull { it.uuid }
            assertTrue(allSubUuids.size == allSubUuids.toSet().size)

            val dev = ProjectTemplates.BUILT_IN.first { it.key == "software_dev" }
            val devProjectId = ProjectTemplates.createProjectFromTemplate(
                db = db, template = dev, anchorDate = anchor, zone = zone,
                copyReminders = false, nowMillis = now + 200,
            )!!
            val devProject = ProjectActions.selectProject(db, devProjectId)!!
            assertEquals("软件开发", devProject.title)
            assertEquals(ProjectMath.ProjectView.KANBAN, devProject.default_view)
            assertEquals(20260314L, devProject.target_date)
            assertEquals(4, db.yiqi.tasksQueries.selectTasksByProject(devProjectId).executeAsList().size)

            val savedId = ProjectTemplates.saveProjectAsTemplate(
                db, devProjectId, "开发模板", "", now + 300, zone = zone,
            )!!
            val savedRow = db.yiqi.project_templatesQueries.selectProjectTemplateById(savedId).executeAsOne()
            val fromSavedId = ProjectTemplates.createProjectFromTemplate(
                db = db, template = savedRow, anchorDate = LocalDate(2026, 5, 1), zone = zone,
                copyReminders = true, nowMillis = now + 400,
            )!!
            assertEquals("开发模板", ProjectActions.selectProject(db, fromSavedId)!!.title)
            assertEquals(ProjectMath.ProjectView.KANBAN, ProjectActions.selectProject(db, fromSavedId)!!.default_view)

            val blank = ProjectTemplates.BUILT_IN.first { it.key == "blank" }
            val blankId = ProjectTemplates.createProjectFromTemplate(
                db = db, template = blank, anchorDate = anchor, nowMillis = now + 500,
            )!!
            assertTrue(db.yiqi.tasksQueries.selectTasksByProject(blankId).executeAsList().isEmpty())

            assertTrue(ProjectTemplates.deleteUserTemplate(db, savedId, now + 600))
            assertFalse(ProjectTemplates.deleteUserTemplate(db, savedId, now + 601))
            assertTrue(ProjectTemplates.listUserTemplates(db).none { it.template._id == savedId })
            assertTrue(ProjectTemplates.restoreUserTemplate(db, savedId, now + 602))
            assertTrue(ProjectTemplates.listUserTemplates(db).any { it.template._id == savedId })
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 5. 项目关联记事
    // ------------------------------------------------------------------

    @Test
    fun `关联记事解除重关联与项目删除恢复联动且原记事附件完好`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "关联项目", color = 1L, nowMillis = now)!!
            db.yiqi.notesQueries.insertNote(null, "已有记事", "正文", null, now, now, "note-existing", now)
            val noteId = db.yiqi.notesQueries.selectNoteIdByUuid("note-existing").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(
                noteId, "pic.png", "image/png", 10L, 0L, 0L, "sha-pic", "att-existing", now,
            )

            val linkId = ProjectActions.linkNoteToProject(db, pid, noteId, now + 1)!!
            assertEquals(linkId, ProjectActions.linkNoteToProject(db, pid, noteId, now + 2), "重复关联幂等")
            assertEquals(1, db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().size)
            assertEquals(listOf(noteId), ProjectActions.selectLinkedNotesForProject(db, pid).map { it._id })
            assertEquals(listOf(pid), ProjectActions.selectLinkedProjectsForNote(db, noteId).map { it._id })

            assertTrue(ProjectActions.unlinkNoteFromProject(db, pid, noteId, now + 3))
            assertFalse(ProjectActions.unlinkNoteFromProject(db, pid, noteId, now + 4))
            assertTrue(ProjectActions.selectLinkedNotesForProject(db, pid).isEmpty())
            assertTrue(ProjectActions.selectLinkedProjectsForNote(db, noteId).isEmpty())
            val noteAfterUnlink = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteId }
            assertEquals(0L, noteAfterUnlink.deleted)
            assertEquals("已有记事", noteAfterUnlink.title)
            val attachmentsAfterUnlink = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList()
            assertEquals(listOf("pic.png"), attachmentsAfterUnlink.map { it.path })
            assertEquals("sha-pic", attachmentsAfterUnlink.single().sha256)

            val revivedId = ProjectActions.linkNoteToProject(db, pid, noteId, now + 5)
            assertEquals(linkId, revivedId)
            assertEquals(1, db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().size)
            assertEquals(0L, db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().single().deleted)
            assertEquals(listOf(noteId), ProjectActions.selectLinkedNotesForProject(db, pid).map { it._id })

            val newNoteId = ProjectActions.createNoteForProject(
                db, pid, "项目新记事", body = "**Markdown**",
                listId = 999_999L, bodyFormat = "markdown", nowMillis = now + 6,
            )!!
            val newNote = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == newNoteId }
            assertEquals("项目新记事", newNote.title)
            assertEquals("markdown", newNote.body_format)
            val unfiled = db.yiqi.listsQueries.selectAllLists().executeAsList()
                .single { it.uuid == SchemaMigrations.UNFILED_LIST_UUID }
            assertEquals(unfiled._id, newNote.list_id)
            assertEquals(0L, newNote.deleted)
            val linkedIds = ProjectActions.selectLinkedNotesForProject(db, pid).map { it._id }
            assertTrue(noteId in linkedIds && newNoteId in linkedIds)
            db.yiqi.notesQueries.setNotePin(1L, now + 7, noteId)
            assertEquals(noteId, ProjectActions.selectLinkedNotesForProject(db, pid).first()._id)

            val deleteAt = now + 100
            ProjectActions.deleteProject(db, pid, deleteTasks = true, nowMillis = deleteAt)
            assertTrue(db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().all { it.deleted == deleteAt })
            val noteStillAlive = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteId }
            assertEquals(0L, noteStillAlive.deleted)
            assertEquals(1, db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().size)
            assertTrue(ProjectActions.selectLinkedNotesForProject(db, pid).isEmpty())

            ProjectActions.restoreProject(db, pid, restoreDeletedTasks = true, nowMillis = now + 200)
            assertTrue(db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().all { it.deleted == 0L })
            assertEquals(setOf(noteId, newNoteId), ProjectActions.selectLinkedNotesForProject(db, pid).map { it._id }.toSet())

            val deletedProjectId = ProjectActions.createProject(db, "已删", color = 1L, nowMillis = now + 201)!!
            ProjectActions.deleteProject(db, deletedProjectId, false, now + 202)
            assertNull(ProjectActions.linkNoteToProject(db, deletedProjectId, noteId, now + 203))
            db.yiqi.notesQueries.insertNote(null, "已删记事", "", null, now, now, "note-deleted", now + 204)
            val deletedNoteId = db.yiqi.notesQueries.selectNoteIdByUuid("note-deleted").executeAsOne()
            db.yiqi.notesQueries.softDeleteNote(now + 205, now + 205, deletedNoteId)
            assertNull(ProjectActions.linkNoteToProject(db, pid, deletedNoteId, now + 206))
            assertNull(ProjectActions.createNoteForProject(db, deletedProjectId, "无法新建", nowMillis = now + 207))

            assertFailsWith<java.sql.SQLException> {
                db.yiqi.project_notesQueries.insertProjectNote(pid, noteId, now, "dup-link-uuid", now)
            }
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `TrashAutoPurge 清理过期关联行与模板且不误删原记事或未过期项`() {
        val db = memDb()
        try {
            val day = 24L * 60L * 60L * 1000L
            val expiredAt = now - 31 * day
            val recentAt = now - 2 * day

            val keepNoteId = ImportantNoteHelper.insertNote(db, "保留记事", "n-keep", now)
            val expiredProjectId = ProjectActions.createProject(db, "过期项目", color = 1L, nowMillis = expiredAt)!!
            assertNotNull(ProjectActions.linkNoteToProject(db, expiredProjectId, keepNoteId, expiredAt, uuid = "pn-for-expired-project"))
            db.yiqi.projectsQueries.softDeleteProject(expiredAt, expiredAt, expiredProjectId)

            val aliveProjectId = ProjectActions.createProject(db, "活项目", color = 1L, nowMillis = now - 40 * day)!!
            val expiredNoteId = ImportantNoteHelper.insertNote(db, "过期记事", "n-expired", expiredAt)
            assertNotNull(ProjectActions.linkNoteToProject(db, aliveProjectId, expiredNoteId, expiredAt, uuid = "pn-for-expired-note"))
            db.yiqi.notesQueries.softDeleteNote(expiredAt, expiredAt, expiredNoteId)

            assertNotNull(ProjectActions.linkNoteToProject(db, aliveProjectId, keepNoteId, expiredAt, uuid = "pn-expired-row"))
            val expiredRow = db.yiqi.project_notesQueries.selectProjectNoteByPair(aliveProjectId, keepNoteId).executeAsOne()
            db.yiqi.project_notesQueries.softDeleteProjectNote(expiredAt, expiredAt, expiredRow._id)

            db.yiqi.project_templatesQueries.insertProjectTemplate("过期模板", "", 1L, 0L, "{}", expiredAt, "tpl-expired", expiredAt)
            val expiredTemplateId = db.yiqi.project_templatesQueries.selectProjectTemplateIdByUuid("tpl-expired").executeAsOne()
            db.yiqi.project_templatesQueries.softDeleteProjectTemplate(expiredAt, expiredAt, expiredTemplateId)
            db.yiqi.project_templatesQueries.insertProjectTemplate("活跃模板", "", 1L, 0L, "{}", now, "tpl-alive", now)
            db.yiqi.project_templatesQueries.insertProjectTemplate("最近删除模板", "", 1L, 0L, "{}", recentAt, "tpl-recent", recentAt)
            val recentTemplateId = db.yiqi.project_templatesQueries.selectProjectTemplateIdByUuid("tpl-recent").executeAsOne()
            db.yiqi.project_templatesQueries.softDeleteProjectTemplate(recentAt, recentAt, recentTemplateId)

            val result = TrashAutoPurge.purgeExpired(db, nowMillis = now)
            assertEquals(1, result.purgedProjects)
            assertEquals(1, result.purgedNotes)
            assertNull(ProjectActions.selectProject(db, expiredProjectId))
            assertTrue(db.yiqi.notesQueries.selectAllNotes().executeAsList().none { it._id == expiredNoteId })
            assertTrue(db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().none {
                it.uuid == "pn-for-expired-project" || it.uuid == "pn-for-expired-note" || it.uuid == "pn-expired-row"
            })
            val keptNote = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == keepNoteId }
            assertEquals(0L, keptNote.deleted)
            assertNotNull(ProjectActions.selectProject(db, aliveProjectId))
            assertTrue(db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().none { it.uuid == "tpl-expired" })
            assertTrue(db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().any { it.uuid == "tpl-alive" })
            assertTrue(db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().any { it.uuid == "tpl-recent" })
            assertEquals(0, ProjectActions.selectLinkedNotesForProject(db, aliveProjectId).size)

            val empty = TrashAutoPurge.purgeExpired(db, nowMillis = now + 1)
            assertEquals(TrashAutoPurge.Result(0, 0, 0, 0, 0, 0), empty)
        } finally {
            db.driver.close()
        }
    }

    private object ImportantNoteHelper {
        fun insertNote(db: Db, title: String, uuid: String, created: Long): Long {
            db.yiqi.notesQueries.insertNote(null, title, "正文", null, created, created, uuid, created)
            return db.yiqi.notesQueries.selectNoteIdByUuid(uuid).executeAsOne()
        }
    }

    // ------------------------------------------------------------------
    // 6. Backup v17
    // ------------------------------------------------------------------

    @Test
    fun `Backup v17 全量往返保留新字段关联与模板`() {
        assertEquals(19L, Backup.SCHEMA)
        assertTrue("project_notes" in Backup.TABLES && "project_templates" in Backup.TABLES)
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(
                db, "备份项目", "描述", color = 0xFF225588L, icon = 1L,
                targetDate = 20261231L, nowMillis = now,
            )!!
            ProjectActions.setProjectDefaultView(db, pid, ProjectMath.ProjectView.KANBAN, now + 1)
            val taskId = ProjectActions.addMainTask(
                db, pid, "备份主任务", "备注", priority = 2L,
                due = now + 86_400_000L, end = now + 86_400_000L + 3_600_000L, nowMillis = now + 2,
            )!!
            ProjectActions.setTaskExecStatus(
                db, taskId, ProjectMath.TaskExecStatus.WAITING, now + 3,
                followUpDate = now + 555_000L, updateFollowUp = true,
            )
            Reminds.replace(db, taskId, listOf(15, 5), now + 4)
            ProjectActions.addSubtask(db, taskId, "备份子任务", nowMillis = now + 5, priority = 3L)
            val noteId = ProjectActions.createNoteForProject(
                db, pid, "备份记事", body = "**md**", bodyFormat = "markdown", nowMillis = now + 6,
            )!!
            ProjectActions.linkNoteToProject(db, pid, noteId, now + 7, uuid = "backup-link-uuid")
            val sourceLinkUuid = db.yiqi.project_notesQueries.selectProjectNoteByPair(pid, noteId).executeAsOne().uuid!!
            val templateId = ProjectTemplates.saveProjectAsTemplate(
                db, pid, "备份模板", "模板描述", now + 8, uuid = "backup-template-uuid",
            )!!
            db.yiqi.notesQueries.updateNote(
                title = "备份记事", body = "**md**", updated = now + 9, updated_at = now + 8, _id = noteId,
            )

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db)
            val bytes = out.toByteArray()
            val jsonText = readDataJsonFromZip(bytes)
            val root = Json.parseToJsonElement(jsonText).jsonObject
            assertEquals(19L, root["schema"]!!.jsonPrimitive.longOrNull!!)
            val tables = root["tables"]!!.jsonObject
            val exportedProject = tables["projects"]!!.jsonArray.single().jsonObject
            assertEquals("kanban", exportedProject["default_view"]!!.jsonPrimitive.content)
            val exportedTask = tables["tasks"]!!.jsonArray.single().jsonObject
            assertEquals(2L, exportedTask["exec_status"]!!.jsonPrimitive.longOrNull!!)
            assertEquals(now + 555_000L, exportedTask["follow_up_date"]!!.jsonPrimitive.longOrNull!!)
            assertEquals(1, tables["project_notes"]!!.jsonArray.size)
            assertEquals(1, tables["project_templates"]!!.jsonArray.size)

            val db2 = memDb()
            val mediaDir = File(System.getProperty("java.io.tmpdir"), "yiqi-p5-backup-" + System.nanoTime()).apply { mkdirs() }
            try {
                val res = Backup.importFrom(bytes, db2, mediaDir)
                assertEquals(1, res.projects)
                assertEquals(1, res.tasks)
                assertEquals(1, res.notes)
                val restoredProject = db2.yiqi.projectsQueries.selectAllProjects().executeAsList().single()
                assertEquals("kanban", restoredProject.default_view)
                val restoredTask = db2.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
                assertEquals(ProjectMath.TaskExecStatus.WAITING, restoredTask.exec_status)
                assertEquals(now + 555_000L, restoredTask.follow_up_date)
                assertEquals(now + 86_400_000L + 3_600_000L, restoredTask.end)
                assertEquals(listOf(5, 15), Reminds.load(db2, restoredTask._id))
                val restoredNote = db2.yiqi.notesQueries.selectAllNotes().executeAsList().single()
                assertEquals("markdown", restoredNote.body_format)
                val restoredLink = db2.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().single()
                assertEquals(sourceLinkUuid, restoredLink.uuid)
                assertEquals(restoredProject._id, restoredLink.project_id)
                assertEquals(restoredNote._id, restoredLink.note_id)
                val restoredTemplate = db2.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().single()
                assertTrue(templateId > 0)
                assertEquals("backup-template-uuid", restoredTemplate.uuid)
                assertEquals("备份模板", restoredTemplate.title)
                assertEquals(
                    ProjectTemplates.parsePayload(db.yiqi.project_templatesQueries.selectProjectTemplateById(templateId).executeAsOne().payload_json),
                    ProjectTemplates.parsePayload(restoredTemplate.payload_json),
                )
            } finally {
                mediaDir.deleteRecursively()
                db2.driver.close()
            }
        } finally {
            db.driver.close()
        }
    }

    private fun readDataJsonFromZip(bytes: ByteArray): String {
        ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "data.json") return String(zip.readBytes(), Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        error("missing data.json")
    }

    @Test
    fun `schema16 旧备份导入 v17 安全落默认值并强制 done 与 exec_status 一致`() {
        val db = memDb()
        val legacy = """
            {
              "app":"yiqi","format":1,"schema":16,"exported":1800000000000,
              "tables":{
                "projects":[{"_id":1,"title":"旧项目","description":"","color":1,"icon":0,"target_date":null,"status":0,"pin":0,"sort":0,"created":100,"deleted":0,"uuid":"p-v16","updated_at":100}],
                "tasks":[
                  {"_id":1,"title":"旧完成","done":1,"created":100,"due":200,"end":null,"note":"","priority":0,"completed":150,"list_id":null,"project_id":1,"sort":0,"deleted":0,"uuid":"t-v16-done","updated_at":200},
                  {"_id":2,"title":"旧未完成","done":0,"created":100,"due":300,"end":null,"note":"","priority":0,"completed":null,"list_id":null,"project_id":1,"sort":1,"deleted":0,"uuid":"t-v16-open","updated_at":200},
                  {"_id":3,"title":"矛盾行","done":0,"created":100,"due":300,"end":null,"note":"","priority":0,"completed":null,"list_id":null,"project_id":1,"sort":2,"deleted":0,"uuid":"t-v16-contradict","updated_at":200,"exec_status":3}
                ],
                "notes":[{"_id":1,"list_id":null,"title":"旧记事","body":"","url":null,"created":100,"updated":100,"deleted":0,"uuid":"n-v16","updated_at":100,"body_format":"plain","pin":0}]
              }
            }
        """.trimIndent()
        val mediaDir = File(System.getProperty("java.io.tmpdir"), "yiqi-p5-oldbak-" + System.nanoTime()).apply { mkdirs() }
        try {
            val res = Backup.importFrom(legacy.toByteArray(), db, mediaDir)
            assertEquals(1, res.projects)
            assertEquals(3, res.tasks)
            val project = db.yiqi.projectsQueries.selectAllProjects().executeAsList().single()
            assertEquals(ProjectMath.ProjectView.LIST, project.default_view)
            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().associateBy { it.uuid }
            assertEquals(3L, tasks["t-v16-done"]!!.exec_status)
            assertEquals(0L, tasks["t-v16-open"]!!.exec_status)
            assertEquals(0L, tasks["t-v16-contradict"]!!.exec_status)
            assertNull(tasks["t-v16-done"]!!.follow_up_date)
            assertTrue(db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().isEmpty())
            assertTrue(db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().isEmpty())
            assertFalse(tasks["t-v16-done"]!!.uuid.isNullOrBlank())
        } finally {
            mediaDir.deleteRecursively()
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 7. Server 存量库升级 + 双设备真实同步
    // ------------------------------------------------------------------

    @Test
    fun `服务端存量数据库幂等升级补列补表并一次性回填 exec_status`() {
        val dir = Files.createTempDirectory("yiqi-p5-server-upgrade-").toFile()
        try {
            Files.createDirectories(dir.toPath())
            val dbFile = File(dir, "yiqi-server.db")
            DriverManager.getConnection("jdbc:sqlite:" + dbFile.absolutePath).use { conn ->
                conn.createStatement().use { st ->
                    st.execute(
                        "CREATE TABLE projects (account_id TEXT NOT NULL, uuid TEXT NOT NULL, server_seq INTEGER NOT NULL, updated_at INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0, title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', color INTEGER NOT NULL, icon INTEGER NOT NULL DEFAULT 0, target_date INTEGER, status INTEGER NOT NULL DEFAULT 0, pin INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, PRIMARY KEY (account_id, uuid))",
                    )
                    st.execute(
                        "CREATE TABLE tasks (account_id TEXT NOT NULL, uuid TEXT NOT NULL, server_seq INTEGER NOT NULL, updated_at INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, due INTEGER, \"end\" INTEGER, note TEXT NOT NULL DEFAULT '', priority INTEGER NOT NULL DEFAULT 0, completed INTEGER, list_uuid TEXT, remind INTEGER, private INTEGER NOT NULL DEFAULT 0, project_uuid TEXT, sort INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (account_id, uuid))",
                    )
                    st.execute(
                        "INSERT INTO projects (account_id, uuid, server_seq, updated_at, deleted, title, color, created) VALUES ('acc', 'p-old', 1, 10, 0, '旧项目', 1, 10)",
                    )
                    st.execute(
                        "INSERT INTO tasks (account_id, uuid, server_seq, updated_at, deleted, title, done, created) VALUES ('acc', 't-old-done', 2, 10, 0, '旧完成任务', 1, 10)",
                    )
                }
            }

            ServerDatabase(dir.toPath()).use { database ->
                database.inRead { conn ->
                    val projectCols = conn.createStatement().use { st ->
                        st.executeQuery("PRAGMA table_info(projects)").use { rs ->
                            val cols = HashSet<String>()
                            while (rs.next()) cols += rs.getString(2)
                            cols
                        }
                    }
                    assertTrue("default_view" in projectCols)
                    val taskCols = conn.createStatement().use { st ->
                        st.executeQuery("PRAGMA table_info(tasks)").use { rs ->
                            val cols = HashSet<String>()
                            while (rs.next()) cols += rs.getString(2)
                            cols
                        }
                    }
                    assertTrue("exec_status" in taskCols && "follow_up_date" in taskCols)
                    conn.createStatement().use { st ->
                        st.executeQuery("SELECT exec_status FROM tasks WHERE uuid = 't-old-done'").use { rs ->
                            assertTrue(rs.next())
                            assertEquals(3, rs.getInt(1))
                        }
                        st.executeQuery("SELECT default_view FROM projects WHERE uuid = 'p-old'").use { rs ->
                            assertTrue(rs.next())
                            assertEquals("list", rs.getString(1))
                        }
                        st.executeQuery("SELECT name FROM sqlite_master WHERE type='table' AND name IN ('project_notes','project_templates')").use { rs ->
                            val names = HashSet<String>()
                            while (rs.next()) names += rs.getString(1)
                            assertEquals(setOf("project_notes", "project_templates"), names)
                        }
                        st.executeQuery("SELECT name FROM sqlite_master WHERE type='index' AND name IN ('idx_project_notes_seq','idx_project_templates_seq')").use { rs ->
                            val names = HashSet<String>()
                            while (rs.next()) names += rs.getString(1)
                            assertEquals(setOf("idx_project_notes_seq", "idx_project_templates_seq"), names)
                        }
                    }
                }
            }
            ServerDatabase(dir.toPath()).use { database ->
                assertTrue(database.healthCheck())
                database.inRead { conn ->
                    conn.createStatement().use { st ->
                        st.executeQuery("SELECT exec_status FROM tasks WHERE uuid = 't-old-done'").use { rs ->
                            assertTrue(rs.next())
                            assertEquals(3, rs.getInt(1))
                        }
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private data class SyncDevice(
        val engine: SyncEngine,
        val db: Db,
        val dir: File,
    )

    private fun openSyncDevice(root: File, name: String, deviceId: String, nowMillis: Long): SyncDevice {
        val dir = File(root, name).apply { mkdirs() }
        val media = File(dir, "media").apply { mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + File(dir, "yiqi.db").absolutePath)
        val db = SchemaMigrations.openAndMigrate(driver, nowMillis)
        val engine = SyncEngine(
            db = db,
            mediaDir = media,
            stateDir = File(dir, "sync").apply { mkdirs() },
            deviceId = deviceId,
            deviceName = name,
        )
        return SyncDevice(engine, db, dir)
    }

    @Test
    fun `双设备经真实本地服务端同步默认视图状态跟进关联模板并离线同对收敛`() {
        val root = Files.createTempDirectory("yiqi-p5-sync-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val base = now
        val a = openSyncDevice(root, "device-a", "dev-a", base)
        val b = openSyncDevice(root, "device-b", "dev-b", base)
        try {
            val pid = ProjectActions.createProject(
                a.db, "同步项目", "同步描述", color = 0xFF336699L, icon = 2L,
                targetDate = 20261231L, nowMillis = base,
            )!!
            ProjectActions.setProjectDefaultView(a.db, pid, ProjectMath.ProjectView.KANBAN, base + 1)
            val due = base + 86_400_000L
            val end = due + 3_600_000L
            val taskId = ProjectActions.addMainTask(
                a.db, pid, "同步主任务", "任务备注", priority = 2L,
                due = due, end = end, nowMillis = base + 2,
            )!!
            ProjectActions.setTaskExecStatus(
                a.db, taskId, ProjectMath.TaskExecStatus.WAITING, base + 3,
                followUpDate = base + 500_000L, updateFollowUp = true,
            )
            Reminds.replace(a.db, taskId, listOf(5, 15), base + 4)
            ProjectActions.addSubtask(a.db, taskId, "同步子任务", nowMillis = base + 5, priority = 3L)
            val noteId = ProjectActions.createNoteForProject(
                a.db, pid, "同步记事", body = "**同步**", bodyFormat = "markdown", nowMillis = base + 6,
            )!!
            val templateId = ProjectTemplates.saveProjectAsTemplate(
                a.db, pid, "同步模板", "模板描述", base + 7, uuid = "sync-template-uuid",
            )!!

            a.engine.register(baseUrl, "phase5@example.com", "secret123")
            a.engine.syncNow(includeMedia = false)
            b.engine.login(baseUrl, "phase5@example.com", "secret123")
            b.engine.syncNow(includeMedia = false)

            val aProject = ProjectActions.selectProject(a.db, pid)!!
            val bProject = b.db.yiqi.projectsQueries.selectAllProjects().executeAsList().single { it.uuid == aProject.uuid }
            assertEquals(ProjectMath.ProjectView.KANBAN, bProject.default_view)
            val bTask = b.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.title == "同步主任务" }
            assertEquals(ProjectMath.TaskExecStatus.WAITING, bTask.exec_status)
            assertEquals(base + 500_000L, bTask.follow_up_date)
            assertEquals(due, bTask.due)
            assertEquals(end, bTask.end)
            assertEquals(listOf(5, 15), Reminds.load(b.db, bTask._id))
            assertEquals(1, b.db.yiqi.subsQueries.selectForTask(bTask._id).executeAsList().size)
            val bNote = b.db.yiqi.notesQueries.selectAllNotes().executeAsList().single()
            assertEquals("同步记事", bNote.title)
            assertEquals("markdown", bNote.body_format)
            assertEquals(1, b.db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().size)
            val bTemplate = b.db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().single()
            assertEquals("sync-template-uuid", bTemplate.uuid)
            assertEquals("同步模板", bTemplate.title)
            assertTrue(ProjectTemplates.parsePayload(bTemplate.payload_json).tasks.any { it.title == "同步主任务" })

            ProjectActions.setProjectDefaultView(b.db, bProject._id, ProjectMath.ProjectView.CALENDAR, base + 100)
            ProjectActions.setTaskExecStatus(b.db, bTask._id, ProjectMath.TaskExecStatus.IN_PROGRESS, base + 101)
            ProjectActions.setTaskFollowUpDate(b.db, bTask._id, null, base + 102)
            assertTrue(ProjectTemplates.deleteUserTemplate(b.db, bTemplate._id, base + 103))
            b.engine.syncNow(includeMedia = false)
            a.engine.syncNow(includeMedia = false)
            assertEquals(ProjectMath.ProjectView.CALENDAR, ProjectActions.selectProject(a.db, pid)!!.default_view)
            val aTask = a.db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(ProjectMath.TaskExecStatus.IN_PROGRESS, aTask.exec_status)
            assertNull(aTask.follow_up_date)
            assertEquals(due, aTask.due)
            assertEquals(end, aTask.end)
            assertEquals(listOf(5, 15), Reminds.load(a.db, taskId))
            assertTrue(ProjectTemplates.listUserTemplates(a.db).isEmpty(), "B 删除模板应同步到 A")
            assertEquals(
                base + 103,
                a.db.yiqi.project_templatesQueries.selectProjectTemplateById(templateId).executeAsOne().deleted,
            )

            val p2 = ProjectActions.createProject(b.db, "去重项目", color = 1L, nowMillis = base + 200, uuid = "p-dedup")
            assertNotNull(p2)
            b.db.yiqi.notesQueries.insertNote(
                null, "去重记事", "正文", null, base + 201, base + 201, "n-dedup", base + 201,
            )
            b.engine.syncNow(includeMedia = false)
            a.engine.syncNow(includeMedia = false)
            assertNotNull(ProjectActions.selectProject(a.db, p2))
            assertEquals(1, a.db.yiqi.notesQueries.selectAllNotes().executeAsList().count { it.uuid == "n-dedup" })

            val aP2 = a.db.yiqi.projectsQueries.selectProjectIdByUuid("p-dedup").executeAsOne()
            val bP2 = b.db.yiqi.projectsQueries.selectProjectIdByUuid("p-dedup").executeAsOne()
            val aN2 = a.db.yiqi.notesQueries.selectNoteIdByUuid("n-dedup").executeAsOne()
            val bN2 = b.db.yiqi.notesQueries.selectNoteIdByUuid("n-dedup").executeAsOne()
            assertNotNull(ProjectActions.linkNoteToProject(a.db, aP2, aN2, base + 300, uuid = "link-a"))
            assertNotNull(ProjectActions.linkNoteToProject(b.db, bP2, bN2, base + 300, uuid = "link-z"))
            a.engine.syncNow(includeMedia = false)
            b.engine.syncNow(includeMedia = false)
            a.engine.syncNow(includeMedia = false)
            b.engine.syncNow(includeMedia = false)
            a.engine.syncNow(includeMedia = false)

            val linksA = a.db.yiqi.project_notesQueries.selectProjectNoteByPair(aP2, aN2).executeAsOneOrNull()
            val linksB = b.db.yiqi.project_notesQueries.selectProjectNoteByPair(bP2, bN2).executeAsOneOrNull()
            assertNotNull(linksA)
            assertNotNull(linksB)
            assertEquals("link-z", linksA!!.uuid)
            assertEquals("link-z", linksB!!.uuid)
            assertEquals(1, a.db.yiqi.project_notesQueries.selectProjectNoteByPair(aP2, aN2).executeAsList().size)
            assertEquals(1, b.db.yiqi.project_notesQueries.selectProjectNoteByPair(bP2, bN2).executeAsList().size)
            assertNotNull(noteId)
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }
}
