@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed as pointerIsCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed as pointerIsShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.CompletionFilter
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.core.TaskFilterSpec
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskSection
import io.github.wufei.yiqi.core.TodayGroupMode
import io.github.wufei.yiqi.core.TaskReschedule
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 快速添加草稿：选择日期打开编辑器时完整保留已解析的标题、起止时间与优先级。 */
data class QuickAddDraft(
    val rawText: String,
    val title: String,
    val due: Long?,
    val end: Long?,
    val priority: Int,
    val projectId: Long? = null,
)

fun extractQuickAddDraft(raw: String, nowMillis: Long, zone: TimeZone): QuickAddDraft {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return QuickAddDraft("", "", null, null, 0)
    val parsed = QuickAdd.parse(trimmed, nowMillis, zone)
    val title = parsed.title.trim().ifBlank { trimmed }
    val due = parsed.due.takeIf { it > 0L }
    val end = parsed.end.takeIf { it > 0L && due != null && it > due }
    return QuickAddDraft(
        rawText = trimmed,
        title = title,
        due = due,
        end = end,
        priority = parsed.priority,
    )
}

enum class TaskTimeBadgeTone { DANGER, WARNING, ACCENT, NORMAL, MUTED }

data class TaskTimeBadge(val text: String, val tone: TaskTimeBadgeTone)

/**
 * 提醒偏移摘要（纯函数，供列表行与单测复用）：
 * - 空列表返回 null（不展示提醒标签）；
 * - 仅准点 `[0]` 返回「准点提醒」；
 * - 单个偏移 `[15]` 返回「提前15分钟提醒」，整小时/整日给出可读单位；
 * - 多条偏移用「·」合并为简要摘要。
 */
internal fun formatReminderSummary(minutes: List<Int>): String? {
    if (minutes.isEmpty()) return null
    val sorted = minutes.filter { it >= 0 }.distinct().sorted()
    if (sorted.isEmpty()) return null
    fun single(m: Int): String = when {
        m == 0 -> "准点提醒"
        m % 1440 == 0 -> "提前${m / 1440}天提醒"
        m % 60 == 0 -> "提前${m / 60}小时提醒"
        else -> "提前${m}分钟提醒"
    }
    if (sorted.size == 1) return single(sorted[0])
    val body = sorted.joinToString(" · ") { m ->
        when {
            m == 0 -> "准点"
            m % 1440 == 0 -> "提前${m / 1440}天"
            m % 60 == 0 -> "提前${m / 60}小时"
            else -> "提前${m}分钟"
        }
    }
    return "${body}提醒"
}

/** 列表密度到行高最小值的映射（3.4：舒适 52–60dp / 紧凑 38–44dp）。 */
internal fun taskRowMinHeight(density: TaskListDensity): androidx.compose.ui.unit.Dp =
    when (density) {
        TaskListDensity.COMFORTABLE -> DesignTokens.comfortableRowMinHeight
        TaskListDensity.COMPACT -> DesignTokens.compactRowMinHeight
    }

/** 列表密度到列表项间距的映射。 */
internal fun taskListItemGap(density: TaskListDensity): androidx.compose.ui.unit.Dp =
    when (density) {
        TaskListDensity.COMFORTABLE -> 6.dp
        TaskListDensity.COMPACT -> DesignTokens.compactItemGap
    }

internal fun taskListPageTitle(listKey: String, listName: String? = null): String = when (listKey) {
    "today" -> "今天"
    "week" -> "未来 7 天"
    "plan" -> "优先级视图"
    "done" -> "已完成"
    "inbox" -> "收集箱"
    else -> listName ?: "待办"
}

internal fun taskListEmptyText(listKey: String, searchQuery: String): String = when {
    searchQuery.isNotBlank() -> "没有匹配的待办"
    listKey == "today" -> "今天暂无安排"
    listKey == "week" -> "未来 7 天还没有待办"
    listKey == "plan" -> "优先级视图中还没有待办"
    listKey == "done" -> "还没有已完成的待办"
    else -> "还没有待办"
}

/** 七处统一的日期/时间/逾期文案：由 [TaskTime.TaskTimeStatus] 直接驱动，
 * 跨天逾期、当天已过、进行中、已完成绝不混淆，并统一展示 due–end 时段范围。
 */
fun formatTaskTimeBadge(
    status: TaskTime.TaskTimeStatus,
    due: Long?,
    end: Long?,
    todayDate: LocalDate,
    zone: TimeZone,
): TaskTimeBadge {
    if (due == null || status == TaskTime.TaskTimeStatus.UNSCHEDULED) {
        return TaskTimeBadge("", TaskTimeBadgeTone.MUTED)
    }
    val localDue = Instant.fromEpochMilliseconds(due).toLocalDateTime(zone)
    val dayPrefix = when (localDue.date) {
        todayDate -> "今天"
        todayDate.plus(DatePeriod(days = 1)) -> "明天"
        else -> "${localDue.month.number}月${localDue.day}日"
    }
    val dueTime = "%02d:%02d".format(localDue.hour, localDue.minute)
    val range = dueTime + (end?.takeIf { it > 0L && it > due }?.let { endMillis ->
        val localEnd = Instant.fromEpochMilliseconds(endMillis).toLocalDateTime(zone)
        "–" + "%02d:%02d".format(localEnd.hour, localEnd.minute)
    } ?: "")
    val timeText = "$dayPrefix $range"
    return when (status) {
        TaskTime.TaskTimeStatus.COMPLETED -> TaskTimeBadge(timeText, TaskTimeBadgeTone.MUTED)
        TaskTime.TaskTimeStatus.OVERDUE_PAST_DAY -> TaskTimeBadge("逾期 · $timeText", TaskTimeBadgeTone.DANGER)
        TaskTime.TaskTimeStatus.TODAY_PAST -> TaskTimeBadge("已过 · $timeText", TaskTimeBadgeTone.WARNING)
        TaskTime.TaskTimeStatus.IN_PROGRESS -> TaskTimeBadge("进行中 · $timeText", TaskTimeBadgeTone.ACCENT)
        TaskTime.TaskTimeStatus.UPCOMING -> TaskTimeBadge(
            timeText,
            if (localDue.date == todayDate) TaskTimeBadgeTone.ACCENT else TaskTimeBadgeTone.NORMAL,
        )
        TaskTime.TaskTimeStatus.UNSCHEDULED -> TaskTimeBadge("", TaskTimeBadgeTone.MUTED)
    }
}

// 选择 / 撤销 / 快捷键纯逻辑已拆出到 TaskSelection.kt、TaskUndoStack.kt、TaskShortcuts.kt（同包 internal）。


// ---------------------------------------------------------------------------
// 行操作统一回调包（右键 / MoreVert 14 项共享）
// ---------------------------------------------------------------------------

private data class TaskRowActionHandlers(
    val done: Boolean,
    val isTodayFocus: Boolean,
    val canToggleFocus: Boolean = true,
    val showConvertLegacy: Boolean,
    val onEdit: () -> Unit,
    val onToggleDone: () -> Unit,
    val onToggleFocus: () -> Unit,
    val onRescheduleToday: () -> Unit,
    val onRescheduleTomorrow: () -> Unit,
    val canDefer: Boolean,
    val onDeferOneHour: () -> Unit,
    val onRescheduleNextWeek: () -> Unit,
    val onPickDate: () -> Unit,
    val onSetPriority: (Long) -> Unit,
    val onMoveToProject: () -> Unit,
    val onAddSubtask: () -> Unit,
    val onDuplicate: () -> Unit,
    val onDuplicateAt: () -> Unit,
    val onReturnToIdea: () -> Unit,
    val onConvertLegacy: () -> Unit,
    val onDelete: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TasksPane(
    dark: Boolean,
    listKey: String,
    version: Long,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchFocus: FocusRequester,
    onEdit: (Long, Long?, Long?) -> Unit,
    onQuickAddDateEdit: (QuickAddDraft, () -> Unit, () -> Unit) -> Unit = { draft, onSaved, _ ->
        onEdit(-1L, draft.due, draft.priority.toLong())
        onSaved()
    },
    pendingView: SavedTaskView? = null,
    onViewConsumed: () -> Unit = {},
    onOpenSavedView: (SavedTaskView) -> Unit = {},
    onOverviewHabit: (Long) -> Unit = {},
    onOpenCalendar: () -> Unit = {},
    onOpenProjectTask: (Long) -> Unit = {},
    onOpenProject: (Long) -> Unit = {},
    onModalStateChange: (Boolean) -> Unit = {},
    selectedTaskId: Long? = null,
    onReturnEditingTask: (() -> Unit)? = null,
    onAddSubtask: (Long) -> Unit = {},
    hasDetailDrawerOpen: Boolean = false,
    onCloseDetailDrawer: () -> Unit = {},
    onShortcutContextChange: (TaskShortcutContext) -> Unit = {},
    onRegisterShortcutExecutor: (((TaskListShortcut) -> Boolean)?) -> Unit = {},
) {
    val db = DesktopApp.db
    val dissolve = LocalDissolveController.current
    val listDensity = DesktopApp.taskListDensity.value
    val focusIds = DesktopApp.todayFocusIds.value
    val snapshot = remember(version) { DesktopDataCache.getOrLoad(db, version) }
    val remindersByTask = snapshot.remindersByTask
    val all = snapshot.aliveTasks
    val lists = snapshot.aliveLists
    val allSubs = snapshot.aliveSubs
    val aliveProjects = snapshot.aliveProjects
    val aliveProjectIds = snapshot.aliveProjectIds
    val projectsById = snapshot.projectsById
    val activeProjectOptions = remember(aliveProjects) {
        aliveProjects.map { QuickAdd.ProjectOption(it._id, it.title) }
    }
    val subtaskTaskIds = snapshot.subtaskTaskIds
    val legacyCandidates = remember(all, allSubs, aliveProjectIds) {
        ExplicitProjectModel.findLegacySubtaskTasks(all, allSubs, aliveProjectIds)
    }
    val subCountsByTask = snapshot.subCountsByTask

    // 多选 / 焦点 / 折叠 / 分组 / 组合筛选
    var selectingMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var selectionAnchorId by remember { mutableStateOf<Long?>(null) }
    var focusedRowTaskId by remember { mutableStateOf<Long?>(null) }
    var collapsedGroups by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var planBoardMode by remember { mutableStateOf(DesktopApp.prefPlanBoardMode()) }
    var todayGroupMode by remember {
        mutableStateOf(
            when (DesktopApp.prefTodayGroupMode()) {
                "project" -> TodayGroupMode.PROJECT
                "priority" -> TodayGroupMode.PRIORITY
                else -> TodayGroupMode.TIME
            },
        )
    }
    var taskSortMode by remember { mutableStateOf(DesktopApp.prefTaskSortMode()) }
    var filterProjectId by remember { mutableStateOf<Long?>(null) }
    var filterOnlyNoProject by remember { mutableStateOf(false) }
    var filterPriority by remember { mutableStateOf<Long?>(null) }
    var filterOnlyWithReminders by remember { mutableStateOf(false) }
    var filterOnlyWithSubtasks by remember { mutableStateOf(false) }
    var standaloneSubtasksOnly by remember(listKey) { mutableStateOf(false) }
    var completionFilter by remember { mutableStateOf(CompletionFilter.ALL) }

    var showReschedule by remember { mutableStateOf(false) }
    var showBatchPriority by remember { mutableStateOf(false) }
    var duplicateSource by remember { mutableStateOf<Tasks?>(null) }
    var batchReminders by remember { mutableStateOf<Set<Long>?>(null) }
    var datePickerTargets by remember { mutableStateOf<List<Long>?>(null) }
    var deletingTask by remember { mutableStateOf<Tasks?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf("") }
    var quickText by remember { mutableStateOf(TextFieldValue("")) }
    var quickDayMode by remember(listKey) { mutableIntStateOf(if (listKey == "plan") 1 else 0) } // 0 今天 1 明天 2 选日期
    var quickProjectId by remember { mutableStateOf<Long?>(null) }
    var quickDateMenuOpen by remember { mutableStateOf(false) }
    var quickProjectMenuOpen by remember { mutableStateOf(false) }
    var quickFocused by remember { mutableStateOf(false) }
    var quickSuppressed by remember { mutableStateOf(false) }
    var quickAutocompleteIndex by remember { mutableIntStateOf(0) }
    var searchFocused by remember { mutableStateOf(false) }
    var boardQuickFocusedKeys by remember { mutableStateOf(emptySet<String>()) }
    var showNewQuickProject by remember { mutableStateOf(false) }
    var moveTaskIds by remember { mutableStateOf<List<Long>?>(null) }
    var legacyConvertInitial by remember { mutableStateOf<Long?>(null) }
    var filterPopoverOpen by remember { mutableStateOf(false) }
    var viewMenuOpen by remember { mutableStateOf(false) }
    var showAllActiveFilterTags by remember { mutableStateOf(false) }
    var undoBanner by remember { mutableStateOf<DesktopUndoBanner?>(null) }
    var undoStackTick by remember { mutableIntStateOf(0) }
    val undoStack = remember { TaskUndoStack() }
    val quickSubmitThrottle = remember { SubmitThrottle() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // 未来 7 天拖动改期：各日期分组头（含空分组）与逾期区底边在根坐标系的 y
    val dayHeaderTopY = remember { mutableStateMapOf<LocalDate, Float>() }
    var overdueBottomY by remember { mutableStateOf<Float?>(null) }
    var listOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var weekDragTask by remember { mutableStateOf<Tasks?>(null) }
    var weekDragPointer by remember { mutableStateOf<Offset?>(null) }
    var weekDragTarget by remember { mutableStateOf<LocalDate?>(null) }

    var showViews by remember { mutableStateOf(false) }
    val localModalOpen = duplicateSource != null || batchReminders != null || showViews || showReschedule || showBatchPriority || datePickerTargets != null ||
        deletingTask != null || confirmBatchDelete || moveTaskIds != null ||
        legacyConvertInitial != null || showNewQuickProject
    LaunchedEffect(localModalOpen) { onModalStateChange(localModalOpen) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    val timeAnchorMs = remember(version) { System.currentTimeMillis() }

    // 筛选规格与当前视图池
    val filterSpec = TaskGrouper.TaskFilterSpec(
        projectId = if (filterOnlyNoProject) null else filterProjectId,
        onlyNoProject = filterOnlyNoProject,
        priority = filterPriority,
        onlyWithReminders = filterOnlyWithReminders,
        onlyWithSubtasks = filterOnlyWithSubtasks,
        completionFilter = completionFilter,
    )
    val filterBarVisible = listKey == "today" || listKey == "week" || listKey == "plan"
    val effectiveFilterSpec = if (filterBarVisible) filterSpec else
        TaskGrouper.TaskFilterSpec(onlyWithSubtasks = standaloneSubtasksOnly)
    val reminderTaskIds = remember(remindersByTask) { remindersByTask.keys.toSet() }
    val searchFiltered = remember(all, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) all
        else all.filter { it.title.contains(q, ignoreCase = true) || it.note.contains(q, ignoreCase = true) }
    }
    val specFiltered = remember(searchFiltered, effectiveFilterSpec, reminderTaskIds, subtaskTaskIds) {
        TaskGrouper.filterTasks(searchFiltered, effectiveFilterSpec, reminderTaskIds, subtaskTaskIds)
    }
    val filteredTasks = specFiltered
    val selectedFilterProjectName = filterProjectId?.let { id -> aliveProjects.firstOrNull { it._id == id }?.title }
    val filterSummary = summarizeTaskFilters(effectiveFilterSpec, selectedFilterProjectName)

    LaunchedEffect(pendingView) {
        val view = pendingView ?: return@LaunchedEffect
        val spec = view.resolve(aliveProjects)
        if (spec != null && view.scope == listKey) {
            filterProjectId = spec.projectId
            filterOnlyNoProject = spec.onlyNoProject
            filterPriority = spec.priority
            filterOnlyWithReminders = spec.onlyWithReminders
            filterOnlyWithSubtasks = spec.onlyWithSubtasks
            completionFilter = spec.completionFilter
            collapsedGroups = emptyMap()
            selectedIds = emptySet()
            selectingMode = false
            onSearchChange(view.query)
        } else {
            statusNotice = "此视图关联的项目已失效"
        }
        onViewConsumed()
    }
    if (showViews) {
        val uuid = projectsById[filterSpec.projectId]?.uuid
        val canSave = (!filterSpec.isDefault || searchQuery.isNotBlank()) &&
            (filterSpec.projectId == null || !uuid.isNullOrBlank())
        SavedViewsDialog(
            current = if (canSave) SavedTaskView("", listKey, searchQuery, filterSpec.copy(projectId = null), uuid) else null,
            projects = aliveProjects,
            onApply = { showViews = false; onOpenSavedView(it) },
            onClose = { showViews = false },
        )
    }

    val isPlanBoard = listKey == "plan" && planBoardMode
    val searching = searchQuery.isNotBlank()

    val sections: List<TaskSection> = remember(
        filteredTasks, listKey, version, searchQuery, isPlanBoard, todayGroupMode, taskSortMode, focusIds,
        projectsById, timeAnchorMs,
    ) {
        val nowForSections = System.currentTimeMillis()
        val sortComparator: Comparator<Tasks>? = when (taskSortMode) {
            "time" -> compareBy<Tasks> { it.due ?: Long.MAX_VALUE }.thenByDescending { it.priority }.thenBy { it._id }
            "priority" -> compareByDescending<Tasks> { Pal.normalizePriority(it.priority) }.thenBy { it.due ?: Long.MAX_VALUE }.thenBy { it._id }
            "title" -> compareBy<Tasks> { it.title.lowercase() }.thenBy { it._id }
            else -> null
        }
        val baseSections = if (searching) {
            val active = filteredTasks.filter { it.done == 0L }
            val done = filteredTasks.filter { it.done != 0L }
            buildList {
                if (active.isNotEmpty()) add(TaskSection(key = "search_active", title = "搜索结果", tasks = active, collapsible = false))
                if (done.isNotEmpty()) add(TaskSection(key = "search_done", title = "已完成", tasks = done, collapsible = true, defaultCollapsed = true))
            }
        } else {
            when (listKey) {
                "today" -> TaskGrouper.todaySections(
                    tasks = filteredTasks,
                    projectsById = projectsById,
                    focusTaskIds = focusIds,
                    groupMode = todayGroupMode,
                    zone = desktopZone,
                    nowMillis = nowForSections,
                )
                "week" -> TaskGrouper.next7DaysSections(
                    tasks = filteredTasks,
                    zone = desktopZone,
                    nowMillis = nowForSections,
                    includeEmptyDays = true,
                )
                "plan" -> DesktopTaskFilters.planListGroupsWithCompletedToday(filteredTasks, desktopZone, nowForSections)
                    .mapIndexed { idx, (name, rows) ->
                        TaskSection(
                            key = "plan:$idx:$name",
                            title = name,
                            tasks = rows,
                            collapsible = true,
                            defaultCollapsed = name == "已完成",
                        )
                    }
                else -> TaskGrouper.group(filteredTasks, listKey, desktopZone, nowForSections)
                    .map { (name, rows) ->
                        TaskSection(
                            key = "g:$name",
                            title = name,
                            tasks = rows,
                            collapsible = true,
                            defaultCollapsed = name == "已完成" && listKey != "done",
                        )
                    }
            }
        }
        if (sortComparator == null) baseSections
        else baseSections.map { sec ->
            if (sec.key == "focus" || sec.tasks.size <= 1) sec
            else sec.copy(tasks = sec.tasks.sortedWith(sortComparator))
        }
    }

    val planBuckets = remember(filteredTasks, version, searchQuery, isPlanBoard, timeAnchorMs) {
        if (isPlanBoard) {
            DesktopTaskFilters.planQuadrantsWithCompletedToday(filteredTasks, desktopZone, System.currentTimeMillis())
        } else emptyList()
    }

    val visibleTaskIds: List<Long> = remember(sections, planBuckets, isPlanBoard, collapsedGroups.toMap()) {
        if (isPlanBoard) planBuckets.flatMap { it.tasks }.map { it._id }.distinct()
        else sections.filterNot { section ->
            collapsedGroups[section.key] ?: section.defaultCollapsed
        }.flatMap { it.tasks }.map { it._id }.distinct()
    }
    // 筛选/搜索变化保护：隐藏条目立刻从选中集合与焦点中移除，绝不误操作
    LaunchedEffect(visibleTaskIds) {
        val visibleSet = visibleTaskIds.toSet()
        selectedIds = selectedIds.intersect(visibleSet)
        selectionAnchorId = selectionAnchorId?.takeIf { it in visibleSet }
        focusedRowTaskId = focusedRowTaskId?.takeIf { it in visibleSet }
    }
    LaunchedEffect(listKey, isPlanBoard) {
        selectingMode = false
        selectedIds = emptySet()
        selectionAnchorId = null
        focusedRowTaskId = null
        filterPopoverOpen = false
        viewMenuOpen = false
        showAllActiveFilterTags = false
        // 切换列表/三象限视图时重置快捷输入焦点状态，防止残留标记锁死快捷键
        quickFocused = false
        boardQuickFocusedKeys = emptySet()
        if (listKey != "today" && listKey != "week" && listKey != "plan") {
            filterProjectId = null
            filterOnlyNoProject = false
            filterPriority = null
            filterOnlyWithReminders = false
            filterOnlyWithSubtasks = false
            completionFilter = CompletionFilter.ALL
        } else if (listKey == "week" && completionFilter == CompletionFilter.COMPLETED) {
            completionFilter = CompletionFilter.ALL
        }
        dayHeaderTopY.clear()
        overdueBottomY = null
        weekDragTask = null
        weekDragPointer = null
        weekDragTarget = null
    }
    LaunchedEffect(searching) {
        dayHeaderTopY.clear()
        overdueBottomY = null
    }
    val minuteTick = DesktopApp.minuteTick.value
    val rolloverDate = remember(version, minuteTick) { local(System.currentTimeMillis()).date }
    LaunchedEffect(rolloverDate) {
        dayHeaderTopY.clear()
        overdueBottomY = null
    }
    // 子任务筛选计数按「未开启 onlyWithSubtasks 前」的当前视图池计算，开启后仍稳定准确
    val subtaskPoolSpec = effectiveFilterSpec.copy(onlyWithSubtasks = false)
    val subtaskPoolTasks = remember(searchFiltered, subtaskPoolSpec, reminderTaskIds, subtaskTaskIds) {
        TaskGrouper.filterTasks(searchFiltered, subtaskPoolSpec, reminderTaskIds, subtaskTaskIds)
    }
    val subtaskPoolVisibleIds: List<Long> = remember(
        subtaskPoolTasks, listKey, version, searchQuery, isPlanBoard, todayGroupMode, focusIds,
        projectsById, timeAnchorMs,
    ) {
        val poolTasks = subtaskPoolTasks
        val nowForPool = System.currentTimeMillis()
        if (isPlanBoard) {
            DesktopTaskFilters.planQuadrantsWithCompletedToday(poolTasks, desktopZone, nowForPool)
                .flatMap { it.tasks }.map { it._id }.distinct()
        } else if (searching) {
            poolTasks.map { it._id }.distinct()
        } else when (listKey) {
            "today" -> TaskGrouper.todaySections(
                poolTasks, projectsById, focusIds, todayGroupMode, desktopZone, nowForPool,
            ).flatMap { it.tasks }.map { it._id }.distinct()
            "week" -> TaskGrouper.next7DaysSections(
                poolTasks, desktopZone, nowForPool, includeEmptyDays = false,
            ).flatMap { it.tasks }.map { it._id }.distinct()
            "plan" -> DesktopTaskFilters.planListGroupsWithCompletedToday(poolTasks, desktopZone, nowForPool)
                .flatMap { it.second }.map { it._id }.distinct()
            else -> TaskGrouper.group(poolTasks, listKey, desktopZone, nowForPool)
                .flatMap { it.second }.map { it._id }.distinct()
        }
    }
    val subtaskMatchCount = subtaskPoolVisibleIds.count { it in subtaskTaskIds }

    // 快速添加富解析
    val quickNow = System.currentTimeMillis()
    val explicitQuickProjectId = quickProjectId?.takeIf { it in aliveProjectIds }
    val quickParsed = QuickAdd.parseRich(
        quickText.text,
        quickNow,
        desktopZone,
        activeProjectOptions,
        explicitQuickProjectId,
    )
    val quickAutoCtx = if (quickFocused && !quickSuppressed && quickText.text.isNotBlank()) {
        QuickAdd.findProjectAutocomplete(quickText.text, quickText.selection.end, activeProjectOptions)
    } else null
    val quickAutocompleteVisible = quickFocused && !quickSuppressed &&
        quickAutoCtx != null && quickAutoCtx.suggestions.isNotEmpty()

    fun quickPresetDue(): Long {
        val now = System.currentTimeMillis()
        val today = local(now).date
        return when (quickDayMode) {
            1 -> TaskTime.defaultDateDueMillis(today.plus(DatePeriod(days = 1)), desktopZone)
            else -> TaskTime.defaultTodayDueMillis(now, desktopZone)
        }
    }

    fun openQuickDateEditor(draft: QuickAddDraft) {
        quickDayMode = 2
        // 选日期路径：先不清空输入，保存成功后再清空并恢复默认胶囊；取消则完整保留原输入。
        onQuickAddDateEdit(
            draft.copy(projectId = draft.projectId ?: quickProjectId),
            {
                quickText = TextFieldValue("")
                quickDayMode = 0
                quickProjectId = null
                quickSuppressed = true
                statusNotice = ""
            },
            {
                quickDayMode = 0
            },
        )
    }

    fun submitQuickTask() {
        val raw = quickText.text.trim()
        val now = System.currentTimeMillis()
        if (raw.isEmpty()) return
        val rich = QuickAdd.parseRich(raw, now, desktopZone, activeProjectOptions, explicitQuickProjectId)
        if (rich.projectMention.state == QuickAdd.ProjectMatchState.AMBIGUOUS) {
            statusNotice = "有重名项目，请选择：${rich.projectMention.candidates.joinToString(" / ") { it.title }}"
            return
        }
        if (quickDayMode == 2) {
            val draft = QuickAddDraft(
                rawText = raw,
                title = rich.title.trim().ifBlank { raw },
                due = rich.due.takeIf { it > 0L },
                end = rich.end.takeIf { it > 0L && rich.due > 0L && it > rich.due },
                priority = rich.priority,
                projectId = rich.projectMention.matchedProjectId ?: explicitQuickProjectId,
            )
            openQuickDateEditor(draft)
            return
        }
        if (!quickSubmitThrottle.tryAcquire(raw, now)) return
        val title = rich.title.trim().ifBlank { raw }
        val due = if (rich.due > 0L) rich.due else quickPresetDue()
        val end = rich.end.takeIf { it > due && rich.due > 0L }
        val listId = listKey.removePrefix("list:").toLongOrNull()
            ?.takeIf { id -> lists.any { it._id == id } }
        val uuid = UUID.randomUUID().toString()
        val targetProjectId = (rich.projectMention.matchedProjectId ?: explicitQuickProjectId)
            ?.takeIf { it in aliveProjectIds }
        db.yiqi.transaction {
            if (targetProjectId != null) {
                val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(targetProjectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.tasksQueries.insertProjectTask(
                    title,
                    "",
                    rich.priority.toLong(),
                    now,
                    due,
                    end,
                    targetProjectId,
                    sort,
                    uuid,
                    now,
                )
            } else {
                db.yiqi.tasksQueries.insertOneOff(
                    title,
                    "",
                    rich.priority.toLong(),
                    0L,
                    now,
                    due,
                    end,
                    listId,
                    uuid,
                    now,
                )
            }
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            Reminds.replace(db, id, listOf(0))
        }
        quickText = TextFieldValue("")
        quickProjectId = null
        quickSuppressed = true
        val projectName = targetProjectId?.let { projectsById[it]?.title }
        statusNotice = if (projectName != null) "已加入「$projectName」· ${dateHead(due)} ${timeOf(due)}" else "已加入「${dateHead(due)} ${timeOf(due)}」"
        DesktopApp.bump()
    }

    LaunchedEffect(statusNotice) {
        if (statusNotice.isNotBlank()) {
            delay(3500)
            statusNotice = ""
        }
    }
    LaunchedEffect(undoBanner) {
        if (undoBanner != null) {
            delay(6000)
            undoBanner = null
        }
    }

    val activeListName = lists.firstOrNull { it._id == listKey.removePrefix("list:").toLongOrNull() }?.name
    val title = taskListPageTitle(listKey, activeListName)

    // 统一写操作：TaskActions 单事务 + 撤销栈 + 横幅
    fun pushUndo(action: TaskActions.BatchActionUndo, message: String = action.summary, warning: String? = null) {
        undoStack.pushAction(action)
        undoStackTick++
        undoBanner = DesktopUndoBanner(
            message = message,
            warning = warning,
            onUndo = {
                val undoNow = System.currentTimeMillis()
                undoStack.undoActionFromBanner(db, action, undoNow)
                undoStackTick++
                DesktopApp.bump()
            },
        )
        DesktopApp.bump()
    }

    fun toggleTaskDone(task: Tasks) {
        val now = System.currentTimeMillis()
        val nextDone = task.done == 0L
        val (updated, undo) = TaskActions.setTasksDone(db, listOf(task._id), nextDone, now)
        if (updated > 0) {
            if (nextDone) DesktopPetController.onYiqiGoalCompleted(task.title)
            pushUndo(undo, if (nextDone) "已完成「${task.title}」" else "已重新打开「${task.title}」")
        }
    }

    fun rescheduleTasks(ids: List<Long>, targetDate: LocalDate) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val (updated, undo) = TaskActions.rescheduleTasksToDateWithUndo(db, ids, targetDate, desktopZone, now)
        if (updated > 0) {
            pushUndo(undo, "已将 $updated 条待办改期到 ${targetDate.monthNumber}月${targetDate.dayOfMonth}日")
        } else {
            statusNotice = "没有可改期的待办"
        }
    }

    fun rescheduleNextWeek(ids: List<Long>) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val (updated, undo) = TaskActions.rescheduleTasksNextWeek(db, ids, desktopZone, now)
        if (updated > 0) pushUndo(undo, "已将 $updated 条待办改期到下周")
        else statusNotice = "没有可改期到下周的已排期待办"
    }

    fun deferOneHour(task: Tasks) {
        if (task.due == null) {
            statusNotice = "无排期不可延后 1 小时"
            return
        }
        val result = TaskActions.deferTaskOneHour(db, task._id, System.currentTimeMillis())
        if (result != null) pushUndo(result.second, "已延后 1 小时「${task.title}」")
        else statusNotice = "无排期不可延后 1 小时"
    }

    fun setPriority(ids: List<Long>, priority: Long) {
        if (ids.isEmpty()) return
        val (updated, undo) = TaskActions.setTasksPriority(db, ids, priority, System.currentTimeMillis())
        if (updated > 0) pushUndo(undo, "已将 $updated 条待办调整为${Pal.priorityFullLabel(priority)}")
    }

    fun toggleTodayFocusAction(task: Tasks) {
        val result = DesktopApp.toggleTodayFocus(task._id)
        statusNotice = when (result) {
            ToggleFocusResult.ADDED -> "已设为今日重点「${task.title}」"
            ToggleFocusResult.REMOVED -> "已取消今日重点「${task.title}」"
            ToggleFocusResult.LIMIT_REACHED -> "今日重点最多 3 项，请先取消一项后再设置"
        }
        DesktopApp.bump()
    }

    fun duplicateTaskAction(task: Tasks, date: LocalDate? = null) {
        val now = System.currentTimeMillis()
        val newId = TaskActions.duplicateTask(db, task._id, now, targetDate = date, zone = desktopZone)
        if (newId != null) {
            focusedRowTaskId = newId
            statusNotice = "已复制「${task.title}」"
            undoStack.pushCustom(
                "复制待办",
                redoBlock = {
                    val redoNow = System.currentTimeMillis()
                    runCatching { db.yiqi.tasksQueries.restoreTask(redoNow, newId) }
                },
            ) {
                val undoNow = System.currentTimeMillis()
                if (runCatching { db.yiqi.tasksQueries.softDeleteTask(undoNow, undoNow, newId) }.isSuccess) {
                    DesktopApp.bump()
                }
            }
            undoStackTick++
            undoBanner = DesktopUndoBanner(
                message = "已复制「${task.title}」",
                onUndo = {
                    val undoNow = System.currentTimeMillis()
                    undoStack.removeLatestCustom("复制待办")
                    db.yiqi.tasksQueries.softDeleteTask(undoNow, undoNow, newId)
                    undoStackTick++
                    DesktopApp.bump()
                },
            )
            DesktopApp.bump()
        }
    }

    fun returnToIdeaAction(task: Tasks) {
        if (task._id == selectedTaskId && onReturnEditingTask != null) {
            onReturnEditingTask()
            return
        }
        val result = IdeaActions.returnTaskToIdea(db, task._id, System.currentTimeMillis())
        if (result != null) {
            statusNotice = "已退回「想法」"
            DesktopApp.bump()
        }
    }

    fun submitQuadrantQuickTask(rawText: String, quadrant: TaskGrouper.PlanQuadrant) {
        val raw = rawText.trim()
        if (raw.isEmpty()) return
        val now = System.currentTimeMillis()
        val rich = QuickAdd.parseRich(raw, now, desktopZone, activeProjectOptions, null)
        if (rich.projectMention.state == QuickAdd.ProjectMatchState.AMBIGUOUS) {
            statusNotice = "有重名项目，请选择：${rich.projectMention.candidates.joinToString(" / ") { it.title }}"
            return
        }
        val taskTitle = rich.title.trim().ifBlank { raw }
        val due = if (rich.due > 0L) rich.due else tomorrow9amMillis()
        val end = rich.end.takeIf { it > due && rich.due > 0L }
        val priority = if (rich.hasExplicitPriority) rich.priority.toLong() else quadrant.priorityValue
        val filterProject = if (filterOnlyNoProject) null else filterProjectId?.takeIf { it in aliveProjectIds }
        val targetProjectId = (rich.projectMention.matchedProjectId ?: filterProject)?.takeIf { it in aliveProjectIds }
        val uuid = UUID.randomUUID().toString()
        db.yiqi.transaction {
            if (targetProjectId != null) {
                val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(targetProjectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.tasksQueries.insertProjectTask(
                    taskTitle,
                    "",
                    priority,
                    now,
                    due,
                    end,
                    targetProjectId,
                    sort,
                    uuid,
                    now,
                )
            } else {
                db.yiqi.tasksQueries.insertOneOff(
                    taskTitle,
                    "",
                    priority,
                    0L,
                    now,
                    due,
                    end,
                    null,
                    uuid,
                    now,
                )
            }
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            Reminds.replace(db, id, listOf(0))
        }
        val projectName = targetProjectId?.let { projectsById[it]?.title }
        statusNotice = if (projectName != null) "已加入「$projectName」· ${quadrant.shortTitle}「${dateHead(due)} ${timeOf(due)}」"
        else "已加入${quadrant.shortTitle}「${dateHead(due)} ${timeOf(due)}」"
        DesktopApp.bump()
    }

    fun handleRowClick(task: Tasks, ctrl: Boolean, shift: Boolean) {
        if (ctrl || shift) {
            val (nextSel, nextAnchor) = updateSelectionOnRowClick(
                visibleTaskIds, selectedIds, selectionAnchorId, task._id, ctrl, shift,
            )
            selectedIds = nextSel
            selectionAnchorId = nextAnchor
            if (nextSel.isNotEmpty()) selectingMode = true
            focusedRowTaskId = task._id
        } else if (selectingMode) {
            val (nextSel, nextAnchor) = updateSelectionOnRowClick(
                visibleTaskIds, selectedIds, selectionAnchorId, task._id, false, false,
            )
            selectedIds = nextSel
            selectionAnchorId = nextAnchor
            focusedRowTaskId = task._id
        } else {
            focusedRowTaskId = task._id
            onEdit(task._id, null, null)
        }
    }

    fun weekTargetAt(pos: Offset): LocalDate? =
        resolveWeekDropDate(
            dayHeaderTopY = dayHeaderTopY,
            pointerY = pos.y,
            overdueBottomY = if (sections.any { it.key == "overdue" }) overdueBottomY else null,
        )

    fun rowActionsFor(task: Tasks): TaskRowActionHandlers {
        val done = task.done != 0L
        val isTodayTask = task.due != null && local(task.due!!).date <= rolloverDate
        val isFocus = task._id in focusIds
        return TaskRowActionHandlers(
            done = done,
            isTodayFocus = isFocus,
            canToggleFocus = isFocus || (!done && isTodayTask),
            showConvertLegacy = task.project_id == null && subCountsByTask[task._id]?.second?.let { it > 0 } == true,
            onEdit = { onEdit(task._id, null, null) },
            onToggleDone = { toggleTaskDone(task) },
            onToggleFocus = { toggleTodayFocusAction(task) },
            onRescheduleToday = { rescheduleTasks(listOf(task._id), local(System.currentTimeMillis()).date) },
            onRescheduleTomorrow = { rescheduleTasks(listOf(task._id), local(System.currentTimeMillis()).date.plus(DatePeriod(days = 1))) },
            canDefer = task.due != null,
            onDeferOneHour = { deferOneHour(task) },
            onRescheduleNextWeek = {
                if (task.due == null) statusNotice = "无排期不可改期到下周"
                else rescheduleNextWeek(listOf(task._id))
            },
            onPickDate = { datePickerTargets = listOf(task._id) },
            onSetPriority = { p -> setPriority(listOf(task._id), p) },
            onMoveToProject = { moveTaskIds = listOf(task._id) },
            onAddSubtask = { onAddSubtask(task._id) },
            onDuplicate = { duplicateTaskAction(task) },
            onDuplicateAt = { duplicateSource = task },
            onReturnToIdea = { returnToIdeaAction(task) },
            onConvertLegacy = { legacyConvertInitial = task._id },
            onDelete = { deletingTask = task },
        )
    }

    // ---- 快捷键解析与执行（由 Main 窗口级 onPreviewKeyEvent 调用） ----
    val shortcutContext = TaskShortcutContext(
        textInputFocused = searchFocused || quickFocused || boardQuickFocusedKeys.isNotEmpty(),
        imeComposing = (quickFocused && quickText.composition != null) || searchFocused || boardQuickFocusedKeys.isNotEmpty(),
        hasAutocompleteOpen = quickAutocompleteVisible,
        hasSelectingMode = selectingMode,
        hasDrawerOpen = hasDetailDrawerOpen,
        focusedTaskId = focusedRowTaskId?.takeIf { it in visibleTaskIds } ?: selectedTaskId?.takeIf { it in visibleTaskIds },
        selectedIds = selectedIds,
        canUndo = undoStack.canUndo,
        canRedo = undoStack.canRedo,
    )

    fun closeAutocomplete() {
        quickSuppressed = true
    }

    fun executeShortcut(action: TaskListShortcut): Boolean {
        val now = System.currentTimeMillis()
        when (action) {
            TaskListShortcut.NONE -> return false
            TaskListShortcut.ESCAPE -> {
                return when {
                    quickAutocompleteVisible -> { closeAutocomplete(); true }
                    filterPopoverOpen -> { filterPopoverOpen = false; true }
                    viewMenuOpen -> { viewMenuOpen = false; true }
                    selectingMode -> {
                        selectingMode = false
                        selectedIds = emptySet()
                        selectionAnchorId = null
                        true
                    }
                    hasDetailDrawerOpen -> { onCloseDetailDrawer(); true }
                    else -> false
                }
            }
            TaskListShortcut.NEW_TASK -> {
                onEdit(-1L, if (listKey == "plan") tomorrow9amMillis() else null, null)
                return true
            }
            TaskListShortcut.UNDO -> {
                val ok = undoStack.popAndUndo(db, now)
                if (ok) {
                    undoBanner = null
                    undoStackTick++
                    statusNotice = "已撤销最近操作"
                    DesktopApp.bump()
                }
                return ok
            }
            TaskListShortcut.REDO -> {
                val ok = undoStack.popAndRedo()
                if (ok) {
                    undoStackTick++
                    statusNotice = "已重做操作"
                    DesktopApp.bump()
                }
                return ok
            }
            TaskListShortcut.DUPLICATE -> {
                val targetIds = if (selectedIds.size > 1) selectedIds.toList()
                else listOfNotNull(focusedRowTaskId ?: selectedIds.firstOrNull() ?: selectedTaskId)
                if (targetIds.isEmpty()) return false
                val targets = targetIds.mapNotNull { tid -> all.firstOrNull { task -> task._id == tid } }
                if (targets.isEmpty()) return false
                targets.forEach { duplicateTaskAction(it) }
                if (targets.size > 1) statusNotice = "已复制 ${targets.size} 项待办"
                return true
            }
            TaskListShortcut.SELECT_ALL -> {
                if (visibleTaskIds.isEmpty()) return false
                selectedIds = selectAllVisible(visibleTaskIds)
                selectionAnchorId = visibleTaskIds.firstOrNull()
                selectingMode = true
                focusedRowTaskId = focusedRowTaskId?.takeIf { it in selectedIds } ?: visibleTaskIds.firstOrNull()
                return true
            }
            TaskListShortcut.DELETE -> {
                val targets = if (selectedIds.isNotEmpty()) selectedIds.toList()
                else listOfNotNull(focusedRowTaskId ?: selectedTaskId).filter { it in visibleTaskIds }
                if (targets.isEmpty()) return false
                if (targets.size == 1) {
                    val t = all.firstOrNull { it._id == targets.first() } ?: return false
                    deletingTask = t
                } else {
                    selectedIds = targets.toSet()
                    selectingMode = true
                    confirmBatchDelete = true
                }
                return true
            }
            TaskListShortcut.TOGGLE_DONE -> {
                if (selectedIds.size > 1) {
                    val selectedTasks = all.filter { it._id in selectedIds }
                    val anyIncomplete = selectedTasks.any { it.done == 0L }
                    val (updated, undo) = TaskActions.setTasksDone(db, selectedIds, anyIncomplete, now)
                    if (updated > 0) {
                        if (anyIncomplete) selectedTasks.filter { it.done == 0L }.forEach {
                            DesktopPetController.onYiqiGoalCompleted(it.title)
                        }
                        pushUndo(undo, if (anyIncomplete) "已批量完成 $updated 项待办" else "已批量重新打开 $updated 项待办")
                    }
                    return true
                }
                val id = selectedIds.singleOrNull() ?: focusedRowTaskId ?: selectedTaskId ?: return false
                val t = all.firstOrNull { it._id == id } ?: return false
                toggleTaskDone(t)
                return true
            }
            TaskListShortcut.MOVE_UP, TaskListShortcut.MOVE_DOWN -> {
                if (visibleTaskIds.isEmpty()) return false
                val current = focusedRowTaskId?.let { visibleTaskIds.indexOf(it) }?.takeIf { it >= 0 }
                    ?: selectedIds.firstOrNull()?.let { visibleTaskIds.indexOf(it) }?.takeIf { it >= 0 }
                    ?: -1
                val delta = if (action == TaskListShortcut.MOVE_UP) -1 else 1
                val next = if (current < 0) {
                    if (delta > 0) 0 else visibleTaskIds.lastIndex
                } else {
                    (current + delta).coerceIn(0, visibleTaskIds.lastIndex)
                }
                val targetId = visibleTaskIds[next]
                focusedRowTaskId = targetId
                // LazyColumn 真实 item 下标：每个分区头 1 项；空日期占位 1 项；其余每条任务独立 1 项
                var flatIndex = -1
                if (!isPlanBoard) {
                    var idx = 0
                    outer@ for (section in sections) {
                        idx++ // header item("sec-${section.key}")
                        val collapsed = collapsedGroups[section.key] ?:
                            (section.defaultCollapsed || (section.title == "已完成" && listKey != "done"))
                        if (!collapsed) {
                            if (section.tasks.isEmpty()) {
                                if (listKey == "week" && !searching && section.targetDate != null) {
                                    idx++ // empty-${section.key} 占位 item
                                }
                            } else {
                                for (t in section.tasks) {
                                    if (t._id == targetId) { flatIndex = idx; break@outer }
                                    idx++
                                }
                            }
                        }
                    }
                }
                if (flatIndex >= 0) scope.launch { listState.animateScrollToItem(flatIndex.coerceAtLeast(0)) }
                return true
            }
            TaskListShortcut.OPEN_DETAIL -> {
                val id = focusedRowTaskId ?: selectedIds.singleOrNull() ?: selectedTaskId ?: return false
                val t = all.firstOrNull { it._id == id && it._id in visibleTaskIds } ?: return false
                focusedRowTaskId = t._id
                onEdit(t._id, null, null)
                return true
            }
            TaskListShortcut.RESCHEDULE_TODAY -> {
                val targets = if (selectedIds.isNotEmpty()) selectedIds.toList()
                else listOfNotNull(focusedRowTaskId ?: selectedTaskId).filter { it in visibleTaskIds }
                if (targets.isEmpty()) return false
                rescheduleTasks(targets, local(now).date)
                return true
            }
            TaskListShortcut.RESCHEDULE_TOMORROW -> {
                val targets = if (selectedIds.isNotEmpty()) selectedIds.toList()
                else listOfNotNull(focusedRowTaskId ?: selectedTaskId).filter { it in visibleTaskIds }
                if (targets.isEmpty()) return false
                rescheduleTasks(targets, local(now).date.plus(DatePeriod(days = 1)))
                return true
            }
            TaskListShortcut.PRIORITY_HIGH,
            TaskListShortcut.PRIORITY_MEDIUM,
            TaskListShortcut.PRIORITY_LOW,
            TaskListShortcut.PRIORITY_NONE,
            -> {
                val targets = if (selectedIds.isNotEmpty()) selectedIds.toList()
                else listOfNotNull(focusedRowTaskId ?: selectedTaskId).filter { it in visibleTaskIds }
                if (targets.isEmpty()) return false
                val prio = when (action) {
                    TaskListShortcut.PRIORITY_HIGH -> 3L
                    TaskListShortcut.PRIORITY_MEDIUM -> 2L
                    TaskListShortcut.PRIORITY_LOW -> 1L
                    else -> 0L
                }
                setPriority(targets, prio)
                return true
            }
        }
    }

    SideEffect {
        onShortcutContextChange(shortcutContext)
        onRegisterShortcutExecutor { action -> executeShortcut(action) }
    }
    DisposableEffect(Unit) {
        onDispose {
            onRegisterShortcutExecutor(null)
            onShortcutContextChange(TaskShortcutContext())
        }
    }

    // 本地模态日期选择对话框状态
    val paletteReset = {
        standaloneSubtasksOnly = false
        filterProjectId = null
        filterOnlyNoProject = false
        filterPriority = null
        filterOnlyWithReminders = false
        filterOnlyWithSubtasks = false
        completionFilter = CompletionFilter.ALL
        showAllActiveFilterTags = false
    }
    val viewRawTasks = remember(all, listKey, version, todayGroupMode, focusIds, projectsById, timeAnchorMs) {
        val nowForRaw = System.currentTimeMillis()
        when (listKey) {
            "today" -> TaskGrouper.todaySections(all, projectsById, focusIds, todayGroupMode, desktopZone, nowForRaw)
                .flatMap { it.tasks }.distinctBy { it._id }
            "week" -> TaskGrouper.next7DaysSections(all, desktopZone, nowForRaw, includeEmptyDays = false)
                .flatMap { it.tasks }.distinctBy { it._id }
            "plan" -> DesktopTaskFilters.planListGroupsWithCompletedToday(all, desktopZone, nowForRaw)
                .flatMap { it.second }.distinctBy { it._id }
            else -> TaskGrouper.group(all, listKey, desktopZone, nowForRaw)
                .flatMap { it.second }.distinctBy { it._id }
        }
    }
    val allCompletedInView = viewRawTasks.isNotEmpty() && viewRawTasks.all { it.done != 0L }
    val emptyKind = resolveTaskEmptyKind(
        listKey = listKey,
        searchQuery = searchQuery,
        hasActiveFilters = !filterSummary.isDefault,
        totalInViewBeforeFilterAndSearch = viewRawTasks.size,
        visibleTaskCount = visibleTaskIds.size,
        allCompletedInView = allCompletedInView,
    )

    val quickControlsExpanded = shouldExpandQuickAddControls(
        focused = quickFocused,
        hasText = quickText.text.isNotBlank(),
        hasNonDefaultPreset = quickDayMode != 0 || quickProjectId != null,
        menuOpen = quickDateMenuOpen || quickProjectMenuOpen,
        autocompleteVisible = quickAutocompleteVisible,
    )
    val quickPresetHint = quickAddPresetSummary(
        isProjectScope = false,
        dayMode = quickDayMode,
        projectName = quickProjectId?.let { projectsById[it]?.title },
    )

    val overviewEnabled = DesktopApp.todayOverviewEnabled.value
    var pendingJumpToOverdue by remember { mutableStateOf(false) }
    LaunchedEffect(pendingJumpToOverdue, sections, collapsedGroups, listKey, searching) {
        if (!pendingJumpToOverdue) return@LaunchedEffect
        if (listKey != "today" || searching) return@LaunchedEffect
        val isWeekViewForIdx = false
        val meta = sections.map { section ->
            val defaultCollapsed = section.defaultCollapsed || (section.title == "已完成" && listKey != "done")
            val collapsed = collapsedGroups[section.key] ?: defaultCollapsed
            val itemCount = if (section.tasks.isEmpty() && isWeekViewForIdx && section.targetDate != null) 1 else section.tasks.size
            Triple(section.key, itemCount, collapsed)
        }
        val targetIdx = findSectionHeaderLazyIndex(meta, "overdue")
        if (targetIdx != null) {
            pendingJumpToOverdue = false
            listState.animateScrollToItem(targetIdx)
        } else {
            pendingJumpToOverdue = false
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val overview = showTodayOverview(maxWidth.value, listKey, hasDetailDrawerOpen, overviewEnabled)
        val overviewWidth = if (overview) 326.dp else 0.dp
        val bodyWidth = if (isPlanBoard) 1480.dp else 1280.dp
        if (overview) {
            Box(Modifier.widthIn(max = bodyWidth + overviewWidth).fillMaxSize()) {
                TodayOverview(
                    tasks = viewRawTasks,
                    snapshot = snapshot,
                    onTask = { onEdit(it, null, null) },
                    onHabit = onOverviewHabit,
                    onCalendar = onOpenCalendar,
                    onToggleTaskDone = { task -> toggleTaskDone(task) },
                    onCheckInHabit = { habit ->
                        val checkInNow = System.currentTimeMillis()
                        val todayYmd = HabitMath.todayYmd(checkInNow, desktopZone).toLong()
                        val next = HabitCheckIn.toggleSingleOrIncrement(habit, todayYmd, checkInNow)
                        val target = habit.target_count.toInt().coerceAtLeast(1)
                        DesktopApp.bump()
                        if (target <= 1) {
                            statusNotice = if (next >= 1) "已打卡「${habit.title}」" else "已取消今日打卡「${habit.title}」"
                        } else {
                            val unit = habit.unit.trim()
                            statusNotice = "已打卡「${habit.title}」$next/$target${if (unit.isNotEmpty()) " $unit" else ""}"
                        }
                        if (next >= target) {
                            DesktopPetController.onYiqiGoalCompleted(habit.title)
                        }
                    },
                    onJumpToOverdue = {
                        if (searchQuery.isNotBlank()) onSearchChange("")
                        if (!filterSummary.isDefault) paletteReset()
                        collapsedGroups = collapsedGroups + ("overdue" to false)
                        pendingJumpToOverdue = true
                    },
                    modifier = Modifier.align(Alignment.TopEnd).width(overviewWidth).fillMaxHeight()
                        .padding(start = 12.dp, end = 20.dp, top = DesignTokens.pagePaddingV, bottom = 16.dp),
                )
            }
        }
        BoxWithConstraints(
            Modifier.widthIn(max = bodyWidth + overviewWidth).padding(end = overviewWidth)
                .fillMaxSize()
                .padding(horizontal = DesignTokens.pagePaddingH, vertical = DesignTokens.pagePaddingV),
        ) {
            val toolbarLayout = resolveTasksToolbarLayout(maxWidth.value, listKey == "plan")
            val compactBar = toolbarLayout.compactSearch
            var compactSearchExpanded by remember { mutableStateOf(false) }
            val showSearchBox = !compactBar || compactSearchExpanded || searchQuery.isNotBlank()
            val searchingInCompactBar = compactBar && showSearchBox
            val compactActions = toolbarLayout.compactActions || searchingInCompactBar
            val reserveRowActions = maxWidth >= 640.dp
            val showTodayDate = maxWidth >= 860.dp
            val projectWidth = (maxWidth * 0.19f).coerceIn(92.dp, 240.dp)
            LaunchedEffect(compactBar, searchQuery) {
                if (compactBar && searchQuery.isNotBlank()) compactSearchExpanded = true
            }
            LaunchedEffect(compactSearchExpanded) {
                if (compactBar && compactSearchExpanded) {
                    delay(30)
                    runCatching { searchFocus.requestFocus() }
                }
            }
            Column(Modifier.fillMaxSize()) {
                if (listKey == "today" && DesktopPetController.offerPet.value) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("启用桌宠陪伴和提醒？可随时在设置中更改。", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { DesktopPetController.setEnabled(false) }) { Text("暂不开启") }
                        TextButton(onClick = { DesktopPetController.setEnabled(true) }) { Text("启用桌宠") }
                    }
                }
                // 单行精简顶栏：标题（+数量） + 搜索 + 筛选（按需浮层） + 视图菜单 + 新建待办
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (compactActions) 4.dp else 6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (!searchingInCompactBar) {
                        Text(
                            if (compactActions && listKey == "plan") "计划" else title,
                            fontSize = DesignTokens.pageTitle,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = if (compactActions) 112.dp else 158.dp),
                        )
                    }
                    if (listKey == "today" && showTodayDate && !searching && filterSummary.isDefault) {
                        val done = viewRawTasks.count { it.done != 0L }
                        Text(
                            "${dateHead(timeAnchorMs)}  ·  待办 ${viewRawTasks.size - done}  已完成 $done",
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                    } else if (visibleTaskIds.isNotEmpty() && !compactActions) {
                        Text(
                            "${visibleTaskIds.size}",
                            fontSize = 13.5.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (listKey == "plan") {
                        Spacer(Modifier.width(if (compactActions) 2.dp else 6.dp))
                        SingleChoiceSegmentedButtonRow(Modifier.width(if (compactActions) 118.dp else 132.dp).height(34.dp)) {
                            listOf(true to "优先级", false to "列表").forEachIndexed { idx, (board, label) ->
                                SegmentedButton(
                                    selected = planBoardMode == board,
                                    onClick = {
                                        planBoardMode = board
                                        DesktopApp.setPlanBoardMode(board)
                                    },
                                    icon = {},
                                    shape = SegmentedButtonDefaults.itemShape(idx, 2),
                                ) { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            }
                        }
                        if (!compactActions) {
                            DesktopHelpTooltipIcon("高 / 中 / 低三栏优先级视图，可拖动卡片调整优先级", dark)
                        }
                    }
                    if (!searchingInCompactBar) Spacer(Modifier.weight(1f))
                    if (showSearchBox) {
                        DesktopSearchBox(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            placeholder = if (compactBar) "搜索" else "搜索待办 (Ctrl+F)",
                            focusRequester = searchFocus,
                            modifier = (if (searchingInCompactBar) Modifier.weight(1f) else Modifier.width(200.dp))
                                .onFocusChanged { searchFocused = it.hasFocus },
                        )
                        if (compactBar && searchQuery.isEmpty()) {
                            DesktopToolbarIconButton(
                                tooltip = "收起搜索",
                                icon = Icons.Filled.Close,
                                dark = dark,
                                onClick = { compactSearchExpanded = false },
                            )
                        }
                    } else {
                        DesktopToolbarIconButton(
                            tooltip = "搜索待办",
                            shortcut = "Ctrl+F",
                            icon = Icons.Filled.Search,
                            modifier = Modifier
                                .focusRequester(searchFocus)
                                .focusable()
                                .onFocusChanged { if (it.isFocused) compactSearchExpanded = true },
                            dark = dark,
                            onClick = {
                                compactSearchExpanded = true
                            },
                        )
                    }
                    // 筛选浮层按钮（默认不占用常驻筛选行）
                    if (filterBarVisible) {
                        Box {
                            if (compactActions) {
                                DesktopToolbarIconButton(
                                    tooltip = if (filterSummary.isDefault) "筛选" else "筛选（已选 ${filterSummary.activeCount} 项）",
                                    icon = IcPlan,
                                    active = !filterSummary.isDefault || filterPopoverOpen,
                                    badgeCount = filterSummary.activeCount,
                                    dark = dark,
                                    onClick = { filterPopoverOpen = !filterPopoverOpen },
                                )
                            } else {
                                DesktopSubtleButton(
                                    label = "筛选",
                                    active = !filterSummary.isDefault || filterPopoverOpen,
                                    badgeCount = filterSummary.activeCount,
                                    dark = dark,
                                    onClick = { filterPopoverOpen = !filterPopoverOpen },
                                )
                            }
                            TaskFilterPopover(
                                expanded = filterPopoverOpen,
                                onDismissRequest = { filterPopoverOpen = false },
                                dark = dark,
                                aliveProjects = aliveProjects,
                                filterProjectId = filterProjectId,
                                filterOnlyNoProject = filterOnlyNoProject,
                                onProjectFilterChange = { pid, noProject ->
                                    filterProjectId = pid
                                    filterOnlyNoProject = noProject
                                },
                                filterPriority = filterPriority,
                                onPriorityFilterChange = { filterPriority = it },
                                filterOnlyWithReminders = filterOnlyWithReminders,
                                onToggleReminders = { filterOnlyWithReminders = !filterOnlyWithReminders },
                                filterOnlyWithSubtasks = filterOnlyWithSubtasks,
                                onToggleSubtasks = { filterOnlyWithSubtasks = !filterOnlyWithSubtasks },
                                subtaskMatchCount = subtaskMatchCount,
                                completionFilter = completionFilter,
                                hideCompletedOption = listKey == "week",
                                onCompletionFilterChange = { completionFilter = it },
                                isDefault = filterSummary.isDefault,
                                onReset = { paletteReset(); filterPopoverOpen = false },
                                onViews = { filterPopoverOpen = false; showViews = true },
                            )
                        }
                    } else {
                        QuickDatePill(
                            label = "有子任务 ($subtaskMatchCount)",
                            selected = standaloneSubtasksOnly,
                            dark = dark,
                            onClick = { standaloneSubtasksOnly = !standaloneSubtasksOnly },
                        )
                    }
                    // 统一视图菜单：收纳分组方式 / 显示密度 / 多选
                    Box {
                        if (compactActions) {
                            DesktopToolbarIconButton(
                                tooltip = "视图与更多",
                                icon = Icons.Filled.MoreVert,
                                active = viewMenuOpen || selectingMode,
                                dark = dark,
                                onClick = { viewMenuOpen = !viewMenuOpen },
                            )
                        } else {
                            DesktopSubtleButton(
                                label = "视图",
                                icon = Icons.Filled.MoreVert,
                                active = viewMenuOpen || selectingMode,
                                dark = dark,
                                onClick = { viewMenuOpen = !viewMenuOpen },
                            )
                        }
                        DesktopContextMenu(
                            expanded = viewMenuOpen,
                            offset = DpOffset((-130).dp, 4.dp),
                            onDismissRequest = { viewMenuOpen = false },
                        ) {
                            if (listKey == "today") {
                                DesktopMenuItem(
                                    label = "宽屏显示今日概览",
                                    icon = if (overviewEnabled) Icons.Filled.Check else null,
                                ) {
                                    DesktopApp.setTodayOverviewEnabled(!overviewEnabled)
                                    viewMenuOpen = false
                                }
                                DesktopMenuDivider()
                                Text(
                                    "分组方式",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                                listOf(
                                    TodayGroupMode.TIME to "按时间",
                                    TodayGroupMode.PROJECT to "按项目",
                                    TodayGroupMode.PRIORITY to "按优先级",
                                ).forEach { (mode, label) ->
                                    DesktopMenuItem(
                                        label = label,
                                        icon = if (todayGroupMode == mode) Icons.Filled.Check else null,
                                        color = if (todayGroupMode == mode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        onClick = {
                                            todayGroupMode = mode
                                            DesktopApp.setTodayGroupMode(mode.name.lowercase())
                                            viewMenuOpen = false
                                        },
                                    )
                                }
                                DesktopMenuDivider()
                            }
                            Text(
                                "排序方式",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                            listOf(
                                "default" to "默认",
                                "time" to "按时间",
                                "priority" to "按优先级",
                                "title" to "按标题",
                            ).forEach { (smKey, smLabel) ->
                                DesktopMenuItem(
                                    label = smLabel,
                                    icon = if (taskSortMode == smKey) Icons.Filled.Check else null,
                                    color = if (taskSortMode == smKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    onClick = {
                                        taskSortMode = smKey
                                        DesktopApp.setTaskSortMode(smKey)
                                        viewMenuOpen = false
                                    },
                                )
                            }
                            DesktopMenuDivider()
                            Text(
                                "显示密度",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                            TaskListDensity.entries.forEach { d ->
                                DesktopMenuItem(
                                    label = d.label,
                                    icon = if (listDensity == d) Icons.Filled.Check else null,
                                    color = if (listDensity == d) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    onClick = {
                                        DesktopApp.setTaskListDensity(d)
                                        viewMenuOpen = false
                                    },
                                )
                            }
                            DesktopMenuDivider()
                            DesktopMenuItem(
                                label = if (selectingMode) "退出多选" else "多选",
                                icon = Icons.Filled.Check,
                                onClick = {
                                    viewMenuOpen = false
                                    selectingMode = !selectingMode
                                    if (!selectingMode) {
                                        selectedIds = emptySet()
                                        selectionAnchorId = null
                                    }
                                },
                            )
                        }
                    }
                    Button(
                        onClick = { onEdit(-1L, if (listKey == "plan") tomorrow9amMillis() else null, null) },
                        shape = RoundedCornerShape(DesignTokens.button),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = if (compactActions) 10.dp else 14.dp,
                            vertical = 6.dp,
                        ),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Icon(Icons.Filled.Add, if (compactActions) "新建待办" else null, Modifier.size(16.dp))
                        if (!compactActions) {
                            Spacer(Modifier.width(4.dp))
                            Text("新建待办", fontSize = 13.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }

                // 单行轻量快速添加条：未聚焦极简 / 聚焦或有草稿时同行展开日期与项目选项（零高度跳动）；已完成视图隐藏
                if (!isPlanBoard && listKey != "done") {
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(DesignTokens.button))
                                    .background(if (quickFocused) MaterialTheme.colorScheme.surface else Pal.subtleSurfaceBg(dark))
                                    .then(
                                        if (quickFocused) {
                                            Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(DesignTokens.button))
                                        } else Modifier,
                                    )
                                    .padding(start = 12.dp, end = 6.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Add,
                                    null,
                                    Modifier.size(16.dp),
                                    tint = if (quickFocused) Candy.iconTint(DomainKind.TASK, dark) else MaterialTheme.colorScheme.outline,
                                )
                                Spacer(Modifier.width(8.dp))
                                androidx.compose.foundation.text.BasicTextField(
                                    value = quickText,
                                    onValueChange = {
                                        quickText = it
                                        quickSuppressed = false
                                        quickAutocompleteIndex = 0
                                    },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 13.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier.weight(1f).widthIn(min = 120.dp).height(34.dp)
                                        .onFocusChanged { quickFocused = it.isFocused }
                                        .onPreviewKeyEvent { ev ->
                                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            val ctx = quickAutoCtx
                                            if (quickAutocompleteVisible && ctx != null) {
                                                when (ev.key) {
                                                    Key.Tab -> {
                                                        val chosen = ctx.suggestions[quickAutocompleteIndex.coerceIn(0, ctx.suggestions.lastIndex)]
                                                        val (updated, cursor) = QuickAdd.applyProjectAutocomplete(quickText.text, ctx, chosen)
                                                        quickText = TextFieldValue(updated, TextRange(cursor))
                                                        quickProjectId = chosen.id
                                                        quickSuppressed = true
                                                        true
                                                    }
                                                    Key.DirectionDown -> {
                                                        quickAutocompleteIndex = (quickAutocompleteIndex + 1) % ctx.suggestions.size
                                                        true
                                                    }
                                                    Key.DirectionUp -> {
                                                        quickAutocompleteIndex = (quickAutocompleteIndex - 1 + ctx.suggestions.size) % ctx.suggestions.size
                                                        true
                                                    }
                                                    Key.Escape -> {
                                                        quickSuppressed = true
                                                        true
                                                    }
                                                    else -> if (ev.shouldCommitOnEnter(quickText.composition)) {
                                                        submitQuickTask()
                                                        true
                                                    } else false
                                                }
                                            } else if (ev.shouldCommitOnEnter(quickText.composition)) {
                                                submitQuickTask()
                                                true
                                            } else if (ev.key == Key.Escape) {
                                                if (quickText.text.isNotEmpty()) {
                                                    quickText = TextFieldValue("")
                                                    quickProjectId = null
                                                    true
                                                } else false
                                            } else false
                                        }.trackTextFocus(),
                                    decorationBox = { inner ->
                                        Box(contentAlignment = Alignment.CenterStart) {
                                            if (quickText.text.isEmpty()) {
                                                Text(
                                                    "快速添加待办，试试「明天下午 3 点开会 #项目 !高」",
                                                    fontSize = 13.sp,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            inner()
                                        }
                                    },
                                )
                                if (quickControlsExpanded) {
                                    Box {
                                        QuickDatePill(
                                            label = when (quickDayMode) {
                                                1 -> "明天"
                                                2 -> "选日期…"
                                                else -> "今天"
                                            },
                                            selected = quickDayMode != 0,
                                            dark = dark,
                                            onClick = { quickDateMenuOpen = true },
                                        )
                                        DropdownMenu(expanded = quickDateMenuOpen, onDismissRequest = { quickDateMenuOpen = false }) {
                                            listOf(0 to "今天", 1 to "明天", 2 to "选日期…").forEach { (mode, label) ->
                                                DropdownMenuItem(
                                                    text = { Text(label, maxLines = 1, softWrap = false) },
                                                    onClick = {
                                                        quickDateMenuOpen = false
                                                        if (mode == 2) {
                                                            val rich = quickParsed
                                                            openQuickDateEditor(
                                                                QuickAddDraft(
                                                                    rawText = quickText.text.trim(),
                                                                    title = rich.title.trim().ifBlank { quickText.text.trim() },
                                                                    due = rich.due.takeIf { it > 0L },
                                                                    end = rich.end.takeIf { it > 0L && rich.due > 0L && it > rich.due },
                                                                    priority = rich.priority,
                                                                    projectId = rich.projectMention.matchedProjectId ?: explicitQuickProjectId,
                                                                ),
                                                            )
                                                        } else {
                                                            quickDayMode = mode
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Box {
                                        QuickDatePill(
                                            label = quickProjectId?.let { projectsById[it]?.title } ?: "无项目",
                                            selected = quickProjectId != null,
                                            dark = dark,
                                            onClick = { quickProjectMenuOpen = true },
                                        )
                                        DropdownMenu(expanded = quickProjectMenuOpen, onDismissRequest = { quickProjectMenuOpen = false }) {
                                            DropdownMenuItem(
                                                text = { Text("无项目") },
                                                onClick = { quickProjectMenuOpen = false; quickProjectId = null },
                                            )
                                            ProjectMath.sortProjects(aliveProjects).forEach { p ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Box(Modifier.size(9.dp).clip(CircleShape).background(projectTint(p, dark)))
                                                            Spacer(Modifier.width(7.dp))
                                                            Text(p.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                            if (p.status != ProjectMath.ProjectStatus.ACTIVE) {
                                                                Spacer(Modifier.width(6.dp))
                                                                Text(if (p.status == ProjectMath.ProjectStatus.ARCHIVED) "已归档" else "已完成", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                                            }
                                                        }
                                                    },
                                                    onClick = { quickProjectMenuOpen = false; quickProjectId = p._id },
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text("+ 新建项目并关联", color = MaterialTheme.colorScheme.primary) },
                                                onClick = { quickProjectMenuOpen = false; showNewQuickProject = true },
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Box(
                                        Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary)
                                            .clickable { submitQuickTask() },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Filled.Check, "添加待办", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimary)
                                    }
                                } else {
                                    if (!quickPresetHint.isNullOrBlank()) {
                                        Text(
                                            quickPresetHint,
                                            fontSize = 12.sp,
                                            color = Pal.selectedTextColor(dark),
                                            modifier = Modifier.padding(end = 6.dp),
                                        )
                                    }
                                    Text(
                                        "↵",
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                    )
                                }
                            }

                            if (quickAutocompleteVisible && quickAutoCtx != null) {
                                val ctx = quickAutoCtx
                                Surface(
                                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                                    shape = RoundedCornerShape(DesignTokens.card),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    shadowElevation = 3.dp,
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                        ctx.suggestions.forEachIndexed { idx, option ->
                                            val highlighted = idx == quickAutocompleteIndex.coerceIn(0, ctx.suggestions.lastIndex)
                                            DesktopMenuItem(
                                                label = (if (highlighted) "▸ #" else "   #") + option.title,
                                                color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                onClick = {
                                                    val (updated, cursor) = QuickAdd.applyProjectAutocomplete(quickText.text, ctx, option)
                                                    quickText = TextFieldValue(updated, TextRange(cursor))
                                                    quickProjectId = option.id
                                                    quickSuppressed = true
                                                },
                                            )
                                        }
                                        Text(
                                            "↑↓ 选择 · Tab 补全 · Esc 关闭 · Enter 创建",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.outline,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }

                            if (quickText.text.isNotBlank()) {
                                val mention = quickParsed.projectMention
                                Column(
                                    Modifier.fillMaxWidth().padding(start = 12.dp, top = 5.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            "标题：${quickParsed.title.ifBlank { "（无标题）" }}",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (quickParsed.due > 0L) {
                                            val ldt = local(quickParsed.due)
                                            val dateText = "${ldt.month.number}月${ldt.day}日 ${"%02d:%02d".format(ldt.hour, ldt.minute)}" +
                                                if (quickParsed.end > quickParsed.due) {
                                                    "–${"%02d:%02d".format(local(quickParsed.end).hour, local(quickParsed.end).minute)}"
                                                } else ""
                                            Text(dateText, fontSize = 12.sp, color = Candy.ink(DomainKind.TASK, dark), maxLines = 1, softWrap = false)
                                        } else {
                                            val fallbackLabel = when (quickDayMode) {
                                                1 -> "默认明天 09:00"
                                                else -> "默认今天"
                                            }
                                            Text(fallbackLabel, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, softWrap = false)
                                        }
                                        when (mention.state) {
                                            QuickAdd.ProjectMatchState.MATCHED -> {
                                                val p = mention.matchedProjectId?.let { projectsById[it] }
                                                if (p != null) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                                            .background(projectTint(p, dark).copy(alpha = if (dark) 0.22f else 0.13f))
                                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                                    ) {
                                                        Box(Modifier.size(8.dp).clip(CircleShape).background(projectTint(p, dark)))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text(p.title, fontSize = 12.sp, color = Pal.projectTextTint(Color(p.color.toInt()), dark), maxLines = 1)
                                                    }
                                                }
                                            }
                                            QuickAdd.ProjectMatchState.AMBIGUOUS -> {
                                                Text("有重名项目，请选择：", fontSize = 12.sp, color = Pal.dangerColor(dark), maxLines = 1)
                                            }
                                            QuickAdd.ProjectMatchState.UNMATCHED -> {
                                                Text("未匹配 #${mention.rawQuery}，将保留原文本", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                                            }
                                            QuickAdd.ProjectMatchState.NONE -> {
                                                val selected = quickProjectId?.let { projectsById[it] }
                                                if (selected != null) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Box(Modifier.size(8.dp).clip(CircleShape).background(projectTint(selected, dark)))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text(selected.title, fontSize = 12.sp, color = Pal.projectTextTint(Color(selected.color.toInt()), dark), maxLines = 1)
                                                    }
                                                }
                                            }
                                        }
                                        if (quickParsed.hasExplicitPriority || quickParsed.priority > 0) {
                                            val p = quickParsed.priority.toLong()
                                            Box(
                                                Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                                    .background(Pal.prioritySoftBg(p, dark))
                                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                            ) {
                                                Text(Pal.priorityFullLabel(p), fontSize = 12.sp, color = Pal.priorityColor(p, dark), maxLines = 1, fontWeight = FontWeight.Medium)
                                            }
                                        }
                                    }
                                    if (mention.state == QuickAdd.ProjectMatchState.AMBIGUOUS) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            mention.candidates.forEach { c ->
                                                Box(
                                                    Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                                        .background(Candy.soft(DomainKind.TASK, dark))
                                                        .clickable { quickProjectId = c.id }
                                                        .padding(horizontal = 9.dp, vertical = 2.dp),
                                                ) { Text(c.title, fontSize = 12.sp, color = Candy.ink(DomainKind.TASK, dark), maxLines = 1) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(if (isPlanBoard) 8.dp else 0.dp))

                if (filterBarVisible && !filterSummary.isDefault) {
                    Spacer(Modifier.height(8.dp))
                    ActiveFiltersRow(
                        dark = dark,
                        summary = filterSummary,
                        matchCount = visibleTaskIds.size,
                        expanded = showAllActiveFilterTags,
                        onToggleExpanded = { showAllActiveFilterTags = !showAllActiveFilterTags },
                        onRemoveTag = { key ->
                            when (key) {
                                "project" -> { filterProjectId = null; filterOnlyNoProject = false }
                                "priority" -> filterPriority = null
                                "reminders" -> filterOnlyWithReminders = false
                                "subtasks" -> filterOnlyWithSubtasks = false
                                "completion" -> completionFilter = CompletionFilter.ALL
                            }
                        },
                        onResetAll = paletteReset,
                    )
                }

                if (selectingMode) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(DesignTokens.button))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("已选 ${selectedIds.size} 项", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                        TextButton(onClick = {
                            selectedIds = selectAllVisible(visibleTaskIds)
                            selectionAnchorId = visibleTaskIds.firstOrNull()
                        }) { Text("全选", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                        TextButton(enabled = selectedIds.isNotEmpty(), onClick = {
                            val now = System.currentTimeMillis()
                            val (updated, undo) = TaskActions.setTasksDone(db, selectedIds, true, now)
                            if (updated > 0) {
                                all.filter { it._id in selectedIds && it.done == 0L }.forEach {
                                    DesktopPetController.onYiqiGoalCompleted(it.title)
                                }
                                pushUndo(undo, "已批量完成 $updated 项待办")
                            }
                            selectedIds = emptySet()
                            selectionAnchorId = null
                            selectingMode = false
                        }) { Text("完成", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                        if (all.any { it._id in selectedIds && it.done != 0L }) {
                            TextButton(enabled = selectedIds.isNotEmpty(), onClick = {
                                val now = System.currentTimeMillis()
                                val (updated, undo) = TaskActions.setTasksDone(db, selectedIds, false, now)
                                if (updated > 0) {
                                    pushUndo(undo, "已批量重新打开 $updated 项待办")
                                }
                                selectedIds = emptySet()
                                selectionAnchorId = null
                                selectingMode = false
                            }) { Text("取消完成", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                        }
                        Box {
                            TextButton(enabled = selectedIds.isNotEmpty(), onClick = { showBatchPriority = true }) { Text("优先级", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                            DropdownMenu(expanded = showBatchPriority, onDismissRequest = { showBatchPriority = false }) {
                                listOf(
                                    TaskGrouper.PlanQuadrant.HIGH,
                                    TaskGrouper.PlanQuadrant.MEDIUM,
                                    TaskGrouper.PlanQuadrant.LOW,
                                ).forEach { q ->
                                    DropdownMenuItem(
                                        text = { Text("设为${Pal.priorityFullLabel(q.priorityValue)}") },
                                        onClick = {
                                            showBatchPriority = false
                                            val ids = selectedIds.toList()
                                            selectedIds = emptySet()
                                            selectionAnchorId = null
                                            selectingMode = false
                                            setPriority(ids, q.priorityValue)
                                        },
                                    )
                                }
                            }
                        }
                        Box {
                            TextButton(enabled = selectedIds.isNotEmpty(), onClick = { showReschedule = true }) { Text("改期", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                            DropdownMenu(expanded = showReschedule, onDismissRequest = { showReschedule = false }) {
                                val ids = selectedIds.toList()
                                val clearSel = {
                                    selectedIds = emptySet()
                                    selectionAnchorId = null
                                    selectingMode = false
                                }
                                DropdownMenuItem(text = { Text("今天") }, onClick = {
                                    showReschedule = false
                                    val target = local(System.currentTimeMillis()).date
                                    clearSel()
                                    rescheduleTasks(ids, target)
                                })
                                DropdownMenuItem(text = { Text("明天") }, onClick = {
                                    showReschedule = false
                                    val target = local(System.currentTimeMillis()).date.plus(DatePeriod(days = 1))
                                    clearSel()
                                    rescheduleTasks(ids, target)
                                })
                                DropdownMenuItem(text = { Text("下周") }, onClick = {
                                    showReschedule = false
                                    clearSel()
                                    rescheduleNextWeek(ids)
                                })
                                DropdownMenuItem(text = { Text("选择日期…") }, onClick = {
                                    showReschedule = false
                                    showBatchPriority = false
                                    datePickerTargets = ids
                                })
                            }
                        }
                        TextButton(enabled = selectedIds.isNotEmpty(), onClick = { moveTaskIds = selectedIds.toList() }) {
                            Text("移至项目", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                        TextButton(enabled = selectedIds.isNotEmpty(), onClick = { confirmBatchDelete = true }) {
                            Text("删除", color = Pal.dangerColor(dark), fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                        Box {
                            var batchMoreOpen by remember { mutableStateOf(false) }
                            TextButton(enabled = selectedIds.isNotEmpty(), onClick = { batchMoreOpen = true }) { Text("更多", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                            DropdownMenu(expanded = batchMoreOpen, onDismissRequest = { batchMoreOpen = false }) {
                                DropdownMenuItem(text = { Text("批量设置提醒…") }, onClick = {
                                    batchMoreOpen = false
                                    val ids = all.filter { it._id in selectedIds && it.done == 0L && it.due != null }.map { it._id }.toSet()
                                    when {
                                        ids.isEmpty() -> statusNotice = "请选择未完成且已排期的待办"
                                        selectedTaskId in ids -> statusNotice = "请先关闭正在编辑的待办"
                                        else -> batchReminders = ids
                                    }
                                })
                                DropdownMenuItem(text = { Text("退回想法") }, onClick = {
                                    batchMoreOpen = false
                                    if (selectedTaskId != null && selectedTaskId in selectedIds) {
                                        if (selectedIds.size == 1 && onReturnEditingTask != null) {
                                            onReturnEditingTask()
                                        } else {
                                            statusNotice = "请先关闭正在编辑的待办，再批量退回想法"
                                        }
                                        return@DropdownMenuItem
                                    }
                                    val now = System.currentTimeMillis()
                                    var count = 0
                                    selectedIds.forEach {
                                        if (IdeaActions.returnTaskToIdea(db, it, now) != null) count++
                                    }
                                    selectedIds = emptySet()
                                    selectionAnchorId = null
                                    selectingMode = false
                                    statusNotice = "已退回「想法」($count 条)"
                                    DesktopApp.bump()
                                })
                            }
                        }
                        DesktopToolbarIconButton(
                            tooltip = "退出多选",
                            icon = Icons.Filled.Close,
                            dark = dark,
                            onClick = {
                                selectingMode = false
                                selectedIds = emptySet()
                                selectionAnchorId = null
                            },
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (isPlanBoard) {
                    PlanQuadrantsBoard(
                        emptyHint = when {
                            searching && !filterSummary.isDefault -> "本栏没有符合搜索和筛选条件的待办"
                            searching -> "本栏没有匹配搜索的待办"
                            !filterSummary.isDefault -> "本栏没有符合筛选条件的待办"
                            else -> null
                        },
                        dark = dark,
                        buckets = planBuckets,
                        subCountsByTask = subCountsByTask,
                        selectingMode = selectingMode,
                        selectedIds = selectedIds,
                        onToggleSelect = { id ->
                            val (nextSel, nextAnchor) = updateSelectionOnRowClick(
                                visibleTaskIds, selectedIds, selectionAnchorId, id, ctrlPressed = true, shiftPressed = false,
                            )
                            selectedIds = nextSel
                            selectionAnchorId = nextAnchor
                        },
                        onEdit = onEdit,
                        onQuickAdd = ::submitQuadrantQuickTask,
                        onToggleDone = { task -> toggleTaskDone(task) },
                        onMoveQuadrant = { task, target ->
                            setPriority(listOf(task._id), target.priorityValue)
                            statusNotice = "已将「${task.title}」调整为${Pal.priorityFullLabel(target.priorityValue)}"
                        },
                        onRescheduleTomorrow = { task ->
                            rescheduleTasks(listOf(task._id), local(System.currentTimeMillis()).date.plus(DatePeriod(days = 1)))
                        },
                        onReturnToIdea = { task -> returnToIdeaAction(task) },
                        onDelete = { task -> deletingTask = task },
                        onOpenProjectTask = onOpenProjectTask,
                        projectsById = projectsById,
                        onOpenProject = onOpenProject,
                        onMoveTaskToProject = { task -> moveTaskIds = listOf(task._id) },
                        onConvertLegacyTask = { task -> legacyConvertInitial = task._id },
                        onAddSubtask = { task -> onAddSubtask(task._id) },
                        onDuplicate = { task -> duplicateTaskAction(task) },
                        onQuickInputFocusChange = { key, focused ->
                            boardQuickFocusedKeys = if (focused) boardQuickFocusedKeys + key else boardQuickFocusedKeys - key
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else {
                    Box(
                        Modifier.weight(1f).fillMaxWidth()
                            .onGloballyPositioned { listOriginInRoot = it.positionInRoot() },
                    ) {
                        LazyColumn(
                            state = listState,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 84.dp),
                            modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(taskListItemGap(listDensity)),
                        ) {
                            sections.forEach { section ->
                                val defaultCollapsed = section.defaultCollapsed || (section.title == "已完成" && listKey != "done")
                                val collapsed = collapsedGroups[section.key] ?: defaultCollapsed
                                val isWeekView = listKey == "week" && !searching
                                val dropHighlighted = isWeekView && weekDragTask != null &&
                                    section.targetDate != null && weekDragTarget == section.targetDate
                                item(key = "sec-${section.key}") {
                                    val headerDate = section.targetDate
                                    if (isWeekView && headerDate != null) {
                                        DisposableEffect(headerDate) {
                                            onDispose { dayHeaderTopY.remove(headerDate) }
                                        }
                                    }
                                    if (isWeekView && section.key == "overdue") {
                                        DisposableEffect(section.key) {
                                            onDispose { overdueBottomY = null }
                                        }
                                    }
                                    val headerBoundsModifier = when {
                                        isWeekView && headerDate != null -> Modifier.onGloballyPositioned { coords ->
                                            dayHeaderTopY[headerDate] = coords.positionInRoot().y
                                        }
                                        isWeekView && section.key == "overdue" -> Modifier.onGloballyPositioned { coords ->
                                            overdueBottomY = coords.positionInRoot().y + coords.size.height
                                        }
                                        else -> Modifier
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                            .then(headerBoundsModifier)
                                            .clip(RoundedCornerShape(8.dp))
                                            .then(
                                                if (dropHighlighted) {
                                                    Modifier
                                                        .background(Pal.selectedBgColor(dark).copy(alpha = 0.55f))
                                                        .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                                                } else Modifier
                                            )
                                            .then(
                                                if (section.collapsible) Modifier.clickable {
                                                    collapsedGroups = collapsedGroups + (section.key to !collapsed)
                                                } else Modifier
                                            )
                                            .padding(vertical = 6.dp, horizontal = 4.dp),
                                    ) {
                                        if (section.collapsible) {
                                            Text(if (collapsed) "▸" else "▾", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        if (section.key == "focus") {
                                            Text("★", fontSize = 12.sp, color = Pal.priorityColor(3L, dark))
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        Text(
                                            section.title,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = when (section.key) {
                                                "overdue" -> Pal.dangerColor(dark)
                                                "focus" -> Pal.priorityColor(3L, dark)
                                                else -> MaterialTheme.colorScheme.outline
                                            },
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("${section.tasks.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                        if (section.key == "focus") {
                                            Spacer(Modifier.width(6.dp))
                                            DesktopHelpTooltipIcon("今日重点最多 3 项，可在右键或更多菜单移除", dark)
                                        }
                                        if (dropHighlighted) {
                                            Spacer(Modifier.width(8.dp))
                                            Text("松手改期到${section.targetDate?.let { "${it.monthNumber}月${it.dayOfMonth}日" } ?: ""}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                                if (!collapsed) {
                                    if (section.tasks.isEmpty()) {
                                        if (isWeekView && section.targetDate != null) {
                                            item(key = "empty-${section.key}") {
                                                val emptyHighlighted = weekDragTask != null && weekDragTarget == section.targetDate
                                                Text(
                                                    if (filterSummary.isDefault) "当日暂无待办 · 可将待办拖到此处改期"
                                                    else "当天无符合筛选条件的待办 · 可将待办拖到此处改期",
                                                    fontSize = 12.sp,
                                                    color = if (emptyHighlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                    modifier = Modifier.fillMaxWidth()
                                                        .clip(RoundedCornerShape(DesignTokens.card))
                                                        .then(
                                                            if (emptyHighlighted) {
                                                                Modifier
                                                                    .background(Pal.selectedBgColor(dark).copy(alpha = 0.55f))
                                                                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(DesignTokens.card))
                                                            } else Modifier
                                                        )
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                )
                                            }
                                        }
                                    } else {
                                        items(
                                            count = section.tasks.size,
                                            key = { idx -> "t-${section.tasks[idx]._id}" },
                                        ) { idx ->
                                            val task = section.tasks[idx]
                                            val dKey = "task-${task._id}"
                                            val realProject = task.project_id?.let { projectsById[it] }
                                            val actions = rowActionsFor(task)
                                            TaskRow(
                                                reserveRowActions = reserveRowActions,
                                                projectWidth = projectWidth,
                                                modifier = Modifier.dissolveTarget(dKey).then(
                                                    if (dropHighlighted) {
                                                        Modifier.border(
                                                            1.5.dp,
                                                            MaterialTheme.colorScheme.primary,
                                                            RoundedCornerShape(DesignTokens.card),
                                                        )
                                                    } else Modifier
                                                ),
                                                dark = dark,
                                                t = task,
                                                density = listDensity,
                                                reminders = remindersByTask[task._id].orEmpty(),
                                                highlighted = selectedTaskId == task._id || focusedRowTaskId == task._id,
                                                isTodayFocus = task._id in focusIds,
                                                subProgress = subCountsByTask[task._id],
                                                project = realProject,
                                                selectingMode = selectingMode,
                                                selected = task._id in selectedIds,
                                                actions = actions,
                                                onToggleSelect = {
                                                    val (nextSel, nextAnchor) = updateSelectionOnRowClick(
                                                        visibleTaskIds, selectedIds, selectionAnchorId, task._id, ctrlPressed = true, shiftPressed = false,
                                                    )
                                                    selectedIds = nextSel
                                                    selectionAnchorId = nextAnchor
                                                },
                                                onClickRow = { ctrl, shift -> handleRowClick(task, ctrl, shift) },
                                                onOpenProjectTask = onOpenProjectTask,
                                                onOpenProject = onOpenProject,
                                                rowDragEnabled = listKey == "week" && !searching,
                                                onWeekDragStart = { t, pos ->
                                                    weekDragTask = t
                                                    weekDragPointer = pos
                                                    weekDragTarget = weekTargetAt(pos)
                                                },
                                                onWeekDragMove = { pos ->
                                                    weekDragPointer = pos
                                                    weekDragTarget = weekTargetAt(pos)
                                                },
                                                onWeekDragEnd = { t ->
                                                    val targetDate = weekDragTarget
                                                    val originalDate = t.due?.let { local(it).date }
                                                    weekDragTask = null
                                                    weekDragPointer = null
                                                    weekDragTarget = null
                                                    if (targetDate != null && targetDate != originalDate) {
                                                        rescheduleTasks(listOf(t._id), targetDate)
                                                    }
                                                },
                                                onWeekDragCancel = {
                                                    weekDragTask = null
                                                    weekDragPointer = null
                                                    weekDragTarget = null
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            if (sections.isEmpty()) {
                                item {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    ) {
                                        when (emptyKind) {
                                            TaskEmptyKind.NO_SEARCH_AND_FILTER_MATCH,
                                            TaskEmptyKind.NO_SEARCH_MATCH,
                                            TaskEmptyKind.NO_FILTER_MATCH ->
                                                TaskNoMatches(emptyKind, searchQuery, { onSearchChange("") }, paletteReset)
                                            TaskEmptyKind.ALL_COMPLETED -> {
                                                val doneCopy = when (listKey) {
                                                    "today" -> "今天的待办都完成啦"
                                                    "week" -> "未来 7 天的待办都完成啦"
                                                    else -> "当前列表的待办都完成啦"
                                                }
                                                EmptyMascotState(text = doneCopy, mood = MascotMood.HAPPY, kind = DomainKind.TASK)
                                            }
                                            TaskEmptyKind.NO_TASKS -> {
                                                EmptyMascotState(
                                                    text = taskListEmptyText(listKey, ""),
                                                    hint = if (listKey == "today" && all.isEmpty()) "在上方输入第一条待办，按 Enter 添加" else null,
                                                    mood = if (listKey == "today") MascotMood.HAPPY else MascotMood.IDLE,
                                                    kind = DomainKind.TASK,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        DesktopVerticalScrollbar(listState)
                        val dragTask = weekDragTask
                        val dragPointer = weekDragPointer
                        if (dragTask != null && dragPointer != null) {
                            val localPointer = dragPointer - listOriginInRoot
                            Surface(
                                modifier = Modifier.offset {
                                    val maxX = (listState.layoutInfo.viewportSize.width - 220).coerceAtLeast(0)
                                    val maxY = (listState.layoutInfo.viewportSize.height - 44).coerceAtLeast(0)
                                    IntOffset(
                                        (localPointer.x + 14f).roundToInt().coerceIn(0, maxX),
                                        (localPointer.y + 12f).roundToInt().coerceIn(0, maxY),
                                    )
                                },
                                shape = RoundedCornerShape(DesignTokens.card),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                                shadowElevation = 6.dp,
                            ) {
                                Text(
                                    "${dragTask.title} → ${weekDragTarget?.let { "${it.monthNumber}月${it.dayOfMonth}日" } ?: "拖到日期组改期"}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        // 底部悬浮撤销与状态反馈层（不挤压上方待办列表）
        DesktopFloatingFeedbackHost(
            undoBanner = undoBanner,
            statusNotice = statusNotice,
            dark = dark,
            onDismissUndo = { undoBanner = null },
            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp, vertical = 14.dp),
        )
    }

    duplicateSource?.let { source ->
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { duplicateSource = null },
            confirmButton = {
                TextButton(enabled = state.selectedDateMillis != null, onClick = {
                    state.selectedDateMillis?.let { picked ->
                        duplicateTaskAction(source, Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date)
                    }
                    duplicateSource = null
                }) { Text("复制到这一天") }
            },
            dismissButton = { TextButton(onClick = { duplicateSource = null }) { Text("取消") } },
        ) { DatePicker(state) }
    }
    batchReminders?.let { targets ->
        var choice by remember { mutableStateOf<Int?>(null) }
        AlertDialog(
            onDismissRequest = { batchReminders = null },
            title = { Text("批量设置提醒") },
            text = {
                Column {
                    Text("将替换 ${targets.size} 条已排期且未完成待办的全部提醒。已完成和未排期项不变。")
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf(-1, 0) + Reminds.PRESETS.toList()).forEach { minutes ->
                            val label = when (minutes) {
                                -1 -> "不提醒"
                                0 -> "准时"
                                else -> Reminds.PRESET_NAMES[Reminds.PRESETS.indexOf(minutes)]
                            }
                            QuickDatePill(label, choice == minutes, dark) { choice = minutes }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = choice != null, onClick = {
                    val offsets = listOfNotNull(choice?.takeIf { it >= 0 })
                    val changed = TaskActions.replaceScheduledReminders(db, targets, offsets, System.currentTimeMillis())
                    if (changed > 0) DesktopApp.bump()
                    statusNotice = "已更新 $changed 条待办的提醒"
                    batchReminders = null
                    selectedIds = emptySet()
                    selectionAnchorId = null
                    selectingMode = false
                }) { Text("替换提醒") }
            },
            dismissButton = { TextButton(onClick = { batchReminders = null }) { Text("取消") } },
        )
    }

    if (datePickerTargets != null) {
        val targets = datePickerTargets.orEmpty()
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { datePickerTargets = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        val now = System.currentTimeMillis()
                        val (updated, undo) = TaskActions.rescheduleTasksToDateWithUndo(db, targets, d, desktopZone, now)
                        if (updated > 0) pushUndo(undo, "已将 $updated 条待办改期到 ${d.monthNumber}月${d.dayOfMonth}日")
                        if (selectingMode || targets.size > 1) {
                            selectedIds = emptySet()
                            selectionAnchorId = null
                            selectingMode = false
                        }
                    }
                    datePickerTargets = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { datePickerTargets = null }) { Text("取消") } },
        ) { DatePicker(state) }
    }

    deletingTask?.let { task ->
        val dKey = "task-${task._id}"
        AlertDialog(
            onDismissRequest = { deletingTask = null },
            title = { Text("删除待办") },
            text = { Text("将「${task.title}」移入回收站？可在回收站恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    deletingTask = null
                    val commit = {
                        val now = System.currentTimeMillis()
                        val (updated, undo) = TaskActions.softDeleteTasks(db, listOf(task._id), now)
                        if (updated > 0) pushUndo(undo, "已删除「${task.title}」")
                        else DesktopApp.bump()
                    }
                    if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { deletingTask = null }) { Text("取消") } },
        )
    }

    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text("批量删除待办") },
            text = { Text("确认将选中的 ${selectedIds.size} 条待办移入回收站？") },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    val (updated, undo) = TaskActions.softDeleteTasks(db, selectedIds, now)
                    if (updated > 0) pushUndo(undo, "已删除 $updated 条待办")
                    selectedIds = emptySet()
                    selectionAnchorId = null
                    selectingMode = false
                    confirmBatchDelete = false
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { confirmBatchDelete = false }) { Text("取消") } },
        )
    }

    if (showNewQuickProject) {
        ProjectEditorDialog(
            projectId = null,
            dark = dark,
            onSaved = { id ->
                quickProjectId = id
                showNewQuickProject = false
            },
            onClose = { showNewQuickProject = false },
        )
    }

    moveTaskIds?.let { ids ->
        MoveTasksToProjectDialog(
            taskIds = ids,
            dark = dark,
            onClose = { moveTaskIds = null },
            onApplied = { snapshot ->
                val targetName = snapshot.targetProjectId?.let { pid ->
                    db.yiqi.projectsQueries.selectProjectById(pid).executeAsOneOrNull()?.title
                }
                val movedCount = snapshot.entries.size
                val skipped = snapshot.skippedUnscheduledTaskIds
                val message = when {
                    movedCount > 0 && targetName != null -> "已将 $movedCount 条待办移至项目「$targetName」"
                    movedCount > 0 -> "已将 $movedCount 条待办移出项目，转为普通待办"
                    else -> "未移动任何待办"
                }
                if (snapshot.entries.isNotEmpty()) {
                    undoStack.pushCustom(
                        "移动至项目",
                        redoBlock = {
                            ProjectActions.moveTasksToProject(
                                db,
                                snapshot.entries.map { it.taskId },
                                snapshot.targetProjectId,
                                System.currentTimeMillis(),
                            )
                        },
                    ) {
                        ProjectActions.undoMoveTasksToProject(db, snapshot, System.currentTimeMillis())
                        DesktopApp.bump()
                    }
                    undoStackTick++
                }
                undoBanner = DesktopUndoBanner(
                    message = message,
                    warning = if (skipped.isNotEmpty()) {
                        "有 ${skipped.size} 条待排期待办尚未设置日期，已跳过移出；请先设日期后再移出项目"
                    } else null,
                    onUndo = if (snapshot.entries.isNotEmpty()) {
                        {
                            ProjectActions.undoMoveTasksToProject(db, snapshot, System.currentTimeMillis())
                            undoStack.removeLatestCustom("移动至项目")
                            undoStackTick++
                            DesktopApp.bump()
                        }
                    } else null,
                )
                selectedIds = emptySet()
                selectionAnchorId = null
                selectingMode = false
            },
        )
    }

    legacyConvertInitial?.let { initialId ->
        val candidateIds = remember(initialId, legacyCandidates) {
            buildList {
                val ids = legacyCandidates.map { it._id }
                if (initialId in ids) add(initialId)
                addAll(ids.filter { it != initialId })
            }
        }
        LegacyConvertToProjectDialog(
            candidateTaskIds = candidateIds,
            preselectedIds = setOf(initialId),
            onClose = { legacyConvertInitial = null },
            onConverted = { result ->
                undoBanner = DesktopUndoBanner(
                    message = "已转换为项目：新建 ${result.createdProjectIds.size} 个项目，转换 ${result.convertedTaskIds.size} 条待办，跳过 ${result.skippedTaskIds.size} 条",
                    warning = null,
                    onUndo = null,
                )
            },
        )
    }
}

@Composable
private fun TaskNoMatches(
    kind: TaskEmptyKind,
    query: String,
    clearSearch: () -> Unit,
    clearFilters: () -> Unit,
) {
    val message = when (kind) {
        TaskEmptyKind.NO_SEARCH_AND_FILTER_MATCH -> "当前搜索和筛选条件下没有待办"
        TaskEmptyKind.NO_SEARCH_MATCH -> "没有匹配「${query.trim()}」的待办"
        else -> "当前筛选条件下没有待办"
    }
    EmptyMascotState(text = message, mood = MascotMood.IDLE, kind = DomainKind.TASK)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (query.isNotBlank()) TextButton(onClick = clearSearch) { Text("清空搜索") }
        if (kind != TaskEmptyKind.NO_SEARCH_MATCH) TextButton(onClick = clearFilters) { Text("清除筛选") }
    }
}

@Composable
private fun TaskFilterPopover(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    dark: Boolean,
    aliveProjects: List<Projects>,
    filterProjectId: Long?,
    filterOnlyNoProject: Boolean,
    onProjectFilterChange: (Long?, Boolean) -> Unit,
    filterPriority: Long?,
    onPriorityFilterChange: (Long?) -> Unit,
    filterOnlyWithReminders: Boolean,
    onToggleReminders: () -> Unit,
    filterOnlyWithSubtasks: Boolean,
    onToggleSubtasks: () -> Unit,
    subtaskMatchCount: Int,
    completionFilter: CompletionFilter,
    hideCompletedOption: Boolean = false,
    onCompletionFilterChange: (CompletionFilter) -> Unit,
    isDefault: Boolean,
    onViews: () -> Unit,
    onReset: () -> Unit,
) {
    val selectedProject = filterProjectId?.let { id -> aliveProjects.firstOrNull { it._id == id } }
    var projectListExpanded by remember(expanded) { mutableStateOf(false) }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(DesignTokens.card),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 8.dp,
        border = Pal.subtleCardBorder(MaterialTheme.colorScheme),
    ) {
        Column(
            modifier = Modifier.width(268.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("筛选待办", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onViews, modifier = Modifier.height(28.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
                    Text("自定义视图", fontSize = 12.sp)
                }
                if (!isDefault) {
                    TextButton(
                        onClick = onReset,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(26.dp),
                    ) { Text("重置", fontSize = 12.sp) }
                }
            }

            // 所属项目
            Text("项目", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                QuickDatePill(
                    label = when {
                        filterOnlyNoProject -> "无所属项目"
                        selectedProject != null -> selectedProject.title
                        else -> "全部项目"
                    },
                    selected = filterOnlyNoProject || filterProjectId != null,
                    dark = dark,
                    onClick = { projectListExpanded = !projectListExpanded },
                )
                if (projectListExpanded) {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp).verticalScroll(rememberScrollState()).padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        DesktopMenuItem("全部项目", icon = if (!filterOnlyNoProject && filterProjectId == null) Icons.Filled.Check else null) {
                            onProjectFilterChange(null, false)
                            projectListExpanded = false
                        }
                        DesktopMenuItem("无所属项目", icon = if (filterOnlyNoProject) Icons.Filled.Check else null) {
                            onProjectFilterChange(null, true)
                            projectListExpanded = false
                        }
                        ProjectMath.sortProjects(aliveProjects).forEach { p ->
                            DesktopMenuItem(
                                label = p.title,
                                icon = if (filterProjectId == p._id && !filterOnlyNoProject) Icons.Filled.Check else null,
                                color = Pal.projectTextTint(Color(p.color.toInt()), dark),
                            ) {
                                onProjectFilterChange(p._id, false)
                                projectListExpanded = false
                            }
                        }
                    }
                }
            }

            // 优先级
            Text("优先级", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(null to "全部", 3L to "高", 2L to "中", 0L to "低").forEach { (p, label) ->
                    QuickDatePill(
                        label = label,
                        selected = filterPriority == p,
                        dark = dark,
                        onClick = { onPriorityFilterChange(if (filterPriority == p && p != null) null else p) },
                    )
                }
            }

            // 属性条件
            Text("条件", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                QuickDatePill("有提醒", filterOnlyWithReminders, dark, onToggleReminders)
                QuickDatePill("有子任务 ($subtaskMatchCount)", filterOnlyWithSubtasks, dark, onToggleSubtasks)
            }

            // 完成状态
            Text("状态", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                val statusOptions = buildList {
                    add(CompletionFilter.ALL to "全部")
                    add(CompletionFilter.INCOMPLETE to "未完成")
                    if (!hideCompletedOption) add(CompletionFilter.COMPLETED to "已完成")
                }
                statusOptions.forEach { (f, label) ->
                    QuickDatePill(
                        label = label,
                        selected = completionFilter == f,
                        dark = dark,
                        onClick = { onCompletionFilterChange(f) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveFiltersRow(
    dark: Boolean,
    summary: TaskFilterSummary,
    matchCount: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRemoveTag: (String) -> Unit,
    onResetAll: () -> Unit,
) {
    val maxInline = 4
    val shownTags = if (expanded || summary.tags.size <= maxInline) summary.tags else summary.tags.take(maxInline)
    val hiddenCount = (summary.tags.size - shownTags.size).coerceAtLeast(0)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.weight(1f),
        ) {
            shownTags.forEach { tag ->
                DesktopRemovableFilterChip(label = tag.label, dark = dark) { onRemoveTag(tag.key) }
            }
            if (hiddenCount > 0) {
                QuickDatePill(label = "+$hiddenCount", selected = false, dark = dark, onClick = onToggleExpanded)
            } else if (expanded && summary.tags.size > maxInline) {
                QuickDatePill(label = "收起", selected = false, dark = dark, onClick = onToggleExpanded)
            }
        }
        Text(
            "匹配 $matchCount 项",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
            maxLines = 1,
            softWrap = false,
        )
        TextButton(
            onClick = onResetAll,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
            modifier = Modifier.height(26.dp),
        ) { Text("清除全部", fontSize = 12.sp, maxLines = 1, softWrap = false) }
    }
}

@Composable
private fun RowCheckCircle(
    dark: Boolean,
    t: Tasks,
    done: Boolean,
    selectingMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onToggleDone: () -> Unit,
) {
    Box(Modifier.padding(top = 1.dp), contentAlignment = Alignment.Center) {
        if (selectingMode) {
            Checkbox(checked = selected, onCheckedChange = { onToggleSelect() }, modifier = Modifier.size(20.dp))
        } else {
            val checkColor = Pal.successColor(dark)
            val interaction = remember { MutableInteractionSource() }
            Box(
                Modifier.size(20.dp)
                    .background(if (done) checkColor else Color.Transparent, CircleShape)
                    .border(
                        width = if (t.priority == 3L) 2.5.dp else 2.dp,
                        color = if (done) checkColor else Pal.priorityColor(t.priority, dark),
                        shape = CircleShape,
                    )
                    .clickable(interactionSource = interaction, indication = null) { onToggleDone() },
                contentAlignment = Alignment.Center,
            ) {
                if (done) {
                    Icon(
                        Icons.Filled.Check,
                        null,
                        Modifier.size(13.dp),
                        tint = Pal.onAccent(checkColor),
                    )
                }
            }
        }
    }
}

@Composable
private fun HoverQuickActions(
    dark: Boolean,
    onEdit: () -> Unit,
    onReschedule: () -> Unit,
    onDelete: () -> Unit,
) {
    DesktopTooltip("编辑待办") {
        IconButton(onClick = onEdit, modifier = Modifier.size(24.dp)) {
            Icon(Icons.Filled.Edit, "编辑", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    DesktopTooltip("改期到明天") {
        IconButton(onClick = onReschedule, modifier = Modifier.size(24.dp)) {
            Icon(Icons.Filled.DateRange, "改期", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    DesktopTooltip("删除待办") {
        IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
            Icon(Icons.Filled.Delete, "删除", Modifier.size(14.dp), tint = Pal.dangerColor(dark))
        }
    }
}

@Composable
private fun TaskRowMenuContent(
    dark: Boolean,
    actions: TaskRowActionHandlers,
    onDismiss: () -> Unit,
) {
    // 1. 编辑待办
    DesktopMenuItem("编辑待办", Icons.Filled.Edit) { onDismiss(); actions.onEdit() }
    // 2. 标记为已完成 / 重新打开
    DesktopMenuItem(if (actions.done) "重新打开" else "标记为已完成", Icons.Filled.Check) { onDismiss(); actions.onToggleDone() }
    // 3. 设为今日重点 / 取消今日重点
    if (actions.canToggleFocus) {
        DesktopMenuItem(if (actions.isTodayFocus) "取消今日重点" else "设为今日重点") { onDismiss(); actions.onToggleFocus() }
    }
    DesktopMenuDivider()
    // 4. 改期分组（紧凑横向快捷操作，避免长列表且无二级浮层误关风险）
    Text("改期", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        MenuQuickActionChip("今天", true, dark) { onDismiss(); actions.onRescheduleToday() }
        MenuQuickActionChip("明天", true, dark) { onDismiss(); actions.onRescheduleTomorrow() }
        MenuQuickActionChip("+1h", actions.canDefer, dark) { onDismiss(); actions.onDeferOneHour() }
        MenuQuickActionChip("下周", actions.canDefer, dark) { onDismiss(); actions.onRescheduleNextWeek() }
        MenuQuickActionChip("自选", true, dark) { onDismiss(); actions.onPickDate() }
    }
    // 5. 优先级分组（紧凑横向三色选项）
    Text("优先级", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        listOf(3L to "高", 2L to "中", 0L to "低").forEach { (p, label) ->
            MenuQuickActionChip(label, true, dark, tint = Pal.priorityColor(p, dark)) {
                onDismiss(); actions.onSetPriority(p)
            }
        }
    }
    DesktopMenuDivider()
    // 6. 移动至项目…
    DesktopMenuItem("移至项目…", Icons.Filled.Build) { onDismiss(); actions.onMoveToProject() }
    // 7. 添加子任务
    DesktopMenuItem("添加子任务", Icons.Filled.Add) { onDismiss(); actions.onAddSubtask() }
    // 8. 复制待办
    DesktopMenuItem("复制待办") { onDismiss(); actions.onDuplicate() }
    DesktopMenuItem("复制到指定日期…") { onDismiss(); actions.onDuplicateAt() }
    // 9. 退回想法（未完成）/ 旧版转换（适用时）
    if (!actions.done) {
        DesktopMenuItem("退回想法", IcIdea) { onDismiss(); actions.onReturnToIdea() }
    }
    if (actions.showConvertLegacy) {
        DesktopMenuItem("转换为项目…", Icons.Filled.Add) { onDismiss(); actions.onConvertLegacy() }
    }
    DesktopMenuDivider()
    // 10. 删除待办（危险操作独立分组）
    DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { onDismiss(); actions.onDelete() }
}

@Composable
private fun MenuQuickActionChip(
    label: String,
    enabled: Boolean,
    dark: Boolean,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
        tint != null -> tint
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(DesignTokens.chip))
            .background(
                when {
                    !enabled -> Color.Transparent
                    hovered -> Pal.hoverSurfaceBg(dark)
                    else -> Pal.subtleSurfaceBg(dark)
                },
            )
            .hoverable(interaction)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1, softWrap = false)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskRow(
    projectWidth: androidx.compose.ui.unit.Dp,
    reserveRowActions: Boolean,
    modifier: Modifier,
    dark: Boolean,
    t: Tasks,
    density: TaskListDensity = TaskListDensity.COMFORTABLE,
    reminders: List<Int> = emptyList(),
    highlighted: Boolean = false,
    isTodayFocus: Boolean = false,
    subProgress: Pair<Int, Int>?,
    project: Projects? = null,
    selectingMode: Boolean,
    selected: Boolean,
    actions: TaskRowActionHandlers,
    onToggleSelect: () -> Unit,
    onClickRow: (ctrl: Boolean, shift: Boolean) -> Unit,
    onOpenProjectTask: (Long) -> Unit = {},
    onOpenProject: (Long) -> Unit = {},
    rowDragEnabled: Boolean = false,
    onWeekDragStart: (Tasks, Offset) -> Unit = { _, _ -> },
    onWeekDragMove: (Offset) -> Unit = {},
    onWeekDragEnd: (Tasks) -> Unit = {},
    onWeekDragCancel: () -> Unit = {},
) {
    val densityLocal = LocalDensity.current
    val done = t.done != 0L
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    var contextMenuOpen by remember { mutableStateOf(false) }
    var iconMenuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    var pressCtrl by remember { mutableStateOf(false) }
    var pressShift by remember { mutableStateOf(false) }
    var rowOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val nowMs = System.currentTimeMillis()
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
    val timeStatus = TaskTime.classify(done, t.due, t.end, desktopZone, nowMs)
    val timeBadge = formatTaskTimeBadge(timeStatus, t.due, t.end, todayDate, desktopZone)
    val reminderSummary = remember(reminders) { formatReminderSummary(reminders) }
    val compact = density == TaskListDensity.COMPACT

    val timeColor = when (timeBadge.tone) {
        TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
        TaskTimeBadgeTone.WARNING -> Pal.priorityColor(3L, dark)
        TaskTimeBadgeTone.ACCENT -> Pal.todayTimeColor(dark)
        TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
    }
    val timeWeight = if (
        timeBadge.tone == TaskTimeBadgeTone.DANGER ||
        timeBadge.tone == TaskTimeBadgeTone.WARNING ||
        timeBadge.tone == TaskTimeBadgeTone.ACCENT
    ) FontWeight.Medium else FontWeight.Normal

    val dragModifier = if (rowDragEnabled) {
        Modifier
            .onGloballyPositioned { rowOriginInRoot = it.positionInRoot() }
            .pointerInput(t._id, selectingMode) {
                if (selectingMode) return@pointerInput
                var startLocal = Offset.Zero
                var startOrigin = Offset.Zero
                var total = Offset.Zero
                detectDragGesturesAfterLongPress(
                    onDragStart = { localPos ->
                        startLocal = localPos
                        startOrigin = rowOriginInRoot
                        total = Offset.Zero
                        onWeekDragStart(t, startOrigin + startLocal)
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        total += amount
                        onWeekDragMove(startOrigin + startLocal + total)
                    },
                    onDragEnd = { onWeekDragEnd(t) },
                    onDragCancel = { onWeekDragCancel() },
                )
            }
    } else Modifier

    val rowBg = when {
        highlighted -> Pal.selectedBgColor(dark)
        selected -> Pal.selectedBgColor(dark)
        hovered -> Pal.hoverSurfaceBg(dark)
        else -> Color.Transparent
    }
    val rowShape = RoundedCornerShape(DesignTokens.listRowRadius)
    val focusBorder = when {
        focused || highlighted -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
        selected -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        else -> null
    }

    Box(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = taskRowMinHeight(density))
                    .then(dragModifier)
                    .clip(rowShape)
                    .background(rowBg)
                    .then(if (focusBorder != null) Modifier.border(focusBorder, rowShape) else Modifier)
                    .hoverable(interaction)
                    .focusable(interactionSource = interaction)
                    .pointerInput(t._id) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.type == PointerEventType.Press) {
                                    if (ev.buttons.isSecondaryPressed) {
                                        val pos = ev.changes.firstOrNull()?.position
                                        if (pos != null) {
                                            menuOffset = with(densityLocal) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                        }
                                        contextMenuOpen = true
                                    } else {
                                        pressCtrl = ev.keyboardModifiers.pointerIsCtrlPressed
                                        pressShift = ev.keyboardModifiers.pointerIsShiftPressed
                                    }
                                }
                            }
                        }
                    },
            ) {
                val clickRow = Modifier.fillMaxWidth().clickable(interactionSource = interaction, indication = null) {
                    onClickRow(pressCtrl, pressShift)
                }
                val starPrefix: @Composable () -> Unit = {
                    if (isTodayFocus) {
                        Text(
                            "★",
                            fontSize = 12.sp,
                            color = Pal.priorityColor(3L, dark),
                            maxLines = 1,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = !selectingMode) { actions.onToggleFocus() }
                                .padding(horizontal = 2.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                    }
                }
                val quickActions: @Composable () -> Unit = {
                    if (reserveRowActions && !selectingMode) {
                        Row(
                            modifier = Modifier.width(76.dp).height(24.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (hovered || focused) {
                                HoverQuickActions(dark, actions.onEdit, actions.onRescheduleTomorrow, actions.onDelete)
                            }
                        }
                    }
                }
                val highPriorityTag: @Composable () -> Unit = {
                    if (t.priority == 3L && (selectingMode || compact)) {
                        Text(
                            "高",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Pal.priorityColor(3L, dark),
                            maxLines = 1,
                            softWrap = false,
                        )
                    } else if (t.priority == 3L) {
                        Text(
                            "高",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Pal.priorityColor(3L, dark),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (compact) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = clickRow.padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        RowCheckCircle(dark, t, done, selectingMode, selected, onToggleSelect, actions.onToggleDone)
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f).widthIn(min = 110.dp)) {
                            DesktopTooltip(t.title) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    starPrefix()
                                    Text(
                                        t.title,
                                        fontSize = DesignTokens.taskTitle,
                                        lineHeight = 19.sp,
                                        fontWeight = FontWeight.Medium,
                                        textDecoration = if (done) TextDecoration.LineThrough else null,
                                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                        quickActions()
                        if (project != null) {
                            Spacer(Modifier.width(8.dp))
                            val rawColor = Color(project.color.toInt())
                            Box(Modifier.size(7.dp).clip(CircleShape).background(projectTint(project, dark)))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                project.title,
                                fontSize = 12.sp,
                                color = Pal.projectTextTint(rawColor, dark),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 92.dp),
                            )
                        }
                        if (subProgress != null && subProgress.second > 0) {
                            Spacer(Modifier.width(8.dp))
                            Text("${subProgress.first}/${subProgress.second}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, softWrap = false)
                        }
                        if (t.priority == 3L) {
                            Spacer(Modifier.width(6.dp))
                            highPriorityTag()
                        }
                        if (reminderSummary != null) {
                            Spacer(Modifier.width(6.dp))
                            DesktopTooltip(reminderSummary) {
                                Icon(Icons.Filled.Notifications, "有提醒", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                        if (timeBadge.text.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                timeBadge.text,
                                fontSize = 12.sp,
                                fontWeight = timeWeight,
                                color = timeColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        if (!selectingMode) {
                            Spacer(Modifier.width(2.dp))
                            Box {
                                DesktopTooltip("更多操作") {
                                    IconButton(onClick = { iconMenuOpen = true }, modifier = Modifier.size(26.dp)) {
                                        Icon(Icons.Filled.MoreVert, "更多操作", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                    DesktopContextMenu(
                                        expanded = iconMenuOpen,
                                        offset = DpOffset((-190).dp, 4.dp),
                                        onDismissRequest = { iconMenuOpen = false },
                                    ) {
                                        Box(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                                            Column {
                                                TaskRowMenuContent(dark = dark, actions = actions, onDismiss = { iconMenuOpen = false })
                                            }
                                        }
                                    }
                            }
                        }
                    }
                } else {
                    val notePreview = remember(t.note) {
                        t.note.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = clickRow.padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        RowCheckCircle(dark, t, done, selectingMode, selected, onToggleSelect, actions.onToggleDone)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f).widthIn(min = 110.dp)) {
                            DesktopTooltip(t.title) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    starPrefix()
                                    Text(
                                        t.title,
                                        fontSize = DesignTokens.taskTitle,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textDecoration = if (done) TextDecoration.LineThrough else null,
                                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            if (notePreview.isNotEmpty()) {
                                Text(
                                    notePreview,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        quickActions()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (project != null) {
                                val rawColor = Color(project.color.toInt())
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                        .clickable(enabled = !selectingMode) { onOpenProject(project._id) }
                                        .padding(horizontal = 2.dp, vertical = 1.dp),
                                ) {
                                    Box(Modifier.size(7.dp).clip(CircleShape).background(projectTint(project, dark)))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        project.title,
                                        fontSize = 12.sp,
                                        color = Pal.projectTextTint(rawColor, dark),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = projectWidth),
                                    )
                                }
                            }
                            if (subProgress != null && subProgress.second > 0) {
                                Text(
                                    "${subProgress.first}/${subProgress.second}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                        .clickable(enabled = !selectingMode) { actions.onEdit() }
                                        .padding(vertical = 1.dp),
                                )
                            }
                            if (t.priority == 3L) {
                                highPriorityTag()
                            }
                            if (reminderSummary != null) {
                                DesktopTooltip(reminderSummary) {
                                    Icon(Icons.Filled.Notifications, "有提醒", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                                }
                            }
                            if (timeBadge.text.isNotEmpty()) {
                                Text(
                                    timeBadge.text,
                                    fontSize = 12.sp,
                                    fontWeight = timeWeight,
                                    color = timeColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            if (!selectingMode) {
                                Box {
                                    DesktopTooltip("更多操作") {
                                        IconButton(onClick = { iconMenuOpen = true }, modifier = Modifier.size(26.dp)) {
                                            Icon(Icons.Filled.MoreVert, "更多操作", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    DesktopContextMenu(
                                        expanded = iconMenuOpen,
                                        offset = DpOffset((-190).dp, 4.dp),
                                        onDismissRequest = { iconMenuOpen = false },
                                    ) {
                                        Box(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                                            Column {
                                                TaskRowMenuContent(dark = dark, actions = actions, onDismiss = { iconMenuOpen = false })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider(
                modifier = Modifier.padding(start = 40.dp, end = 10.dp),
                color = if (hovered || highlighted || selected || focused) Color.Transparent
                    else Pal.hairlineDivider(MaterialTheme.colorScheme),
            )
        }
        DesktopContextMenu(
            expanded = contextMenuOpen,
            offset = menuOffset,
            onDismissRequest = { contextMenuOpen = false },
        ) {
            Column(
                modifier = Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
            ) {
                TaskRowMenuContent(dark = dark, actions = actions, onDismiss = { contextMenuOpen = false })
            }
        }
    }
}

@Composable
internal fun QuickDatePill(label: String, selected: Boolean, dark: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(DesignTokens.chip))
            .background(
                when {
                    selected -> Candy.soft(DomainKind.TASK, dark)
                    hovered -> Pal.hoverSurfaceBg(dark)
                    else -> Pal.subtleSurfaceBg(dark)
                },
            )
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Candy.ink(DomainKind.TASK, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}
