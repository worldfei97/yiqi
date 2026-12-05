package io.github.wufei.yiqi.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.YiqiDatabase
import io.github.wufei.yiqi.e2e.E2ETestSupport
import io.github.wufei.yiqi.server.ServerConfig
import io.github.wufei.yiqi.server.YiqiServer
import io.github.wufei.yiqi.sync.SyncEngine
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MultiLevelSubtasksTest {

    private val now = 1_764_000_000_000L

    @Test
    fun `v6 到 v7 迁移补齐 subs 的 parent_id 与 priority 并保留存量数据`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            E2ETestSupport.seedLegacyV02Schema(driver, targetSchemaVersion = 4L, reportedUserVersion = 4L)
            YiqiDatabase.Schema.migrate(driver, 4L, 6L).value
            SchemaMigrations.writeUserVersion(driver, 6L)
            driver.execute(
                null,
                "INSERT INTO tasks (title, created, due, done, uuid, updated_at) VALUES ('测试待办', 10, 20, 0, 't-1', 10)",
                0,
                null,
            )
            driver.execute(
                null,
                "INSERT INTO subs (task, title, done, sort, uuid, updated_at) VALUES (1, '旧子任务', 0, 0, 's-old', 10)",
                0,
                null,
            )

            val db = SchemaMigrations.openAndMigrate(driver, now)
            assertEquals(7L, SchemaMigrations.readUserVersion(driver))
            val cols = SchemaMigrations.tableColumns(driver, "subs")
            assertTrue("parent_id" in cols)
            assertTrue("priority" in cols)

            val sub = db.yiqi.subsQueries.selectForTask(1L).executeAsList().single()
            assertEquals("旧子任务", sub.title)
            assertNull(sub.parent_id)
            assertEquals(0L, sub.priority)
        } finally {
            driver.close()
        }
    }

    @Test
    fun `多级子任务添加、优先级、级联勾选、同级排序与级联删除`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            db.yiqi.tasksQueries.insertOneOff("项目待办", "", 3L, 0L, now, now + 3600_000L, null, null, "t-1", now)
            val taskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-1").executeAsOne()

            val root1 = ProjectActions.addSubtask(db, taskId, "阶段一", now, priority = 3L)!!
            val root2 = ProjectActions.addSubtask(db, taskId, "阶段二", now + 1, priority = 2L)!!
            val child1 = ProjectActions.addSubtask(db, taskId, "任务1.1", now + 2, parentId = root1, priority = 2L)!!
            val grand1 = ProjectActions.addSubtask(db, taskId, "步骤1.1.1", now + 3, parentId = child1, priority = 0L)!!

            // 优先级修改与归一化
            ProjectActions.setSubtaskPriority(db, grand1, 3L, now + 4)
            assertEquals(3L, db.yiqi.subsQueries.selectSubById(grand1).executeAsOne().priority)
            ProjectActions.setSubtaskPriority(db, grand1, 1L, now + 5)
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(grand1).executeAsOne().priority)

            // 统计后代数量
            assertEquals(2, ProjectActions.countSubtaskDescendants(db, root1))
            assertEquals(1, ProjectActions.countSubtaskDescendants(db, child1))
            assertEquals(0, ProjectActions.countSubtaskDescendants(db, grand1))

            // 勾选父级 -> 所有后代联动勾选
            ProjectActions.toggleSubtaskCascade(db, root1, true, now + 10)
            assertEquals(1L, db.yiqi.subsQueries.selectSubById(root1).executeAsOne().done)
            assertEquals(1L, db.yiqi.subsQueries.selectSubById(child1).executeAsOne().done)
            assertEquals(1L, db.yiqi.subsQueries.selectSubById(grand1).executeAsOne().done)
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(root2).executeAsOne().done)

            // 取消最底层 -> 直系祖先联动恢复未完成
            ProjectActions.toggleSubtaskCascade(db, grand1, false, now + 20)
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(grand1).executeAsOne().done)
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(child1).executeAsOne().done)
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(root1).executeAsOne().done)

            // 同级排序仅影响同一 parent_id 兄弟
            ProjectActions.moveSubtaskSibling(db, taskId, root2, up = true, now + 30)
            val roots = db.yiqi.subsQueries.selectForTask(taskId).executeAsList().filter { it.parent_id == null }
            assertEquals(listOf(root2, root1), roots.map { it._id })

            // 级联软删整棵子树
            val deletedCount = ProjectActions.softDeleteSubtaskCascade(db, root1, now + 40)
            assertEquals(3, deletedCount)
            val remaining = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
            assertEquals(listOf(root2), remaining.map { it._id })
        } finally {
            driver.close()
        }
    }

    @Test
    fun `Backup v16 导出与恢复完整保留多级子任务与优先级`() {
        val srcDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val dstDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val mediaRoot = Files.createTempDirectory("yiqi-bk16-").toFile()
        try {
            val srcDb = SchemaMigrations.openAndMigrate(srcDriver, now)
            srcDb.yiqi.tasksQueries.insertOneOff("备份项目", "", 3L, 0L, now, now + 3600_000L, null, null, "t-bk", now)
            val taskId = srcDb.yiqi.tasksQueries.selectTaskIdByUuid("t-bk").executeAsOne()
            val pId = ProjectActions.addSubtask(srcDb, taskId, "父级", now, priority = 3L)!!
            val cId = ProjectActions.addSubtask(srcDb, taskId, "子级", now + 1, parentId = pId, priority = 2L)!!
            ProjectActions.toggleSubtaskCascade(srcDb, cId, true, now + 2)

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, srcDb)

            val dstDb = SchemaMigrations.openAndMigrate(dstDriver, now)
            Backup.importFrom(out.toByteArray(), dstDb, File(mediaRoot, "media").apply { mkdirs() })

            val restoredSubs = dstDb.yiqi.subsQueries.selectForTask(
                dstDb.yiqi.tasksQueries.selectTaskIdByUuid("t-bk").executeAsOne(),
            ).executeAsList()
            assertEquals(2, restoredSubs.size)
            val rParent = restoredSubs.first { it.title == "父级" }
            val rChild = restoredSubs.first { it.title == "子级" }
            assertNull(rParent.parent_id)
            assertEquals(3L, rParent.priority)
            assertEquals(rParent._id, rChild.parent_id)
            assertEquals(2L, rChild.priority)
            assertEquals(1L, rChild.done)
        } finally {
            srcDriver.close()
            dstDriver.close()
            mediaRoot.deleteRecursively()
        }
    }

    @Test
    fun `SyncEngine 与服务端双向同步完整保留多级子任务 parent_uuid 与 priority`() {
        val root = Files.createTempDirectory("yiqi-sync-sub-").toFile()
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "srv").toPath())).start()
        val baseUrl = "http://127.0.0.1:${server.port}"

        fun openDevice(name: String, devId: String): Pair<SyncEngine, io.github.wufei.yiqi.db.Db> {
            val dir = File(root, name).apply { mkdirs() }
            val driver = JdbcSqliteDriver("jdbc:sqlite:" + File(dir, "yiqi.db").absolutePath)
            val db = SchemaMigrations.openAndMigrate(driver, now)
            val eng = SyncEngine(db, File(dir, "media").apply { mkdirs() }, File(dir, "sync").apply { mkdirs() }, devId, name)
            return eng to db
        }

        val (engA, dbA) = openDevice("dev-a", "a")
        val (engB, dbB) = openDevice("dev-b", "b")
        try {
            engA.register(baseUrl, "tree@example.com", "secret123")
            dbA.yiqi.tasksQueries.insertOneOff("跨端项目", "", 3L, 0L, now, now + 3600_000L, null, null, "t-sync", now)
            val taskIdA = dbA.yiqi.tasksQueries.selectTaskIdByUuid("t-sync").executeAsOne()
            val pIdA = ProjectActions.addSubtask(dbA, taskIdA, "根子任务", now, uuid = "s-root", priority = 3L)!!
            ProjectActions.addSubtask(dbA, taskIdA, "二层子任务", now + 1, uuid = "s-child", parentId = pIdA, priority = 2L)!!

            engA.syncNow()

            engB.login(baseUrl, "tree@example.com", "secret123")
            engB.syncNow()

            val taskIdB = dbB.yiqi.tasksQueries.selectTaskIdByUuid("t-sync").executeAsOne()
            val subsB = dbB.yiqi.subsQueries.selectForTask(taskIdB).executeAsList()
            assertEquals(2, subsB.size)
            val rootB = subsB.firstOrNull { it.uuid == "s-root" }
            val childB = subsB.firstOrNull { it.uuid == "s-child" }
            assertNotNull(rootB)
            assertNotNull(childB)
            assertNull(rootB.parent_id)
            assertEquals(3L, rootB.priority)
            assertEquals(rootB._id, childB.parent_id)
            assertEquals(2L, childB.priority)
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }
}
