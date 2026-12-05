@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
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
    fun cleanupLegacyProjectsUnassignsAndPreservesDataIdempotently() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            val pId = ProjectActions.createProject(db, "历史项目", "", 0xFF4778E8L, nowMillis = now)!!
            // 1. 有日期主任务 -> 保留为普通待办
            val tScheduled = ProjectActions.addMainTask(db, pId, "有日期主任务", due = todayMorning, nowMillis = now)!!
            // 2. 无日期但有子任务 -> 保留（自动出现在项目视图）
            val tWithSub = ProjectActions.addMainTask(db, pId, "带子任务主任务", due = null, nowMillis = now)!!
            ProjectActions.addSubtask(db, tWithSub, "子1", now)
            // 3. 无日期无子任务未完成 -> 安全退回想法
            val tOrphan = ProjectActions.addMainTask(db, pId, "无日期孤立任务", due = null, nowMillis = now)!!

            val cleaned = cleanupLegacyProjects(db, now + 100)
            assertEquals(1, cleaned)
            assertTrue(db.yiqi.projectsQueries.selectAliveProjects().executeAsList().isEmpty())

            val scheduledRow = db.yiqi.tasksQueries.selectTaskById(tScheduled).executeAsOne()
            assertEquals(0L, scheduledRow.deleted)
            assertNull(scheduledRow.project_id)

            val subTaskRow = db.yiqi.tasksQueries.selectTaskById(tWithSub).executeAsOne()
            assertEquals(0L, subTaskRow.deleted)
            assertNull(subTaskRow.project_id)

            val orphanRow = db.yiqi.tasksQueries.selectTaskById(tOrphan).executeAsOne()
            assertTrue(orphanRow.deleted != 0L)
            assertTrue(db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().any { it.content == "无日期孤立任务" })

            // 再次运行幂等返回 0
            assertEquals(0, cleanupLegacyProjects(db, now + 200))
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
