@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

enum class ProjectViewMode(val key: String, val label: String) {
    LIST(ProjectMath.ProjectView.LIST, "列表"),
    KANBAN(ProjectMath.ProjectView.KANBAN, "状态看板"),
    CALENDAR(ProjectMath.ProjectView.CALENDAR, "日历"),
    PRIORITY(ProjectMath.ProjectView.PRIORITY, "优先级"),
    GRAPH(ProjectMath.ProjectView.GRAPH, "连接图"),
    ;

    companion object {
        fun fromKey(raw: String?): ProjectViewMode {
            val key = ProjectMath.ProjectView.normalize(raw)
            return entries.firstOrNull { it.key == key } ?: LIST
        }
    }
}

/** 项目进度口径文本：空项目显示「暂无任务」，绝不显示误导性的 0%。 */
fun projectProgressText(totalTasks: Int, progress: Float): String =
    if (totalTasks <= 0) "暂无任务" else "${(progress.coerceIn(0f, 1f) * 100).toInt()}%"

enum class ProjectStatusFilter { ACTIVE, ALL, DONE }

enum class ProjectQuadrantMode { BY_PROJECT, BY_SUBTASK }

data class SubtaskNode(
    val sub: Subs,
    val depth: Int,
    val children: List<SubtaskNode>,
    val descendantCount: Int,
    val doneDescendantCount: Int,
)

data class ProjectTaskItem(
    val task: Tasks,
    val subs: List<Subs>,
    val subTree: List<SubtaskNode>,
    val doneSubs: Int,
    val totalSubs: Int,
    val progress: Float,
    val overdue: Boolean,
    val timeStatus: TaskTime.TaskTimeStatus,
    val allSubsDone: Boolean,
    val quadrant: TaskGrouper.PlanQuadrant,
)

data class ProjectQuadrantBucket(
    val quadrant: TaskGrouper.PlanQuadrant,
    val items: List<ProjectTaskItem>,
)

data class SubtaskQuadrantItem(
    val sub: Subs,
    val task: Tasks,
    val breadcrumb: List<String>,
    val depth: Int,
    val descendantCount: Int,
    val quadrant: TaskGrouper.PlanQuadrant,
)

data class SubtaskQuadrantBucket(
    val quadrant: TaskGrouper.PlanQuadrant,
    val items: List<SubtaskQuadrantItem>,
)

/**
 * 桌面端「有子任务即项目」纯计算层：
 * - 任何未删除且拥有 ≥ 1 条未删除子任务的待办，自动归入项目视图；
 * - 支持任意层级子任务树（parent_id）与子任务优先级（priority：3 高 / 2 中 / 0 低）；
 * - 独立于 Compose 运行时，便于 JVM 单测直接验证。
 */
object ProjectTaskModel {

    private fun dayBounds(zone: TimeZone, nowMillis: Long): Pair<Long, Long> =
        TaskTime.dayBounds(zone, nowMillis)

    private fun normalizedPriorityValue(p: Long): Long = when (p) {
        3L -> 3L
        2L -> 2L
        else -> 0L
    }

    fun isCompletedToday(task: Tasks, zone: TimeZone, nowMillis: Long): Boolean {
        if (task.done == 0L) return false
        val completedAt = task.completed ?: return false
        val (todayStart, tomorrowStart) = dayBounds(zone, nowMillis)
        return completedAt in todayStart until tomorrowStart
    }

    /**
     * 将同一待办下未删除的扁平子任务列表构造成多级树：
     * - 孤儿 parent_id（指向已删除/不存在的节点，或形成环的节点）安全回落为根节点（depth = 0），绝不丢数据；
     * - 同级按 sort ASC, _id ASC 排序。
     */
    private class SubtaskBuildFrame(
        val sub: Subs,
        val depth: Int,
        val children: List<Subs>,
        var nextChildIndex: Int = 0,
        val builtChildren: MutableList<SubtaskNode> = ArrayList(),
    )

    fun buildSubTree(subs: List<Subs>): List<SubtaskNode> {
        if (subs.isEmpty()) return emptyList()
        val sorted = subs.sortedWith(compareBy<Subs> { it.sort }.thenBy { it._id })
        val aliveIds = sorted.mapTo(HashSet()) { it._id }

        // 预先检测并断开潜在环，避免任何子任务成为孤岛
        val parentMap = HashMap<Long, Long?>()
        for (s in sorted) {
            val pid = s.parent_id
            parentMap[s._id] = if (pid != null && pid != s._id && pid in aliveIds) pid else null
        }

        // O(N) 三色状态记忆化：0/缺省=未访问，1=当前遍历栈中，2=无环，3=有环（或祖先入环）
        val cycleState = HashMap<Long, Int>()
        for (s in sorted) {
            if (cycleState[s._id] != null) continue
            val path = ArrayList<Long>()
            var cur: Long? = s._id
            while (cur != null && cycleState[cur] == null) {
                cycleState[cur] = 1
                path.add(cur)
                cur = parentMap[cur]
            }
            val outcome = when {
                cur == null -> 2
                cycleState[cur] == 2 -> 2
                else -> 3
            }
            for (id in path) cycleState[id] = outcome
        }

        val childrenByParent = HashMap<Long?, MutableList<Subs>>()
        val roots = ArrayList<Subs>()
        val safeRootIds = HashSet<Long>()
        for (s in sorted) {
            val pid = parentMap[s._id]
            if (pid == null || cycleState[s._id] == 3) {
                safeRootIds += s._id
                roots += s
            } else {
                childrenByParent.getOrPut(pid) { ArrayList() }.add(s)
            }
        }

        val visited = HashSet<Long>()
        fun frameFor(sub: Subs, depth: Int): SubtaskBuildFrame {
            visited += sub._id
            val rawChildren = childrenByParent[sub._id].orEmpty()
                .filter { it._id !in visited && it._id !in safeRootIds }
            return SubtaskBuildFrame(sub, depth, rawChildren)
        }

        // 严格迭代式后序遍历构树，自底向上汇总 children / descendantCount / doneDescendantCount
        val rootNodes = ArrayList<SubtaskNode>(roots.size)
        for (root in roots) {
            val stack = ArrayDeque<SubtaskBuildFrame>()
            stack.addLast(frameFor(root, 0))
            while (stack.isNotEmpty()) {
                val top = stack.last()
                if (top.nextChildIndex < top.children.size) {
                    val child = top.children[top.nextChildIndex++]
                    stack.addLast(frameFor(child, top.depth + 1))
                } else {
                    val descCount = top.builtChildren.sumOf { 1 + it.descendantCount }
                    val doneDescCount = top.builtChildren.sumOf {
                        (if (it.sub.done != 0L) 1 else 0) + it.doneDescendantCount
                    }
                    val node = SubtaskNode(
                        sub = top.sub,
                        depth = top.depth,
                        children = top.builtChildren,
                        descendantCount = descCount,
                        doneDescendantCount = doneDescCount,
                    )
                    stack.removeLast()
                    if (stack.isEmpty()) rootNodes += node else stack.last().builtChildren += node
                }
            }
        }
        return rootNodes
    }

    /** 按前序展开列表视图可见子任务节点（跳过已折叠分支的后代）。 */
    fun flattenVisibleSubTree(nodes: List<SubtaskNode>, collapsedSubIds: Set<Long>): List<SubtaskNode> {
        if (nodes.isEmpty()) return emptyList()
        val out = ArrayList<SubtaskNode>()
        val stack = ArrayDeque<SubtaskNode>()
        for (i in nodes.indices.reversed()) stack.addLast(nodes[i])
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            out += n
            if (n.sub._id !in collapsedSubIds && n.children.isNotEmpty()) {
                for (i in n.children.indices.reversed()) stack.addLast(n.children[i])
            }
        }
        return out
    }

    fun collect(
        tasks: List<Tasks>,
        subs: List<Subs>,
        zone: TimeZone,
        nowMillis: Long,
    ): List<ProjectTaskItem> {
        val subsByTask = subs
            .asSequence()
            .filter { it.deleted == 0L }
            .groupBy { it.task }
            .mapValues { (_, list) -> list.sortedWith(compareBy<Subs> { it.sort }.thenBy { it._id }) }

        return tasks
            .asSequence()
            .filter { it.deleted == 0L }
            .mapNotNull { task ->
                val taskSubs = subsByTask[task._id].orEmpty()
                if (taskSubs.isEmpty()) return@mapNotNull null
                val tree = buildSubTree(taskSubs)
                val totalSubs = taskSubs.size
                val doneSubs = taskSubs.count { it.done != 0L }
                val progress = if (task.done != 0L) 1f else doneSubs.toFloat() / totalSubs
                val timeStatus = TaskTime.classify(task.done != 0L, task.due, task.end, zone, nowMillis)
                val overdue = TaskTime.isCrossDayOverdue(task.done != 0L, task.due, task.end, zone, nowMillis)
                ProjectTaskItem(
                    task = task,
                    subs = taskSubs,
                    subTree = tree,
                    doneSubs = doneSubs,
                    totalSubs = totalSubs,
                    progress = progress,
                    overdue = overdue,
                    timeStatus = timeStatus,
                    allSubsDone = totalSubs > 0 && doneSubs == totalSubs,
                    quadrant = TaskGrouper.quadrantOf(task.priority),
                )
            }
            .sortedWith(
                compareBy<ProjectTaskItem> { it.task.done != 0L }
                    .thenByDescending { normalizedPriorityValue(it.task.priority) }
                    .thenBy { it.task.due == null }
                    .thenBy { it.task.due ?: Long.MAX_VALUE }
                    .thenBy { it.task._id },
            )
            .toList()
    }

    fun filter(
        items: List<ProjectTaskItem>,
        statusFilter: ProjectStatusFilter,
        query: String,
        zone: TimeZone,
        nowMillis: Long,
    ): List<ProjectTaskItem> {
        val q = query.trim()
        return items.filter { item ->
            val statusOk = when (statusFilter) {
                ProjectStatusFilter.ACTIVE -> item.task.done == 0L || isCompletedToday(item.task, zone, nowMillis)
                ProjectStatusFilter.ALL -> true
                ProjectStatusFilter.DONE -> item.task.done != 0L
            }
            if (!statusOk) return@filter false
            if (q.isEmpty()) return@filter true
            item.task.title.contains(q, ignoreCase = true) ||
                item.task.note.contains(q, ignoreCase = true) ||
                item.subs.any { it.title.contains(q, ignoreCase = true) }
        }
    }

    fun bucketByPriority(items: List<ProjectTaskItem>): List<ProjectQuadrantBucket> {
        val grouped = items.groupBy { it.quadrant }
        return listOf(
            TaskGrouper.PlanQuadrant.HIGH,
            TaskGrouper.PlanQuadrant.MEDIUM,
            TaskGrouper.PlanQuadrant.LOW,
        ).map { q -> ProjectQuadrantBucket(q, grouped[q].orEmpty()) }
    }

    fun bucketSubtasksByPriority(
        items: List<ProjectTaskItem>,
        focusedTaskId: Long? = null,
    ): List<SubtaskQuadrantBucket> {
        val sourceItems = if (focusedTaskId != null) {
            items.filter { it.task._id == focusedTaskId }
        } else {
            items
        }
        val flat = ArrayList<SubtaskQuadrantItem>()
        for (item in sourceItems) {
            val rootPath = listOf(item.task.title)
            val stack = ArrayDeque<Pair<SubtaskNode, List<String>>>()
            for (i in item.subTree.indices.reversed()) stack.addLast(item.subTree[i] to rootPath)
            while (stack.isNotEmpty()) {
                val (n, path) = stack.removeLast()
                flat += SubtaskQuadrantItem(
                    sub = n.sub,
                    task = item.task,
                    breadcrumb = path,
                    depth = n.depth,
                    descendantCount = n.descendantCount,
                    quadrant = TaskGrouper.quadrantOf(n.sub.priority),
                )
                if (n.children.isNotEmpty()) {
                    val childPath = path + n.sub.title
                    for (i in n.children.indices.reversed()) stack.addLast(n.children[i] to childPath)
                }
            }
        }
        val grouped = flat.groupBy { it.quadrant }
        return listOf(
            TaskGrouper.PlanQuadrant.HIGH,
            TaskGrouper.PlanQuadrant.MEDIUM,
            TaskGrouper.PlanQuadrant.LOW,
        ).map { q ->
            val sorted = grouped[q].orEmpty().sortedWith(
                compareBy<SubtaskQuadrantItem> { it.sub.done != 0L }
                    .thenByDescending { normalizedPriorityValue(it.task.priority) }
                    .thenBy { it.sub.sort }
                    .thenBy { it.sub._id },
            )
            SubtaskQuadrantBucket(q, sorted)
        }
    }

    fun countActive(tasks: List<Tasks>, subs: List<Subs>): Int {
        val taskIdsWithSubs = subs.asSequence()
            .filter { it.deleted == 0L }
            .map { it.task }
            .toHashSet()
        return tasks.count { it.deleted == 0L && it.done == 0L && it._id in taskIdsWithSubs }
    }
}

/** 正式项目列表状态筛选（2.1–2.2）。 */
enum class ProjectListStatusFilter { ACTIVE, COMPLETED, ARCHIVED, ALL }

/**
 * 单项目完整摘要：正式 projects 表 + 名下主任务按排期状态拆分，
 * `subsByTask` 保留未删子任务供搜索、连接图与多级子树复用。
 */
data class DesktopProjectSummary(
    val summary: ProjectMath.ProjectSummary,
    val unscheduledTasks: List<ProjectMath.MainTaskSummary>,
    val scheduledTasks: List<ProjectMath.MainTaskSummary>,
    val doneTasks: List<ProjectMath.MainTaskSummary>,
    val allTasks: List<ProjectMath.MainTaskSummary>,
    val subsByTask: Map<Long, List<Subs>> = emptyMap(),
) {
    /** 按状态看板 4 状态分组（与 done <-> exec_status 一致归一化），栏内按项目 sort 顺序。 */
    fun tasksInExecStatus(status: Long): List<ProjectMath.MainTaskSummary> =
        allTasks
            .filter { ProjectMath.TaskExecStatus.normalize(it.task.exec_status, it.task.done) == status }
            .sortedWith(compareBy<ProjectMath.MainTaskSummary> { it.task.sort }.thenBy { it.task._id })
}

/**
 * 桌面端显式多项目纯计算模型（Phase 2）：
 * - 项目只来自正式 `projects` 表（`deleted == 0`），不再由「有子任务」推断；
 * - 待排期（`due == null && done == 0`）与普通无项目待办完全隔离，不计入今天/逾期/提醒；
 * - 提供旧版「有子任务即项目」候选识别，供用户手动确认转换（绝不自动批量迁移）。
 */
object ExplicitProjectModel {

    fun summarizeProjects(
        projects: List<Projects>,
        tasks: List<Tasks>,
        subs: List<Subs>,
        zone: TimeZone,
        nowMillis: Long,
    ): List<DesktopProjectSummary> {
        val aliveSubsByTask = subs.asSequence()
            .filter { it.deleted == 0L }
            .groupBy { it.task }
            .mapValues { (_, list) -> list.sortedWith(compareBy<Subs> { it.sort }.thenBy { it._id }) }
        val aliveTasksByProject = tasks.asSequence()
            .filter { it.deleted == 0L && it.project_id != null }
            .groupBy { it.project_id!! }
        return ProjectMath.sortProjects(projects.filter { it.deleted == 0L }).map { project ->
            val projectTasks = aliveTasksByProject[project._id].orEmpty()
            val subsByTask = projectTasks.associate { t -> t._id to aliveSubsByTask[t._id].orEmpty() }
            val summary = ProjectMath.summarizeProject(project, projectTasks, subsByTask, zone, nowMillis)
            val all = summary.tasks
            DesktopProjectSummary(
                summary = summary,
                unscheduledTasks = all.filter { it.task.done == 0L && it.task.due == null },
                scheduledTasks = all.filter { it.task.done == 0L && it.task.due != null },
                doneTasks = all.filter { it.task.done != 0L },
                allTasks = all,
                subsByTask = subsByTask,
            )
        }
    }

    fun filterProjects(
        items: List<DesktopProjectSummary>,
        statusFilter: ProjectListStatusFilter,
        query: String,
    ): List<DesktopProjectSummary> {
        val q = query.trim()
        return items.filter { item ->
            val p = item.summary.project
            val statusOk = when (statusFilter) {
                ProjectListStatusFilter.ACTIVE -> p.status == ProjectMath.ProjectStatus.ACTIVE
                ProjectListStatusFilter.COMPLETED -> p.status == ProjectMath.ProjectStatus.COMPLETED
                ProjectListStatusFilter.ARCHIVED -> p.status == ProjectMath.ProjectStatus.ARCHIVED
                ProjectListStatusFilter.ALL -> true
            }
            if (!statusOk) return@filter false
            if (q.isEmpty()) return@filter true
            p.title.contains(q, ignoreCase = true) ||
                p.description.contains(q, ignoreCase = true) ||
                item.allTasks.any { ms ->
                    ms.task.title.contains(q, ignoreCase = true) ||
                        ms.task.note.contains(q, ignoreCase = true) ||
                        item.subsByTask[ms.task._id].orEmpty().any { it.title.contains(q, ignoreCase = true) }
                }
        }
    }

    fun countActiveProjects(projects: List<Projects>): Int =
        projects.count { it.deleted == 0L && it.status == ProjectMath.ProjectStatus.ACTIVE }

    fun tasksWithSubtasksIds(subs: List<Subs>): Set<Long> =
        subs.asSequence().filter { it.deleted == 0L }.map { it.task }.toHashSet()

    fun findLegacySubtaskTasks(
        tasks: List<Tasks>,
        subs: List<Subs>,
        aliveProjectIds: Set<Long>,
    ): List<Tasks> {
        val tasksWithSubs = tasksWithSubtasksIds(subs)
        return tasks.filter { t ->
            t.deleted == 0L &&
                t._id in tasksWithSubs &&
                (t.project_id == null || t.project_id !in aliveProjectIds)
        }
    }
}

/**
 * 桌面端「勾选完成不立即消失」视图过滤：
 * 今天 / 计划（三象限与列表）保留今日已完成项，便于误点后随时取消勾选。
 */
object DesktopTaskFilters {

    private fun dayBounds(zone: TimeZone, nowMillis: Long): Pair<Long, Long> =
        TaskTime.dayBounds(zone, nowMillis)

    private fun deadline(t: Tasks): Long = TaskTime.deadlineOf(t.due, t.end) ?: 0L

    fun todayGroupsWithCompleted(
        tasks: List<Tasks>,
        zone: TimeZone,
        nowMillis: Long,
    ): List<Pair<String, List<Tasks>>> {
        val (todayStart, tomorrowStart) = dayBounds(zone, nowMillis)
        val base = TaskGrouper.group(tasks, "today", zone, nowMillis)
        val completedToday = tasks.filter { t ->
            if (t.deleted != 0L || t.done == 0L) return@filter false
            val completedInToday = t.completed != null && t.completed!! in todayStart until tomorrowStart
            val dueInToday = t.due != null && deadline(t) in todayStart until tomorrowStart
            completedInToday || dueInToday
        }.sortedWith(compareByDescending<Tasks> { it.completed ?: 0L }.thenByDescending { it._id })

        return if (completedToday.isEmpty()) base else base + ("今日已完成" to completedToday)
    }

    fun planQuadrantsWithCompletedToday(
        tasks: List<Tasks>,
        zone: TimeZone,
        nowMillis: Long,
    ): List<TaskGrouper.PlanQuadrantBucket> {
        val (todayStart, tomorrowStart) = dayBounds(zone, nowMillis)
        val base = TaskGrouper.planQuadrants(tasks, zone, nowMillis)
        val completedTodayPlan = tasks.filter { t ->
            t.deleted == 0L &&
                t.done != 0L &&
                t.due != null &&
                deadline(t) >= tomorrowStart &&
                t.completed != null &&
                t.completed!! in todayStart until tomorrowStart
        }.sortedWith(compareByDescending<Tasks> { it.completed ?: 0L }.thenByDescending { it._id })

        if (completedTodayPlan.isEmpty()) return base
        val extraByQuadrant = completedTodayPlan.groupBy { TaskGrouper.quadrantOf(it.priority) }
        return base.map { bucket ->
            val extra = extraByQuadrant[bucket.quadrant].orEmpty()
            if (extra.isEmpty()) bucket else bucket.copy(tasks = bucket.tasks + extra)
        }
    }

    fun planListGroupsWithCompletedToday(
        tasks: List<Tasks>,
        zone: TimeZone,
        nowMillis: Long,
    ): List<Pair<String, List<Tasks>>> {
        val (todayStart, tomorrowStart) = dayBounds(zone, nowMillis)
        val base = TaskGrouper.group(tasks, "plan", zone, nowMillis)
        val completedTodayPlan = tasks.filter { t ->
            t.deleted == 0L &&
                t.done != 0L &&
                t.due != null &&
                deadline(t) >= tomorrowStart &&
                t.completed != null &&
                t.completed!! in todayStart until tomorrowStart
        }.sortedWith(compareByDescending<Tasks> { it.completed ?: 0L }.thenByDescending { it._id })

        return if (completedTodayPlan.isEmpty()) base else base + ("今日已完成" to completedTodayPlan)
    }
}

internal enum class CrossProjectView(val label: String) {
    UNSCHEDULED("待排期"), WAITING("等待反馈"), UPCOMING("即将到期"),
}

internal data class CrossProjectTask(val project: Projects, val task: Tasks)

/** 只聚合进行中项目的未完成主任务，各筛选相互独立，不改排期或提醒。 */
internal fun crossProjectTasks(
    items: List<DesktopProjectSummary>,
    query: String,
    today: kotlinx.datetime.LocalDate,
): Map<CrossProjectView, List<CrossProjectTask>> {
    val q = query.trim()
    val matches = items.filter { it.summary.project.status == ProjectMath.ProjectStatus.ACTIVE }.flatMap { item ->
        val project = item.summary.project
        val projectMatches = q.isEmpty() || project.title.contains(q, true) || project.description.contains(q, true)
        item.allTasks.mapNotNull { entry ->
            val t = entry.task
            if (t.done != 0L || (!projectMatches && !t.title.contains(q, true) && !t.note.contains(q, true) &&
                    item.subsByTask[t._id].orEmpty().none { it.title.contains(q, true) })) null
            else CrossProjectTask(project, t)
        }
    }
    return mapOf(
        CrossProjectView.UNSCHEDULED to matches.filter { it.task.due == null },
        CrossProjectView.WAITING to matches.filter { it.task.exec_status == ProjectMath.TaskExecStatus.WAITING }
            .sortedBy { it.task.follow_up_date ?: Long.MAX_VALUE },
        CrossProjectView.UPCOMING to matches.filter { row ->
            row.task.due?.let { today.daysUntil(local(it).date) in 0..6 } == true
        }.sortedBy { it.task.due },
    )
}
