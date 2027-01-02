@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class Phase2MultiProjectDesktopTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = LocalDateTime(2026, 12, 15, 10, 0).toInstant(zone).toEpochMilliseconds()
    private val todayMorning = LocalDateTime(2026, 12, 15, 9, 0).toInstant(zone).toEpochMilliseconds()
    private val tomorrowMorning = LocalDateTime(2026, 12, 16, 9, 0).toInstant(zone).toEpochMilliseconds()
    private val yesterdayMorning = LocalDateTime(2026, 12, 14, 9, 0).toInstant(zone).toEpochMilliseconds()

    private fun withDb(block: (io.github.wufei.yiqi.db.Db) -> Unit) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            block(db)
        } finally {
            driver.close()
        }
    }

    private fun addOrdinaryTask(db: io.github.wufei.yiqi.db.Db, title: String, uuid: String, due: Long? = todayMorning): Long {
        db.yiqi.tasksQueries.insertOneOff(title, "note-$title", 0L, 0L, now, due, null, null, uuid, now)
        return db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
    }

    @Test
    fun twentyFiveIndependentProjectsSummarizeFilterAndIsolateUnscheduled() {
        withDb { db ->
            val activeIds = (1..25).map { i ->
                val projectId = ProjectActions.createProject(
                    db = db,
                    title = "独立项目-$i",
                    description = "项目描述-$i",
                    color = 0xFF4778E8L,
                    targetDate = 20261231L,
                    pin = if (i <= 2) 1L else 0L,
                    nowMillis = now + i,
                )!!
                val scheduled1 = ProjectActions.addMainTask(
                    db, projectId, "已排期-$i", due = todayMorning, nowMillis = now + i,
                )!!
                ProjectActions.addSubtask(db, scheduled1, "子任务关键词-$i", now, priority = 2L)
                ProjectActions.addMainTask(
                    db, projectId, "已排期明天-$i", due = tomorrowMorning, nowMillis = now + i,
                )
                val unscheduled = ProjectActions.addMainTask(
                    db, projectId, "待规划-$i", due = null, nowMillis = now + i,
                )!!
                // 每条项目添加一条已完成和一条待规划，验证统计拆分
                val doneTask = ProjectActions.addMainTask(
                    db, projectId, "已完成-$i", due = yesterdayMorning, nowMillis = now + i,
                )!!
                ProjectActions.setMainTaskDone(db, doneTask, true, now + 100)
                if (i == 25) {
                    ProjectActions.setMainTaskDone(db, unscheduled, true, now + 101)
                }
                projectId
            }
            val completedId = ProjectActions.createProject(db, "已完成项目", "", 0xFF3FAE7AL, nowMillis = now + 1000)!!
            ProjectActions.setProjectStatus(db, completedId, ProjectMath.ProjectStatus.COMPLETED, now + 1001)
            val archivedId = ProjectActions.createProject(db, "已归档项目", "", 0xFFEB5757L, nowMillis = now + 1002)!!
            ProjectActions.setProjectStatus(db, archivedId, ProjectMath.ProjectStatus.ARCHIVED, now + 1003)
            val deletedId = ProjectActions.createProject(db, "已删除项目", "", 0xFF9B51E0L, nowMillis = now + 1004)!!
            ProjectActions.deleteProject(db, deletedId, deleteTasks = false, nowMillis = now + 1005)

            // 无项目普通待办不进入任何项目摘要与计数
            val ordinaryId = addOrdinaryTask(db, "无项目普通待办", "ordinary-1")

            val allProjects = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
            val allTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            val allSubs = db.yiqi.subsQueries.selectAllSubs().executeAsList()

            val summaries = ExplicitProjectModel.summarizeProjects(allProjects, allTasks, allSubs, zone, now)
            assertEquals(27, summaries.size)
            assertTrue(summaries.none { it.summary.project._id == deletedId })
            assertEquals(25, ExplicitProjectModel.countActiveProjects(allProjects))

            val s1 = summaries.first { it.summary.project._id == activeIds[0] }
            assertEquals(4, s1.allTasks.size)
            assertEquals(2, s1.scheduledTasks.size)
            assertEquals(1, s1.unscheduledTasks.size)
            assertEquals(1, s1.doneTasks.size)
            assertEquals(3, s1.summary.scheduledCount)
            assertEquals(1, s1.summary.unscheduledCount)
            assertEquals(1, s1.summary.totalSubs)
            // 待规划任务不进入 scheduledTasks，也不在普通待办里重复出现
            assertTrue(s1.allTasks.none { it.task._id == ordinaryId })
            // 项目 25 的最后一条待规划任务被完成后进入 doneTasks
            val s25 = summaries.first { it.summary.project._id == activeIds[24] }
            assertEquals(0, s25.unscheduledTasks.size)
            assertEquals(2, s25.doneTasks.size)

            assertEquals(25, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.ACTIVE, "").size)
            assertEquals(1, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.COMPLETED, "").size)
            assertEquals(1, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.ARCHIVED, "").size)
            assertEquals(27, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.ALL, "").size)

            assertEquals(1, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.ALL, "独立项目-7").size)
            assertEquals(1, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.ALL, "项目描述-8").size)
            assertEquals(1, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.ALL, "待规划-9").size)
            assertEquals(1, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.ALL, "子任务关键词-10").size)
            assertEquals(0, ExplicitProjectModel.filterProjects(summaries, ProjectListStatusFilter.ACTIVE, "已删除项目").size)
        }
    }

    @Test
    fun addingOrRemovingSubtasksNeverCreatesOrDeletesFormalProjects() {
        withDb { db ->
            val ordinaryId = addOrdinaryTask(db, "普通待办带子任务", "ordinary-sub")
            val before = ExplicitProjectModel.countActiveProjects(db.yiqi.projectsQueries.selectAllProjects().executeAsList())
            assertEquals(0, before)

            val sub1 = ProjectActions.addSubtask(db, ordinaryId, "子任务1", now + 1)!!
            val sub2 = ProjectActions.addSubtask(db, ordinaryId, "子任务2", now + 2, parentId = sub1)!!
            assertEquals(0, ExplicitProjectModel.countActiveProjects(db.yiqi.projectsQueries.selectAllProjects().executeAsList()))
            assertTrue(db.yiqi.projectsQueries.selectAllProjects().executeAsList().isEmpty())

            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            val subs = db.yiqi.subsQueries.selectAllSubs().executeAsList()
            val aliveProjects = db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
            val aliveIds = aliveProjects.mapTo(HashSet()) { it._id }
            val legacy = ExplicitProjectModel.findLegacySubtaskTasks(tasks, subs, aliveIds)
            assertEquals(listOf(ordinaryId), legacy.map { it._id })
            assertEquals(setOf(ordinaryId), ExplicitProjectModel.tasksWithSubtasksIds(subs))

            // 删除全部子任务后仍不创建项目，且不再算旧版候选
            ProjectActions.softDeleteSubtaskCascade(db, sub1, now + 3)
            assertEquals(0, ExplicitProjectModel.countActiveProjects(db.yiqi.projectsQueries.selectAllProjects().executeAsList()))
            assertTrue(
                ExplicitProjectModel.findLegacySubtaskTasks(
                    db.yiqi.tasksQueries.selectAllTasks().executeAsList(),
                    db.yiqi.subsQueries.selectAllSubs().executeAsList(),
                    aliveIds,
                ).isEmpty(),
            )

            // 再添加子任务并转换为正式项目
            ProjectActions.addSubtask(db, ordinaryId, "子任务3", now + 4)
            val converted = ProjectActions.convertLegacyTasksToProjects(db, listOf(ordinaryId), nowMillis = now + 5)
            assertEquals(1, converted.createdProjectIds.size)
            assertEquals(1, converted.convertedTaskIds.size)
            assertEquals(1, ExplicitProjectModel.countActiveProjects(db.yiqi.projectsQueries.selectAllProjects().executeAsList()))

            // 转换后自动从旧版候选排除，重复转换幂等跳过
            val afterTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            val afterSubs = db.yiqi.subsQueries.selectAllSubs().executeAsList()
            val afterAliveIds = db.yiqi.projectsQueries.selectAliveProjects().executeAsList().mapTo(HashSet()) { it._id }
            assertTrue(ExplicitProjectModel.findLegacySubtaskTasks(afterTasks, afterSubs, afterAliveIds).isEmpty())
            val again = ProjectActions.convertLegacyTasksToProjects(db, listOf(ordinaryId), nowMillis = now + 6)
            assertTrue(again.createdProjectIds.isEmpty())
            assertEquals(listOf(ordinaryId), again.skippedTaskIds)
            assertEquals(1, db.yiqi.projectsQueries.selectAliveProjects().executeAsList().size)
            assertNotNull(sub2)
        }
    }

    @Test
    fun fourLayerProjectGraphLayoutHasNoOverlapAndExactEdgeEndpoints() {
        withDb { db ->
            val p1 = ProjectActions.createProject(db, "焦点项目", "", 0xFF4778E8L, nowMillis = now)!!
            val p2 = ProjectActions.createProject(db, "折叠项目", "", 0xFF3FAE7AL, nowMillis = now + 1)!!
            val scheduled = ProjectActions.addMainTask(db, p1, "已排期主任务", due = todayMorning, nowMillis = now)!!
            val unscheduled = ProjectActions.addMainTask(db, p1, "待规划主任务", due = null, nowMillis = now)!!
            val rootSub = ProjectActions.addSubtask(db, scheduled, "一级子任务", now)!!
            val childSub = ProjectActions.addSubtask(db, scheduled, "二级子任务", now, parentId = rootSub, priority = 2L)!!
            val grandSub = ProjectActions.addSubtask(db, scheduled, "三级子任务", now, parentId = childSub, priority = 3L)!!
            ProjectActions.addSubtask(db, scheduled, "另一一级子任务", now)
            ProjectActions.addSubtask(db, unscheduled, "待规划子任务", now)
            val p2Task = ProjectActions.addMainTask(db, p2, "被折叠项目任务", due = todayMorning, nowMillis = now)!!

            val summaries = ExplicitProjectModel.summarizeProjects(
                db.yiqi.projectsQueries.selectAllProjects().executeAsList(),
                db.yiqi.tasksQueries.selectAllTasks().executeAsList(),
                db.yiqi.subsQueries.selectAllSubs().executeAsList(),
                zone,
                now,
            )

            // 单项目聚焦：含待规划 + 已排期 + 3 级子任务 + 按需添加节点
            val focused = ProjectGraphLayout.computeForProjects(
                projects = summaries,
                collapsedNodeIds = emptySet(),
                focusedProjectId = p1,
                addingUnderNodeId = "s-$grandSub",
            )
            assertLayoutValid(focused)
            assertTrue(focused.nodes.none { it.kind == GraphNodeKind.ROOT })
            assertEquals(1, focused.nodes.count { it.kind == GraphNodeKind.PROJECT_GROUP })
            assertEquals(2, focused.nodes.count { it.kind == GraphNodeKind.TASK })
            assertEquals(5, focused.nodes.count { it.kind == GraphNodeKind.SUBTASK })
            assertTrue(focused.nodes.any { it.subId == rootSub })
            assertTrue(focused.nodes.any { it.subId == childSub })
            assertTrue(focused.nodes.any { it.subId == grandSub })
            assertTrue(focused.nodes.any { it.id == "add-s-$grandSub" && it.parentSubId == grandSub })
            assertTrue(focused.nodes.none { it.id == "add-task-$scheduled" })
            assertTrue(focused.nodes.none { it.id == "add-task-$unscheduled" })

            // 按需触发主任务下添加子任务节点
            val addingUnderTask = ProjectGraphLayout.computeForProjects(
                projects = summaries,
                collapsedNodeIds = emptySet(),
                focusedProjectId = p1,
                addingUnderNodeId = "task-$scheduled",
            )
            assertLayoutValid(addingUnderTask)
            assertTrue(addingUnderTask.nodes.any { it.id == "add-task-$scheduled" && it.taskId == scheduled && it.parentSubId == null })
            assertTrue(addingUnderTask.nodes.none { it.id == "add-task-$unscheduled" })

            // 总览：项目展开/折叠混合
            val overview = ProjectGraphLayout.computeForProjects(
                projects = summaries,
                collapsedNodeIds = setOf("proj-$p2"),
                focusedProjectId = null,
            )
            assertLayoutValid(overview)
            assertEquals(1, overview.nodes.count { it.kind == GraphNodeKind.ROOT })
            assertEquals(2, overview.nodes.count { it.kind == GraphNodeKind.PROJECT_GROUP })
            assertTrue(overview.nodes.any { it.projectId == p1 })
            assertFalse(overview.nodes.any { it.taskId == p2Task })
            assertTrue(overview.nodes.any { it.taskId == scheduled })
            assertTrue(overview.nodes.any { it.subId == grandSub })
            assertTrue(overview.nodes.none { it.kind == GraphNodeKind.ADD_SUBTASK })

            // 折叠项目内某条任务后其子任务隐藏
            val collapsedTask = ProjectGraphLayout.computeForProjects(
                projects = summaries,
                collapsedNodeIds = setOf("task-$scheduled"),
                focusedProjectId = p1,
            )
            assertLayoutValid(collapsedTask)
            assertTrue(collapsedTask.nodes.none { it.taskId == scheduled && it.kind == GraphNodeKind.SUBTASK })
            assertTrue(collapsedTask.nodes.any { it.taskId == unscheduled && it.kind == GraphNodeKind.SUBTASK })
            assertTrue(collapsedTask.nodes.none { it.kind == GraphNodeKind.ADD_SUBTASK })
        }
    }

    @Test
    fun endToEndProjectLifecycleMoveUndoAndSubtaskPromotionRollback() {
        withDb { db ->
            // 1) 创建/编辑/置顶/上移下移/状态切换
            val pA = ProjectActions.createProject(db, "项目A", "描述A", 0xFF4778E8L, nowMillis = now)!!
            val pB = ProjectActions.createProject(db, "项目B", "描述B", 0xFF3FAE7AL, nowMillis = now + 1)!!
            val pC = ProjectActions.createProject(db, "项目C", "描述C", 0xFFEB5757L, nowMillis = now + 2)!!
            ProjectActions.updateProject(db, pA, "项目A改", "新描述", 0xFF9B51E0L, 3L, 20261231L, now + 3)
            val updatedA = ProjectActions.selectProject(db, pA)!!
            assertEquals("项目A改", updatedA.title)
            assertEquals("新描述", updatedA.description)
            assertEquals(3L, updatedA.icon)
            assertEquals(20261231L, updatedA.target_date)

            ProjectActions.setProjectPin(db, pC, 1L, now + 4)
            assertEquals(pC, ProjectMath.sortProjects(db.yiqi.projectsQueries.selectAliveProjects().executeAsList()).first()._id)
            ProjectActions.setProjectPin(db, pC, 0L, now + 5)
            ProjectActions.moveProject(db, pB, up = true, nowMillis = now + 6)
            val orderAfterMove = ProjectMath.sortProjects(db.yiqi.projectsQueries.selectAliveProjects().executeAsList()).map { it._id }
            assertEquals(listOf(pB, pA, pC), orderAfterMove)
            ProjectActions.setProjectStatus(db, pB, ProjectMath.ProjectStatus.COMPLETED, now + 7)
            assertEquals(ProjectMath.ProjectStatus.COMPLETED, ProjectActions.selectProject(db, pB)!!.status)
            ProjectActions.setProjectStatus(db, pB, ProjectMath.ProjectStatus.ACTIVE, now + 8)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, ProjectActions.selectProject(db, pB)!!.status)

            // 2) 归档影响检查：默认保留提醒，显式选择才关闭提醒
            val sched = ProjectActions.addMainTask(db, pA, "排期任务", due = todayMorning, nowMillis = now + 10)!!
            Reminds.replace(db, sched, listOf(15), now + 11)
            val unsched = ProjectActions.addMainTask(db, pA, "待规划任务", due = null, nowMillis = now + 12)!!
            val impact = ProjectActions.inspectArchiveProjectImpact(db, pA)
            assertEquals(2, impact.incompleteTaskCount)
            assertEquals(1, impact.activeReminderTaskCount)
            assertEquals(1, impact.unscheduledTaskCount)
            ProjectActions.archiveProject(db, pA, disableIncompleteTaskReminders = false, nowMillis = now + 13)
            assertEquals(ProjectMath.ProjectStatus.ARCHIVED, ProjectActions.selectProject(db, pA)!!.status)
            assertEquals(listOf(15), Reminds.load(db, sched))
            ProjectActions.setProjectStatus(db, pA, ProjectMath.ProjectStatus.ACTIVE, now + 14)

            val pArchiveOff = ProjectActions.createProject(db, "关闭提醒项目", "", 0xFF4778E8L, nowMillis = now + 15)!!
            val tOff = ProjectActions.addMainTask(db, pArchiveOff, "带提醒任务", due = todayMorning, nowMillis = now + 16)!!
            Reminds.replace(db, tOff, listOf(0), now + 17)
            ProjectActions.archiveProject(db, pArchiveOff, disableIncompleteTaskReminders = true, nowMillis = now + 18)
            assertTrue(Reminds.load(db, tOff).isEmpty())

            // 3) 删除双策略：A 保留待办（待规划退回想法），B 连带回收站可联动恢复
            val pDeleteKeep = ProjectActions.createProject(db, "删除保留", "", 0xFF4778E8L, nowMillis = now + 20)!!
            val keepScheduled = ProjectActions.addMainTask(db, pDeleteKeep, "保留排期", due = todayMorning, nowMillis = now + 21)!!
            val keepUnscheduled = ProjectActions.addMainTask(db, pDeleteKeep, "保留待规划", due = null, nowMillis = now + 22)!!
            ProjectActions.deleteProject(db, pDeleteKeep, deleteTasks = false, nowMillis = now + 23)
            val keptScheduledRow = db.yiqi.tasksQueries.selectTaskById(keepScheduled).executeAsOne()
            assertEquals(0L, keptScheduledRow.deleted)
            assertNull(keptScheduledRow.project_id)
            val keptUnscheduledRow = db.yiqi.tasksQueries.selectTaskById(keepUnscheduled).executeAsOne()
            assertTrue(keptUnscheduledRow.deleted != 0L)
            assertTrue(db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().any { it.content.contains("保留待规划") })

            val pDeleteAll = ProjectActions.createProject(db, "删除全部", "", 0xFF4778E8L, nowMillis = now + 30)!!
            val allTask1 = ProjectActions.addMainTask(db, pDeleteAll, "全删1", due = todayMorning, nowMillis = now + 31)!!
            val allTask2 = ProjectActions.addMainTask(db, pDeleteAll, "全删2", due = null, nowMillis = now + 32)!!
            ProjectActions.deleteProject(db, pDeleteAll, deleteTasks = true, nowMillis = now + 33)
            val delProject = ProjectActions.selectProject(db, pDeleteAll)!!
            assertEquals(now + 33, delProject.deleted)
            assertEquals(now + 33, db.yiqi.tasksQueries.selectTaskById(allTask1).executeAsOne().deleted)
            assertEquals(now + 33, db.yiqi.tasksQueries.selectTaskById(allTask2).executeAsOne().deleted)
            ProjectActions.restoreProject(db, pDeleteAll, restoreDeletedTasks = true, nowMillis = now + 34)
            assertEquals(0L, ProjectActions.selectProject(db, pDeleteAll)!!.deleted)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(allTask1).executeAsOne().deleted)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(allTask2).executeAsOne().deleted)

            // 4) 移动归属 + 撤销 + 待规划禁止孤儿移出
            val pMoveFrom = ProjectActions.createProject(db, "移出源", "", 0xFF4778E8L, nowMillis = now + 40)!!
            val pMoveTo = ProjectActions.createProject(db, "移入目标", "", 0xFF3FAE7AL, nowMillis = now + 41)!!
            val moveScheduled = ProjectActions.addMainTask(
                db, pMoveFrom, "可移动", priority = 3L, due = todayMorning,
                end = todayMorning + 3_600_000L, nowMillis = now + 42,
            )!!
            val moveUnscheduled = ProjectActions.addMainTask(db, pMoveFrom, "待规划不可移出", due = null, nowMillis = now + 43)!!
            val moveSub = ProjectActions.addSubtask(db, moveScheduled, "移动保留子任务", now + 44, priority = 2L)!!
            Reminds.replace(db, moveScheduled, listOf(30), now + 45)
            val beforeMove = db.yiqi.tasksQueries.selectTaskById(moveScheduled).executeAsOne()

            val snapToProject = ProjectActions.moveTasksToProject(db, listOf(moveScheduled, moveUnscheduled), pMoveTo, now + 46)
            assertEquals(2, snapToProject.entries.size)
            assertEquals(pMoveTo, db.yiqi.tasksQueries.selectTaskById(moveScheduled).executeAsOne().project_id)
            assertEquals(pMoveTo, db.yiqi.tasksQueries.selectTaskById(moveUnscheduled).executeAsOne().project_id)
            val afterMove = db.yiqi.tasksQueries.selectTaskById(moveScheduled).executeAsOne()
            assertEquals(beforeMove.title, afterMove.title)
            assertEquals(beforeMove.due, afterMove.due)
            assertEquals(beforeMove.end, afterMove.end)
            assertEquals(beforeMove.priority, afterMove.priority)
            assertEquals(beforeMove.uuid, afterMove.uuid)
            assertEquals(listOf(30), Reminds.load(db, moveScheduled))
            assertEquals(2L, db.yiqi.subsQueries.selectSubById(moveSub).executeAsOne().priority)

            assertEquals(2, ProjectActions.undoMoveTasksToProject(db, snapToProject, now + 47))
            assertEquals(pMoveFrom, db.yiqi.tasksQueries.selectTaskById(moveScheduled).executeAsOne().project_id)
            assertEquals(pMoveFrom, db.yiqi.tasksQueries.selectTaskById(moveUnscheduled).executeAsOne().project_id)

            val snapOut = ProjectActions.moveTasksToProject(db, listOf(moveScheduled, moveUnscheduled), null, now + 48)
            assertEquals(listOf(moveScheduled), snapOut.entries.map { it.taskId })
            assertEquals(listOf(moveUnscheduled), snapOut.skippedUnscheduledTaskIds)
            assertNull(db.yiqi.tasksQueries.selectTaskById(moveScheduled).executeAsOne().project_id)
            val unschedStill = db.yiqi.tasksQueries.selectTaskById(moveUnscheduled).executeAsOne()
            assertEquals(pMoveFrom, unschedStill.project_id)
            assertNull(unschedStill.due)
            assertEquals(1, ProjectActions.undoMoveTasksToProject(db, snapOut, now + 49))
            assertEquals(pMoveFrom, db.yiqi.tasksQueries.selectTaskById(moveScheduled).executeAsOne().project_id)

            // 5) 子任务提升 + 3 级子树迁移 + 撤销完整还原
            val promoteRoot = ProjectActions.addSubtask(db, moveScheduled, "提升根", now + 50, priority = 3L)!!
            val promoteMid = ProjectActions.addSubtask(db, moveScheduled, "提升中", now + 51, parentId = promoteRoot, priority = 2L)!!
            val promoteLeaf = ProjectActions.addSubtask(db, moveScheduled, "提升叶", now + 52, parentId = promoteMid, priority = 0L)!!
            val snapshot = ProjectActions.promoteSubtaskToTask(
                db = db,
                subId = promoteMid,
                due = tomorrowMorning,
                end = tomorrowMorning + 1_800_000L,
                reminders = listOf(15),
                nowMillis = now + 53,
            )!!
            val newTask = db.yiqi.tasksQueries.selectTaskById(snapshot.newTaskId).executeAsOne()
            assertEquals("提升中", newTask.title)
            assertEquals(2L, newTask.priority)
            assertEquals(pMoveFrom, newTask.project_id)
            assertEquals(tomorrowMorning, newTask.due)
            assertEquals(listOf(15), Reminds.load(db, snapshot.newTaskId))
            // 后代叶子迁到新任务且成为根子任务；原 promoteMid 软删、promoteRoot 保留
            val leafRow = db.yiqi.subsQueries.selectSubById(promoteLeaf).executeAsOne()
            assertEquals(snapshot.newTaskId, leafRow.task)
            assertNull(leafRow.parent_id)
            assertTrue(db.yiqi.subsQueries.selectSubById(promoteMid).executeAsOne().deleted != 0L)
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(promoteRoot).executeAsOne().deleted)

            assertTrue(ProjectActions.undoPromoteSubtask(db, snapshot, now + 54))
            assertTrue(db.yiqi.tasksQueries.selectTaskById(snapshot.newTaskId).executeAsOne().deleted != 0L)
            assertEquals(0L, db.yiqi.subsQueries.selectSubById(promoteMid).executeAsOne().deleted)
            val restoredLeaf = db.yiqi.subsQueries.selectSubById(promoteLeaf).executeAsOne()
            assertEquals(moveScheduled, restoredLeaf.task)
            assertEquals(promoteMid, restoredLeaf.parent_id)
            assertEquals(promoteRoot, db.yiqi.subsQueries.selectSubById(promoteMid).executeAsOne().parent_id)
        }
    }

    private fun assertLayoutValid(layout: GraphLayoutResult) {
        assertTrue(layout.nodes.isNotEmpty())
        val byId = layout.nodes.associateBy { it.id }
        for (i in layout.nodes.indices) {
            val a = layout.nodes[i]
            assertTrue(a.x >= 0f && a.y >= 0f, "Node ${a.id} has negative coords: ${a.x},${a.y}")
            assertTrue(a.x + a.width <= layout.canvasWidth + 0.01f, "Node ${a.id} exceeds canvas width")
            assertTrue(a.y + a.height <= layout.canvasHeight + 0.01f, "Node ${a.id} exceeds canvas height")
            for (j in i + 1 until layout.nodes.size) {
                val b = layout.nodes[j]
                val overlapX = a.x < b.x + b.width && a.x + a.width > b.x
                val overlapY = a.y < b.y + b.height && a.y + a.height > b.y
                assertFalse(overlapX && overlapY, "Nodes ${a.id} and ${b.id} overlap")
            }
        }
        for (edge in layout.edges) {
            val from = byId[edge.fromId]!!
            val to = byId[edge.toId]!!
            assertEquals(from.x + from.width, edge.x1, 0.01f)
            assertEquals(from.y + from.height / 2f, edge.y1, 0.01f)
            assertEquals(to.x, edge.x2, 0.01f)
            assertEquals(to.y + to.height / 2f, edge.y2, 0.01f)
        }
    }
}
