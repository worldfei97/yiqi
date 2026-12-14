@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/**
 * 项目加权进度口径（双端共用）：
 * - 每条未删除主任务权重 1.0：done != 0 计 1.0；未完成且有子任务按 doneSubs/totalSubs；未完成且无子任务计 0.0；
 * - 项目总进度 = sum(贡献) / totalTasks（无主任务 0f）；
 * - 排序：项目 pin DESC → sort ASC → created DESC；主任务 done ASC → sort ASC → 待排期殿后 → due ASC → _id ASC。
 */
class ProjectMathTest {

    private val now = 1_800_000_000_000L
    private val zone = TimeZone.UTC

    private fun project(
        _id: Long = 1L,
        pin: Long = 0L,
        sort: Long = 0L,
        created: Long = now,
        status: Long = ProjectMath.ProjectStatus.ACTIVE,
    ) = Projects(
        _id = _id, title = "项目$_id", description = "", color = 0xFF4778E8L, icon = 0L,
        target_date = null, status = status, pin = pin, sort = sort, created = created,
        deleted = 0L, uuid = "p-$_id", updated_at = now, default_view = ProjectMath.ProjectView.LIST,
    )

    private fun task(
        _id: Long,
        done: Long = 0L,
        due: Long? = null,
        sort: Long = 0L,
        projectId: Long? = 1L,
    ) = Tasks(
        _id = _id, title = "任务$_id", done = done, created = now, due = due, remind = null,
        note = "", priority = 0L, private_ = 0L, series = null, slot = null, completed = null,
        list_id = null, end = null, deleted = 0L, project_id = projectId, sort = sort,
        uuid = "t-$_id", updated_at = now, exec_status = if (done != 0L) 3L else 0L, follow_up_date = null,
    )

    private fun sub(_id: Long, taskId: Long, done: Boolean, sort: Long = 0L) = Subs(
        _id = _id, task = taskId, parent_id = null, title = "子$_id", done = if (done) 1L else 0L,
        priority = 0L, sort = sort, deleted = 0L, uuid = "s-$_id", updated_at = now,
    )

    @Test fun `加权进度-完成计满权`() {
        val summary = ProjectMath.summarizeProject(
            project(1), listOf(task(1, done = 1L)), emptyMap(), zone, now,
        )
        assertEquals(1f, summary.progress)
        assertEquals(1, summary.doneTasks)
    }

    @Test fun `主任务进度与子任务进度分离-未完成主任务不给项目进度加分`() {
        val subs = listOf(sub(1, 10, true), sub(2, 10, true), sub(3, 10, false), sub(4, 10, false))
        val summary = ProjectMath.summarizeProject(
            project(1), listOf(task(10)), mapOf(10L to subs), zone, now,
        )
        assertEquals(0f, summary.progress, "项目总进度按已完成主任务数 / 有效主任务总数计算")
        assertEquals(0.5f, summary.subtaskProgress)
        assertEquals(4, summary.totalSubs)
        assertEquals(2, summary.doneSubs)
        assertEquals(0, summary.allSubsDoneTasks, "未勾完不应计入全完成提示")
        assertEquals(1, summary.openTasks)
        assertEquals(false, summary.allMainTasksDone)
    }

    @Test fun `加权进度-未完成无子任务计零`() {
        val summary = ProjectMath.summarizeProject(
            project(1), listOf(task(1), task(2, done = 1L)), emptyMap(), zone, now,
        )
        assertEquals(0.5f, summary.progress)
    }

    @Test fun `混合多任务汇总-总进度只看主任务且子任务进度独立`() {
        // 任务A：已完成；任务B：2/4 子任务但主任务未完成；任务C：未完成无子任务
        val subs = mapOf(20L to listOf(sub(1, 20, true), sub(2, 20, true), sub(3, 20, false), sub(4, 20, false)))
        val summary = ProjectMath.summarizeProject(
            project(1),
            listOf(task(10, done = 1L), task(20), task(30)),
            subs, zone, now,
        )
        assertEquals(3, summary.totalTasks)
        assertEquals(1, summary.doneTasks)
        assertTrue(kotlin.math.abs(summary.progress - (1f / 3f)) < 1e-6f)
        assertEquals(0.5f, summary.subtaskProgress)
        assertEquals(4, summary.totalSubs)
        assertEquals(2, summary.doneSubs)
        assertEquals(2, summary.openTasks)
        assertFalse(summary.allMainTasksDone)
    }

    @Test fun `加权进度-空项目零进度且已完成项目满进度`() {
        assertEquals(0f, ProjectMath.summarizeProject(project(1), emptyList(), emptyMap(), zone, now).progress)
        val completed = project(1, status = ProjectMath.ProjectStatus.COMPLETED)
        assertEquals(1f, ProjectMath.summarizeProject(completed, emptyList(), emptyMap(), zone, now).progress)
    }

    @Test fun `子任务全勾选不强制完成主任务但给出提示`() {
        val subs = listOf(sub(1, 10, true), sub(2, 10, true))
        val summary = ProjectMath.summarizeProject(
            project(1), listOf(task(10)), mapOf(10L to subs), zone, now,
        )
        val s = summary.tasks.single()
        assertEquals(0L, s.task.done, "子任务全勾选不得自动置 done")
        assertTrue(s.allSubsDone)
        assertEquals(1, summary.allSubsDoneTasks)
    }

    @Test fun `逾期与排期边界`() {
        val yesterdayDue = now - 86_400_000L
        val earlierTodayDue = now - 1000L
        val tasks = listOf(
            task(1, due = yesterdayDue),                // 昨天截止 → 逾期
            task(2, due = earlierTodayDue),             // 今天已过点 → 当天不算逾期（与 TaskGrouper 同口径）
            task(3, due = yesterdayDue).copy(end = now + 3600_000L), // 昨天开始、今天结束 → 不逾期
            task(4),                                    // 待排期
            task(5, done = 1L, due = yesterdayDue),     // 已完成不逾期
        )
        val summary = ProjectMath.summarizeProject(project(1), tasks, emptyMap(), zone, now)
        assertEquals(1, summary.overdueCount)
        assertEquals(1, summary.unscheduledCount)
        assertEquals(4, summary.scheduledCount)
        assertTrue(summary.tasks.first { it.task._id == 1L }.overdue)
        assertFalse(summary.tasks.first { it.task._id == 2L }.overdue)
        assertFalse(summary.tasks.first { it.task._id == 3L }.overdue)
        assertFalse(summary.tasks.first { it.task._id == 5L }.overdue)
    }

    @Test fun `主任务排序-完成殿后-待排期再殿后`() {
        val tasks = listOf(
            task(1, due = now),           // sort 0 已排期
            task(2, sort = 1L),           // sort 1 待排期
            task(3, done = 1L),           // 已完成
            task(4, sort = 0L, due = now - 1), // sort 0 已排期（更早）
        )
        val sorted = ProjectMath.sortProjectTasks(tasks)
        assertEquals(listOf(4L, 1L, 2L, 3L), sorted.map { it._id })
    }

    @Test fun `项目排序-置顶优先-sort升序-created倒序`() {
        val projects = listOf(
            project(1, sort = 2L, created = 100L),
            project(2, pin = 1L, sort = 9L, created = 50L),
            project(3, sort = 1L, created = 100L),
            project(4, pin = 1L, sort = 3L, created = 60L),
            project(5, sort = 1L, created = 200L),
        )
        assertEquals(listOf(4L, 2L, 5L, 3L, 1L), ProjectMath.sortProjects(projects).map { it._id })
    }

    @Test fun `筛选边界-未完成含待排期与逾期-已完成独立`() {
        val tasks = listOf(
            task(1, due = now - 1L),
            task(2),
            task(3, done = 1L),
        )
        assertEquals(listOf(1L, 2L), ProjectMath.filterTasks(tasks, ProjectMath.TaskFilter.ACTIVE).map { it._id })
        assertEquals(listOf(2L), ProjectMath.filterTasks(tasks, ProjectMath.TaskFilter.UNSCHEDULED).map { it._id })
        assertEquals(listOf(1L), ProjectMath.filterTasks(tasks, ProjectMath.TaskFilter.SCHEDULED).map { it._id })
        assertEquals(listOf(3L), ProjectMath.filterTasks(tasks, ProjectMath.TaskFilter.DONE).map { it._id })
        assertEquals(3, ProjectMath.filterTasks(tasks, ProjectMath.TaskFilter.ALL).size)
    }

    @Test fun `逾期判断使用本地自然日边界并兼容旧end为0`() {
        val ny = TimeZone.of("America/New_York")
        fun nyMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
            LocalDateTime(year, month, day, hour, minute).toInstant(ny).toEpochMilliseconds()
        // 2026-03-08 是纽约夏令时春跳日（23 小时）
        val dstNow = nyMs(2026, 3, 8, 0, 30)
        val tasks = listOf(
            task(1, due = nyMs(2026, 3, 7, 23, 30)), // 跨天逾期
            task(2, due = nyMs(2026, 3, 8, 0, 15)), // 今天凌晨，不逾期
            task(3, due = nyMs(2026, 3, 7, 23, 0)).copy(end = nyMs(2026, 3, 8, 1, 0)), // 结束跨到今天，不逾期
            task(4, due = nyMs(2026, 3, 7, 23, 30)).copy(end = 0L), // end=0 兼容按 due 判定，逾期
            task(5, done = 1L, due = nyMs(2026, 3, 7, 23, 30)), // 已完成不逾期
        )
        val summary = ProjectMath.summarizeProject(project(1), tasks, emptyMap(), ny, dstNow)
        assertEquals(2, summary.overdueCount)
        assertTrue(summary.tasks.first { it.task._id == 1L }.overdue)
        assertFalse(summary.tasks.first { it.task._id == 2L }.overdue)
        assertFalse(summary.tasks.first { it.task._id == 3L }.overdue)
        assertTrue(summary.tasks.first { it.task._id == 4L }.overdue)
        assertFalse(summary.tasks.first { it.task._id == 5L }.overdue)
    }
}
