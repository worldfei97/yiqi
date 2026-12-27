package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.memDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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

    @Test
    fun purgesExpiredIdeasHabitsLogsAndStandaloneDeletedAttachments() {
        val db = memDb()
        val now = 1_750_000_000_000L
        val expiredAt = now - 30 * dayMs
        val recentAt = now - 29 * dayMs
        val createdAt = now - 40 * dayMs

        // 1) 想法（过期 vs 未过期），过期想法带独立附件和共享附件
        db.yiqi.ideasQueries.insertIdea("活跃想法", createdAt, "i-active", now)
        val activeIdeaId = db.yiqi.ideasQueries.selectIdeaIdByUuid("i-active").executeAsOne()
        db.yiqi.attachmentsQueries.insertIdeaAttachment(activeIdeaId, "idea-shared.m4a", "audio/mp4", 10L, 100L, 0L, "", "att-i-active", now)

        db.yiqi.ideasQueries.insertIdea("最近删除想法", createdAt, "i-recent", recentAt)
        val recentIdeaId = db.yiqi.ideasQueries.selectIdeaIdByUuid("i-recent").executeAsOne()
        db.yiqi.ideasQueries.softDeleteIdea(recentAt, recentAt, recentIdeaId)

        db.yiqi.ideasQueries.insertIdea("过期想法", createdAt, "i-expired", expiredAt)
        val expiredIdeaId = db.yiqi.ideasQueries.selectIdeaIdByUuid("i-expired").executeAsOne()
        db.yiqi.attachmentsQueries.insertIdeaAttachment(expiredIdeaId, "idea-orphan.m4a", "audio/mp4", 10L, 100L, 0L, "", "att-i-exp1", expiredAt)
        db.yiqi.attachmentsQueries.insertIdeaAttachment(expiredIdeaId, "idea-shared.m4a", "audio/mp4", 10L, 100L, 1L, "", "att-i-exp2", expiredAt)
        db.yiqi.ideasQueries.softDeleteIdea(expiredAt, expiredAt, expiredIdeaId)

        // 2) 习惯（过期连同 habit_logs 硬删 vs 未过期保留）
        db.yiqi.habitsQueries.insertHabit("最近删除习惯", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20250101L, 0L, 0L, createdAt, "h-recent", recentAt)
        val recentHabitId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-recent").executeAsOne()
        db.yiqi.habit_logsQueries.insertLog(recentHabitId, "h-recent", 20250101L, 1L, "", createdAt, "hl-recent", recentAt)
        db.yiqi.habitsQueries.softDeleteHabit(recentAt, recentAt, recentHabitId)

        db.yiqi.habitsQueries.insertHabit("过期习惯", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20250101L, 0L, 0L, createdAt, "h-expired", expiredAt)
        val expiredHabitId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-expired").executeAsOne()
        db.yiqi.habit_logsQueries.insertLog(expiredHabitId, "h-expired", 20250101L, 1L, "", createdAt, "hl-expired", expiredAt)
        db.yiqi.habitsQueries.softDeleteHabit(expiredAt, expiredAt, expiredHabitId)

        // 3) 独立软删的附件（附着在活跃想法上但本身软删已过期）
        db.yiqi.attachmentsQueries.insertIdeaAttachment(activeIdeaId, "standalone-expired.png", "image/png", 5L, 0L, 1L, "", "att-standalone", expiredAt)
        val standaloneAttId = db.yiqi.attachmentsQueries.selectAttachmentIdByUuid("att-standalone").executeAsOne()
        db.yiqi.attachmentsQueries.softDeleteAttachment(expiredAt, expiredAt, standaloneAttId)

        val deletedFiles = mutableListOf<String>()
        val result = TrashAutoPurge.purgeExpired(db, nowMillis = now) { deletedFiles.add(it) }

        assertEquals(1, result.purgedIdeas)
        assertEquals(1, result.purgedHabits)
        assertEquals(3, result.purgedAttachments)
        assertEquals(2, result.totalPurged)

        assertEquals(setOf("i-active", "i-recent"), db.yiqi.ideasQueries.selectAllIdeas().executeAsList().map { it.uuid }.toSet())
        assertEquals(setOf("h-recent"), db.yiqi.habitsQueries.selectAllHabits().executeAsList().map { it.uuid }.toSet())
        assertEquals(setOf("hl-recent"), db.yiqi.habit_logsQueries.selectAllLogs().executeAsList().map { it.uuid }.toSet())
        assertEquals(setOf("idea-orphan.m4a", "standalone-expired.png"), deletedFiles.toSet())
    }

    @Test
    fun purgesExpiredProjectsAfterUnassigningTheirTasks() {
        val db = memDb()
        val now = 1_750_000_000_000L
        val expiredAt = now - 30 * dayMs
        val recentAt = now - 29 * dayMs
        val createdAt = now - 40 * dayMs

        // 过期软删项目 + 名下残留任务（存活已排期 / 存活未排期 / 已软删）
        db.yiqi.projectsQueries.insertProject(
            "过期项目", "", 1L, 0L, null, 0L, 0L, 0L, createdAt, "pj-expired", expiredAt,
        )
        val expiredProjectId = db.yiqi.projectsQueries.selectProjectIdByUuid("pj-expired").executeAsOne()
        db.yiqi.projectsQueries.softDeleteProject(expiredAt, expiredAt, expiredProjectId)
        db.yiqi.tasksQueries.insertProjectTask("已排期任务", "", 0L, createdAt, now + dayMs, null, expiredProjectId, 0L, "pt-left-scheduled", createdAt)
        db.yiqi.tasksQueries.insertProjectTask("待规划任务", "", 0L, createdAt, null, null, expiredProjectId, 0L, "pt-left-unscheduled", createdAt)
        db.yiqi.tasksQueries.insertProjectTask("已删任务", "", 0L, createdAt, null, null, expiredProjectId, 0L, "pt-left-deleted", createdAt)
        val deletedTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("pt-left-deleted").executeAsOne()
        db.yiqi.tasksQueries.softDeleteTask(expiredAt, expiredAt, deletedTaskId)

        // 最近软删项目（29 天，不应清理）
        db.yiqi.projectsQueries.insertProject(
            "最近删除项目", "", 1L, 0L, null, 0L, 0L, 0L, createdAt, "pj-recent", recentAt,
        )
        val recentProjectId = db.yiqi.projectsQueries.selectProjectIdByUuid("pj-recent").executeAsOne()
        db.yiqi.projectsQueries.softDeleteProject(recentAt, recentAt, recentProjectId)
        db.yiqi.tasksQueries.insertProjectTask("最近项目任务", "", 0L, createdAt, null, null, recentProjectId, 0L, "pt-recent", createdAt)

        val result = TrashAutoPurge.purgeExpired(db, nowMillis = now)

        assertEquals(1, result.purgedProjects)
        assertEquals(1, result.purgedTasks, "过期软删任务随项目清理")
        assertEquals(2, result.totalPurged)

        // 过期项目已硬删；存活已排期任务解绑保留，存活未排期任务转回想法，已软删任务硬删
        assertTrue(db.yiqi.projectsQueries.selectAllProjects().executeAsList().none { it.uuid == "pj-expired" })
        val scheduledTask = db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it.uuid == "pt-left-scheduled" }
        assertNull(scheduledTask.project_id, "已排期任务应先 unassign 避免悬空外键")
        assertEquals(now + dayMs, scheduledTask.due)
        assertTrue(db.yiqi.tasksQueries.selectAllTasks().executeAsList().none { it.uuid == "pt-left-unscheduled" })
        assertTrue(db.yiqi.ideasQueries.selectAllIdeas().executeAsList().any { it.content.contains("待规划任务") })
        assertTrue(db.yiqi.tasksQueries.selectAllTasks().executeAsList().none { it.uuid == "pt-left-deleted" })
        assertTrue(
            db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                .none { it.deleted == 0L && it.project_id == null && it.due == null },
            "不得产生 project_id=NULL && due=NULL 孤儿任务",
        )

        // 未过期项目与其任务原样保留
        val recentTask = db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it.uuid == "pt-recent" }
        assertEquals(recentProjectId, recentTask.project_id)
        assertTrue(db.yiqi.projectsQueries.selectAllProjects().executeAsList().any { it.uuid == "pj-recent" })
    }
}
