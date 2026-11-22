package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.memDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrashAutoPurgeTest {

    private val dayMs = 24L * 60L * 60L * 1000L

    @Test
    fun purgesOnlyItemsDeletedAtOrBeyondRetentionWindow() {
        val db = memDb()
        val now = 1_750_000_000_000L
        val expiredAt = now - 30 * dayMs
        val recentAt = now - 29 * dayMs
        val createdAt = now - 40 * dayMs

        // 1) 活跃任务（未删除）
        db.yiqi.tasksQueries.insertOneOff("活跃任务", "", 0L, 0L, createdAt, null, null, null, "t-active", now)

        // 2) 最近删除的任务（29 天，不应清理）
        db.yiqi.tasksQueries.insertOneOff("最近删除任务", "", 0L, 0L, createdAt, null, null, null, "t-recent", recentAt)
        val recentTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-recent").executeAsOne()
        db.yiqi.tasksQueries.softDeleteTask(recentAt, recentAt, recentTaskId)

        // 3) 满 30 天的任务（应连同提醒、子任务、标签一起硬删）
        db.yiqi.tasksQueries.insertOneOff("过期任务", "", 0L, 0L, createdAt, now, null, null, "t-expired", expiredAt)
        val expiredTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-expired").executeAsOne()
        Reminds.replace(db, expiredTaskId, listOf(0, 15))
        db.yiqi.subsQueries.insertSub(expiredTaskId, "子步骤", 0L, 0L)
        db.yiqi.tagsQueries.insertTag(expiredTaskId, "工作")
        db.yiqi.tasksQueries.softDeleteTask(expiredAt, expiredAt, expiredTaskId)

        // 4) 活跃记事（共享一个媒体文件 shared.jpg）
        db.yiqi.notesQueries.insertNote(null, "活跃记事", "", null, createdAt, now, "n-active", now)
        val activeNoteId = db.yiqi.notesQueries.selectNoteIdByUuid("n-active").executeAsOne()
        db.yiqi.attachmentsQueries.insertAttachment(activeNoteId, "shared.jpg", "image/jpeg", 10L, 0L, 0L)

        // 5) 最近删除的记事（29 天，不应清理）
        db.yiqi.notesQueries.insertNote(null, "最近删除记事", "", null, createdAt, recentAt, "n-recent", recentAt)
        val recentNoteId = db.yiqi.notesQueries.selectNoteIdByUuid("n-recent").executeAsOne()
        db.yiqi.attachmentsQueries.insertAttachment(recentNoteId, "recent.jpg", "image/jpeg", 10L, 0L, 0L)
        db.yiqi.notesQueries.softDeleteNote(recentAt, recentAt, recentNoteId)

        // 6) 满 30 天的记事（带独享媒体 orphan.jpg 和共享媒体 shared.jpg）
        db.yiqi.notesQueries.insertNote(null, "过期记事", "", null, createdAt, expiredAt, "n-expired", expiredAt)
        val expiredNoteId = db.yiqi.notesQueries.selectNoteIdByUuid("n-expired").executeAsOne()
        db.yiqi.attachmentsQueries.insertAttachment(expiredNoteId, "orphan.jpg", "image/jpeg", 10L, 0L, 0L)
        db.yiqi.attachmentsQueries.insertAttachment(expiredNoteId, "shared.jpg", "image/jpeg", 10L, 0L, 1L)
        db.yiqi.notesQueries.softDeleteNote(expiredAt, expiredAt, expiredNoteId)

        val deletedFiles = mutableListOf<String>()
        val result = TrashAutoPurge.purgeExpired(db, nowMillis = now) { path -> deletedFiles.add(path) }

        assertEquals(1, result.purgedTasks)
        assertEquals(1, result.purgedNotes)
        assertEquals(2, result.purgedAttachments)
        assertEquals(2, result.totalPurged)

        // 活跃与未满 30 天的都保留
        val remainingTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().map { it.uuid }.toSet()
        assertEquals(setOf("t-active", "t-recent"), remainingTasks)
        assertTrue(db.yiqi.remindersQueries.selectAllReminders().executeAsList().isEmpty())
        assertTrue(db.yiqi.subsQueries.selectForTask(expiredTaskId).executeAsList().isEmpty())
        assertTrue(db.yiqi.tagsQueries.selectForTask(expiredTaskId).executeAsList().isEmpty())

        val remainingNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList().map { it.uuid }.toSet()
        assertEquals(setOf("n-active", "n-recent"), remainingNotes)

        // 只清理了不再被引用的 orphan.jpg，shared.jpg 仍被活跃记事引用不能删
        assertEquals(listOf("orphan.jpg"), deletedFiles)
    }

    @Test
    fun noOpWhenNothingExpired() {
        val db = memDb()
        val now = 1_750_000_000_000L
        db.yiqi.tasksQueries.insertOneOff("刚删", "", 0L, 0L, now - dayMs, null, null, null, "t-1", now)
        val id = db.yiqi.tasksQueries.selectTaskIdByUuid("t-1").executeAsOne()
        db.yiqi.tasksQueries.softDeleteTask(now - 5 * dayMs, now - 5 * dayMs, id)

        val result = TrashAutoPurge.purgeExpired(db, nowMillis = now)
        assertEquals(0, result.totalPurged)
        assertEquals(1, db.yiqi.tasksQueries.selectAllTasks().executeAsList().size)
    }
}
