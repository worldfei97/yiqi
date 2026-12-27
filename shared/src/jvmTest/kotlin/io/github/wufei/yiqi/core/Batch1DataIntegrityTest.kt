package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.memDb
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 第一批高危 Bug 修复：DatePicker 时区、提醒恢复、项目硬删清理、今日重点名额裁剪。 */
class Batch1DataIntegrityTest {

    private val now = 1_800_000_000_000L

    // ------------------------------------------------------------------
    // A1：Material3 DatePicker 时区（UTC+8 00:00–07:59 不退回前一天）
    // ------------------------------------------------------------------

    @Test fun `PickerDate UTC+8 凌晨不退回前一天`() {
        val shanghai = TimeZone.of("Asia/Shanghai")
        for (hour in 0..7) {
            val localMillis = LocalDate(2026, 12, 27).atTime(hour, 30).toInstant(shanghai).toEpochMilliseconds()
            val pickerMillis = PickerDate.localMillisToUtcPickerMillis(localMillis, shanghai)
            assertEquals(
                LocalDate(2026, 12, 27),
                PickerDate.utcPickerMillisToLocalDate(pickerMillis),
                "UTC+8 $hour:30 不应退回前一天",
            )
            assertEquals(PickerDate.localDateToUtcPickerMillis(LocalDate(2026, 12, 27)), pickerMillis)
        }
        // 直接传本地毫秒会在 UTC 落到前一天，这里锁定正确的 UTC 午夜值
        val utcMidnight = PickerDate.localDateToUtcPickerMillis(LocalDate(2026, 12, 27))
        assertEquals(LocalDate(2026, 12, 27).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(), utcMidnight)
        assertEquals(LocalDate(2026, 12, 27), PickerDate.utcPickerMillisToLocalDate(utcMidnight))
    }

    // ------------------------------------------------------------------
    // A2：恢复待办时恢复同时间戳提醒，不误复活更早单独删除的旧提醒
    // ------------------------------------------------------------------

    @Test fun `恢复待办恢复同时间戳提醒且不误复活旧已删提醒`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "提醒恢复", color = 1L, nowMillis = now)!!
            val taskId = ProjectActions.addMainTask(
                db, pid, "交报告", due = now + 86_400_000L, nowMillis = now,
            )!!
            Reminds.replace(db, taskId, listOf(0, 15), now + 1)
            val rows = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            assertEquals(2, rows.size)
            val oldDeleted = rows.first { it.minutes == 15L }

            // 用户早先单独删除「提前 15 分钟」提醒（保留旧墓碑）
            val oldTs = now + 50
            db.yiqi.remindersQueries.softDeleteReminder(oldTs, oldTs, oldDeleted._id)

            // 删除待办 → 任务与存活提醒同毫秒软删
            val deleteTs = now + 100
            ProjectActions.softDeleteMainTask(db, taskId, deleteTs)
            assertEquals(deleteTs, db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne().deleted)
            assertTrue(db.yiqi.remindersQueries.selectForTask(taskId).executeAsList().isEmpty())

            // 撤销 / 回收站恢复 → 只有同墓碑的「准时」提醒复活
            ProjectActions.restoreMainTask(db, taskId, now + 200)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne().deleted)
            assertEquals(listOf(0L), db.yiqi.remindersQueries.selectMinutesForTask(taskId).executeAsList())
            val revivedOld = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
                .first { it._id == oldDeleted._id }
            assertEquals(oldTs, revivedOld.deleted, "更早被用户单独删除的旧提醒不得被误复活")
        } finally {
            db.driver.close()
        }
    }

    @Test fun `恢复项目联动恢复同时间戳软删的提醒`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "归档恢复", color = 1L, nowMillis = now)!!
            val taskId = ProjectActions.addMainTask(db, pid, "写总结", due = now + 86_400_000L, nowMillis = now)!!
            assertTrue(Reminds.load(db, taskId).isNotEmpty())

            val ts = now + 100
            // 归档并关闭提醒：提醒软删时间戳 = ts
            ProjectActions.archiveProject(db, pid, disableIncompleteTaskReminders = true, nowMillis = ts)
            assertTrue(db.yiqi.remindersQueries.selectForTask(taskId).executeAsList().isEmpty())
            // 同毫秒删除项目及主任务
            ProjectActions.deleteProject(db, pid, deleteTasks = true, nowMillis = ts)

            ProjectActions.restoreProject(db, pid, restoreDeletedTasks = true, nowMillis = now + 200)
            assertEquals(0L, ProjectActions.selectProject(db, pid)!!.deleted)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne().deleted)
            assertEquals(listOf(0L), db.yiqi.remindersQueries.selectMinutesForTask(taskId).executeAsList())
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // A3：项目硬删清理：无孤儿任务、清理 project_notes 与子表
    // ------------------------------------------------------------------

    @Test fun `彻底删除项目清理软删任务与project_notes且不产生孤儿任务`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "彻底删除", color = 1L, nowMillis = now)!!
            // 1) 已软删任务（含提醒/子任务/标签）
            val doomed = ProjectActions.addMainTask(db, pid, "已删任务", due = now + 1000L, nowMillis = now)!!
            ProjectActions.addSubtask(db, doomed, "子任务", nowMillis = now)
            db.yiqi.tagsQueries.insertTag(task = doomed, tag = "标签")
            ProjectActions.softDeleteMainTask(db, doomed, now + 1)
            // 2) 存活已排期任务：解除 project_id
            val scheduled = ProjectActions.addMainTask(db, pid, "已排期", due = now + 2000L, nowMillis = now)!!
            // 3) 存活未排期任务：转回想法并硬删，绝不产生 project_id=NULL && due=NULL 孤儿
            val unscheduled = ProjectActions.addMainTask(db, pid, "待规划", note = "备注", nowMillis = now)!!
            ProjectActions.addSubtask(db, unscheduled, "步骤一", nowMillis = now)
            // 4) 项目-记事关联
            val noteId = ProjectActions.createNoteForProject(db, pid, "关联记事", nowMillis = now)!!
            assertNotNull(db.yiqi.project_notesQueries.selectProjectNoteByPair(pid, noteId).executeAsOneOrNull())

            // 项目进回收站（模拟仅项目被软删，名下仍残留存活任务）
            db.yiqi.projectsQueries.softDeleteProject(now + 10, now + 10, pid)

            val result = ProjectActions.purgeProjectHard(db, pid, now + 20)
            assertEquals(1, result.purgedTasks)
            assertEquals(1, result.convertedToIdeas)
            assertEquals(1, result.unassignedTasks)

            // 项目与关联行硬删
            assertNull(ProjectActions.selectProject(db, pid))
            assertNull(db.yiqi.project_notesQueries.selectProjectNoteByPair(pid, noteId).executeAsOneOrNull())
            // 软删任务连同子表硬删
            assertNull(db.yiqi.tasksQueries.selectTaskById(doomed).executeAsOneOrNull())
            assertTrue(db.yiqi.remindersQueries.selectAllReminders().executeAsList().none { it.task == doomed })
            assertTrue(db.yiqi.subsQueries.selectAllSubs().executeAsList().none { it.task == doomed })
            assertTrue(db.yiqi.tagsQueries.selectAllTags().executeAsList().none { it.task == doomed })
            // 存活已排期任务保留并解除项目
            val scheduledAfter = db.yiqi.tasksQueries.selectTaskById(scheduled).executeAsOne()
            assertNull(scheduledAfter.project_id)
            assertEquals(now + 2000L, scheduledAfter.due)
            // 存活未排期任务转回想法并硬删
            assertNull(db.yiqi.tasksQueries.selectTaskById(unscheduled).executeAsOneOrNull())
            val ideas = db.yiqi.ideasQueries.selectAllIdeas().executeAsList()
            assertTrue(ideas.any { it.content.contains("待规划") && it.content.contains("步骤一") })
            // 全库不存在 project_id = NULL && due = NULL 的孤儿任务
            val orphans = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                .filter { it.deleted == 0L && it.project_id == null && it.due == null }
            assertTrue(orphans.isEmpty(), "不得制造 project_id=NULL && due=NULL 孤儿任务")
            // 记事本身保留，仅解除关联
            assertTrue(db.yiqi.notesQueries.selectAllNotes().executeAsList().any { it._id == noteId && it.deleted == 0L })
        } finally {
            db.driver.close()
        }
    }

    @Test fun `彻底删除项目对存活项目不生效`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "存活项目", color = 1L, nowMillis = now)!!
            val t = ProjectActions.addMainTask(db, pid, "任务", nowMillis = now)!!
            val res = ProjectActions.purgeProjectHard(db, pid, now + 1)
            assertEquals(0, res.purgedTasks + res.convertedToIdeas + res.unassignedTasks)
            assertNotNull(ProjectActions.selectProject(db, pid))
            assertNotNull(db.yiqi.tasksQueries.selectTaskById(t).executeAsOneOrNull())
        } finally {
            db.driver.close()
        }
    }

    @Test fun `彻底删除已软删项目会硬删同批软删任务`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "同批删除", color = 1L, nowMillis = now)!!
            val t = ProjectActions.addMainTask(db, pid, "任务", due = now + 1000L, nowMillis = now)!!
            ProjectActions.deleteProject(db, pid, deleteTasks = true, nowMillis = now + 10)
            assertEquals(now + 10, db.yiqi.tasksQueries.selectTaskById(t).executeAsOne().deleted)
            val res = ProjectActions.purgeProjectHard(db, pid, now + 20)
            assertEquals(1, res.purgedTasks)
            assertNull(db.yiqi.tasksQueries.selectTaskById(t).executeAsOneOrNull())
            assertTrue(db.yiqi.remindersQueries.selectAllReminders().executeAsList().none { it.task == t })
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // E5：TaskEditMerge 不在已软删墓碑上静默覆盖
    // ------------------------------------------------------------------

    @Test fun `编辑合并拒绝写入已移入回收站的墓碑任务`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "墓碑保护", color = 1L, nowMillis = now)!!
            val taskId = ProjectActions.addMainTask(db, pid, "原标题", due = now + 1000L, nowMillis = now)!!
            ProjectActions.softDeleteMainTask(db, taskId, now + 10)
            val res = TaskEditMerge.apply(
                db = db,
                taskId = taskId,
                patch = TaskEditPatch(title = "新标题", titleTouched = true),
                nowMillis = now + 20,
            )
            assertNull(res, "已删待办不得被静默覆盖")
            val after = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals("原标题", after.title)
            assertEquals(now + 10, after.deleted)

            // 显式恢复后可正常保存
            ProjectActions.restoreMainTask(db, taskId, now + 30)
            val restored = TaskEditMerge.apply(
                db = db,
                taskId = taskId,
                patch = TaskEditPatch(title = "新标题", titleTouched = true),
                nowMillis = now + 40,
            )
            assertNotNull(restored)
            assertEquals("新标题", db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne().title)
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // B5：今日重点名额裁剪
    // ------------------------------------------------------------------

    @Test fun `今日重点裁剪已完成已删非今日任务后不泄漏名额`() {
        // 旧 ID 1、2 已失效（完成/删除/改期），仅 3 有效
        val pruned = TodayFocusMath.prune(listOf(1L, 2L, 3L), validTodayUndoneIds = setOf(3L))
        assertEquals(listOf(3L), pruned)
        // 已满 3 个失效 ID 时仍可继续星标新任务
        val (ok, next) = TodayFocusMath.toggle(
            currentIds = listOf(1L, 2L, 3L),
            taskId = 4L,
            validTodayUndoneIds = setOf(3L, 4L),
        )
        assertTrue(ok)
        assertEquals(listOf(3L, 4L), next)
        // 有效任务已满 3 个时才拒绝新增
        val (limited, kept) = TodayFocusMath.toggle(
            currentIds = listOf(10L, 11L, 12L),
            taskId = 13L,
            validTodayUndoneIds = setOf(10L, 11L, 12L, 13L),
        )
        assertFalse(limited)
        assertEquals(listOf(10L, 11L, 12L), kept)
        // 重复点击移除
        val (removedOk, removed) = TodayFocusMath.toggle(
            currentIds = listOf(10L, 11L),
            taskId = 10L,
            validTodayUndoneIds = setOf(10L, 11L),
        )
        assertTrue(removedOk)
        assertEquals(listOf(11L), removed)
        // 不传有效集合时保持原有行为
        assertEquals(listOf(1L, 2L, 3L), TodayFocusMath.prune(listOf(1L, 2L, 3L, 4L)))
    }
}
