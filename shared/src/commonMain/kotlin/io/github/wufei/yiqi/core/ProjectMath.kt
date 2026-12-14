package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.TimeZone

/**
 * 项目域纯计算层（双端共用）：
 * - 进度口径（Phase 5.3 双端统一）：
 *   - 有效主任务 = 项目下全部未删除主任务（包含已排期与待规划主任务）；已删除主任务不计入；
 *   - 项目总体进度 = 已完成主任务数 / 有效主任务总数（子任务不重复计入总进度，空项目 0、已完成项目 1）；
 *   - 子任务进度单独以 `doneSubs / totalSubs`（`subtaskProgress`）展示；
 *   - 主任务自身 `contribution` 仅保留兼容字段：完成 1f / 未完成 0f；
 * - 排序：项目按「置顶 → sort → created 倒序」，主任务按「完成态 → sort → 排期 → _id」。
 */
object ProjectMath {

    /** projects.status：进行中 / 已完成 / 已归档。 */
    object ProjectStatus {
        const val ACTIVE = 0L
        const val COMPLETED = 1L
        const val ARCHIVED = 2L
    }

    /** 任务状态看板 4 状态：待处理 / 进行中 / 等待反馈 / 已完成。 */
    object TaskExecStatus {
        const val TODO = 0L
        const val IN_PROGRESS = 1L
        const val WAITING = 2L
        const val DONE = 3L

        /**
         * 归一化 `exec_status` 并强制与 `done` 一致：
         * - `done != 0` 强制 DONE；
         * - 否则仅允许 TODO / IN_PROGRESS / WAITING，非法值或 DONE 回退 TODO。
         */
        fun normalize(raw: Long, done: Long): Long {
            if (done != 0L) return DONE
            return when (raw) {
                TODO, IN_PROGRESS, WAITING -> raw
                else -> TODO
            }
        }
    }

    /** 项目默认视图标识。 */
    object ProjectView {
        const val LIST = "list"
        const val KANBAN = "kanban"
        const val CALENDAR = "calendar"
        const val PRIORITY = "priority"
        const val GRAPH = "graph"

        val ALL: List<String> = listOf(LIST, KANBAN, CALENDAR, PRIORITY, GRAPH)

        fun normalize(raw: String?): String {
            val value = raw?.trim()?.lowercase()
            return if (value != null && value in ALL) value else LIST
        }
    }

    /** 单项目详情过滤条。 */
    enum class TaskFilter { ALL, ACTIVE, UNSCHEDULED, SCHEDULED, DONE }

    data class MainTaskSummary(
        val task: Tasks,
        val totalSubs: Int,
        val doneSubs: Int,
        /** 兼容字段：仅代表主任务自身完成态（完成 1f / 未完成 0f），不再按子任务比例折算。 */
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
        /** 子任务独立进度：doneSubs / totalSubs（无子任务为 0f）。 */
        val subtaskProgress: Float = if (totalSubs == 0) 0f else doneSubs.toFloat() / totalSubs,
        /** 未完成有效主任务数。 */
        val openTasks: Int = (totalTasks - doneTasks).coerceAtLeast(0),
        /** 是否存在有效主任务且全部完成。 */
        val allMainTasksDone: Boolean = totalTasks > 0 && doneTasks == totalTasks,
        /** 下一项建议处理的主任务（选择规则见 [nextOpenTask]）。 */
        val nextTask: MainTaskSummary? = ProjectMath.nextOpenTask(tasks),
    )

    fun taskContribution(task: Tasks, totalSubs: Int, doneSubs: Int): Float =
        if (task.done != 0L) 1f else 0f

    /**
     * 选择下一项主任务：
     * - 仅考虑未完成且未删除的主任务；
     * - 有已排期（`due != null`）任务时，仅在其中取截止时间 `deadlineOf(due, end)` 最早者，
     *   同截止时间按 priority 降序 → sort 升序 → `_id` 升序；
     * - 若全部为待规划未完成任务，则按 priority 降序 → sort 升序 → `_id` 升序。
     */
    fun nextOpenTask(summaries: List<MainTaskSummary>): MainTaskSummary? {
        val open = summaries.filter { it.task.deleted == 0L && it.task.done == 0L }
        if (open.isEmpty()) return null
        val scheduled = open.filter { it.task.due != null }
        return if (scheduled.isNotEmpty()) {
            scheduled.sortedWith(
                compareBy<MainTaskSummary> { TaskTime.deadlineOf(it.task.due, it.task.end) ?: Long.MAX_VALUE }
                    .thenByDescending { priorityRank(it.task.priority) }
                    .thenBy { it.task.sort }
                    .thenBy { it.task._id },
            ).first()
        } else {
            open.sortedWith(
                compareByDescending<MainTaskSummary> { priorityRank(it.task.priority) }
                    .thenBy { it.task.sort }
                    .thenBy { it.task._id },
            ).first()
        }
    }

    private fun priorityRank(priority: Long): Long = when (priority) {
        3L -> 3L
        2L -> 2L
        else -> 0L
    }

    /**
     * 汇总单个项目（Phase 5.3 口径）：
     * 有效主任务 = 项目下全部未删除主任务（已删除主任务不计入）；子任务不重复计入总进度，
     * 而是单独通过 `subtaskProgress` 提供。[tasks] 允许传入未过滤列表（内部过滤 `deleted == 0`），
     * [subsByTask] 中各主任务名下也会过滤软删子任务。
     */
    fun summarizeProject(
        project: Projects,
        tasks: List<Tasks>,
        subsByTask: Map<Long, List<Subs>>,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        nowMillis: Long,
    ): ProjectSummary {
        val aliveTasks = tasks.filter { it.deleted == 0L }
        val summaries = ArrayList<MainTaskSummary>(aliveTasks.size)
        var totalSubs = 0
        var doneSubs = 0
        var doneTasks = 0
        var overdueCount = 0
        var unscheduledCount = 0
        var scheduledCount = 0
        var allSubsDoneTasks = 0

        val todayStart = TaskTime.dayBounds(zone, nowMillis).first

        for (t in sortProjectTasks(aliveTasks)) {
            val subs = subsByTask[t._id].orEmpty().filter { it.deleted == 0L }
            val tTotal = subs.size
            val tDone = subs.count { it.done != 0L }
            totalSubs += tTotal
            doneSubs += tDone
            if (t.done != 0L) doneTasks++
            val scheduled = t.due != null
            // 与 TaskGrouper 保持同一逾期口径：COALESCE(end, due) 的自然日早于今天 0 点
            val deadline = TaskTime.deadlineOf(t.due, t.end)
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

        val progress = if (aliveTasks.isEmpty()) {
            if (project.status == ProjectStatus.COMPLETED) 1f else 0f
        } else {
            doneTasks.toFloat() / aliveTasks.size
        }

        return ProjectSummary(
            project = project,
            totalTasks = aliveTasks.size,
            doneTasks = doneTasks,
            totalSubs = totalSubs,
            doneSubs = doneSubs,
            progress = progress,
            overdueCount = overdueCount,
            unscheduledCount = unscheduledCount,
            scheduledCount = scheduledCount,
            allSubsDoneTasks = allSubsDoneTasks,
            tasks = summaries,
            subtaskProgress = if (totalSubs == 0) 0f else doneSubs.toFloat() / totalSubs,
            openTasks = (aliveTasks.size - doneTasks).coerceAtLeast(0),
            allMainTasksDone = aliveTasks.isNotEmpty() && doneTasks == aliveTasks.size,
            nextTask = nextOpenTask(summaries),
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
