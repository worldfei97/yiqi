@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 待办分组口径（两端共用）：逾期（COALESCE(end,due) 的自然日早于今天）→ 今天 → 明天
 * → 未来 7 天 → 计划 → 无日期 → 已完成。组内排序：未完成优先 → 优先级降序 → 时间升序。
 */
object TaskGrouper {

    enum class PlanQuadrant(
        val priorityValue: Long,
        val title: String,
        val shortTitle: String,
        val subtitle: String,
    ) {
        HIGH(3L, "高优先级计划", "高计划", "重要且优先推进"),
        MEDIUM(2L, "中优先级计划", "中计划", "稳步安排与跟进"),
        LOW(0L, "低优先级计划", "低计划", "常规与弹性安排"),
    }

    data class PlanQuadrantBucket(
        val quadrant: PlanQuadrant,
        val tasks: List<io.github.wufei.yiqi.db.Tasks>,
    )

    enum class TodayGroupMode { TIME, PROJECT, PRIORITY }

    enum class CompletionFilter { ALL, INCOMPLETE, COMPLETED }

    data class TaskFilterSpec(
        val projectId: Long? = null,
        val onlyNoProject: Boolean = false,
        val priority: Long? = null,
        val onlyWithReminders: Boolean = false,
        val onlyWithSubtasks: Boolean = false,
        val completionFilter: CompletionFilter = CompletionFilter.ALL,
    ) {
        val isDefault: Boolean
            get() = projectId == null && !onlyNoProject && priority == null &&
                !onlyWithReminders && !onlyWithSubtasks && completionFilter == CompletionFilter.ALL
    }

    data class TaskSection(
        val key: String,
        val title: String,
        val tasks: List<Tasks>,
        val collapsible: Boolean = true,
        val defaultCollapsed: Boolean = false,
        val targetDate: LocalDate? = null,
    )

    fun quadrantOf(priority: Long): PlanQuadrant = when (priority) {
        3L -> PlanQuadrant.HIGH
        2L -> PlanQuadrant.MEDIUM
        else -> PlanQuadrant.LOW
    }

    /**
     * 「计划」三象限分桶（两端共用）：
     * 口径与 group("plan") / counts()["plan"] 完全一致：未删除、未完成、有日期且截止时间 >= 明天 0 点；
     * 固定返回 [HIGH, MEDIUM, LOW] 三个分桶（空桶保留），桶内按开始时间升序、id 升序排列。
     */
    fun planQuadrants(
        tasks: List<io.github.wufei.yiqi.db.Tasks>,
        zone: TimeZone,
        nowMillis: Long,
    ): List<PlanQuadrantBucket> {
        val tomorrowStart = TaskTime.dayAnchors(zone, nowMillis).tomorrowStart
        fun deadline(t: io.github.wufei.yiqi.db.Tasks): Long =
            TaskTime.deadlineOf(t.due, t.end) ?: 0L
        val alive = tasks.filter {
            it.deleted == 0L && it.done == 0L && it.due != null && deadline(it) >= tomorrowStart
        }.sortedWith(compareBy<io.github.wufei.yiqi.db.Tasks> { it.due ?: Long.MAX_VALUE }.thenBy { it._id })
        val byQuadrant = alive.groupBy { quadrantOf(it.priority) }
        return listOf(PlanQuadrant.HIGH, PlanQuadrant.MEDIUM, PlanQuadrant.LOW).map { q ->
            PlanQuadrantBucket(q, byQuadrant[q].orEmpty())
        }
    }

    fun group(
        tasks: List<io.github.wufei.yiqi.db.Tasks>,
        listKey: String,
        zone: TimeZone,
        nowMillis: Long,
    ): List<Pair<String, List<io.github.wufei.yiqi.db.Tasks>>> {
        val anchors = TaskTime.dayAnchors(zone, nowMillis)
        val todayStart = anchors.todayStart
        val tomorrowStart = anchors.tomorrowStart
        val dayAfter = anchors.dayAfterTomorrowStart
        val weekEnd = anchors.weekEnd

        /** 旧数据（含桌面端内联快速添加）可能把「无结束时间」写成 0，统一按没有 end 处理。 */
        fun deadline(t: io.github.wufei.yiqi.db.Tasks): Long =
            TaskTime.deadlineOf(t.due, t.end) ?: 0L

        val alive = when (listKey) {
            // 无日期桶：未完成且没定日子（Android 待办域的五条固定视图之一）
            "nodate" -> tasks.filter { it.done == 0L && it.due == null }
            // inbox/list: 为桌面端遗留口径（Android 已改为想法域 + 无日期桶）
            "inbox" -> tasks.filter { it.list_id == null }
            "today" -> tasks.filter { it.done == 0L && it.due != null && deadline(it) < tomorrowStart }
            "week" -> tasks.filter { it.done == 0L && it.due != null && deadline(it) < weekEnd }
            "plan" -> tasks.filter { it.done == 0L && it.due != null && deadline(it) >= tomorrowStart }
            "done" -> tasks.filter { it.done != 0L }
            else -> {
                val id = listKey.removePrefix("list:").toLongOrNull()
                tasks.filter { it.list_id == id }
            }
        }

        val notDone = alive.filter { it.done == 0L }.sortedWith(
            compareByDescending<io.github.wufei.yiqi.db.Tasks> { it.priority }.thenBy { it.due ?: Long.MAX_VALUE }
        )
        val done = alive.filter { it.done != 0L }.sortedByDescending { it.completed ?: 0L }

        val g = linkedMapOf(
            "逾期" to notDone.filter { it.due != null && deadline(it) > 0 && deadline(it) < todayStart },
            "今天" to notDone.filter { it.due != null && deadline(it) in todayStart until tomorrowStart },
            "明天" to notDone.filter { it.due != null && deadline(it) in tomorrowStart until dayAfter },
            "未来 7 天" to notDone.filter { it.due != null && deadline(it) in dayAfter until weekEnd },
            "计划" to notDone.filter { it.due != null && deadline(it) >= weekEnd },
            "无日期" to notDone.filter { it.due == null },
            "已完成" to done,
        )
        return g.filter { it.value.isNotEmpty() }.map { it.key to it.value }
    }

    /**
     * 抽屉固定视图的数量徽标（两端共用）。调用方先滤掉软删。
     * 口径与 group 的 alive 集一致：今天/最近7天/计划只数未完成（负担指示），
     * 无日期数未定日子的未完成，inbox 为桌面遗留口径，已完成数完成态。
     */
    fun counts(
        tasks: List<io.github.wufei.yiqi.db.Tasks>,
        zone: TimeZone,
        nowMillis: Long,
    ): Map<String, Int> {
        val anchors = TaskTime.dayAnchors(zone, nowMillis)
        val tomorrowStart = anchors.tomorrowStart
        val weekEnd = anchors.weekEnd
        fun deadline(t: io.github.wufei.yiqi.db.Tasks): Long =
            TaskTime.deadlineOf(t.due, t.end) ?: 0L
        return linkedMapOf(
            "nodate" to tasks.count { it.done == 0L && it.due == null },
            "inbox" to tasks.count { it.list_id == null && it.done == 0L },
            "today" to tasks.count { it.done == 0L && it.due != null && deadline(it) < tomorrowStart },
            "week" to tasks.count { it.done == 0L && it.due != null && deadline(it) < weekEnd },
            "plan" to tasks.count { it.done == 0L && it.due != null && deadline(it) >= tomorrowStart },
            "done" to tasks.count { it.done != 0L },
        )
    }

    // ------------------------------------------------------------------
    // Phase 4：今天 5 分区 / 分组切换 / 组合筛选 / 未来 7 天
    // ------------------------------------------------------------------

    private fun normalizePriority(priority: Long): Long = when (priority) {
        3L -> 3L
        2L -> 2L
        else -> 0L
    }

    private fun deadlineTasks(t: Tasks): Long = TaskTime.deadlineOf(t.due, t.end) ?: 0L

    /** 组合筛选（纯函数）；总是忽略软删记录，priority 将历史 1 归并到 0。 */
    fun filterTasks(
        tasks: List<Tasks>,
        spec: TaskFilterSpec,
        reminderTaskIds: Set<Long>,
        subtaskTaskIds: Set<Long>,
    ): List<Tasks> {
        return tasks.filter { t ->
            if (t.deleted != 0L) return@filter false
            if (spec.onlyNoProject) {
                if (t.project_id != null) return@filter false
            } else if (spec.projectId != null) {
                if (t.project_id != spec.projectId) return@filter false
            }
            if (spec.priority != null && normalizePriority(t.priority) != normalizePriority(spec.priority)) {
                return@filter false
            }
            if (spec.onlyWithReminders && t._id !in reminderTaskIds) return@filter false
            if (spec.onlyWithSubtasks && t._id !in subtaskTaskIds) return@filter false
            when (spec.completionFilter) {
                CompletionFilter.ALL -> Unit
                CompletionFilter.INCOMPLETE -> if (t.done != 0L) return@filter false
                CompletionFilter.COMPLETED -> if (t.done == 0L) return@filter false
            }
            true
        }
    }

    /** 是否为「今日定时安排」：存在有效结束时间，或开始时间不是默认 09:00。 */
    fun isTimedTodayTask(task: Tasks, zone: TimeZone): Boolean {
        val due = task.due ?: return false
        val end = task.end
        if (end != null && end > due) return true
        val local = Instant.fromEpochMilliseconds(due).toLocalDateTime(zone)
        return local.hour != 9 || local.minute != 0
    }

    /** 今天视图分区：TIME 为默认 5 分区，PROJECT / PRIORITY 为分组切换；各分区严格互斥。 */
    fun todaySections(
        tasks: List<Tasks>,
        projectsById: Map<Long, Projects>,
        focusTaskIds: List<Long>,
        groupMode: TodayGroupMode,
        zone: TimeZone,
        nowMillis: Long,
    ): List<TaskSection> {
        val anchors = TaskTime.dayAnchors(zone, nowMillis)
        val todayStart = anchors.todayStart
        val tomorrowStart = anchors.tomorrowStart
        val alive = tasks.filter { it.deleted == 0L }
        val activeTodayPool = alive.filter {
            it.done == 0L && it.due != null && deadlineTasks(it) < tomorrowStart
        }
        val completedTodayPool = alive.filter {
            it.done != 0L && (it.completed ?: 0L) in todayStart until tomorrowStart
        }.sortedWith(
            compareByDescending<Tasks> { it.completed ?: 0L }.thenBy { it._id },
        )

        val sections = ArrayList<TaskSection>()
        when (groupMode) {
            TodayGroupMode.TIME -> {
                val activeById = activeTodayPool.associateBy { it._id }
                val focusTasks = focusTaskIds.distinct().take(3).mapNotNull { activeById[it] }
                val focusIdSet = focusTasks.map { it._id }.toSet()
                val remaining = activeTodayPool.filterNot { it._id in focusIdSet }

                val overdue = remaining.filter { deadlineTasks(it) < todayStart }.sortedWith(
                    compareBy<Tasks> { it.due ?: Long.MAX_VALUE }
                        .thenByDescending { it.priority }
                        .thenBy { it._id },
                )
                val notOverdue = remaining.filter { deadlineTasks(it) >= todayStart }
                val timed = notOverdue.filter { isTimedTodayTask(it, zone) }.sortedWith(
                    compareBy<Tasks> { it.due ?: Long.MAX_VALUE }
                        .thenByDescending { it.priority }
                        .thenBy { it._id },
                )
                val other = notOverdue.filterNot { isTimedTodayTask(it, zone) }.sortedWith(
                    compareByDescending<Tasks> { it.priority }
                        .thenBy { it.due ?: Long.MAX_VALUE }
                        .thenBy { it._id },
                )

                if (overdue.isNotEmpty()) {
                    sections += TaskSection(
                        key = "overdue",
                        title = "逾期",
                        tasks = overdue,
                        collapsible = true,
                        defaultCollapsed = false,
                    )
                }
                if (focusTasks.isNotEmpty()) {
                    sections += TaskSection(
                        key = "focus",
                        title = "今日重点",
                        tasks = focusTasks,
                        collapsible = false,
                        defaultCollapsed = false,
                    )
                }
                if (timed.isNotEmpty()) {
                    sections += TaskSection(
                        key = "timed",
                        title = "今日定时安排",
                        tasks = timed,
                        collapsible = false,
                        defaultCollapsed = false,
                    )
                }
                if (other.isNotEmpty()) {
                    sections += TaskSection(
                        key = "other",
                        title = "今日其他待办",
                        tasks = other,
                        collapsible = false,
                        defaultCollapsed = false,
                    )
                }
                if (completedTodayPool.isNotEmpty()) {
                    sections += TaskSection(
                        key = "done",
                        title = "今日已完成",
                        tasks = completedTodayPool,
                        collapsible = true,
                        defaultCollapsed = true,
                    )
                }
            }

            TodayGroupMode.PROJECT -> {
                val grouped = activeTodayPool.groupBy { task ->
                    task.project_id?.takeIf { it in projectsById }
                }
                val activeProjects = grouped.keys.filterNotNull().mapNotNull { projectsById[it] }
                for (project in ProjectMath.sortProjects(activeProjects)) {
                    val projectTasks = grouped[project._id].orEmpty().sortedWith(
                        compareBy<Tasks> { it.due ?: Long.MAX_VALUE }
                            .thenByDescending { it.priority }
                            .thenBy { it._id },
                    )
                    if (projectTasks.isNotEmpty()) {
                        sections += TaskSection(
                            key = "project:${project._id}",
                            title = project.title,
                            tasks = projectTasks,
                            collapsible = true,
                            defaultCollapsed = false,
                        )
                    }
                }
                val noProject = grouped[null].orEmpty().sortedWith(
                    compareBy<Tasks> { it.due ?: Long.MAX_VALUE }
                        .thenByDescending { it.priority }
                        .thenBy { it._id },
                )
                if (noProject.isNotEmpty()) {
                    sections += TaskSection(
                        key = "no_project",
                        title = "无所属项目",
                        tasks = noProject,
                        collapsible = true,
                        defaultCollapsed = false,
                    )
                }
                if (completedTodayPool.isNotEmpty()) {
                    sections += TaskSection(
                        key = "done",
                        title = "今日已完成",
                        tasks = completedTodayPool,
                        collapsible = true,
                        defaultCollapsed = true,
                    )
                }
            }

            TodayGroupMode.PRIORITY -> {
                val grouped = activeTodayPool.groupBy { normalizePriority(it.priority) }
                val buckets = listOf(
                    Triple(3L, "priority:high", "高优先级"),
                    Triple(2L, "priority:medium", "中优先级"),
                    Triple(0L, "priority:low", "低优先级"),
                )
                for ((prio, key, title) in buckets) {
                    val bucketTasks = grouped[prio].orEmpty().sortedWith(
                        compareBy<Tasks> { it.due ?: Long.MAX_VALUE }.thenBy { it._id },
                    )
                    if (bucketTasks.isNotEmpty()) {
                        sections += TaskSection(
                            key = key,
                            title = title,
                            tasks = bucketTasks,
                            collapsible = true,
                            defaultCollapsed = false,
                        )
                    }
                }
                if (completedTodayPool.isNotEmpty()) {
                    sections += TaskSection(
                        key = "done",
                        title = "今日已完成",
                        tasks = completedTodayPool,
                        collapsible = true,
                        defaultCollapsed = true,
                    )
                }
            }
        }
        return sections
    }

    /** 未来 7 天视图：逾期单独首组，随后今天及未来 6 个自然日；第 8 天及更远期不纳入。 */
    fun next7DaysSections(
        tasks: List<Tasks>,
        zone: TimeZone,
        nowMillis: Long,
        includeEmptyDays: Boolean = false,
    ): List<TaskSection> {
        val anchors = TaskTime.dayAnchors(zone, nowMillis)
        val todayStart = anchors.todayStart
        val weekEnd = anchors.weekEnd
        val today = TaskTime.localDateOf(nowMillis, zone)
        val pool = tasks.filter {
            it.deleted == 0L && it.done == 0L && it.due != null && deadlineTasks(it) < weekEnd
        }
        val sections = ArrayList<TaskSection>()
        val overdue = pool.filter { deadlineTasks(it) < todayStart }.sortedWith(
            compareBy<Tasks> { it.due ?: Long.MAX_VALUE }
                .thenByDescending { it.priority }
                .thenBy { it._id },
        )
        if (overdue.isNotEmpty()) {
            sections += TaskSection(
                key = "overdue",
                title = "逾期",
                tasks = overdue,
                collapsible = true,
                defaultCollapsed = false,
                targetDate = null,
            )
        }
        val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
        for (offset in 0..6) {
            val day = today.plus(DatePeriod(days = offset))
            val dayStart = TaskTime.dayStartMillis(day, zone)
            val nextDayStart = TaskTime.dayStartMillis(day.plus(DatePeriod(days = 1)), zone)
            val dayTasks = pool.filter {
                val d = deadlineTasks(it)
                d >= todayStart && d in dayStart until nextDayStart
            }.sortedWith(
                compareBy<Tasks> { it.due ?: Long.MAX_VALUE }
                    .thenByDescending { it.priority }
                    .thenBy { it._id },
            )
            if (includeEmptyDays || dayTasks.isNotEmpty()) {
                val week = weekdays[day.dayOfWeek.ordinal]
                val month = day.monthNumber
                val dayOfMonth = day.dayOfMonth
                val title = when (offset) {
                    0 -> "今天 · ${month}月${dayOfMonth}日 $week"
                    1 -> "明天 · ${month}月${dayOfMonth}日 $week"
                    else -> "${month}月${dayOfMonth}日 $week"
                }
                sections += TaskSection(
                    key = "day:$day",
                    title = title,
                    tasks = dayTasks,
                    collapsible = true,
                    defaultCollapsed = false,
                    targetDate = day,
                )
            }
        }
        return sections
    }
}

typealias TodayGroupMode = TaskGrouper.TodayGroupMode
typealias CompletionFilter = TaskGrouper.CompletionFilter
typealias TaskFilterSpec = TaskGrouper.TaskFilterSpec
typealias TaskSection = TaskGrouper.TaskSection
