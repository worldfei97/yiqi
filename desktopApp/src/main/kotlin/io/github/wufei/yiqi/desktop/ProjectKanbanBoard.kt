@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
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
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 看板落位目标：目标执行状态 + 目标插槽下标（插入到该下标之前）。 */
data class KanbanDropTarget(
    val targetStatus: Long,
    val insertIndex: Int,
)

/**
 * 基于 root 坐标边界解析看板拖拽落点：目标栏必须包含指针，插槽按指针 y 轴相对卡片中心计算。
 * 纯函数，无 Compose 运行时依赖，便于单测验证跨栏与同栏重排。
 */
fun resolveKanbanDropTarget(
    columnBoundsInRoot: Map<Long, Rect>,
    pointerInRoot: Offset,
    cardSlotsByColumn: Map<Long, List<Pair<Long, Rect>>>,
    draggedTaskId: Long,
    orderedTaskIdsByColumn: Map<Long, List<Long>> = emptyMap(),
): KanbanDropTarget? {
    val column = columnBoundsInRoot.entries.firstOrNull { it.value.contains(pointerInRoot) } ?: return null
    val slots = cardSlotsByColumn[column.key].orEmpty()
        .filter { it.first != draggedTaskId }
        .sortedBy { it.second.top }
    val fullOrdered = orderedTaskIdsByColumn[column.key]?.filter { it != draggedTaskId }
    var insertIndex = fullOrdered?.size ?: slots.size
    var matchedVisible = false
    for ((idx, slot) in slots.withIndex()) {
        if (pointerInRoot.y < slot.second.center.y) {
            insertIndex = if (fullOrdered != null) {
                fullOrdered.indexOf(slot.first).takeIf { it >= 0 } ?: idx
            } else {
                idx
            }
            matchedVisible = true
            break
        }
    }
    if (!matchedVisible && fullOrdered != null && slots.isNotEmpty()) {
        val lastVisibleId = slots.last().first
        val lastIdx = fullOrdered.indexOf(lastVisibleId)
        insertIndex = if (lastIdx >= 0) (lastIdx + 1).coerceAtMost(fullOrdered.size) else fullOrdered.size
    }
    return KanbanDropTarget(targetStatus = column.key, insertIndex = insertIndex)
}

/**
 * 计算目标栏内任务顺序：移除被拖拽任务后按 [insertIndex] 插入（null 表示追加到末尾）。
 * 跨栏时被拖拽任务不在列表中也会被插入到目标插槽。
 */
fun computeKanbanColumnOrder(
    tasksInColumn: List<ProjectMath.MainTaskSummary>,
    draggedTaskId: Long,
    insertIndex: Int?,
): List<Long> {
    val ordered = tasksInColumn.map { it.task._id }.filter { it != draggedTaskId }.toMutableList()
    val idx = (insertIndex ?: ordered.size).coerceIn(0, ordered.size)
    ordered.add(idx, draggedTaskId)
    return ordered
}

internal object KanbanStatus {
    const val TODO = ProjectMath.TaskExecStatus.TODO
    const val IN_PROGRESS = ProjectMath.TaskExecStatus.IN_PROGRESS
    const val WAITING = ProjectMath.TaskExecStatus.WAITING
    const val DONE = ProjectMath.TaskExecStatus.DONE

    val ALL = listOf(TODO, IN_PROGRESS, WAITING, DONE)
    val NAMES = mapOf(TODO to "待处理", IN_PROGRESS to "进行中", WAITING to "等待反馈", DONE to "已完成")
    fun label(status: Long): String = NAMES[status] ?: "待处理"
}

internal fun followUpDateText(millis: Long?): String {
    if (millis == null) return ""
    val d = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault()).date
    return "${d.year}-${d.monthNumber.toString().padStart(2, '0')}-${d.dayOfMonth.toString().padStart(2, '0')}"
}

internal fun followUpMillisAt(date: LocalDate): Long =
    date.atTime(9, 0).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

/** 拖拽幽灵浮层在看板局部坐标中的偏移：pointerInRoot - boardOriginInRoot，严禁混用 root 坐标。 */
fun kanbanGhostLocalOffset(
    pointerInRoot: Offset,
    boardOriginInRoot: Offset,
    offsetX: Float = 12f,
    offsetY: Float = 10f,
): Offset = Offset(
    pointerInRoot.x - boardOriginInRoot.x + offsetX,
    pointerInRoot.y - boardOriginInRoot.y + offsetY,
)

/**
 * 项目内「状态看板」视图（Phase 5.2）：
 * - 四栏：待处理 / 进行中 / 等待反馈 / 已完成；顶部优先级筛选胶囊；
 * - 支持跨栏拖拽切状态 + 栏内重排（局部坐标幽灵浮层严格贴合指针）；
 * - 未完成栏支持行内快捷新建；<820dp 自动切换单栏状态页签。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectKanbanBoard(
    dark: Boolean,
    projectId: Long,
    projectSummary: DesktopProjectSummary,
    onEditTask: (Long) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onSetFollowUpDate: (Tasks, Long?) -> Unit,
    onRescheduleDate: (Tasks, LocalDate) -> Unit,
    onMoveTask: (Long, Long, List<Long>) -> Boolean,
    onMoveInColumn: (Tasks, Boolean) -> Unit,
    onCreateTask: (Long, String) -> Unit,
    onDeleteTask: (Tasks) -> Unit,
    onModalStateChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var priorityFilter by remember(projectId) { mutableStateOf<Long?>(null) }
    var selectedMobileColumn by remember(projectId) { mutableStateOf(KanbanStatus.TODO) }
    val columnBounds = remember(projectId) { mutableStateMapOf<Long, Rect>() }
    val cardSlots = remember(projectId) { mutableStateMapOf<Pair<Long, Long>, Rect>() }
    var boardOriginInRoot by remember(projectId) { mutableStateOf(Offset.Zero) }
    var dragTaskId by remember(projectId) { mutableStateOf<Long?>(null) }
    var dragTaskTitle by remember(projectId) { mutableStateOf("") }
    var dragPointerInRoot by remember(projectId) { mutableStateOf<Offset?>(null) }
    var dragTarget by remember(projectId) { mutableStateOf<KanbanDropTarget?>(null) }
    var dropFeedback by remember(projectId) { mutableStateOf("") }

    var followUpTask by remember { mutableStateOf<Tasks?>(null) }
    var pickCustomDateFor by remember { mutableStateOf<Tasks?>(null) }
    var reschedulePickFor by remember { mutableStateOf<Tasks?>(null) }
    val boardModal = followUpTask != null || pickCustomDateFor != null || reschedulePickFor != null
    LaunchedEffect(boardModal) { onModalStateChange(boardModal) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    val nowMs = remember(projectSummary) { System.currentTimeMillis() }
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }

    fun visibleTasks(status: Long): List<ProjectMath.MainTaskSummary> {
        val base = projectSummary.tasksInExecStatus(status)
        val filter = priorityFilter ?: return base
        return base.filter { Pal.normalizePriority(it.task.priority) == filter }
    }

    fun allColumnSlots(): Map<Long, List<Pair<Long, Rect>>> =
        KanbanStatus.ALL.associateWith { status ->
            visibleTasks(status).mapNotNull { ms ->
                cardSlots[status to ms.task._id]?.let { ms.task._id to it }
            }
        }

    fun allColumnOrderedIds(): Map<Long, List<Long>> =
        KanbanStatus.ALL.associateWith { status ->
            visibleTasks(status).map { it.task._id }
        }

    fun startDrag(task: Tasks, pointerInRoot: Offset) {
        dragTaskId = task._id
        dragTaskTitle = task.title
        dragPointerInRoot = pointerInRoot
        dragTarget = resolveKanbanDropTarget(columnBounds, pointerInRoot, allColumnSlots(), task._id, allColumnOrderedIds())
    }

    fun moveDrag(pointerInRoot: Offset) {
        val id = dragTaskId ?: return
        dragPointerInRoot = pointerInRoot
        dragTarget = resolveKanbanDropTarget(columnBounds, pointerInRoot, allColumnSlots(), id, allColumnOrderedIds())
    }

    fun endDrag() {
        val id = dragTaskId
        val target = dragTarget
        dragTaskId = null
        dragTaskTitle = ""
        dragPointerInRoot = null
        dragTarget = null
        if (id == null || target == null) return
        val existing = projectSummary.allTasks.firstOrNull { it.task._id == id } ?: return
        val currentStatus = ProjectMath.TaskExecStatus.normalize(existing.task.exec_status, existing.task.done)
        val visible = visibleTasks(target.targetStatus)
        val orderedVisible = computeKanbanColumnOrder(visible, id, target.insertIndex)
        val hidden = projectSummary.tasksInExecStatus(target.targetStatus)
            .map { it.task._id }
            .filter { it !in orderedVisible }
        val orderedColumnIds = orderedVisible + hidden
        val sameOrder = currentStatus == target.targetStatus &&
            projectSummary.tasksInExecStatus(target.targetStatus)
                .sortedWith(compareBy<ProjectMath.MainTaskSummary> { it.task.sort }.thenBy { it.task._id })
                .map { it.task._id } == orderedColumnIds
        if (sameOrder) return
        val ok = onMoveTask(id, target.targetStatus, orderedColumnIds)
        if (ok) {
            dropFeedback = "已移动到「${KanbanStatus.label(target.targetStatus)}」"
        }
    }

    fun cancelDrag() {
        dragTaskId = null
        dragTaskTitle = ""
        dragPointerInRoot = null
        dragTarget = null
    }

    fun moveTaskToStatus(task: Tasks, targetStatus: Long) {
        val currentStatus = ProjectMath.TaskExecStatus.normalize(task.exec_status, task.done)
        if (currentStatus == targetStatus) return
        val orderedColumnIds = computeKanbanColumnOrder(
            projectSummary.tasksInExecStatus(targetStatus),
            task._id,
            null,
        )
        val ok = onMoveTask(task._id, targetStatus, orderedColumnIds)
        if (ok) {
            dropFeedback = "已移动到「${KanbanStatus.label(targetStatus)}」"
        }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(DesignTokens.panel),
        color = Pal.cardColor(dark),
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 820.dp
            val compactBoard = ProjectBoardLayoutPolicy.hideFilterRow(maxHeight.value)
            Box(Modifier.fillMaxSize().onGloballyPositioned { boardOriginInRoot = it.positionInRoot() }) {
                Column(Modifier.fillMaxSize()) {
                    // 顶部优先级筛选胶囊（极低高度时隐藏，优先保证任务卡可见）
                    LaunchedEffect(wide, selectedMobileColumn, projectId) {
                        columnBounds.clear()
                        cardSlots.clear()
                    }
                    if (!compactBoard || priorityFilter != null) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        Text("筛选", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.width(6.dp))
                        listOf<Pair<Long?, String>>(
                            null to "全部",
                            3L to "高",
                            2L to "中",
                            0L to "低",
                        ).forEach { (value, label) ->
                            val selected = priorityFilter == value
                            val accent = value?.let { Pal.priorityColor(it, dark) } ?: MaterialTheme.colorScheme.primary
                            Box(
                                Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                    .background(
                                        if (selected) accent.copy(alpha = if (dark) 0.26f else 0.14f)
                                        else MaterialTheme.colorScheme.surfaceContainerLow,
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) accent.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(Pal.radiusCapsule),
                                    )
                                    .clickable { priorityFilter = value }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        if (dropFeedback.isNotBlank()) {
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { dropFeedback = "" },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            ) { Text(dropFeedback, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                        }
                    }
                    if (!wide) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            KanbanStatus.ALL.forEach { status ->
                                val selected = selectedMobileColumn == status
                                val count = projectSummary.tasksInExecStatus(status).size
                                Box(
                                    Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                        .background(
                                            if (selected) Candy.soft(DomainKind.TASK, dark)
                                            else MaterialTheme.colorScheme.surfaceContainerLow,
                                        )
                                        .border(
                                            1.dp,
                                            if (selected) Candy.main(DomainKind.TASK).copy(alpha = 0.55f)
                                            else MaterialTheme.colorScheme.outlineVariant,
                                            RoundedCornerShape(Pal.radiusCapsule),
                                        )
                                        .clickable { selectedMobileColumn = status }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        "${KanbanStatus.label(status)} ($count)",
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) Candy.ink(DomainKind.TASK, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    } else {
                        Spacer(Modifier.height(2.dp))
                    }
                    if (wide) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            KanbanStatus.ALL.forEach { status ->
                                KanbanColumn(
                                    dark = dark,
                                    projectId = projectId,
                                    status = status,
                                    tasks = visibleTasks(status),
                                    allCount = projectSummary.tasksInExecStatus(status).size,
                                    todayDate = todayDate,
                                    dragTaskId = dragTaskId,
                                    insertIndex = if (dragTaskId != null && dragTarget?.targetStatus == status) dragTarget?.insertIndex else null,
                                    highlighted = dragTaskId != null && dragTarget?.targetStatus == status,
                                    onCreateTask = onCreateTask,
                                    onEditTask = onEditTask,
                                    onToggleDone = onToggleDone,
                                    onSetFollowUpDate = onSetFollowUpDate,
                                    onOpenFollowUpDialog = { followUpTask = it },
                                    onOpenRescheduleDialog = { reschedulePickFor = it },
                                    onMoveToStatus = ::moveTaskToStatus,
                                    onMoveUp = { onMoveInColumn(it, true) },
                                    onMoveDown = { onMoveInColumn(it, false) },
                                    onDeleteTask = onDeleteTask,
                                    onColumnBounds = { columnBounds[status] = it },
                                    onCardBounds = { taskId, rect -> cardSlots[status to taskId] = rect },
                                    onCardDisposed = { taskId -> cardSlots.remove(status to taskId) },
                                    onDragStart = ::startDrag,
                                    onDragMove = ::moveDrag,
                                    onDragEnd = ::endDrag,
                                    onDragCancel = ::cancelDrag,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                            }
                        }
                    } else {
                        val status = selectedMobileColumn
                        KanbanColumn(
                            dark = dark,
                            projectId = projectId,
                            status = status,
                            tasks = visibleTasks(status),
                            allCount = projectSummary.tasksInExecStatus(status).size,
                            todayDate = todayDate,
                            dragTaskId = dragTaskId,
                            insertIndex = if (dragTaskId != null && dragTarget?.targetStatus == status) dragTarget?.insertIndex else null,
                            highlighted = dragTaskId != null && dragTarget?.targetStatus == status,
                            onCreateTask = onCreateTask,
                            onEditTask = onEditTask,
                            onToggleDone = onToggleDone,
                            onSetFollowUpDate = onSetFollowUpDate,
                            onOpenFollowUpDialog = { followUpTask = it },
                            onOpenRescheduleDialog = { reschedulePickFor = it },
                            onMoveToStatus = ::moveTaskToStatus,
                            onMoveUp = { onMoveInColumn(it, true) },
                            onMoveDown = { onMoveInColumn(it, false) },
                            onDeleteTask = onDeleteTask,
                            onColumnBounds = { columnBounds[status] = it },
                            onCardBounds = { taskId, rect -> cardSlots[status to taskId] = rect },
                            onCardDisposed = { taskId -> cardSlots.remove(status to taskId) },
                            onDragStart = ::startDrag,
                            onDragMove = ::moveDrag,
                            onDragEnd = ::endDrag,
                            onDragCancel = ::cancelDrag,
                            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                // 拖拽幽灵浮层：严格使用看板局部坐标（pointerInRoot - boardOriginInRoot）
                val pointer = dragPointerInRoot
                val dragId = dragTaskId
                if (pointer != null && dragId != null) {
                    val local = kanbanGhostLocalOffset(pointer, boardOriginInRoot)
                    Surface(
                        modifier = Modifier.offset {
                            IntOffset(local.x.roundToInt(), local.y.roundToInt())
                        }.widthIn(max = 240.dp),
                        shape = RoundedCornerShape(DesignTokens.card),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                        shadowElevation = 6.dp,
                    ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text(
                                dragTaskTitle,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                dragTarget?.let { "放入「${KanbanStatus.label(it.targetStatus)}」" } ?: "拖到状态栏",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    followUpTask?.let { task ->
        FollowUpDateDialog(
            task = task,
            dark = dark,
            onDismiss = { followUpTask = null },
            onPickQuick = { date ->
                onSetFollowUpDate(task, followUpMillisAt(date))
                followUpTask = null
            },
            onClear = {
                onSetFollowUpDate(task, null)
                followUpTask = null
            },
            onCustom = {
                followUpTask = null
                pickCustomDateFor = task
            },
        )
    }
    pickCustomDateFor?.let { task ->
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { pickCustomDateFor = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        onSetFollowUpDate(task, followUpMillisAt(d))
                    }
                    pickCustomDateFor = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { pickCustomDateFor = null }) { Text("取消") } },
        ) { DatePicker(state) }
    }
    reschedulePickFor?.let { task ->
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { reschedulePickFor = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        onRescheduleDate(task, d)
                    }
                    reschedulePickFor = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { reschedulePickFor = null }) { Text("取消") } },
        ) { DatePicker(state) }
    }
}

@Composable
private fun FollowUpDateDialog(
    task: Tasks,
    dark: Boolean,
    onDismiss: () -> Unit,
    onPickQuick: (LocalDate) -> Unit,
    onClear: () -> Unit,
    onCustom: () -> Unit,
) {
    val today = remember { local(System.currentTimeMillis()).date }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置跟进日期") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("仅设置等待反馈的跟进日期，不会修改原排期、截止时间或提醒。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    listOf(
                        "明天" to today.plus(DatePeriod(days = 1)),
                        "3天后" to today.plus(DatePeriod(days = 3)),
                        "下周" to today.plus(DatePeriod(days = 7)),
                    ).forEach { (label, date) ->
                        TextButton(onClick = { onPickQuick(date) }) { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = onCustom) { Text("自定义日期…", fontSize = 12.sp) }
                    if (task.follow_up_date != null) {
                        TextButton(onClick = onClear) { Text("清除跟进日期", fontSize = 12.sp, color = Pal.dangerColor(dark)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun KanbanColumn(
    dark: Boolean,
    projectId: Long,
    status: Long,
    tasks: List<ProjectMath.MainTaskSummary>,
    allCount: Int,
    todayDate: LocalDate,
    dragTaskId: Long?,
    insertIndex: Int? = null,
    highlighted: Boolean,
    onCreateTask: (Long, String) -> Unit,
    onEditTask: (Long) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onSetFollowUpDate: (Tasks, Long?) -> Unit,
    onOpenFollowUpDialog: (Tasks) -> Unit,
    onOpenRescheduleDialog: (Tasks) -> Unit,
    onMoveToStatus: (Tasks, Long) -> Unit,
    onMoveUp: (Tasks) -> Unit,
    onMoveDown: (Tasks) -> Unit,
    onDeleteTask: (Tasks) -> Unit,
    onColumnBounds: (Rect) -> Unit,
    onCardBounds: (Long, Rect) -> Unit,
    onCardDisposed: (Long) -> Unit = {},
    onDragStart: (Tasks, Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = when (status) {
        KanbanStatus.DONE -> Pal.successColor(dark)
        KanbanStatus.WAITING -> Pal.priorityColor(2L, dark)
        KanbanStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val headerBg = accent.copy(alpha = if (dark) 0.18f else 0.10f)
    val listState = rememberLazyListState()
    var quickText by remember(projectId, status) { mutableStateOf(TextFieldValue("")) }
    val quickThrottle = remember(projectId, status) { SubmitThrottle() }

    Surface(
        modifier = modifier.onGloballyPositioned { onColumnBounds(it.boundsInRoot()) },
        shape = RoundedCornerShape(DesignTokens.panel),
        color = if (highlighted) accent.copy(alpha = if (dark) 0.12f else 0.06f) else MaterialTheme.colorScheme.surface,
        border = if (highlighted) BorderStroke(2.dp, accent) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().background(headerBg).padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(7.dp))
                Text(
                    KanbanStatus.label(status),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                        .background(accent.copy(alpha = if (dark) 0.26f else 0.14f))
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                ) {
                    Text(
                        if (tasks.size != allCount) "${tasks.size}/$allCount" else "$allCount",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = accent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (status != KanbanStatus.DONE) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(Pal.radiusCapsule))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(Pal.radiusCapsule))
                        .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(14.dp), tint = accent)
                    Spacer(Modifier.width(5.dp))
                    BasicTextField(
                        value = quickText,
                        onValueChange = { quickText = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier.weight(1f).height(26.dp).onPreviewKeyEvent { ev ->
                            if (ev.shouldCommitOnEnter(quickText.composition)) {
                                val clean = quickText.text.trim()
                                if (clean.isNotEmpty() && quickThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                    onCreateTask(status, clean)
                                    quickText = TextFieldValue("")
                                }
                                true
                            } else false
                        }.trackTextFocus(),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (quickText.text.isEmpty()) {
                                    Text("在「${KanbanStatus.label(status)}」快捷新建", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                inner()
                            }
                        },
                    )
                    IconButton(
                        onClick = {
                            val clean = quickText.text.trim()
                            if (clean.isNotEmpty() && quickThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                onCreateTask(status, clean)
                                quickText = TextFieldValue("")
                            }
                        },
                        modifier = Modifier.size(24.dp),
                    ) { Icon(Icons.Filled.Check, "在${KanbanStatus.label(status)}新建", Modifier.size(13.dp), tint = accent) }
                }
            }
            if (tasks.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
                    Text("暂无任务", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(tasks.size, key = { "kb-${status}-${tasks[it].task._id}" }) { idx ->
                            val ms = tasks[idx]
                            val t = ms.task
                            DisposableEffect(status, t._id) {
                                onDispose { onCardDisposed(t._id) }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (highlighted && insertIndex == idx) {
                                    Box(Modifier.fillMaxWidth().height(2.5.dp).background(accent, RoundedCornerShape(1.5.dp)))
                                }
                                KanbanCard(
                                    dark = dark,
                                    ms = ms,
                                    todayDate = todayDate,
                                    accent = accent,
                                    dragging = dragTaskId == t._id,
                                    canMoveUp = idx > 0,
                                    canMoveDown = idx < tasks.lastIndex,
                                    onEdit = { onEditTask(t._id) },
                                    onToggleDone = { onToggleDone(t) },
                                    onSetFollowUpDate = { date -> onSetFollowUpDate(t, date) },
                                    onOpenFollowUpDialog = { onOpenFollowUpDialog(t) },
                                    onOpenRescheduleDialog = { onOpenRescheduleDialog(t) },
                                    onMoveToStatus = { target -> onMoveToStatus(t, target) },
                                    onMoveUp = { onMoveUp(t) },
                                    onMoveDown = { onMoveDown(t) },
                                    onDelete = { onDeleteTask(t) },
                                    onBounds = { rect -> onCardBounds(t._id, rect) },
                                    onDragStart = { pos -> onDragStart(t, pos) },
                                    onDragMove = onDragMove,
                                    onDragEnd = onDragEnd,
                                    onDragCancel = onDragCancel,
                                )
                                if (highlighted && idx == tasks.lastIndex && insertIndex != null && insertIndex >= tasks.size) {
                                    Box(Modifier.fillMaxWidth().height(2.5.dp).background(accent, RoundedCornerShape(1.5.dp)))
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(listState)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KanbanCard(
    dark: Boolean,
    ms: ProjectMath.MainTaskSummary,
    todayDate: LocalDate,
    accent: Color,
    dragging: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEdit: () -> Unit,
    onToggleDone: () -> Unit,
    onSetFollowUpDate: (Long?) -> Unit,
    onOpenFollowUpDialog: () -> Unit,
    onOpenRescheduleDialog: () -> Unit,
    onMoveToStatus: (Long) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onBounds: (Rect) -> Unit,
    onDragStart: (Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val t = ms.task
    val done = t.done != 0L
    val interaction = remember(t._id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember(t._id) { mutableStateOf(false) }
    var menuOffset by remember(t._id) { mutableStateOf(DpOffset.Zero) }
    var followMenuOpen by remember(t._id) { mutableStateOf(false) }
    var originInRoot by remember(t._id) { mutableStateOf(Offset.Zero) }
    var dragStartRoot by remember(t._id) { mutableStateOf(Offset.Zero) }
    var dragAccumLocal by remember(t._id) { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val timeStatus = TaskTime.classify(done, t.due, t.end, desktopZone, System.currentTimeMillis())
    val badge = formatTaskTimeBadge(timeStatus, t.due, t.end, todayDate, desktopZone)
    val now = System.currentTimeMillis()
    val today = remember(now / 60_000L) { local(now).date }
    val waiting = ProjectMath.TaskExecStatus.normalize(t.exec_status, t.done) == KanbanStatus.WAITING
    val followText = followUpDateText(t.follow_up_date)

    val latestOnDragStart = rememberUpdatedState(onDragStart)
    val latestOnDragMove = rememberUpdatedState(onDragMove)
    val latestOnDragEnd = rememberUpdatedState(onDragEnd)
    val latestOnDragCancel = rememberUpdatedState(onDragCancel)

    Box(
        modifier = Modifier.fillMaxWidth()
            .onGloballyPositioned {
                originInRoot = it.positionInRoot()
                onBounds(it.boundsInRoot())
            }
            .pointerInput(t._id) {
                detectDragGestures(
                    onDragStart = { local ->
                        dragStartRoot = originInRoot + local
                        dragAccumLocal = Offset.Zero
                        latestOnDragStart.value(dragStartRoot)
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        dragAccumLocal += amount
                        latestOnDragMove.value(dragStartRoot + dragAccumLocal)
                    },
                    onDragEnd = { dragAccumLocal = Offset.Zero; latestOnDragEnd.value() },
                    onDragCancel = { dragAccumLocal = Offset.Zero; latestOnDragCancel.value() },
                )
            },
    ) {
        var iconMenuOpen by remember(t._id) { mutableStateOf(false) }
        Surface(
            modifier = Modifier.fillMaxWidth().hoverable(interaction)
                .pointerInput(t._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                menuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(DesignTokens.card),
            color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            border = if (hovered) BorderStroke(1.dp, accent.copy(alpha = 0.5f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.padding(top = 2.dp).size(17.dp)
                            .background(if (done) Pal.successColor(dark) else Color.Transparent, CircleShape)
                            .border(2.dp, if (done) Pal.successColor(dark) else accent, CircleShape)
                            .clickable { onToggleDone() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(11.dp), tint = Pal.onAccent(Pal.successColor(dark)))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        t.title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable(onClick = onEdit),
                    )
                    Box {
                        IconButton(onClick = { iconMenuOpen = true }, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Filled.MoreVert, "卡片更多操作", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                        DesktopContextMenu(expanded = iconMenuOpen, offset = DpOffset(0.dp, 0.dp), onDismissRequest = { iconMenuOpen = false }) {
                            KanbanCardMenuItems(
                                dark = dark,
                                t = t,
                                onClose = { iconMenuOpen = false },
                                onEdit = onEdit,
                                onMoveToStatus = onMoveToStatus,
                                onOpenFollowUpDialog = onOpenFollowUpDialog,
                                onSetFollowUpDate = onSetFollowUpDate,
                                onMoveUp = onMoveUp,
                                onMoveDown = onMoveDown,
                                onOpenRescheduleDialog = onOpenRescheduleDialog,
                                onDelete = onDelete,
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    val pColor = Pal.priorityColor(t.priority, dark)
                    Box(
                        Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                            .background(Pal.prioritySoftBg(t.priority, dark))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(Pal.priorityLabel(t.priority), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = pColor, maxLines = 1)
                    }
                    if (ms.totalSubs > 0) {
                        Text("子任务 ${ms.doneSubs}/${ms.totalSubs}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                    }
                    if (badge.text.isNotEmpty()) {
                        Text(
                            badge.text,
                            fontSize = 12.sp,
                            color = when (badge.tone) {
                                TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                TaskTimeBadgeTone.ACCENT -> Candy.ink(DomainKind.TASK, dark)
                                TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (waiting || t.follow_up_date != null) {
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                .background(Candy.soft(DomainKind.TASK, dark))
                                .border(1.dp, Candy.main(DomainKind.TASK).copy(alpha = 0.4f), RoundedCornerShape(Pal.radiusCapsule))
                                .clickable { followMenuOpen = true }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                if (followText.isNotBlank()) "跟进 $followText" else "设置跟进日期",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Candy.ink(DomainKind.TASK, dark),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        DropdownMenu(expanded = followMenuOpen, onDismissRequest = { followMenuOpen = false }) {
                            DropdownMenuItem(text = { Text("明天") }, onClick = {
                                followMenuOpen = false
                                onSetFollowUpDate(followUpMillisAt(today.plus(DatePeriod(days = 1))))
                            })
                            DropdownMenuItem(text = { Text("3天后") }, onClick = {
                                followMenuOpen = false
                                onSetFollowUpDate(followUpMillisAt(today.plus(DatePeriod(days = 3))))
                            })
                            DropdownMenuItem(text = { Text("下周") }, onClick = {
                                followMenuOpen = false
                                onSetFollowUpDate(followUpMillisAt(today.plus(DatePeriod(days = 7))))
                            })
                            DropdownMenuItem(text = { Text("自定义日期…") }, onClick = {
                                followMenuOpen = false
                                onOpenFollowUpDialog()
                            })
                            if (t.follow_up_date != null) {
                                DropdownMenuItem(text = { Text("清除跟进日期", color = Pal.dangerColor(dark)) }, onClick = {
                                    followMenuOpen = false
                                    onSetFollowUpDate(null)
                                })
                            }
                        }
                    }
                }
            }
        }
        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            KanbanCardMenuItems(
                dark = dark,
                t = t,
                onClose = { menuOpen = false },
                onEdit = onEdit,
                onMoveToStatus = onMoveToStatus,
                onOpenFollowUpDialog = onOpenFollowUpDialog,
                onSetFollowUpDate = onSetFollowUpDate,
                onMoveUp = onMoveUp,
                onMoveDown = onMoveDown,
                onOpenRescheduleDialog = onOpenRescheduleDialog,
                onDelete = onDelete,
            )
        }
    }
}

@Composable
private fun KanbanCardMenuItems(
    dark: Boolean,
    t: Tasks,
    onClose: () -> Unit,
    onEdit: () -> Unit,
    onMoveToStatus: (Long) -> Unit,
    onOpenFollowUpDialog: () -> Unit,
    onSetFollowUpDate: (Long?) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onOpenRescheduleDialog: () -> Unit,
    onDelete: () -> Unit,
) {
    DesktopMenuItem("打开详情", Icons.Filled.Edit) { onClose(); onEdit() }
    KanbanStatus.ALL.forEach { target ->
        val current = ProjectMath.TaskExecStatus.normalize(t.exec_status, t.done)
        if (target != current) {
            DesktopMenuItem("移至「${KanbanStatus.label(target)}」", Icons.Filled.Check) {
                onClose()
                onMoveToStatus(target)
            }
        }
    }
    DesktopMenuDivider()
    DesktopMenuItem("设置跟进日期…") { onClose(); onOpenFollowUpDialog() }
    if (t.follow_up_date != null) {
        DesktopMenuItem("清除跟进日期") { onClose(); onSetFollowUpDate(null) }
    }
    DesktopMenuDivider()
    DesktopMenuItem("上移", Icons.Filled.KeyboardArrowUp) { onClose(); onMoveUp() }
    DesktopMenuItem("下移", Icons.Filled.KeyboardArrowDown) { onClose(); onMoveDown() }
    DesktopMenuItem("改期…") { onClose(); onOpenRescheduleDialog() }
    DesktopMenuDivider()
    DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { onClose(); onDelete() }
}

/**
 * 项目内「优先级」三象限看板（Phase 5.1）：
 * 高 / 中 / 低三列；支持跨列拖拽改优先级（TaskActions.setTasksPriority 保留排期/提醒/子任务）、
 * 每列快捷新建；窄窗纵向堆叠。
 */
@Composable
fun ProjectPriorityBoard(
    dark: Boolean,
    projectId: Long,
    projectSummary: DesktopProjectSummary,
    onEditTask: (Long) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onChangePriority: (Tasks, Long) -> Unit,
    onQuickAdd: (Long, String) -> Unit,
    onDeleteTask: (Tasks) -> Unit,
    onFocusInGraph: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val columns = listOf(3L to "高优先级", 2L to "中优先级", 0L to "低优先级")
    val columnBounds = remember { mutableStateMapOf<Long, Rect>() }
    var boardOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var dragTask by remember { mutableStateOf<Tasks?>(null) }
    var dragTargetPriority by remember { mutableStateOf<Long?>(null) }
    var dragPointerInRoot by remember { mutableStateOf<Offset?>(null) }

    fun priorityAt(pos: Offset): Long? =
        columnBounds.entries.firstOrNull { it.value.contains(pos) }?.key

    fun startDrag(task: Tasks, rootPos: Offset) {
        dragTask = task
        dragPointerInRoot = rootPos
        dragTargetPriority = priorityAt(rootPos)
    }

    fun moveDrag(rootPos: Offset) {
        if (dragTask == null) return
        dragPointerInRoot = rootPos
        dragTargetPriority = priorityAt(rootPos)
    }

    fun endDrag() {
        val task = dragTask
        val target = dragTargetPriority
        dragTask = null
        dragPointerInRoot = null
        dragTargetPriority = null
        if (task != null && target != null && Pal.normalizePriority(task.priority) != target) {
            onChangePriority(task, target)
        }
    }

    fun cancelDrag() {
        dragTask = null
        dragPointerInRoot = null
        dragTargetPriority = null
    }

    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 760.dp
        Box(Modifier.fillMaxSize().onGloballyPositioned { boardOriginInRoot = it.positionInRoot() }) {
            if (wide) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    columns.forEach { (prio, title) ->
                        PriorityColumn(
                            dark = dark,
                            priority = prio,
                            title = title,
                            tasks = projectSummary.allTasks.filter { Pal.normalizePriority(it.task.priority) == prio },
                            dragTaskId = dragTask?._id,
                            highlighted = dragTask != null && dragTargetPriority == prio,
                            onQuickAdd = onQuickAdd,
                            onEditTask = onEditTask,
                            onToggleDone = onToggleDone,
                            onChangePriority = onChangePriority,
                            onDeleteTask = onDeleteTask,
                            onFocusInGraph = onFocusInGraph,
                            onBounds = { columnBounds[prio] = it },
                            onDragStart = ::startDrag,
                            onDragMove = ::moveDrag,
                            onDragEnd = ::endDrag,
                            onDragCancel = ::cancelDrag,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            } else {
                val scroll = rememberScrollState()
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    columns.forEach { (prio, title) ->
                        PriorityColumn(
                            dark = dark,
                            priority = prio,
                            title = title,
                            tasks = projectSummary.allTasks.filter { Pal.normalizePriority(it.task.priority) == prio },
                            dragTaskId = dragTask?._id,
                            highlighted = dragTask != null && dragTargetPriority == prio,
                            onQuickAdd = onQuickAdd,
                            onEditTask = onEditTask,
                            onToggleDone = onToggleDone,
                            onChangePriority = onChangePriority,
                            onDeleteTask = onDeleteTask,
                            onFocusInGraph = onFocusInGraph,
                            onBounds = { columnBounds[prio] = it },
                            onDragStart = ::startDrag,
                            onDragMove = ::moveDrag,
                            onDragEnd = ::endDrag,
                            onDragCancel = ::cancelDrag,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 340.dp),
                        )
                    }
                }
                DesktopVerticalScrollbar(scroll)
            }
            val task = dragTask
            val pointer = dragPointerInRoot
            if (task != null && pointer != null) {
                val local = kanbanGhostLocalOffset(pointer, boardOriginInRoot)
                Surface(
                    modifier = Modifier.offset {
                        IntOffset(local.x.roundToInt(), local.y.roundToInt())
                    }.widthIn(max = 240.dp),
                    shape = RoundedCornerShape(DesignTokens.card),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                    shadowElevation = 6.dp,
                ) {
                    Text(
                        "${task.title} → ${dragTargetPriority?.let { Pal.priorityFullLabel(it) } ?: "优先级栏"}",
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

@Composable
private fun PriorityColumn(
    dark: Boolean,
    priority: Long,
    title: String,
    tasks: List<ProjectMath.MainTaskSummary>,
    dragTaskId: Long?,
    highlighted: Boolean,
    onQuickAdd: (Long, String) -> Unit,
    onEditTask: (Long) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onChangePriority: (Tasks, Long) -> Unit,
    onDeleteTask: (Tasks) -> Unit,
    onFocusInGraph: (Long) -> Unit,
    onBounds: (Rect) -> Unit,
    onDragStart: (Tasks, Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = Pal.priorityColor(priority, dark)
    val headerTint = accent.copy(alpha = if (dark) 0.16f else 0.09f)
    val listState = rememberLazyListState()
    var quickText by remember(priority) { mutableStateOf(TextFieldValue("")) }
    val quickThrottle = remember(priority) { SubmitThrottle() }
    val todayDate = remember { local(System.currentTimeMillis()).date }

    Surface(
        modifier = modifier.onGloballyPositioned { onBounds(it.boundsInRoot()) },
        shape = RoundedCornerShape(18.dp),
        color = Pal.cardColor(dark),
        border = if (highlighted) BorderStroke(2.dp, accent) else BorderStroke(1.dp, accent.copy(alpha = if (dark) 0.42f else 0.28f)),
        shadowElevation = 1.dp,
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().background(headerTint).padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(8.dp))
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(
                    Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                        .background(accent.copy(alpha = if (dark) 0.26f else 0.16f))
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                ) { Text(tasks.size.toString(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = accent) }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(Pal.radiusCapsule))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(Pal.radiusCapsule))
                    .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(14.dp), tint = accent)
                Spacer(Modifier.width(5.dp))
                BasicTextField(
                    value = quickText,
                    onValueChange = { quickText = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(accent),
                    modifier = Modifier.weight(1f).height(26.dp).onPreviewKeyEvent { ev ->
                        if (ev.shouldCommitOnEnter(quickText.composition)) {
                            val clean = quickText.text.trim()
                            if (clean.isNotEmpty() && quickThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                onQuickAdd(priority, clean)
                                quickText = TextFieldValue("")
                            }
                            true
                        } else false
                    }.trackTextFocus(),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (quickText.text.isEmpty()) {
                                Text("快捷新建${title}待办", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            inner()
                        }
                    },
                )
                IconButton(
                    onClick = {
                        val clean = quickText.text.trim()
                        if (clean.isNotEmpty() && quickThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                            onQuickAdd(priority, clean)
                            quickText = TextFieldValue("")
                        }
                    },
                    modifier = Modifier.size(24.dp),
                ) { Icon(Icons.Filled.Check, "新建${title}待办", Modifier.size(13.dp), tint = accent) }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) {
                if (tasks.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("暂无${title}待办", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(tasks.size, key = { "pp-$priority-${tasks[it].task._id}" }) { idx ->
                            val ms = tasks[idx]
                            PriorityCard(
                                dark = dark,
                                ms = ms,
                                todayDate = todayDate,
                                accent = accent,
                                dragging = dragTaskId == ms.task._id,
                                currentPriority = priority,
                                onChangePriority = { target -> onChangePriority(ms.task, target) },
                                onEdit = { onEditTask(ms.task._id) },
                                onToggleDone = { onToggleDone(ms.task) },
                                onFocusInGraph = { onFocusInGraph(ms.task._id) },
                                onDelete = { onDeleteTask(ms.task) },
                                onDragStart = onDragStart,
                                onDragMove = onDragMove,
                                onDragEnd = onDragEnd,
                                onDragCancel = onDragCancel,
                            )
                        }
                    }
                    DesktopVerticalScrollbar(listState)
                }
            }
        }
    }
}

@Composable
private fun PriorityCard(
    dark: Boolean,
    ms: ProjectMath.MainTaskSummary,
    todayDate: LocalDate,
    accent: Color,
    dragging: Boolean,
    currentPriority: Long,
    onChangePriority: (Long) -> Unit,
    onEdit: () -> Unit,
    onToggleDone: () -> Unit,
    onFocusInGraph: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: (Tasks, Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val t = ms.task
    val done = t.done != 0L
    val interaction = remember(t._id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var originInRoot by remember(t._id) { mutableStateOf(Offset.Zero) }
    var startRoot by remember(t._id) { mutableStateOf(Offset.Zero) }
    var accum by remember(t._id) { mutableStateOf(Offset.Zero) }
    val badge = formatTaskTimeBadge(TaskTime.classify(done, t.due, t.end, desktopZone, System.currentTimeMillis()), t.due, t.end, todayDate, desktopZone)

    val latestOnDragStart = rememberUpdatedState(onDragStart)
    val latestOnDragMove = rememberUpdatedState(onDragMove)
    val latestOnDragEnd = rememberUpdatedState(onDragEnd)
    val latestOnDragCancel = rememberUpdatedState(onDragCancel)
    var contextMenuOpen by remember(t._id) { mutableStateOf(false) }
    var contextMenuOffset by remember(t._id) { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current

    Box(
        Modifier.fillMaxWidth()
            .onGloballyPositioned { originInRoot = it.positionInRoot() }
            .pointerInput(t._id) {
                detectDragGestures(
                    onDragStart = { local ->
                        startRoot = originInRoot + local
                        accum = Offset.Zero
                        latestOnDragStart.value(t, startRoot)
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        accum += amount
                        latestOnDragMove.value(startRoot + accum)
                    },
                    onDragEnd = { latestOnDragEnd.value() },
                    onDragCancel = { latestOnDragCancel.value() },
                )
            },
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().hoverable(interaction)
                .pointerInput(t._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) contextMenuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                contextMenuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(12.dp),
            color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            border = if (hovered) BorderStroke(1.dp, accent.copy(alpha = 0.45f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.padding(top = 2.dp).size(17.dp)
                            .background(if (done) Pal.successColor(dark) else Color.Transparent, CircleShape)
                            .border(2.dp, if (done) Pal.successColor(dark) else accent, CircleShape)
                            .clickable { onToggleDone() },
                        contentAlignment = Alignment.Center,
                    ) { if (done) Icon(Icons.Filled.Check, null, Modifier.size(11.dp), tint = Pal.onAccent(Pal.successColor(dark))) }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        t.title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable(onClick = onEdit),
                    )
                    Box {
                        var menuOpen by remember(t._id) { mutableStateOf(false) }
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Filled.MoreVert, "更多操作", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                        DesktopContextMenu(expanded = menuOpen, offset = DpOffset(0.dp, 0.dp), onDismissRequest = { menuOpen = false }) {
                            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { menuOpen = false; onEdit() }
                            DesktopMenuItem("在连接图中聚焦") { menuOpen = false; onFocusInGraph() }
                            DesktopMenuDivider()
                            listOf(3L, 2L, 0L).filter { it != Pal.normalizePriority(currentPriority) }.forEach { target ->
                                DesktopMenuItem("移至${Pal.priorityFullLabel(target)}", color = Pal.priorityColor(target, dark)) {
                                    menuOpen = false
                                    onChangePriority(target)
                                }
                            }
                            DesktopMenuDivider()
                            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
                        }
                    }
                }
                DesktopContextMenu(expanded = contextMenuOpen, offset = contextMenuOffset, onDismissRequest = { contextMenuOpen = false }) {
                    DesktopMenuItem("编辑待办", Icons.Filled.Edit) { contextMenuOpen = false; onEdit() }
                    DesktopMenuItem("在连接图中聚焦") { contextMenuOpen = false; onFocusInGraph() }
                    DesktopMenuDivider()
                    listOf(3L, 2L, 0L).filter { it != Pal.normalizePriority(currentPriority) }.forEach { target ->
                        DesktopMenuItem("移至${Pal.priorityFullLabel(target)}", color = Pal.priorityColor(target, dark)) {
                            contextMenuOpen = false
                            onChangePriority(target)
                        }
                    }
                    DesktopMenuDivider()
                    DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { contextMenuOpen = false; onDelete() }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ms.totalSubs > 0) Text("子任务 ${ms.doneSubs}/${ms.totalSubs}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    if (badge.text.isNotEmpty()) {
                        Text(
                            badge.text,
                            fontSize = 12.sp,
                            color = when (badge.tone) {
                                TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                TaskTimeBadgeTone.ACCENT -> Candy.ink(DomainKind.TASK, dark)
                                TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 项目内「日历」视图（Phase 5.1）：
 * 聚焦当前项目已排期主任务的月历网格 + 选中日待办清单 + 「+ 在此日新建」+
 * 可折叠待排期待办条（一键排期到选中日，调用 ProjectActions.scheduleMainTask）。
 */
@Composable
fun ProjectCalendarView(
    dark: Boolean,
    projectId: Long,
    projectSummary: DesktopProjectSummary,
    onEditTask: (Long) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onCreateOnDate: (LocalDate) -> Unit,
    onScheduleUnscheduledToDate: (Tasks, LocalDate) -> Unit,
    onUnscheduleTask: (Tasks) -> Unit,
    onDeleteTask: (Tasks) -> Unit,
    modifier: Modifier = Modifier,
) {
    val today = remember { local(System.currentTimeMillis()).date }
    var anchor by remember(projectId) { mutableStateOf(LocalDate(today.year, today.monthNumber, 1)) }
    var selectedDate by remember(projectId) { mutableStateOf(today) }
    var unscheduledExpanded by remember(projectId) { mutableStateOf(true) }

    val month = anchor.monthNumber
    val year = anchor.year
    val gridStart = remember(year, month) {
        val first = LocalDate(year, month, 1)
        first.minus(DatePeriod(days = first.dayOfWeek.ordinal))
    }
    val cells = remember(year, month) { (0 until 42).map { gridStart.plus(DatePeriod(days = it)) } }
    val scheduledByDate = remember(projectSummary, projectId) {
        projectSummary.allTasks.mapNotNull { ms ->
            val due = ms.task.due ?: return@mapNotNull null
            local(due).date to ms
        }.groupBy({ it.first }, { it.second })
    }
    val selectedItems = scheduledByDate[selectedDate].orEmpty().sortedWith(
        compareBy<ProjectMath.MainTaskSummary> { it.task.done != 0L }.thenBy { it.task.due ?: Long.MAX_VALUE }.thenBy { it.task._id },
    )
    val unscheduled = projectSummary.unscheduledTasks
    val todayDate = remember { local(System.currentTimeMillis()).date }

    @Composable
    fun SelectedDayPanel(modifier: Modifier = Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${selectedDate.monthNumber}月${selectedDate.dayOfMonth}日 当日待办 (${selectedItems.size})",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selectedDate != todayDate) {
                        TextButton(
                            onClick = {
                                selectedDate = todayDate
                                anchor = LocalDate(todayDate.year, todayDate.monthNumber, 1)
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                        ) { Text("回到今天", fontSize = 12.sp) }
                    }
                }
                Button(
                    onClick = { onCreateOnDate(selectedDate) },
                    shape = RoundedCornerShape(Pal.radiusCapsule),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(14.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("在此日新建", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
            if (selectedItems.isEmpty()) {
                Text("这一天暂无已排期主任务", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(vertical = 8.dp))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    selectedItems.forEach { ms ->
                        val t = ms.task
                        val done = t.done != 0L
                        val badge = formatTaskTimeBadge(
                            TaskTime.classify(done, t.due, t.end, desktopZone, System.currentTimeMillis()),
                            t.due, t.end, todayDate, desktopZone,
                        )
                        Surface(
                            shape = RoundedCornerShape(DesignTokens.card),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp)) {
                                Box(
                                    Modifier.size(17.dp)
                                        .background(if (done) Pal.successColor(dark) else Color.Transparent, CircleShape)
                                        .border(2.dp, if (done) Pal.successColor(dark) else Pal.priorityRing(t.priority, dark), CircleShape)
                                        .clickable { onToggleDone(t) },
                                    contentAlignment = Alignment.Center,
                                ) { if (done) Icon(Icons.Filled.Check, null, Modifier.size(11.dp), tint = Pal.onAccent(Pal.successColor(dark))) }
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f).clickable { onEditTask(t._id) }) {
                                    Text(
                                        t.title,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        textDecoration = if (done) TextDecoration.LineThrough else null,
                                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(
                                            Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                                .background(Pal.prioritySoftBg(t.priority, dark))
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                        ) { Text(Pal.priorityLabel(t.priority), fontSize = 12.sp, color = Pal.priorityColor(t.priority, dark)) }
                                        if (ms.totalSubs > 0) Text("子任务 ${ms.doneSubs}/${ms.totalSubs}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                        if (badge.text.isNotEmpty()) {
                                            val badgeColor = when (badge.tone) {
                                                TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                                TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                                TaskTimeBadgeTone.ACCENT -> Candy.ink(DomainKind.TASK, dark)
                                                TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
                                            }
                                            Text(badge.text, fontSize = 12.sp, color = badgeColor, maxLines = 1)
                                        }
                                    }
                                }
                                IconButton(onClick = { onUnscheduleTask(t) }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Filled.Close, "取消排期", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 760.dp
        val monthPanel: @Composable (Modifier) -> Unit = { mod ->
            Column(mod, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    IconButton(
                        onClick = {
                            anchor = anchor.minus(DatePeriod(months = 1))
                            selectedDate = anchor.let { LocalDate(it.year, it.monthNumber, 1) }
                        },
                        modifier = Modifier.size(28.dp),
                    ) { Text("‹", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text("${year}年${month}月", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp))
                    IconButton(
                        onClick = {
                            anchor = anchor.plus(DatePeriod(months = 1))
                            selectedDate = anchor.let { LocalDate(it.year, it.monthNumber, 1) }
                        },
                        modifier = Modifier.size(28.dp),
                    ) { Text("›", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.width(4.dp))
                    TextButton(
                        onClick = {
                            anchor = LocalDate(today.year, today.monthNumber, 1)
                            selectedDate = today
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    ) { Text("本月", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    Spacer(Modifier.weight(1f))
                    Text("已排期 ${projectSummary.scheduledTasks.size} 项", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                }
                Row(Modifier.fillMaxWidth()) {
                    listOf("一", "二", "三", "四", "五", "六", "日").forEach { label ->
                        Text(
                            label,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.weight(1f),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                    for (row in 0 until 6) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (col in 0 until 7) {
                                val date = cells[row * 7 + col]
                                val inMonth = date.monthNumber == month
                                val selected = date == selectedDate
                                val isToday = date == todayDate
                                val dayItems = scheduledByDate[date].orEmpty()
                                val accentBorder = if (selected) MaterialTheme.colorScheme.primary else if (isToday) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = when {
                                        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (dark) 0.45f else 0.7f)
                                        else -> MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    border = BorderStroke(if (selected) 1.6.dp else 1.dp, accentBorder),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable { selectedDate = date },
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp)) {
                                        Text(
                                            date.dayOfMonth.toString(),
                                            fontSize = 12.sp,
                                            fontWeight = if (isToday || selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (inMonth) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                                        )
                                        dayItems.take(2).forEach { ms ->
                                            Text(
                                                ms.task.title,
                                                fontSize = 12.sp,
                                                color = if (ms.task.done != 0L) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (dayItems.size > 2) {
                                            Text("+${dayItems.size - 2}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (unscheduled.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(DesignTokens.card),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { unscheduledExpanded = !unscheduledExpanded },
                            ) {
                                Text(if (unscheduledExpanded) "▾" else "▸", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                Spacer(Modifier.width(4.dp))
                                Text("待排期 (${unscheduled.size}) · 一键排期到选中日", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (unscheduledExpanded) {
                                Spacer(Modifier.height(4.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.heightIn(max = 110.dp).verticalScroll(rememberScrollState())) {
                                    unscheduled.forEach { ms ->
                                        val t = ms.task
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Text(t.title, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).clickable { onEditTask(t._id) })
                                            TextButton(
                                                onClick = { onScheduleUnscheduledToDate(t, selectedDate) },
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                            ) { Text("排期到选中日", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (wide) {
            val leftScroll = rememberScrollState()
            val rightScroll = rememberScrollState()
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1.15f).fillMaxHeight()) {
                    monthPanel(Modifier.fillMaxSize().verticalScroll(leftScroll).padding(end = 10.dp))
                    DesktopVerticalScrollbar(leftScroll)
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rightScroll).padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SelectedDayPanel(Modifier.fillMaxWidth())
                    }
                    DesktopVerticalScrollbar(rightScroll)
                }
            }
        } else {
            val stackScroll = rememberScrollState()
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(stackScroll).padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    monthPanel(Modifier.fillMaxWidth())
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    SelectedDayPanel(Modifier.fillMaxWidth())
                }
                DesktopVerticalScrollbar(stackScroll)
            }
        }
    }
}
