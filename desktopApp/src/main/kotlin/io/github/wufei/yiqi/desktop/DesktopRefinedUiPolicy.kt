package io.github.wufei.yiqi.desktop

import io.github.wufei.yiqi.core.CompletionFilter
import io.github.wufei.yiqi.core.TaskGrouper

/** 新建（-1）和切到其他抽屉（null）都会卸载原待办。 */
internal fun shouldConfirmTaskReplacement(currentId: Long?, dirty: Boolean, targetId: Long?): Boolean =
    dirty && currentId != null && currentId > 0 && currentId != targetId

internal class PendingTaskSwitch(val proceed: () -> Unit, val cancel: (() -> Unit)?)

/**
 * 桌面端精简 UI 的纯逻辑策略集合（无 Compose/AWT 依赖，供 UI 与 JVM 单测共用）。
 */

// ---------------------------------------------------------------------------
// 待办工具栏宽度分级
// ---------------------------------------------------------------------------

data class TasksToolbarLayout(
    val compactSearch: Boolean,
    val compactActions: Boolean,
)

fun resolveTasksToolbarLayout(availableWidthDp: Float, isPlanView: Boolean = false): TasksToolbarLayout {
    val searchThreshold = if (isPlanView) 820f else 720f
    val actionThreshold = if (isPlanView) 660f else 580f
    return TasksToolbarLayout(
        compactSearch = availableWidthDp < searchThreshold,
        compactActions = availableWidthDp < actionThreshold,
    )
}

// ---------------------------------------------------------------------------
// 待办筛选汇总与可移除标签
// ---------------------------------------------------------------------------

data class TaskFilterTag(
    val key: String,
    val label: String,
)

data class TaskFilterSummary(
    val activeCount: Int,
    val tags: List<TaskFilterTag>,
    val isDefault: Boolean,
)

fun summarizeTaskFilters(
    spec: TaskGrouper.TaskFilterSpec,
    projectName: String? = null,
): TaskFilterSummary {
    val tags = buildList {
        if (spec.onlyNoProject) {
            add(TaskFilterTag("project", "无项目"))
        } else if (spec.projectId != null) {
            add(TaskFilterTag("project", "项目：${projectName?.ifBlank { "已选项目" } ?: "已选项目"}"))
        }
        spec.priority?.let { p ->
            val label = when (p) {
                3L -> "高优先级"
                2L -> "中优先级"
                else -> "低优先级"
            }
            add(TaskFilterTag("priority", label))
        }
        if (spec.onlyWithReminders) {
            add(TaskFilterTag("reminders", "有提醒"))
        }
        if (spec.onlyWithSubtasks) {
            add(TaskFilterTag("subtasks", "有子任务"))
        }
        when (spec.completionFilter) {
            CompletionFilter.INCOMPLETE -> add(TaskFilterTag("completion", "未完成"))
            CompletionFilter.COMPLETED -> add(TaskFilterTag("completion", "已完成"))
            CompletionFilter.ALL -> Unit
        }
    }
    return TaskFilterSummary(
        activeCount = tags.size,
        tags = tags,
        isDefault = tags.isEmpty(),
    )
}

// ---------------------------------------------------------------------------
// 5 类空态判定（避免有任务被筛选隐藏时误报“都清空啦”）
// ---------------------------------------------------------------------------

enum class TaskEmptyKind {
    NO_TASKS,
    NO_SEARCH_MATCH,
    NO_FILTER_MATCH,
    NO_SEARCH_AND_FILTER_MATCH,
    ALL_COMPLETED,
}

fun resolveTaskEmptyKind(
    listKey: String,
    searchQuery: String,
    hasActiveFilters: Boolean,
    totalInViewBeforeFilterAndSearch: Int,
    visibleTaskCount: Int,
    allCompletedInView: Boolean,
): TaskEmptyKind {
    val searching = searchQuery.isNotBlank()
    if (visibleTaskCount > 0) return TaskEmptyKind.NO_TASKS
    return when {
        searching && hasActiveFilters -> TaskEmptyKind.NO_SEARCH_AND_FILTER_MATCH
        searching -> TaskEmptyKind.NO_SEARCH_MATCH
        hasActiveFilters -> TaskEmptyKind.NO_FILTER_MATCH
        listKey != "done" && totalInViewBeforeFilterAndSearch > 0 && allCompletedInView -> TaskEmptyKind.ALL_COMPLETED
        else -> TaskEmptyKind.NO_TASKS
    }
}

// ---------------------------------------------------------------------------
// 快速添加展开策略
// ---------------------------------------------------------------------------

fun shouldExpandQuickAddControls(
    focused: Boolean,
    hasText: Boolean,
    hasNonDefaultPreset: Boolean,
    menuOpen: Boolean,
    autocompleteVisible: Boolean,
): Boolean = focused || hasText || hasNonDefaultPreset || menuOpen || autocompleteVisible

fun quickAddPresetSummary(
    isProjectScope: Boolean,
    dayMode: Int,
    projectName: String? = null,
): String? {
    val dateLabel = if (isProjectScope) {
        when (dayMode) {
            1 -> "今天"
            2 -> "明天"
            3 -> "选日期…"
            else -> null
        }
    } else {
        when (dayMode) {
            1 -> "明天"
            2 -> "选日期…"
            else -> null
        }
    }
    return listOfNotNull(dateLabel, projectName?.takeIf { it.isNotBlank() })
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" · ")
}

// ---------------------------------------------------------------------------
// 侧栏入口选中语义
// ---------------------------------------------------------------------------

fun isSidebarHabitsActive(pane: String): Boolean = pane == "habits"

fun isSidebarProjectsOverviewActive(pane: String, selectedProjectId: Long?): Boolean =
    pane == "projects" && selectedProjectId == null

fun isSidebarProjectActive(pane: String, selectedProjectId: Long?, projectId: Long): Boolean =
    pane == "projects" && selectedProjectId == projectId

// ---------------------------------------------------------------------------
// 记事专注写作模式状态模型（临时工作区状态，不覆盖侧栏持久化偏好）
// ---------------------------------------------------------------------------

data class NoteFocusSession(
    val active: Boolean = false,
    val savedNoteId: Long? = null,
) {
    fun enter(currentNoteId: Long?): NoteFocusSession = NoteFocusSession(
        active = true,
        savedNoteId = currentNoteId,
    )

    fun exit(): NoteFocusSession = NoteFocusSession(
        active = false,
        savedNoteId = savedNoteId,
    )
}

// ---------------------------------------------------------------------------
// 设置页分类模型与响应式断点
// ---------------------------------------------------------------------------

enum class SettingsCategory(val title: String) {
    APPEARANCE("外观与布局"),
    REMINDERS("提醒与系统"),
    SHORTCUTS("快捷键"),
    PET("桌面桌宠"),
    SYNC("账号与同步"),
    BACKUP("数据与备份"),
    ABOUT("关于意栖"),
}

fun isWideSettingsLayout(availableWidthDp: Float): Boolean = availableWidthDp >= 780f
