@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.sync

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.LegacyDataGuard
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.server.ServerConfig
import io.github.wufei.yiqi.server.YiqiServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Properties
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/**
 * 发布前回归（对照 windows-review-81dde02/RestoreProbe）：
 * 旧版清理过的 schema 16/17/18 备份恢复、直接升级后的库均不得把项目误删/任务解绑传播给健康设备；
 * 同时覆盖远端较新编辑/删除、本地较新编辑、旧格式保护条目清理与正常移动/解绑/删除/恢复。
 */
class Phase14RestoreProtectionTest {

    private val projectUuid = "p14-11111111"
    private val waitingUuid = "t14-22222222"
    private val scheduledUuid = "t14-33333333"
    private val rootSubUuid = "s14-44444444"
    private val childSubUuid = "s14-55555555"
    private val email = "phase14@example.test"
    private val password = "secret123"

    private fun fixture(schema: Int, damaged: Boolean, carryProtection: Boolean = false): ByteArray {
        val projectDeleted = if (damaged) 2000L else 0L
        val projectUpdated = if (damaged) 2000L else 1000L
        val taskUpdated = if (damaged) 2000L else 1000L
        val taskProject = if (damaged) "null" else "1"
        val pendingField = if (schema >= 17) ",\"pending\":${if (damaged) 1 else 0}" else ""
        val protection = if (carryProtection) {
            ""","protection":{"projects":["$projectUuid"],"tasks":["$waitingUuid","$scheduledUuid"]}"""
        } else ""
        return """
            {"app":"yiqi","format":1,"schema":$schema,"exported":3000$protection,
             "tables":{
              "projects":[{"_id":1,"title":"项目14","description":"","color":1,"icon":0,
                           "target_date":null,"status":0,"pin":0,"sort":1,"created":1000,
                           "deleted":$projectDeleted,"uuid":"$projectUuid","updated_at":$projectUpdated,
                           "default_view":"list"}],
              "tasks":[
                {"_id":1,"title":"waiting","done":0,"created":1000,"due":null,"remind":null,
                 "note":"旧备注","priority":2,"private":0,"series":null,"slot":null,"completed":null,
                 "list_id":null,"end":null,"deleted":0,"project_id":$taskProject,"sort":1,
                 "exec_status":0,"follow_up_date":null$pendingField,
                 "uuid":"$waitingUuid","updated_at":$taskUpdated},
                {"_id":2,"title":"scheduled","done":0,"created":1000,"due":5000,"remind":null,
                 "note":"","priority":3,"private":0,"series":null,"slot":null,"completed":null,
                 "list_id":null,"end":9000,"deleted":0,"project_id":$taskProject,"sort":2,
                 "exec_status":0,"follow_up_date":null$pendingField,
                 "uuid":"$scheduledUuid","updated_at":$taskUpdated}
              ],
              "subs":[
                {"_id":1,"task":1,"parent_id":null,"title":"父","done":0,"priority":3,
                 "sort":1,"deleted":0,"uuid":"$rootSubUuid","updated_at":1000},
                {"_id":2,"task":1,"parent_id":1,"title":"子","done":0,"priority":2,
                 "sort":2,"deleted":0,"uuid":"$childSubUuid","updated_at":1000}
              ]
            }}
        """.trimIndent().toByteArray(Charsets.UTF_8)
    }

    @Test
    fun cleanupAfterOfflineEdits() = verifyCleanupOrder()

    @Test
    fun projectOnlyTombstone() = verifyCleanupOrder(projectOnly = true)

    @Test
    fun damagedDeviceUploadsFirst() = verifyCleanupOrder(damagedFirst = true)

    @Test
    fun localPriorityBeforeFirstPull() = verifyCleanupOrder(localPriority = true)

    @Test
    fun reimportWhileLoggedInReplaysAlreadySeenRows() = verifyCleanupOrder(importAgain = true)

    private fun verifyCleanupOrder(
        projectOnly: Boolean = false, damagedFirst: Boolean = false, localPriority: Boolean = false,
        importAgain: Boolean = false,
    ) {
        val root = Files.createTempDirectory("yiqi-legacy-sync-").toFile()
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "server").toPath())).start()
        val dirA = File(root, "A")
        val dirB = File(root, "B")
        val a = openDevice(dirA)
        var b = openDevice(dirB)
        try {
            val url = "http://127.0.0.1:${server.port}"
            import(a, dirA, fixture(16, damaged = false))
            val damaged = fixture(16, damaged = true)
            import(b, dirB, if (projectOnly) {
                (damaged.decodeToString().substringBefore("\"tasks\":") + "\"tasks\":[],\"subs\":[]}}").encodeToByteArray()
            } else damaged)
            val qa = a.yiqi.tasksQueries
            qa.updateTaskWithProject("A-edited", "new content", 2L, null, null, null, projectId(a, projectUuid), 1500L, taskId(a, waitingUuid))
            qa.softDeleteTask(1500L, 1500L, taskId(a, scheduledUuid))
            if (localPriority) {
                val qb = b.yiqi.tasksQueries
                val row = qb.selectTaskById(taskId(b, waitingUuid)).executeAsOne()
                qb.updateTaskWithProject(row.title, row.note, 3L, null, null, null, null, 3000L, row._id)
            }
            // 再导出后重新导入，确保保护证据不依赖内存。
            if (!projectOnly) import(b, dirB, export(b))
            repeat(3) { b.driver.close(); b = openDevice(dirB) }
            val ea = engine(a, dirA, "windows-A")
            val eb = engine(b, dirB, "windows-B")
            ea.register(url, email, password)
            eb.login(url, email, password)
            if (damagedFirst) {
                val pending = eb.syncNow(includeMedia = false)
                assertTrue(pending.lastSyncResult.contains("待确认"))
            }
            ea.syncNow(includeMedia = false)
            if (importAgain) {
                eb.syncNow(includeMedia = false)
                import(b, dirB, damaged)
                val recovered = eb.syncNow(includeMedia = false)
                assertTrue(File(assertNotNull(recovered.preSyncBackup)).isFile)
                assertTrue(recovered.lastSyncResult.contains("同步前备份"))
                assertTrue(!LegacyDataGuard.needsReplay(b))
            }
            repeat(2) { eb.syncNow(includeMedia = false); ea.syncNow(includeMedia = false) }
            for (db in listOf(a, b)) {
                val tasks = db.yiqi.tasksQueries
                val waiting = tasks.selectTaskById(taskId(db, waitingUuid)).executeAsOne()
                val scheduled = tasks.selectTaskById(taskId(db, scheduledUuid)).executeAsOne()
                assertEquals(1, db.yiqi.projectsQueries.selectAliveProjects().executeAsList().size)
                assertEquals("A-edited", waiting.title)
                assertEquals("new content", waiting.note)
                assertEquals(if (localPriority) 3L else 2L, waiting.priority)
                assertEquals(projectId(db, projectUuid), waiting.project_id)
                assertEquals(1500L, scheduled.deleted)
                assertEquals(2, db.yiqi.subsQueries.selectForTask(waiting._id).executeAsList().size)
            }
        } finally {
            a.driver.close()
            b.driver.close()
            server.close()
            root.deleteRecursively()
        }
    }

    private fun openDevice(dir: File): Db {
        dir.mkdirs()
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(dir, "tasks.db").absolutePath}", Properties())
        return SchemaMigrations.openAndMigrate(driver, 50_000L, runDataMigration = true)
    }

    private fun import(db: Db, dir: File, bytes: ByteArray) {
        Backup.importFrom(bytes, db, File(dir, "media").apply { mkdirs() })
    }

    private fun export(db: Db): ByteArray = ByteArrayOutputStream().also { out ->
        Backup.exportTo(out, db, null, null) { null }
    }.toByteArray()

    private fun dataJson(bytes: ByteArray): String {
        ZipInputStream(bytes.inputStream(), Charsets.UTF_8).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "data.json") return String(zip.readBytes(), Charsets.UTF_8)
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        error("data.json missing")
    }

    private fun engine(db: Db, dir: File, device: String): SyncEngine = SyncEngine(
        db = db,
        mediaDir = File(dir, "media").apply { mkdirs() },
        stateDir = File(dir, "sync").apply { mkdirs() },
        deviceId = device,
        deviceName = device,
        clock = System::currentTimeMillis,
    )

    private fun taskId(db: Db, uuid: String): Long =
        db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()

    private fun projectId(db: Db, uuid: String): Long? =
        db.yiqi.projectsQueries.selectProjectIdByUuid(uuid).executeAsOneOrNull()

    private fun taskProject(db: Db, uuid: String): Long? =
        db.yiqi.tasksQueries.selectTaskById(taskId(db, uuid)).executeAsOne().project_id

    private fun assertHealthy(db: Db, label: String) {
        val pid = projectId(db, projectUuid)
        assertNotNull(pid, "$label 必须有有效项目")
        assertEquals(0L, db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne().deleted, "$label 项目不得被软删")
        assertEquals(pid, taskProject(db, waitingUuid), "$label waiting 归属")
        assertEquals(pid, taskProject(db, scheduledUuid), "$label scheduled 归属")
        val subs = db.yiqi.subsQueries.selectForTask(taskId(db, waitingUuid)).executeAsList()
        assertEquals(2, subs.size, "$label 子任务数量")
        assertEquals(3L, subs.single { it.uuid == rootSubUuid }.priority)
        assertEquals(2L, subs.single { it.uuid == childSubUuid }.priority)
        assertEquals(
            subs.single { it.uuid == rootSubUuid }._id,
            subs.single { it.uuid == childSubUuid }.parent_id,
            "$label 父子关系",
        )
        assertTrue(LegacyDataGuard.protectedProjectUuids(db).isEmpty(), "$label 项目保护应已解除")
        assertTrue(LegacyDataGuard.protectedTaskUuids(db).isEmpty(), "$label 任务保护应已解除")
    }

    private fun runRestoreScenario(schema: Int, carryProtection: Boolean, label: String) {
        val root = Files.createTempDirectory("yiqi-p14-$label-").toFile()
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "server").toPath())).start()
        val url = "http://127.0.0.1:${server.port}"
        val dirA = File(root, "A")
        val dirB = File(root, "B")
        val dbA = openDevice(dirA)
        val dbB = openDevice(dirB)
        try {
            import(dbA, dirA, fixture(16, damaged = false))
            import(dbB, dirB, fixture(schema, damaged = true, carryProtection = carryProtection))
            if (schema < 19) {
                assertTrue(LegacyDataGuard.protectedProjectUuids(dbB).contains(projectUuid), "$label 导入旧受损包应识别项目保护")
                assertTrue(LegacyDataGuard.protectedTaskUuids(dbB).containsAll(listOf(waitingUuid, scheduledUuid)))
            }
            // 连续重启三次（等价于关闭后重新打开同一文件）仍保留保护
            for (i in 1..3) {
                val reopened = openDevice(dirB)
                try {
                    assertTrue(LegacyDataGuard.protectedProjectUuids(reopened).contains(projectUuid), "$label 重启 $i 保护不得丢失")
                } finally {
                    reopened.driver.close()
                }
            }
            val engineA = engine(dbA, dirA, "windows-A")
            engineA.register(url, email, password)
            engineA.syncNow(includeMedia = false)
            assertHealthy(dbA, "$label A-before")
            val engineB = engine(dbB, dirB, "windows-B")
            engineB.login(url, email, password)
            engineB.syncNow(includeMedia = false)
            engineA.syncNow(includeMedia = false)
            assertHealthy(dbA, "$label A-after")
            assertHealthy(dbB, "$label B-after")
            assertEquals("waiting", dbB.yiqi.tasksQueries.selectTaskById(taskId(dbB, waitingUuid)).executeAsOne().title)
        } finally {
            dbA.driver.close()
            dbB.driver.close()
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun `受损 schema16 旧包恢复后双端 HTTP 同步不传播误删`() = runRestoreScenario(16, false, "schema16")

    @Test
    fun `受损 schema17 含历史 pending 列旧包可安全导入且不传播误删`() {
        // 先确认 schema17 的额外 pending 列被忽略、不报 no such column
        val db = openDevice(Files.createTempDirectory("yiqi-p14-s17-").toFile())
        try {
            import(db, Files.createTempDirectory("yiqi-p14-s17-m-").toFile(), fixture(17, damaged = true))
            assertEquals(2, db.yiqi.tasksQueries.selectAllTasks().executeAsList().count { it.deleted == 0L })
            assertTrue(LegacyDataGuard.protectedProjectUuids(db).contains(projectUuid))
        } finally {
            db.driver.close()
        }
        runRestoreScenario(17, false, "schema17")
    }

    @Test
    fun `受损 schema18 保护信息兼容导入并恢复`() = runRestoreScenario(18, true, "schema18")

    @Test
    fun `当前 schema19 再导出恢复仍保留保护且双端同步安全`() {
        val root = Files.createTempDirectory("yiqi-p14-export-").toFile()
        val srcDir = File(root, "src")
        val dbSrc = openDevice(srcDir)
        val dirA = File(root, "A")
        val dirB = File(root, "B")
        val dbA = openDevice(dirA)
        val dbB = openDevice(dirB)
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "server").toPath())).start()
        try {
            import(dbSrc, srcDir, fixture(17, damaged = true))
            val bytes = export(dbSrc)
            val json = dataJson(bytes)
            assertTrue(json.contains("\"schema\":19"), "当前导出版本应为 schema 19")
            assertTrue(json.contains("\"protection\""), "导出必须携带 protection")
            import(dbA, dirA, fixture(16, damaged = false))
            import(dbB, dirB, bytes)
            assertTrue(LegacyDataGuard.protectedProjectUuids(dbB).contains(projectUuid))
            assertTrue(LegacyDataGuard.protectedTaskUuids(dbB).containsAll(listOf(waitingUuid, scheduledUuid)))
            val url = "http://127.0.0.1:${server.port}"
            val engineA = engine(dbA, dirA, "windows-A")
            engineA.register(url, email, password)
            engineA.syncNow(includeMedia = false)
            val engineB = engine(dbB, dirB, "windows-B")
            engineB.login(url, email, password)
            engineB.syncNow(includeMedia = false)
            engineA.syncNow(includeMedia = false)
            assertHealthy(dbA, "schema19 A")
            assertHealthy(dbB, "schema19 B")
        } finally {
            dbSrc.driver.close()
            dbA.driver.close()
            dbB.driver.close()
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun `旧开发版 v8 受损库直接升级到 v9 后双端同步恢复项目归属`() {
        val root = Files.createTempDirectory("yiqi-p14-direct-").toFile()
        val dirA = File(root, "A")
        val dirB = File(root, "B")
        val dbA = openDevice(dirA)
        dirB.mkdirs()
        val driverB = JdbcSqliteDriver("jdbc:sqlite:${File(dirB, "tasks.db").absolutePath}", Properties())
        // 先按当前 schema 建表再标记成旧 v8，写入受损数据（模拟 1.2/开发版清理结果）
        SchemaMigrations.openAndMigrate(driverB, 100L, runDataMigration = false)
        val rawB = Db(driverB)
        driverB.execute(null, "DELETE FROM projects", 0, null)
        driverB.execute(null, "DELETE FROM tasks", 0, null)
        driverB.execute(null, "DELETE FROM subs", 0, null)
        driverB.execute(null, "DELETE FROM app_meta", 0, null)
        driverB.execute(null, "INSERT INTO projects (_id,title,description,color,icon,status,pin,sort,created,deleted,uuid,updated_at) VALUES (1,'项目14','',1,0,0,0,1,1000,2000,'$projectUuid',2000)", 0, null)
        driverB.execute(null, "INSERT INTO tasks (_id,title,done,created,due,note,priority,private,deleted,project_id,sort,uuid,updated_at,exec_status) VALUES (1,'waiting',0,1000,NULL,'旧备注',2,0,0,NULL,1,'$waitingUuid',2000,0)", 0, null)
        driverB.execute(null, "INSERT INTO tasks (_id,title,done,created,due,note,priority,private,deleted,project_id,sort,uuid,updated_at,exec_status) VALUES (2,'scheduled',0,1000,5000,'',3,0,0,NULL,2,'$scheduledUuid',2000,0)", 0, null)
        driverB.execute(null, "INSERT INTO subs (_id,task,parent_id,title,done,priority,sort,deleted,uuid,updated_at) VALUES (1,1,NULL,'父',0,3,1,0,'$rootSubUuid',1000)", 0, null)
        driverB.execute(null, "INSERT INTO subs (_id,task,parent_id,title,done,priority,sort,deleted,uuid,updated_at) VALUES (2,1,1,'子',0,2,2,0,'$childSubUuid',1000)", 0, null)
        SchemaMigrations.writeUserVersion(driverB, 8L)
        rawB.driver.close()

        val dbB = openDevice(dirB)
        try {
            import(dbA, dirA, fixture(16, damaged = false))
            assertTrue(LegacyDataGuard.protectedProjectUuids(dbB).contains(projectUuid), "直接升级必须识别旧版误删")
            assertTrue(LegacyDataGuard.protectedTaskUuids(dbB).containsAll(listOf(waitingUuid, scheduledUuid)))
            assertEquals(9L, SchemaMigrations.readUserVersion(dbB.driver))
            val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "server").toPath())).start()
            try {
                val url = "http://127.0.0.1:${server.port}"
                val engineA = engine(dbA, dirA, "windows-A")
                engineA.register(url, email, password)
                engineA.syncNow(includeMedia = false)
                val engineB = engine(dbB, dirB, "windows-B")
                engineB.login(url, email, password)
                engineB.syncNow(includeMedia = false)
                engineA.syncNow(includeMedia = false)
                assertHealthy(dbA, "直接升级 A")
                assertHealthy(dbB, "直接升级 B")
            } finally {
                server.stop()
            }
        } finally {
            dbA.driver.close()
            dbB.driver.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun `远端较新编辑与删除在本机恢复后正确应用且本地较新编辑可反向同步`() {
        val root = Files.createTempDirectory("yiqi-p14-remote-").toFile()
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "server").toPath())).start()
        val url = "http://127.0.0.1:${server.port}"
        val dirA = File(root, "A")
        val dirB = File(root, "B")
        val dbA = openDevice(dirA)
        val dbB = openDevice(dirB)
        try {
            import(dbA, dirA, fixture(16, damaged = false))
            import(dbB, dirB, fixture(16, damaged = true))
            val engineA = engine(dbA, dirA, "windows-A")
            engineA.register(url, email, password)
            engineA.syncNow(includeMedia = false)
            val engineB = engine(dbB, dirB, "windows-B")
            engineB.login(url, email, password)
            engineB.syncNow(includeMedia = false)
            engineA.syncNow(includeMedia = false)
            assertHealthy(dbB, "恢复后")

            // A 远端更新标题/备注并删除 scheduled（6000 较新）
            val aWaiting = taskId(dbA, waitingUuid)
            val aScheduled = taskId(dbA, scheduledUuid)
            dbA.yiqi.tasksQueries.updateTaskWithProject(
                "A-edited", "new remote note", 2L, null, null, null, projectId(dbA, projectUuid), 6000L, aWaiting,
            )
            dbA.yiqi.tasksQueries.softDeleteTask(6000L, 6000L, aScheduled)
            engineA.syncNow(includeMedia = false)

            // B 拉取两次、重启后再拉取
            engineB.syncNow(includeMedia = false)
            engineB.syncNow(includeMedia = false)
            dbB.driver.close()
            val dbBReopened = openDevice(dirB)
            try {
                val engineB2 = engine(dbBReopened, dirB, "windows-B")
                engineB2.syncNow(includeMedia = false)
                val bWaiting = dbBReopened.yiqi.tasksQueries.selectTaskById(taskId(dbBReopened, waitingUuid)).executeAsOne()
                assertEquals("A-edited", bWaiting.title)
                assertEquals("new remote note", bWaiting.note)
                assertEquals(projectId(dbBReopened, projectUuid), bWaiting.project_id)
                assertEquals(6000L, bWaiting.updated_at)
                val bScheduled = dbBReopened.yiqi.tasksQueries.selectTaskById(taskId(dbBReopened, scheduledUuid)).executeAsOne()
                assertEquals(6000L, bScheduled.deleted, "远端墓碑必须应用且重启后不复活")
                assertEquals(6000L, bScheduled.updated_at)

                // B 只改优先级（7000），两端保留 A 的新标题/备注与正确删除状态
                dbBReopened.yiqi.tasksQueries.updateTaskWithProject(
                    "A-edited", "new remote note", 3L, null, null, null, projectId(dbBReopened, projectUuid), 7000L, taskId(dbBReopened, waitingUuid),
                )
                engineB2.syncNow(includeMedia = false)
                engineA.syncNow(includeMedia = false)
                val aAfter = dbA.yiqi.tasksQueries.selectTaskById(aWaiting).executeAsOne()
                assertEquals("A-edited", aAfter.title)
                assertEquals("new remote note", aAfter.note)
                assertEquals(3L, aAfter.priority)
                assertEquals(7000L, aAfter.updated_at)
                assertTrue(dbA.yiqi.tasksQueries.selectTaskById(aScheduled).executeAsOne().deleted > 0L)
                assertNotNull(projectId(dbA, projectUuid))
                assertEquals(projectId(dbA, projectUuid), taskProject(dbA, waitingUuid))
                assertTrue(LegacyDataGuard.protectedProjectUuids(dbA).isEmpty())
                assertTrue(LegacyDataGuard.protectedTaskUuids(dbA).isEmpty())
            } finally {
                dbBReopened.driver.close()
            }
        } finally {
            dbA.driver.close()
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun `本地较新真实编辑保留内容与删除状态并恢复项目归属`() {
        val root = Files.createTempDirectory("yiqi-p14-local-").toFile()
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "server").toPath())).start()
        val url = "http://127.0.0.1:${server.port}"
        val dirA = File(root, "A")
        val dirB = File(root, "B")
        val dbA = openDevice(dirA)
        val dbB = openDevice(dirB)
        try {
            import(dbA, dirA, fixture(16, damaged = false))
            import(dbB, dirB, fixture(16, damaged = true))
            val engineA = engine(dbA, dirA, "windows-A")
            engineA.register(url, email, password)
            engineA.syncNow(includeMedia = false)
            // B 恢复后真实编辑（7000 较新于任何备份时间戳）
            val bWaiting = taskId(dbB, waitingUuid)
            dbB.yiqi.tasksQueries.updateTaskWithProject(
                "B-edited", "B newer note", 3L, null, null, null, null, 7000L, bWaiting,
            )
            dbB.yiqi.tasksQueries.softDeleteTask(7000L, 7000L, taskId(dbB, scheduledUuid))
            val engineB = engine(dbB, dirB, "windows-B")
            engineB.login(url, email, password)
            engineB.syncNow(includeMedia = false)
            engineA.syncNow(includeMedia = false)
            val aRow = dbA.yiqi.tasksQueries.selectTaskById(taskId(dbA, waitingUuid)).executeAsOne()
            assertEquals("B-edited", aRow.title)
            assertEquals("B newer note", aRow.note)
            assertEquals(3L, aRow.priority)
            assertEquals(projectId(dbA, projectUuid), aRow.project_id, "A 项目归属保持")
            assertTrue(dbA.yiqi.tasksQueries.selectTaskById(taskId(dbA, scheduledUuid)).executeAsOne().deleted > 0L)
            val bRow = dbB.yiqi.tasksQueries.selectTaskById(bWaiting).executeAsOne()
            assertEquals(projectId(dbB, projectUuid), bRow.project_id, "B 必须恢复权威项目归属")
            assertEquals("B-edited", bRow.title)
            assertEquals(7000L, bRow.updated_at, "恢复归属不得把本地真实编辑版本改写成旧值")
            assertTrue(LegacyDataGuard.protectedTaskUuids(dbB).isEmpty())
        } finally {
            dbA.driver.close()
            dbB.driver.close()
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun `健康旧包不触发保护且明确移动解绑删除恢复仍正常同步`() {
        val root = Files.createTempDirectory("yiqi-p14-normal-").toFile()
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "server").toPath())).start()
        val url = "http://127.0.0.1:${server.port}"
        val dirA = File(root, "A")
        val dirB = File(root, "B")
        val dbA = openDevice(dirA)
        val dbB = openDevice(dirB)
        try {
            import(dbA, dirA, fixture(16, damaged = false))
            import(dbB, dirB, fixture(17, damaged = false))
            assertTrue(LegacyDataGuard.protectedProjectUuids(dbB).isEmpty(), "健康包不得被标记为受损")
            val engineA = engine(dbA, dirA, "windows-A")
            engineA.register(url, email, password)
            engineA.syncNow(includeMedia = false)
            val engineB = engine(dbB, dirB, "windows-B")
            engineB.login(url, email, password)
            engineB.syncNow(includeMedia = false)
            val p1 = projectId(dbA, projectUuid)!!
            val tid = taskId(dbA, waitingUuid)
            // 明确移动到新项目
            dbA.yiqi.projectsQueries.insertProject("新项目", "", 2L, 0L, null, 0L, 0L, 2L, 3000L, "p14-new", 3000L)
            val p2 = projectId(dbA, "p14-new")!!
            io.github.wufei.yiqi.core.ProjectActions.assignTaskToProject(dbA, tid, p2, 4000L)
            engineA.syncNow(includeMedia = false)
            engineB.syncNow(includeMedia = false)
            assertEquals(projectId(dbB, "p14-new"), taskProject(dbB, waitingUuid))
            // 明确解绑
            io.github.wufei.yiqi.core.ProjectActions.assignTaskToProject(dbA, tid, null, 5000L)
            engineA.syncNow(includeMedia = false)
            engineB.syncNow(includeMedia = false)
            assertEquals(null, taskProject(dbB, waitingUuid), "明确解绑正常同步")
            // 明确删除项目（含任务）再恢复
            io.github.wufei.yiqi.core.ProjectActions.deleteProject(dbA, p1, deleteTasks = true, nowMillis = 6000L)
            engineA.syncNow(includeMedia = false)
            engineB.syncNow(includeMedia = false)
            assertTrue(dbB.yiqi.projectsQueries.selectProjectById(projectId(dbB, projectUuid)!!).executeAsOne().deleted > 0L)
            io.github.wufei.yiqi.core.ProjectActions.restoreProject(dbA, p1, restoreDeletedTasks = true, nowMillis = 7000L)
            engineA.syncNow(includeMedia = false)
            engineB.syncNow(includeMedia = false)
            assertEquals(0L, dbB.yiqi.projectsQueries.selectProjectById(projectId(dbB, projectUuid)!!).executeAsOne().deleted)
        } finally {
            dbA.driver.close()
            dbB.driver.close()
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun `旧格式 uuid 冒号时间戳保护条目可按解析 UUID 清理并保留无关项`() {
        val db = openDevice(Files.createTempDirectory("yiqi-p14-meta-").toFile())
        try {
            import(db, Files.createTempDirectory("yiqi-p14-meta-m-").toFile(), fixture(16, damaged = true))
            // 模拟 Phase 1.1 旧格式：uuid:timestamp 混合
            db.yiqi.app_metaQueries.upsertMeta(
                LegacyDataGuard.META_BLOCKED_PROJECTS,
                "$projectUuid:2000,unrelated-p:999",
            )
            db.yiqi.app_metaQueries.upsertMeta(
                LegacyDataGuard.META_BLOCKED_TASKS,
                "$waitingUuid:2000,$scheduledUuid:2000,unrelated-t:999",
            )
            assertTrue(LegacyDataGuard.protectedProjectUuids(db).containsAll(listOf(projectUuid, "unrelated-p")))
            LegacyDataGuard.clearProjectProtection(db, projectUuid)
            LegacyDataGuard.clearTaskProtection(db, waitingUuid)
            assertEquals(setOf("unrelated-p"), LegacyDataGuard.protectedProjectUuids(db))
            assertEquals(setOf(scheduledUuid, "unrelated-t"), LegacyDataGuard.protectedTaskUuids(db))
            // 重复写入规范化去重
            LegacyDataGuard.protectTask(db, "$waitingUuid:8888")
            assertEquals(setOf(waitingUuid, scheduledUuid, "unrelated-t"), LegacyDataGuard.protectedTaskUuids(db))
        } finally {
            db.driver.close()
        }
    }
}
