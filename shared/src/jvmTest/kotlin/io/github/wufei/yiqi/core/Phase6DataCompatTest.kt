@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.YiqiDatabase
import io.github.wufei.yiqi.db.memDb
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.NoteUtils
import io.github.wufei.yiqi.server.ServerConfig
import io.github.wufei.yiqi.server.YiqiServer
import io.github.wufei.yiqi.sync.SyncEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/**
 * Phase 6.3 数据兼容性与多端保护全量验收（16 项）+ 提醒幂等/巡检查询回归。
 * 全部使用隔离内存库或 Files.createTempDirectory("yiqi-p6-...") 临时目录，结束即清理，
 * 绝不触碰真实 %APPDATA%\yiqi 下的任何文件。
 */
class Phase6DataCompatTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60L * 60L * 1000L
    private val zone = kotlinx.datetime.TimeZone.of("Asia/Shanghai")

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

    private data class SyncDevice(
        val engine: SyncEngine,
        val db: Db,
        val dir: File,
        val mediaDir: File,
    )

    private fun openSyncDevice(
        root: File,
        name: String,
        deviceId: String,
        baseNow: Long = now,
        deviceName: String = name,
    ): SyncDevice {
        val dir = File(root, name).apply { mkdirs() }
        val media = File(dir, "media").apply { mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + File(dir, "yiqi.db").absolutePath)
        val db = SchemaMigrations.openAndMigrate(driver, baseNow)
        val engine = SyncEngine(
            db = db,
            mediaDir = media,
            stateDir = File(dir, "sync").apply { mkdirs() },
            deviceId = deviceId,
            deviceName = deviceName,
        )
        return SyncDevice(engine, db, dir, media)
    }

    private fun withServerDevicePair(block: (String, SyncDevice, SyncDevice, File) -> Unit) {
        val root = Files.createTempDirectory("yiqi-p6-sync-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val a = openSyncDevice(root, "device-a", "android-p6", deviceName = "Android 15")
        val b = openSyncDevice(root, "device-b", "windows-p6", deviceName = "Windows 11")
        try {
            block(baseUrl, a, b, serverData)
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    private fun registerAAndLoginB(baseUrl: String, a: SyncDevice, b: SyncDevice, email: String) {
        a.engine.register(baseUrl, email, "secret123")
        a.engine.syncNow(includeMedia = false)
        b.engine.login(baseUrl, email, "secret123")
        b.engine.syncNow(includeMedia = false)
    }

    // ------------------------------------------------------------------
    // 1. 旧版本数据库升级至 v8
    // ------------------------------------------------------------------

    @Test
    fun `1 旧版本数据库v4 v6 v7 v11升级到v8字段索引数据与写入能力完整`() {
        for (target in listOf(4L, 6L, 7L)) {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                createV1Baseline(driver)
                if (target > 1L) YiqiDatabase.Schema.migrate(driver, 1L, target).value
                SchemaMigrations.writeUserVersion(driver, target)
                driver.execute(null, "INSERT INTO lists (name, color, icon, default_kind) VALUES ('旧清单', 1, 0, 1)", 0, null)
                driver.execute(null, "INSERT INTO tasks (title, done, created, due, deleted) VALUES ('旧完成任务', 1, 10, 20, 0)", 0, null)
                driver.execute(null, "INSERT INTO notes (list_id, title, body, created, updated, deleted) VALUES (1, '旧记事', '正文', 10, 10, 0)", 0, null)
                driver.execute(null, "INSERT INTO attachments (note, path, mime, size) VALUES (1, 'old.png', 'image/png', 3)", 0, null)
                if (target >= 6L) {
                    driver.execute(
                        null,
                        "INSERT INTO projects (title, description, color, icon, status, pin, sort, created, deleted, uuid, updated_at) " +
                            "VALUES ('旧项目', '', 1, 0, 0, 0, 0, 10, 0, 'p-old-$target', 10)",
                        0,
                        null,
                    )
                }
                val db = SchemaMigrations.openAndMigrate(driver, now)
                assertEquals(9L, SchemaMigrations.readUserVersion(driver), "target=$target")
                assertEquals(9L, YiqiDatabase.Schema.version)
                for (table in listOf("ideas", "habits", "habit_logs", "projects", "project_notes", "project_templates")) {
                    assertTrue(SchemaMigrations.tableExists(driver, table), "missing table $table from v$target")
                }
                val taskCols = SchemaMigrations.tableColumns(driver, "tasks")
                assertTrue(setOf("project_id", "sort", "exec_status", "follow_up_date").all { it in taskCols })
                assertTrue("default_view" in SchemaMigrations.tableColumns(driver, "projects"))
                assertTrue("parent_id" in SchemaMigrations.tableColumns(driver, "subs"))
                assertTrue("deleted" in SchemaMigrations.tableColumns(driver, "reminders"))
                assertTrue("idea" in SchemaMigrations.tableColumns(driver, "attachments"))
                assertTrue(
                    listOf("sync_uuid_projects", "sync_uuid_tasks", "sync_uuid_subs", "sync_uuid_notes", "project_notes_pair")
                        .all { idx -> driverHasIndex(driver, idx) },
                )

                val oldTask = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.title == "旧完成任务" }
                assertEquals(3L, oldTask.exec_status)
                assertFalse(oldTask.uuid.isNullOrBlank())
                val oldNote = db.yiqi.notesQueries.selectAllNotes().executeAsList().single()
                assertEquals("旧记事", oldNote.title)
                assertFalse(oldNote.uuid.isNullOrBlank())
                val oldAtt = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single()
                assertEquals("old.png", oldAtt.path)

                val pid = ProjectActions.createProject(db, "升级后项目$target", color = 1L, nowMillis = now + 1)!!
                val tid = ProjectActions.addMainTask(db, pid, "升级后主任务", due = now + 3_600_000L, nowMillis = now + 2)!!
                val sid = ProjectActions.addSubtask(db, tid, "升级后父子任务", nowMillis = now + 3)!!
                val childId = ProjectActions.addSubtask(db, tid, "升级后子任务", nowMillis = now + 4, parentId = sid)!!
                db.yiqi.subsQueries.toggleSubDone(1L, now + 5, childId)
                Reminds.replace(db, tid, listOf(15, 5), now + 6)
                assertEquals(listOf(5, 15), Reminds.load(db, tid))
                db.yiqi.notesQueries.insertNote(null, "升级后记事", "正文", null, now + 7, now + 7, "n-after-$target", now + 7)
                val nid = db.yiqi.notesQueries.selectNoteIdByUuid("n-after-$target").executeAsOne()
                assertNotNull(ProjectActions.linkNoteToProject(db, pid, nid, now + 8))
                assertNotNull(ProjectTemplates.saveProjectAsTemplate(db, pid, "升级后模板", nowMillis = now + 9))
                assertEquals(1, db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().size)
            } finally {
                driver.close()
            }
        }

        // v11 旧版 Android 库（user_version = 0 且缺 uuid/软删/项目列）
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
            driver.execute(null, "INSERT INTO tasks (title, done, created, due) VALUES ('v11旧完成任务', 1, 10, 20)", 0, null)
            val db = SchemaMigrations.openAndMigrate(driver, now)
            assertEquals(9L, SchemaMigrations.readUserVersion(driver))
            val oldTask = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("v11旧完成任务", oldTask.title)
            assertEquals(3L, oldTask.exec_status)
            db.yiqi.ideasQueries.insertIdea("带图想法v11", now, "idea-v11-p6", now)
            val ideaId = db.yiqi.ideasQueries.selectIdeaIdByUuid("idea-v11-p6").executeAsOne()
            db.yiqi.attachmentsQueries.insertIdeaAttachment(
                ideaId, "pic.png", "image/png", 10L, 0L, 0L, "sha-v11-p6", "att-v11-p6", now,
            )
            assertNull(db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().single().note)
            val pid = ProjectActions.createProject(db, "v11升级后项目", color = 1L, nowMillis = now)!!
            val tid = ProjectActions.addMainTask(db, pid, "v11主任务", due = now + 1000, nowMillis = now + 1)!!
            val parentSub = ProjectActions.addSubtask(db, tid, "父", nowMillis = now + 2)!!
            ProjectActions.addSubtask(db, tid, "子", nowMillis = now + 3, parentId = parentSub)
            Reminds.replace(db, tid, listOf(0))
            assertEquals(2, db.yiqi.subsQueries.selectForTask(tid).executeAsList().size)
        } finally {
            driver.close()
        }
    }

    private fun driverHasIndex(driver: JdbcSqliteDriver, name: String): Boolean =
        driver.executeQuery(
            identifier = null,
            sql = "SELECT 1 FROM sqlite_master WHERE type='index' AND name = ? LIMIT 1",
            mapper = { cursor -> app.cash.sqldelight.db.QueryResult.Value(cursor.next().value) },
            parameters = 1,
            binders = { bindString(0, name) },
        ).value

    // ------------------------------------------------------------------
    // 2. 新版本连续重启 5 次
    // ------------------------------------------------------------------

    @Test
    fun `2 新版本文件库连续重启五次数据与UUID零丢失无误迁移无重建`() {
        val dir = Files.createTempDirectory("yiqi-p6-restart-").toFile()
        try {
            val dbFile = File(dir, "tasks.db")
            fun open(): Db {
                val driver = JdbcSqliteDriver("jdbc:sqlite:" + dbFile.absolutePath)
                return SchemaMigrations.openAndMigrate(driver, now, runDataMigration = true)
            }
            fun signature(db: Db): String = buildString {
                append("projects=").append(db.yiqi.projectsQueries.selectAllProjects().executeAsList().map { it.uuid ?: "" }.sorted()).append(';')
                append("tasks=").append(db.yiqi.tasksQueries.selectAllTasks().executeAsList().map { it.uuid ?: "" }.sorted()).append(';')
                append("subs=").append(db.yiqi.subsQueries.selectAllSubs().executeAsList().map { it.uuid ?: "" }.sorted()).append(';')
                append("reminders=").append(db.yiqi.remindersQueries.selectAllReminders().executeAsList().map { it.uuid ?: "" }.sorted()).append(';')
                append("notes=").append(db.yiqi.notesQueries.selectAllNotes().executeAsList().map { it.uuid ?: "" }.sorted()).append(';')
                append("links=").append(db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().map { it.uuid ?: "" }.sorted()).append(';')
                append("templates=").append(db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().map { it.uuid ?: "" }.sorted())
            }

            val first = open()
            val pid = ProjectActions.createProject(first, "重启项目", color = 1L, nowMillis = now, uuid = "p-restart")!!
            ProjectActions.setProjectDefaultView(first, pid, ProjectMath.ProjectView.KANBAN, now + 1)
            val tid = ProjectActions.addMainTask(
                first, pid, "重启主任务", due = now + 3_600_000L, nowMillis = now + 2, uuid = "t-restart",
            )!!
            val rootSub = ProjectActions.addSubtask(first, tid, "根", nowMillis = now + 3, uuid = "s-restart-root")!!
            ProjectActions.addSubtask(
                first, tid, "子", nowMillis = now + 4, uuid = "s-restart-child", parentId = rootSub,
            )
            Reminds.replace(first, tid, listOf(5, 15), now + 5)
            first.yiqi.listsQueries.insertList("重启清单", 1L, 0L, 2L, "list-restart", now + 5)
            val restartListId = first.yiqi.listsQueries.selectListIdByUuid("list-restart").executeAsOne()
            first.yiqi.notesQueries.insertNote(restartListId, "重启记事", "正文", null, now + 6, now + 6, "n-restart", now + 6)
            val nid = first.yiqi.notesQueries.selectNoteIdByUuid("n-restart").executeAsOne()
            assertNotNull(ProjectActions.linkNoteToProject(first, pid, nid, now + 7, uuid = "pn-restart"))
            assertNotNull(ProjectTemplates.saveProjectAsTemplate(first, pid, "重启模板", nowMillis = now + 8, uuid = "tpl-restart"))
            val baseline = signature(first)
            assertEquals(9L, SchemaMigrations.readUserVersion(first.driver))
            first.driver.close()

            for (restart in 1..4) {
                val db = open()
                try {
                    assertEquals(9L, SchemaMigrations.readUserVersion(db.driver), "restart #$restart")
                    assertEquals(1, db.yiqi.projectsQueries.selectAllProjects().executeAsList().size)
                    assertEquals(1, db.yiqi.tasksQueries.selectAllTasks().executeAsList().size)
                    assertEquals(2, db.yiqi.subsQueries.selectAllSubs().executeAsList().size)
                    assertEquals(2, db.yiqi.remindersQueries.selectForTask(tid).executeAsList().size)
                    assertEquals(3, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)
                    assertEquals(1, db.yiqi.notesQueries.selectAllNotes().executeAsList().size)
                    assertEquals(1, db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().size)
                    assertEquals(1, db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().size)
                    assertEquals(baseline, signature(db), "restart #$restart changed data/UUIDs")
                    val project = db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne()
                    assertEquals("kanban", project.default_view)
                    val task = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
                    assertEquals(now + 3_600_000L, task.due)
                    assertEquals(listOf(5, 15), Reminds.load(db, tid))
                } finally {
                    db.driver.close()
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 3. Android 创建项目后 Windows 同步
    // ------------------------------------------------------------------

    @Test
    fun `3 Android创建项目后Windows同步完整还原待排期已排期主任务与多层子任务`() {
        withServerDevicePair { baseUrl, android, windows, _ ->
            val pid = ProjectActions.createProject(android.db, "安卓项目", "来自安卓", color = 2L, nowMillis = now, uuid = "p-android")!!
            val unscheduled = ProjectActions.addMainTask(
                android.db, pid, "待排期任务", priority = 2L, due = null, nowMillis = now + 1, uuid = "t-unscheduled",
            )!!
            val scheduled = ProjectActions.addMainTask(
                android.db, pid, "已排期任务", priority = 3L, due = now + 3_600_000L,
                end = now + 7_200_000L, nowMillis = now + 2, uuid = "t-scheduled",
            )!!
            Reminds.replace(android.db, scheduled, listOf(30, 5), now + 3)
            val rootSub = ProjectActions.addSubtask(android.db, scheduled, "一级", nowMillis = now + 4, uuid = "s-a-root")!!
            val childSub = ProjectActions.addSubtask(
                android.db, scheduled, "二级", nowMillis = now + 5, uuid = "s-a-child", parentId = rootSub, priority = 2L,
            )!!
            ProjectActions.addSubtask(
                android.db, scheduled, "三级", nowMillis = now + 6, uuid = "s-a-grand", parentId = childSub, priority = 3L,
            )
            ProjectActions.addSubtask(android.db, unscheduled, "待排期子任务", nowMillis = now + 7, uuid = "s-u-root")

            registerAAndLoginB(baseUrl, android, windows, "p6-android@example.com")

            val p = windows.db.yiqi.projectsQueries.selectAllProjects().executeAsList().single()
            assertEquals("p-android", p.uuid)
            assertEquals("安卓项目", p.title)
            assertEquals("来自安卓", p.description)
            val tasks = windows.db.yiqi.tasksQueries.selectTasksByProject(p._id).executeAsList()
            assertEquals(2, tasks.size)
            val wUnscheduled = tasks.single { it.uuid == "t-unscheduled" }
            assertNull(wUnscheduled.due)
            assertTrue(Reminds.load(windows.db, wUnscheduled._id).isEmpty())
            val wScheduled = tasks.single { it.uuid == "t-scheduled" }
            assertEquals(now + 3_600_000L, wScheduled.due)
            assertEquals(now + 7_200_000L, wScheduled.end)
            assertEquals(listOf(5, 30), Reminds.load(windows.db, wScheduled._id))
            val subs = windows.db.yiqi.subsQueries.selectForTask(wScheduled._id).executeAsList().associateBy { it.uuid }
            assertEquals(3, subs.size)
            assertEquals(subs["s-a-root"]!!._id, subs["s-a-child"]!!.parent_id)
            assertEquals(subs["s-a-child"]!!._id, subs["s-a-grand"]!!.parent_id)
            assertEquals(3L, subs["s-a-grand"]!!.priority)
            assertEquals(1, windows.db.yiqi.subsQueries.selectForTask(wUnscheduled._id).executeAsList().size)
        }
    }

    // ------------------------------------------------------------------
    // 4. Windows 创建项目后 Android 同步
    // ------------------------------------------------------------------

    @Test
    fun `4 Windows创建项目后Android同步保留默认视图看板跟进日期执行状态与主任务关系`() {
        withServerDevicePair { baseUrl, android, windows, _ ->
            // withServerDevicePair 中 a=android, b=windows；此处由 Windows 创建
            val pid = ProjectActions.createProject(windows.db, "Windows项目", "看板项目", color = 3L, nowMillis = now, uuid = "p-windows")!!
            ProjectActions.setProjectDefaultView(windows.db, pid, ProjectMath.ProjectView.KANBAN, now + 1)
            val tid = ProjectActions.addMainTask(
                windows.db, pid, "Windows主任务", note = "备注", priority = 2L,
                due = now + 7_200_000L, nowMillis = now + 2, uuid = "t-windows",
            )!!
            ProjectActions.setTaskExecStatus(
                windows.db, tid, ProjectMath.TaskExecStatus.WAITING, now + 3,
                followUpDate = now + 555_000L, updateFollowUp = true,
            )
            ProjectActions.addSubtask(windows.db, tid, "Windows子任务", nowMillis = now + 4, uuid = "s-windows")

            windows.engine.register(baseUrl, "p6-windows@example.com", "secret123")
            windows.engine.syncNow(includeMedia = false)
            android.engine.login(baseUrl, "p6-windows@example.com", "secret123")
            android.engine.syncNow(includeMedia = false)

            val p = android.db.yiqi.projectsQueries.selectAllProjects().executeAsList().single()
            assertEquals("p-windows", p.uuid)
            assertEquals(ProjectMath.ProjectView.KANBAN, p.default_view)
            val t = android.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("t-windows", t.uuid)
            assertEquals(p._id, t.project_id)
            assertEquals(ProjectMath.TaskExecStatus.WAITING, t.exec_status)
            assertEquals(now + 555_000L, t.follow_up_date)
            assertEquals(now + 7_200_000L, t.due)
            assertEquals(2L, t.priority)
            assertEquals("备注", t.note)
            assertEquals(1, android.db.yiqi.subsQueries.selectForTask(t._id).executeAsList().size)
        }
    }

    // ------------------------------------------------------------------
    // 5. Windows 修改任务所属项目
    // ------------------------------------------------------------------

    @Test
    fun `5 Windows修改任务所属项目同步后双端与服务端project_uuid与project_id一致`() {
        withServerDevicePair { baseUrl, android, windows, serverData ->
            val p1 = ProjectActions.createProject(windows.db, "项目一", color = 1L, nowMillis = now, uuid = "p-move-1")!!
            val p2 = ProjectActions.createProject(windows.db, "项目二", color = 2L, nowMillis = now + 1, uuid = "p-move-2")!!
            val tid = ProjectActions.addMainTask(
                windows.db, p1, "待迁移任务", due = now + 3_600_000L, nowMillis = now + 2, uuid = "t-move",
            )!!
            // 初始：A=Android 创建? 这里由 Android 账号注册并把 Windows 初始数据同步过去
            android.engine.register(baseUrl, "p6-move@example.com", "secret123")
            android.engine.syncNow(includeMedia = false)
            windows.engine.login(baseUrl, "p6-move@example.com", "secret123")
            // Windows 本地已有初始数据，首次 pull 后 push
            windows.engine.syncNow(includeMedia = false)
            android.engine.syncNow(includeMedia = false)
            assertEquals(p1, android.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-move" }.project_id)

            val moved = ProjectActions.moveTasksToProject(windows.db, listOf(tid), p2, now + 100)
            assertEquals(1, moved.entries.size)
            windows.engine.syncNow(includeMedia = false)
            android.engine.syncNow(includeMedia = false)

            val wTask = windows.db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            val aTask = android.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-move" }
            val aP2 = android.db.yiqi.projectsQueries.selectAllProjects().executeAsList().single { it.uuid == "p-move-2" }
            val aP1 = android.db.yiqi.projectsQueries.selectAllProjects().executeAsList().single { it.uuid == "p-move-1" }
            assertEquals(p2, wTask.project_id)
            assertEquals(p2, windows.db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne().project_id)
            assertEquals(aP2._id, aTask.project_id)
            assertEquals(windows.db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne().project_id, windows.db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne().project_id)
            assertTrue(windows.db.yiqi.projectsQueries.selectProjectById(p1).executeAsOne().uuid == aP1.uuid)

            val serverUrl = "jdbc:sqlite:" + File(serverData, "yiqi-server.db").absolutePath
            DriverManager.getConnection(serverUrl).use { conn ->
                conn.createStatement().use { st ->
                    st.executeQuery("SELECT project_uuid FROM tasks WHERE uuid = 't-move'").use { rs ->
                        assertTrue(rs.next())
                        assertEquals("p-move-2", rs.getString(1))
                    }
                }
            }
            assertEquals("p-move-2", android.db.yiqi.projectsQueries.selectProjectById(aP2._id).executeAsOne().uuid)
        }
    }

    // ------------------------------------------------------------------
    // 6. Android 修改任务完成状态
    // ------------------------------------------------------------------

    @Test
    fun `6 Android修改任务完成与撤销完成同步后进度统计与执行态一致`() {
        withServerDevicePair { baseUrl, android, windows, _ ->
            val pid = ProjectActions.createProject(android.db, "完成项目", color = 1L, nowMillis = now, uuid = "p-done")!!
            val scheduled = ProjectActions.addMainTask(
                android.db, pid, "任务一", due = now + 3_600_000L, nowMillis = now + 1, uuid = "t-done-1",
            )!!
            val open = ProjectActions.addMainTask(
                android.db, pid, "任务二", due = now + 7_200_000L, nowMillis = now + 2, uuid = "t-done-2",
            )!!
            registerAAndLoginB(baseUrl, android, windows, "p6-done@example.com")

            ProjectActions.setMainTaskDone(android.db, scheduled, true, now + 100)
            android.engine.syncNow(includeMedia = false)
            windows.engine.syncNow(includeMedia = false)
            val wDone = windows.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-done-1" }
            assertEquals(1L, wDone.done)
            assertEquals(now + 100, wDone.completed)
            assertEquals(ProjectMath.TaskExecStatus.DONE, wDone.exec_status)
            val p = windows.db.yiqi.projectsQueries.selectAllProjects().executeAsList().single()
            val wSummary = ProjectMath.summarizeProject(p, windows.db.yiqi.tasksQueries.selectTasksByProject(p._id).executeAsList(), emptyMap(), zone, now + 200)
            assertEquals(2, wSummary.totalTasks)
            assertEquals(1, wSummary.doneTasks)
            assertEquals(0.5f, wSummary.progress)

            ProjectActions.setMainTaskDone(android.db, scheduled, false, now + 200)
            android.engine.syncNow(includeMedia = false)
            windows.engine.syncNow(includeMedia = false)
            val wUndone = windows.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-done-1" }
            assertEquals(0L, wUndone.done)
            assertNull(wUndone.completed)
            assertEquals(ProjectMath.TaskExecStatus.TODO, wUndone.exec_status)
            val wSummary2 = ProjectMath.summarizeProject(p, windows.db.yiqi.tasksQueries.selectTasksByProject(p._id).executeAsList(), emptyMap(), zone, now + 300)
            assertEquals(0, wSummary2.doneTasks)
            assertEquals(0f, wSummary2.progress)
            assertNotNull(windows.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-done-2" })
            assertTrue(open > 0)
        }
    }

    // ------------------------------------------------------------------
    // 7. 双端离线分别修改后重新同步
    // ------------------------------------------------------------------

    @Test
    fun `7 双端离线分别修改同表行与不同行后重新同步LWW收敛且不互删`() {
        withServerDevicePair { baseUrl, android, windows, _ ->
            val p0 = ProjectActions.createProject(android.db, "共享项目", color = 1L, nowMillis = now, uuid = "p-shared")!!
            val t0 = ProjectActions.addMainTask(
                android.db, p0, "初始任务", note = "初始", priority = 0L, due = now + 3_600_000L,
                nowMillis = now + 1, uuid = "t-shared",
            )!!
            registerAAndLoginB(baseUrl, android, windows, "p6-lww@example.com")
            val p0W = windows.db.yiqi.projectsQueries.selectAllProjects().executeAsList().single { it.uuid == "p-shared" }
            val t0W = windows.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-shared" }

            // 离线：Android 修改同表行（较旧时间）并新建项目/任务
            ProjectActions.updateMainTask(
                android.db, t0, "安卓标题", "安卓备注", 3L, now + 3_600_000L, null, null, p0, now + 1000,
            )
            val pa = ProjectActions.createProject(android.db, "安卓离线项目", color = 2L, nowMillis = now + 1100, uuid = "p-off-a")!!
            ProjectActions.addMainTask(android.db, pa, "安卓离线任务", due = now + 5_000_000L, nowMillis = now + 1200, uuid = "t-off-a")

            // 离线：Windows 修改同一行（较新时间）并新建另一个项目/任务
            ProjectActions.updateMainTask(
                windows.db, t0W._id, "Windows标题", "Windows备注", 2L, now + 3_600_000L, null, null, p0W._id, now + 2000,
            )
            val pw = ProjectActions.createProject(windows.db, "Windows离线项目", color = 3L, nowMillis = now + 2100, uuid = "p-off-b")!!
            ProjectActions.addMainTask(windows.db, pw, "Windows离线任务", due = now + 5_000_000L, nowMillis = now + 2200, uuid = "t-off-b")

            // Android 先推，Windows 再推（本地较新 LWW 覆盖服务端），Android 再拉取收敛
            android.engine.syncNow(includeMedia = false)
            windows.engine.syncNow(includeMedia = false)
            android.engine.syncNow(includeMedia = false)
            windows.engine.syncNow(includeMedia = false)

            for (device in listOf(android, windows)) {
                val t = device.db.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-shared" }
                assertEquals("Windows标题", t.title)
                assertEquals("Windows备注", t.note)
                assertEquals(2L, t.priority)
                val projects = device.db.yiqi.projectsQueries.selectAliveProjects().executeAsList().map { it.uuid }.toSet()
                assertEquals(setOf("p-shared", "p-off-a", "p-off-b"), projects)
                val taskUuids = device.db.yiqi.tasksQueries.selectAliveTasks().executeAsList().map { it.uuid }.toSet()
                assertEquals(setOf("t-shared", "t-off-a", "t-off-b"), taskUuids)
            }
        }
    }

    // ------------------------------------------------------------------
    // 8. 项目/任务/子任务/关联记事乱序到达
    // ------------------------------------------------------------------

    @Test
    fun `8 项目任务子任务关联记事乱序到达经稳定关联与延迟重放最终全部正确绑定`() {
        val root = Files.createTempDirectory("yiqi-p6-outoforder-").toFile()
        val pullCalls = AtomicInteger(0)
        val mock = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mock.createContext("/") { ex ->
            val path = ex.requestURI.path
            ex.requestBody.use { it.readBytes() }
            when (path) {
                "/api/v1/meta" -> respondJson(ex, 200, """{"protocol":2,"min_protocol":2}""")
                "/api/v1/auth/login" -> respondJson(
                    ex, 200,
                    """{"account_id":"acc-p6","email":"ooo@example.com","access_token":"tok","refresh_token":"ref","expires_at":${now + 3_600_000L}}""",
                )
                "/api/v1/sync/pull" -> {
                    val call = pullCalls.incrementAndGet()
                    if (call == 1) {
                        respondJson(
                            ex, 200,
                            """{"latest_seq":14,"has_more":false,"changes":[
                              {"table":"subs","server_seq":11,"uuid":"s-child","updated_at":1100,"deleted":0,"data":{"task_uuid":"t-late","parent_uuid":"s-parent","title":"孙任务","done":1,"priority":3,"sort":0}},
                              {"table":"subs","server_seq":12,"uuid":"s-parent","updated_at":1101,"deleted":0,"data":{"task_uuid":"t-late","parent_uuid":null,"title":"父子任务","done":0,"priority":2,"sort":0}},
                              {"table":"tasks","server_seq":13,"uuid":"t-late","updated_at":1102,"deleted":0,"data":{"title":"晚到主任务","done":0,"created":1000,"due":2000,"end":null,"note":"","priority":0,"completed":null,"list_uuid":null,"remind":null,"private":0,"project_uuid":"p-late","sort":0,"exec_status":0,"follow_up_date":null}},
                              {"table":"project_notes","server_seq":14,"uuid":"pn-late","updated_at":1103,"deleted":0,"data":{"project_uuid":"p-late","note_uuid":"n-late","created":1500}},
                              {"table":"reminders","server_seq":14,"uuid":"r-late","updated_at":1104,"deleted":0,"data":{"task_uuid":"t-late","minutes":5,"snooze":null}}
                            ]}""",
                        )
                    } else {
                        respondJson(
                            ex, 200,
                            """{"latest_seq":20,"has_more":false,"changes":[
                              {"table":"notes","server_seq":15,"uuid":"n-late","updated_at":1200,"deleted":0,"data":{"list_uuid":null,"title":"晚到记事","body":"正文","url":null,"created":1000,"updated":1000,"body_format":"plain","pin":0}},
                              {"table":"projects","server_seq":16,"uuid":"p-late","updated_at":1201,"deleted":0,"data":{"title":"晚到项目","description":"","color":1,"icon":0,"target_date":null,"status":0,"pin":0,"sort":0,"created":1000,"default_view":"list"}}
                            ]}""",
                        )
                    }
                }
                "/api/v1/sync/push" -> respondJson(ex, 200, """{"latest_seq":20,"accepted":[],"rejected":[]}""")
                else -> respondJson(ex, 404, """{"error":"not_found"}""")
            }
        }
        mock.start()
        try {
            val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver("jdbc:sqlite:" + File(root, "recv.db").absolutePath), now)
            val engine = SyncEngine(
                db = db,
                mediaDir = File(root, "media").apply { mkdirs() },
                stateDir = File(root, "sync").apply { mkdirs() },
                deviceId = "dev-recv",
                deviceName = "Receiver",
            )
            try {
                engine.login("http://127.0.0.1:${mock.address.port}", "ooo@example.com", "secret123")
                val first = engine.syncNow(includeMedia = false)
                assertEquals(0, first.pulled, "首轮乱序行应全部延迟挂起而不崩溃")
                assertTrue(db.yiqi.projectsQueries.selectAllProjects().executeAsList().isEmpty())
                assertTrue(engine.currentState().deferred.isNotEmpty())

                val second = engine.syncNow(includeMedia = false)
                assertTrue(second.pulled >= 7, "第二轮合并延迟与后到父行后应全部落库")

                val project = db.yiqi.projectsQueries.selectAllProjects().executeAsList().single()
                assertEquals("p-late", project.uuid)
                val note = db.yiqi.notesQueries.selectAllNotes().executeAsList().single()
                assertEquals("n-late", note.uuid)
                val task = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
                assertEquals("t-late", task.uuid)
                assertEquals(project._id, task.project_id)
                val subs = db.yiqi.subsQueries.selectAllSubs().executeAsList().associateBy { it.uuid }
                assertEquals(2, subs.size)
                val parent = subs["s-parent"]!!
                val child = subs["s-child"]!!
                assertEquals(task._id, parent.task)
                assertEquals(task._id, child.task)
                assertEquals(parent._id, child.parent_id)
                assertEquals(3L, child.priority)
                val link = db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().single()
                assertEquals(project._id, link.project_id)
                assertEquals(note._id, link.note_id)
                val reminder = db.yiqi.remindersQueries.selectAllReminders().executeAsList().single()
                assertEquals(task._id, reminder.task)
                assertEquals(5L, reminder.minutes)
            } finally {
                runCatching { db.driver.close() }
            }
        } finally {
            runCatching { mock.stop(0) }
            root.deleteRecursively()
        }
    }

    private fun respondJson(ex: HttpExchange, status: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    // ------------------------------------------------------------------
    // 9. 项目删除和恢复
    // ------------------------------------------------------------------

    @Test
    fun `9 项目删除模式A解绑与模式B软删待办恢复后状态正确且关联记事与附件全程保全`() {
        val db = memDb()
        try {
            // 模式 A：仅删项目，解绑已排期任务，待排期任务退回想法
            val pA = ProjectActions.createProject(db, "模式A项目", color = 1L, nowMillis = now)!!
            val scheduledA = ProjectActions.addMainTask(db, pA, "已排期A", due = now + 3_600_000L, nowMillis = now + 1)!!
            val unscheduledA = ProjectActions.addMainTask(db, pA, "待排期A", nowMillis = now + 2)!!
            val subA = ProjectActions.addSubtask(db, scheduledA, "A子任务", nowMillis = now + 3)
            val noteA = ProjectActions.createNoteForProject(db, pA, "项目记事A", body = "正文", nowMillis = now + 4)!!
            assertNotNull(noteA)
            db.yiqi.attachmentsQueries.insertNoteAttachment(noteA, "a.png", "image/png", 4L, 0L, 0L, "sha-a", "att-a", now + 5)
            ProjectActions.linkNoteToProject(db, pA, noteA, now + 6, uuid = "pn-a")

            ProjectActions.deleteProject(db, pA, deleteTasks = false, nowMillis = now + 100)
            val pARow = db.yiqi.projectsQueries.selectProjectById(pA).executeAsOne()
            assertEquals(now + 100, pARow.deleted)
            assertTrue(db.yiqi.projectsQueries.selectAliveProjects().executeAsList().none { it._id == pA })
            val schedAfterA = db.yiqi.tasksQueries.selectTaskById(scheduledA).executeAsOne()
            assertEquals(0L, schedAfterA.deleted)
            assertNull(schedAfterA.project_id)
            val unschedAfterA = db.yiqi.tasksQueries.selectTaskById(unscheduledA).executeAsOne()
            assertEquals(now + 100, unschedAfterA.deleted)
            assertNull(unschedAfterA.project_id)
            assertTrue(IdeaActions.countIdeas(db) >= 1)
            assertNotNull(db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().firstOrNull { it.content.contains("待排期A") })
            assertTrue(db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().all { it.deleted == now + 100 })
            assertEquals(0L, db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteA }.deleted)
            assertEquals(1, db.yiqi.attachmentsQueries.selectForNote(noteA).executeAsList().size)
            assertEquals(1, db.yiqi.subsQueries.selectForTask(scheduledA).executeAsList().size)
            assertNotNull(subA)

            ProjectActions.restoreProject(db, pA, restoreDeletedTasks = true, nowMillis = now + 200)
            assertEquals(0L, db.yiqi.projectsQueries.selectProjectById(pA).executeAsOne().deleted)
            assertEquals(
                0L,
                db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList()
                    .single { it.project_id == pA && it.note_id == noteA }.deleted,
            )
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(scheduledA).executeAsOne().deleted)
            assertNull(db.yiqi.tasksQueries.selectTaskById(scheduledA).executeAsOne().project_id)
            assertEquals(now + 100, db.yiqi.tasksQueries.selectTaskById(unscheduledA).executeAsOne().deleted)
            assertEquals(0L, db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteA }.deleted)
            assertEquals(1, db.yiqi.attachmentsQueries.selectForNote(noteA).executeAsList().size)

            // 模式 B：项目与名下主任务同毫秒墓碑软删，恢复时联动恢复
            val pB = ProjectActions.createProject(db, "模式B项目", color = 2L, nowMillis = now + 300)!!
            val taskB = ProjectActions.addMainTask(db, pB, "主任务B", due = now + 7_200_000L, nowMillis = now + 301)!!
            val subB = ProjectActions.addSubtask(db, taskB, "B子任务", nowMillis = now + 302)
            val noteB = ProjectActions.createNoteForProject(db, pB, "项目记事B", body = "**md**", bodyFormat = "markdown", nowMillis = now + 303)!!
            assertNotNull(noteB)
            db.yiqi.attachmentsQueries.insertNoteAttachment(noteB, "b.m4a", "audio/mp4", 8L, 1000L, 0L, "sha-b", "att-b", now + 304)
            ProjectActions.linkNoteToProject(db, pB, noteB, now + 305, uuid = "pn-b")

            ProjectActions.deleteProject(db, pB, deleteTasks = true, nowMillis = now + 400)
            assertEquals(now + 400, db.yiqi.projectsQueries.selectProjectById(pB).executeAsOne().deleted)
            assertEquals(now + 400, db.yiqi.tasksQueries.selectTaskById(taskB).executeAsOne().deleted)
            assertEquals(
                now + 400,
                db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList()
                    .single { it.project_id == pB && it.note_id == noteB }.deleted,
            )
            assertEquals(0L, db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteB }.deleted)
            assertEquals(1, db.yiqi.attachmentsQueries.selectForNote(noteB).executeAsList().size)
            assertEquals("sha-b", db.yiqi.attachmentsQueries.selectForNote(noteB).executeAsList().single().sha256)
            assertEquals(1, db.yiqi.subsQueries.selectForTask(taskB).executeAsList().size)
            assertNotNull(subB)

            ProjectActions.restoreProject(db, pB, restoreDeletedTasks = true, nowMillis = now + 500)
            assertEquals(0L, db.yiqi.projectsQueries.selectProjectById(pB).executeAsOne().deleted)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(taskB).executeAsOne().deleted)
            assertEquals(pB, db.yiqi.tasksQueries.selectTaskById(taskB).executeAsOne().project_id)
            assertEquals(
                0L,
                db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList()
                    .single { it.project_id == pB && it.note_id == noteB }.deleted,
            )
            assertEquals(0L, db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteB }.deleted)
            assertEquals(1, db.yiqi.attachmentsQueries.selectForNote(noteB).executeAsList().size)
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 10. 项目归档和恢复
    // ------------------------------------------------------------------

    @Test
    fun `10 项目归档默认保留提醒可选关闭未完成待办提醒且重新激活恢复正常`() {
        val db = memDb()
        try {
            val p1 = ProjectActions.createProject(db, "归档保留提醒", color = 1L, nowMillis = now)!!
            val scheduled = ProjectActions.addMainTask(db, p1, "已排期", due = now + 3_600_000L, nowMillis = now + 1)!!
            Reminds.replace(db, scheduled, listOf(5, 15), now + 2)
            ProjectActions.addMainTask(db, p1, "待规划", due = null, nowMillis = now + 3)
            val impact = ProjectActions.inspectArchiveProjectImpact(db, p1)
            assertEquals(2, impact.incompleteTaskCount)
            assertEquals(1, impact.activeReminderTaskCount)
            assertEquals(1, impact.unscheduledTaskCount)

            ProjectActions.archiveProject(db, p1, disableIncompleteTaskReminders = false, nowMillis = now + 100)
            assertEquals(ProjectMath.ProjectStatus.ARCHIVED, db.yiqi.projectsQueries.selectProjectById(p1).executeAsOne().status)
            assertEquals(listOf(5, 15), Reminds.load(db, scheduled))
            ProjectActions.setProjectStatus(db, p1, ProjectMath.ProjectStatus.ACTIVE, now + 101)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, db.yiqi.projectsQueries.selectProjectById(p1).executeAsOne().status)
            assertEquals(listOf(5, 15), Reminds.load(db, scheduled))

            val p2 = ProjectActions.createProject(db, "归档关闭提醒", color = 2L, nowMillis = now + 200)!!
            val task2 = ProjectActions.addMainTask(db, p2, "关闭提醒任务", due = now + 7_200_000L, nowMillis = now + 201)!!
            Reminds.replace(db, task2, listOf(30), now + 202)
            ProjectActions.archiveProject(db, p2, disableIncompleteTaskReminders = true, nowMillis = now + 300)
            assertEquals(ProjectMath.ProjectStatus.ARCHIVED, db.yiqi.projectsQueries.selectProjectById(p2).executeAsOne().status)
            assertTrue(Reminds.load(db, task2).isEmpty())
            val deletedReminders = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == task2 }
            assertTrue(
                deletedReminders.isNotEmpty() &&
                    deletedReminders.all { it.deleted != 0L } &&
                    deletedReminders.any { it.deleted == now + 300 },
            )
            ProjectActions.setProjectStatus(db, p2, ProjectMath.ProjectStatus.ACTIVE, now + 301)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, db.yiqi.projectsQueries.selectProjectById(p2).executeAsOne().status)
            assertEquals(now + 7_200_000L, db.yiqi.tasksQueries.selectTaskById(task2).executeAsOne().due)
            Reminds.replace(db, task2, listOf(30), now + 302)
            assertEquals(listOf(30), Reminds.load(db, task2))
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 11. 离线备份与导入（v17 明文 ZIP）
    // ------------------------------------------------------------------

    @Test
    fun `11 离线备份v17明文ZIP含多项目多级子任务关联记事模板与媒体附件完整导出再导入等价`() {
        val db = memDb()
        val root = Files.createTempDirectory("yiqi-p6-backup-").toFile()
        val mediaSrc = File(root, "src-media").apply { mkdirs() }
        val mediaDst = File(root, "dst-media").apply { mkdirs() }
        val db2 = memDb()
        try {
            val p1 = ProjectActions.createProject(db, "备份项目一", "描述一", color = 1L, nowMillis = now, uuid = "p-bak-1")!!
            ProjectActions.setProjectDefaultView(db, p1, ProjectMath.ProjectView.KANBAN, now + 1)
            val p2 = ProjectActions.createProject(db, "备份项目二", "描述二", color = 2L, nowMillis = now + 2, uuid = "p-bak-2")!!
            val t1 = ProjectActions.addMainTask(
                db, p1, "多级子任务主任务", note = "备注", priority = 3L,
                due = now + 3_600_000L, end = now + 7_200_000L, nowMillis = now + 3, uuid = "t-bak-1",
            )!!
            Reminds.replace(db, t1, listOf(15, 5), now + 4)
            val s1 = ProjectActions.addSubtask(db, t1, "一级", nowMillis = now + 5, uuid = "s-bak-1")!!
            val s2 = ProjectActions.addSubtask(db, t1, "二级", nowMillis = now + 6, uuid = "s-bak-2", parentId = s1, priority = 2L)!!
            ProjectActions.addSubtask(db, t1, "三级", nowMillis = now + 7, uuid = "s-bak-3", parentId = s2, priority = 3L)
            ProjectActions.addMainTask(db, p2, "项目二任务", due = now + 10_000_000L, nowMillis = now + 8, uuid = "t-bak-2")

            val png = "PNG-p6-bytes".toByteArray()
            val audio = "M4A-p6-bytes".toByteArray()
            val video = "MP4-p6-bytes".toByteArray()
            File(mediaSrc, "pic.png").writeBytes(png)
            File(mediaSrc, "voice.m4a").writeBytes(audio)
            File(mediaSrc, "clip.mp4").writeBytes(video)
            val noteId = ProjectActions.createNoteForProject(
                db, p1, "多媒体记事", body = "**markdown**", bodyFormat = "markdown", nowMillis = now + 9,
            )!!
            db.yiqi.attachmentsQueries.insertNoteAttachment(noteId, "pic.png", "image/png", png.size.toLong(), 0L, 0L, NoteUtils.sha256(png), "att-png", now + 10)
            db.yiqi.attachmentsQueries.insertNoteAttachment(noteId, "voice.m4a", "audio/mp4", audio.size.toLong(), 800L, 1L, NoteUtils.sha256(audio), "att-audio", now + 11)
            db.yiqi.attachmentsQueries.insertNoteAttachment(noteId, "clip.mp4", "video/mp4", video.size.toLong(), 1500L, 2L, NoteUtils.sha256(video), "att-video", now + 12)
            ProjectActions.linkNoteToProject(db, p1, noteId, now + 13, uuid = "pn-bak")
            ProjectTemplates.saveProjectAsTemplate(db, p1, "备份模板", "模板描述", now + 14, uuid = "tpl-bak")

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db) { name -> File(mediaSrc, name).takeIf { it.isFile }?.readBytes() }
            val bytes = out.toByteArray()
            val dataJson = readZipDataJson(bytes)
            assertEquals(19L, Json.parseToJsonElement(dataJson).jsonObject["schema"]!!.jsonPrimitive.content.toLong())

            val res = Backup.importFrom(bytes, db2, mediaDst)
            assertEquals(2, res.projects)
            assertEquals(2, res.tasks)
            assertEquals(1, res.notes)
            assertEquals(2, db2.yiqi.projectsQueries.selectAliveProjects().executeAsList().size)
            val rp1 = db2.yiqi.projectsQueries.selectAllProjects().executeAsList().single { it.uuid == "p-bak-1" }
            assertEquals(ProjectMath.ProjectView.KANBAN, rp1.default_view)
            val rt1 = db2.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.uuid == "t-bak-1" }
            assertEquals(rp1._id, rt1.project_id)
            assertEquals(listOf(5, 15), Reminds.load(db2, rt1._id))
            val rSubs = db2.yiqi.subsQueries.selectForTask(rt1._id).executeAsList().associateBy { it.uuid }
            assertEquals(3, rSubs.size)
            assertEquals(rSubs["s-bak-1"]!!._id, rSubs["s-bak-2"]!!.parent_id)
            assertEquals(rSubs["s-bak-2"]!!._id, rSubs["s-bak-3"]!!.parent_id)
            assertEquals(3L, rSubs["s-bak-3"]!!.priority)
            val rNote = db2.yiqi.notesQueries.selectAllNotes().executeAsList().single()
            assertEquals("多媒体记事", rNote.title)
            assertEquals("markdown", rNote.body_format)
            val rLink = db2.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().single()
            assertFalse(rLink.uuid.isNullOrBlank())
            assertEquals(rp1._id, rLink.project_id)
            assertEquals(rNote._id, rLink.note_id)
            val rTpl = db2.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().single()
            assertEquals("tpl-bak", rTpl.uuid)
            val rAtts = db2.yiqi.attachmentsQueries.selectForNote(rNote._id).executeAsList().associateBy { it.path }
            assertEquals(setOf("pic.png", "voice.m4a", "clip.mp4"), rAtts.keys)
            assertEquals(NoteUtils.sha256(png), rAtts["pic.png"]!!.sha256)
            assertTrue(File(mediaDst, "pic.png").readBytes().contentEquals(png))
            assertTrue(File(mediaDst, "voice.m4a").readBytes().contentEquals(audio))
            assertTrue(File(mediaDst, "clip.mp4").readBytes().contentEquals(video))
        } finally {
            runCatching { db.driver.close() }
            runCatching { db2.driver.close() }
            root.deleteRecursively()
        }
    }

    private fun readZipDataJson(bytes: ByteArray): String {
        ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "data.json") return String(zip.readBytes(), Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        error("missing data.json")
    }

    private fun buildZip(dataJson: String, media: Map<String, ByteArray> = emptyMap()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, StandardCharsets.UTF_8).use { zip ->
            zip.putNextEntry(ZipEntry("data.json"))
            zip.write(dataJson.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
            for ((name, content) in media) {
                zip.putNextEntry(ZipEntry("media/$name"))
                zip.write(content)
                zip.closeEntry()
            }
            zip.finish()
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------------
    // 12. 加密备份与导入
    // ------------------------------------------------------------------

    @Test
    fun `12 AES256GCM加密备份正确口令成功还原错误口令失败且不破坏目标库`() {
        val root = Files.createTempDirectory("yiqi-p6-enc-").toFile()
        val src = memDb()
        val target = memDb()
        try {
            val pid = ProjectActions.createProject(src, "加密项目", color = 1L, nowMillis = now, uuid = "p-enc")!!
            val tid = ProjectActions.addMainTask(src, pid, "加密主任务", due = now + 3_600_000L, nowMillis = now + 1, uuid = "t-enc")!!
            ProjectActions.addSubtask(src, tid, "加密子任务", nowMillis = now + 2, uuid = "s-enc")
            val nid = ProjectActions.createNoteForProject(src, pid, "加密记事", body = "机密", nowMillis = now + 3)!!
            val media = "SECRET-MEDIA-BYTES".toByteArray()
            src.yiqi.attachmentsQueries.insertNoteAttachment(nid, "secret.bin", "application/octet-stream", media.size.toLong(), 0L, 0L, NoteUtils.sha256(media), "att-enc", now + 4)

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, src, password = "意栖-P6-口令") { name -> if (name == "secret.bin") media else null }
            val encrypted = out.toByteArray()
            assertTrue(Backup.isEncrypted(encrypted))
            assertFalse(encrypted.size > 2 && encrypted[0] == 'P'.code.toByte() && encrypted[1] == 'K'.code.toByte())

            // 目标库预置哨兵数据，错误口令失败后必须原样保留
            target.yiqi.tasksQueries.insertOneOff("目标哨兵任务", "保留", 0L, 0L, now, now, null, null, "t-sentinel", now)
            val targetMedia = File(root, "target-media").apply { mkdirs() }
            assertFailsWith<Backup.PasswordRequiredException> {
                Backup.importFrom(encrypted, target, targetMedia)
            }
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom(encrypted, target, targetMedia, password = "错误口令")
            }
            assertEquals(1, target.yiqi.tasksQueries.selectAllTasks().executeAsList().size)
            assertEquals("t-sentinel", target.yiqi.tasksQueries.selectAllTasks().executeAsList().single().uuid)
            assertTrue(target.yiqi.projectsQueries.selectAllProjects().executeAsList().isEmpty())

            val res = Backup.importFrom(encrypted, target, targetMedia, password = "意栖-P6-口令")
            assertEquals(1, res.projects)
            assertEquals(1, res.tasks)
            assertEquals(1, res.notes)
            val rTask = target.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("t-enc", rTask.uuid)
            assertEquals(1, target.yiqi.subsQueries.selectForTask(rTask._id).executeAsList().size)
            val rNote = target.yiqi.notesQueries.selectAllNotes().executeAsList().single()
            assertEquals("加密记事", rNote.title)
            assertTrue(File(targetMedia, "secret.bin").readBytes().contentEquals(media))
        } finally {
            runCatching { src.driver.close() }
            runCatching { target.driver.close() }
            root.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 13. 旧版本 ZIP 备份导入
    // ------------------------------------------------------------------

    @Test
    fun `13 schema13与schema16旧版ZIP备份导入v8新库兼容无projects与旧子任务数据完整保留`() {
        val dir = Files.createTempDirectory("yiqi-p6-oldzip-").toFile()
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val db13 = memDb()
        val db16 = memDb()
        try {
            val v13Json = """
                {
                  "app":"yiqi","format":1,"schema":13,"exported":1800000000000,
                  "tables":{
                    "lists":[{"_id":1,"name":"工作","color":1,"icon":0,"grp":"","sort":0,"pin":0,"default_kind":1,"uuid":"l-v13","deleted":0,"updated_at":100}],
                    "tasks":[
                      {"_id":1,"title":"旧有日期任务","done":0,"created":100,"due":1800003600000,"remind":null,"note":"备注","priority":1,"private":0,"series":null,"slot":null,"completed":null,"list_id":null,"end":null,"deleted":0,"uuid":"t-v13-dated","updated_at":100},
                      {"_id":2,"title":"旧无日期闪念","done":0,"created":100,"due":null,"remind":null,"note":"迁移正文","priority":0,"private":0,"series":null,"slot":null,"completed":null,"list_id":null,"end":null,"deleted":0,"uuid":"t-v13-undated","updated_at":100}
                    ],
                    "subs":[
                      {"_id":1,"task":1,"title":"旧子任务A","done":0,"sort":0,"uuid":"sub-v13-a","updated_at":100},
                      {"_id":2,"task":1,"title":"旧子任务B","done":1,"sort":1,"uuid":"sub-v13-b","updated_at":100}
                    ],
                    "notes":[{"_id":1,"list_id":1,"title":"旧记事","body":"正文","url":null,"created":100,"updated":100,"deleted":0,"uuid":"n-v13","updated_at":100,"body_format":"plain","pin":0}]
                  }
                }
            """.trimIndent()
            val res13 = Backup.importFrom(buildZip(v13Json), db13, mediaDir)
            assertEquals(0, res13.projects)
            assertEquals(1, res13.tasks)
            assertEquals(1, res13.ideas)
            assertTrue(db13.yiqi.projectsQueries.selectAllProjects().executeAsList().isEmpty())
            val dated = db13.yiqi.tasksQueries.selectAllTasks().executeAsList().single { it.title == "旧有日期任务" }
            assertEquals("t-v13-dated", dated.uuid)
            assertEquals(1800003600000L, dated.due)
            val subs13 = db13.yiqi.subsQueries.selectForTask(dated._id).executeAsList().associateBy { it.uuid }
            assertEquals(setOf("sub-v13-a", "sub-v13-b"), subs13.keys)
            assertEquals(1L, subs13["sub-v13-b"]!!.done)
            assertEquals(1, db13.yiqi.notesQueries.selectAllNotes().executeAsList().size)

            val v16Json = """
                {
                  "app":"yiqi","format":1,"schema":16,"exported":1800000000000,
                  "tables":{
                    "projects":[{"_id":1,"title":"v16旧项目","description":"","color":1,"icon":0,"target_date":null,"status":0,"pin":0,"sort":0,"created":100,"deleted":0,"uuid":"p-v16","updated_at":100}],
                    "tasks":[{"_id":1,"title":"v16旧项目任务","done":1,"created":100,"due":200,"end":null,"note":"","priority":2,"completed":150,"list_id":null,"project_id":1,"sort":0,"deleted":0,"uuid":"t-v16","updated_at":200}],
                    "subs":[
                      {"_id":1,"task":1,"title":"v16父子任务","done":0,"priority":2,"sort":0,"deleted":0,"uuid":"s-v16-parent","updated_at":200,"parent_id":null},
                      {"_id":2,"task":1,"title":"v16子任务","done":1,"priority":3,"sort":1,"deleted":0,"uuid":"s-v16-child","updated_at":200,"parent_id":1}
                    ]
                  }
                }
            """.trimIndent()
            val res16 = Backup.importFrom(buildZip(v16Json), db16, mediaDir)
            assertEquals(1, res16.projects)
            assertEquals(1, res16.tasks)
            val p16 = db16.yiqi.projectsQueries.selectAllProjects().executeAsList().single()
            assertEquals("p-v16", p16.uuid)
            assertEquals(ProjectMath.ProjectView.LIST, p16.default_view)
            val t16 = db16.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("t-v16", t16.uuid)
            assertEquals(p16._id, t16.project_id)
            assertEquals(ProjectMath.TaskExecStatus.DONE, t16.exec_status)
            val s16 = db16.yiqi.subsQueries.selectAllSubs().executeAsList().associateBy { it.uuid }
            assertEquals(2, s16.size)
            assertEquals(s16["s-v16-parent"]!!._id, s16["s-v16-child"]!!.parent_id)
            assertEquals(3L, s16["s-v16-child"]!!.priority)
            assertEquals(1L, s16["s-v16-child"]!!.done)
        } finally {
            runCatching { db13.driver.close() }
            runCatching { db16.driver.close() }
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 14. 自动备份与恢复
    // ------------------------------------------------------------------

    @Test
    fun `14 自动备份按间隔触发滚动清理且最新自动备份包可导入还原全量项目待办记事`() {
        val root = Files.createTempDirectory("yiqi-p6-autobak-").toFile()
        val backupDir = File(root, "backups").apply { mkdirs() }
        val db = memDb()
        val restored = memDb()
        try {
            val pid = ProjectActions.createProject(db, "自动备份项目", color = 1L, nowMillis = now, uuid = "p-auto")!!
            ProjectActions.addMainTask(db, pid, "自动备份任务", due = now + 3_600_000L, nowMillis = now + 1, uuid = "t-auto")
            db.yiqi.notesQueries.insertNote(null, "自动备份记事", "正文", null, now + 2, now + 2, "n-auto", now + 2)
            val media = "auto-media".toByteArray()
            File(root, "auto.bin").writeBytes(media)
            val noteId = db.yiqi.notesQueries.selectNoteIdByUuid("n-auto").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(noteId, "auto.bin", "application/octet-stream", media.size.toLong(), 0L, 0L, NoteUtils.sha256(media), "att-auto", now + 3)

            val mediaLoader: (String) -> ByteArray? = { name -> File(root, name).takeIf { it.isFile }?.readBytes() }
            val first = AutoBackup.runIfDue(
                backupDir = backupDir, db = db, nowMillis = now, lastBackupMillis = 0L,
                intervalMs = day, maxKeep = 3, mediaLoader = mediaLoader,
            )
            assertNotNull(first)
            assertTrue(first.isFile)
            val skipped = AutoBackup.runIfDue(
                backupDir, db, now + 1000, lastBackupMillis = now, intervalMs = day, maxKeep = 3, mediaLoader = mediaLoader,
            )
            assertNull(skipped)

            for (i in 1..4) {
                AutoBackup.runNow(
                    backupDir = backupDir, db = db, nowMillis = now + i * 1000L, maxKeep = 3, mediaLoader = mediaLoader,
                )
            }
            val list = AutoBackup.list(backupDir)
            assertEquals(3, list.size, "滚动保留 maxKeep=3 份受管备份")
            val latest = list.first()
            val restoredMedia = File(root, "restored-media").apply { mkdirs() }
            val res = Backup.importFrom(latest.readBytes(), restored, restoredMedia)
            assertEquals(1, res.projects)
            assertEquals(1, res.tasks)
            assertEquals(1, res.notes)
            assertEquals("自动备份项目", restored.yiqi.projectsQueries.selectAllProjects().executeAsList().single().title)
            assertEquals("自动备份任务", restored.yiqi.tasksQueries.selectAllTasks().executeAsList().single().title)
            assertEquals("自动备份记事", restored.yiqi.notesQueries.selectAllNotes().executeAsList().single().title)
            assertTrue(File(restoredMedia, "auto.bin").readBytes().contentEquals(media))
        } finally {
            runCatching { db.driver.close() }
            runCatching { restored.driver.close() }
            root.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 15. UUID 与父子关系完整性
    // ------------------------------------------------------------------

    @Test
    fun `15 多轮新建改期提升子任务移动项目备份导入同步后UUID无空无重无孤儿且父子关系闭环`() {
        val root = Files.createTempDirectory("yiqi-p6-integrity-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val db = memDb()
        try {
            val p1 = ProjectActions.createProject(db, "完整性项目1", color = 1L, nowMillis = now, uuid = "p-int-1")!!
            val p2 = ProjectActions.createProject(db, "完整性项目2", color = 2L, nowMillis = now + 1, uuid = "p-int-2")!!
            val t1 = ProjectActions.addMainTask(
                db, p1, "完整性主任务1", due = now + 3_600_000L, nowMillis = now + 2, uuid = "t-int-1",
            )!!
            Reminds.replace(db, t1, listOf(30, 5), now + 3)
            val rootSub = ProjectActions.addSubtask(db, t1, "根子任务", nowMillis = now + 4, uuid = "s-int-root")!!
            val childSub = ProjectActions.addSubtask(
                db, t1, "儿子任务", nowMillis = now + 5, uuid = "s-int-child", parentId = rootSub,
            )!!
            ProjectActions.addSubtask(
                db, t1, "孙子任务", nowMillis = now + 6, uuid = "s-int-grand", parentId = childSub,
            )
            val t2 = ProjectActions.addMainTask(
                db, p1, "完整性主任务2", due = now + 7_200_000L, nowMillis = now + 7, uuid = "t-int-2",
            )!!
            // 改期
            TaskReschedule.rescheduleTaskToDate(
                db, t1, kotlinx.datetime.LocalDate(2026, 12, 20), zone, now + 10,
            )
            // 提升子任务（含下级）
            val promoted = ProjectActions.promoteSubtaskToTask(
                db, rootSub, due = now + 10_800_000L, reminders = listOf(15, 5), nowMillis = now + 20,
            )
            assertNotNull(promoted)
            // 移动项目归属
            val moved = ProjectActions.moveTasksToProject(db, listOf(t2), p2, now + 30)
            assertEquals(1, moved.entries.size)
            // 记事关联
            val noteId = ProjectActions.createNoteForProject(db, p1, "完整性记事", nowMillis = now + 40)!!
            ProjectActions.linkNoteToProject(db, p1, noteId, now + 41)
            ProjectActions.addSubtask(db, promoted!!.newTaskId, "提升后新增子任务", nowMillis = now + 42, uuid = "s-int-new")

            assertUuidAndRelationIntegrity(db)

            // 备份导入新库后仍满足完整性
            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db)
            val restored = memDb()
            try {
                val mediaDir = File(root, "backup-media").apply { mkdirs() }
                Backup.importFrom(out.toByteArray(), restored, mediaDir)
                assertUuidAndRelationIntegrity(restored)
                assertEquals(
                    db.yiqi.subsQueries.selectAllSubs().executeAsList().map { it.uuid }.toSet(),
                    restored.yiqi.subsQueries.selectAllSubs().executeAsList().map { it.uuid }.toSet(),
                )
            } finally {
                restored.driver.close()
            }

            // 同步到第二设备后同样满足完整性
            val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath())).start()
            val device = openSyncDevice(root, "integrity-device", "windows-int", deviceName = "Windows 11")
            val engineA = SyncEngine(
                db = db,
                mediaDir = File(root, "media-a").apply { mkdirs() },
                stateDir = File(root, "sync-a").apply { mkdirs() },
                deviceId = "android-int",
                deviceName = "Android 15",
            )
            try {
                val baseUrl = "http://127.0.0.1:${server.port}"
                engineA.register(baseUrl, "p6-int@example.com", "secret123")
                engineA.syncNow(includeMedia = false)
                device.engine.login(baseUrl, "p6-int@example.com", "secret123")
                device.engine.syncNow(includeMedia = false)
                assertUuidAndRelationIntegrity(device.db)
                assertEquals(
                    db.yiqi.tasksQueries.selectAllTasks().executeAsList().map { it.uuid }.toSet(),
                    device.db.yiqi.tasksQueries.selectAllTasks().executeAsList().map { it.uuid }.toSet(),
                )
            } finally {
                runCatching { device.db.driver.close() }
                runCatching { server.stop() }
            }
        } finally {
            runCatching { db.driver.close() }
            root.deleteRecursively()
        }
    }

    private fun assertUuidAndRelationIntegrity(db: Db) {
        fun assertUniqueNonBlank(label: String, uuids: List<String?>) {
            assertTrue(uuids.isNotEmpty(), "$label 不应为空")
            assertTrue(uuids.all { !it.isNullOrBlank() }, "$label 存在空 UUID")
            assertEquals(uuids.size, uuids.toSet().size, "$label 存在重复 UUID")
        }
        val projects = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
        val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
        val subs = db.yiqi.subsQueries.selectAllSubs().executeAsList()
        val reminders = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
        val notes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
        val links = db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList()
        assertUniqueNonBlank("projects.uuid", projects.map { it.uuid })
        assertUniqueNonBlank("tasks.uuid", tasks.map { it.uuid })
        assertUniqueNonBlank("subs.uuid", subs.map { it.uuid })
        assertUniqueNonBlank("reminders.uuid", reminders.map { it.uuid })
        assertUniqueNonBlank("notes.uuid", notes.map { it.uuid })
        assertUniqueNonBlank("project_notes.uuid", links.map { it.uuid })
        assertEquals(0L, db.yiqi.subsQueries.countOrphans().executeAsOne())
        assertEquals(0L, db.yiqi.remindersQueries.countOrphans().executeAsOne())

        val projectIds = projects.mapTo(HashSet()) { it._id }
        val noteIds = notes.mapTo(HashSet()) { it._id }
        for (link in links) {
            assertTrue(link.project_id in projectIds, "project_notes 孤儿 project_id=${link.project_id}")
            assertTrue(link.note_id in noteIds, "project_notes 孤儿 note_id=${link.note_id}")
        }
        val aliveSubs = subs.filter { it.deleted == 0L }
        val aliveById = aliveSubs.associateBy { it._id }
        for (sub in aliveSubs) {
            val pid = sub.parent_id ?: continue
            val parent = aliveById[pid]
            assertNotNull(parent, "sub ${sub._id} parent $pid 缺失/已删")
            assertEquals(sub.task, parent.task, "父子子任务必须属于同一主任务")
            assertTrue(parent._id != sub._id, "子任务不能成为自身父节点")
        }
        // 父子关系构成可达森林：纯迭代遍历计数，所有存活子任务均可从根到达（无环/无断链）
        val roots = aliveSubs.filter { it.parent_id == null || it.parent_id !in aliveById }
        val childrenByParent = aliveSubs.filter { it.parent_id != null && it.parent_id in aliveById }.groupBy { it.parent_id!! }
        var nodeCount = 0
        var maxDepth = 0
        val q = ArrayDeque<Pair<io.github.wufei.yiqi.db.Subs, Int>>()
        roots.forEach { q.addLast(it to 0) }
        while (q.isNotEmpty()) {
            val (cur, depth) = q.removeLast()
            nodeCount++
            if (depth > maxDepth) maxDepth = depth
            childrenByParent[cur._id].orEmpty().forEach { q.addLast(it to depth + 1) }
        }
        assertEquals(aliveSubs.size, nodeCount, "子任务父子关系存在环或断链导致不可达节点")
        assertTrue(maxDepth >= 0)
    }

    // ------------------------------------------------------------------
    // 16. 旧版 Windows 客户端混用保护
    // ------------------------------------------------------------------

    @Test
    fun `16 旧版Windows协议小于2删除项目与解绑project_uuid被服务端拦截普通编辑放行新版协议正常生效`() {
        val root = Files.createTempDirectory("yiqi-p6-legacywin-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath())).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val newWin = openSyncDevice(root, "new-win", "windows-new", deviceName = "Windows 11")
        val legacyDir = File(root, "legacy-win").apply { mkdirs() }
        val legacyDb = SchemaMigrations.openAndMigrate(
            JdbcSqliteDriver("jdbc:sqlite:" + File(legacyDir, "legacy-sync.db").absolutePath), now,
        )
        try {
            val pid = ProjectActions.createProject(newWin.db, "受保护项目", "保护描述", color = 1L, nowMillis = now, uuid = "p-protect")!!
            val tid = ProjectActions.addMainTask(
                newWin.db, pid, "受保护任务", note = "原始备注", priority = 2L,
                due = now + 3_600_000L, nowMillis = now + 1, uuid = "t-protect",
            )!!
            newWin.engine.register(baseUrl, "p6-legacy@example.com", "secret123")
            newWin.engine.syncNow(includeMedia = false)

            val legacySession = SyncEngine(
                db = legacyDb,
                mediaDir = File(legacyDir, "legacy-media").apply { mkdirs() },
                stateDir = File(legacyDir, "legacy-sync").apply { mkdirs() },
                deviceId = "windows-legacy",
                deviceName = "Windows 10 Legacy",
            ).login(baseUrl, "p6-legacy@example.com", "secret123")
            val token = legacySession.accessToken

            fun projectData(title: String) = buildJsonObject {
                put("title", title); put("description", "保护描述"); put("color", 1L); put("icon", 0L)
                put("target_date", JsonNull); put("status", 0L); put("pin", 0L); put("sort", 1L)
                put("created", now); put("default_view", "list")
            }
            fun taskData(title: String, projectUuid: String?) = buildJsonObject {
                put("title", title); put("done", 0L); put("created", now); put("due", now + 3_600_000L)
                put("end", JsonNull); put("note", "原始备注"); put("priority", 2L); put("completed", JsonNull)
                put("list_uuid", JsonNull); put("remind", JsonNull); put("private", 0L)
                if (projectUuid == null) put("project_uuid", JsonNull) else put("project_uuid", projectUuid)
                put("sort", 1L); put("exec_status", 0L); put("follow_up_date", JsonNull)
            }
            fun change(table: String, uuid: String, updatedAt: Long, deleted: Long, data: JsonObject) = buildJsonObject {
                put("table", table); put("uuid", uuid); put("updated_at", updatedAt); put("deleted", deleted); put("data", data)
            }
            fun push(protocol: Long, deviceId: String, changes: List<JsonObject>): JsonObject {
                val body = buildJsonObject {
                    put("device_id", deviceId)
                    put("protocol_version", protocol)
                    put("changes", buildJsonArray { changes.forEach { add(it) } })
                }
                return httpPostJson("$baseUrl/api/v1/sync/push", token, body.toString())
            }

            // 旧版协议 < 2：项目墓碑与任务解绑均被拒绝；普通任务编辑放行
            val legacyResp = push(
                1L, "windows-legacy",
                listOf(
                    change("projects", "p-protect", now + 1000, now + 1000, projectData("受保护项目")),
                    change("tasks", "t-protect", now + 1001, 0L, taskData("受保护任务", null)),
                    change("tasks", "t-protect", now + 1002, 0L, taskData("旧版普通编辑", "p-protect")),
                ),
            )
            val accepted = legacyResp["accepted"]!!.jsonArray
            val rejected = legacyResp["rejected"]!!.jsonArray
            assertTrue(accepted.any { it.jsonObject["table"]!!.jsonPrimitive.content == "tasks" && it.jsonObject["uuid"]!!.jsonPrimitive.content == "t-protect" })
            assertTrue(rejected.any { it.jsonObject["table"]!!.jsonPrimitive.content == "projects" && it.jsonObject["uuid"]!!.jsonPrimitive.content == "p-protect" })
            assertTrue(rejected.any { it.jsonObject["table"]!!.jsonPrimitive.content == "tasks" && it.jsonObject["uuid"]!!.jsonPrimitive.content == "t-protect" })
            assertEquals(1, rejected.count { it.jsonObject["table"]!!.jsonPrimitive.content == "tasks" })
            // 普通编辑只有最后一次 updated_at 更新；被拒绝的解绑未写入服务端
            serverDbQuery(serverData, "SELECT deleted FROM projects WHERE uuid = 'p-protect'") { it.getLong(1) }
                .let { assertEquals(0L, it) }
            serverDbQuery(serverData, "SELECT project_uuid, title FROM tasks WHERE uuid = 't-protect'") { rs ->
                assertEquals("p-protect", rs.getString(1))
                assertEquals("旧版普通编辑", rs.getString(2))
            }

            // 新版协议 2：项目删除与任务解绑正常生效
            val newResp = push(
                2L, "windows-new",
                listOf(
                    change("projects", "p-protect", now + 2000, now + 2000, projectData("受保护项目")),
                    change("tasks", "t-protect", now + 2001, 0L, taskData("新版解绑", null)),
                ),
            )
            assertEquals(2, newResp["accepted"]!!.jsonArray.size)
            assertTrue(newResp["rejected"]!!.jsonArray.isEmpty())
            serverDbQuery(serverData, "SELECT deleted FROM projects WHERE uuid = 'p-protect'") { it.getLong(1) }
                .let { assertEquals(now + 2000, it) }
            serverDbQuery(serverData, "SELECT project_uuid FROM tasks WHERE uuid = 't-protect'") { rs ->
                assertNull(rs.getString(1))
            }
            assertTrue(tid > 0L)
        } finally {
            runCatching { legacyDb.driver.close() }
            runCatching { newWin.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    private fun httpPostJson(url: String, token: String, body: String): JsonObject {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            assertEquals(200, conn.responseCode)
            val text = conn.inputStream.use { String(it.readBytes(), StandardCharsets.UTF_8) }
            return Json.parseToJsonElement(text).jsonObject
        } finally {
            conn.disconnect()
        }
    }

    private fun <T> serverDbQuery(serverData: File, sql: String, read: (java.sql.ResultSet) -> T): T {
        val jdbcUrl = "jdbc:sqlite:" + File(serverData, "yiqi-server.db").absolutePath
        DriverManager.getConnection(jdbcUrl).use { conn ->
            conn.createStatement().use { st ->
                st.executeQuery(sql).use { rs ->
                    assertTrue(rs.next(), "no row for $sql")
                    return read(rs)
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 附加回归：Reminds.replace 幂等与 selectActiveRemindersWithTask 过滤
    // ------------------------------------------------------------------

    @Test
    fun `Reminds replace 对相同分钟集合幂等保护并保留UUID与snooze且对重复分钟去重对齐`() {
        val db = memDb()
        try {
            db.yiqi.tasksQueries.insertOneOff("提醒幂等任务", "", 0L, 0L, now, now + 3_600_000L, null, null, "t-rem-idem", now)
            val taskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-rem-idem").executeAsOne()
            Reminds.replace(db, taskId, listOf(10, 0), now + 1)
            val initial = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()
            assertEquals(listOf(0L, 10L), initial.map { it.minutes })
            val zeroRow = initial[0]
            db.yiqi.remindersQueries.setSnooze(now + 600_000L, now + 50, zeroRow._id)
            val before = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            assertEquals(2, before.size)

            // 相同集合（含乱序、重复、负数）→ 直接返回：零软删、零插入、UUID/snooze/updated_at 原样保留
            Reminds.replace(db, taskId, listOf(10, 0, 10, -5), now + 60)
            val afterSame = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            assertEquals(2, afterSame.size)
            assertEquals(before.map { it._id to it.uuid }.toSet(), afterSame.map { it._id to it.uuid }.toSet())
            assertEquals(now + 600_000L, afterSame.single { it._id == zeroRow._id }.snooze)
            assertEquals(now + 50, afterSame.single { it._id == zeroRow._id }.updated_at)
            assertEquals(0, afterSame.count { it.deleted != 0L })

            // 注入手工重复分钟行 → replace 应保留首条并软删多余重复行
            db.yiqi.remindersQueries.insertReminderFull(taskId, 10L, null, 0L, "dup-rem-minute-10", now + 70)
            val afterDupInsert = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()
            assertEquals(3, afterDupInsert.size)
            Reminds.replace(db, taskId, listOf(0, 10), now + 80)
            val aligned = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()
            assertEquals(listOf(0L, 10L), aligned.map { it.minutes })
            assertEquals(2, aligned.size)
            val allAfterAlign = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            assertEquals(3, allAfterAlign.size)
            assertEquals(1, allAfterAlign.count { it.deleted == now + 80 })
            assertEquals(setOf("dup-rem-minute-10"), allAfterAlign.filter { it.deleted == now + 80 }.mapNotNull { it.uuid }.toSet())
            assertEquals(now + 600_000L, aligned.single { it.minutes == 0L }.snooze)

            // 追加新分钟：保留既有 UUID/snooze，仅插入新增分钟行
            val keptTenUuid = aligned.single { it.minutes == 10L }.uuid
            val keptZeroUuid = aligned.single { it.minutes == 0L }.uuid
            Reminds.replace(db, taskId, listOf(30, 10, 0), now + 90)
            val expanded = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()
            assertEquals(listOf(0L, 10L, 30L), expanded.map { it.minutes })
            assertEquals(keptZeroUuid, expanded.single { it.minutes == 0L }.uuid)
            assertEquals(keptTenUuid, expanded.single { it.minutes == 10L }.uuid)
            assertEquals(now + 600_000L, expanded.single { it.minutes == 0L }.snooze)
            assertEquals(now + 90, expanded.single { it.minutes == 30L }.updated_at)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `selectActiveRemindersWithTask 准确过滤软删提醒已完成任务已删任务与待规划任务`() {
        val db = memDb()
        try {
            fun addTask(title: String, due: Long?, done: Long, deleted: Long, uuid: String): Long {
                db.yiqi.tasksQueries.insertOneOff(
                    title, "", 0L, 0L, now, due, null, null, uuid, now,
                )
                val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
                if (done != 0L) db.yiqi.tasksQueries.markCompleted(now, now + 1, id)
                if (deleted != 0L) db.yiqi.tasksQueries.softDeleteTask(now, now + 2, id)
                return id
            }
            val activeId = addTask("存活已排期", now + 3_600_000L, 0L, 0L, "t-active")
            val doneId = addTask("已完成任务", now + 3_600_000L, 1L, 0L, "t-done")
            val deletedId = addTask("已删任务", now + 3_600_000L, 0L, 1L, "t-deleted")
            val unscheduledId = addTask("待规划任务", null, 0L, 0L, "t-unscheduled")

            fun addReminder(taskId: Long, minutes: Long, uuid: String, deleted: Long = 0L, snooze: Long? = null) {
                db.yiqi.remindersQueries.insertReminderFull(
                    task = taskId, minutes = minutes, snooze = snooze, deleted = deleted,
                    uuid = uuid, updated_at = now,
                )
            }
            addReminder(activeId, 15L, "r-active", snooze = null)
            addReminder(activeId, 30L, "r-active-tombstone", deleted = now + 10)
            addReminder(doneId, 5L, "r-done")
            addReminder(deletedId, 5L, "r-deleted")
            addReminder(unscheduledId, 5L, "r-unscheduled")

            val rows = db.yiqi.remindersQueries.selectActiveRemindersWithTask().executeAsList()
            assertEquals(1, rows.size)
            val row = rows.single()
            assertEquals("r-active", row.uuid)
            assertEquals(activeId, row.task)
            assertEquals("存活已排期", row.task_title)
            assertEquals(now + 3_600_000L, row.task_due)
            assertEquals(15L, row.minutes)
            assertEquals(0L, row.deleted)
            assertTrue(rows.none { it.task in setOf(doneId, deletedId, unscheduledId) })
            assertTrue(rows.none { it.uuid == "r-active-tombstone" })
        } finally {
            db.driver.close()
        }
    }
}
