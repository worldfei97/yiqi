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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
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
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Tasks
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

private data class SubDraft(
    val key: String = UUID.randomUUID().toString(),
    val title: String,
    val done: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksPane(
    dark: Boolean,
    listKey: String,
    version: Long,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchFocus: FocusRequester,
    onEdit: (Long, Long?) -> Unit,
) {
    val db = DesktopApp.db
    val dissolve = LocalDissolveController.current
    val all = remember(version) {
        db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
    }
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    val subCountsByTask = remember(version) {
        db.yiqi.subsQueries.selectAllSubs().executeAsList()
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
    }

    var selectingMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var collapsedGroups by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var showReschedule by remember { mutableStateOf(false) }
    var showBatchDatePicker by remember { mutableStateOf(false) }
    var deletingTask by remember { mutableStateOf<Tasks?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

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
        "nodate" -> "无日期"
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

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 920.dp).fillMaxSize().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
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
                Button(onClick = { onEdit(-1L, null) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建待办")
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
                        val visibleIds = groups.flatMap { it.second }.map { it._id }.toSet()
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
                            DropdownMenuItem(text = { Text("清除日期（移入想法）") }, onClick = {
                                showReschedule = false
                                val now = System.currentTimeMillis()
                                val count = selectedIds.size
                                selectedIds.forEach {
                                    db.yiqi.tasksQueries.setTaskDue(null, null, now, it)
                                    Reminds.replace(db, it, emptyList())
                                }
                                selectedIds = emptySet()
                                selectingMode = false
                                statusNotice = "已清除日期，${count} 条待办已移入「想法」"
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
                                    selectingMode = selectingMode,
                                    selected = task._id in selectedIds,
                                    onToggleSelect = {
                                        selectedIds = if (task._id in selectedIds) selectedIds - task._id else selectedIds + task._id
                                    },
                                    onDelete = { deletingTask = task },
                                    onClearedDue = { statusNotice = "已清除日期，已移入「想法」" },
                                    onEdit = onEdit,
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
                                listKey == "nodate" -> "没有未排期的待办"
                                listKey == "done" -> "还没有已完成的待办"
                                else -> "还没有待办"
                            }
                            EmptyMascotState(
                                text = emptyText,
                                mood = if (listKey == "today" && searchQuery.isBlank()) MascotMood.HAPPY else MascotMood.IDLE,
                            )
                        }
                    }
                }
                DesktopVerticalScrollbar(listState)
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
    selectingMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onDelete: () -> Unit,
    onClearedDue: () -> Unit = {},
    onEdit: (Long, Long?) -> Unit,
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
        val range = timeOf(d) + (t.end?.let { "–" + timeOf(it) } ?: "")
        "$dayPrefix $range"
    }

    fun toggleDone() {
        val now = System.currentTimeMillis()
        if (done) db.yiqi.tasksQueries.unmarkTask(now, t._id)
        else db.yiqi.tasksQueries.markCompleted(now, now, t._id)
        DesktopApp.bump()
    }

    fun setDueDaysFromToday(days: Int?) {
        val now = System.currentTimeMillis()
        val newDue = days?.let {
            local(now).date.plus(DatePeriod(days = it)).atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
        }
        db.yiqi.tasksQueries.setTaskDue(newDue, null, now, t._id)
        if (newDue != null) {
            if (Reminds.load(db, t._id).isEmpty()) Reminds.replace(db, t._id, listOf(0))
        } else {
            Reminds.replace(db, t._id, emptyList())
            onClearedDue()
        }
        DesktopApp.bump()
    }

    fun setPriority(p: Long) {
        val now = System.currentTimeMillis()
        db.yiqi.tasksQueries.updateOneOff(t.title, t.note, p, t.due, t.end, t.list_id, now, t._id)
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
                    if (t.series != null) {
                        Box(
                            Modifier.clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("重复", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; toggleDone() }
            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { menuOpen = false; onEdit(t._id, null) }
            DesktopMenuDivider()
            DesktopMenuItem("改期到今天 09:00", Icons.Filled.DateRange) { menuOpen = false; setDueDaysFromToday(0) }
            DesktopMenuItem("改期到明天 09:00", Icons.Filled.DateRange) { menuOpen = false; setDueDaysFromToday(1) }
            if (t.due != null) {
                DesktopMenuItem("清除日期（移入想法）", Icons.Filled.Close) { menuOpen = false; setDueDaysFromToday(null) }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorDialog(
    taskId: Long?,
    prefillDue: Long?,
    prefillTitle: String? = null,
    onSaved: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    val existing = remember(taskId) { taskId?.let { db.yiqi.tasksQueries.selectTaskById(it).executeAsOneOrNull() } }
    val initialSubs = remember(existing) {
        existing?.let {
            db.yiqi.subsQueries.selectForTask(it._id).executeAsList().map { s ->
                SubDraft(key = "sub-${s._id}", title = s.title, done = s.done != 0L)
            }
        } ?: emptyList()
    }
    val initialTitle = remember(existing, prefillTitle) { existing?.title ?: prefillTitle ?: "" }
    val initialNote = remember(existing) { existing?.note ?: "" }
    val initialDue = remember(existing, prefillDue) { existing?.due ?: prefillDue }
    val initialEnd = remember(existing) { existing?.end }
    val initialPriority = remember(existing) { existing?.priority ?: 0L }

    var title by remember(existing, prefillTitle) { mutableStateOf(initialTitle) }
    var note by remember(existing) { mutableStateOf(initialNote) }
    var subs by remember(existing) { mutableStateOf(initialSubs) }
    var newSubText by remember(existing) { mutableStateOf("") }
    var due by remember(existing) { mutableStateOf(initialDue) }
    var end by remember(existing) { mutableStateOf(initialEnd) }
    var priority by remember(existing) { mutableStateOf(initialPriority) }
    val listId = remember(existing) { existing?.list_id }
    var repeatFreq by remember { mutableIntStateOf(0) }
    var datePick by remember { mutableStateOf(false) }
    var timePick by remember { mutableStateOf(false) }
    var endPick by remember { mutableStateOf(false) }
    var showPriority by remember { mutableStateOf(false) }
    var showRepeat by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    val dialogScroll = rememberScrollState()
    val existingReminders = remember(existing) {
        existing?.let { Reminds.load(db, it._id) }.orEmpty()
    }

    val hasChanges = title != initialTitle ||
        note != initialNote ||
        due != initialDue ||
        end != initialEnd ||
        priority != initialPriority ||
        repeatFreq != 0 ||
        newSubText.isNotBlank() ||
        subs.map { it.title to it.done } != initialSubs.map { it.title to it.done }

    LaunchedEffect(Unit) {
        delay(50)
        runCatching { titleFocus.requestFocus() }
    }

    val nowLocal = remember { local(System.currentTimeMillis()) }
    val todayDate = nowLocal.date
    val tomorrowDate = remember(todayDate) { todayDate.plus(DatePeriod(days = 1)) }
    val weekendDate = remember(todayDate) {
        when (todayDate.dayOfWeek) {
            DayOfWeek.SATURDAY -> todayDate.plus(DatePeriod(days = 1))
            DayOfWeek.SUNDAY -> todayDate.plus(DatePeriod(days = 6))
            else -> todayDate.plus(DatePeriod(days = DayOfWeek.SATURDAY.ordinal - todayDate.dayOfWeek.ordinal))
        }
    }

    fun applyQuickDate(target: LocalDate, isTodayChip: Boolean) {
        val prevTime = due?.let { local(it) }
        val hour: Int
        val minute: Int
        if (prevTime != null) {
            hour = prevTime.hour
            minute = prevTime.minute
        } else if (isTodayChip) {
            val nowNow = local(System.currentTimeMillis())
            if (nowNow.hour < 22) {
                hour = nowNow.hour + 1
                minute = 0
            } else {
                hour = 23
                minute = 30
            }
        } else {
            hour = 9
            minute = 0
        }
        val newDue = target.atTime(hour, minute).toInstant(desktopZone).toEpochMilliseconds()
        due = newDue
        if (end != null && end!! <= newDue) end = null
    }

    fun appendNewSub() {
        val clean = newSubText.trim()
        if (clean.isNotEmpty()) {
            subs = subs + SubDraft(title = clean, done = false)
            newSubText = ""
        }
    }

    val doSave = {
        if (title.isNotBlank()) {
            val finalSubs = buildList {
                addAll(subs.filter { it.title.isNotBlank() })
                val pending = newSubText.trim()
                if (pending.isNotEmpty()) add(SubDraft(title = pending, done = false))
            }
            val effectiveReminders = if (due != null) {
                if (existingReminders.isNotEmpty()) existingReminders else listOf(0)
            } else {
                emptyList()
            }
            saveTask(existing, title.trim(), note.trimEnd(), priority, due, end, listId, effectiveReminders, repeatFreq, finalSubs)
            onSaved?.invoke()
            DesktopApp.bump()
            onClose()
        }
    }

    val requestClose = {
        if (hasChanges) confirmExit = true else onClose()
    }

    Dialog(
        onDismissRequest = requestClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when {
                        ev.isCtrlPressed && ev.key == Key.Enter -> {
                            doSave()
                            true
                        }
                        ev.isCtrlPressed && ev.key == Key.S -> {
                            doSave()
                            true
                        }
                        ev.key == Key.Escape -> {
                            requestClose()
                            true
                        }
                        else -> false
                    }
                } else false
            },
        ) {
            Column(Modifier.width(520.dp).heightIn(max = 760.dp).padding(22.dp)) {
                Text(if (existing == null) "新建待办" else "编辑待办", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))

                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().verticalScroll(dialogScroll).padding(end = 10.dp)) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
                            placeholder = { Text("待办内容（Enter 换行，Ctrl+Enter 保存）") },
                            minLines = 1,
                            maxLines = 4,
                        )
                        val firstLine = remember(title) { title.substringBefore('\n') }
                        val restLines = remember(title) {
                            val nl = title.indexOf('\n')
                            if (nl >= 0) title.substring(nl) else ""
                        }
                        val parsed = remember(firstLine, existing) {
                            if (existing == null && firstLine.isNotBlank()) QuickAdd.parse(firstLine, System.currentTimeMillis(), desktopZone) else null
                        }
                        if (parsed != null && (parsed.due > 0L || parsed.priority > 0) && parsed.title.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 8.dp).fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                    .clickable {
                                        title = parsed.title + restLines
                                        if (parsed.due > 0L) due = parsed.due
                                        if (parsed.end > 0L) end = parsed.end else if (parsed.due > 0L) end = null
                                        if (parsed.priority > 0) priority = parsed.priority.toLong()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("识别：${parsed.summary}（点击应用）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }

                        // 备注输入（tasks.note）
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("备注（可选，支持多行说明）") },
                            minLines = 2,
                            maxLines = 5,
                        )

                        // 子任务管理（subs）
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("子任务", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline)
                            if (subs.isNotEmpty()) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "${subs.count { it.done }}/${subs.size}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                            subs.forEachIndexed { idx, sub ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                                ) {
                                    Checkbox(
                                        checked = sub.done,
                                        onCheckedChange = { checked ->
                                            subs = subs.toMutableList().also { it[idx] = sub.copy(done = checked) }
                                        },
                                        modifier = Modifier.size(30.dp),
                                    )
                                    Text(
                                        sub.title,
                                        fontSize = 13.5.sp,
                                        textDecoration = if (sub.done) TextDecoration.LineThrough else null,
                                        color = if (sub.done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f).clickable {
                                            subs = subs.toMutableList().also { it[idx] = sub.copy(done = !sub.done) }
                                        },
                                    )
                                    IconButton(
                                        onClick = { subs = subs.filterNot { it.key == sub.key } },
                                        modifier = Modifier.size(26.dp),
                                    ) {
                                        Icon(Icons.Filled.Close, "删除子任务", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = newSubText,
                                    onValueChange = { newSubText = it },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    placeholder = { Text("添加子任务（回车新增）", fontSize = 13.sp) },
                                    modifier = Modifier.weight(1f).onPreviewKeyEvent { ev ->
                                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter && !ev.isCtrlPressed && !ev.isShiftPressed && !ev.isAltPressed) {
                                            appendNewSub()
                                            true
                                        } else false
                                    },
                                )
                                Spacer(Modifier.width(6.dp))
                                TextButton(enabled = newSubText.isNotBlank(), onClick = { appendNewSub() }) { Text("添加") }
                            }
                        }

                        // 快捷日期胶囊
                        val selectedDate = due?.let { local(it).date }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            QuickDateChip(
                                label = "今天",
                                selected = selectedDate == todayDate,
                                onClick = { applyQuickDate(todayDate, isTodayChip = true) },
                            )
                            QuickDateChip(
                                label = "明天",
                                selected = selectedDate == tomorrowDate,
                                onClick = { applyQuickDate(tomorrowDate, isTodayChip = false) },
                            )
                            QuickDateChip(
                                label = "本周末",
                                selected = selectedDate == weekendDate,
                                onClick = { applyQuickDate(weekendDate, isTodayChip = false) },
                            )
                            if (due != null) {
                                Spacer(Modifier.weight(1f))
                                QuickDateChip(
                                    label = "清除日期",
                                    selected = false,
                                    onClick = { due = null; end = null },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        EditorRow("日期", due?.let { dateHead(it) } ?: "未设置") { datePick = true }
                        if (due != null) {
                            EditorRow("开始时间", timeOf(due!!)) { timePick = true }
                            EditorRow("结束时间", end?.let { timeOf(it) } ?: "（可选）") { endPick = true }
                        }
                        val dueSnap = due
                        if (dueSnap != null) {
                            val d = local(dueSnap)
                            val dateStr = "${d.month.number}月${d.day}日 ${timeOf(dueSnap)}"
                            val nonZero = existingReminders.filter { it > 0 }
                            val remindText = if (nonZero.isEmpty()) {
                                "将于 $dateStr 准时提醒"
                            } else {
                                "将于 $dateStr 提醒（${Reminds.label(existingReminders)}）"
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(top = 4.dp, bottom = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Notifications,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    remindText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(top = 4.dp, bottom = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    "未设置日期时间，保存后不会提醒",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                        EditorRow("优先级", when (priority) { 2L -> "中"; 3L -> "高"; else -> "无" }) { showPriority = true }
                        if (existing?.series == null) {
                            EditorRow("重复", listOf("无", "每天", "每周", "每月")[repeatFreq]) { showRepeat = true }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text("重复实例", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = {
                                    val now = System.currentTimeMillis()
                                    val sid = existing.series!!
                                    db.yiqi.tasksQueries.softDeleteFutureInstances(now, now, sid)
                                    db.yiqi.seriesQueries.tombstoneSeries(now, now, sid)
                                    DesktopApp.bump()
                                    onClose()
                                }) { Text("停止重复", color = Pal.danger) }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(dialogScroll)
                }

                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (existing != null) {
                        TextButton(onClick = {
                            val now = System.currentTimeMillis()
                            db.yiqi.tasksQueries.softDeleteTask(now, now, existing._id)
                            DesktopApp.bump()
                            onClose()
                        }) {
                            Icon(Icons.Filled.Delete, null, tint = Pal.danger, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("删除", color = Pal.danger, maxLines = 1, softWrap = false)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = requestClose) { Text("取消", maxLines = 1, softWrap = false) }
                    Button(enabled = title.isNotBlank(), onClick = doSave) { Text("保存", maxLines = 1, softWrap = false) }
                }
            }
        }
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("有未保存的修改") },
            text = { Text("是否保存当前待办的改动？") },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = { confirmExit = false; doSave() }) { Text("保存") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { confirmExit = false }) { Text("继续编辑") }
                    TextButton(onClick = { confirmExit = false; onClose() }) { Text("放弃", color = Pal.danger) }
                }
            },
        )
    }

    if (datePick) {
        val state = rememberDatePickerState(initialSelectedDateMillis = due)
        DatePickerDialog(
            onDismissRequest = { datePick = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        val oldTime = due?.let { local(it) }
                        due = d.atTime(oldTime?.hour ?: 9, oldTime?.minute ?: 0).toInstant(desktopZone).toEpochMilliseconds()
                    }
                    datePick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { datePick = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
    if (timePick) {
        val base = due?.let { local(it) }
        val state = rememberTimePickerState(initialHour = base?.hour ?: 9, initialMinute = base?.minute ?: 0, is24Hour = true)
        var useDial by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { timePick = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("开始时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = { if (useDial) TimePicker(state) else TimeInput(state) },
            confirmButton = {
                TextButton(onClick = {
                    val d = due?.let { local(it).date } ?: local(System.currentTimeMillis()).date
                    due = d.atTime(LocalTime(state.hour, state.minute)).toInstant(desktopZone).toEpochMilliseconds()
                    timePick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { timePick = false }) { Text("取消") } },
        )
    }
    if (endPick) {
        val base = end?.let { local(it) } ?: due?.let { local(it) }
        val state = rememberTimePickerState(initialHour = base?.hour ?: 10, initialMinute = base?.minute ?: 0, is24Hour = true)
        var useDial by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { endPick = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("结束时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = { if (useDial) TimePicker(state) else TimeInput(state) },
            confirmButton = {
                TextButton(onClick = {
                    val day = due?.let { local(it).date } ?: local(System.currentTimeMillis()).date
                    val picked = day.atTime(LocalTime(state.hour, state.minute)).toInstant(desktopZone).toEpochMilliseconds()
                    if (picked > (due ?: 0L)) end = picked
                    endPick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { end = null; endPick = false }) { Text("清除") } },
        )
    }
    if (showPriority) {
        AlertDialog(
            onDismissRequest = { showPriority = false },
            title = { Text("优先级") },
            text = {
                Column {
                    listOf(0L to "无", 2L to "中", 3L to "高").forEach { (v, name) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { priority = v; showPriority = false }) {
                            RadioButton(v == priority, onClick = { priority = v; showPriority = false })
                            Box(Modifier.size(10.dp).background(Pal.priority(v), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(name)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }
    if (showRepeat) {
        AlertDialog(
            onDismissRequest = { showRepeat = false },
            title = { Text("重复") },
            text = {
                Column {
                    listOf(0 to "无", 1 to "每天", 2 to "每周", 3 to "每月").forEach { (v, name) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { repeatFreq = v; showRepeat = false }) {
                            RadioButton(repeatFreq == v, onClick = { repeatFreq = v; showRepeat = false }); Text(name)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }
}

private fun saveTask(
    existing: Tasks?,
    title: String,
    note: String,
    priority: Long,
    due: Long?,
    end: Long?,
    listId: Long?,
    reminders: List<Int>,
    repeatFreq: Int,
    subs: List<SubDraft>,
) {
    val db = DesktopApp.db
    val now = System.currentTimeMillis()
    fun replaceSubs(taskId: Long) {
        db.yiqi.subsQueries.deleteForTask(taskId)
        subs.forEachIndexed { idx, s ->
            db.yiqi.subsQueries.insertSub(taskId, s.title.trim(), if (s.done) 1L else 0L, idx.toLong())
        }
    }
    when {
        existing != null && (existing.series != null || repeatFreq == 0) -> {
            db.yiqi.transaction {
                db.yiqi.tasksQueries.updateOneOff(title, note, priority, due, end, listId, now, existing._id)
                if (existing.series == null) Reminds.replace(db, existing._id, reminders)
                replaceSubs(existing._id)
            }
        }
        existing != null && repeatFreq > 0 -> {
            val start = due ?: local(now).date.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
            Recurrence.convertOneOffToSeries(
                db = db,
                existingTaskId = existing._id,
                title = title,
                note = note,
                priority = priority,
                start = start,
                frequency = repeatFreq,
                zone = desktopZone.id,
                listId = listId,
                reminders = reminders,
                subs = subs.map { it.title to it.done },
                nowMillis = now,
            )
        }
        existing == null && repeatFreq == 0 -> {
            val uuid = UUID.randomUUID().toString()
            db.yiqi.transaction {
                db.yiqi.tasksQueries.insertOneOff(title, note, priority, 0, now, due, end, listId, uuid, now)
                val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
                if (reminders.isNotEmpty()) Reminds.replace(db, id, reminders)
                replaceSubs(id)
            }
        }
        else -> {
            val start = due ?: local(now).date.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
            Recurrence.createSeriesWithSubs(
                db = db,
                title = title,
                note = note,
                priority = priority,
                start = start,
                frequency = repeatFreq,
                zone = desktopZone.id,
                listId = listId,
                reminders = reminders,
                subs = subs.map { it.title to it.done },
                nowMillis = now,
            )
        }
    }
}

@Composable
private fun QuickDateChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(
                when {
                    selected -> MaterialTheme.colorScheme.primaryContainer
                    hovered -> MaterialTheme.colorScheme.surfaceContainerHigh
                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                }
            )
            .border(
                width = if (focused || selected) 1.2.dp else 1.dp,
                color = when {
                    focused -> MaterialTheme.colorScheme.primary
                    selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                },
                shape = RoundedCornerShape(9.dp),
            )
            .hoverable(interaction)
            .focusable(interactionSource = interaction)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && !ev.isCtrlPressed && (ev.key == Key.Enter || ev.key == Key.Spacebar)) {
                    onClick()
                    true
                } else false
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EditorRow(label: String, value: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(
                when {
                    focused -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    hovered -> MaterialTheme.colorScheme.surfaceContainerLow
                    else -> Color.Transparent
                }
            )
            .then(
                if (focused) Modifier.border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(9.dp))
                else Modifier
            )
            .hoverable(interaction)
            .focusable(interactionSource = interaction)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && !ev.isCtrlPressed && (ev.key == Key.Enter || ev.key == Key.Spacebar)) {
                    onClick()
                    true
                } else false
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 8.dp),
    ) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.weight(1f))
        Text(value, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}
