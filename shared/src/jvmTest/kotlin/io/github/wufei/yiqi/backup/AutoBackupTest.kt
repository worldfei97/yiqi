package io.github.wufei.yiqi.backup

import io.github.wufei.yiqi.db.memDb
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoBackupTest {

    private val baseNow = 1_800_000_000_000L

    private fun tmpDir(): File =
        File(System.getProperty("java.io.tmpdir"), "yiqi-autobak-" + System.nanoTime()).apply { mkdirs() }

    @Test fun `空库不生成自动备份，有数据且到期才生成`() {
        val dir = tmpDir()
        try {
            val db = memDb()
            assertNull(AutoBackup.runIfDue(dir, db, baseNow, 0L))

            db.yiqi.tasksQueries.insertOneOff("测试待办", "", 0, 0, baseNow, null, null, null, "u-1", baseNow)
            // 未到 24 小时间隔不触发
            assertNull(AutoBackup.runIfDue(dir, db, baseNow + 3_600_000L, baseNow))

            // 到期后生成有效 ZIP，可正常导回
            val created = AutoBackup.runIfDue(dir, db, baseNow + AutoBackup.DEFAULT_INTERVAL_MS, baseNow)
            assertNotNull(created)
            assertTrue(created.isFile && created.length() > 0L)
            assertEquals(1, AutoBackup.list(dir).size)

            val restoredDb = memDb()
            val mediaDir = File(dir, "media").apply { mkdirs() }
            val result = Backup.importFrom(created.readBytes(), restoredDb, mediaDir)
            assertEquals(1, result.tasks)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `滚动保留最近 N 份且不误删手动备份`() {
        val dir = tmpDir()
        try {
            val manual = File(dir, "yiqi-backup-manual.zip").apply { writeText("keep-me") }
            val db = memDb()
            db.yiqi.notesQueries.insertNote(null, "记事", "正文", null, baseNow, baseNow, "n-1", baseNow)

            for (i in 0 until 5) {
                AutoBackup.runNow(dir, db, baseNow + i * 60_000L, maxKeep = 3)
            }
            val remaining = AutoBackup.list(dir)
            assertEquals(3, remaining.size)
            assertTrue(manual.isFile, "手动备份不应被自动清理")
            // 按文件名倒序：最新在前
            assertTrue(remaining[0].name > remaining[1].name && remaining[1].name > remaining[2].name)
        } finally {
            dir.deleteRecursively()
        }
    }
}
