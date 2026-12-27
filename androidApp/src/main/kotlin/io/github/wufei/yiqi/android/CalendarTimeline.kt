package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.wufei.yiqi.core.TimelineDragMath
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.number
import kotlinx.datetime.plus

/** 时间轴块：原始起止分钟 + 视觉块起止分钟 + 重叠簇内贪心分列；fromPrev 标记跨天延续块。 */
private data class TBlock(
    val task: Tasks,
    val origStart: Int,
    val origEnd: Int?,
    val start: Int,
    val end: Int,
    val lane: Int,
    val lanes: Int,
    val fromPrev: Boolean = false,
)

private fun minOfDay(millis: Long): Int {
    val t = Ui.local(millis)
    return t.hour * 60 + t.minute
}

private const val DAY_MINUTES = TimelineDragMath.DAY_MINUTES
private const val MIN_BLOCK_MINUTES = 48

private fun layoutBlocks(tasks: List<Tasks>, day: LocalDate): List<TBlock> {
    data class Raw(val task: Tasks, val origStart: Int, val origEnd: Int?, val visualEnd: Int, val fromPrev: Boolean)
    val dayStart = day.atStartOfDayIn(Ui.zone).toEpochMilliseconds()
    val nextDay = day.plus(DatePeriod(days = 1)).atStartOfDayIn(Ui.zone).toEpochMilliseconds()
    val items = tasks.mapNotNull { task ->
        val due = task.due ?: return@mapNotNull null
        // 跨天延续日：块从 00:00 起；原开始时刻属于之前的日期，不参与当日定位
        val fromPrev = due < dayStart
        val minute = if (fromPrev) 0 else minOfDay(due)
        val endMinute = task.end?.takeIf { it > 0L }?.let { if (it >= nextDay) DAY_MINUTES else minOfDay(it) }
        val visualEnd = maxOf(endMinute ?: minute, minute + MIN_BLOCK_MINUTES)
        Raw(task, minute, endMinute, visualEnd, fromPrev)
    }.sortedBy { it.origStart }
    val out = mutableListOf<TBlock>()
    var i = 0
    while (i < items.size) {
        var j = i
        var clusterEnd = items[i].visualEnd
        while (j + 1 < items.size && items[j + 1].origStart < clusterEnd) {
            j++
            clusterEnd = maxOf(clusterEnd, items[j].visualEnd)
        }
        val cluster = items.subList(i, j + 1)
        val laneEnds = mutableListOf<Int>()
        val assigned = mutableListOf<Int>()
        for (raw in cluster) {
            var lane = laneEnds.indexOfFirst { it <= raw.origStart }
            if (lane == -1) { lane = laneEnds.size; laneEnds.add(raw.visualEnd) } else laneEnds[lane] = raw.visualEnd
            assigned.add(lane)
        }
        val lanes = laneEnds.size
        cluster.forEachIndexed { k, raw ->
            out.add(TBlock(raw.task, raw.origStart, raw.origEnd, raw.origStart, raw.visualEnd, assigned[k], lanes, raw.fromPrev))
        }
        i = j + 1
    }
    return out
}

private val timelineHourHeight = 64.dp
private val timeGutter = 46.dp

@Composable
private fun Timeline(
    days: List<LocalDate>,
    tasksByDate: List<List<Tasks>>,
    subCountsByTask: Map<Long, Pair<Int, Int>>,
    modifier: Modifier,
    onReschedule: (Tasks, LocalDate, Int, Int?) -> Unit,
    onEdit: (Long) -> Unit,
) {
    val scroll = rememberScrollState()
    val pxPerMin = with(LocalDensity.current) { timelineHourHeight.toPx() } / 60f
    val earliest = days.zip(tasksByDate).mapNotNull { (day, tasks) ->
        val dayStart = day.atStartOfDayIn(Ui.zone).toEpochMilliseconds()
        tasks.minOfOrNull { t ->
            val due = t.due ?: return@minOfOrNull DAY_MINUTES
            if (due < dayStart) 0 else minOfDay(due)
        }?.takeIf { it < DAY_MINUTES }
    }.minOrNull()
    // 仅在切换日期范围时自动滚到首个任务，避免拖拽改时后视图跳回
    LaunchedEffect(days, pxPerMin) {
        val first = earliest ?: 9 * 60
        scroll.scrollTo(((first - 45).coerceAtLeast(0) * pxPerMin).toInt())
    }
    val singleDay = tasksByDate.size == 1
    val scheme = MaterialTheme.colorScheme
    // 浅色奶油底上小时分隔线需更高不透明度才能看清（原先 0.30/0.18 几乎隐形）
    val gridLine = scheme.outlineVariant.copy(alpha = 0.60f)
    val gridVertical = scheme.outlineVariant.copy(alpha = 0.35f)
    val today = Ui.local(System.currentTimeMillis()).date
    var nowMinute by remember { mutableIntStateOf(minOfDay(System.currentTimeMillis())) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMinute = minOfDay(System.currentTimeMillis())
            kotlinx.coroutines.delay(30_000)
        }
    }
    Box(modifier.fillMaxWidth().verticalScroll(scroll)) {
        // 背景横向网格线：只画线，避免与左侧刻度各画一套导致错位/重复
        Column(Modifier.fillMaxWidth()) {
            repeat(24) {
                Row(Modifier.fillMaxWidth().height(timelineHourHeight)) {
                    Box(Modifier.width(timeGutter))
                    HorizontalDivider(color = gridLine, thickness = 0.6.dp)
                }
            }
        }
        val gridHeight = timelineHourHeight * (24 + MIN_BLOCK_MINUTES / 60f)
        Row(Modifier.fillMaxWidth().height(gridHeight)) {
            // 刻度与任务列放进同一行布局：每格严格一一对齐，且只绘制一次
            Column(Modifier.width(timeGutter)) {
                repeat(24) { hour ->
                    Text(
                        "%02d:00".format(hour),
                        fontSize = 10.5.sp,
                        color = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.height(timelineHourHeight).padding(start = 6.dp),
                    )
                }
            }
            Row(Modifier.weight(1f).fillMaxHeight().padding(end = 10.dp)) {
                tasksByDate.forEachIndexed { colIdx, tasks ->
                    val day = days.getOrElse(colIdx) { Ui.local(System.currentTimeMillis()).date }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                        Box(Modifier.width(0.6.dp).fillMaxHeight().background(gridVertical))
                        // 当日当前时刻横线：轻量但能快速定位「现在」
                        if (day == today && nowMinute in 0 until DAY_MINUTES) {
                            val y = with(LocalDensity.current) { (nowMinute * pxPerMin).toDp() }
                            Box(
                                Modifier.fillMaxWidth().offset(y = y).height(2.dp)
                                    .background(scheme.error.copy(alpha = 0.75f), RoundedCornerShape(1.dp)),
                            )
                        }
                        val blocks = remember(tasks, day) { layoutBlocks(tasks, day) }
                        val laneWidth = maxWidth
                        blocks.forEach { block ->
                            val width = laneWidth / block.lanes
                            TimelineCard(
                                block = block,
                                day = day,
                                width = width,
                                pxPerMin = pxPerMin,
                                singleDay = singleDay,
                                subProgress = subCountsByTask[block.task._id],
                                onReschedule = onReschedule,
                                onEdit = onEdit,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineCard(
    block: TBlock,
    day: LocalDate,
    width: Dp,
    pxPerMin: Float,
    singleDay: Boolean,
    subProgress: Pair<Int, Int>?,
    onReschedule: (Tasks, LocalDate, Int, Int?) -> Unit,
    onEdit: (Long) -> Unit,
) {
    val task = block.task
    val scheme = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val currentOnReschedule by rememberUpdatedState(onReschedule)

    var moveDragging by remember(task._id, task.due, task.end, singleDay) { mutableStateOf(false) }
    var resizeDragging by remember(task._id, task.due, task.end, singleDay) { mutableStateOf(false) }
    var moveDragPx by remember(task._id, task.due, task.end, singleDay) { mutableFloatStateOf(0f) }
    var resizeDragPx by remember(task._id, task.due, task.end, singleDay) { mutableFloatStateOf(0f) }
    var lastSnappedMark by remember(task._id, task.due, task.end, singleDay) { mutableIntStateOf(block.origStart) }

    val previewRange = when {
        moveDragging -> TimelineDragMath.moveRange(
            origStartMinute = block.origStart,
            origEndMinute = block.origEnd,
            deltaPx = moveDragPx,
            pxPerMin = pxPerMin,
        )
        resizeDragging -> TimelineDragMath.resizeEnd(
            origStartMinute = block.origStart,
            origEndMinute = block.origEnd,
            defaultDurationMinutes = 45,
            deltaPx = resizeDragPx,
            pxPerMin = pxPerMin,
        )
        else -> TimelineDragMath.RangeMinutes(block.origStart, block.origEnd)
    }

    val isDragging = moveDragging || resizeDragging
    val displayStart = previewRange.startMinute
    val displayVisualEnd = maxOf(previewRange.endMinute ?: displayStart, displayStart + MIN_BLOCK_MINUTES)
    val displayHeight = timelineHourHeight * ((displayVisualEnd - displayStart) / 60f)

    // 未完成的普通任务用待办天蓝（暖纸底上的中性灰像已完成），中性灰只留给已完成块
    val priorityColor = when {
        task.done != 0L -> Pal.priorityNone
        task.priority == 0L -> Toy.skyLine
        else -> Pal.priority(task.priority)
    }
    val deadline = task.end?.takeIf { it > 0L } ?: task.due ?: 0L
    val missed = task.done == 0L && deadline > 0L && deadline < System.currentTimeMillis()
    val fill = priorityColor.copy(alpha = if (isDragging) 0.48f else if (task.done != 0L) 0.14f else if (singleDay) 0.28f else 0.38f)
        .compositeOver(scheme.surface)
    val edge = priorityColor.copy(alpha = if (task.done != 0L) 0.5f else 1f)
    val shape = RoundedCornerShape(6.dp)
    val large = singleDay && width >= 112.dp
    val timeLabel = TimelineDragMath.formatMinutes(displayStart) +
        (previewRange.endMinute?.let { " – ${TimelineDragMath.formatMinutes(it)}" } ?: "")

    Box(
        Modifier
            .zIndex(if (isDragging) 10f else 0f)
            .offset(x = width * block.lane, y = timelineHourHeight * (displayStart / 60f))
            .width(width)
            .height(displayHeight)
            .padding(horizontal = if (singleDay) 2.dp else 1.dp, vertical = 1.dp)
            .clip(shape)
            .background(fill)
            .border(
                width = if (isDragging) 2.dp else 1.dp,
                color = if (isDragging) scheme.primary else edge.copy(alpha = edge.alpha * 0.65f),
                shape = shape,
            )
            .semantics { contentDescription = "$timeLabel ${task.title}" }
            // 跨天延续块禁用整体拖动：它的 due 属于之前日期，拖拽会把开始时间改写成今日 0 点
            .then(if (singleDay && !block.fromPrev) Modifier.pointerInput(task._id, task.due, task.end, day, pxPerMin) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        moveDragging = true
                        moveDragPx = 0f
                        lastSnappedMark = block.origStart
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragCancel = {
                        moveDragging = false
                        moveDragPx = 0f
                    },
                    onDragEnd = {
                        val finalRange = TimelineDragMath.moveRange(
                            origStartMinute = block.origStart,
                            origEndMinute = block.origEnd,
                            deltaPx = moveDragPx,
                            pxPerMin = pxPerMin,
                        )
                        moveDragging = false
                        moveDragPx = 0f
                        currentOnReschedule(task, day, finalRange.startMinute, finalRange.endMinute)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        moveDragPx += dragAmount.y
                        val next = TimelineDragMath.moveRange(block.origStart, block.origEnd, moveDragPx, pxPerMin).startMinute
                        if (next != lastSnappedMark) {
                            lastSnappedMark = next
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                )
            } else Modifier)
            .clickable { onEdit(task._id) },
    ) {
        Box(Modifier.width(if (singleDay) 3.dp else 2.dp).fillMaxHeight().background(edge))
        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(
                start = if (large) 8.dp else 4.dp,
                end = if (missed && !singleDay) 9.dp else 3.dp,
                top = 3.dp,
                bottom = 10.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                task.title, fontSize = if (large) 13.sp else 10.sp, fontWeight = FontWeight.SemiBold,
                color = if (task.done != 0L) scheme.onSurfaceVariant else scheme.onSurface,
                textDecoration = if (task.done != 0L) TextDecoration.LineThrough else null,
                maxLines = if (large || isDragging) 1 else 2, overflow = TextOverflow.Ellipsis,
                lineHeight = if (large) 16.sp else 12.sp,
            )
            if (large || isDragging) {
                val metaText = (if (missed) "已过 · " else "") + if (large && subProgress != null && subProgress.second > 0) {
                    "$timeLabel · 子任务 ${subProgress.first}/${subProgress.second}"
                } else {
                    timeLabel
                }
                Text(
                    metaText,
                    fontSize = if (large) 11.sp else 9.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = if (isDragging || missed) FontWeight.SemiBold else FontWeight.Normal,
                    color = when {
                        isDragging -> scheme.primary
                        missed -> scheme.error
                        else -> scheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 周/日视图的窄块没有时间副行：未完成且已过截止时间的块右上角点一颗红点。
        if (missed && !singleDay) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp).size(5.dp)
                    .background(scheme.error, CircleShape),
            )
        }

        if (singleDay && !block.fromPrev) {
            // 仅日视图显示底边拖拽手柄：按 15 分钟步进调整结束时间（最短 15 分钟，最晚 24:00）
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(14.dp)
                    .pointerInput(task._id, task.due, task.end, day, pxPerMin) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                resizeDragging = true
                                resizeDragPx = 0f
                                lastSnappedMark = block.origEnd ?: (block.origStart + 45)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDragCancel = {
                                resizeDragging = false
                                resizeDragPx = 0f
                            },
                            onDragEnd = {
                                val finalRange = TimelineDragMath.resizeEnd(
                                    origStartMinute = block.origStart,
                                    origEndMinute = block.origEnd,
                                    defaultDurationMinutes = 45,
                                    deltaPx = resizeDragPx,
                                    pxPerMin = pxPerMin,
                                )
                                resizeDragging = false
                                resizeDragPx = 0f
                                currentOnReschedule(task, day, finalRange.startMinute, finalRange.endMinute)
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                resizeDragPx += dragAmount
                                val next = TimelineDragMath.resizeEnd(block.origStart, block.origEnd, 45, resizeDragPx, pxPerMin).endMinute
                                    ?: block.origStart
                                if (next != lastSnappedMark) {
                                    lastSnappedMark = next
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (displayHeight >= 34.dp) {
                    Box(
                        Modifier
                            .width(if (singleDay) 28.dp else 14.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (resizeDragging) scheme.primary else edge.copy(alpha = 0.55f)),
                    )
                }
            }
        }
    }
}

@Composable
fun WeekView(
    weekStart: LocalDate,
    tasksByDay: Map<LocalDate, List<Tasks>>,
    subCountsByTask: Map<Long, Pair<Int, Int>>,
    onSelectDay: (LocalDate) -> Unit,
    onReschedule: (Tasks, LocalDate, Int, Int?) -> Unit,
    onEdit: (Long) -> Unit,
) {
    val days = remember(weekStart) { (0..6).map { weekStart.plus(DatePeriod(days = it)) } }
    val today = Ui.local(System.currentTimeMillis()).date
    val activeTint = toyKindSolid(ToyKind.SKY)
    val emptyShape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth()) {
        // 表头右侧留出内边距，末列（周日）的选中胶囊不再顶死屏幕右缘；列头之间补小间距
        Row(Modifier.fillMaxWidth().padding(start = timeGutter, end = 10.dp)) {
            days.forEach { d ->
                val scheme = MaterialTheme.colorScheme
                val active = d == today
                Column(
                    Modifier.weight(1f).padding(horizontal = 1.dp).heightIn(min = 46.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (active) activeTint.fill else Color.Transparent)
                        .clickable { onSelectDay(d) }.padding(horizontal = 4.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        "一二三四五六日"[d.dayOfWeek.ordinal].toString(),
                        fontSize = 11.sp,
                        color = if (active) activeTint.content.copy(alpha = 0.82f) else scheme.onSurfaceVariant,
                    )
                    Text(
                        "${d.month.number}/${d.day}",
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        color = if (active) activeTint.content else scheme.onSurface,
                    )
                }
            }
        }
        val tasks = remember(days, tasksByDay) { days.map { tasksByDay[it].orEmpty() } }
        Box(Modifier.weight(1f)) {
            Timeline(days, tasks, subCountsByTask, Modifier.fillMaxSize(), onReschedule, onEdit)
            if (tasks.all { it.isEmpty() }) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.Center)
                        .toyShadow(emptyShape, 2.dp)
                        .clip(emptyShape)
                        // 不透明混色替代 0.92 半透明底：避免 toyShadow 穿透产生接缝
                        .background(
                            Toy.blend(
                                MaterialTheme.colorScheme.surface,
                                MaterialTheme.colorScheme.background,
                                0.92f,
                            ),
                        )
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f), emptyShape)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    YiqiMascot(MascotMood.HAPPY, size = 56.dp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "本周没有安排",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text("给自己留点空白", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
fun DayView(
    day: LocalDate,
    dayTasks: List<Tasks>,
    subCountsByTask: Map<Long, Pair<Int, Int>>,
    onReschedule: (Tasks, LocalDate, Int, Int?) -> Unit,
    onEdit: (Long) -> Unit,
) {
    val emptyShape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f)) {
            Timeline(
                days = remember(day) { listOf(day) },
                tasksByDate = remember(dayTasks) { listOf(dayTasks) },
                subCountsByTask = subCountsByTask,
                modifier = Modifier.fillMaxSize(),
                onReschedule = onReschedule,
                onEdit = onEdit,
            )
            if (dayTasks.isEmpty()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.Center)
                        .toyShadow(emptyShape, 2.dp)
                        .clip(emptyShape)
                        // 不透明混色替代 0.92 半透明底：避免 toyShadow 穿透产生接缝
                        .background(
                            Toy.blend(
                                MaterialTheme.colorScheme.surface,
                                MaterialTheme.colorScheme.background,
                                0.92f,
                            ),
                        )
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f), emptyShape)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    YiqiMascot(MascotMood.HAPPY, size = 56.dp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "这一天还没有任务",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text("点右下角 + 安排一件小事", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}
