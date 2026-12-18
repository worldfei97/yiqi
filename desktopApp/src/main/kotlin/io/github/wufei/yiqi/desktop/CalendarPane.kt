@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.TaskReschedule
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.core.TimelineDragMath
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import java.awt.Cursor
import kotlin.time.ExperimentalTime

/** 日历页：支持 月（宽屏左右分栏）/ 周（7列时间轴）/ 日（单日时间轴）三态切换，周/日时间轴支持鼠标上下拖拽改时间与缩放时长。 */
@Composable
fun CalendarPane(
    dark: Boolean,
    version: Long,
    onEdit: (Long, Long?) -> Unit,
    onModalStateChange: (Boolean) -> Unit = {},
) {
    val db = DesktopApp.db
    val today = remember(version) { local(System.currentTimeMillis()).date }
    var mode by remember { mutableIntStateOf(1) } // 0 月 1 周（默认） 2 日
    var selected by remember { mutableStateOf(today) }
    val tasks = remember(version) {
        db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
    }
    val projectsById = remember(version) {
        db.yiqi.projectsQueries.selectAliveProjects().executeAsList().associateBy { it._id }
    }
    var moveTaskIds by remember { mutableStateOf<List<Long>?>(null) }
    var undoBanner by remember { mutableStateOf<DesktopUndoBanner?>(null) }
    val calendarModalOpen = moveTaskIds != null
    LaunchedEffect(calendarModalOpen) { onModalStateChange(calendarModalOpen) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }
    // 月/周/日视图统一保留已完成任务（月视图右侧列表带删除线，与周/日时间轴一致）
    val allTasks = remember(tasks) { tasks.filter { it.due != null } }

    val weekStart = remember(selected) {
        selected.minus(DatePeriod(days = selected.dayOfWeek.ordinal))
    }

    fun commitTimelineReschedule(
        task: Tasks,
        day: LocalDate,
        newStartMin: Int,
        newEndMin: Int?,
        preserveDuration: Boolean,
    ) {
        val clampedStart = newStartMin.coerceIn(0, TimelineDragMath.MAX_START_MINUTE)
        val newDue = day.atTime(clampedStart / 60, clampedStart % 60).toInstant(desktopZone).toEpochMilliseconds()
        val newEnd = if (preserveDuration) {
            // 整体平移：跨天任务优先保留原始持续时长（oldEnd - oldDue），不被当天 24:00 钳制压短
            TaskTime.shiftStartKeepingDuration(task.due, task.end, newDue).end
        } else {
            newEndMin?.let { endMin ->
                val clampedEnd = endMin.coerceIn(clampedStart + TimelineDragMath.STEP_MINUTES, TimelineDragMath.DAY_MINUTES)
                if (clampedEnd >= TimelineDragMath.DAY_MINUTES) {
                    day.plus(DatePeriod(days = 1)).atStartOfDayIn(desktopZone).toEpochMilliseconds()
                } else {
                    day.atTime(clampedEnd / 60, clampedEnd % 60).toInstant(desktopZone).toEpochMilliseconds()
                }
            }
        }
        if (newDue == task.due && newEnd == task.end) return
        val now = System.currentTimeMillis()
        TaskReschedule.rescheduleTaskRange(db, task._id, newDue, newEnd, now)
        DesktopApp.bump()
    }

    Column(Modifier.fillMaxSize().padding(20.dp)) {
        // 顶部控制栏：窄宽下将拖拽提示折叠到模式按钮 tooltip，主操作按钮永不裁切
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compactHeader = maxWidth < 680.dp
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("日历", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                Spacer(Modifier.width(if (compactHeader) 8.dp else 16.dp))
                if (compactHeader && mode != 0) {
                    DesktopTooltip("拖拽卡片移动时间 · 拖拽底边调时长（15分钟对齐）") {
                        SingleChoiceSegmentedButtonRow(Modifier.width(132.dp)) {
                            listOf("月", "周", "日").forEachIndexed { idx, label ->
                                SegmentedButton(
                                    selected = mode == idx,
                                    onClick = { mode = idx },
                                    icon = {},
                                    shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                ) { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                } else {
                    SingleChoiceSegmentedButtonRow(Modifier.width(if (compactHeader) 132.dp else 168.dp)) {
                        listOf("月", "周", "日").forEachIndexed { idx, label ->
                            SegmentedButton(
                                selected = mode == idx,
                                onClick = { mode = idx },
                                icon = {},
                                shape = SegmentedButtonDefaults.itemShape(idx, 3),
                            ) { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                        }
                    }
                }
                if (mode != 0 && !compactHeader) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "拖拽卡片移动时间 · 拖拽底边调时长（15分钟对齐）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    selected = when (mode) {
                        0 -> selected.minus(DatePeriod(months = 1))
                        1 -> selected.minus(DatePeriod(days = 7))
                        else -> selected.minus(DatePeriod(days = 1))
                    }
                }) { Text("‹", fontSize = 15.sp, maxLines = 1, softWrap = false) }
                val rangeTitle = when (mode) {
                    0 -> "${selected.year} 年 ${selected.month.number} 月"
                    1 -> {
                        val end = weekStart.plus(DatePeriod(days = 6))
                        "${weekStart.month.number}/${weekStart.day} – ${end.month.number}/${end.day}"
                    }
                    else -> "${selected.year} 年 ${selected.month.number} 月 ${selected.day} 日"
                }
                Text(
                    rangeTitle,
                    fontSize = if (compactHeader) 13.5.sp else 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
                TextButton(onClick = {
                    selected = when (mode) {
                        0 -> selected.plus(DatePeriod(months = 1))
                        1 -> selected.plus(DatePeriod(days = 7))
                        else -> selected.plus(DatePeriod(days = 1))
                    }
                }) { Text("›", fontSize = 15.sp, maxLines = 1, softWrap = false) }
                TextButton(onClick = { selected = today }) { Text("今天", maxLines = 1, softWrap = false) }
                TextButton(onClick = {
                    onEdit(-1L, TaskTime.defaultDateDueMillis(selected, desktopZone))
                }) {
                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建待办", maxLines = 1, softWrap = false)
                }
            }
        }
        undoBanner?.let { banner ->
            Spacer(Modifier.height(10.dp))
            UndoNoticeBanner(
                banner = banner,
                dark = dark,
                onDismiss = { undoBanner = null },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(12.dp))

        when (mode) {
            0 -> MonthSplitView(
                dark = dark,
                today = today,
                selected = selected,
                tasks = allTasks,
                projectsById = projectsById,
                onSelect = { selected = it },
                onEdit = onEdit,
                onMoveTaskToProject = { moveTaskIds = listOf(it._id) },
            )
            1 -> WeekTimelineView(
                dark = dark,
                weekStart = weekStart,
                selected = selected,
                today = today,
                tasks = allTasks,
                projectsById = projectsById,
                onSelectDay = { selected = it; mode = 2 },
                onEdit = { onEdit(it, null) },
                onReschedule = ::commitTimelineReschedule,
                onCreateAt = { day, minute ->
                    onEdit(-1L, day.atTime(minute / 60, minute % 60).toInstant(desktopZone).toEpochMilliseconds())
                },
                onMoveTaskToProject = { moveTaskIds = listOf(it._id) },
            )
            else -> DayTimelineView(
                dark = dark,
                day = selected,
                tasks = allTasks,
                projectsById = projectsById,
                onEdit = { onEdit(it, null) },
                onReschedule = ::commitTimelineReschedule,
                onCreateAt = { day, minute ->
                    onEdit(-1L, day.atTime(minute / 60, minute % 60).toInstant(desktopZone).toEpochMilliseconds())
                },
                onMoveTaskToProject = { moveTaskIds = listOf(it._id) },
            )
        }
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
            },
        )
    }
}

@Composable
private fun MonthSplitView(
    dark: Boolean,
    today: LocalDate,
    selected: LocalDate,
    tasks: List<Tasks>,
    projectsById: Map<Long, Projects>,
    onSelect: (LocalDate) -> Unit,
    onEdit: (Long, Long?) -> Unit,
    onMoveTaskToProject: (Tasks) -> Unit,
) {
    val db = DesktopApp.db
    val year = selected.year
    val month = selected.month.number
    Row(Modifier.fillMaxSize()) {
        // 左侧：月历网格
        Surface(
            modifier = Modifier.weight(1.15f).fillMaxHeight().padding(end = 16.dp),
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                val first = LocalDate(year, month, 1)
                val gridStart = first.minus(DatePeriod(days = first.dayOfWeek.ordinal))
                val cells = remember(year, month) { (0 until 42).map { gridStart.plus(DatePeriod(days = it)) } }
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                        Text(it, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
                    }
                }
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (week in 0 until 6) {
                        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            cells.subList(week * 7, week * 7 + 7).forEach { day ->
                                val dayTasks = remember(day, tasks) { tasksOverlapping(tasks, day) }
                                val isSelected = day == selected
                                val dayInteraction = remember(day) { MutableInteractionSource() }
                                val dayHovered by dayInteraction.collectIsHoveredAsState()
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                        .clip(RoundedCornerShape(DesignTokens.card))
                                        .background(
                                            when {
                                                isSelected -> Pal.selectedBgColor(dark)
                                                dayHovered -> MaterialTheme.colorScheme.surfaceContainerHigh
                                                else -> Color.Transparent
                                            }
                                        )
                                        .then(
                                            if (isSelected) Modifier.border(1.dp, Pal.selectedTextColor(dark).copy(alpha = 0.65f), RoundedCornerShape(DesignTokens.card))
                                            else Modifier
                                        )
                                        .hoverable(dayInteraction)
                                        .clickable { onSelect(day) },
                                ) {
                                    Text(
                                        "${day.day}",
                                        fontSize = 13.sp,
                                        fontWeight = if (day == today || isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = when {
                                            day == today -> Pal.todayTimeColor(dark)
                                            isSelected -> Pal.selectedTextColor(dark)
                                            day.month.number != month -> MaterialTheme.colorScheme.outline
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        dayTasks.take(3).forEach { t ->
                                            Box(Modifier.size(5.dp).background(Pal.priorityRing(t.priority, dark), CircleShape))
                                        }
                                        if (dayTasks.size > 3) Text("+${dayTasks.size - 3}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 右侧：选中日任务列表
        Surface(
            modifier = Modifier.weight(0.85f).fillMaxHeight(),
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        dateHead(selected.atStartOfDayIn(desktopZone).toEpochMilliseconds()),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        onEdit(-1L, TaskTime.defaultDateDueMillis(selected, desktopZone))
                    }) {
                        Icon(Icons.Filled.Add, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("添加这一天的待办", fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                val dayList = remember(selected, tasks) { tasksOverlapping(tasks, selected) }
                    .sortedWith(compareByDescending<Tasks> { it.priority }.thenBy { it.due!! })
                val dayListState = rememberLazyListState()
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = dayListState,
                        modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(dayList.size, key = { "c-${dayList[it]._id}" }) { i ->
                            val t = dayList[i]
                            val done = t.done != 0L
                            var rowMenuOpen by remember(t._id) { mutableStateOf(false) }
                            val rowProject = t.project_id?.let { projectsById[it] }
                            Box {
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    modifier = Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(DesignTokens.button))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .pointerInput(t._id) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) rowMenuOpen = true
                                                }
                                            }
                                        }
                                        .clickable { onEdit(t._id, null) }
                                        .padding(vertical = 10.dp, horizontal = 10.dp),
                                ) {
                                    Checkbox(
                                        checked = done,
                                        onCheckedChange = { checked ->
                                            val now = System.currentTimeMillis()
                                            if (checked) {
                                                db.yiqi.tasksQueries.markCompleted(now, now, t._id)
                                            } else {
                                                db.yiqi.tasksQueries.unmarkTask(now, t._id)
                                            }
                                            DesktopApp.bump()
                                        },
                                        modifier = Modifier.size(18.dp).padding(top = 1.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            t.title,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            textDecoration = if (done) TextDecoration.LineThrough else null,
                                            color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (rowProject != null) {
                                            val tint = projectTint(rowProject, dark)
                                            val projectText = Pal.projectTextTint(
                                                Color(rowProject.color.toInt()), dark,
                                                softBg = MaterialTheme.colorScheme.surfaceContainerLow,
                                            )
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                                                Box(Modifier.size(7.dp).clip(CircleShape).background(tint))
                                                Spacer(Modifier.width(4.dp))
                                                Text(rowProject.title, fontSize = 12.sp, color = projectText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    val nowMs = System.currentTimeMillis()
                                    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
                                    val badge = formatTaskTimeBadge(
                                        TaskTime.classify(done, t.due, t.end, desktopZone, nowMs),
                                        t.due,
                                        t.end,
                                        todayDate,
                                        desktopZone,
                                    )
                                    Text(
                                        badge.text,
                                        fontSize = 12.sp,
                                        color = when (badge.tone) {
                                            TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                            TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                            TaskTimeBadgeTone.ACCENT -> MaterialTheme.colorScheme.primary
                                            TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
                                        },
                                        maxLines = 1,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                                DesktopContextMenu(expanded = rowMenuOpen, offset = DpOffset(80.dp, 0.dp), onDismissRequest = { rowMenuOpen = false }) {
                                    DesktopMenuItem("编辑待办", Icons.Filled.Edit) { rowMenuOpen = false; onEdit(t._id, null) }
                                    DesktopMenuItem("移至项目…", Icons.Filled.Add) { rowMenuOpen = false; onMoveTaskToProject(t) }
                                }
                            }
                        }
                        if (dayList.isEmpty()) {
                            item { EmptyMascotState("这一天还没有待办", kind = DomainKind.TASK) }
                        }
                    }
                    DesktopVerticalScrollbar(dayListState)
                }
            }
        }
    }
}

/* ---------------- 周 / 日时间轴（支持鼠标拖拽整体平移与底边调时长） ---------------- */

private data class DesktopTBlock(
    val task: Tasks,
    val start: Int,
    val actualEnd: Int?,
    val visualEnd: Int,
    val lane: Int,
    val lanes: Int,
    /** 周视图把同一时段的多条任务收拢成一张「N 项待办」卡片时的数量。 */
    val groupCount: Int = 1,
    val continuedFromPrev: Boolean = false,
    val continuedToNext: Boolean = false,
)

private const val DAY_MINUTES = TimelineDragMath.DAY_MINUTES
private const val MIN_BLOCK_MINUTES = 36
private val timelineHourHeight = 58.dp
private val timeGutter = 50.dp

private fun dayStartMillis(day: LocalDate): Long =
    day.atStartOfDayIn(desktopZone).toEpochMilliseconds()

private fun dayEndMillis(day: LocalDate): Long =
    day.plus(DatePeriod(days = 1)).atStartOfDayIn(desktopZone).toEpochMilliseconds()

/** 跨天任务在开始日和延续日都要出现在日历里。 */
private fun tasksOverlapping(tasks: List<Tasks>, day: LocalDate): List<Tasks> {
    val start = dayStartMillis(day)
    val end = dayEndMillis(day)
    return tasks.filter { task ->
        val due = task.due ?: return@filter false
        val taskEnd = task.end?.takeIf { it > 0L }
        when {
            due >= end -> false
            taskEnd == null -> due >= start
            else -> taskEnd > start
        }
    }
}

private fun minOfDay(millis: Long): Int {
    val t = local(millis)
    return t.hour * 60 + t.minute
}

private fun layoutBlocks(tasks: List<Tasks>, day: LocalDate, groupOverlaps: Boolean = false): List<DesktopTBlock> {
    data class RawItem(
        val task: Tasks,
        val start: Int,
        val actualEnd: Int?,
        val visualEnd: Int,
        val continuedFromPrev: Boolean,
        val continuedToNext: Boolean,
    )

    val dayStart = dayStartMillis(day)
    val dayEnd = dayEndMillis(day)
    val items = tasks.mapNotNull { task ->
        val due = task.due ?: return@mapNotNull null
        if (due >= dayEnd) return@mapNotNull null
        val taskEnd = task.end?.takeIf { it > 0L }
        if (taskEnd != null && taskEnd <= dayStart) return@mapNotNull null
        val minute = if (due <= dayStart) 0 else minOfDay(due)
        val endMinute = when {
            taskEnd == null -> null
            taskEnd >= dayEnd -> DAY_MINUTES
            else -> minOfDay(taskEnd)
        }
        val visualEnd = maxOf(endMinute ?: minute, minute + MIN_BLOCK_MINUTES)
        RawItem(
            task = task,
            start = minute,
            actualEnd = endMinute,
            visualEnd = visualEnd,
            continuedFromPrev = due < dayStart,
            continuedToNext = taskEnd != null && taskEnd > dayEnd,
        )
    }.sortedBy { it.start }
    val out = mutableListOf<DesktopTBlock>()
    var i = 0
    while (i < items.size) {
        var j = i
        var clusterEnd = items[i].visualEnd
        while (j + 1 < items.size && items[j + 1].start < clusterEnd) {
            j++
            clusterEnd = maxOf(clusterEnd, items[j].visualEnd)
        }
        val cluster = items.subList(i, j + 1)
        // 周视图列宽有限：同一时段多条任务收拢为一张可读卡片，避免 3 条并排截断成「的即…」
        if (groupOverlaps && cluster.size > 1) {
            val first = cluster.minByOrNull { it.start } ?: cluster.first()
            out.add(
                DesktopTBlock(
                    first.task,
                    cluster.minOf { it.start },
                    null,
                    clusterEnd,
                    0,
                    1,
                    cluster.size,
                    first.continuedFromPrev,
                    first.continuedToNext,
                )
            )
            i = j + 1
            continue
        }
        val laneEnds = mutableListOf<Int>()
        val assigned = mutableListOf<Int>()
        for (item in cluster) {
            var lane = laneEnds.indexOfFirst { it <= item.start }
            if (lane == -1) { lane = laneEnds.size; laneEnds.add(item.visualEnd) } else laneEnds[lane] = item.visualEnd
            assigned.add(lane)
        }
        val lanes = laneEnds.size
        cluster.forEachIndexed { k, item ->
            out.add(
                DesktopTBlock(
                    item.task,
                    item.start,
                    item.actualEnd,
                    item.visualEnd,
                    assigned[k],
                    lanes,
                    continuedFromPrev = item.continuedFromPrev,
                    continuedToNext = item.continuedToNext,
                )
            )
        }
        i = j + 1
    }
    return out
}

@Composable
private fun WeekTimelineView(
    dark: Boolean,
    weekStart: LocalDate,
    selected: LocalDate,
    today: LocalDate,
    tasks: List<Tasks>,
    projectsById: Map<Long, Projects>,
    onSelectDay: (LocalDate) -> Unit,
    onEdit: (Long) -> Unit,
    onReschedule: (Tasks, LocalDate, Int, Int?, Boolean) -> Unit,
    onCreateAt: (LocalDate, Int) -> Unit,
    onMoveTaskToProject: (Tasks) -> Unit,
) {
    val days = remember(weekStart) { (0..6).map { weekStart.plus(DatePeriod(days = it)) } }
    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(DesignTokens.panel),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = timeGutter, end = 12.dp, bottom = 6.dp)) {
                days.forEach { d ->
                    val scheme = MaterialTheme.colorScheme
                    val isToday = d == today
                    val isSel = d == selected
                    Column(
                        Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(DesignTokens.button))
                            .background(
                                when {
                                    isToday -> Pal.selectedBgColor(dark)
                                    isSel -> scheme.surfaceContainerHigh
                                    else -> Color.Transparent
                                }
                            )
                            .clickable { onSelectDay(d) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text("一二三四五六日"[d.dayOfWeek.ordinal].toString(), fontSize = 12.sp, color = scheme.onSurfaceVariant)
                        Text(
                            "${d.month.number}/${d.day}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                isToday -> Pal.todayTimeColor(dark)
                                isSel -> Pal.selectedTextColor(dark)
                                else -> scheme.onSurface
                            },
                        )
                    }
                }
            }
            val tasksByDay = remember(days, tasks) { days.map { tasksOverlapping(tasks, it) } }
            TimelineGrid(
                dark = dark,
                days = days,
                tasksByDate = tasksByDay,
                modifier = Modifier.weight(1f),
                groupOverlaps = true,
                onOpenGroup = onSelectDay,
                onEdit = onEdit,
                onReschedule = onReschedule,
                onCreateAt = onCreateAt,
                projectsById = projectsById,
                onMoveTaskToProject = onMoveTaskToProject,
            )
        }
    }
}

@Composable
private fun DayTimelineView(
    dark: Boolean,
    day: LocalDate,
    tasks: List<Tasks>,
    projectsById: Map<Long, Projects>,
    onEdit: (Long) -> Unit,
    onReschedule: (Tasks, LocalDate, Int, Int?, Boolean) -> Unit,
    onCreateAt: (LocalDate, Int) -> Unit,
    onMoveTaskToProject: (Tasks) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(DesignTokens.panel),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Text(
                dateHead(day.atStartOfDayIn(desktopZone).toEpochMilliseconds()),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            val dayTasks = remember(day, tasks) { tasksOverlapping(tasks, day) }
            TimelineGrid(
                dark = dark,
                days = listOf(day),
                tasksByDate = listOf(dayTasks),
                modifier = Modifier.weight(1f),
                onEdit = onEdit,
                onReschedule = onReschedule,
                onCreateAt = onCreateAt,
                projectsById = projectsById,
                onMoveTaskToProject = onMoveTaskToProject,
            )
        }
    }
}

@Composable
private fun TimelineGrid(
    dark: Boolean,
    days: List<LocalDate>,
    tasksByDate: List<List<Tasks>>,
    modifier: Modifier,
    groupOverlaps: Boolean = false,
    onOpenGroup: (LocalDate) -> Unit = {},
    onEdit: (Long) -> Unit,
    onReschedule: (Tasks, LocalDate, Int, Int?, Boolean) -> Unit,
    onCreateAt: (LocalDate, Int) -> Unit,
    projectsById: Map<Long, Projects> = emptyMap(),
    onMoveTaskToProject: (Tasks) -> Unit = {},
) {
    val scroll = rememberScrollState()
    val pxPerMin = with(LocalDensity.current) { timelineHourHeight.toPx() } / 60f
    fun endMinuteOf(task: Tasks, day: LocalDate): Int? = task.due?.let { due ->
        val dayStart = dayStartMillis(day)
        val dayEnd = dayEndMillis(day)
        val start = if (due <= dayStart) 0 else minOfDay(due)
        val taskEnd = task.end?.takeIf { it > 0L }
        val actualEnd = when {
            taskEnd == null -> null
            taskEnd >= dayEnd -> DAY_MINUTES
            else -> minOfDay(taskEnd)
        }
        maxOf(actualEnd ?: start, start + MIN_BLOCK_MINUTES)
    }
    val earliest = days.indices.flatMap { idx ->
        val day = days[idx]
        val dayStart = dayStartMillis(day)
        tasksByDate[idx].mapNotNull { t -> t.due?.let { if (it <= dayStart) 0 else minOfDay(it) } }
    }.minOrNull()
    val latestEnd = days.indices.flatMap { idx ->
        tasksByDate[idx].mapNotNull { t -> endMinuteOf(t, days[idx]) }
    }.maxOrNull()
    val singleDay = tasksByDate.size == 1
    val scheme = MaterialTheme.colorScheme
    val grid = scheme.outlineVariant.copy(alpha = 0.85f)
    val hourTextColor = scheme.onSurfaceVariant
    val todayLocal = remember(days) { local(System.currentTimeMillis()).date }
    // 时间轴展示 00:00~24:00，底部再留 1 小时余量，避免 23:30 的任务贴底或被裁切
    val totalHours = 24
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val viewportMinutes = with(LocalDensity.current) { maxHeight.toPx() } / pxPerMin
        LaunchedEffect(days, pxPerMin, viewportMinutes, earliest, latestEnd) {
            val first = earliest ?: 8 * 60
            val latest = latestEnd ?: (first + 60)
            val target = if (latest + 30 > first + viewportMinutes) {
                latest + 45 - viewportMinutes
            } else {
                (first - 45).toFloat()
            }
            scroll.scrollTo((target.coerceAtLeast(0f) * pxPerMin).toInt())
        }
        Box(Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp)) {
            Column(Modifier.fillMaxWidth()) {
                repeat(totalHours + 1) { hour ->
                    Row(Modifier.fillMaxWidth().height(timelineHourHeight)) {
                        Text(
                            "%02d:00".format(hour),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = hourTextColor,
                            modifier = Modifier.width(timeGutter).padding(start = 4.dp, top = 2.dp),
                        )
                        HorizontalDivider(color = grid)
                    }
                }
            }
            val gridHeight = timelineHourHeight * (totalHours + 1)
            Row(Modifier.fillMaxWidth().height(gridHeight).padding(start = timeGutter, end = 4.dp)) {
                tasksByDate.forEachIndexed { colIdx, tasks ->
                    val day = days[colIdx]
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                        // 空白时段点击：按 15 分钟对齐快速新建
                        Box(
                            Modifier.fillMaxSize().pointerInput(day) {
                                detectTapGestures { pos ->
                                    val raw = (pos.y / pxPerMin).toInt()
                                    val step = TimelineDragMath.STEP_MINUTES
                                    val minute = ((raw / step) * step)
                                        .coerceIn(0, DAY_MINUTES - step)
                                    onCreateAt(day, minute)
                                }
                            },
                        )
                        Box(Modifier.width(1.dp).fillMaxHeight().background(grid))
                        val blocks = remember(tasks, day, groupOverlaps) { layoutBlocks(tasks, day, groupOverlaps) }
                        val laneWidth = maxWidth
                        blocks.forEach { block ->
                            TimelineCard(
                                dark = dark,
                                block = block,
                                day = day,
                                width = laneWidth / block.lanes,
                                pxPerMin = pxPerMin,
                                singleDay = singleDay,
                                onOpenGroup = { onOpenGroup(day) },
                                onEdit = onEdit,
                                onReschedule = onReschedule,
                                project = task_projectOf(block.task, projectsById),
                                onMoveTaskToProject = { onMoveTaskToProject(block.task) },
                            )
                        }
                        if (day == todayLocal) {
                            val nowMinute = minOfDay(System.currentTimeMillis()).coerceIn(0, DAY_MINUTES)
                            val lineY = with(LocalDensity.current) { (nowMinute * pxPerMin).toDp() }
                            Box(
                                Modifier
                                    .offset(y = lineY)
                                    .fillMaxWidth()
                                    .height(1.5.dp)
                                    .background(Pal.todayTimeColor(dark)),
                            )
                        }
                    }
                }
            }
        }
        DesktopVerticalScrollbar(scroll)
    }
}

@Composable
private fun task_projectOf(task: Tasks, projectsById: Map<Long, Projects>): Projects? =
    task.project_id?.let { projectsById[it] }

@Composable
private fun TimelineCard(
    dark: Boolean,
    block: DesktopTBlock,
    day: LocalDate,
    width: Dp,
    pxPerMin: Float,
    singleDay: Boolean,
    onOpenGroup: () -> Unit = {},
    onEdit: (Long) -> Unit,
    onReschedule: (Tasks, LocalDate, Int, Int?, Boolean) -> Unit,
    project: Projects? = null,
    onMoveTaskToProject: () -> Unit = {},
) {
    val task = block.task
    var cardMenuOpen by remember(task._id) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val priorityColor = Pal.priorityColor(task.priority, dark)
    val shape = RoundedCornerShape(DesignTokens.chip)
    val large = singleDay && width >= 120.dp

    // 0 = 空闲，1 = 整体上下平移，2 = 底部边缘调整时长
    var dragMode by remember(task._id, task.due, task.end) { mutableIntStateOf(0) }
    var dragDeltaPx by remember(task._id, task.due, task.end) { mutableFloatStateOf(0f) }

    val previewRange = when (dragMode) {
        1 -> TimelineDragMath.moveRange(block.start, block.actualEnd, dragDeltaPx, pxPerMin)
        2 -> TimelineDragMath.resizeEnd(block.start, block.actualEnd, defaultDurationMinutes = 45, deltaPx = dragDeltaPx, pxPerMin = pxPerMin)
        else -> TimelineDragMath.RangeMinutes(block.start, block.actualEnd)
    }
    val isDragging = dragMode != 0

    val displayStartMin = previewRange.startMinute
    val displayVisualEndMin = if (dragMode == 2 && previewRange.endMinute != null) {
        maxOf(previewRange.endMinute!!, displayStartMin + 24)
    } else {
        maxOf(previewRange.endMinute ?: displayStartMin, displayStartMin + MIN_BLOCK_MINUTES)
    }

    val fill = priorityColor.copy(
        alpha = when {
            isDragging -> 0.42f
            task.done != 0L -> 0.14f
            singleDay -> 0.25f
            else -> 0.34f
        },
    ).compositeOver(scheme.surface)
    val edge = priorityColor.copy(alpha = if (task.done != 0L) 0.5f else 1f)
    val borderColor = if (isDragging) scheme.primary else edge.copy(alpha = edge.alpha * 0.65f)

    val timeLabel = TimelineDragMath.formatMinutes(previewRange.startMinute) +
        (previewRange.endMinute?.let { " – ${TimelineDragMath.formatMinutes(it)}" } ?: "")
    val nowMs = System.currentTimeMillis()
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
    val timeStatus = TaskTime.classify(task.done != 0L, task.due, task.end, desktopZone, nowMs)
    val timeBadge = formatTaskTimeBadge(timeStatus, task.due, task.end, todayDate, desktopZone)

    val moveCursor = remember { PointerIcon(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)) }
    val resizeCursor = remember { PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)) }
    val canDrag = !block.continuedFromPrev

    Box(
        Modifier
            .zIndex(if (isDragging) 10f else 0f)
            .offset(x = width * block.lane, y = timelineHourHeight * (displayStartMin / 60f))
            .width(width)
            .height(timelineHourHeight * ((displayVisualEndMin - displayStartMin) / 60f))
            .padding(horizontal = if (singleDay) 3.dp else 2.dp, vertical = 1.dp)
            .clip(shape)
            .background(fill)
            .border(if (isDragging) 2.dp else 1.dp, borderColor, shape)
            .then(if (canDrag) Modifier.pointerHoverIcon(moveCursor) else Modifier)
            .then(
                if (canDrag) {
                    Modifier.pointerInput(task._id, block.start, block.actualEnd, pxPerMin) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                dragMode = 1
                                dragDeltaPx = 0f
                            },
                            onDragCancel = {
                                dragMode = 0
                                dragDeltaPx = 0f
                            },
                            onDragEnd = {
                                val result = TimelineDragMath.moveRange(block.start, block.actualEnd, dragDeltaPx, pxPerMin)
                                dragMode = 0
                                dragDeltaPx = 0f
                                if (result.startMinute != block.start || result.endMinute != block.actualEnd) {
                                    onReschedule(task, day, result.startMinute, result.endMinute, true)
                                }
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dragDeltaPx += dragAmount
                            },
                        )
                    }
                } else Modifier
            )
            .pointerInput(task._id) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) cardMenuOpen = true
                    }
                }
            }
            .clickable {
                if (!isDragging) {
                    if (block.groupCount > 1) onOpenGroup() else onEdit(task._id)
                }
            },
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(edge))
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = if (large) 10.dp else 6.dp, end = 4.dp, top = 3.dp, bottom = 7.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            if (block.continuedFromPrev) {
                Text(
                    "↳ 昨日续接",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.primary,
                    maxLines = 1,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (task.done != 0L && block.groupCount <= 1) {
                    Box(
                        Modifier.size(12.dp).clip(CircleShape).background(Pal.successColor(dark)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            "已完成",
                            Modifier.size(9.dp),
                            tint = Pal.onAccent(Pal.successColor(dark)),
                        )
                    }
                }
                Text(
                    if (block.groupCount > 1) {
                        "${block.groupCount} 项 · ${TimelineDragMath.formatMinutes(block.start)}"
                    } else {
                        task.title
                    },
                    fontSize = if (large) 13.sp else 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (task.done != 0L) scheme.onSurfaceVariant else scheme.onSurface,
                    textDecoration = if (task.done != 0L) TextDecoration.LineThrough else null,
                    maxLines = if (large || isDragging) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (project != null && block.groupCount <= 1) {
                val tint = projectTint(project, dark)
                // 项目名位于优先级色与卡片表面合成的真实背景上：按最终 fill 计算 4.5:1+
                val projectText = Pal.projectTextTint(Color(project.color.toInt()), dark, softBg = fill)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(tint))
                    Spacer(Modifier.width(3.dp))
                    Text(project.title, fontSize = 12.sp, color = projectText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val statusTag = when (timeStatus) {
                TaskTime.TaskTimeStatus.OVERDUE_PAST_DAY -> "逾期"
                TaskTime.TaskTimeStatus.TODAY_PAST -> "已过"
                TaskTime.TaskTimeStatus.IN_PROGRESS -> "进行中"
                else -> null
            }
            if (large || isDragging) {
                Text(
                    if (block.groupCount > 1) {
                        "点击查看当天全部"
                    } else if (isDragging) {
                        timeLabel
                    } else {
                        timeBadge.text
                    },
                    fontSize = 12.sp,
                    fontWeight = if (isDragging || statusTag != null) FontWeight.SemiBold else FontWeight.Normal,
                    color = when {
                        isDragging -> scheme.primary
                        timeBadge.tone == TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                        timeBadge.tone == TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                        timeBadge.tone == TaskTimeBadgeTone.ACCENT -> scheme.primary
                        else -> scheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (block.groupCount <= 1 && !isDragging && statusTag != null) {
                Text(
                    timeBadge.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = when (timeBadge.tone) {
                        TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                        TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                        TaskTimeBadgeTone.ACCENT -> scheme.primary
                        else -> scheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 底部 8dp 边缘拖拽手柄：独立调整结束时间（时长），保持开始时间不变
        if (canDrag) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(8.dp)
                    .pointerHoverIcon(resizeCursor)
                    .pointerInput(task._id, block.start, block.actualEnd, pxPerMin) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                dragMode = 2
                                dragDeltaPx = 0f
                            },
                            onDragCancel = {
                                dragMode = 0
                                dragDeltaPx = 0f
                            },
                            onDragEnd = {
                                val result = TimelineDragMath.resizeEnd(
                                    origStartMinute = block.start,
                                    origEndMinute = block.actualEnd,
                                    defaultDurationMinutes = 45,
                                    deltaPx = dragDeltaPx,
                                    pxPerMin = pxPerMin,
                                )
                                dragMode = 0
                                dragDeltaPx = 0f
                                if (result.endMinute != block.actualEnd) {
                                    onReschedule(task, day, result.startMinute, result.endMinute, false)
                                }
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dragDeltaPx += dragAmount
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(24.dp)
                        .height(2.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (dragMode == 2) scheme.primary
                            else edge.copy(alpha = 0.45f),
                        ),
                )
            }
        }
        DesktopContextMenu(expanded = cardMenuOpen, offset = DpOffset(12.dp, 12.dp), onDismissRequest = { cardMenuOpen = false }) {
            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { cardMenuOpen = false; onEdit(task._id) }
            DesktopMenuItem("移至项目…", Icons.Filled.Add) { cardMenuOpen = false; onMoveTaskToProject() }
        }
    }
}
