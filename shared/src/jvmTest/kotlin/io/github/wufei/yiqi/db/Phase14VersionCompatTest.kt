package io.github.wufei.yiqi.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.backup.Backup
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 发布前回归（对照 windows-review-81dde02/Compat）：同号 v8 结构冲突修复与备份版本策略。 */
class Phase14VersionCompatTest {

    @Test
    fun `历史开发版同号 v8 缺列可安全升级到 v9 且保留数据并容忍多余 pending 列`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            YiqiDatabase.Schema.create(driver).value
            // 模拟 Phase 1.2 开发版 v8：缺 exec_status/follow_up_date/default_view/app_meta/关联表，多出 pending 列
            driver.execute(null, "DROP TABLE app_meta", 0, null)
            driver.execute(null, "DROP TABLE project_notes", 0, null)
            driver.execute(null, "DROP TABLE project_templates", 0, null)
            driver.execute(null, "ALTER TABLE tasks DROP COLUMN exec_status", 0, null)
            driver.execute(null, "ALTER TABLE tasks DROP COLUMN follow_up_date", 0, null)
            driver.execute(null, "ALTER TABLE projects DROP COLUMN default_view", 0, null)
            driver.execute(null, "ALTER TABLE tasks ADD COLUMN pending INTEGER NOT NULL DEFAULT 0", 0, null)
            driver.execute(null, "INSERT INTO projects (_id,title,description,color,icon,status,pin,sort,created,deleted,uuid,updated_at) VALUES (1,'旧项目','',1,0,0,0,1,1000,0,'p-old',1000)", 0, null)
            driver.execute(null, "INSERT INTO tasks (_id,title,done,created,due,note,priority,private,deleted,project_id,sort,uuid,updated_at) VALUES (1,'旧任务',0,1000,NULL,'备注',2,0,0,NULL,1,'t-old',1000)", 0, null)
            driver.execute(null, "UPDATE tasks SET pending = 1 WHERE _id = 1", 0, null)
            SchemaMigrations.writeUserVersion(driver, 8L)

            val db = SchemaMigrations.openAndMigrate(driver, 5000L)
            assertEquals(9L, SchemaMigrations.readUserVersion(driver))
            assertTrue(SchemaMigrations.tableExists(driver, "app_meta"))
            assertTrue(SchemaMigrations.tableExists(driver, "project_notes"))
            assertTrue(SchemaMigrations.tableExists(driver, "project_templates"))
            val cols = SchemaMigrations.tableColumns(driver, "tasks")
            assertTrue("exec_status" in cols && "follow_up_date" in cols)
            assertTrue("default_view" in SchemaMigrations.tableColumns(driver, "projects"))
            val project = db.yiqi.projectsQueries.selectProjectById(1).executeAsOne()
            assertEquals("旧项目", project.title)
            assertEquals("list", project.default_view)
            val task = db.yiqi.tasksQueries.selectTaskById(1).executeAsOne()
            assertEquals("旧任务", task.title)
            assertEquals("备注", task.note)
            // 多余 pending 列不参与 SQLDelight 查询，数据仍可正常读写
            db.yiqi.tasksQueries.updateTaskWithProject("新标题", "备注", 2, null, null, null, null, 6000L, 1L)
            assertEquals("新标题", db.yiqi.tasksQueries.selectTaskById(1).executeAsOne().title)
        } finally {
            driver.close()
        }
    }

    @Test
    fun `正式 v8 缺 app_meta 可幂等升级到 v9`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            YiqiDatabase.Schema.create(driver).value
            driver.execute(null, "DROP TABLE app_meta", 0, null)
            SchemaMigrations.writeUserVersion(driver, 8L)
            val db = SchemaMigrations.openAndMigrate(driver, 5000L)
            assertEquals(9L, SchemaMigrations.readUserVersion(driver))
            assertTrue(SchemaMigrations.tableExists(driver, "app_meta"))
            // 再次打开严格幂等
            SchemaMigrations.openAndMigrate(driver, 6000L)
            assertEquals(9L, SchemaMigrations.readUserVersion(driver))
        } finally {
            driver.close()
        }
    }

    @Test
    fun `备份版本策略接受历史 schema17 和 18 并拒绝更高版本`() {
        assertEquals(19L, Backup.SCHEMA)
        val dir = Files.createTempDirectory("yiqi-p14-ver-").toFile()
        try {
            for (schema in listOf(17L, 18L, 19L)) {
                val json = """
                    {"app":"yiqi","format":1,"schema":$schema,"exported":1000,
                     "protection":{"projects":[],"tasks":[]},
                     "tables":{"tasks":[{"_id":1,"title":"兼容","done":0,"created":1000,"due":null,
                       "note":"","priority":0,"private":0,"deleted":0,"project_id":null,"sort":1,
                       "exec_status":0,"follow_up_date":null,"pending":1,
                       "uuid":"t-compat","updated_at":1000}]}}
                """.trimIndent().toByteArray(Charsets.UTF_8)
                val db = memDb()
                try {
                    val result = Backup.importFrom(json, db, java.io.File(dir, "media-$schema").apply { mkdirs() })
                    assertEquals(1, result.tasks, "schema $schema 应可导入")
                    val task = db.yiqi.tasksQueries.selectTaskById(
                        db.yiqi.tasksQueries.selectTaskIdByUuid("t-compat").executeAsOne(),
                    ).executeAsOne()
                    assertEquals("兼容", task.title)
                } finally {
                    db.driver.close()
                }
            }
            val tooNew = """{"app":"yiqi","format":1,"schema":20,"tables":{"tasks":[]}}""".toByteArray()
            val db = memDb()
            try {
                assertFailsWith<IllegalArgumentException> {
                    Backup.importFrom(tooNew, db, java.io.File(dir, "media-20").apply { mkdirs() })
                }
            } finally {
                db.driver.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
