package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.memDb
import io.github.wufei.yiqi.notes.IdeaActions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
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

    @Test fun `批量创建25个独立项目-每项目多条已排期与待规划待办-无项目待办并存`() {
        val db = memDb()
        try {
            val projectIds = ArrayList<Long>()
            for (i in 1..25) {
                val pid = ProjectActions.createProject(
                    db,
                    "独立项目$i",
                    "描述$i",
                    color = 0xFF000000L + i,
                    nowMillis = now + i,
                )!!
                projectIds += pid
                val scheduled = ProjectActions.addMainTask(
                    db, pid, "排期任务$i",
                    priority = (i % 3).toLong(),
                    due = now + i * 86_400_000L,
                    end = now + i * 86_400_000L + 3_600_000L,
                    nowMillis = now + i + 100,
                )!!
                val unscheduled = ProjectActions.addMainTask(db, pid, "待规划任务$i", nowMillis = now + i + 200)!!
                ProjectActions.addSubtask(db, unscheduled, "子步骤$i", nowMillis = now + i + 300)
                assertNotNull(scheduled)
            }
            assertEquals(25, db.yiqi.projectsQueries.selectAliveProjects().executeAsList().size)
            assertEquals(25, projectIds.toSet().size)
            for (i in projectIds.indices) {
                val pid = projectIds[i]
                val projects = db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
                assertEquals(25, projects.map { it.uuid }.filterNotNull().toSet().size, "每个项目 UUID 唯一")
                val tasks = db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList()
                assertEquals(2, tasks.size)
                assertEquals(1, tasks.count { it.due != null })
                assertEquals(1, tasks.count { it.due == null })
            }
            // 无项目普通待办并存
            db.yiqi.tasksQueries.insertOneOff("普通待办A", "", 1L, 0L, now, now + 1000L, null, null, "plain-1", now)
            db.yiqi.tasksQueries.insertOneOff("普通待办B", "", 0L, 0L, now, now + 2000L, null, null, "plain-2", now)
            val plain = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.uuid?.startsWith("plain-") == true }
            assertEquals(2, plain.size)
            assertTrue(plain.all { it.project_id == null })
            assertTrue(plain.all { it.due != null })
        } finally {
            db.driver.close()
        }
    }

    @Test fun `普通待办添加与删除子任务不会创建或删除项目`() {
        val db = memDb()
        try {
            db.yiqi.tasksQueries.insertOneOff("普通带子任务待办", "", 0L, 0L, now, now + 1000L, null, null, "plain-sub", now)
            val tid = db.yiqi.tasksQueries.selectTaskIdByUuid("plain-sub").executeAsOne()
            val beforeProjects = db.yiqi.projectsQueries.selectAllProjects().executeAsList().size

            val s1 = ProjectActions.addSubtask(db, tid, "子任务1", nowMillis = now + 1)!!
            val s2 = ProjectActions.addSubtask(db, tid, "子任务2", nowMillis = now + 2)!!
            assertEquals(beforeProjects, db.yiqi.projectsQueries.selectAllProjects().executeAsList().size, "添加子任务不得自动创建项目")
            assertEquals(0, db.yiqi.projectsQueries.selectAllProjects().executeAsList().size)

            ProjectActions.softDeleteSubtask(db, s1, now + 3)
            ProjectActions.softDeleteSubtask(db, s2, now + 4)
            assertTrue(db.yiqi.subsQueries.selectForTask(tid).executeAsList().isEmpty())
            assertEquals(0, db.yiqi.projectsQueries.selectAllProjects().executeAsList().size, "删除最后一条子任务后项目数不变")

            // 已有项目的任务删除最后一条子任务，项目本身保持存活
            val pid = ProjectActions.createProject(db, "保留项目", color = 1L, nowMillis = now + 5)!!
            val pt = ProjectActions.addMainTask(db, pid, "项目任务", nowMillis = now + 6)!!
            val ps = ProjectActions.addSubtask(db, pt, "唯一子任务", nowMillis = now + 7)!!
            ProjectActions.softDeleteSubtask(db, ps, now + 8)
            val project = db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne()
            assertEquals(0L, project.deleted)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, project.status)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `项目手动排序moveProject与reorderProjects`() {
        val db = memDb()
        try {
            val a = ProjectActions.createProject(db, "A", color = 1L, nowMillis = now)!!
            val b = ProjectActions.createProject(db, "B", color = 1L, nowMillis = now + 1)!!
            val c = ProjectActions.createProject(db, "C", color = 1L, nowMillis = now + 2)!!
            fun order() = ProjectMath.sortProjects(db.yiqi.projectsQueries.selectAliveProjects().executeAsList()).map { it._id }
            assertEquals(listOf(a, b, c), order())

            ProjectActions.moveProject(db, b, up = true, nowMillis = now + 10)
            assertEquals(listOf(b, a, c), order())
            // 在活跃分组内重新编号 sort 1..N
            assertEquals(listOf(1L, 2L, 3L), order().map { id ->
                db.yiqi.projectsQueries.selectProjectById(id).executeAsOne().sort
            })
            assertEquals(now + 10, db.yiqi.projectsQueries.selectProjectById(b).executeAsOne().updated_at)

            // 边界安全
            ProjectActions.moveProject(db, b, up = true, nowMillis = now + 11)
            assertEquals(listOf(b, a, c), order())
            ProjectActions.moveProject(db, c, up = false, nowMillis = now + 12)
            assertEquals(listOf(b, a, c), order())

            ProjectActions.moveProject(db, c, up = true, nowMillis = now + 13)
            assertEquals(listOf(b, c, a), order())

            ProjectActions.reorderProjects(db, listOf(c, b, a, c), now + 20)
            assertEquals(listOf(c, b, a), order())
            assertEquals(listOf(1L, 2L, 3L), listOf(c, b, a).map {
                db.yiqi.projectsQueries.selectProjectById(it).executeAsOne().sort
            })
            assertEquals(now + 20, db.yiqi.projectsQueries.selectProjectById(c).executeAsOne().updated_at)
            assertEquals(now + 20, db.yiqi.projectsQueries.selectProjectById(b).executeAsOne().updated_at)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `归档影响检查与显式关闭提醒`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "归档测试", color = 1L, nowMillis = now)!!
            val due = now + 86_400_000L
            val t1 = ProjectActions.addMainTask(db, pid, "有提醒未完成1", due = due, nowMillis = now + 1)!!
            Reminds.replace(db, t1, listOf(5, 30), now + 2)
            val t2 = ProjectActions.addMainTask(db, pid, "有提醒未完成2", due = due, nowMillis = now + 3)!!
            val t3 = ProjectActions.addMainTask(db, pid, "待规划未完成", nowMillis = now + 4)!!
            val t4 = ProjectActions.addMainTask(db, pid, "已完成有提醒", due = due, nowMillis = now + 5)!!
            ProjectActions.setMainTaskDone(db, t4, true, now + 6)
            // 已排期但无有效提醒的未完成任务
            db.yiqi.tasksQueries.insertProjectTask("已排期无提醒", "", 0L, now + 7, due, null, pid, 9L, "no-rem-task", now + 7)

            val impact = ProjectActions.inspectArchiveProjectImpact(db, pid)
            assertEquals(4, impact.incompleteTaskCount, "t1,t2,t3,无提醒任务")
            assertEquals(2, impact.activeReminderTaskCount, "t1 与 t2 带有效提醒")
            assertEquals(1, impact.unscheduledTaskCount, "t3 待规划")
            // 纯只读：不修改项目或提醒
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne().status)
            assertEquals(listOf(5, 30), Reminds.load(db, t1))

            // 默认归档：绝不隐式取消未完成任务的提醒
            ProjectActions.archiveProject(db, pid, nowMillis = now + 100)
            assertEquals(ProjectMath.ProjectStatus.ARCHIVED, db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne().status)
            assertEquals(listOf(5, 30), Reminds.load(db, t1))
            assertEquals(listOf(0), Reminds.load(db, t2))
            assertEquals(listOf(0), Reminds.load(db, t4))
            assertEquals(due, db.yiqi.tasksQueries.selectTaskById(t1).executeAsOne().due)

            // 恢复后，仅在显式确认时关闭未完成任务提醒
            ProjectActions.setProjectStatus(db, pid, ProjectMath.ProjectStatus.ACTIVE, now + 150)
            ProjectActions.archiveProject(db, pid, disableIncompleteTaskReminders = true, nowMillis = now + 200)
            assertEquals(ProjectMath.ProjectStatus.ARCHIVED, db.yiqi.projectsQueries.selectProjectById(pid).executeAsOne().status)
            assertTrue(Reminds.load(db, t1).isEmpty(), "显式关闭后未完成任务提醒应软删")
            assertTrue(Reminds.load(db, t2).isEmpty())
            assertEquals(listOf(0), Reminds.load(db, t4), "已完成任务提醒不受影响")
            val t1RemRows = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == t1 }
            assertEquals(3, t1RemRows.size, "替换前的旧提醒墓碑 + 被关闭的 2 条提醒")
            assertTrue(t1RemRows.all { it.deleted > 0L }, "软删保留同步墓碑")
            assertTrue(db.yiqi.tasksQueries.selectTasksByProject(pid).executeAsList().all { it.deleted == 0L })
            assertNotNull(t3)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `批量移动待办归属与撤销保留全部属性且不静默添加日期`() {
        val db = memDb()
        try {
            val p1 = ProjectActions.createProject(db, "原项目", color = 1L, nowMillis = now)!!
            val p2 = ProjectActions.createProject(db, "目标项目", color = 1L, nowMillis = now + 1)!!
            val p2Existing = ProjectActions.addMainTask(db, p2, "目标已有任务", nowMillis = now + 2)!!
            val due = now + 86_400_000L
            val end = due + 3_600_000L
            val task1 = ProjectActions.addMainTask(
                db, p1, "跨项目任务", note = "保留备注", priority = 2L,
                due = due, end = end, nowMillis = now + 3,
            )!!
            val sub1 = ProjectActions.addSubtask(db, task1, "子1", nowMillis = now + 4, priority = 3L)!!
            val sub2 = ProjectActions.addSubtask(db, task1, "子1下级", nowMillis = now + 5, parentId = sub1, priority = 2L)!!
            Reminds.replace(db, task1, listOf(15, 5), now + 6)
            val beforeTask = db.yiqi.tasksQueries.selectTaskById(task1).executeAsOne()
            val beforeSubs = db.yiqi.subsQueries.selectForTask(task1).executeAsList()
            val beforeRems = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == task1 }

            // 无项目普通待办
            db.yiqi.tasksQueries.insertOneOff("普通待办", "备注", 1L, 0L, now, due, end, 7L, "plain-move", now + 7)
            val plain = db.yiqi.tasksQueries.selectTaskIdByUuid("plain-move").executeAsOne()
            // 已软删任务应跳过
            db.yiqi.tasksQueries.insertOneOff("已删待办", "", 0L, 0L, now, due, null, null, "deleted-move", now + 8)
            val deletedTask = db.yiqi.tasksQueries.selectTaskIdByUuid("deleted-move").executeAsOne()
            ProjectActions.softDeleteMainTask(db, deletedTask, now + 9)

            val moveAt = now + 100
            val snap = ProjectActions.moveTasksToProject(
                db, listOf(task1, plain, task1, p2Existing, deletedTask, 999_999L), p2, moveAt,
            )
            assertEquals(p2, snap.targetProjectId)
            assertEquals(2, snap.entries.size)
            assertEquals(task1, snap.entries[0].taskId)
            assertEquals(p1, snap.entries[0].previousProjectId)
            assertEquals(1L, snap.entries[0].previousSort)
            assertEquals(plain, snap.entries[1].taskId)
            assertNull(snap.entries[1].previousProjectId)
            assertEquals(0L, snap.entries[1].previousSort)

            val moved = db.yiqi.tasksQueries.selectTaskById(task1).executeAsOne()
            assertEquals(p2, moved.project_id)
            assertEquals(2L, moved.sort, "挂入新项目取 maxSort + 1")
            assertEquals(moveAt, moved.updated_at)
            // 只改归属与 sort：其余全部属性原样保留
            assertEquals(beforeTask.copy(project_id = p2, sort = 2L, updated_at = moveAt), moved)
            assertEquals(listOf(3L, 2L), db.yiqi.subsQueries.selectForTask(task1).executeAsList().map { it.priority })
            assertEquals(beforeSubs, db.yiqi.subsQueries.selectForTask(task1).executeAsList())
            assertEquals(beforeRems, db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == task1 })
            assertEquals(listOf(5, 15), Reminds.load(db, task1))

            val movedPlain = db.yiqi.tasksQueries.selectTaskById(plain).executeAsOne()
            assertEquals(p2, movedPlain.project_id)
            assertEquals(3L, movedPlain.sort)
            assertEquals(due, movedPlain.due, "移动归属不得静默补/改日期")
            assertEquals(end, movedPlain.end)
            assertEquals(7L, movedPlain.list_id)
            assertEquals("plain-move", movedPlain.uuid)
            // 已软删任务未被移动
            val keptDeleted = db.yiqi.tasksQueries.selectTaskById(deletedTask).executeAsOne()
            assertNull(keptDeleted.project_id)
            assertTrue(keptDeleted.deleted > 0L)

            // 无效目标项目：返回空快照且不写入
            val bad = ProjectActions.moveTasksToProject(db, listOf(task1), 888_888L, now + 101)
            assertTrue(bad.entries.isEmpty())
            assertEquals(p2, db.yiqi.tasksQueries.selectTaskById(task1).executeAsOne().project_id)
            val deletedProject = ProjectActions.createProject(db, "已删项目", color = 1L, nowMillis = now + 102)!!
            ProjectActions.deleteProject(db, deletedProject, deleteTasks = false, nowMillis = now + 103)
            val bad2 = ProjectActions.moveTasksToProject(db, listOf(task1), deletedProject, now + 104)
            assertTrue(bad2.entries.isEmpty())
            assertEquals(p2, db.yiqi.tasksQueries.selectTaskById(task1).executeAsOne().project_id)

            // 撤销：完整还原
            val undoAt = now + 200
            val restoredCount = ProjectActions.undoMoveTasksToProject(db, snap, undoAt)
            assertEquals(2, restoredCount)
            val restored = db.yiqi.tasksQueries.selectTaskById(task1).executeAsOne()
            assertEquals(p1, restored.project_id)
            assertEquals(1L, restored.sort)
            assertEquals(undoAt, restored.updated_at)
            assertEquals(beforeTask.copy(updated_at = undoAt), restored)
            assertEquals(due, restored.due)
            assertEquals(end, restored.end)
            assertEquals(beforeSubs, db.yiqi.subsQueries.selectForTask(task1).executeAsList())
            assertEquals(beforeRems, db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == task1 })
            val restoredPlain = db.yiqi.tasksQueries.selectTaskById(plain).executeAsOne()
            assertNull(restoredPlain.project_id)
            assertEquals(0L, restoredPlain.sort)
            assertEquals(due, restoredPlain.due)

            // 原项目被删除时跳过该条，避免悬空
            val snap2 = ProjectActions.moveTasksToProject(db, listOf(task1, plain), p2, now + 300)
            assertEquals(2, snap2.entries.size)
            ProjectActions.deleteProject(db, p1, deleteTasks = false, nowMillis = now + 301)
            val restored2 = ProjectActions.undoMoveTasksToProject(db, snap2, now + 302)
            assertEquals(1, restored2, "原项目已删的 task1 跳过，仅还原 plain")
            assertEquals(p2, db.yiqi.tasksQueries.selectTaskById(task1).executeAsOne().project_id)
            assertNull(db.yiqi.tasksQueries.selectTaskById(plain).executeAsOne().project_id)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `子任务提升为独立待办与撤销-继承项目保留三级子树与提醒`() {
        val db = memDb()
        try {
            val pid = ProjectActions.createProject(db, "提升项目", color = 1L, nowMillis = now)!!
            val parent = ProjectActions.addMainTask(db, pid, "父任务", due = now + 10_000L, nowMillis = now + 1)!!
            val sibling = ProjectActions.addSubtask(db, parent, "兄弟子任务", nowMillis = now + 2)!!
            val root = ProjectActions.addSubtask(db, parent, "原子任务", nowMillis = now + 3, priority = 2L)!!
            val childA = ProjectActions.addSubtask(db, parent, "一级A", nowMillis = now + 4, parentId = root, priority = 3L)!!
            val childB = ProjectActions.addSubtask(db, parent, "一级B", nowMillis = now + 5, parentId = root, priority = 1L)!!
            val grandA = ProjectActions.addSubtask(db, parent, "二级A1", nowMillis = now + 6, parentId = childA, priority = 2L)!!
            val greatA = ProjectActions.addSubtask(db, parent, "三级A1a", nowMillis = now + 7, parentId = grandA, priority = 3L)!!
            ProjectActions.toggleSubtask(db, root, true, now + 8)
            ProjectActions.toggleSubtask(db, grandA, true, now + 9)
            ProjectActions.setSubtaskPriority(db, childB, 2L, now + 10)

            val beforeRoot = db.yiqi.subsQueries.selectSubById(root).executeAsOne()
            val beforeChildA = db.yiqi.subsQueries.selectSubById(childA).executeAsOne()
            val beforeChildB = db.yiqi.subsQueries.selectSubById(childB).executeAsOne()
            val beforeGrandA = db.yiqi.subsQueries.selectSubById(grandA).executeAsOne()
            val beforeGreatA = db.yiqi.subsQueries.selectSubById(greatA).executeAsOne()
            val beforeSibling = db.yiqi.subsQueries.selectSubById(sibling).executeAsOne()
            val taskCountBefore = db.yiqi.tasksQueries.selectAllTasks().executeAsList().size

            val promoteAt = now + 100
            val due = now + 500_000L
            val end = due + 900_000L
            val snap = ProjectActions.promoteSubtaskToTask(
                db, root,
                due = due, end = end,
                reminders = listOf(30, 5, 30, 60),
                nowMillis = promoteAt,
            )
            assertNotNull(snap)
            assertEquals(root, snap!!.promotedSubId)
            assertEquals(parent, snap.originalTaskId)
            assertNull(snap.originalParentId)
            assertEquals(beforeRoot.sort, snap.originalSort)
            assertEquals(setOf(childA, childB, grandA, greatA), snap.movedDescendantSubIds.toSet())
            assertEquals(setOf(childA, childB), snap.directChildSubIds.toSet())

            val newTask = db.yiqi.tasksQueries.selectTaskById(snap.newTaskId).executeAsOne()
            assertEquals(pid, newTask.project_id, "继承父任务所属项目")
            assertEquals("原子任务", newTask.title)
            assertEquals(2L, newTask.priority)
            assertEquals(1L, newTask.done, "保留完成态")
            assertEquals(promoteAt, newTask.completed)
            assertEquals(due, newTask.due)
            assertEquals(end, newTask.end)
            assertEquals(2L, newTask.sort, "项目内 maxSort + 1")
            assertEquals(promoteAt, newTask.created)
            assertEquals(promoteAt, newTask.updated_at)
            assertFalse(newTask.uuid.isNullOrBlank())
            assertNotEquals(beforeRoot.uuid, newTask.uuid, "新任务不复制原子任务 UUID")
            assertNotEquals(parent, newTask._id)
            assertEquals(taskCountBefore + 1, db.yiqi.tasksQueries.selectAllTasks().executeAsList().size)

            // 独立提醒去重排序且无重复
            assertEquals(listOf(5, 30, 60), Reminds.load(db, snap.newTaskId))
            assertEquals(3, db.yiqi.remindersQueries.selectAllReminders().executeAsList().count { it.task == snap.newTaskId })

            // 原原子任务软删保留同步墓碑，避免重复活动记录
            val rawRoot = db.yiqi.subsQueries.selectSubById(root).executeAsOne()
            assertEquals(promoteAt, rawRoot.deleted)
            assertEquals(promoteAt, rawRoot.updated_at)
            assertEquals(0, db.yiqi.subsQueries.selectForTask(parent).executeAsList().count { it._id == root })

            // 后代子树整体迁移：task 改挂新任务，priority/done/UUID 保留，直接子节点 parent_id 置空
            val newTree = db.yiqi.subsQueries.selectForTask(snap.newTaskId).executeAsList().associateBy { it._id }
            assertEquals(setOf(childA, childB, grandA, greatA), newTree.keys)
            assertNull(newTree[childA]!!.parent_id)
            assertNull(newTree[childB]!!.parent_id)
            assertEquals(childA, newTree[grandA]!!.parent_id)
            assertEquals(grandA, newTree[greatA]!!.parent_id)
            assertEquals(3L, newTree[childA]!!.priority)
            assertEquals(2L, newTree[childB]!!.priority)
            assertEquals(2L, newTree[grandA]!!.priority)
            assertEquals(3L, newTree[greatA]!!.priority)
            assertEquals(1L, newTree[grandA]!!.done)
            assertEquals(beforeChildA.uuid, newTree[childA]!!.uuid)
            assertEquals(beforeChildB.uuid, newTree[childB]!!.uuid)
            assertEquals(beforeGrandA.uuid, newTree[grandA]!!.uuid)
            assertEquals(beforeGreatA.uuid, newTree[greatA]!!.uuid)
            assertTrue(newTree.values.all { it.updated_at == promoteAt })
            // 兄弟子任务不受影响
            assertEquals(beforeSibling, db.yiqi.subsQueries.selectSubById(sibling).executeAsOne())

            // 撤销完整还原
            val undoAt = now + 200
            assertTrue(ProjectActions.undoPromoteSubtask(db, snap, undoAt))
            val restoredRoot = db.yiqi.subsQueries.selectSubById(root).executeAsOne()
            assertEquals(0L, restoredRoot.deleted)
            assertEquals(parent, restoredRoot.task)
            assertNull(restoredRoot.parent_id)
            assertEquals(beforeRoot.sort, restoredRoot.sort)
            assertEquals(undoAt, restoredRoot.updated_at)
            assertEquals(beforeRoot.uuid, restoredRoot.uuid)
            val restoredChildren = mapOf(
                childA to db.yiqi.subsQueries.selectSubById(childA).executeAsOne(),
                childB to db.yiqi.subsQueries.selectSubById(childB).executeAsOne(),
                grandA to db.yiqi.subsQueries.selectSubById(grandA).executeAsOne(),
                greatA to db.yiqi.subsQueries.selectSubById(greatA).executeAsOne(),
            )
            assertEquals(setOf(root, childA, childB, grandA, greatA, sibling), db.yiqi.subsQueries.selectForTask(parent).executeAsList().map { it._id }.toSet())
            assertTrue(restoredChildren.values.all { it.task == parent && it.updated_at == undoAt })
            assertEquals(root, restoredChildren[childA]!!.parent_id)
            assertEquals(root, restoredChildren[childB]!!.parent_id)
            assertEquals(childA, restoredChildren[grandA]!!.parent_id)
            assertEquals(grandA, restoredChildren[greatA]!!.parent_id)
            assertEquals(beforeGreatA.uuid, restoredChildren[greatA]!!.uuid)
            assertTrue(db.yiqi.subsQueries.selectForTask(snap.newTaskId).executeAsList().isEmpty())

            val deletedNew = db.yiqi.tasksQueries.selectTaskById(snap.newTaskId).executeAsOne()
            assertEquals(undoAt, deletedNew.deleted)
            assertTrue(Reminds.load(db, snap.newTaskId).isEmpty())
            val newRems = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == snap.newTaskId }
            assertEquals(3, newRems.size)
            assertTrue(newRems.all { it.deleted > 0L })

            // 普通无项目待办：拒绝 due == null，有日期时可提升
            db.yiqi.tasksQueries.insertOneOff("普通待办", "", 0L, 0L, now, now + 1000L, null, null, "plain-parent", now + 20)
            val plainTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("plain-parent").executeAsOne()
            val plainSub = ProjectActions.addSubtask(db, plainTaskId, "普通子任务", nowMillis = now + 21, priority = 1L)!!
            val rejected = ProjectActions.promoteSubtaskToTask(db, plainSub, due = null, nowMillis = now + 300)
            assertNull(rejected, "无项目且 due == null 必须拒绝")
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(plainSub).executeAsOne().deleted)
            // 无项目但带日期：允许提升为普通待办
            val promotedPlain = ProjectActions.promoteSubtaskToTask(
                db, plainSub, due = now + 999_000L, reminders = listOf(15), nowMillis = now + 301,
            )
            assertNotNull(promotedPlain)
            val plainNew = db.yiqi.tasksQueries.selectTaskById(promotedPlain!!.newTaskId).executeAsOne()
            assertNull(plainNew.project_id)
            assertEquals(now + 999_000L, plainNew.due)
            assertEquals(listOf(15), Reminds.load(db, promotedPlain.newTaskId))
        } finally {
            db.driver.close()
        }
    }

    @Test fun `旧版待办预览与幂等转换为正式项目`() {
        val db = memDb()
        try {
            // t1：已完成 + 多级子任务 + 提醒
            db.yiqi.tasksQueries.insertOneOff(
                "旧版项目待办1", "备注", 2L, 0L, now, now + 86_400_000L, now + 90_000_000L, 5L,
                "legacy-task-1", now + 1,
            )
            val t1 = db.yiqi.tasksQueries.selectTaskIdByUuid("legacy-task-1").executeAsOne()
            val s1 = ProjectActions.addSubtask(db, t1, "步骤1", nowMillis = now + 2, priority = 2L)!!
            val s2 = ProjectActions.addSubtask(db, t1, "步骤2", nowMillis = now + 3, parentId = s1, priority = 1L)!!
            ProjectActions.toggleSubtask(db, s1, true, now + 4)
            Reminds.replace(db, t1, listOf(5, 30), now + 5)
            val completedAt = now + 6
            db.yiqi.tasksQueries.markCompleted(completedAt, now + 7, t1)

            // t2：未完成 + 子任务 + 提醒
            db.yiqi.tasksQueries.insertOneOff(
                "旧版项目待办2", "", 1L, 0L, now, now + 172_800_000L, null, null,
                "legacy-task-2", now + 8,
            )
            val t2 = db.yiqi.tasksQueries.selectTaskIdByUuid("legacy-task-2").executeAsOne()
            val s3 = ProjectActions.addSubtask(db, t2, "步骤3", nowMillis = now + 9)!!
            Reminds.replace(db, t2, listOf(15), now + 10)

            val beforeT1 = db.yiqi.tasksQueries.selectTaskById(t1).executeAsOne()
            val beforeT2 = db.yiqi.tasksQueries.selectTaskById(t2).executeAsOne()
            val beforeSubs = db.yiqi.subsQueries.selectAllSubs().executeAsList()
            val beforeRems = db.yiqi.remindersQueries.selectAllReminders().executeAsList()

            val previews = ProjectActions.previewLegacyTasksToProjects(db, listOf(t1, t2, 999_999L, t1))
            assertEquals(2, previews.size)
            val p1 = previews[0]
            assertEquals(t1, p1.taskId)
            assertEquals("旧版项目待办1", p1.title)
            assertFalse(p1.alreadyInProject)
            assertEquals(2, p1.subtaskCount)
            assertEquals(1, p1.completedSubtaskCount)
            assertTrue(p1.hasReminders)
            assertTrue(p1.taskDone)
            val p2 = previews[1]
            assertEquals(t2, p2.taskId)
            assertFalse(p2.alreadyInProject)
            assertEquals(1, p2.subtaskCount)
            assertEquals(0, p2.completedSubtaskCount)
            assertTrue(p2.hasReminders)
            assertFalse(p2.taskDone)

            val convertAt = now + 1000
            val res = ProjectActions.convertLegacyTasksToProjects(
                db, listOf(t1, t2, 999_999L, t1), defaultColor = 0xFF123456L, nowMillis = convertAt,
            )
            assertEquals(2, res.createdProjectIds.size)
            assertEquals(listOf(t1, t2), res.convertedTaskIds)
            assertEquals(listOf(999_999L), res.skippedTaskIds)
            val projects = db.yiqi.projectsQueries.selectAliveProjects().executeAsList().associateBy { it._id }
            assertEquals(2, projects.size)
            assertEquals(2, projects.values.map { it.uuid }.filterNotNull().toSet().size)
            val proj1 = projects[res.createdProjectIds[0]]!!
            val proj2 = projects[res.createdProjectIds[1]]!!
            assertEquals("旧版项目待办1", proj1.title)
            assertEquals("旧版项目待办2", proj2.title)
            assertEquals(0xFF123456L, proj1.color)
            assertEquals(0xFF123456L, proj2.color)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, proj1.status)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, proj2.status)
            assertFalse(proj1.uuid.isNullOrBlank())
            assertFalse(proj2.uuid.isNullOrBlank())

            // 原任务：仅归属与 sort/updated_at 变化，完成记录/日期/优先级/提醒/UUID 全部保留
            val afterT1 = db.yiqi.tasksQueries.selectTaskById(t1).executeAsOne()
            assertEquals(proj1._id, afterT1.project_id)
            assertEquals(1L, afterT1.sort)
            assertEquals(convertAt, afterT1.updated_at)
            assertEquals(beforeT1.copy(project_id = proj1._id, sort = 1L, updated_at = convertAt), afterT1)
            assertEquals(1L, afterT1.done)
            assertEquals(completedAt, afterT1.completed)
            assertEquals("legacy-task-1", afterT1.uuid)
            val afterT2 = db.yiqi.tasksQueries.selectTaskById(t2).executeAsOne()
            assertEquals(proj2._id, afterT2.project_id)
            assertEquals(1L, afterT2.sort)
            assertEquals(beforeT2.copy(project_id = proj2._id, sort = 1L, updated_at = convertAt), afterT2)
            assertEquals(0L, afterT2.done)
            assertNull(afterT2.completed)

            // 子任务与提醒原样保留，无重复提醒
            assertEquals(beforeSubs, db.yiqi.subsQueries.selectAllSubs().executeAsList())
            assertEquals(beforeRems, db.yiqi.remindersQueries.selectAllReminders().executeAsList())
            assertEquals(listOf(5, 30), Reminds.load(db, t1))
            assertEquals(listOf(15), Reminds.load(db, t2))
            assertEquals(beforeSubs.size, db.yiqi.subsQueries.selectAllSubs().executeAsList().size)
            assertEquals(beforeSubs.size, db.yiqi.subsQueries.selectForTask(t1).executeAsList().size + db.yiqi.subsQueries.selectForTask(t2).executeAsList().size)
            assertEquals(s2, db.yiqi.subsQueries.selectForTask(t1).executeAsList().first { it.parent_id == s1 }._id)
            assertEquals(s3, db.yiqi.subsQueries.selectForTask(t2).executeAsList().single()._id)

            // 预览已标注归属存活项目
            val previewAfter = ProjectActions.previewLegacyTasksToProjects(db, listOf(t1, t2))
            assertTrue(previewAfter.all { it.alreadyInProject })

            // 严格幂等：二次执行不重复创建项目，项目总数不增
            val projectsCount = db.yiqi.projectsQueries.selectAllProjects().executeAsList().size
            val res2 = ProjectActions.convertLegacyTasksToProjects(db, listOf(t1, t2, 999_999L), nowMillis = now + 2000)
            assertTrue(res2.createdProjectIds.isEmpty(), "重复执行绝不重复创建项目")
            assertTrue(res2.convertedTaskIds.isEmpty())
            assertEquals(listOf(t1, t2, 999_999L), res2.skippedTaskIds)
            assertEquals(projectsCount, db.yiqi.projectsQueries.selectAllProjects().executeAsList().size)
            assertEquals(2, db.yiqi.projectsQueries.selectAllProjects().executeAsList().size)
            assertEquals(beforeRems, db.yiqi.remindersQueries.selectAllReminders().executeAsList())
        } finally {
            db.driver.close()
        }
    }

    @Test fun `moveProject置顶与未置顶分桶排序不跨桶交换`() {
        val db = memDb()
        try {
            val pinned1 = ProjectActions.createProject(db, "置顶1", color = 1L, pin = 1L, nowMillis = now + 1)!!
            val pinned2 = ProjectActions.createProject(db, "置顶2", color = 1L, pin = 1L, nowMillis = now + 2)!!
            val normal1 = ProjectActions.createProject(db, "普通1", color = 1L, pin = 0L, nowMillis = now + 3)!!
            val normal2 = ProjectActions.createProject(db, "普通2", color = 1L, pin = 0L, nowMillis = now + 4)!!
            fun order() = ProjectMath.sortProjects(db.yiqi.projectsQueries.selectAliveProjects().executeAsList()).map { it._id }
            fun sortOf(id: Long) = db.yiqi.projectsQueries.selectProjectById(id).executeAsOne().sort
            fun updatedAt(id: Long) = db.yiqi.projectsQueries.selectProjectById(id).executeAsOne().updated_at
            assertEquals(listOf(pinned1, pinned2, normal1, normal2), order())

            // 未置顶首项上移：不得与置顶末项交换，也不污染置顶项 sort
            val pinned2Sort = sortOf(pinned2)
            val pinned2Updated = updatedAt(pinned2)
            ProjectActions.moveProject(db, normal1, up = true, nowMillis = now + 10)
            assertEquals(listOf(pinned1, pinned2, normal1, normal2), order())
            assertEquals(pinned2Sort, sortOf(pinned2))
            assertEquals(pinned2Updated, updatedAt(pinned2))
            assertEquals(3L, sortOf(normal1))
            assertEquals(now + 3, updatedAt(normal1))

            // 置顶末项下移：不得与未置顶首项交换，也不污染未置顶项 sort
            val normal1Sort = sortOf(normal1)
            val normal1Updated = updatedAt(normal1)
            ProjectActions.moveProject(db, pinned2, up = false, nowMillis = now + 11)
            assertEquals(listOf(pinned1, pinned2, normal1, normal2), order())
            assertEquals(normal1Sort, sortOf(normal1))
            assertEquals(normal1Updated, updatedAt(normal1))

            // 未置顶桶内可正常上下移，不影响置顶桶
            ProjectActions.moveProject(db, normal2, up = true, nowMillis = now + 20)
            assertEquals(listOf(pinned1, pinned2, normal2, normal1), order())
            assertEquals(1L, sortOf(normal2))
            assertEquals(2L, sortOf(normal1))
            assertEquals(1L, sortOf(pinned1))
            assertEquals(2L, sortOf(pinned2))
            assertEquals(pinned2Updated, updatedAt(pinned2))

            // 置顶桶内可正常上下移，不影响未置顶桶排序
            ProjectActions.moveProject(db, pinned1, up = false, nowMillis = now + 30)
            assertEquals(listOf(pinned2, pinned1, normal2, normal1), order())
            assertEquals(1L, sortOf(pinned2))
            assertEquals(2L, sortOf(pinned1))
            ProjectActions.moveProject(db, pinned1, up = true, nowMillis = now + 31)
            assertEquals(listOf(pinned1, pinned2, normal2, normal1), order())
        } finally {
            db.driver.close()
        }
    }

    @Test fun `待办移动保护-待规划跨项目保持无日期-未完成待规划移出跳过-已排期移出成功且完整`() {
        val db = memDb()
        try {
            val p1 = ProjectActions.createProject(db, "源项目", color = 1L, nowMillis = now)!!
            val p2 = ProjectActions.createProject(db, "目标项目", color = 1L, nowMillis = now + 1)!!
            val due = now + 86_400_000L

            // 场景1：未完成待规划任务移向其他存活项目，正常移动且 due 保持 null
            val unscheduled = ProjectActions.addMainTask(db, p1, "待规划任务", nowMillis = now + 2)!!
            val crossSnap = ProjectActions.moveTasksToProject(db, listOf(unscheduled), p2, now + 10)
            assertEquals(1, crossSnap.entries.size)
            assertTrue(crossSnap.skippedUnscheduledTaskIds.isEmpty())
            assertEquals(p2, crossSnap.targetProjectId)
            val crossed = db.yiqi.tasksQueries.selectTaskById(unscheduled).executeAsOne()
            assertEquals(p2, crossed.project_id)
            assertNull(crossed.due, "待规划任务跨项目移动绝不静默补今天日期")
            assertEquals(1L, crossed.sort)
            assertEquals(now + 10, crossed.updated_at)
            assertTrue(db.yiqi.remindersQueries.selectMinutesForTask(unscheduled).executeAsList().isEmpty())

            // 场景2：未完成待规划任务移出项目被跳过并记入 skippedUnscheduledTaskIds
            val beforeSkip = db.yiqi.tasksQueries.selectTaskById(unscheduled).executeAsOne()
            val outSnap = ProjectActions.moveTasksToProject(db, listOf(unscheduled), null, now + 20)
            assertTrue(outSnap.entries.isEmpty())
            assertEquals(listOf(unscheduled), outSnap.skippedUnscheduledTaskIds)
            val afterSkip = db.yiqi.tasksQueries.selectTaskById(unscheduled).executeAsOne()
            assertEquals(beforeSkip, afterSkip, "被跳过的任务原 project_id/due/updated_at 全部不变")
            assertEquals(p2, afterSkip.project_id)
            assertNull(afterSkip.due)

            // 场景3：已排期任务移出项目成功并保留全部属性；撤销后完整还原
            val scheduled = ProjectActions.addMainTask(
                db, p1, "已排期移出任务", note = "备注", priority = 2L,
                due = due, end = due + 3_600_000L, nowMillis = now + 30,
            )!!
            val sub = ProjectActions.addSubtask(db, scheduled, "子任务", nowMillis = now + 31, priority = 2L)!!
            Reminds.replace(db, scheduled, listOf(5, 30), now + 32)
            val beforeOut = db.yiqi.tasksQueries.selectTaskById(scheduled).executeAsOne()
            val beforeSubs = db.yiqi.subsQueries.selectForTask(scheduled).executeAsList()
            val beforeRems = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == scheduled }

            val schedSnap = ProjectActions.moveTasksToProject(db, listOf(scheduled), null, now + 40)
            assertEquals(1, schedSnap.entries.size)
            assertTrue(schedSnap.skippedUnscheduledTaskIds.isEmpty())
            assertEquals(p1, schedSnap.entries.single().previousProjectId)
            assertEquals(1L, schedSnap.entries.single().previousSort)
            val outTask = db.yiqi.tasksQueries.selectTaskById(scheduled).executeAsOne()
            assertNull(outTask.project_id)
            assertEquals(0L, outTask.sort)
            assertEquals(beforeOut.copy(project_id = null, sort = 0L, updated_at = now + 40), outTask)
            assertEquals(due, outTask.due)
            assertEquals(due + 3_600_000L, outTask.end)
            assertEquals(2L, outTask.priority)
            assertEquals("备注", outTask.note)
            assertEquals(beforeOut.uuid, outTask.uuid)
            assertEquals(beforeOut.created, outTask.created)
            assertEquals(beforeOut.list_id, outTask.list_id)
            assertEquals(beforeSubs, db.yiqi.subsQueries.selectForTask(scheduled).executeAsList())
            assertEquals(beforeRems, db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == scheduled })
            assertEquals(listOf(5, 30), Reminds.load(db, scheduled))
            assertNotNull(db.yiqi.subsQueries.selectSubById(sub).executeAsOne())

            val undoCount = ProjectActions.undoMoveTasksToProject(db, schedSnap, now + 50)
            assertEquals(1, undoCount)
            val restored = db.yiqi.tasksQueries.selectTaskById(scheduled).executeAsOne()
            assertEquals(p1, restored.project_id)
            assertEquals(beforeOut.sort, restored.sort)
            assertEquals(beforeOut.copy(updated_at = now + 50), restored)
            assertEquals(due, restored.due)
            assertEquals(due + 3_600_000L, restored.end)

            // 撤销保护：previousProjectId == null 且任务已变为未完成待规划时跳过，避免制造孤儿
            db.yiqi.tasksQueries.insertOneOff("普通待办", "", 0L, 0L, now, due, null, null, "plain-guard", now + 60)
            val plainId = db.yiqi.tasksQueries.selectTaskIdByUuid("plain-guard").executeAsOne()
            val intoP2 = ProjectActions.moveTasksToProject(db, listOf(plainId), p2, now + 70)
            assertEquals(1, intoP2.entries.size)
            assertNull(intoP2.entries.single().previousProjectId)
            ProjectActions.unscheduleMainTask(db, plainId, now + 80)
            val guardUndo = ProjectActions.undoMoveTasksToProject(db, intoP2, now + 90)
            assertEquals(0, guardUndo, "还原为无日期孤儿必须跳过")
            val guarded = db.yiqi.tasksQueries.selectTaskById(plainId).executeAsOne()
            assertEquals(p2, guarded.project_id)
            assertNull(guarded.due)
            assertEquals(0L, guarded.done)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `提升与归档边界-软删项目继承为空-end归一化与已删项目归档无副作用`() {
        val db = memDb()
        try {
            // 父任务 project_id 指向已软删项目：继承项目视作 null
            val deletedProject = ProjectActions.createProject(db, "已删项目", color = 1L, nowMillis = now)!!
            val deletedParent = ProjectActions.addMainTask(db, deletedProject, "活着的父任务", nowMillis = now + 1)!!
            val deletedSub = ProjectActions.addSubtask(db, deletedParent, "待提升子任务", nowMillis = now + 2, priority = 2L)!!
            db.yiqi.projectsQueries.softDeleteProject(now + 3, now + 3, deletedProject)
            val taskCountBefore = db.yiqi.tasksQueries.selectAllTasks().executeAsList().size
            // 继承项目视作 null 后，due == null 必须拒绝
            assertNull(ProjectActions.promoteSubtaskToTask(db, deletedSub, due = null, nowMillis = now + 10))
            assertEquals(taskCountBefore, db.yiqi.tasksQueries.selectAllTasks().executeAsList().size)
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(deletedSub).executeAsOne().deleted)
            // 带日期时提升成功，但不继承已软删项目；end <= due 归一化为 null
            val promotedFromDeleted = ProjectActions.promoteSubtaskToTask(
                db, deletedSub, due = now + 5000L, end = now + 1000L, nowMillis = now + 20,
            )
            assertNotNull(promotedFromDeleted)
            val newFromDeleted = db.yiqi.tasksQueries.selectTaskById(promotedFromDeleted!!.newTaskId).executeAsOne()
            assertNull(newFromDeleted.project_id, "已软删项目不得被继承")
            assertEquals(0L, newFromDeleted.sort)
            assertEquals(now + 5000L, newFromDeleted.due)
            assertNull(newFromDeleted.end, "end <= due 应归一化为 null")

            val aliveProject = ProjectActions.createProject(db, "存活项目", color = 1L, nowMillis = now + 30)!!
            val aliveParent = ProjectActions.addMainTask(db, aliveProject, "存活父任务", nowMillis = now + 31)!!
            val subNoDue = ProjectActions.addSubtask(db, aliveParent, "无日期提升", nowMillis = now + 32)!!
            val subEqDue = ProjectActions.addSubtask(db, aliveParent, "等日期提升", nowMillis = now + 33)!!
            // due == null 时即使传入 end 也必须归一化为 null
            val promotedNoDue = ProjectActions.promoteSubtaskToTask(
                db, subNoDue, due = null, end = now + 999_999L, nowMillis = now + 40,
            )
            assertNotNull(promotedNoDue)
            val tNoDue = db.yiqi.tasksQueries.selectTaskById(promotedNoDue!!.newTaskId).executeAsOne()
            assertEquals(aliveProject, tNoDue.project_id)
            assertNull(tNoDue.due)
            assertNull(tNoDue.end, "due == null 时 end 必须为 null")
            // end == due 也必须归一化为 null
            val promotedEqDue = ProjectActions.promoteSubtaskToTask(
                db, subEqDue, due = now + 8000L, end = now + 8000L, nowMillis = now + 50,
            )
            assertNotNull(promotedEqDue)
            val tEqDue = db.yiqi.tasksQueries.selectTaskById(promotedEqDue!!.newTaskId).executeAsOne()
            assertEquals(now + 8000L, tEqDue.due)
            assertNull(tEqDue.end, "end <= due（含相等）应归一化为 null")

            // archiveProject：已软删项目先校验，不写状态也不动未完成任务提醒
            val archProject = ProjectActions.createProject(db, "计划归档", color = 1L, nowMillis = now + 60)!!
            val archTask = ProjectActions.addMainTask(
                db, archProject, "未完成有提醒", due = now + 86_400_000L, nowMillis = now + 61,
            )!!
            Reminds.replace(db, archTask, listOf(15), now + 62)
            db.yiqi.projectsQueries.softDeleteProject(now + 63, now + 63, archProject)
            ProjectActions.archiveProject(db, archProject, disableIncompleteTaskReminders = true, nowMillis = now + 64)
            val afterArchive = db.yiqi.projectsQueries.selectProjectById(archProject).executeAsOne()
            assertEquals(now + 63, afterArchive.deleted)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, afterArchive.status, "已删项目不得被写入归档状态")
            assertEquals(now + 63, afterArchive.updated_at)
            assertEquals(listOf(15), Reminds.load(db, archTask), "已删项目归档不得关闭任务提醒")
            // 不存在的项目归档安全无副作用
            ProjectActions.archiveProject(db, 999_999L, disableIncompleteTaskReminders = true, nowMillis = now + 65)
            assertEquals(listOf(15), Reminds.load(db, archTask))
        } finally {
            db.driver.close()
        }
    }
}
