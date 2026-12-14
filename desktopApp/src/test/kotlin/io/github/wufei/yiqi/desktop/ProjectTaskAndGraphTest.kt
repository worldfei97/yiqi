@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class ProjectTaskAndGraphTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = LocalDateTime(2026, 12, 5, 14, 0).toInstant(zone).toEpochMilliseconds()
    private val todayMorning = LocalDateTime(2026, 12, 5, 9, 0).toInstant(zone).toEpochMilliseconds()
    private val yesterdayMorning = LocalDateTime(2026, 12, 4, 9, 0).toInstant(zone).toEpochMilliseconds()
    private val tomorrowMorning = LocalDateTime(2026, 12, 6, 9, 0).toInstant(zone).toEpochMilliseconds()

    private fun task(
        id: Long,
        title: String = "任务$id",
        done: Long = 0L,
        due: Long? = todayMorning,
        end: Long? = null,
        priority: Long = 0L,
        completed: Long? = null,
        deleted: Long = 0L,
    ) = Tasks(
        _id = id,
        title = title,
        done = done,
        created = yesterdayMorning,
        due = due,
        remind = null,
        note = "",
        priority = priority,
        private_ = 0L,
        series = null,
        slot = null,
        completed = completed,
        list_id = null,
        end = end,
        deleted = deleted,
        project_id = null,
        sort = id,
        uuid = "t-$id",
        updated_at = now,
        exec_status = if (done != 0L) 3L else 0L,
        follow_up_date = null,
    )

    private fun sub(
        id: Long,
        taskId: Long,
        title: String = "子任务$id",
        done: Long = 0L,
        sort: Long = id,
        deleted: Long = 0L,
        parentId: Long? = null,
        priority: Long = 0L,
    ) = Subs(
        _id = id,
        task = taskId,
        parent_id = parentId,
        title = title,
        done = done,
        priority = priority,
        sort = sort,
        deleted = deleted,
        uuid = "s-$id",
        updated_at = now,
    )

    @Test
    fun priorityHasOnlyHighMediumLow() {
        assertEquals("高", Pal.priorityLabel(3L))
        assertEquals("中", Pal.priorityLabel(2L))
        assertEquals("低", Pal.priorityLabel(0L))
        assertEquals("低", Pal.priorityLabel(1L))
        assertEquals(0L, Pal.normalizePriority(1L))
        assertEquals("低优先级", Pal.priorityFullLabel(0L))

        TaskGrouper.PlanQuadrant.entries.forEach { q ->
            assertFalse(q.title.contains("普通"), "PlanQuadrant title should not contain 普通: ${q.title}")
            assertFalse(q.title.contains("无"), "PlanQuadrant title should not contain 无: ${q.title}")
        }
    }

    @Test
    fun tasksWithSubtasksBecomeProjectsAndComputeProgress() {
        val tasks = listOf(
            task(1L, title = "无子任务待办", priority = 3L),
            task(2L, title = "重构桌面端", priority = 2L, due = yesterdayMorning),
            task(3L, title = "已删子任务的待办", priority = 3L),
            task(4L, title = "今天刚完成的项目", done = 1L, completed = now, priority = 3L),
            task(5L, title = "昨天完成的项目", done = 1L, completed = yesterdayMorning, priority = 0L),
        )
        val subs = listOf(
            sub(10L, 2L, done = 1L),
            sub(11L, 2L, done = 0L),
            sub(12L, 3L, deleted = now),
            sub(13L, 4L, done = 1L),
            sub(14L, 5L, done = 1L),
        )

        val collected = ProjectTaskModel.collect(tasks, subs, zone, now)
        assertEquals(listOf(2L, 4L, 5L), collected.map { it.task._id })

        val p2 = collected.first { it.task._id == 2L }
        assertEquals(1, p2.doneSubs)
        assertEquals(2, p2.totalSubs)
        assertEquals(0.5f, p2.progress)
        assertTrue(p2.overdue)

        val activeFiltered = ProjectTaskModel.filter(collected, ProjectStatusFilter.ACTIVE, "", zone, now)
        assertEquals(listOf(2L, 4L), activeFiltered.map { it.task._id })
        assertEquals(1, ProjectTaskModel.countActive(tasks, subs))

        val buckets = ProjectTaskModel.bucketByPriority(collected)
        assertEquals(
            listOf(TaskGrouper.PlanQuadrant.HIGH, TaskGrouper.PlanQuadrant.MEDIUM, TaskGrouper.PlanQuadrant.LOW),
            buckets.map { it.quadrant },
        )
        assertEquals(listOf(4L), buckets[0].items.map { it.task._id })
        assertEquals(listOf(2L), buckets[1].items.map { it.task._id })
        assertEquals(listOf(5L), buckets[2].items.map { it.task._id })
    }

    @Test
    fun multiLevelSubTreeHandlesDepthOrphansCyclesAndPriorityBuckets() {
        val tasks = listOf(task(1L, title = "客户端重构", priority = 3L))
        val subs = listOf(
            sub(10L, 1L, "阶段1", priority = 3L),
            sub(11L, 1L, "模块A", parentId = 10L, priority = 2L),
            sub(12L, 1L, "细节A1", parentId = 11L, priority = 0L),
            sub(13L, 1L, "孤儿回落根", parentId = 999L, priority = 2L),
            // 人为环 14 <-> 15，也应安全回落为根不丢节点
            sub(14L, 1L, "环节点1", parentId = 15L, priority = 0L),
            sub(15L, 1L, "环节点2", parentId = 14L, priority = 0L),
        )

        val items = ProjectTaskModel.collect(tasks, subs, zone, now)
        val item = items.single()
        assertEquals(4, item.subTree.size) // 10, 13, 14, 15
        val node10 = item.subTree.first { it.sub._id == 10L }
        assertEquals(2, node10.descendantCount)
        assertEquals(1, node10.children.single().children.size)
        assertEquals(2, node10.children.single().children.single().depth)

        val subBuckets = ProjectTaskModel.bucketSubtasksByPriority(items)
        assertEquals(listOf(10L), subBuckets[0].items.map { it.sub._id }) // 高
        assertEquals(listOf(11L, 13L), subBuckets[1].items.map { it.sub._id }) // 中
        assertEquals(listOf(12L, 14L, 15L), subBuckets[2].items.map { it.sub._id }) // 低
        val leafItem = subBuckets[2].items.first { it.sub._id == 12L }
        assertEquals(listOf("客户端重构", "阶段1", "模块A"), leafItem.breadcrumb)
    }

    @Test
    fun completedTodayRemainsVisibleInTodayAndPlanViews() {
        val tasks = listOf(
            task(1L, title = "今天未完成", due = todayMorning, done = 0L, priority = 2L),
            task(2L, title = "今天已完成", due = todayMorning, done = 1L, completed = now, priority = 3L),
            task(3L, title = "昨天已完成", due = yesterdayMorning, done = 1L, completed = yesterdayMorning),
            task(4L, title = "明天计划未完成", due = tomorrowMorning, done = 0L, priority = 3L),
            task(5L, title = "明天计划今天提前完成", due = tomorrowMorning, done = 1L, completed = now - 1_000L, priority = 3L),
        )

        val todayGroups = DesktopTaskFilters.todayGroupsWithCompleted(tasks, zone, now)
        assertEquals(listOf("今天", "今日已完成"), todayGroups.map { it.first })
        assertEquals(listOf(2L, 5L), todayGroups[1].second.map { it._id })

        val planQuadrants = DesktopTaskFilters.planQuadrantsWithCompletedToday(tasks, zone, now)
        assertEquals(listOf(4L, 5L), planQuadrants[0].tasks.map { it._id })

        val planGroups = DesktopTaskFilters.planListGroupsWithCompletedToday(tasks, zone, now)
        assertEquals(listOf("明天", "今日已完成"), planGroups.map { it.first })
        assertEquals(listOf(5L), planGroups[1].second.map { it._id })
    }

    @Test
    fun graphLayoutProducesNonOverlappingMultiLevelNodesAndPriorityEdges() {
        val empty = ProjectGraphLayout.compute(emptyList(), emptySet(), null)
        assertTrue(empty.nodes.isEmpty())
        assertTrue(empty.edges.isEmpty())

        val tasks = listOf(
            task(1L, title = "项目A", priority = 3L),
            task(2L, title = "项目B", priority = 2L),
        )
        val subs = listOf(
            sub(101L, 1L, "A1", priority = 3L),
            sub(102L, 1L, "A1-1", parentId = 101L, priority = 2L),
            sub(103L, 1L, "A1-1-1", parentId = 102L, priority = 0L),
            sub(201L, 2L, "B1", priority = 2L),
        )
        val items = ProjectTaskModel.collect(tasks, subs, zone, now)

        // 全景展开 3 级，且在 s-102 下临时增加 ADD_SUBTASK 节点
        val overview = ProjectGraphLayout.compute(
            items = items,
            collapsedNodeIds = setOf("p-2"),
            focusedProjectTaskId = null,
            addingUnderNodeId = "s-102",
        )
        assertLayoutValid(overview)
        assertTrue(overview.nodes.any { it.id == "add-s-102" && it.parentSubId == 102L })
        assertFalse(overview.nodes.any { it.id == "s-201" })

        // 验证连线优先级跟随目标子节点自身优先级
        val edgeTo102 = overview.edges.first { it.toId == "s-102" }
        assertEquals(2L, edgeTo102.priority)
        val edgeTo103 = overview.edges.first { it.toId == "s-103" }
        assertEquals(0L, edgeTo103.priority)

        // 单项目聚焦
        val focused = ProjectGraphLayout.compute(items, emptySet(), 1L)
        assertLayoutValid(focused)
        assertTrue(focused.nodes.none { it.kind == GraphNodeKind.ROOT })
        assertEquals(1, focused.nodes.count { it.kind == GraphNodeKind.PROJECT })
    }

    @Test
    fun repeatedStartupsPreserveProjectsTasksSubtreesAndUuids() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            var db = SchemaMigrations.openAndMigrate(driver, now)
            val pId = ProjectActions.createProject(
                db, "历史项目", "不应被启动清理", 0xFF4778E8L,
                uuid = "p-original", nowMillis = now,
            )!!
            val tScheduled = ProjectActions.addMainTask(
                db, pId, "有日期主任务", due = todayMorning, nowMillis = now,
                uuid = "t-scheduled",
            )!!
            val rootSub = ProjectActions.addSubtask(db, tScheduled, "阶段1", now, uuid = "s-root")!!
            val childSub = ProjectActions.addSubtask(
                db, tScheduled, "模块A", now, uuid = "s-child", parentId = rootSub, priority = 2L,
            )!!
            val grandSub = ProjectActions.addSubtask(
                db, tScheduled, "细节A1", now, uuid = "s-grand", parentId = childSub,
            )!!
            val tUnscheduled = ProjectActions.addMainTask(
                db, pId, "待排期主任务", due = null, nowMillis = now, uuid = "t-unscheduled",
            )!!
            // 模拟历史上已被旧版清理解绑、但带未删子任务的无日期任务：反复启动后也必须保留
            val tHistoricalUnlinked = ProjectActions.addMainTask(
                db, pId, "历史解绑带子任务", due = null, nowMillis = now, uuid = "t-historical",
            )!!
            val histSub = ProjectActions.addSubtask(
                db, tHistoricalUnlinked, "历史子任务", now, uuid = "s-historical",
            )!!
            db.yiqi.tasksQueries.setTaskProject(null, now + 1, tHistoricalUnlinked)
            // 普通无项目待办
            db.yiqi.tasksQueries.insertOneOff(
                "普通待办", "", 0L, 0L, yesterdayMorning, todayMorning, null, null, "t-ordinary", now,
            )
            val ordinaryId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-ordinary").executeAsOne()

            // 连续多次模拟启动（openAndMigrate 反复运行）
            repeat(3) { round ->
                db = SchemaMigrations.openAndMigrate(driver, now + 1_000L * (round + 1), runDataMigration = true)
            }

            val aliveProjects = db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
            assertEquals(1, aliveProjects.size)
            val project = aliveProjects.single()
            assertEquals(pId, project._id)
            assertEquals("p-original", project.uuid)
            assertEquals(0L, project.deleted)

            val scheduled = db.yiqi.tasksQueries.selectTaskById(tScheduled).executeAsOne()
            assertEquals("t-scheduled", scheduled.uuid)
            assertEquals(0L, scheduled.deleted)
            assertEquals(pId, scheduled.project_id)
            assertEquals(todayMorning, scheduled.due)

            val unscheduled = db.yiqi.tasksQueries.selectTaskById(tUnscheduled).executeAsOne()
            assertEquals("t-unscheduled", unscheduled.uuid)
            assertEquals(0L, unscheduled.deleted)
            assertEquals(pId, unscheduled.project_id)
            assertNull(unscheduled.due)

            val historical = db.yiqi.tasksQueries.selectTaskById(tHistoricalUnlinked).executeAsOne()
            assertEquals("t-historical", historical.uuid)
            assertEquals(0L, historical.deleted)
            assertNull(historical.due)
            assertNull(historical.project_id)
            assertTrue(
                db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().none { it.content.contains("历史解绑带子任务") },
                "带未删子任务的无日期任务不得被迁入想法",
            )

            val ordinary = db.yiqi.tasksQueries.selectTaskById(ordinaryId).executeAsOne()
            assertEquals("t-ordinary", ordinary.uuid)
            assertEquals(0L, ordinary.deleted)
            assertNull(ordinary.project_id)
            assertEquals(todayMorning, ordinary.due)

            val subs = db.yiqi.subsQueries.selectForTask(tScheduled).executeAsList()
            assertEquals(setOf("s-root", "s-child", "s-grand"), subs.map { it.uuid }.toSet())
            assertEquals(rootSub, subs.single { it.uuid == "s-child" }.parent_id)
            assertEquals(childSub, subs.single { it.uuid == "s-grand" }.parent_id)
            assertEquals(2L, subs.single { it.uuid == "s-child" }.priority)
            assertEquals(grandSub, subs.single { it.uuid == "s-grand" }._id)

            val histSubs = db.yiqi.subsQueries.selectForTask(tHistoricalUnlinked).executeAsList()
            assertEquals(listOf("s-historical"), histSubs.map { it.uuid })
            assertEquals(histSub, histSubs.single()._id)
            assertEquals(0L, histSubs.single().deleted)
        } finally {
            driver.close()
        }
    }

    @Test
    fun optionalProjectRecoveryOnlyRestoresSelectedRecordsAndRelinksExplicitTasks() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            val pKeep = ProjectActions.createProject(db, "保留项目", "", 0xFF4778E8L, uuid = "p-keep", nowMillis = now)!!
            val pWithTasks = ProjectActions.createProject(
                db, "随任务删除项目", "", 0xFF4778E8L, uuid = "p-del-tasks", nowMillis = now,
            )!!
            val coTask1 = ProjectActions.addMainTask(
                db, pWithTasks, "同批任务1", due = todayMorning, nowMillis = now, uuid = "t-co-1",
            )!!
            val coSub = ProjectActions.addSubtask(
                db, coTask1, "子任务", now, uuid = "s-co-1", priority = 2L,
            )!!
            val coTask2 = ProjectActions.addMainTask(
                db, pWithTasks, "同批任务2", due = null, nowMillis = now, uuid = "t-co-2",
            )!!
            val deleteAt1 = now + 10
            ProjectActions.deleteProject(db, pWithTasks, deleteTasks = true, nowMillis = deleteAt1)

            val pOther = ProjectActions.createProject(
                db, "另一个删除项目", "", 0xFF4778E8L, uuid = "p-other", nowMillis = now,
            )!!
            val otherTask = ProjectActions.addMainTask(
                db, pOther, "另一项目任务", due = tomorrowMorning, nowMillis = now, uuid = "t-other",
            )!!
            val deleteAt2 = now + 20
            ProjectActions.deleteProject(db, pOther, deleteTasks = true, nowMillis = deleteAt2)

            val pNoTasks = ProjectActions.createProject(
                db, "仅删项目", "", 0xFF4778E8L, uuid = "p-only", nowMillis = now,
            )!!
            val unlinkedTask = ProjectActions.addMainTask(
                db, pNoTasks, "被解绑的待办", priority = 3L, due = todayMorning,
                end = todayMorning + 3_600_000L, nowMillis = now, uuid = "t-unlinked",
            )!!
            val unlinkedSub = ProjectActions.addSubtask(
                db, unlinkedTask, "保留子任务", now, uuid = "s-unlinked", priority = 2L,
            )!!
            Reminds.replace(db, unlinkedTask, listOf(15), now)
            val deleteAtNoTasks = now + 30
            ProjectActions.deleteProject(db, pNoTasks, deleteTasks = false, nowMillis = deleteAtNoTasks)

            // 普通无归属待办（不得被自动推断归属）
            db.yiqi.tasksQueries.insertOneOff(
                "普通无归属", "", 0L, 0L, yesterdayMorning, tomorrowMorning, null, null, "t-free", now,
            )
            val freeTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-free").executeAsOne()

            // 只读诊断：列出全部软删项目、同墓碑任务数量与无归属存活待办；不修改任何数据
            val report = inspectProjectRecovery(db)
            assertEquals(1, report.aliveProjectCount)
            assertEquals(setOf("p-del-tasks", "p-other", "p-only"), report.deletedProjects.map { it.project.uuid }.toSet())
            assertEquals(2, report.deletedProjects.single { it.project.uuid == "p-del-tasks" }.coDeletedTaskCount)
            assertEquals(1, report.deletedProjects.single { it.project.uuid == "p-other" }.coDeletedTaskCount)
            assertEquals(0, report.deletedProjects.single { it.project.uuid == "p-only" }.coDeletedTaskCount)
            val unlinkedUuids = report.unlinkedAliveTasks.map { it.uuid }.toSet()
            assertTrue("t-unlinked" in unlinkedUuids)
            assertTrue("t-free" in unlinkedUuids)
            assertFalse("t-co-1" in unlinkedUuids)
            assertNull(db.yiqi.tasksQueries.selectTaskById(unlinkedTask).executeAsOne().project_id)
            assertNull(db.yiqi.tasksQueries.selectTaskById(freeTaskId).executeAsOne().project_id)

            // 仅恢复明确选中的 pWithTasks，并联动其同批任务；其他软删项目/任务不得被一并恢复
            val restored1 = restoreSelectedProjects(db, listOf(pWithTasks), restoreCoDeletedTasks = true, nowMillis = now + 100)
            assertEquals(1, restored1)
            val restoredProject = db.yiqi.projectsQueries.selectProjectById(pWithTasks).executeAsOne()
            assertEquals(0L, restoredProject.deleted)
            assertEquals("p-del-tasks", restoredProject.uuid)
            val restoredTask1 = db.yiqi.tasksQueries.selectTaskById(coTask1).executeAsOne()
            assertEquals(0L, restoredTask1.deleted)
            assertEquals(pWithTasks, restoredTask1.project_id)
            assertEquals("t-co-1", restoredTask1.uuid)
            val restoredTask2 = db.yiqi.tasksQueries.selectTaskById(coTask2).executeAsOne()
            assertEquals(0L, restoredTask2.deleted)
            assertEquals(pWithTasks, restoredTask2.project_id)
            assertEquals("t-co-2", restoredTask2.uuid)
            val restoredSub = db.yiqi.subsQueries.selectSubById(coSub).executeAsOne()
            assertEquals("s-co-1", restoredSub.uuid)
            assertEquals(2L, restoredSub.priority)

            assertEquals(deleteAt2, db.yiqi.projectsQueries.selectProjectById(pOther).executeAsOne().deleted)
            assertEquals(deleteAt2, db.yiqi.tasksQueries.selectTaskById(otherTask).executeAsOne().deleted)
            assertEquals(deleteAtNoTasks, db.yiqi.projectsQueries.selectProjectById(pNoTasks).executeAsOne().deleted)

            // 恢复另一项目时明确选择“仅恢复项目”：同批任务仍留在回收站
            val restored2 = restoreSelectedProjects(db, listOf(pOther), restoreCoDeletedTasks = false, nowMillis = now + 200)
            assertEquals(1, restored2)
            assertEquals(0L, db.yiqi.projectsQueries.selectProjectById(pOther).executeAsOne().deleted)
            assertEquals(deleteAt2, db.yiqi.tasksQueries.selectTaskById(otherTask).executeAsOne().deleted)
            assertTrue(db.yiqi.projectsQueries.selectProjectById(pNoTasks).executeAsOne().deleted != 0L)
            // 已存活项目再次请求恢复不会重复计数
            assertEquals(0, restoreSelectedProjects(db, listOf(pOther), restoreCoDeletedTasks = true, nowMillis = now + 250))

            val afterRestoreReport = inspectProjectRecovery(db)
            assertEquals(3, afterRestoreReport.aliveProjectCount)
            assertEquals(listOf("p-only"), afterRestoreReport.deletedProjects.map { it.project.uuid })
            assertEquals(0, afterRestoreReport.deletedProjects.single().coDeletedTaskCount)

            // 用户明确勾选一条无归属任务重新归属到指定存活项目；其他无归属任务保持原样
            val beforeUnlinked = db.yiqi.tasksQueries.selectTaskById(unlinkedTask).executeAsOne()
            val beforeReminders = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
                .filter { it.task == unlinkedTask }
            val relinkAt = now + 300
            val relinked = relinkSelectedTasksToProject(db, listOf(unlinkedTask), pKeep, relinkAt)
            assertEquals(1, relinked)
            val afterUnlinked = db.yiqi.tasksQueries.selectTaskById(unlinkedTask).executeAsOne()
            assertEquals(pKeep, afterUnlinked.project_id)
            assertEquals(relinkAt, afterUnlinked.updated_at)
            assertEquals(beforeUnlinked.uuid, afterUnlinked.uuid)
            assertEquals(beforeUnlinked.due, afterUnlinked.due)
            assertEquals(beforeUnlinked.end, afterUnlinked.end)
            assertEquals(beforeUnlinked.priority, afterUnlinked.priority)
            assertEquals(beforeUnlinked.created, afterUnlinked.created)
            assertEquals(beforeUnlinked.note, afterUnlinked.note)
            val afterSub = db.yiqi.subsQueries.selectSubById(unlinkedSub).executeAsOne()
            assertEquals("s-unlinked", afterSub.uuid)
            assertEquals(2L, afterSub.priority)
            assertEquals(0L, afterSub.deleted)
            val afterReminders = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
                .filter { it.task == unlinkedTask }
            assertEquals(beforeReminders.map { it.uuid to it.minutes }, afterReminders.map { it.uuid to it.minutes })
            assertEquals(listOf(15), Reminds.load(db, unlinkedTask))

            val freeBefore = db.yiqi.tasksQueries.selectTaskById(freeTaskId).executeAsOne()
            assertNull(freeBefore.project_id)
            // 目标项目不存在或已删除：返回 0 且不写入
            assertEquals(0, relinkSelectedTasksToProject(db, listOf(freeTaskId), pNoTasks, now + 400))
            assertEquals(0, relinkSelectedTasksToProject(db, listOf(freeTaskId), 999_999L, now + 500))
            val freeAfter = db.yiqi.tasksQueries.selectTaskById(freeTaskId).executeAsOne()
            assertNull(freeAfter.project_id)
            assertEquals(freeBefore.updated_at, freeAfter.updated_at)
        } finally {
            driver.close()
        }
    }

    private fun assertLayoutValid(layout: GraphLayoutResult) {
        assertTrue(layout.nodes.isNotEmpty())
        val byId = layout.nodes.associateBy { it.id }

        for (i in layout.nodes.indices) {
            val a = layout.nodes[i]
            assertTrue(a.x >= 0f && a.y >= 0f)
            assertTrue(a.x + a.width <= layout.canvasWidth + 0.01f)
            assertTrue(a.y + a.height <= layout.canvasHeight + 0.01f)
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
