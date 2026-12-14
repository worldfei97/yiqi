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
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.time.ExperimentalTime

internal fun tomorrow9amMillis(): Long {
    val now = System.currentTimeMillis()
    val tomorrow = local(now).date.plus(DatePeriod(days = 1))
    return TaskTime.defaultDateDueMillis(tomorrow, desktopZone)
}

private data class QuadrantVisualStyle(
    val accent: Color,
    val headerTint: Color,
    val border: Color,
)

@Composable
private fun quadrantVisualStyle(quadrant: TaskGrouper.PlanQuadrant, dark: Boolean): QuadrantVisualStyle {
    val accent = Pal.priorityColor(quadrant.priorityValue, dark)
    return QuadrantVisualStyle(
        accent = accent,
        headerTint = Pal.prioritySoftBg(quadrant.priorityValue, dark),
        border = accent.copy(alpha = if (dark) 0.42f else 0.28f),
    )
}

/**
 * 「计划」高 / 中 / 低三象限独立窗口看板：
 * 宽屏（>= 760dp）三列并排各自独立滚动；窄屏（< 760dp）纵向堆叠三张独立窗口卡片。
 */
@Composable
fun PlanQuadrantsBoard(
    dark: Boolean,
    buckets: List<TaskGrouper.PlanQuadrantBucket>,
    subCountsByTask: Map<Long, Pair<Int, Int>>,
    selectingMode: Boolean,
    selectedIds: Set<Long>,
    onToggleSelect: (Long) -> Unit,
    onEdit: (taskId: Long, prefillDue: Long?, prefillPriority: Long?) -> Unit,
    onQuickAdd: (rawText: String, quadrant: TaskGrouper.PlanQuadrant) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onMoveQuadrant: (Tasks, TaskGrouper.PlanQuadrant) -> Unit,
    onRescheduleTomorrow: (Tasks) -> Unit,
    onReturnToIdea: (Tasks) -> Unit,
    onDelete: (Tasks) -> Unit,
    onOpenProjectTask: (Long) -> Unit = {},
    projectsById: Map<Long, Projects> = emptyMap(),
    onOpenProject: (Long) -> Unit = {},
    onMoveTaskToProject: (Tasks) -> Unit = {},
    onConvertLegacyTask: (Tasks) -> Unit = {},
    onAddSubtask: (Tasks) -> Unit = {},
    onDuplicate: (Tasks) -> Unit = {},
    onQuickInputFocusChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val columnBounds = remember { mutableStateMapOf<TaskGrouper.PlanQuadrant, Rect>() }
    var draggingTask by remember { mutableStateOf<Tasks?>(null) }
    var dragPointer by remember { mutableStateOf<Offset?>(null) }
    var dragTarget by remember { mutableStateOf<TaskGrouper.PlanQuadrant?>(null) }
    var boardOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    fun quadrantAt(pos: Offset): TaskGrouper.PlanQuadrant? =
        columnBounds.entries.firstOrNull { it.value.contains(pos) }?.key

    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 760.dp
        Box(Modifier.fillMaxSize().onGloballyPositioned { boardOriginInRoot = it.positionInRoot() }) {
            if (wide) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    buckets.forEach { bucket ->
                        PlanQuadrantWindow(
                            dark = dark,
                            bucket = bucket,
                            subCountsByTask = subCountsByTask,
                            selectingMode = selectingMode,
                            selectedIds = selectedIds,
                            onToggleSelect = onToggleSelect,
                            onEdit = onEdit,
                            onQuickAdd = onQuickAdd,
                            onToggleDone = onToggleDone,
                            onMoveQuadrant = onMoveQuadrant,
                            onRescheduleTomorrow = onRescheduleTomorrow,
                            onReturnToIdea = onReturnToIdea,
                            onDelete = onDelete,
                            onOpenProjectTask = onOpenProjectTask,
                            projectsById = projectsById,
                            onOpenProject = onOpenProject,
                            onMoveTaskToProject = onMoveTaskToProject,
                            onConvertLegacyTask = onConvertLegacyTask,
                            onAddSubtask = onAddSubtask,
                            onDuplicate = onDuplicate,
                            onQuickInputFocusChange = onQuickInputFocusChange,
                            highlighted = draggingTask != null && dragTarget == bucket.quadrant,
                            draggingTaskId = draggingTask?._id,
                            onColumnBounds = { rect -> columnBounds[bucket.quadrant] = rect },
                            onCardDragStart = { task, pos ->
                                draggingTask = task
                                dragPointer = pos
                                dragTarget = quadrantAt(pos)
                            },
                            onCardDragMove = { pos ->
                                dragPointer = pos
                                dragTarget = quadrantAt(pos)
                            },
                            onCardDragEnd = {
                                val task = draggingTask
                                val target = dragTarget
                                draggingTask = null
                                dragPointer = null
                                dragTarget = null
                                if (task != null && target != null && target != bucket.quadrant) {
                                    onMoveQuadrant(task, target)
                                }
                            },
                            onCardDragCancel = {
                                draggingTask = null
                                dragPointer = null
                                dragTarget = null
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            } else {
                val stackScroll = rememberScrollState()
                Box(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(stackScroll).padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        buckets.forEach { bucket ->
                            PlanQuadrantWindow(
                                dark = dark,
                                bucket = bucket,
                                subCountsByTask = subCountsByTask,
                                selectingMode = selectingMode,
                                selectedIds = selectedIds,
                                onToggleSelect = onToggleSelect,
                                onEdit = onEdit,
                                onQuickAdd = onQuickAdd,
                                onToggleDone = onToggleDone,
                                onMoveQuadrant = onMoveQuadrant,
                                onRescheduleTomorrow = onRescheduleTomorrow,
                                onReturnToIdea = onReturnToIdea,
                                onDelete = onDelete,
                                onOpenProjectTask = onOpenProjectTask,
                                projectsById = projectsById,
                                onOpenProject = onOpenProject,
                                onMoveTaskToProject = onMoveTaskToProject,
                                onConvertLegacyTask = onConvertLegacyTask,
                                onAddSubtask = onAddSubtask,
                                onDuplicate = onDuplicate,
                                onQuickInputFocusChange = onQuickInputFocusChange,
                                highlighted = draggingTask != null && dragTarget == bucket.quadrant,
                                draggingTaskId = draggingTask?._id,
                                onColumnBounds = { rect -> columnBounds[bucket.quadrant] = rect },
                                onCardDragStart = { task, pos ->
                                    draggingTask = task
                                    dragPointer = pos
                                    dragTarget = quadrantAt(pos)
                                },
                                onCardDragMove = { pos ->
                                    dragPointer = pos
                                    dragTarget = quadrantAt(pos)
                                },
                                onCardDragEnd = {
                                    val task = draggingTask
                                    val target = dragTarget
                                    draggingTask = null
                                    dragPointer = null
                                    dragTarget = null
                                    if (task != null && target != null && target != bucket.quadrant) {
                                        onMoveQuadrant(task, target)
                                    }
                                },
                                onCardDragCancel = {
                                    draggingTask = null
                                    dragPointer = null
                                    dragTarget = null
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 210.dp, max = 340.dp),
                            )
                        }
                    }
                    DesktopVerticalScrollbar(stackScroll)
                }
            }

            val task = draggingTask
            val pointer = dragPointer
            if (task != null && pointer != null) {
                val localPointer = pointer - boardOriginInRoot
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
                        "${task.title} → ${dragTarget?.let { Pal.priorityFullLabel(it.priorityValue) } ?: "拖到优先级栏"}",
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
private fun PlanQuadrantWindow(
    dark: Boolean,
    bucket: TaskGrouper.PlanQuadrantBucket,
    subCountsByTask: Map<Long, Pair<Int, Int>>,
    selectingMode: Boolean,
    selectedIds: Set<Long>,
    onToggleSelect: (Long) -> Unit,
    onEdit: (taskId: Long, prefillDue: Long?, prefillPriority: Long?) -> Unit,
    onQuickAdd: (rawText: String, quadrant: TaskGrouper.PlanQuadrant) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onMoveQuadrant: (Tasks, TaskGrouper.PlanQuadrant) -> Unit,
    onRescheduleTomorrow: (Tasks) -> Unit,
    onReturnToIdea: (Tasks) -> Unit,
    onDelete: (Tasks) -> Unit,
    onOpenProjectTask: (Long) -> Unit,
    projectsById: Map<Long, Projects> = emptyMap(),
    onOpenProject: (Long) -> Unit = {},
    onMoveTaskToProject: (Tasks) -> Unit = {},
    onConvertLegacyTask: (Tasks) -> Unit = {},
    onAddSubtask: (Tasks) -> Unit = {},
    onDuplicate: (Tasks) -> Unit = {},
    onQuickInputFocusChange: (Boolean) -> Unit = {},
    highlighted: Boolean = false,
    draggingTaskId: Long? = null,
    onColumnBounds: (Rect) -> Unit = {},
    onCardDragStart: (Tasks, Offset) -> Unit = { _, _ -> },
    onCardDragMove: (Offset) -> Unit = {},
    onCardDragEnd: () -> Unit = {},
    onCardDragCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val quadrant = bucket.quadrant
    val style = quadrantVisualStyle(quadrant, dark)
    val listState = rememberLazyListState()
    var quickText by remember(quadrant) { mutableStateOf(TextFieldValue("")) }
    val quickThrottle = remember(quadrant) { SubmitThrottle() }

    fun submitQuick() {
        val clean = quickText.text.trim()
        if (clean.isEmpty()) return
        if (!quickThrottle.tryAcquire(clean, System.currentTimeMillis())) return
        onQuickAdd(clean, quadrant)
        quickText = TextFieldValue("")
    }

    Surface(
        modifier = modifier.onGloballyPositioned { onColumnBounds(it.boundsInRoot()) },
        shape = RoundedCornerShape(DesignTokens.panel),
        color = Pal.cardColor(dark),
        border = if (highlighted) BorderStroke(2.dp, style.accent) else BorderStroke(1.dp, style.border),
        shadowElevation = if (highlighted) 4.dp else 1.dp,
    ) {
        Column(Modifier.fillMaxSize()) {
            // 独立窗口顶部标题条
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(style.headerTint)
                    .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(style.accent))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            quadrant.title,
                            fontSize = DesignTokens.taskTitle,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(Pal.radiusCapsule))
                                .background(style.accent.copy(alpha = if (dark) 0.26f else 0.16f))
                                .padding(horizontal = 7.dp, vertical = 1.dp),
                        ) {
                            Text(
                                bucket.tasks.size.toString(),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (dark) style.accent else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Text(
                        if (highlighted) "松手将优先级改为${Pal.priorityFullLabel(quadrant.priorityValue)}" else quadrant.subtitle,
                        fontSize = 12.sp,
                        fontWeight = if (highlighted) FontWeight.Medium else FontWeight.Normal,
                        color = if (highlighted) style.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DesktopTooltip("新建${quadrant.shortTitle}") {
                    IconButton(
                        onClick = { onEdit(-1L, tomorrow9amMillis(), quadrant.priorityValue) },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            "新建${quadrant.shortTitle}",
                            modifier = Modifier.size(18.dp),
                            tint = style.accent,
                        )
                    }
                }
            }

            // 象限内联快捷添加条（默认明天 09:00 + 当前象限优先级）
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(DesignTokens.card))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(DesignTokens.card))
                    .padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            ) {
                BasicTextField(
                    value = quickText,
                    onValueChange = { quickText = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = DesignTokens.body,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(style.accent),
                    modifier = Modifier.weight(1f).height(30.dp)
                        .onFocusChanged { onQuickInputFocusChange(it.isFocused) }
                        .onPreviewKeyEvent { ev ->
                            if (ev.shouldCommitOnEnter(quickText.composition)) {
                                submitQuick()
                                true
                            } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                false
                            } else {
                                false
                            }
                        },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (quickText.text.isEmpty()) {
                                Text(
                                    "回车添加${quadrant.shortTitle}（默认明天 09:00）",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
                if (quickText.text.isNotBlank()) {
                    DesktopTooltip("添加到${quadrant.shortTitle}") {
                        IconButton(onClick = { submitQuick() }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Filled.Check, "添加", modifier = Modifier.size(15.dp), tint = style.accent)
                        }
                    }
                }
            }

            // 独立滚动任务列表
            Box(Modifier.weight(1f).fillMaxWidth().padding(start = 10.dp, end = 6.dp, bottom = 10.dp)) {
                if (bucket.tasks.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "暂无${quadrant.title}",
                                fontSize = DesignTokens.body,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            Text(
                                "上方输入回车即可加入",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(bucket.tasks.size, key = { "pq-${quadrant.name}-${bucket.tasks[it]._id}" }) { idx ->
                            val task = bucket.tasks[idx]
                            PlanQuadrantTaskCard(
                                dark = dark,
                                task = task,
                                quadrant = quadrant,
                                accent = style.accent,
                                subProgress = subCountsByTask[task._id],
                                selectingMode = selectingMode,
                                selected = task._id in selectedIds,
                                onToggleSelect = { onToggleSelect(task._id) },
                                onEdit = { onEdit(task._id, null, null) },
                                onToggleDone = { onToggleDone(task) },
                                onMoveQuadrant = { target -> onMoveQuadrant(task, target) },
                                onRescheduleTomorrow = { onRescheduleTomorrow(task) },
                                onReturnToIdea = { onReturnToIdea(task) },
                                onDelete = { onDelete(task) },
                                onOpenProjectTask = onOpenProjectTask,
                                project = task.project_id?.let { projectsById[it] },
                                onOpenProject = onOpenProject,
                                onMoveTaskToProject = { onMoveTaskToProject(task) },
                                onConvertLegacyTask = { onConvertLegacyTask(task) },
                                onAddSubtask = { onAddSubtask(task) },
                                onDuplicate = { onDuplicate(task) },
                                isDragging = draggingTaskId == task._id,
                                onDragStart = { pos -> onCardDragStart(task, pos) },
                                onDragMove = onCardDragMove,
                                onDragEnd = onCardDragEnd,
                                onDragCancel = onCardDragCancel,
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
private fun PlanQuadrantTaskCard(
    dark: Boolean,
    task: Tasks,
    quadrant: TaskGrouper.PlanQuadrant,
    accent: Color,
    subProgress: Pair<Int, Int>?,
    selectingMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onEdit: () -> Unit,
    onToggleDone: () -> Unit,
    onMoveQuadrant: (TaskGrouper.PlanQuadrant) -> Unit,
    onRescheduleTomorrow: () -> Unit,
    onReturnToIdea: () -> Unit,
    onDelete: () -> Unit,
    onOpenProjectTask: (Long) -> Unit,
    project: Projects? = null,
    onOpenProject: (Long) -> Unit = {},
    onMoveTaskToProject: () -> Unit = {},
    onConvertLegacyTask: () -> Unit = {},
    onAddSubtask: () -> Unit = {},
    onDuplicate: () -> Unit = {},
    isDragging: Boolean = false,
    onDragStart: (Offset) -> Unit = {},
    onDragMove: (Offset) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
) {
    val done = task.done != 0L
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    var contextMenuOpen by remember { mutableStateOf(false) }
    var moveMenuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    var originInRoot by remember { mutableStateOf(Offset.Zero) }

    val nowMs = System.currentTimeMillis()
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
    val timeStatus = TaskTime.classify(done, task.due, task.end, desktopZone, nowMs)
    val timeBadge = formatTaskTimeBadge(timeStatus, task.due, task.end, todayDate, desktopZone)
    val otherQuadrants = remember(quadrant) {
        TaskGrouper.PlanQuadrant.entries.filter { it != quadrant }
    }

    Box(Modifier.fillMaxWidth().dissolveTarget("task-${task._id}")) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { originInRoot = it.positionInRoot() }
                .hoverable(interaction)
                .focusable(interactionSource = interaction)
                .pointerInput(task._id, selectingMode) {
                    if (selectingMode) return@pointerInput
                    var startLocal = Offset.Zero
                    var startOrigin = Offset.Zero
                    var total = Offset.Zero
                    detectDragGesturesAfterLongPress(
                        onDragStart = { local ->
                            startLocal = local
                            startOrigin = originInRoot
                            total = Offset.Zero
                            onDragStart(startOrigin + startLocal)
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            total += amount
                            onDragMove(startOrigin + startLocal + total)
                        },
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragCancel() },
                    )
                }
                .pointerInput(task._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                }
                                contextMenuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(DesignTokens.card),
            color = when {
                isDragging -> Pal.selectedBgColor(dark)
                selected -> Pal.selectedBgColor(dark)
                hovered -> MaterialTheme.colorScheme.surfaceContainerLow
                else -> MaterialTheme.colorScheme.surface
            },
            border = if (isDragging) {
                BorderStroke(2.dp, accent)
            } else if (selected) {
                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            } else if (hovered || focused) {
                BorderStroke(1.dp, accent.copy(alpha = 0.45f))
            } else {
                Pal.softCardBorder(MaterialTheme.colorScheme)
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(interactionSource = interaction, indication = null) {
                        if (selectingMode) onToggleSelect() else onEdit()
                    }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.padding(top = 2.dp), contentAlignment = Alignment.Center) {
                        if (selectingMode) {
                            Checkbox(checked = selected, onCheckedChange = { onToggleSelect() }, modifier = Modifier.size(18.dp))
                        } else {
                            val checkColor = Pal.successColor(dark)
                            Box(
                                Modifier
                                    .size(18.dp)
                                    .background(if (done) checkColor else Color.Transparent, CircleShape)
                                    .border(
                                        width = if (task.priority == 3L) 2.5.dp else 2.dp,
                                        color = if (done) checkColor else Pal.priorityColor(task.priority, dark),
                                        shape = CircleShape,
                                    )
                                    .clickable { onToggleDone() },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (done) Icon(Icons.Filled.Check, null, Modifier.size(11.dp), tint = Pal.onAccent(checkColor))
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        task.title,
                        fontSize = DesignTokens.taskTitle,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!selectingMode) {
                        Box {
                            DesktopTooltip("移动象限 / 操作") {
                                IconButton(onClick = { moveMenuOpen = true }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Filled.MoreVert, "更多", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            DesktopContextMenu(
                                expanded = moveMenuOpen,
                                offset = DpOffset((-160).dp, 4.dp),
                                onDismissRequest = { moveMenuOpen = false },
                            ) {
                                otherQuadrants.forEach { target ->
                                    DesktopMenuItem("移至${Pal.priorityFullLabel(target.priorityValue)}", color = Pal.priorityColor(target.priorityValue, dark)) {
                                        moveMenuOpen = false
                                        onMoveQuadrant(target)
                                    }
                                }
                                DesktopMenuDivider()
                                DesktopMenuItem("编辑待办", Icons.Filled.Edit) { moveMenuOpen = false; onEdit() }
                                DesktopMenuItem("添加子任务", Icons.Filled.Add) { moveMenuOpen = false; onAddSubtask() }
                                DesktopMenuItem("复制待办", Icons.Filled.Add) { moveMenuOpen = false; onDuplicate() }
                                DesktopMenuItem("移至项目…", Icons.Filled.Add) { moveMenuOpen = false; onMoveTaskToProject() }
                                if (project == null && subProgress != null && subProgress.second > 0) {
                                    DesktopMenuItem("转换为项目…", Icons.Filled.Add) { moveMenuOpen = false; onConvertLegacyTask() }
                                }
                                DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { moveMenuOpen = false; onDelete() }
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(start = 26.dp),
                ) {
                    if (project != null) {
                        val rawColor = Color(project.color.toInt())
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(DesignTokens.chip))
                                .background(projectTint(project, dark).copy(alpha = if (dark) 0.22f else 0.13f))
                                .clickable { onOpenProject(project._id) }
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(projectTint(project, dark)))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                project.title,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Pal.projectTextTint(rawColor, dark),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (subProgress != null && subProgress.second > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(DesignTokens.chip))
                                .clickable { onEdit() }
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(
                                "步骤 ${subProgress.first}/${subProgress.second}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    if (task.priority == 3L) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(DesignTokens.chip))
                                .background(Pal.prioritySoftBg(3L, dark))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                "高优先级",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Pal.priorityColor(3L, dark),
                                maxLines = 1,
                            )
                        }
                    }
                    if (timeBadge.text.isNotEmpty()) {
                        Text(
                            timeBadge.text,
                            fontSize = 12.sp,
                            color = when (timeBadge.tone) {
                                TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                TaskTimeBadgeTone.WARNING -> Pal.priorityColor(3L, dark)
                                TaskTimeBadgeTone.ACCENT -> Pal.todayTimeColor(dark)
                                TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
                            },
                            maxLines = 1,
                        )
                    }
                }

                if (task.note.isNotBlank()) {
                    Text(
                        task.note.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 26.dp),
                    )
                }
            }
        }

        DesktopContextMenu(expanded = contextMenuOpen, offset = menuOffset, onDismissRequest = { contextMenuOpen = false }) {
            otherQuadrants.forEach { target ->
                DesktopMenuItem("移至${Pal.priorityFullLabel(target.priorityValue)}", color = Pal.priorityColor(target.priorityValue, dark)) {
                    contextMenuOpen = false
                    onMoveQuadrant(target)
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { contextMenuOpen = false; onToggleDone() }
            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { contextMenuOpen = false; onEdit() }
            DesktopMenuItem("添加子任务", Icons.Filled.Add) { contextMenuOpen = false; onAddSubtask() }
            DesktopMenuItem("复制待办", Icons.Filled.Add) { contextMenuOpen = false; onDuplicate() }
            DesktopMenuItem("移至项目…", Icons.Filled.Add) { contextMenuOpen = false; onMoveTaskToProject() }
            if (project == null && subProgress != null && subProgress.second > 0) {
                DesktopMenuItem("转换为项目…", Icons.Filled.Add) { contextMenuOpen = false; onConvertLegacyTask() }
            }
            DesktopMenuItem("改期到明天", Icons.Filled.DateRange) { contextMenuOpen = false; onRescheduleTomorrow() }
            DesktopMenuItem("退回想法", IcIdea) { contextMenuOpen = false; onReturnToIdea() }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { contextMenuOpen = false; onDelete() }
        }
    }
}
