package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 项目域纯计算层（双端共用）：
 * - 加权进度口径：每条未删除主任务权重 1.0——`done != 0` 计 1.0；未完成且有子任务按 `doneSubs / totalSubs`；
 *   未完成且无子任务计 0.0；项目总进度 = sum(贡献) / totalTasks；
 * - 排序：项目按「置顶 → sort → created 倒序」，主任务按「完成态 → sort → 排期 → _id」。
 */
@OptIn(ExperimentalTime::class)
object ProjectMath {

    /** projects.status：进行中 / 已完成 / 已归档。 */
    object ProjectStatus {
        const val ACTIVE = 0L
        const val COMPLETED = 1L
        const val ARCHIVED = 2L
    }

    /** 单项目详情过滤条。 */
    enum class TaskFilter { ALL, ACTIVE, UNSCHEDULED, SCHEDULED, DONE }

    data class MainTaskSummary(
        val task: Tasks,
        val totalSubs: Int,
        val doneSubs: Int,
        /** 该主任务对项目进度的贡献权重（0.0..1.0）。 */
        val contribution: Float,
        val scheduled: Boolean,
        val overdue: Boolean,
        val allSubsDone: Boolean,
    )

    data class ProjectSummary(
        val project: Projects,
        val totalTasks: Int,
        val doneTasks: Int,
        val totalSubs: Int,
        val doneSubs: Int,
        val progress: Float,
        val overdueCount: Int,
        val unscheduledCount: Int,
        val scheduledCount: Int,
        val allSubsDoneTasks: Int,
        val tasks: List<MainTaskSummary>,
    )

    fun taskContribution(task: Tasks, totalSubs: Int, doneSubs: Int): Float = when {
        task.done != 0L -> 1f
        totalSubs > 0 -> doneSubs.toFloat() / totalSubs
        else -> 0f
    }

    /**
     * 汇总单个项目：
     * [tasks] 为该项目全部未删除主任务，[subsByTask] 为各主任务名下未删除子任务。
     */
    fun summarizeProject(
        project: Projects,
        tasks: List<Tasks>,
        subsByTask: Map<Long, List<Subs>>,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        nowMillis: Long,
    ): ProjectSummary {
        val summaries = ArrayList<MainTaskSummary>(tasks.size)
        var totalSubs = 0
        var doneSubs = 0
        var doneTasks = 0
        var overdueCount = 0
        var unscheduledCount = 0
        var scheduledCount = 0
        var allSubsDoneTasks = 0

        val todayStart = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
            .atStartOfDayIn(zone).toEpochMilliseconds()

        for (t in sortProjectTasks(tasks)) {
            val subs = subsByTask[t._id].orEmpty()
            val tTotal = subs.size
            val tDone = subs.count { it.done != 0L }
            totalSubs += tTotal
            doneSubs += tDone
            if (t.done != 0L) doneTasks++
            val scheduled = t.due != null
            // 与 TaskGrouper 保持同一逾期口径：COALESCE(end, due) 的自然日早于今天 0 点
            val deadline = t.end?.takeIf { it > 0L } ?: t.due
            val overdue = t.done == 0L && deadline != null && deadline > 0L && deadline < todayStart
            if (scheduled) scheduledCount++ else unscheduledCount++
            if (overdue) overdueCount++
            val allDone = tTotal > 0 && tDone == tTotal
            if (allDone) allSubsDoneTasks++
            summaries += MainTaskSummary(
                task = t,
                totalSubs = tTotal,
                doneSubs = tDone,
                contribution = taskContribution(t, tTotal, tDone),
                scheduled = scheduled,
                overdue = overdue,
                allSubsDone = allDone,
            )
        }

        val progress = if (tasks.isEmpty()) {
            if (project.status == ProjectStatus.COMPLETED) 1f else 0f
        } else {
            summaries.sumOf { it.contribution.toDouble() }.toFloat() / tasks.size
        }

        return ProjectSummary(
            project = project,
            totalTasks = tasks.size,
            doneTasks = doneTasks,
            totalSubs = totalSubs,
            doneSubs = doneSubs,
            progress = progress,
            overdueCount = overdueCount,
            unscheduledCount = unscheduledCount,
            scheduledCount = scheduledCount,
            allSubsDoneTasks = allSubsDoneTasks,
            tasks = summaries,
        )
    }

    /** 项目排序：pin 倒序 → sort 升序 → created 倒序。 */
    fun sortProjects(projects: List<Projects>): List<Projects> =
        projects.sortedWith(
            compareByDescending<Projects> { it.pin }
                .thenBy { it.sort }
                .thenByDescending { it.created }
                .thenBy { it._id },
        )

    /** 主任务排序：done 升序 → sort 升序 → 待排期殿后 → due 升序 → _id 升序。 */
    fun sortProjectTasks(tasks: List<Tasks>): List<Tasks> =
        tasks.sortedWith(
            compareBy<Tasks> { it.done != 0L }
                .thenBy { it.sort }
                .thenBy { it.due == null }
                .thenBy { it.due ?: Long.MAX_VALUE }
                .thenBy { it._id },
        )

    fun filterTasks(tasks: List<Tasks>, filter: TaskFilter): List<Tasks> = when (filter) {
        TaskFilter.ALL -> tasks
        TaskFilter.ACTIVE -> tasks.filter { it.done == 0L }
        TaskFilter.UNSCHEDULED -> tasks.filter { it.done == 0L && it.due == null }
        TaskFilter.SCHEDULED -> tasks.filter { it.due != null }
        TaskFilter.DONE -> tasks.filter { it.done != 0L }
    }
}
