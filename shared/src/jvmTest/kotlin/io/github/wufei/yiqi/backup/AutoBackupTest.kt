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

    @Test fun `安全副本写入统一备份目录并参与滚动清理`() {
        val dir = tmpDir()
        try {
            val db = memDb()
            db.yiqi.notesQueries.insertNote(null, "记事", "正文", null, baseNow, baseNow, "n-1", baseNow)

            val auto = AutoBackup.runNow(dir, db, baseNow, maxKeep = 3)
            val safety = AutoBackup.writeSafetyCopy(
                backupDir = dir,
                db = db,
                nowMillis = baseNow + 60_000L,
                kind = "pre-import",
                maxKeep = 3,
            )
            assertEquals(dir, safety.parentFile, "安全副本应落在统一备份目录")
            assertEquals(listOf(safety.name, auto.name), AutoBackup.list(dir).map { it.name })
            assertTrue(AutoBackup.displayName(safety).startsWith("导入前安全副本"))

            AutoBackup.writeSafetyCopy(dir, db, baseNow + 120_000L, "pre-import", maxKeep = 3)
            AutoBackup.writeSafetyCopy(dir, db, baseNow + 180_000L, "pre-restore", maxKeep = 3)
            val remaining = AutoBackup.list(dir)
            assertEquals(3, remaining.size, "自动备份与安全副本共用保留份数")
            assertTrue(!auto.exists(), "最旧的自动备份应被滚动清理")
            assertTrue(remaining.first().name.startsWith("pre-restore-"), "最新安全副本应排在最前")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `仅存在想法或仅存在习惯时也应触发自动备份且忽略软删数据`() {
        val dir = tmpDir()
        try {
            val dbIdeas = memDb()
            dbIdeas.yiqi.ideasQueries.insertIdea("仅想法", baseNow, "i-del", baseNow)
            val delIdeaId = dbIdeas.yiqi.ideasQueries.selectIdeaIdByUuid("i-del").executeAsOne()
            dbIdeas.yiqi.ideasQueries.softDeleteIdea(baseNow, baseNow, delIdeaId)
            assertNull(AutoBackup.runIfDue(dir, dbIdeas, baseNow, 0L))

            dbIdeas.yiqi.ideasQueries.insertIdea("活跃想法", baseNow, "i-alive", baseNow)
            val ideaZip = AutoBackup.runIfDue(dir, dbIdeas, baseNow, 0L)
            assertNotNull(ideaZip)

            val dbHabits = memDb()
            dbHabits.yiqi.habitsQueries.insertHabit(
                "仅习惯", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 0L, baseNow, "h-alive", baseNow,
            )
            val habitZip = AutoBackup.runIfDue(dir, dbHabits, baseNow + AutoBackup.DEFAULT_INTERVAL_MS, baseNow)
            assertNotNull(habitZip)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `pre-sync安全副本纳入管理列表展示标签并参与滚动清理`() {
        val dir = tmpDir()
        try {
            val db = memDb()
            db.yiqi.ideasQueries.insertIdea("同步前数据", baseNow, "i-sync", baseNow)

            val oldSync = AutoBackup.writeSafetyCopy(
                backupDir = dir,
                db = db,
                nowMillis = baseNow,
                kind = "pre-sync",
                maxKeep = 5,
            )
            val newSync = AutoBackup.writeSafetyCopy(
                backupDir = dir,
                db = db,
                nowMillis = baseNow + 60_000L,
                kind = "pre-sync",
                maxKeep = 5,
            )
            val listed = AutoBackup.list(dir)
            assertEquals(2, listed.size)
            assertEquals(newSync.name, listed[0].name)
            assertTrue(AutoBackup.displayName(newSync).startsWith("同步前安全副本"))

            val pruned = AutoBackup.prune(dir, maxKeep = 1)
            assertEquals(1, pruned)
            assertEquals(listOf(newSync.name), AutoBackup.list(dir).map { it.name })
            assertTrue(!oldSync.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
