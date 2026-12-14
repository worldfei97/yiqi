package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.memDb
import io.github.wufei.yiqi.notes.IdeaActions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 项目域统一事务 API 验收：
 * 项目 CRUD、主/子任务 CRUD 与排序、排期联动提醒、删除双策略与联动恢复、想法转项目主任务。
 */
class ProjectActionsTest {

    private val now = 1_800_000_000_000L

    @Test fun `项目CRUD与状态置顶`() {
        val db = memDb()
        try {
            val id = ProjectActions.createProject(db, "装修新家", "三室两厅", 0xFF4778E8L, 3L, 20261231L, nowMillis = now)
            assertNotNull(id)
            val p = ProjectActions.selectProject(db, id!!)!!
            assertEquals("装修新家", p.title)
            assertEquals(3L, p.icon)
            assertEquals(20261231L, p.target_date)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, p.status)
            assertFalse(p.uuid.isNullOrBlank())
            assertEquals(1L, db.yiqi.projectsQueries.countActiveProjects().executeAsOne())

            ProjectActions.updateProject(db, id, "装修新家（改）", "预算 20 万", 0xFF3FAE7AL, 5L, null, now + 1)
            val updated = ProjectActions.selectProject(db, id)!!
            assertEquals("装修新家（改）", updated.title)
            assertEquals("预算 20 万", updated.description)
            assertNull(updated.target_date)

            ProjectActions.setProjectPin(db, id, 1L, now + 2)
            assertEquals(1L, ProjectActions.selectProject(db, id)!!.pin)
            ProjectActions.setProjectStatus(db, id, ProjectMath.ProjectStatus.COMPLETED, now + 3)
            assertEquals(ProjectMath.ProjectStatus.COMPLETED, ProjectActions.selectProject(db, id)!!.status)

            // 空标题拒绝创建
            assertNull(ProjectActions.createProject(db, "  ", color = 1L, nowMillis = now))
        } finally {
            db.driver.close()
        }
    }

    @Test fun `主任务增改查与sort自增`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "写书", color = 1L, nowMillis = now)!!
            val t1 = ProjectActions.addMainTask(db, pid, "第一章", nowMillis = now)!!
            val t2 = ProjectActions.addMainTask(db, pid, "第二章", priority = 2L, nowMillis = now + 1)!!
            val tasks = db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList()
            assertEquals(listOf(t1, t2), tasks.map { it._id })
            assertEquals(listOf(1L, 2L), tasks.map { it.sort })
            assertTrue(tasks.all { it.due == null })

            ProjectActions.updateMainTask(db, t1, "第一章（修订）", "补前言", 2L, now + 100_000L, null, null, pid, now + 2)
            val edited = db.yiqi.tasksQueries.selectTaskById(t1).executeAsOne()
            assertEquals("第一章（修订）", edited.title)
            assertEquals(2L, edited.priority)
            assertEquals(now + 100_000L, edited.due)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `排期联动提醒-待排期不写提醒-取消排期清空提醒`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "旅行", color = 1L, nowMillis = now)!!
            // 待排期主任务：不写提醒
            val t = ProjectActions.addMainTask(db, pid, "订机票", nowMillis = now)!!
            assertTrue(db.yiqi.remindersQueries.selectAllReminders().executeAsList().isEmpty())

            // 排期：补默认提醒（准时）
            ProjectActions.scheduleMainTask(db, t, now + 86_400_000L, nowMillis = now + 1)
            val reminders = db.yiqi.remindersQueries.selectMinutesForTask(t).executeAsList()
            assertEquals(listOf(0L), reminders)
            assertEquals(now + 86_400_000L, db.yiqi.tasksQueries.selectTaskById(t).executeAsOne().due)

            // 取消排期：清空 due/end 并软删提醒
            ProjectActions.unscheduleMainTask(db, t, nowMillis = now + 2)
            val after = db.yiqi.tasksQueries.selectTaskById(t).executeAsOne()
            assertNull(after.due)
            assertNull(after.end)
            assertTrue(db.yiqi.remindersQueries.selectMinutesForTask(t).executeAsList().isEmpty())
            assertEquals(1, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size, "提醒软删保留墓碑供同步")
        } finally {
            db.driver.close()
        }
    }

    @Test fun `子任务增删改排序与勾选时间戳`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "搬家", color = 1L, nowMillis = now)!!
            val t = ProjectActions.addMainTask(db, pid, "打包", nowMillis = now)!!
            val s1 = ProjectActions.addSubtask(db, t, "书", nowMillis = now)!!
            val s2 = ProjectActions.addSubtask(db, t, "衣服", nowMillis = now + 1)!!

            // 新增子任务必须带 uuid + updated_at（增量同步依赖）
            val sub1 = db.yiqi.subsQueries.selectSubById(s1!!).executeAsOne()
            assertFalse(sub1.uuid.isNullOrBlank())
            assertEquals(now, sub1.updated_at)

            // 勾选写新 updated_at
            ProjectActions.toggleSubtask(db, s1, true, now + 10)
            assertEquals(now + 10, db.yiqi.subsQueries.selectSubById(s1).executeAsOne().updated_at)
            assertEquals(1L, db.yiqi.subsQueries.selectSubById(s1).executeAsOne().done)

            ProjectActions.renameSubtask(db, s2!!, "冬装", now + 11)
            assertEquals("冬装", db.yiqi.subsQueries.selectSubById(s2).executeAsOne().title)

            // 下移第一条：与第二条交换 sort
            ProjectActions.moveSubtask(db, t, s1, up = false, nowMillis = now + 12)
            val subs = db.yiqi.subsQueries.selectForTask(t).executeAsList()
            assertEquals(listOf("冬装", "书"), subs.map { it.title }, "moveSubtask 应交换顺序")

            // 子任务全勾选不强制完成主任务
            ProjectActions.toggleSubtask(db, s2, true, now + 13)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(t).executeAsOne().done)

            // 软删子任务
            ProjectActions.softDeleteSubtask(db, s1, now + 14)
            assertEquals(listOf("冬装"), db.yiqi.subsQueries.selectForTask(t).executeAsList().map { it.title })
        } finally {
            db.driver.close()
        }
    }

    @Test fun `主任务上移下移交换sort且边界安全`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "学习", color = 1L, nowMillis = now)!!
            val a = ProjectActions.addMainTask(db, pid, "A", nowMillis = now)!!
            val b = ProjectActions.addMainTask(db, pid, "B", nowMillis = now + 1)!!
            val c = ProjectActions.addMainTask(db, pid, "C", nowMillis = now + 2)!!

            // A 上移（已是第一条，无变化）
            ProjectActions.moveMainTask(db, pid, a, up = true, nowMillis = now + 3)
            assertEquals(listOf(a, b, c), db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList().map { it._id })

            // B 上移与 A 交换
            ProjectActions.moveMainTask(db, pid, b, up = true, nowMillis = now + 4)
            assertEquals(listOf(b, a, c), db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList().map { it._id })

            // C 下移（已是最后一条，无变化）
            ProjectActions.moveMainTask(db, pid, c, up = false, nowMillis = now + 5)
            assertEquals(listOf(b, a, c), db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList().map { it._id })
        } finally {
            db.driver.close()
        }
    }

    @Test fun `删除双策略-连同主任务软删并同墓碑联动恢复`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "项目A", color = 1L, nowMillis = now)!!
            val t1 = ProjectActions.addMainTask(db, pid, "任务1", nowMillis = now)!!
            ProjectActions.addMainTask(db, pid, "任务2", nowMillis = now + 1)!!
            val deleteAt = now + 100L

            ProjectActions.deleteProject(db, pid, deleteTasks = true, nowMillis = deleteAt)
            val deletedProject = db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne()
            assertEquals(deleteAt, deletedProject.deleted)
            // 主任务与项目同毫秒墓碑
            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            assertEquals(2, tasks.size)
            assertTrue(tasks.all { it.deleted == deleteAt })

            // 联动恢复：主任务一并复活
            ProjectActions.restoreProject(db, pid, restoreDeletedTasks = true, nowMillis = now + 200)
            assertEquals(0L, db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne().deleted)
            assertTrue(db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList().all { it.deleted == 0L })
            assertEquals(2, db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList().size)

            // 仅恢复项目不恢复任务
            ProjectActions.deleteProject(db, pid, deleteTasks = true, nowMillis = now + 300)
            ProjectActions.restoreProject(db, pid, restoreDeletedTasks = false, nowMillis = now + 400)
            assertEquals(0L, db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne().deleted)
            assertTrue(db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList().isEmpty(), "任务保持软删")
            assertTrue(db.yiqi.tasksQueries.selectAllTasks().executeAsList().all { it.deleted != 0L })
        } finally {
            db.driver.close()
        }
    }

    @Test fun `删除双策略-仅删项目时排期任务转普通待办且待排期任务退回想法`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "项目B", color = 1L, nowMillis = now)!!
            val scheduled = ProjectActions.addMainTask(db, pid, "已排期", due = now + 86_400_000L, nowMillis = now)!!
            val unscheduled = ProjectActions.addMainTask(db, pid, "待排期", note = "备注内容", nowMillis = now + 1)!!
            val doneUnscheduled = ProjectActions.addMainTask(db, pid, "已完成无日期", nowMillis = now + 2)!!
            ProjectActions.setMainTaskDone(db, doneUnscheduled, true, now + 3)
            val s = ProjectActions.addSubtask(db, unscheduled, "子步骤", nowMillis = now + 4)!!
            ProjectActions.toggleSubtask(db, s!!, true, now + 5)

            ProjectActions.deleteProject(db, pid, deleteTasks = false, nowMillis = now + 500)

            assertEquals(0, db.yiqi.projectsQueries.selectAliveProjects().executeAsList().size, "项目已软删")

            // 已排期主任务 → 普通待办（project_id = NULL，due 保留）
            val kept = db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it._id == scheduled }
            assertNull(kept.project_id)
            assertEquals(now + 86_400_000L, kept.due)
            assertEquals(0L, kept.deleted)

            // 待排期未完成主任务 → 退回想法（含备注与已完成子任务 checklist），源任务与子任务软删保留同步墓碑
            val returnedTask = db.yiqi.tasksQueries.selectTaskById(unscheduled).executeAsOne()
            assertTrue(returnedTask.deleted > 0L, "退回想法后源主任务应保留软删墓碑")
            assertTrue(returnedTask.updated_at >= now + 500L)
            assertTrue(db.yiqi.subsQueries.selectForTask(unscheduled).executeAsList().isEmpty())
            val rawSub = db.yiqi.subsQueries.selectAllSubs().executeAsList().single { it.task == unscheduled }
            assertTrue(rawSub.deleted > 0L, "子任务应保留软删墓碑")
            val idea = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().single()
            assertTrue(idea.content.contains("待排期"))
            assertTrue(idea.content.contains("备注内容"))
            assertTrue(idea.content.contains("- [x] 子步骤"))

            // 已完成无日期主任务 → 保留为历史待办
            val doneTask = db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it._id == doneUnscheduled }
            assertNull(doneTask.project_id)
            assertEquals(1L, doneTask.done)
            assertEquals(0L, doneTask.deleted)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `普通待办挂入与移出项目`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "项目C", color = 1L, nowMillis = now)!!
            db.yiqi.tasksQueries.insertOneOff("普通待办", "", 0L, 0L, now, now + 100L, null, null, "t-normal", now)
            val tid = db.yiqi.tasksQueries.selectTaskIdByUuid("t-normal").executeAsOne()

            ProjectActions.assignTaskToProject(db, tid, pid, now + 1)
            val assigned = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            assertEquals(pid, assigned.project_id)
            assertEquals(1L, assigned.sort)
            assertEquals(now + 100L, assigned.due, "挂入项目不清空既有排期")

            ProjectActions.assignTaskToProject(db, tid, null, now + 2)
            assertNull(db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne().project_id)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `想法转项目主任务-支持待排期且软删原想法`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "孵化", color = 1L, nowMillis = now)!!
            val ideaId = IdeaActions.createIdea(db, "做个小工具\n自动整理下载目录", nowMillis = now)!!

            // 转为待排期项目主任务（due = null 仅在项目内允许）
            val taskId = IdeaActions.convertIdeaToTask(db, ideaId, dueMillis = null, projectId = pid, nowMillis = now + 1)
            assertNotNull(taskId)
            val task = db.yiqi.tasksQueries.selectTaskById(taskId!!).executeAsOne()
            assertEquals(pid, task.project_id)
            assertNull(task.due)
            assertEquals("做个小工具", task.title)
            assertEquals(now + 1, db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOne().deleted, "原想法应软删")
            assertTrue(db.yiqi.remindersQueries.selectMinutesForTask(taskId).executeAsList().isEmpty(), "待排期不写提醒")

            // 无项目时拒绝 due = null（普通待办 due 必填口径）
            val idea2 = IdeaActions.createIdea(db, "无日期想法", nowMillis = now + 2)!!
            assertNull(IdeaActions.convertIdeaToTask(db, idea2, dueMillis = null, nowMillis = now + 3))
            assertEquals(0L, db.yiqi.ideasQueries.selectIdeaById(idea2).executeAsOne().deleted, "转换失败不应动原想法")
        } finally {
            db.driver.close()
        }
    }

    @Test fun `相同 sort 值的主任务与子任务仍可上移下移`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "并发排序", color = 1L, nowMillis = now)!!
            db.yiqi.tasksQueries.insertProjectTask("主A", "", 0L, now, null, null, pid, 0L, "m-a", now)
            db.yiqi.tasksQueries.insertProjectTask("主B", "", 0L, now, null, null, pid, 0L, "m-b", now)
            val ma = db.yiqi.tasksQueries.selectTaskIdByUuid("m-a").executeAsOne()
            val mb = db.yiqi.tasksQueries.selectTaskIdByUuid("m-b").executeAsOne()

            ProjectActions.moveMainTask(db, pid, mb, up = true, nowMillis = now + 10)
            val reorderedTasks = ProjectMath.sortProjectTasks(db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList())
            assertEquals(listOf(mb, ma), reorderedTasks.map { it._id })

            db.yiqi.subsQueries.insertSubFull(ma, "子1", 0L, 0L, 0L, "s-1", now)
            db.yiqi.subsQueries.insertSubFull(ma, "子2", 0L, 0L, 0L, "s-2", now)
            val s1 = db.yiqi.subsQueries.selectSubIdByUuid("s-1").executeAsOne()
            val s2 = db.yiqi.subsQueries.selectSubIdByUuid("s-2").executeAsOne()

            ProjectActions.moveSubtask(db, ma, s2, up = true, nowMillis = now + 20)
            val reorderedSubs = db.yiqi.subsQueries.selectForTask(ma).executeAsList()
            assertEquals(listOf(s2, s1), reorderedSubs.map { it._id })
            assertTrue(reorderedSubs.all { it.updated_at >= now + 20 })
        } finally {
            db.driver.close()
        }
    }

    @Test fun `已排期主任务改期保留持续时长与提醒偏移和UUID并清除snooze`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "改期项目", color = 1L, nowMillis = now)!!
            val due = now + 100_000L
            val duration = 90 * 60_000L
            val end = due + duration
            val t = ProjectActions.addMainTask(db, pid, "已排期", priority = 2L, due = due, end = end, nowMillis = now)!!
            // 默认提醒替换为提前 15 分钟，并制造一个旧贪睡时间
            Reminds.replace(db, t, listOf(15), now + 1)
            val remBefore = db.yiqi.remindersQueries.selectForTask(t).executeAsList().single()
            val oldSnooze = due - 15 * 60_000L + 600_000L
            db.yiqi.remindersQueries.setSnooze(oldSnooze, now + 2, remBefore._id)
            val totalRemindersBefore = db.yiqi.remindersQueries.selectAllReminders().executeAsList().size

            val newDue = due + 86_400_000L
            ProjectActions.scheduleMainTask(db, t, newDue, endMillis = null, nowMillis = now + 3)

            val after = db.yiqi.tasksQueries.selectTaskById(t).executeAsOne()
            assertEquals(newDue, after.due)
            assertEquals(newDue + duration, after.end)
            assertEquals(2L, after.priority)
            assertEquals(pid, after.project_id)
            val active = db.yiqi.remindersQueries.selectForTask(t).executeAsList()
            assertEquals(1, active.size)
            assertEquals(15L, active.single().minutes)
            assertEquals(remBefore.uuid, active.single().uuid)
            assertNull(active.single().snooze)
            assertEquals(totalRemindersBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)

            // 调用方显式传有效结束时间时，以显式结束时间为准
            val explicitEnd = newDue + 3_600_000L
            ProjectActions.scheduleMainTask(db, t, newDue, endMillis = explicitEnd, nowMillis = now + 4)
            assertEquals(explicitEnd, db.yiqi.tasksQueries.selectTaskById(t).executeAsOne().end)
            assertEquals(totalRemindersBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `已排期主任务改期不重新启用已关闭提醒且无有效时长保持无结束`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "关闭提醒项目", color = 1L, nowMillis = now)!!
            val due = now + 200_000L
            val t = ProjectActions.addMainTask(db, pid, "无提醒", due = due, end = null, nowMillis = now)!!
            Reminds.replace(db, t, emptyList(), now + 1)
            assertTrue(db.yiqi.remindersQueries.selectForTask(t).executeAsList().isEmpty())
            val totalBefore = db.yiqi.remindersQueries.selectAllReminders().executeAsList().size

            val newDue = due + 2 * 86_400_000L
            ProjectActions.scheduleMainTask(db, t, newDue, nowMillis = now + 2)
            val after = db.yiqi.tasksQueries.selectTaskById(t).executeAsOne()
            assertEquals(newDue, after.due)
            assertNull(after.end)
            assertTrue(db.yiqi.remindersQueries.selectForTask(t).executeAsList().isEmpty(), "已关闭提醒不得被改期重新启用")
            assertEquals(totalBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)

            // 旧数据 end = 0：无有效持续时长，改期后保持无结束时间，空提醒也不补默认提醒
            db.yiqi.tasksQueries.insertOneOff("旧任务", "", 0L, 0L, now, due, 0L, null, "legacy-end-0", now)
            val legacyId = db.yiqi.tasksQueries.selectTaskIdByUuid("legacy-end-0").executeAsOne()
            ProjectActions.scheduleMainTask(db, legacyId, newDue, nowMillis = now + 3)
            val legacy = db.yiqi.tasksQueries.selectTaskById(legacyId).executeAsOne()
            assertEquals(newDue, legacy.due)
            assertNull(legacy.end)
            assertTrue(db.yiqi.remindersQueries.selectForTask(legacyId).executeAsList().isEmpty())
        } finally {
            db.driver.close()
        }
    }
}
