package io.github.wufei.yiqi.desktop

import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class UpgradeBackupTest {
    @Test
    fun lowSpaceStopsUpgradeAndRetryPreservesSource() {
        val dir = Files.createTempDirectory("yiqi-space-").toFile()
        try {
            val db = File(dir, "tasks.db")
            makeV7Db(db, wal = false).close()
            val before = db.readBytes()
            val root = File(dir, "backups")
            val failure = assertFailsWith<java.io.IOException> {
                DesktopApp.writePreUpgradeDbCopyTo(db, root, 7L) { 1L }
            }
            assertTrue("空间不足" in failure.message.orEmpty())
            assertTrue(before.contentEquals(db.readBytes()))
            assertTrue(root.listFiles().orEmpty().isEmpty())
            DesktopApp.writePreUpgradeDbCopyTo(db, root, 7L)
            checkBackup(root, 7L)
        } finally {
            dir.deleteRecursively()
        }
    }


    private fun makeV7Db(file: File, wal: Boolean = true): java.sql.Connection {
        val conn = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        conn.createStatement().use { st ->
            if (wal) st.execute("PRAGMA journal_mode=WAL")
            st.execute("PRAGMA user_version=7")
            st.execute("CREATE TABLE tasks (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, due INTEGER, uuid TEXT)")
            st.execute("INSERT INTO tasks (title, due, uuid) VALUES ('旧任务', NULL, 't-1')")
        }
        return conn
    }

    private fun checkBackup(dir: File, expectedVersion: Long) {
        val pre = dir.listFiles { f -> f.isDirectory && f.name.startsWith("pre-upgrade-v$expectedVersion-") }
            ?.singleOrNull()
        assertTrue(pre != null, "应生成 pre-upgrade-v$expectedVersion-* 目录")
        val copy = File(pre, "tasks.db")
        assertTrue(copy.isFile && copy.length() > 0L)
        DriverManager.getConnection("jdbc:sqlite:${copy.absolutePath}").use { c ->
            val check = c.createStatement().use { st ->
                st.executeQuery("PRAGMA quick_check").use { rs ->
                    val lines = ArrayList<String>()
                    while (rs.next()) lines += rs.getString(1)
                    lines
                }
            }
            assertEquals(listOf("ok"), check)
            assertEquals(expectedVersion, c.createStatement().use { st ->
                st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getLong(1) else -1L }
            })
            assertEquals(1, c.createStatement().use { st ->
                st.executeQuery("SELECT COUNT(*) FROM tasks").use { rs -> if (rs.next()) rs.getInt(1) else -1 }
            })
        }
    }

    @Test
    fun `升级前备份包含 WAL 数据且可读可校验`() {
        val dir = Files.createTempDirectory("yiqi-upgrade-backup-").toFile()
        val dbFile = File(dir, "tasks.db")
        val backupRoot = File(dir, "backups")
        val writer = makeV7Db(dbFile, wal = true)
        try {
            DesktopApp.writePreUpgradeDbCopyTo(dbFile, backupRoot, 7L)
            checkBackup(backupRoot, 7L)
            assertEquals(7L, DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getLong(1) else -1L }
                }
            }, "源库版本不应被备份过程修改")
        } finally {
            writer.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `备份目录不可写时抛出且源库保持可恢复并可重试`() {
        val dir = Files.createTempDirectory("yiqi-upgrade-fail-").toFile()
        val dbFile = File(dir, "tasks.db")
        val backupRoot = File(dir, "backups").apply { writeText("not a directory") }
        val writer = makeV7Db(dbFile, wal = false)
        try {
            val error = assertFailsWith<java.io.IOException> {
                DesktopApp.writePreUpgradeDbCopyTo(dbFile, backupRoot, 7L)
            }
            assertTrue(error.message!!.contains("备份"), "错误信息应明确说明备份失败：${error.message}")
            // 原库数据与版本未被修改
            DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { c ->
                assertEquals(7L, c.createStatement().use { st ->
                    st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getLong(1) else -1L }
                })
                assertEquals(1, c.createStatement().use { st ->
                    st.executeQuery("SELECT COUNT(*) FROM tasks").use { rs -> if (rs.next()) rs.getInt(1) else -1 }
                })
            }
            backupRoot.delete()
            DesktopApp.writePreUpgradeDbCopyTo(dbFile, backupRoot, 7L)
            checkBackup(backupRoot, 7L)
        } finally {
            writer.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `路径含井号百分号空格中文时备份与只读校验仍可用`() {
        val dir = Files.createTempDirectory("yiqi#case %20 空格-").toFile()
        val dbFile = File(dir, "tasks #1.db")
        val backupRoot = File(dir, "backups #1 %")
        val writer = makeV7Db(dbFile, wal = true)
        try {
            DesktopApp.writePreUpgradeDbCopyTo(dbFile, backupRoot, 7L)
            checkBackup(backupRoot, 7L)
        } finally {
            writer.close()
            dir.deleteRecursively()
        }
    }
}
