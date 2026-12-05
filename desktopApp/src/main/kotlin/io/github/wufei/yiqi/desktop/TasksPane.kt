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
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Projects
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
    onOpenCalendar: () -> Unit = {},
    onOpenProject: (Long) -> Unit = {},
    onModalStateChange: (Boolean) -> Unit = {},
) {
    val db = DesktopApp.db
    val dissolve = LocalDissolveController.current
    val all = remember(version) {
        db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
    }
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    val projectsById = remember(version) {
        db.yiqi.projectsQueries.selectAliveProjects().executeAsList().associateBy { it._id }
    }
    val subCountsByTask = remember(version) {
        db.yiqi.subsQueries.selectAllSubs().executeAsList()
            .filter { it.deleted == 0L }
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
    var quickText by remember { mutableStateOf("") }
    var quickDayMode by remember { mutableIntStateOf(0) } // 0 今天 1 明天 2 选日期
    val listState = rememberLazyListState()

    val localModalOpen = showReschedule || showBatchPriority || showBatchDatePicker ||
        deletingTask != null || confirmBatchDelete
    LaunchedEffect(localModalOpen) { onModalStateChange(localModalOpen) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    fun quickPresetDue(): Long {
        val nowLocal = local(System.currentTimeMillis())
        return when (quickDayMode) {
            1 -> nowLocal.date.plus(DatePeriod(days = 1)).atTime(9, 0)
                .toInstant(desktopZone).toEpochMilliseconds()
            else -> {
                val (h, m) = if (nowLocal.hour < 22) (nowLocal.hour + 1) to 0 else 23 to 30
                nowLocal.date.atTime(h, m).toInstant(desktopZone).toEpochMilliseconds()
            }
        }
    }

    fun submitQuickTask() {
        val raw = quickText.trim()
        val now = System.currentTimeMillis()
        val parsed = QuickAdd.parse(raw, now, desktopZone)
        val title = parsed.title.trim().ifBlank { raw }
        if (quickDayMode == 2) {
            quickText = ""
            onEdit(-1L, parsed.due.takeIf { it > 0 }, null)
            return
        }
        if (raw.isEmpty()) return
        val due = if (parsed.due > 0L) parsed.due else quickPresetDue()
        val end = parsed.end.takeIf { it > due }
        val listId = listKey.removePrefix("list:").toLongOrNull()
            ?.takeIf { id -> lists.any { it._id == id } }
        val uuid = UUID.randomUUID().toString()
        db.yiqi.transaction {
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
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            Reminds.replace(db, id, listOf(0))
        }
        quickText = ""
        statusNotice = "已加入「${dateHead(due)} ${timeOf(due)}」"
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

    val title = when (listKey) {
        "today" -> "今天"
        "week" -> "最近7天"
        "plan" -> "计划"
        "done" -> "已完成"
        "inbox" -> "收集箱"
        else -> lists.firstOrNull { it._id == listKey.removePrefix("list:").toLongOrNull() }?.name ?: "待办"
    }

    val filteredTasks = remember(all, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) all
        else all.filter { it.title.contains(q, ignoreCase = true) || it.note.contains(q, ignoreCase = true) }
    }

    val groups = remember(filteredTasks, listKey, version, searchQuery) {
        if (searchQuery.isNotBlank()) {
            val active = filteredTasks.filter { it.done == 0L }
            val done = filteredTasks.filter { it.done != 0L }
            buildList {
                if (active.isNotEmpty()) add("搜索结果" to active)
                if (done.isNotEmpty()) add("已完成" to done)
            }
        } else {
            TaskGrouper.group(filteredTasks, listKey, desktopZone, System.currentTimeMillis())
        }
    }

    val isPlanBoard = listKey == "plan" && planBoardMode
    val planBuckets = remember(filteredTasks, version, searchQuery, isPlanBoard) {
        if (isPlanBoard) {
            TaskGrouper.planQuadrants(filteredTasks, desktopZone, System.currentTimeMillis())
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
        Column(Modifier.widthIn(max = if (isPlanBoard) 1480.dp else 1180.dp).fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                if (listKey == "plan") {
                    Spacer(Modifier.width(12.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.width(148.dp)) {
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
                if (statusNotice.isNotBlank()) {
                    Spacer(Modifier.width(12.dp))
                    Text(statusNotice, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.weight(1f))
                DesktopSearchBox(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = "搜索待办 (Ctrl+F)",
                    focusRequester = searchFocus,
                    modifier = Modifier.width(220.dp),
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    selectingMode = !selectingMode
                    if (!selectingMode) selectedIds = emptySet()
                }) { Text(if (selectingMode) "退出多选" else "多选") }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onOpenCalendar) {
                    Icon(Icons.Filled.DateRange, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("日历")
                }
                Spacer(Modifier.width(2.dp))
                Button(
                    onClick = { onEdit(-1L, if (listKey == "plan") tomorrow9amMillis() else null, null) },
                    shape = RoundedCornerShape(Pal.radiusCapsule),
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建待办")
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
                    modifier = Modifier.weight(1f).height(36.dp).onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                            submitQuickTask()
                            true
                        } else false
                    },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (quickText.isEmpty()) {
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
                listOf(0 to "今天", 1 to "明天", 2 to "选日期…").forEach { (mode, label) ->
                    QuickDatePill(
                        label = label,
                        selected = quickDayMode == mode,
                        dark = dark,
                        onClick = {
                            quickDayMode = mode
                            if (mode == 2) submitQuickTask()
                        },
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(Candy.main(DomainKind.TASK))
                        .clickable { submitQuickTask() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Check, "添加待办", Modifier.size(17.dp), tint = Color(0xFF083344))
                }
            }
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
                                    text = { Text("设为${q.shortTitle}") },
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
                            val today = local(System.currentTimeMillis()).date
                            DropdownMenuItem(text = { Text("今天 09:00") }, onClick = {
                                showReschedule = false
                                val due = today.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
                                val now = System.currentTimeMillis()
                                selectedIds.forEach {
                                    db.yiqi.tasksQueries.setTaskDue(due, null, now, it)
                                    if (Reminds.load(db, it).isEmpty()) Reminds.replace(db, it, listOf(0))
                                }
                                selectedIds = emptySet()
                                selectingMode = false
                                DesktopApp.bump()
                            })
                            DropdownMenuItem(text = { Text("明天 09:00") }, onClick = {
                                showReschedule = false
                                val due = today.plus(DatePeriod(days = 1)).atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
                                val now = System.currentTimeMillis()
                                selectedIds.forEach {
                                    db.yiqi.tasksQueries.setTaskDue(due, null, now, it)
                                    if (Reminds.load(db, it).isEmpty()) Reminds.replace(db, it, listOf(0))
                                }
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
                    TextButton(enabled = selectedIds.isNotEmpty(), onClick = { confirmBatchDelete = true }) {
                        Text("删除", color = Pal.danger)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (isPlanBoard) {
                PlanQuadrantsBoard(
                    dark = dark,
                    buckets = planBuckets,
                    subCountsByTask = subCountsByTask,
                    projectsById = projectsById,
                    selectingMode = selectingMode,
                    selectedIds = selectedIds,
                    onToggleSelect = { id ->
                        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                    },
                    onEdit = onEdit,
                    onQuickAdd = ::submitQuadrantQuickTask,
                    onToggleDone = { task ->
                        val now = System.currentTimeMillis()
                        db.yiqi.tasksQueries.markCompleted(now, now, task._id)
                        DesktopApp.bump()
                        DesktopPetController.onYiqiGoalCompleted(task.title)
                    },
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
                        statusNotice = "已移至${target.shortTitle}"
                        DesktopApp.bump()
                    },
                    onRescheduleTomorrow = { task ->
                        val now = System.currentTimeMillis()
                        val due = tomorrow9amMillis()
                        db.yiqi.tasksQueries.setTaskDue(due, null, now, task._id)
                        if (Reminds.load(db, task._id).isEmpty()) Reminds.replace(db, task._id, listOf(0))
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
                    onOpenProject = onOpenProject,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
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
                                    color = if (name == "逾期") Pal.danger else MaterialTheme.colorScheme.outline,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("${rows.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        if (!collapsed) {
                            items(rows.size, key = { "t-${rows[it]._id}" }) { i ->
                                val task = rows[i]
                                val dKey = "task-${task._id}"
                                TaskRow(
                                    modifier = Modifier.dissolveTarget(dKey),
                                    dark = dark,
                                    t = task,
                                    subProgress = subCountsByTask[task._id],
                                    project = task.project_id?.let { projectsById[it] },
                                    selectingMode = selectingMode,
                                    selected = task._id in selectedIds,
                                    onToggleSelect = {
                                        selectedIds = if (task._id in selectedIds) selectedIds - task._id else selectedIds + task._id
                                    },
                                    onDelete = { deletingTask = task },
                                    onReturnedToIdea = { statusNotice = "已退回「想法」" },
                                    onEdit = { id, pre -> onEdit(id, pre, null) },
                                    onOpenProject = onOpenProject,
                                )
                            }
                        }
                    }
                    if (groups.isEmpty()) {
                        item {
                            val emptyText = when {
                                searchQuery.isNotBlank() -> "没有匹配的待办"
                                listKey == "today" -> "今天的待办都清空啦"
                                listKey == "week" -> "最近 7 天暂无待办"
                                listKey == "plan" -> "还没有计划中的待办"
                                listKey == "done" -> "还没有已完成的待办"
                                else -> "还没有待办"
                            }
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

    if (showBatchDatePicker) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showBatchDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        val due = d.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
                        val now = System.currentTimeMillis()
                        selectedIds.forEach { id ->
                            db.yiqi.tasksQueries.setTaskDue(due, null, now, id)
                            if (Reminds.load(db, id).isEmpty()) Reminds.replace(db, id, listOf(0))
                        }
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
                }) { Text("删除", color = Pal.danger) }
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
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmBatchDelete = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun TaskRow(
    modifier: Modifier,
    dark: Boolean,
    t: Tasks,
    subProgress: Pair<Int, Int>?,
    project: Projects?,
    selectingMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onDelete: () -> Unit,
    onReturnedToIdea: () -> Unit = {},
    onEdit: (Long, Long?) -> Unit,
    onOpenProject: (Long) -> Unit = {},
) {
    val db = DesktopApp.db
    val density = LocalDensity.current
    val done = t.done != 0L
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val nowMs = System.currentTimeMillis()
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
    val isOverdue = !done && t.due != null && t.due!! < nowMs
    val isToday = t.due != null && local(t.due!!).date == todayDate
    val isTomorrow = t.due != null && local(t.due!!).date == todayDate.plus(DatePeriod(days = 1))
    val dueLabel = remember(t.due, t.end, done, todayDate) {
        val d = t.due ?: return@remember ""
        val dayPrefix = when {
            isToday -> "今天"
            isTomorrow -> "明天"
            else -> {
                val l = local(d)
                "${l.month.number}月${l.day}日"
            }
        }
        val range = timeOf(d) + (t.end?.takeIf { it > 0L }?.let { "–" + timeOf(it) } ?: "")
        "$dayPrefix $range"
    }

    fun toggleDone() {
        val now = System.currentTimeMillis()
        if (done) db.yiqi.tasksQueries.unmarkTask(now, t._id)
        else {
            db.yiqi.tasksQueries.markCompleted(now, now, t._id)
            DesktopPetController.onYiqiGoalCompleted(t.title)
        }
        DesktopApp.bump()
    }

    fun setDueDaysFromToday(days: Int) {
        val now = System.currentTimeMillis()
        val newDue = local(now).date.plus(DatePeriod(days = days)).atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
        db.yiqi.tasksQueries.setTaskDue(newDue, null, now, t._id)
        if (Reminds.load(db, t._id).isEmpty()) Reminds.replace(db, t._id, listOf(0))
        DesktopApp.bump()
    }

    fun setPriority(p: Long) {
        val now = System.currentTimeMillis()
        db.yiqi.tasksQueries.updateOneOff(t.title, t.note, p, t.due, t.end?.takeIf { it > 0L }, t.list_id, now, t._id)
        DesktopApp.bump()
    }

    Box(modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .hoverable(interaction)
                .focusable(interactionSource = interaction)
                .pointerInput(t._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                }
                                menuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(12.dp),
            color = when {
                selected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                hovered -> MaterialTheme.colorScheme.surfaceContainerLow
                else -> MaterialTheme.colorScheme.surface
            },
            border = if ((hovered || focused) && !selected) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
            } else {
                Pal.softCardBorder(MaterialTheme.colorScheme)
            },
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth()
                    .clickable(interactionSource = interaction, indication = null) {
                        if (selectingMode) onToggleSelect() else onEdit(t._id, null)
                    }
                    .padding(vertical = 8.dp, horizontal = 12.dp),
            ) {
                Box(Modifier.padding(top = 1.dp), contentAlignment = Alignment.Center) {
                    if (selectingMode) {
                        Checkbox(checked = selected, onCheckedChange = { onToggleSelect() }, modifier = Modifier.size(20.dp))
                    } else {
                        Box(
                            Modifier.size(19.dp)
                                .background(if (done) Pal.accent else Color.Transparent, CircleShape)
                                .border(if (t.priority == 3L) 2.5.dp else 2.dp, if (done) Pal.accent else Pal.priorityRing(t.priority, dark), CircleShape)
                                .clickable { toggleDone() },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (done) Icon(Icons.Filled.Check, null, Modifier.size(13.dp), tint = Color.White)
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        t.title,
                        fontSize = 14.5.sp,
                        lineHeight = 21.sp,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                    )
                    if (t.note.isNotBlank() || (subProgress != null && subProgress.second > 0)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 2.dp),
                        ) {
                            if (subProgress != null && subProgress.second > 0) {
                                Text(
                                    "子任务 ${subProgress.first}/${subProgress.second}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (t.note.isNotBlank()) {
                                Text(
                                    t.note.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(),
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.height(22.dp),
                ) {
                    // 项目胶囊：彩色圆点 + 项目名，点击直达项目详情
                    if (project != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(Pal.radiusCapsule))
                                .background(Pal.paint(Color(project.color.toInt()), dark).copy(alpha = if (dark) 0.22f else 0.13f))
                                .clickable { onOpenProject(project._id) }
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(Pal.paint(Color(project.color.toInt()), dark)))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                project.title,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = Pal.paint(Color(project.color.toInt()), dark),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!done && t.priority >= 2L) {
                        val pColor = Pal.priorityRing(t.priority, dark)
                        Box(
                            Modifier.clip(RoundedCornerShape(6.dp))
                                .background(pColor.copy(alpha = if (dark) 0.2f else 0.12f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                if (t.priority == 3L) "高" else "中",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = pColor,
                            )
                        }
                    }
                    if (dueLabel.isNotEmpty() && !done) {
                        Text(
                            dueLabel,
                            fontSize = 12.sp,
                            fontWeight = if (isOverdue || isToday) FontWeight.Medium else FontWeight.Normal,
                            color = when {
                                isOverdue -> Pal.danger
                                isToday -> Pal.accent
                                else -> MaterialTheme.colorScheme.outline
                            },
                        )
                    }
                    if (!selectingMode) {
                        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                            if (hovered || focused || menuOpen) {
                                DesktopTooltip("删除待办") {
                                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            "删除",
                                            modifier = Modifier.size(15.dp),
                                            tint = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; toggleDone() }
            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { menuOpen = false; onEdit(t._id, null) }
            DesktopMenuDivider()
            DesktopMenuItem("改期到今天 09:00", Icons.Filled.DateRange) { menuOpen = false; setDueDaysFromToday(0) }
            DesktopMenuItem("改期到明天 09:00", Icons.Filled.DateRange) { menuOpen = false; setDueDaysFromToday(1) }
            if (!done) {
                DesktopMenuItem("退回想法", IcIdea) {
                    menuOpen = false
                    val now = System.currentTimeMillis()
                    if (IdeaActions.returnTaskToIdea(db, t._id, now) != null) {
                        onReturnedToIdea()
                        DesktopApp.bump()
                    }
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("高优先级", color = Pal.priorityHigh) { menuOpen = false; setPriority(3L) }
            DesktopMenuItem("中优先级", color = Pal.priorityMid) { menuOpen = false; setPriority(2L) }
            DesktopMenuItem("无优先级") { menuOpen = false; setPriority(0L) }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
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
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Candy.ink(DomainKind.TASK, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

