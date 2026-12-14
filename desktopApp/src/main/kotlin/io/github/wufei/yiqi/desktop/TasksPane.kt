@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskReschedule
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.delay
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
    "plan" -> "计划"
    "done" -> "已完成"
    "inbox" -> "收集箱"
    else -> listName ?: "待办"
}

internal fun taskListEmptyText(listKey: String, searchQuery: String): String = when {
    searchQuery.isNotBlank() -> "没有匹配的待办"
    listKey == "today" -> "今天的待办都清空啦"
    listKey == "week" -> "未来 7 天还没有待办"
    listKey == "plan" -> "还没有计划中的待办"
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

@OptIn(ExperimentalMaterial3Api::class)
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
) {
    val db = DesktopApp.db
    val dissolve = LocalDissolveController.current
    val listDensity = DesktopApp.taskListDensity.value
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
    val subtaskTaskIds = remember(allSubs) { ExplicitProjectModel.tasksWithSubtasksIds(allSubs) }
    val legacyCandidates = remember(all, allSubs, aliveProjectIds) {
        ExplicitProjectModel.findLegacySubtaskTasks(all, allSubs, aliveProjectIds)
    }
    val subCountsByTask = remember(version) {
        allSubs
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
    }

    var selectingMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var collapsedGroups by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var planBoardMode by remember { mutableStateOf(true) }
    var showReschedule by remember { mutableStateOf(false) }
    var showBatchPriority by remember { mutableStateOf(false) }
    var showBatchDatePicker by remember { mutableStateOf(false) }
    var deletingTask by remember { mutableStateOf<Tasks?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf("") }
    var quickText by remember { mutableStateOf(TextFieldValue("")) }
    var quickDayMode by remember { mutableIntStateOf(0) } // 0 今天 1 明天 2 选日期
    var quickProjectId by remember { mutableStateOf<Long?>(null) }
    var quickProjectMenuOpen by remember { mutableStateOf(false) }
    var showNewQuickProject by remember { mutableStateOf(false) }
    var includeSubtasks by remember { mutableStateOf(false) }
    var moveTaskIds by remember { mutableStateOf<List<Long>?>(null) }
    var legacyConvertInitial by remember { mutableStateOf<Long?>(null) }
    var undoBanner by remember { mutableStateOf<DesktopUndoBanner?>(null) }
    val quickSubmitThrottle = remember { SubmitThrottle() }
    val listState = rememberLazyListState()

    val localModalOpen = showReschedule || showBatchPriority || showBatchDatePicker ||
        deletingTask != null || confirmBatchDelete || moveTaskIds != null ||
        legacyConvertInitial != null || showNewQuickProject
    LaunchedEffect(localModalOpen) { onModalStateChange(localModalOpen) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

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
            draft.copy(projectId = quickProjectId),
            {
                quickText = TextFieldValue("")
                quickDayMode = 0
                quickProjectId = null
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
        if (quickDayMode == 2) {
            openQuickDateEditor(extractQuickAddDraft(quickText.text, now, desktopZone))
            return
        }
        if (!quickSubmitThrottle.tryAcquire(raw, now)) return
        val parsed = QuickAdd.parse(raw, now, desktopZone)
        val title = parsed.title.trim().ifBlank { raw }
        val due = if (parsed.due > 0L) parsed.due else quickPresetDue()
        val end = parsed.end.takeIf { it > due }
        val listId = listKey.removePrefix("list:").toLongOrNull()
            ?.takeIf { id -> lists.any { it._id == id } }
        val uuid = UUID.randomUUID().toString()
        val targetProjectId = quickProjectId?.takeIf { it in aliveProjectIds }
        db.yiqi.transaction {
            if (targetProjectId != null) {
                val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(targetProjectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.tasksQueries.insertProjectTask(
                    title,
                    "",
                    parsed.priority.toLong(),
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
                    parsed.priority.toLong(),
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
        val projectName = targetProjectId?.let { projectsById[it]?.title }
        statusNotice = if (projectName != null) "已加入「$projectName」· ${dateHead(due)} ${timeOf(due)}" else "已加入「${dateHead(due)} ${timeOf(due)}」"
        DesktopApp.bump()
    }

    LaunchedEffect(statusNotice) {
        if (statusNotice.isNotBlank()) {
            delay(3000)
            statusNotice = ""
        }
    }

    LaunchedEffect(listKey) {
        selectingMode = false
        selectedIds = emptySet()
    }

    val activeListName = lists.firstOrNull { it._id == listKey.removePrefix("list:").toLongOrNull() }?.name
    val title = taskListPageTitle(listKey, activeListName)

    fun toggleTaskDone(task: Tasks) {
        val now = System.currentTimeMillis()
        if (task.done != 0L) {
            db.yiqi.tasksQueries.unmarkTask(now, task._id)
            DesktopApp.bump()
        } else {
            db.yiqi.tasksQueries.markCompleted(now, now, task._id)
            DesktopPetController.onYiqiGoalCompleted(task.title)
            undoBanner = DesktopUndoBanner(
                message = "已完成「${task.title}」",
                onUndo = {
                    val undoNow = System.currentTimeMillis()
                    db.yiqi.tasksQueries.unmarkTask(undoNow, task._id)
                    DesktopApp.bump()
                },
            )
            DesktopApp.bump()
        }
    }

    val searchFiltered = remember(all, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) all
        else all.filter { it.title.contains(q, ignoreCase = true) || it.note.contains(q, ignoreCase = true) }
    }
    val filteredTasks = remember(searchFiltered, includeSubtasks, subtaskTaskIds) {
        if (includeSubtasks) searchFiltered.filter { it._id in subtaskTaskIds } else searchFiltered
    }

    val isPlanBoard = listKey == "plan" && planBoardMode
    // 「包含子任务」计数口径：当前视图（含搜索）未开启该筛选前实际展示的任务集合
    val visibleTaskIdsBeforeSubtaskFilter = remember(searchFiltered, listKey, version, searchQuery, isPlanBoard) {
        val nowMs = System.currentTimeMillis()
        val visibleGroups = if (searchQuery.isNotBlank()) {
            buildList {
                val active = searchFiltered.filter { it.done == 0L }
                val done = searchFiltered.filter { it.done != 0L }
                if (active.isNotEmpty()) add("搜索结果" to active)
                if (done.isNotEmpty()) add("已完成" to done)
            }
        } else {
            when (listKey) {
                "today" -> DesktopTaskFilters.todayGroupsWithCompleted(searchFiltered, desktopZone, nowMs)
                "plan" -> DesktopTaskFilters.planListGroupsWithCompletedToday(searchFiltered, desktopZone, nowMs)
                else -> TaskGrouper.group(searchFiltered, listKey, desktopZone, nowMs)
            }
        }
        val listIds = visibleGroups.flatMap { it.second }.map { it._id }
        val boardIds = if (isPlanBoard) {
            DesktopTaskFilters.planQuadrantsWithCompletedToday(searchFiltered, desktopZone, nowMs)
                .flatMap { it.tasks }.map { it._id }
        } else {
            emptyList()
        }
        (listIds + boardIds).toSet()
    }
    val subtaskMatchCount = remember(visibleTaskIdsBeforeSubtaskFilter, subtaskTaskIds) {
        visibleTaskIdsBeforeSubtaskFilter.count { it in subtaskTaskIds }
    }

    val groups = remember(filteredTasks, listKey, version, searchQuery) {
        val nowMs = System.currentTimeMillis()
        if (searchQuery.isNotBlank()) {
            val active = filteredTasks.filter { it.done == 0L }
            val done = filteredTasks.filter { it.done != 0L }
            buildList {
                if (active.isNotEmpty()) add("搜索结果" to active)
                if (done.isNotEmpty()) add("已完成" to done)
            }
        } else {
            when (listKey) {
                "today" -> DesktopTaskFilters.todayGroupsWithCompleted(filteredTasks, desktopZone, nowMs)
                "plan" -> DesktopTaskFilters.planListGroupsWithCompletedToday(filteredTasks, desktopZone, nowMs)
                else -> TaskGrouper.group(filteredTasks, listKey, desktopZone, nowMs)
            }
        }
    }

    val planBuckets = remember(filteredTasks, version, searchQuery, isPlanBoard) {
        if (isPlanBoard) {
            DesktopTaskFilters.planQuadrantsWithCompletedToday(filteredTasks, desktopZone, System.currentTimeMillis())
        } else {
            emptyList()
        }
    }

    fun submitQuadrantQuickTask(rawText: String, quadrant: TaskGrouper.PlanQuadrant) {
        val raw = rawText.trim()
        if (raw.isEmpty()) return
        val now = System.currentTimeMillis()
        val parsed = QuickAdd.parse(raw, now, desktopZone)
        val taskTitle = parsed.title.trim().ifBlank { raw }
        val due = if (parsed.due > 0L) parsed.due else tomorrow9amMillis()
        val end = parsed.end.takeIf { it > due }
        val explicitPriority = Regex("!([1-3高中低])").containsMatchIn(raw)
        val priority = if (explicitPriority) parsed.priority.toLong() else quadrant.priorityValue
        val uuid = UUID.randomUUID().toString()
        db.yiqi.transaction {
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
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            Reminds.replace(db, id, listOf(0))
        }
        statusNotice = "已加入${quadrant.shortTitle}「${dateHead(due)} ${timeOf(due)}」"
        DesktopApp.bump()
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
                        listOf(true to "三象限", false to "列表").forEachIndexed { idx, (board, label) ->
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
                            .width(if (compactBar) 170.dp else 220.dp),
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
                                    if (!selectingMode) selectedIds = emptySet()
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
                        if (!selectingMode) selectedIds = emptySet()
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
            // 内联快速添加条：输入回车即建待办，日期胶囊只在文本未包含日期时生效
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
                    onValueChange = { quickText = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Candy.main(DomainKind.TASK)),
                    modifier = Modifier.weight(1f).widthIn(min = 160.dp).height(36.dp).onPreviewKeyEvent { ev ->
                        if (ev.shouldCommitOnEnter(quickText.composition)) {
                            submitQuickTask()
                            true
                        } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                            false
                        } else false
                    },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (quickText.text.isEmpty()) {
                                Text(
                                    "快速添加：明天下午 3 点开会 !高，回车即建",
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
                                            val draft = extractQuickAddDraft(quickText.text, System.currentTimeMillis(), desktopZone)
                                            openQuickDateEditor(draft)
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
                                    val draft = extractQuickAddDraft(quickText.text, System.currentTimeMillis(), desktopZone)
                                    openQuickDateEditor(draft)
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
            }
            Spacer(Modifier.height(if (isPlanBoard) 8.dp else 0.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = if (isPlanBoard) 2.dp else 8.dp, bottom = 2.dp)) {
                QuickDatePill(
                    label = "包含子任务 ($subtaskMatchCount)",
                    selected = includeSubtasks,
                    dark = dark,
                    onClick = { includeSubtasks = !includeSubtasks },
                )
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("已选 ${selectedIds.size} 项", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        val visibleIds = if (isPlanBoard) {
                            planBuckets.flatMap { it.tasks }.map { it._id }.toSet()
                        } else {
                            groups.flatMap { it.second }.map { it._id }.toSet()
                        }
                        selectedIds = if (selectedIds.size == visibleIds.size) emptySet() else visibleIds
                    }) { Text("全选") }
                    TextButton(enabled = selectedIds.isNotEmpty(), onClick = {
                        val now = System.currentTimeMillis()
                        selectedIds.forEach { db.yiqi.tasksQueries.markCompleted(now, now, it) }
                        selectedIds = emptySet()
                        selectingMode = false
                        DesktopApp.bump()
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
                                        val now = System.currentTimeMillis()
                                        selectedIds.forEach { id ->
                                            val t = all.firstOrNull { it._id == id } ?: return@forEach
                                            db.yiqi.tasksQueries.updateOneOff(
                                                t.title,
                                                t.note,
                                                q.priorityValue,
                                                t.due,
                                                t.end?.takeIf { it > 0L },
                                                t.list_id,
                                                now,
                                                t._id,
                                            )
                                        }
                                        selectedIds = emptySet()
                                        selectingMode = false
                                        DesktopApp.bump()
                                    },
                                )
                            }
                        }
                    }
                    Box {
                        TextButton(enabled = selectedIds.isNotEmpty(), onClick = { showReschedule = true }) { Text("改期") }
                        DropdownMenu(expanded = showReschedule, onDismissRequest = { showReschedule = false }) {
                            DropdownMenuItem(text = { Text("今天") }, onClick = {
                                showReschedule = false
                                val now = System.currentTimeMillis()
                                val today = local(now).date
                                TaskReschedule.rescheduleTasksToDate(db, selectedIds, today, desktopZone, now)
                                selectedIds = emptySet()
                                selectingMode = false
                                DesktopApp.bump()
                            })
                            DropdownMenuItem(text = { Text("明天") }, onClick = {
                                showReschedule = false
                                val now = System.currentTimeMillis()
                                val tomorrow = local(now).date.plus(DatePeriod(days = 1))
                                TaskReschedule.rescheduleTasksToDate(db, selectedIds, tomorrow, desktopZone, now)
                                selectedIds = emptySet()
                                selectingMode = false
                                DesktopApp.bump()
                            })
                            DropdownMenuItem(text = { Text("选择日期…") }, onClick = {
                                showReschedule = false
                                showBatchDatePicker = true
                            })
                            DropdownMenuItem(text = { Text("退回想法") }, onClick = {
                                showReschedule = false
                                val now = System.currentTimeMillis()
                                var count = 0
                                selectedIds.forEach {
                                    if (IdeaActions.returnTaskToIdea(db, it, now) != null) count++
                                }
                                selectedIds = emptySet()
                                selectingMode = false
                                statusNotice = "已退回「想法」($count 条)"
                                DesktopApp.bump()
                            })
                        }
                    }
                    TextButton(enabled = selectedIds.isNotEmpty(), onClick = { moveTaskIds = selectedIds.toList() }) {
                        Text("移至项目")
                    }
                    TextButton(enabled = selectedIds.isNotEmpty(), onClick = { confirmBatchDelete = true }) {
                        Text("删除", color = Pal.dangerColor(dark))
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
                        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                    },
                    onEdit = onEdit,
                    onQuickAdd = ::submitQuadrantQuickTask,
                    onToggleDone = { task -> toggleTaskDone(task) },
                    onMoveQuadrant = { task, target ->
                        val now = System.currentTimeMillis()
                        db.yiqi.tasksQueries.updateOneOff(
                            task.title,
                            task.note,
                            target.priorityValue,
                            task.due,
                            task.end?.takeIf { it > 0L },
                            task.list_id,
                            now,
                            task._id,
                        )
                        statusNotice = "已移至${Pal.priorityFullLabel(target.priorityValue)}"
                        DesktopApp.bump()
                    },
                    onRescheduleTomorrow = { task ->
                        val now = System.currentTimeMillis()
                        val tomorrow = local(now).date.plus(DatePeriod(days = 1))
                        TaskReschedule.rescheduleTaskToDate(db, task._id, tomorrow, desktopZone, now)
                        DesktopApp.bump()
                    },
                    onReturnToIdea = { task ->
                        val now = System.currentTimeMillis()
                        if (IdeaActions.returnTaskToIdea(db, task._id, now) != null) {
                            statusNotice = "已退回「想法」"
                            DesktopApp.bump()
                        }
                    },
                    onDelete = { task -> deletingTask = task },
                    onOpenProjectTask = onOpenProjectTask,
                    projectsById = projectsById,
                    onOpenProject = onOpenProject,
                    onMoveTaskToProject = { task -> moveTaskIds = listOf(task._id) },
                    onConvertLegacyTask = { task -> legacyConvertInitial = task._id },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(taskListItemGap(listDensity)),
                ) {
                    groups.forEach { (name, rows) ->
                        val defaultCollapsed = (name == "已完成" && listKey != "done")
                        val collapsed = collapsedGroups[name] ?: defaultCollapsed
                        item("h-$name") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { collapsedGroups = collapsedGroups + (name to !collapsed) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                            ) {
                                Text(if (collapsed) "▸" else "▾", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (name == "逾期") Pal.dangerColor(dark) else MaterialTheme.colorScheme.outline,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("${rows.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        if (!collapsed) {
                            items(rows.size, key = { "t-${rows[it]._id}" }) { i ->
                                val task = rows[i]
                                val dKey = "task-${task._id}"
                                val realProject = task.project_id?.let { projectsById[it] }
                                TaskRow(
                                    modifier = Modifier.dissolveTarget(dKey),
                                    dark = dark,
                                    t = task,
                                    density = listDensity,
                                    reminders = remindersByTask[task._id].orEmpty(),
                                    highlighted = selectedTaskId == task._id,
                                    subProgress = subCountsByTask[task._id],
                                    project = realProject,
                                    selectingMode = selectingMode,
                                    selected = task._id in selectedIds,
                                    onToggleSelect = {
                                        selectedIds = if (task._id in selectedIds) selectedIds - task._id else selectedIds + task._id
                                    },
                                    onToggleDone = { toggleTaskDone(task) },
                                    onDelete = { deletingTask = task },
                                    onReturnedToIdea = { statusNotice = "已退回「想法」" },
                                    onEdit = { id, pre -> onEdit(id, pre, null) },
                                    onOpenProjectTask = onOpenProjectTask,
                                    onOpenProject = onOpenProject,
                                    onMoveToProject = { moveTaskIds = listOf(task._id) },
                                    onConvertLegacy = { legacyConvertInitial = task._id },
                                )
                            }
                        }
                    }
                    if (groups.isEmpty()) {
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
            }
            }
            }
        }
    }

    if (showBatchDatePicker) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showBatchDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        val now = System.currentTimeMillis()
                        TaskReschedule.rescheduleTasksToDate(db, selectedIds, d, desktopZone, now)
                        selectedIds = emptySet()
                        selectingMode = false
                        DesktopApp.bump()
                    }
                    showBatchDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showBatchDatePicker = false }) { Text("取消") } },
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
                        db.yiqi.tasksQueries.softDeleteTask(now, now, task._id)
                        DesktopApp.bump()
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
            text = { Text("将已选中的 ${selectedIds.size} 条待办移入回收站？可在回收站恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    selectedIds.forEach { db.yiqi.tasksQueries.softDeleteTask(now, now, it) }
                    selectedIds = emptySet()
                    selectingMode = false
                    confirmBatchDelete = false
                    DesktopApp.bump()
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
                undoBanner = DesktopUndoBanner(
                    message = message,
                    warning = if (skipped.isNotEmpty()) {
                        "有 ${skipped.size} 条待规划待办尚未设置日期，已跳过移出；请先设日期后再移出项目"
                    } else null,
                    onUndo = if (snapshot.entries.isNotEmpty()) {
                        {
                            ProjectActions.undoMoveTasksToProject(db, snapshot, System.currentTimeMillis())
                            DesktopApp.bump()
                        }
                    } else null,
                )
                selectedIds = emptySet()
                selectingMode = false
            },
        )
    }

    legacyConvertInitial?.let { initialId ->
        val candidateIds = remember(initialId, legacyCandidates) {
            buildList {
                val all = legacyCandidates.map { it._id }
                if (initialId in all) add(initialId)
                addAll(all.filter { it != initialId })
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
    done: Boolean,
    showConvertLegacy: Boolean,
    onDismiss: () -> Unit,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onMoveToProject: () -> Unit,
    onConvertLegacy: () -> Unit,
    onRescheduleToday: () -> Unit,
    onRescheduleTomorrow: () -> Unit,
    onReturnToIdea: () -> Unit,
    onSetPriority: (Long) -> Unit,
    onDelete: () -> Unit,
) {
    DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { onDismiss(); onToggleDone() }
    DesktopMenuItem("编辑待办", Icons.Filled.Edit) { onDismiss(); onEdit() }
    DesktopMenuItem("移至项目…", Icons.Filled.Build) { onDismiss(); onMoveToProject() }
    if (showConvertLegacy) {
        DesktopMenuItem("转换为项目…", Icons.Filled.Add) { onDismiss(); onConvertLegacy() }
    }
    DesktopMenuDivider()
    DesktopMenuItem("改期到今天", Icons.Filled.DateRange) { onDismiss(); onRescheduleToday() }
    DesktopMenuItem("改期到明天", Icons.Filled.DateRange) { onDismiss(); onRescheduleTomorrow() }
    if (!done) {
        DesktopMenuItem("退回想法", IcIdea) { onDismiss(); onReturnToIdea() }
    }
    DesktopMenuDivider()
    DesktopMenuItem("高优先级", color = Pal.priorityColor(3L, dark)) { onDismiss(); onSetPriority(3L) }
    DesktopMenuItem("中优先级", color = Pal.priorityColor(2L, dark)) { onDismiss(); onSetPriority(2L) }
    DesktopMenuItem("低优先级", color = Pal.priorityColor(0L, dark)) { onDismiss(); onSetPriority(0L) }
    DesktopMenuDivider()
    DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { onDismiss(); onDelete() }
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
    subProgress: Pair<Int, Int>?,
    project: Projects? = null,
    selectingMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onToggleDone: () -> Unit,
    onDelete: () -> Unit,
    onReturnedToIdea: () -> Unit = {},
    onEdit: (Long, Long?) -> Unit,
    onOpenProjectTask: (Long) -> Unit = {},
    onOpenProject: (Long) -> Unit = {},
    onMoveToProject: () -> Unit = {},
    onConvertLegacy: () -> Unit = {},
) {
    val db = DesktopApp.db
    val densityLocal = LocalDensity.current
    val done = t.done != 0L
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    var contextMenuOpen by remember { mutableStateOf(false) }
    var iconMenuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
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

    fun setDueDaysFromToday(days: Int) {
        val now = System.currentTimeMillis()
        val targetDate = local(now).date.plus(DatePeriod(days = days))
        TaskReschedule.rescheduleTaskToDate(db, t._id, targetDate, desktopZone, now)
        DesktopApp.bump()
    }

    fun setPriority(p: Long) {
        val now = System.currentTimeMillis()
        db.yiqi.tasksQueries.updateOneOff(t.title, t.note, p, t.due, t.end?.takeIf { it > 0L }, t.list_id, now, t._id)
        DesktopApp.bump()
    }

    val showConvertLegacy = project == null && subProgress != null && subProgress.second > 0

    Box(modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = taskRowMinHeight(density))
                .hoverable(interaction)
                .focusable(interactionSource = interaction)
                .pointerInput(t._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(densityLocal) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                }
                                contextMenuOpen = true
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
                if (selectingMode) onToggleSelect() else onEdit(t._id, null)
            }
            if (compact) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = clickRow.padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    RowCheckCircle(dark, t, done, selectingMode, selected, onToggleSelect, onToggleDone)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        DesktopTooltip(t.title) {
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
                                onEdit = { onEdit(t._id, null) },
                                onReschedule = { setDueDaysFromToday(1) },
                                onDelete = onDelete,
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
                                offset = DpOffset((-168).dp, 4.dp),
                                onDismissRequest = { iconMenuOpen = false },
                            ) {
                                TaskRowMenuContent(
                                    dark = dark,
                                    done = done,
                                    showConvertLegacy = showConvertLegacy,
                                    onDismiss = { iconMenuOpen = false },
                                    onToggleDone = onToggleDone,
                                    onEdit = { onEdit(t._id, null) },
                                    onMoveToProject = onMoveToProject,
                                    onConvertLegacy = onConvertLegacy,
                                    onRescheduleToday = { setDueDaysFromToday(0) },
                                    onRescheduleTomorrow = { setDueDaysFromToday(1) },
                                    onReturnToIdea = {
                                        val now = System.currentTimeMillis()
                                        if (IdeaActions.returnTaskToIdea(db, t._id, now) != null) {
                                            onReturnedToIdea()
                                            DesktopApp.bump()
                                        }
                                    },
                                    onSetPriority = { setPriority(it) },
                                    onDelete = onDelete,
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = clickRow.padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    RowCheckCircle(dark, t, done, selectingMode, selected, onToggleSelect, onToggleDone)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        DesktopTooltip(t.title) {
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
                        val hasProject = project != null
                        val hasSubs = subProgress != null && subProgress.second > 0
                        val isHigh = t.priority == 3L
                        val hasReminder = reminderSummary != null
                        val metaCount = listOf(hasProject, hasSubs, isHigh, hasReminder).count { it }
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
                                            .clickable(enabled = !selectingMode) { onEdit(t._id, null) }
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
                                    onEdit = { onEdit(t._id, null) },
                                    onReschedule = { setDueDaysFromToday(1) },
                                    onDelete = onDelete,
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
                                    offset = DpOffset((-168).dp, 4.dp),
                                    onDismissRequest = { iconMenuOpen = false },
                                ) {
                                    TaskRowMenuContent(
                                        dark = dark,
                                        done = done,
                                        showConvertLegacy = showConvertLegacy,
                                        onDismiss = { iconMenuOpen = false },
                                        onToggleDone = onToggleDone,
                                        onEdit = { onEdit(t._id, null) },
                                        onMoveToProject = onMoveToProject,
                                        onConvertLegacy = onConvertLegacy,
                                        onRescheduleToday = { setDueDaysFromToday(0) },
                                        onRescheduleTomorrow = { setDueDaysFromToday(1) },
                                        onReturnToIdea = {
                                            val now = System.currentTimeMillis()
                                            if (IdeaActions.returnTaskToIdea(db, t._id, now) != null) {
                                                onReturnedToIdea()
                                                DesktopApp.bump()
                                            }
                                        },
                                        onSetPriority = { setPriority(it) },
                                        onDelete = onDelete,
                                    )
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
            TaskRowMenuContent(
                dark = dark,
                done = done,
                showConvertLegacy = showConvertLegacy,
                onDismiss = { contextMenuOpen = false },
                onToggleDone = onToggleDone,
                onEdit = { onEdit(t._id, null) },
                onMoveToProject = onMoveToProject,
                onConvertLegacy = onConvertLegacy,
                onRescheduleToday = { setDueDaysFromToday(0) },
                onRescheduleTomorrow = { setDueDaysFromToday(1) },
                onReturnToIdea = {
                    val now = System.currentTimeMillis()
                    if (IdeaActions.returnTaskToIdea(db, t._id, now) != null) {
                        onReturnedToIdea()
                        DesktopApp.bump()
                    }
                },
                onSetPriority = { setPriority(it) },
                onDelete = onDelete,
            )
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

