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
    listKey == "today" -> "今天的待办都清空啦"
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

// ---------------------------------------------------------------------------
// Phase 4.6 / 4.7 纯逻辑辅助：选择、全选、撤销栈与快捷键解析
// ---------------------------------------------------------------------------

/**
 * 批量/多选行点击纯函数：
 * - Shift + 有效锚点：按当前可见顺序闭区间连选，锚点保持在原处；
 * - Ctrl：切换单条并把锚点移到点击项；
 * - 无修饰键（多选态单击）：切换单条；
 * - 点击不在可见集合内的脏 ID 时安全返回原状态。
 */
internal fun updateSelectionOnRowClick(
    visibleIds: List<Long>,
    selectedIds: Set<Long>,
    anchorId: Long?,
    clickedId: Long,
    ctrlPressed: Boolean,
    shiftPressed: Boolean,
): Pair<Set<Long>, Long?> {
    val clickedIndex = visibleIds.indexOf(clickedId)
    if (clickedIndex < 0) return selectedIds to anchorId
    if (shiftPressed) {
        val anchorIndex = anchorId?.let { visibleIds.indexOf(it) } ?: -1
        if (anchorIndex >= 0) {
            val from = minOf(anchorIndex, clickedIndex)
            val to = maxOf(anchorIndex, clickedIndex)
            val range = visibleIds.subList(from, to + 1).toSet()
            return (selectedIds + range) to anchorId
        }
        return (selectedIds + clickedId) to clickedId
    }
    if (ctrlPressed) {
        val next = if (clickedId in selectedIds) selectedIds - clickedId else selectedIds + clickedId
        return next to clickedId
    }
    val next = if (clickedId in selectedIds) selectedIds - clickedId else selectedIds + clickedId
    return next to clickedId
}

/** Ctrl+A：只全选当前筛选后真实可见的待办 ID。 */
internal fun selectAllVisible(visibleIds: List<Long>): Set<Long> = visibleIds.toSet()

/**
 * 未来 7 天拖动改期命中纯函数：
 * - 所有坐标均为根坐标 y；[dayHeaderTopY] 记录每个自然日（含空日分区）分组头的 topY；
 * - 指针位于逾期区（[overdueBottomY] 及其上方）或高于首个日期分区时返回 null，绝不把任务误改到逾期组；
 * - 否则命中满足 topY <= pointerY 的最后一个可见日期分区。
 */
internal fun resolveWeekDropDate(
    dayHeaderTopY: Map<LocalDate, Float>,
    pointerY: Float,
    overdueBottomY: Float? = null,
): LocalDate? {
    if (overdueBottomY != null && pointerY <= overdueBottomY) return null
    val ordered = dayHeaderTopY.entries.sortedBy { it.value }
    if (ordered.isEmpty()) return null
    if (pointerY < ordered.first().value) return null
    return ordered.lastOrNull { pointerY >= it.value }?.key
}

/** 统一撤销栈（最近最多 30 条，超出丢弃最旧）：支持 TaskActions 事务快照与自定义撤销。 */
internal class TaskUndoStack(private val maxEntries: Int = 30) {
    private sealed interface Entry {
        class Action(val action: TaskActions.BatchActionUndo) : Entry
        class Custom(val summary: String, val block: () -> Unit) : Entry
    }

    private val entries = ArrayDeque<Entry>()
    val canUndo: Boolean get() = entries.isNotEmpty()
    val size: Int get() = entries.size

    private fun trim() {
        while (entries.size > maxEntries) entries.removeFirst()
    }

    fun pushAction(action: TaskActions.BatchActionUndo) {
        entries.addLast(Entry.Action(action))
        trim()
    }

    fun pushCustom(summary: String, undoBlock: () -> Unit) {
        entries.addLast(Entry.Custom(summary, undoBlock))
        trim()
    }

    /** 弹出栈顶并执行撤销；空栈返回 false。 */
    fun popAndUndo(db: Db, nowMillis: Long): Boolean {
        val entry = entries.removeLastOrNull() ?: return false
        when (entry) {
            is Entry.Action -> TaskActions.undoBatchAction(db, entry.action, nowMillis)
            is Entry.Custom -> entry.block()
        }
        return true
    }

    /** 横幅按钮/精确撤销：若该快照仍在栈中则同步移除，避免 Ctrl+Z 重复撤销。 */
    fun removeAction(action: TaskActions.BatchActionUndo) {
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (e is Entry.Action && e.action === action) {
                iterator.remove()
                break
            }
        }
    }

    fun removeLatestCustom(summary: String) {
        val iterator = entries.iterator()
        var target: Entry.Custom? = null
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (e is Entry.Custom && e.summary == summary) target = e
        }
        if (target != null) entries.remove(target)
    }

    fun clear() = entries.clear()
}

enum class TaskListShortcut {
    NONE,
    NEW_TASK,
    UNDO,
    DUPLICATE,
    SELECT_ALL,
    DELETE,
    TOGGLE_DONE,
    MOVE_UP,
    MOVE_DOWN,
    OPEN_DETAIL,
    ESCAPE,
}

/** 供 Main 窗口快捷键与 TasksPane 状态桥接的上下文。 */
data class TaskShortcutContext(
    val textInputFocused: Boolean = false,
    val imeComposing: Boolean = false,
    val hasAutocompleteOpen: Boolean = false,
    val hasSelectingMode: Boolean = false,
    val hasDrawerOpen: Boolean = false,
    val focusedTaskId: Long? = null,
    val selectedIds: Set<Long> = emptySet(),
    val canUndo: Boolean = false,
)

/**
 * Phase 4.7 快捷键纯解析器：
 * 文本输入框聚焦 / IME 组合态时，Space、Delete、方向键、Enter、Ctrl+D/Z/A 全部让位原生编辑；
 * 模态弹窗打开时全部让位；自动补全打开时仅 Esc 可关闭（方向键/Tab/Enter 由输入框局部处理）；
 * 非文本输入状态下映射完整任务快捷键。
 */
internal fun resolveTaskListShortcut(
    key: Key,
    ctrl: Boolean = false,
    shift: Boolean = false,
    alt: Boolean = false,
    textInputFocused: Boolean = false,
    imeComposing: Boolean = false,
    hasModalOpen: Boolean = false,
    hasAutocompleteOpen: Boolean = false,
    hasSelectingMode: Boolean = false,
    hasDrawerOpen: Boolean = false,
    focusedTaskId: Long? = null,
    selectedIds: Set<Long> = emptySet(),
    canUndo: Boolean = false,
): TaskListShortcut {
    val plain = !ctrl && !shift && !alt
    // IME 组合期间所有按键（包括 Esc）都交还给输入法确认候选/取消组合
    if (imeComposing) return TaskListShortcut.NONE
    if (textInputFocused) {
        // 文本输入中仅允许 Esc 关闭补全/退出输入或浮层
        return if (key == Key.Escape && plain) TaskListShortcut.ESCAPE else TaskListShortcut.NONE
    }
    if (hasModalOpen) return TaskListShortcut.NONE
    if (hasAutocompleteOpen) {
        return if (key == Key.Escape && plain) TaskListShortcut.ESCAPE else TaskListShortcut.NONE
    }
    val hasTarget = focusedTaskId != null || selectedIds.isNotEmpty()
    if (key == Key.Escape && plain) {
        return if (hasSelectingMode || hasDrawerOpen) TaskListShortcut.ESCAPE else TaskListShortcut.NONE
    }
    if (ctrl && !shift && !alt) {
        return when (key) {
            Key.N -> TaskListShortcut.NEW_TASK
            Key.Z -> if (canUndo) TaskListShortcut.UNDO else TaskListShortcut.NONE
            Key.D -> if (hasTarget) TaskListShortcut.DUPLICATE else TaskListShortcut.NONE
            Key.A -> TaskListShortcut.SELECT_ALL
            else -> TaskListShortcut.NONE
        }
    }
    if (!plain) return TaskListShortcut.NONE
    return when (key) {
        Key.Delete -> if (hasTarget) TaskListShortcut.DELETE else TaskListShortcut.NONE
        Key.Spacebar -> if (hasTarget) TaskListShortcut.TOGGLE_DONE else TaskListShortcut.NONE
        Key.DirectionUp -> TaskListShortcut.MOVE_UP
        Key.DirectionDown -> TaskListShortcut.MOVE_DOWN
        Key.Enter -> if (focusedTaskId != null) TaskListShortcut.OPEN_DETAIL else TaskListShortcut.NONE
        else -> TaskListShortcut.NONE
    }
}

// ---------------------------------------------------------------------------
// 行操作统一回调包（右键 / MoreVert 14 项共享）
// ---------------------------------------------------------------------------

private data class TaskRowActionHandlers(
    val done: Boolean,
    val isTodayFocus: Boolean,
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
    onOpenCalendar: () -> Unit = {},
    onOpenProjectTask: (Long) -> Unit = {},
    onOpenProject: (Long) -> Unit = {},
    onModalStateChange: (Boolean) -> Unit = {},
    selectedTaskId: Long? = null,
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
    val remindersByTask = remember(version) {
        db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy({ it.task }, { it.minutes.toInt() })
            .mapValues { (_, mins) -> mins.distinct().sorted() }
    }
    val all = remember(version) {
        db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
    }
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    val allSubs = remember(version) {
        db.yiqi.subsQueries.selectAllSubs().executeAsList().filter { it.deleted == 0L }
    }
    val aliveProjects = remember(version) {
        db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
    }
    val aliveProjectIds = remember(aliveProjects) { aliveProjects.mapTo(HashSet()) { it._id } }
    val projectsById = remember(aliveProjects) { aliveProjects.associateBy { it._id } }
    val activeProjectOptions = remember(aliveProjects) {
        aliveProjects.map { QuickAdd.ProjectOption(it._id, it.title) }
    }
    val subtaskTaskIds = remember(allSubs) { ExplicitProjectModel.tasksWithSubtasksIds(allSubs) }
    val legacyCandidates = remember(all, allSubs, aliveProjectIds) {
        ExplicitProjectModel.findLegacySubtaskTasks(all, allSubs, aliveProjectIds)
    }
    val subCountsByTask = remember(version) {
        allSubs
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
    }

    // 多选 / 焦点 / 折叠 / 分组 / 组合筛选
    var selectingMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var selectionAnchorId by remember { mutableStateOf<Long?>(null) }
    var focusedRowTaskId by remember { mutableStateOf<Long?>(null) }
    var collapsedGroups by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var planBoardMode by remember { mutableStateOf(true) }
    var todayGroupMode by remember { mutableStateOf(TodayGroupMode.TIME) }
    var filterProjectId by remember { mutableStateOf<Long?>(null) }
    var filterOnlyNoProject by remember { mutableStateOf(false) }
    var filterPriority by remember { mutableStateOf<Long?>(null) }
    var filterOnlyWithReminders by remember { mutableStateOf(false) }
    var filterOnlyWithSubtasks by remember { mutableStateOf(false) }
    var completionFilter by remember { mutableStateOf(CompletionFilter.ALL) }

    var showReschedule by remember { mutableStateOf(false) }
    var showBatchPriority by remember { mutableStateOf(false) }
    var datePickerTargets by remember { mutableStateOf<List<Long>?>(null) }
    var deletingTask by remember { mutableStateOf<Tasks?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf("") }
    var quickText by remember { mutableStateOf(TextFieldValue("")) }
    var quickDayMode by remember { mutableIntStateOf(0) } // 0 今天 1 明天 2 选日期
    var quickProjectId by remember { mutableStateOf<Long?>(null) }
    var quickProjectMenuOpen by remember { mutableStateOf(false) }
    var quickFocused by remember { mutableStateOf(false) }
    var quickSuppressed by remember { mutableStateOf(false) }
    var quickAutocompleteIndex by remember { mutableIntStateOf(0) }
    var searchFocused by remember { mutableStateOf(false) }
    var boardQuickFocused by remember { mutableStateOf(false) }
    var showNewQuickProject by remember { mutableStateOf(false) }
    var includeSubtasks by remember { mutableStateOf(false) }
    var moveTaskIds by remember { mutableStateOf<List<Long>?>(null) }
    var legacyConvertInitial by remember { mutableStateOf<Long?>(null) }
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

    val localModalOpen = showReschedule || showBatchPriority || datePickerTargets != null ||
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
    val effectiveFilterSpec = if (filterBarVisible) filterSpec else TaskGrouper.TaskFilterSpec()
    val reminderTaskIds = remember(remindersByTask) { remindersByTask.keys.toSet() }
    val searchFiltered = remember(all, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) all
        else all.filter { it.title.contains(q, ignoreCase = true) || it.note.contains(q, ignoreCase = true) }
    }
    val specFiltered = remember(searchFiltered, effectiveFilterSpec, reminderTaskIds, subtaskTaskIds) {
        TaskGrouper.filterTasks(searchFiltered, effectiveFilterSpec, reminderTaskIds, subtaskTaskIds)
    }
    val filteredTasks = remember(specFiltered, includeSubtasks, subtaskTaskIds) {
        if (includeSubtasks) specFiltered.filter { it._id in subtaskTaskIds } else specFiltered
    }

    val isPlanBoard = listKey == "plan" && planBoardMode
    val searching = searchQuery.isNotBlank()

    val sections: List<TaskSection> = remember(
        filteredTasks, listKey, version, searchQuery, isPlanBoard, todayGroupMode, focusIds,
        projectsById, includeSubtasks, timeAnchorMs,
    ) {
        val nowForSections = System.currentTimeMillis()
        if (searching) {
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
    }

    val planBuckets = remember(filteredTasks, version, searchQuery, isPlanBoard, timeAnchorMs) {
        if (isPlanBoard) {
            DesktopTaskFilters.planQuadrantsWithCompletedToday(filteredTasks, desktopZone, System.currentTimeMillis())
        } else emptyList()
    }

    val visibleTaskIds: List<Long> = remember(sections, planBuckets, isPlanBoard) {
        if (isPlanBoard) planBuckets.flatMap { it.tasks }.map { it._id }.distinct()
        else sections.flatMap { it.tasks }.map { it._id }.distinct()
    }
    // 筛选/搜索变化保护：隐藏条目立刻从选中集合与焦点中移除，绝不误操作
    LaunchedEffect(visibleTaskIds) {
        val visibleSet = visibleTaskIds.toSet()
        selectedIds = selectedIds.intersect(visibleSet)
        selectionAnchorId = selectionAnchorId?.takeIf { it in visibleSet }
        focusedRowTaskId = focusedRowTaskId?.takeIf { it in visibleSet }
    }
    LaunchedEffect(listKey) {
        selectingMode = false
        selectedIds = emptySet()
        selectionAnchorId = null
        focusedRowTaskId = null
        includeSubtasks = false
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
    val rolloverDate = remember(version) { local(System.currentTimeMillis()).date }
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
        projectsById, includeSubtasks, timeAnchorMs,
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
                undoStack.removeAction(action)
                TaskActions.undoBatchAction(db, action, undoNow)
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

    fun duplicateTaskAction(task: Tasks) {
        val now = System.currentTimeMillis()
        val newId = TaskActions.duplicateTask(db, task._id, now)
        if (newId != null) {
            focusedRowTaskId = newId
            statusNotice = "已复制「${task.title}」"
            undoStack.pushCustom("复制待办") {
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
        return TaskRowActionHandlers(
            done = done,
            isTodayFocus = task._id in focusIds,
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
            onReturnToIdea = { returnToIdeaAction(task) },
            onConvertLegacy = { legacyConvertInitial = task._id },
            onDelete = { deletingTask = task },
        )
    }

    // ---- 快捷键解析与执行（由 Main 窗口级 onPreviewKeyEvent 调用） ----
    val shortcutContext = TaskShortcutContext(
        textInputFocused = searchFocused || quickFocused || boardQuickFocused,
        imeComposing = quickFocused && quickText.composition != null,
        hasAutocompleteOpen = quickAutocompleteVisible,
        hasSelectingMode = selectingMode,
        hasDrawerOpen = hasDetailDrawerOpen,
        focusedTaskId = focusedRowTaskId?.takeIf { it in visibleTaskIds } ?: selectedTaskId?.takeIf { it in visibleTaskIds },
        selectedIds = selectedIds,
        canUndo = undoStack.canUndo,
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
                    undoStackTick++
                    statusNotice = "已撤销最近操作"
                    DesktopApp.bump()
                }
                return ok
            }
            TaskListShortcut.DUPLICATE -> {
                val id = focusedRowTaskId ?: selectedIds.firstOrNull() ?: selectedTaskId
                val t = id?.let { all.firstOrNull { task -> task._id == it } } ?: return false
                duplicateTaskAction(t)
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
        filterProjectId = null
        filterOnlyNoProject = false
        filterPriority = null
        filterOnlyWithReminders = false
        filterOnlyWithSubtasks = false
        completionFilter = CompletionFilter.ALL
        includeSubtasks = false
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(
            Modifier.widthIn(max = if (isPlanBoard) 1480.dp else 1180.dp)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            val compactBar = maxWidth < if (listKey == "plan") 900.dp else 800.dp
            var compactSearchExpanded by remember { mutableStateOf(false) }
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
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    if (listKey == "plan") {
                        Spacer(Modifier.width(if (compactBar) 6.dp else 12.dp))
                        SingleChoiceSegmentedButtonRow(Modifier.width(if (compactBar) 140.dp else 148.dp)) {
                            listOf(true to "优先级", false to "列表").forEachIndexed { idx, (board, label) ->
                                SegmentedButton(
                                    selected = planBoardMode == board,
                                    onClick = { planBoardMode = board },
                                    icon = {},
                                    shape = SegmentedButtonDefaults.itemShape(idx, 2),
                                ) { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                    if (statusNotice.isNotBlank() && !compactBar) {
                        Spacer(Modifier.width(12.dp))
                        Text(statusNotice, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.weight(1f))
                    val showSearchBox = !compactBar || compactSearchExpanded || searchQuery.isNotBlank()
                    if (showSearchBox) {
                        DesktopSearchBox(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            placeholder = if (compactBar) "搜索待办" else "搜索待办 (Ctrl+F)",
                            focusRequester = searchFocus,
                            modifier = Modifier.widthIn(min = 140.dp, max = if (compactBar) 174.dp else 220.dp)
                                .width(if (compactBar) 170.dp else 220.dp)
                                .onFocusChanged { searchFocused = it.hasFocus },
                        )
                        if (compactBar) {
                            Spacer(Modifier.width(2.dp))
                            DesktopTooltip("收起搜索") {
                                IconButton(
                                    onClick = {
                                        if (searchQuery.isNotEmpty()) onSearchChange("")
                                        compactSearchExpanded = false
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Filled.Close, "收起搜索", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                        Spacer(Modifier.width(if (compactBar) 2.dp else 8.dp))
                    } else {
                        DesktopTooltip("搜索待办 (Ctrl+F)") {
                            IconButton(
                                onClick = { compactSearchExpanded = true },
                                modifier = Modifier.size(36.dp)
                                    .focusRequester(searchFocus)
                                    .onFocusChanged { if (it.isFocused) compactSearchExpanded = true },
                            ) {
                                Icon(Icons.Filled.Search, "搜索待办", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    if (compactBar) {
                        var moreOpen by remember { mutableStateOf(false) }
                        Box {
                            DesktopTooltip("更多") {
                                IconButton(onClick = { moreOpen = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Filled.MoreVert, "更多操作", Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            DesktopContextMenu(expanded = moreOpen, offset = DpOffset((-120).dp, 4.dp), onDismissRequest = { moreOpen = false }) {
                                DesktopMenuItem(
                                    label = if (selectingMode) "退出多选" else "多选",
                                    icon = Icons.Filled.Check,
                                    onClick = {
                                        moreOpen = false
                                        selectingMode = !selectingMode
                                        if (!selectingMode) {
                                            selectedIds = emptySet()
                                            selectionAnchorId = null
                                        }
                                    },
                                )
                                DesktopMenuItem(
                                    label = "打开日历",
                                    icon = Icons.Filled.DateRange,
                                    onClick = { moreOpen = false; onOpenCalendar() },
                                )
                                DesktopMenuDivider()
                                TaskListDensity.entries.forEach { d ->
                                    DesktopMenuItem(
                                        label = "${d.label}密度",
                                        icon = if (listDensity == d) Icons.Filled.Check else null,
                                        onClick = {
                                            moreOpen = false
                                            DesktopApp.setTaskListDensity(d)
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        TextButton(onClick = {
                            selectingMode = !selectingMode
                            if (!selectingMode) {
                                selectedIds = emptySet()
                                selectionAnchorId = null
                            }
                        }) { Text(if (selectingMode) "退出多选" else "多选", maxLines = 1, softWrap = false) }
                        Spacer(Modifier.width(4.dp))
                        TextButton(onClick = onOpenCalendar) {
                            Icon(Icons.Filled.DateRange, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("日历", maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(4.dp))
                        SingleChoiceSegmentedButtonRow(Modifier.width(132.dp)) {
                            TaskListDensity.entries.forEachIndexed { idx, d ->
                                SegmentedButton(
                                    selected = listDensity == d,
                                    onClick = { DesktopApp.setTaskListDensity(d) },
                                    icon = {},
                                    shape = SegmentedButtonDefaults.itemShape(idx, TaskListDensity.entries.size),
                                ) { Text(d.label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    Button(
                        onClick = { onEdit(-1L, if (listKey == "plan") tomorrow9amMillis() else null, null) },
                        shape = RoundedCornerShape(Pal.radiusCapsule),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建待办", maxLines = 1, softWrap = false)
                    }
                }

                if (!isPlanBoard) {
                    Spacer(Modifier.height(10.dp))
                    // 内联快速添加条：支持 #项目 识别、实时预览与 Tab 补全
                    Box(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(Pal.radiusCapsule))
                                    .background(Pal.cardColor(dark))
                                    .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f), RoundedCornerShape(Pal.radiusCapsule))
                                    .padding(start = 12.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
                            ) {
                                Icon(Icons.Filled.Add, null, Modifier.size(16.dp), tint = Candy.main(DomainKind.TASK))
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
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Candy.main(DomainKind.TASK)),
                                    modifier = Modifier.weight(1f).widthIn(min = 160.dp).height(36.dp)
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
                                        },
                                    decorationBox = { inner ->
                                        Box(contentAlignment = Alignment.CenterStart) {
                                            if (quickText.text.isEmpty()) {
                                                Text(
                                                    "快速添加：明天下午 3 点开会 #项目 !高，回车即建",
                                                    fontSize = 12.5.sp,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            inner()
                                        }
                                    },
                                )
                                if (compactBar) {
                                    var quickDateMenuOpen by remember { mutableStateOf(false) }
                                    Box {
                                        QuickDatePill(
                                            label = when (quickDayMode) {
                                                1 -> "明天"
                                                2 -> "选日期…"
                                                else -> "今天"
                                            },
                                            selected = true,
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
                                } else {
                                    listOf(0 to "今天", 1 to "明天", 2 to "选日期…").forEach { (mode, label) ->
                                        QuickDatePill(
                                            label = label,
                                            selected = quickDayMode == mode,
                                            dark = dark,
                                            onClick = {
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
                                        Spacer(Modifier.width(4.dp))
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
                                    Modifier.size(32.dp).clip(CircleShape).background(Candy.main(DomainKind.TASK))
                                        .clickable { submitQuickTask() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Check, "添加待办", Modifier.size(17.dp), tint = Pal.onAccent(Candy.main(DomainKind.TASK)))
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

                if (filterBarVisible) {
                    TaskFilterBar(
                        dark = dark,
                        listKey = listKey,
                        todayGroupMode = todayGroupMode,
                        onTodayGroupModeChange = { todayGroupMode = it },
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
                        onCompletionFilterChange = { completionFilter = it },
                        isDefault = filterSpec.isDefault && !includeSubtasks,
                        onReset = paletteReset,
                        matchCount = visibleTaskIds.size,
                        hint = if (listKey == "week" && !searching) "拖到日期组改期 · 逾期单独置顶" else null,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)) {
                    if (!filterBarVisible) {
                        QuickDatePill(
                            label = "包含子任务 ($subtaskMatchCount)",
                            selected = includeSubtasks,
                            dark = dark,
                            onClick = { includeSubtasks = !includeSubtasks },
                        )
                    }
                    if (includeSubtasks) {
                        Text("仅显示拥有至少 1 条未删子任务的待办", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    if (legacyCandidates.isNotEmpty()) {
                        Spacer(Modifier.weight(1f))
                        QuickDatePill(
                            label = "旧版待办转项目 (${legacyCandidates.size})",
                            selected = false,
                            dark = dark,
                            onClick = { legacyConvertInitial = legacyCandidates.first()._id },
                        )
                    }
                }

                undoBanner?.let { banner ->
                    Spacer(Modifier.height(8.dp))
                    UndoNoticeBanner(banner = banner, dark = dark, onDismiss = { undoBanner = null })
                }

                if (selectingMode) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(32.dp)) {
                            Text("已选 ${selectedIds.size} 项", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = {
                                selectedIds = selectAllVisible(visibleTaskIds)
                                selectionAnchorId = visibleTaskIds.firstOrNull()
                            }) { Text("全选") }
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
                            }) { Text("完成") }
                            Box {
                                TextButton(enabled = selectedIds.isNotEmpty(), onClick = { showBatchPriority = true }) { Text("优先级") }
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
                                TextButton(enabled = selectedIds.isNotEmpty(), onClick = { showReschedule = true }) { Text("改期") }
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
                                Text("移至项目")
                            }
                            TextButton(enabled = selectedIds.isNotEmpty(), onClick = { confirmBatchDelete = true }) {
                                Text("删除", color = Pal.dangerColor(dark))
                            }
                            Box {
                                var batchMoreOpen by remember { mutableStateOf(false) }
                                TextButton(enabled = selectedIds.isNotEmpty(), onClick = { batchMoreOpen = true }) { Text("退回想法") }
                                DropdownMenu(expanded = batchMoreOpen, onDismissRequest = { batchMoreOpen = false }) {
                                    DropdownMenuItem(text = { Text("退回想法") }, onClick = {
                                        batchMoreOpen = false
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
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (isPlanBoard) {
                    PlanQuadrantsBoard(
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
                        onQuickInputFocusChange = { boardQuickFocused = it },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else {
                    Box(
                        Modifier.weight(1f).fillMaxWidth()
                            .onGloballyPositioned { listOriginInRoot = it.positionInRoot() },
                    ) {
                        LazyColumn(
                            state = listState,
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
                                            Spacer(Modifier.width(8.dp))
                                            Text("最多 3 项，可在右键或更多菜单移除", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                                    "当日暂无待办 · 可将待办拖到此处改期",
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
                                    val emptyText = taskListEmptyText(listKey, searchQuery)
                                    EmptyMascotState(
                                        text = emptyText,
                                        mood = if (listKey == "today" && searchQuery.isBlank()) MascotMood.HAPPY else MascotMood.IDLE,
                                        kind = DomainKind.TASK,
                                    )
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
                                    IntOffset((localPointer.x + 14f).roundToInt(), (localPointer.y + 12f).roundToInt())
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
                    undoStack.pushCustom("移动至项目") {
                        ProjectActions.undoMoveTasksToProject(db, snapshot, System.currentTimeMillis())
                        DesktopApp.bump()
                    }
                    undoStackTick++
                }
                undoBanner = DesktopUndoBanner(
                    message = message,
                    warning = if (skipped.isNotEmpty()) {
                        "有 ${skipped.size} 条待规划待办尚未设置日期，已跳过移出；请先设日期后再移出项目"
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
                    message = "旧版待办转换完成：新建 ${result.createdProjectIds.size} 个项目，转换 ${result.convertedTaskIds.size} 条待办，跳过 ${result.skippedTaskIds.size} 条",
                    warning = null,
                    onUndo = null,
                )
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskFilterBar(
    dark: Boolean,
    listKey: String,
    todayGroupMode: TodayGroupMode,
    onTodayGroupModeChange: (TodayGroupMode) -> Unit,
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
    onCompletionFilterChange: (CompletionFilter) -> Unit,
    isDefault: Boolean,
    onReset: () -> Unit,
    matchCount: Int,
    hint: String? = null,
) {
    var projectMenuOpen by remember { mutableStateOf(false) }
    var priorityMenuOpen by remember { mutableStateOf(false) }
    var completionMenuOpen by remember { mutableStateOf(false) }
    val selectedProject = filterProjectId?.let { id -> aliveProjects.firstOrNull { it._id == id } }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
    ) {
        if (listKey == "today") {
            listOf(
                TodayGroupMode.TIME to "按时间",
                TodayGroupMode.PROJECT to "按项目",
                TodayGroupMode.PRIORITY to "按优先级",
            ).forEach { (mode, label) ->
                QuickDatePill(
                    label = label,
                    selected = todayGroupMode == mode,
                    dark = dark,
                    onClick = { onTodayGroupModeChange(mode) },
                )
            }
            Spacer(Modifier.width(2.dp))
        }
        if (listKey == "plan") {
            Text(
                "优先级视图 · 高 / 中 / 低三栏，可拖动卡片调整优先级",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            QuickDatePill(
                label = when {
                    filterOnlyNoProject -> "项目：无所属项目"
                    selectedProject != null -> "项目：${selectedProject.title}"
                    else -> "全部项目"
                },
                selected = filterOnlyNoProject || filterProjectId != null,
                dark = dark,
                onClick = { projectMenuOpen = true },
            )
            DropdownMenu(expanded = projectMenuOpen, onDismissRequest = { projectMenuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("全部项目") },
                    onClick = { projectMenuOpen = false; onProjectFilterChange(null, false) },
                )
                DropdownMenuItem(
                    text = { Text("无所属项目") },
                    onClick = { projectMenuOpen = false; onProjectFilterChange(null, true) },
                )
                ProjectMath.sortProjects(aliveProjects).forEach { p ->
                    DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(9.dp).clip(CircleShape).background(projectTint(p, dark)))
                                Spacer(Modifier.width(7.dp))
                                Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        onClick = { projectMenuOpen = false; onProjectFilterChange(p._id, false) },
                    )
                }
            }
        }
        Box {
            QuickDatePill(
                label = when (filterPriority) {
                    3L -> "优先级：高"
                    2L -> "优先级：中"
                    0L -> "优先级：低"
                    else -> "全部优先级"
                },
                selected = filterPriority != null,
                dark = dark,
                onClick = { priorityMenuOpen = true },
            )
            DropdownMenu(expanded = priorityMenuOpen, onDismissRequest = { priorityMenuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("全部优先级") },
                    onClick = { priorityMenuOpen = false; onPriorityFilterChange(null) },
                )
                listOf(3L to "高优先级", 2L to "中优先级", 0L to "低优先级").forEach { (p, label) ->
                    DropdownMenuItem(
                        text = { Text(label, color = Pal.priorityColor(p, dark)) },
                        onClick = { priorityMenuOpen = false; onPriorityFilterChange(p) },
                    )
                }
            }
        }
        QuickDatePill(
            label = "有提醒",
            selected = filterOnlyWithReminders,
            dark = dark,
            onClick = onToggleReminders,
        )
        QuickDatePill(
            label = "有子任务 ($subtaskMatchCount)",
            selected = filterOnlyWithSubtasks,
            dark = dark,
            onClick = onToggleSubtasks,
        )
        Box {
            QuickDatePill(
                label = when (completionFilter) {
                    CompletionFilter.ALL -> "状态：全部"
                    CompletionFilter.INCOMPLETE -> "状态：未完成"
                    CompletionFilter.COMPLETED -> "状态：已完成"
                },
                selected = completionFilter != CompletionFilter.ALL,
                dark = dark,
                onClick = { completionMenuOpen = true },
            )
            DropdownMenu(expanded = completionMenuOpen, onDismissRequest = { completionMenuOpen = false }) {
                listOf(
                    CompletionFilter.ALL to "全部",
                    CompletionFilter.INCOMPLETE to "未完成",
                    CompletionFilter.COMPLETED to "已完成",
                ).forEach { (f, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { completionMenuOpen = false; onCompletionFilterChange(f) },
                    )
                }
            }
        }
        Text(
            "匹配 $matchCount 项",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        if (!isDefault) {
            TextButton(onClick = onReset) { Text("重置筛选", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        }
        if (!hint.isNullOrBlank()) {
            Text(hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
        }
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
    DesktopMenuItem(if (actions.isTodayFocus) "取消今日重点" else "设为今日重点") { onDismiss(); actions.onToggleFocus() }
    DesktopMenuDivider()
    // 4/5. 今天 / 明天
    DesktopMenuItem("改期到今天", Icons.Filled.DateRange) { onDismiss(); actions.onRescheduleToday() }
    DesktopMenuItem("改期到明天", Icons.Filled.DateRange) { onDismiss(); actions.onRescheduleTomorrow() }
    // 6. 延后 1 小时（无排期时灰显并提示）
    DesktopMenuItem(
        "延后 1 小时",
        color = if (actions.canDefer) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
    ) { onDismiss(); actions.onDeferOneHour() }
    // 7. 改期到下周
    DesktopMenuItem(
        "改期到下周",
        color = if (actions.canDefer) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
    ) { onDismiss(); actions.onRescheduleNextWeek() }
    // 8. 选择日期…
    DesktopMenuItem("选择日期…", Icons.Filled.DateRange) { onDismiss(); actions.onPickDate() }
    DesktopMenuDivider()
    // 9. 调整优先级
    DesktopMenuItem("高优先级", color = Pal.priorityColor(3L, dark)) { onDismiss(); actions.onSetPriority(3L) }
    DesktopMenuItem("中优先级", color = Pal.priorityColor(2L, dark)) { onDismiss(); actions.onSetPriority(2L) }
    DesktopMenuItem("低优先级", color = Pal.priorityColor(0L, dark)) { onDismiss(); actions.onSetPriority(0L) }
    // 10. 移动至项目…
    DesktopMenuItem("移至项目…", Icons.Filled.Build) { onDismiss(); actions.onMoveToProject() }
    // 11. 添加子任务
    DesktopMenuItem("添加子任务", Icons.Filled.Add) { onDismiss(); actions.onAddSubtask() }
    // 12. 复制待办
    DesktopMenuItem("复制待办") { onDismiss(); actions.onDuplicate() }
    // 13. 退回想法（未完成）
    if (!actions.done) {
        DesktopMenuItem("退回想法", IcIdea) { onDismiss(); actions.onReturnToIdea() }
    }
    if (actions.showConvertLegacy) {
        DesktopMenuItem("转换为项目…", Icons.Filled.Add) { onDismiss(); actions.onConvertLegacy() }
    }
    DesktopMenuDivider()
    // 14. 删除待办
    DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { onDismiss(); actions.onDelete() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskRow(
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

    Box(modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = taskRowMinHeight(density))
                .then(dragModifier)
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
            shape = RoundedCornerShape(DesignTokens.card),
            color = when {
                highlighted -> Pal.selectedBgColor(dark)
                selected -> Pal.selectedBgColor(dark)
                hovered -> MaterialTheme.colorScheme.surfaceContainerLow
                else -> MaterialTheme.colorScheme.surface
            },
            border = when {
                highlighted -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                selected -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                hovered || focused -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                else -> Pal.softCardBorder(MaterialTheme.colorScheme)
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
                    Spacer(Modifier.width(2.dp))
                }
            }
            if (compact) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = clickRow.padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    RowCheckCircle(dark, t, done, selectingMode, selected, onToggleSelect, actions.onToggleDone)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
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
                    if (project != null) {
                        Spacer(Modifier.width(6.dp))
                        val rawColor = Color(project.color.toInt())
                        Box(Modifier.size(7.dp).clip(CircleShape).background(projectTint(project, dark)))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            project.title,
                            fontSize = 12.sp,
                            color = Pal.projectTextTint(rawColor, dark),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 88.dp),
                        )
                    }
                    if (t.priority == 3L) {
                        Spacer(Modifier.width(5.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                .background(Pal.prioritySoftBg(3L, dark))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text("高", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Pal.priorityColor(3L, dark))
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
                        if (hovered || focused) {
                            Spacer(Modifier.width(2.dp))
                            HoverQuickActions(
                                dark = dark,
                                onEdit = actions.onEdit,
                                onReschedule = actions.onRescheduleTomorrow,
                                onDelete = actions.onDelete,
                            )
                        }
                        Spacer(Modifier.width(2.dp))
                        Box {
                            DesktopTooltip("更多操作") {
                                IconButton(
                                    onClick = { iconMenuOpen = true },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        "更多操作",
                                        Modifier.size(17.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            DesktopContextMenu(
                                expanded = iconMenuOpen,
                                offset = DpOffset((-190).dp, 4.dp),
                                onDismissRequest = { iconMenuOpen = false },
                            ) {
                                TaskRowMenuContent(dark = dark, actions = actions, onDismiss = { iconMenuOpen = false })
                            }
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = clickRow.padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    RowCheckCircle(dark, t, done, selectingMode, selected, onToggleSelect, actions.onToggleDone)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        DesktopTooltip(t.title) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                starPrefix()
                                Text(
                                    t.title,
                                    fontSize = DesignTokens.taskTitle,
                                    lineHeight = 21.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textDecoration = if (done) TextDecoration.LineThrough else null,
                                    color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        val hasProject = project != null
                        val hasSubs = subProgress != null && subProgress.second > 0
                        val isHigh = t.priority == 3L
                        val hasReminder = reminderSummary != null
                        val metaCount = listOf(hasProject, hasSubs, isHigh, hasReminder, isTodayFocus).count { it }
                        val notePreview = remember(t.note) {
                            t.note.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                        }
                        val showNote = metaCount <= 1 && notePreview.isNotEmpty()
                        if (metaCount > 0 || showNote) {
                            Spacer(Modifier.height(3.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (isTodayFocus) {
                                    Box(
                                        Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                            .background(Pal.prioritySoftBg(3L, dark))
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            "★ 今日重点",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Pal.priorityColor(3L, dark),
                                        )
                                    }
                                }
                                if (project != null) {
                                    val rawColor = Color(project.color.toInt())
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                            .clickable(enabled = !selectingMode) { onOpenProject(project._id) }
                                            .padding(vertical = 1.dp),
                                    ) {
                                        Box(Modifier.size(7.dp).clip(CircleShape).background(projectTint(project, dark)))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            project.title,
                                            fontSize = 12.sp,
                                            color = Pal.projectTextTint(rawColor, dark),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (subProgress != null && subProgress.second > 0) {
                                    Text(
                                        "步骤 ${subProgress.first}/${subProgress.second}",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        modifier = Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                            .clickable(enabled = !selectingMode) { actions.onEdit() }
                                            .padding(vertical = 1.dp),
                                    )
                                }
                                if (isHigh) {
                                    Box(
                                        Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                            .background(Pal.prioritySoftBg(3L, dark))
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            "高优先级",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Pal.priorityColor(3L, dark),
                                        )
                                    }
                                }
                                if (reminderSummary != null) {
                                    Text(
                                        reminderSummary,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                                if (showNote) {
                                    Text(
                                        notePreview,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.heightIn(min = 24.dp),
                    ) {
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
                            if (hovered || focused) {
                                HoverQuickActions(
                                    dark = dark,
                                    onEdit = actions.onEdit,
                                    onReschedule = actions.onRescheduleTomorrow,
                                    onDelete = actions.onDelete,
                                )
                            }
                            Box {
                                DesktopTooltip("更多操作") {
                                    IconButton(
                                        onClick = { iconMenuOpen = true },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.MoreVert,
                                            "更多操作",
                                            Modifier.size(17.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                DesktopContextMenu(
                                    expanded = iconMenuOpen,
                                    offset = DpOffset((-190).dp, 4.dp),
                                    onDismissRequest = { iconMenuOpen = false },
                                ) {
                                    TaskRowMenuContent(dark = dark, actions = actions, onDismiss = { iconMenuOpen = false })
                                }
                            }
                        }
                    }
                }
            }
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
private fun QuickDatePill(label: String, selected: Boolean, dark: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Pal.radiusCapsule))
            .background(
                if (selected) Candy.soft(DomainKind.TASK, dark)
                else if (hovered) MaterialTheme.colorScheme.surfaceContainerHigh
                else Color.Transparent
            )
            .border(
                1.dp,
                if (selected) Candy.main(DomainKind.TASK).copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f),
                RoundedCornerShape(Pal.radiusCapsule),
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
