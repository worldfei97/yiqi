@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.time.ExperimentalTime

/** 日历页：支持 月（宽屏左右分栏）/ 周（7列时间轴）/ 日（单日时间轴）三态切换。 */
@Composable
fun CalendarPane(dark: Boolean, version: Long, onEdit: (Long, Long?) -> Unit) {
    val today = remember(version) { local(System.currentTimeMillis()).date }
    var mode by remember { mutableIntStateOf(0) } // 0 月 1 周 2 日
    var selected by remember { mutableStateOf(today) }
    val tasks = remember(version) {
        DesktopApp.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
    }
    val byDayActive = remember(tasks) {
        tasks.filter { it.done == 0L && it.due != null }.groupBy { local(it.due!!).date }
    }
    val byDayAll = remember(tasks) {
        tasks.filter { it.due != null }.groupBy { local(it.due!!).date }
    }

    val weekStart = remember(selected) {
        selected.minus(DatePeriod(days = selected.dayOfWeek.ordinal))
    }

    Column(Modifier.fillMaxSize().padding(20.dp)) {
        // 顶部控制栏
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("日历", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(16.dp))
            SingleChoiceSegmentedButtonRow(Modifier.width(168.dp)) {
                listOf("月", "周", "日").forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = mode == idx,
                        onClick = { mode = idx },
                        icon = {},
                        shape = SegmentedButtonDefaults.itemShape(idx, 3),
                    ) { Text(label, fontSize = 12.sp) }
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                selected = when (mode) {
                    0 -> selected.minus(DatePeriod(months = 1))
                    1 -> selected.minus(DatePeriod(days = 7))
                    else -> selected.minus(DatePeriod(days = 1))
                }
            }) { Text("‹") }
            val rangeTitle = when (mode) {
                0 -> "${selected.year} 年 ${selected.month.number} 月"
                1 -> {
                    val end = weekStart.plus(DatePeriod(days = 6))
                    "${weekStart.month.number}/${weekStart.day} – ${end.month.number}/${end.day}"
                }
                else -> "${selected.year} 年 ${selected.month.number} 月 ${selected.day} 日"
            }
            Text(rangeTitle, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            TextButton(onClick = {
                selected = when (mode) {
                    0 -> selected.plus(DatePeriod(months = 1))
                    1 -> selected.plus(DatePeriod(days = 7))
                    else -> selected.plus(DatePeriod(days = 1))
                }
            }) { Text("›") }
            TextButton(onClick = { selected = today }) { Text("今天") }
            TextButton(onClick = {
                onEdit(-1L, selected.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds())
            }) {
                Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("新建")
            }
        }
        Spacer(Modifier.height(12.dp))

        when (mode) {
            0 -> MonthSplitView(
                dark = dark,
                today = today,
                selected = selected,
                byDay = byDayActive,
                onSelect = { selected = it },
                onEdit = onEdit,
            )
            1 -> WeekTimelineView(
                weekStart = weekStart,
                selected = selected,
                today = today,
                tasksByDay = byDayAll,
                onSelectDay = { selected = it; mode = 2 },
                onEdit = { onEdit(it, null) },
            )
            else -> DayTimelineView(
                day = selected,
                tasks = byDayAll[selected].orEmpty(),
                onEdit = { onEdit(it, null) },
            )
        }
    }
}

@Composable
private fun MonthSplitView(
    dark: Boolean,
    today: LocalDate,
    selected: LocalDate,
    byDay: Map<LocalDate, List<Tasks>>,
    onSelect: (LocalDate) -> Unit,
    onEdit: (Long, Long?) -> Unit,
) {
    val year = selected.year
    val month = selected.month.number
    Row(Modifier.fillMaxSize()) {
        // 左侧：月历网格
        Surface(
            modifier = Modifier.weight(1.15f).fillMaxHeight().padding(end = 16.dp),
            shape = RoundedCornerShape(18.dp),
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
                                val dayTasks = byDay[day].orEmpty()
                                val isSelected = day == selected
                                val dayInteraction = remember(day) { MutableInteractionSource() }
                                val dayHovered by dayInteraction.collectIsHoveredAsState()
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            when {
                                                isSelected -> Pal.accent.copy(alpha = 0.14f)
                                                dayHovered -> MaterialTheme.colorScheme.surfaceContainerHigh
                                                else -> Color.Transparent
                                            }
                                        )
                                        .then(
                                            if (isSelected) Modifier.border(1.dp, Pal.accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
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
                                            day == today -> Pal.accent
                                            day.month.number != month -> MaterialTheme.colorScheme.outline
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        dayTasks.take(3).forEach { t ->
                                            Box(Modifier.size(5.dp).background(Pal.priorityRing(t.priority, dark), CircleShape))
                                        }
                                        if (dayTasks.size > 3) Text("+${dayTasks.size - 3}", fontSize = 9.sp, color = MaterialTheme.colorScheme.outline)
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
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text(
                    dateHead(selected.atStartOfDayIn(desktopZone).toEpochMilliseconds()),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                val dayList = byDay[selected].orEmpty()
                    .sortedWith(compareByDescending<Tasks> { it.priority }.thenBy { it.due!! })
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(dayList.size, key = { "c-${dayList[it]._id}" }) { i ->
                        val t = dayList[i]
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .clickable { onEdit(t._id, null) }
                                .padding(vertical = 10.dp, horizontal = 10.dp),
                        ) {
                            Box(Modifier.padding(top = 5.dp).size(9.dp).background(Pal.priorityRing(t.priority, dark), CircleShape))
                            Spacer(Modifier.width(10.dp))
                            Text(t.title, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Text(timeOf(t.due!!), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    if (dayList.isEmpty()) {
                        item { EmptyMascotState("这一天还没有待办") }
                    }
                }
            }
        }
    }
}

/* ---------------- 周 / 日时间轴（平移自 Android CalendarTimeline.kt） ---------------- */

private data class DesktopTBlock(val task: Tasks, val start: Int, val end: Int, val lane: Int, val lanes: Int)

private const val DAY_MINUTES = 24 * 60
private const val MIN_BLOCK_MINUTES = 36
private val timelineHourHeight = 58.dp
private val timeGutter = 50.dp

private fun minOfDay(millis: Long): Int {
    val t = local(millis)
    return t.hour * 60 + t.minute
}

private fun layoutBlocks(tasks: List<Tasks>): List<DesktopTBlock> {
    val items = tasks.mapNotNull { task ->
        val due = task.due ?: return@mapNotNull null
        val l = local(due)
        val minute = l.hour * 60 + l.minute
        val nextDay = l.date.plus(DatePeriod(days = 1)).atStartOfDayIn(desktopZone).toEpochMilliseconds()
        val endMinute = task.end?.let { if (it >= nextDay) DAY_MINUTES else minOfDay(it) }
        val end = maxOf(endMinute ?: minute, minute + MIN_BLOCK_MINUTES)
        Triple(task, minute, end)
    }.sortedBy { it.second }
    val out = mutableListOf<DesktopTBlock>()
    var i = 0
    while (i < items.size) {
        var j = i
        var clusterEnd = items[i].third
        while (j + 1 < items.size && items[j + 1].second < clusterEnd) {
            j++
            clusterEnd = maxOf(clusterEnd, items[j].third)
        }
        val cluster = items.subList(i, j + 1)
        val laneEnds = mutableListOf<Int>()
        val assigned = mutableListOf<Int>()
        for ((_, s, e) in cluster) {
            var lane = laneEnds.indexOfFirst { it <= s }
            if (lane == -1) { lane = laneEnds.size; laneEnds.add(e) } else laneEnds[lane] = e
            assigned.add(lane)
        }
        val lanes = laneEnds.size
        cluster.forEachIndexed { k, (t, s, e) -> out.add(DesktopTBlock(t, s, e, assigned[k], lanes)) }
        i = j + 1
    }
    return out
}

@Composable
private fun WeekTimelineView(
    weekStart: LocalDate,
    selected: LocalDate,
    today: LocalDate,
    tasksByDay: Map<LocalDate, List<Tasks>>,
    onSelectDay: (LocalDate) -> Unit,
    onEdit: (Long) -> Unit,
) {
    val days = remember(weekStart) { (0..6).map { weekStart.plus(DatePeriod(days = it)) } }
    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = timeGutter, end = 4.dp, bottom = 6.dp)) {
                days.forEach { d ->
                    val scheme = MaterialTheme.colorScheme
                    val isToday = d == today
                    val isSel = d == selected
                    Column(
                        Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                            .background(
                                when {
                                    isToday -> scheme.primaryContainer
                                    isSel -> scheme.surfaceContainerHigh
                                    else -> Color.Transparent
                                }
                            )
                            .clickable { onSelectDay(d) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text("一二三四五六日"[d.dayOfWeek.ordinal].toString(), fontSize = 11.sp, color = scheme.onSurfaceVariant)
                        Text(
                            "${d.month.number}/${d.day}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isToday) scheme.onPrimaryContainer else scheme.onSurface,
                        )
                    }
                }
            }
            val tasks = remember(days, tasksByDay) { days.map { tasksByDay[it].orEmpty() } }
            TimelineGrid(tasks, Modifier.weight(1f), onEdit)
        }
    }
}

@Composable
private fun DayTimelineView(
    day: LocalDate,
    tasks: List<Tasks>,
    onEdit: (Long) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(18.dp),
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
            TimelineGrid(listOf(tasks), Modifier.weight(1f), onEdit)
        }
    }
}

@Composable
private fun TimelineGrid(tasksByDate: List<List<Tasks>>, modifier: Modifier, onEdit: (Long) -> Unit) {
    val scroll = rememberScrollState()
    val pxPerMin = with(LocalDensity.current) { timelineHourHeight.toPx() } / 60f
    val earliest = tasksByDate.minOfOrNull { tasks -> tasks.minOfOrNull { minOfDay(it.due!!) } ?: DAY_MINUTES }
        ?.takeIf { it < DAY_MINUTES }
    LaunchedEffect(tasksByDate, pxPerMin) {
        val first = earliest ?: 8 * 60
        // 向下对齐到整点（如 07:00），避免开场顶部小时标签被裁剪一半
        val startHour = ((first / 60) - 1).coerceAtLeast(0)
        scroll.scrollTo((startHour * 60 * pxPerMin).toInt())
    }
    val singleDay = tasksByDate.size == 1
    val scheme = MaterialTheme.colorScheme
    val grid = scheme.outlineVariant.copy(alpha = 0.85f)
    val hourTextColor = scheme.onSurface.copy(alpha = 0.72f)
    Box(modifier.fillMaxWidth().verticalScroll(scroll)) {
        Column(Modifier.fillMaxWidth()) {
            repeat(24) { hour ->
                Row(Modifier.fillMaxWidth().height(timelineHourHeight)) {
                    Text(
                        "%02d:00".format(hour),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = hourTextColor,
                        modifier = Modifier.width(timeGutter).padding(start = 4.dp, top = 2.dp),
                    )
                    HorizontalDivider(color = grid)
                }
            }
        }
        val gridHeight = timelineHourHeight * (24 + MIN_BLOCK_MINUTES / 60f)
        Row(Modifier.fillMaxWidth().height(gridHeight).padding(start = timeGutter, end = 4.dp)) {
            tasksByDate.forEach { tasks ->
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(grid))
                    val blocks = remember(tasks) { layoutBlocks(tasks) }
                    val laneWidth = maxWidth
                    blocks.forEach { block ->
                        TimelineCard(block, laneWidth / block.lanes, singleDay, onEdit)
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineCard(block: DesktopTBlock, width: Dp, singleDay: Boolean, onEdit: (Long) -> Unit) {
    val task = block.task
    val scheme = MaterialTheme.colorScheme
    val priorityColor = Pal.priority(task.priority)
    val fill = priorityColor.copy(alpha = if (task.done != 0L) 0.14f else if (singleDay) 0.25f else 0.34f)
        .compositeOver(scheme.surface)
    val edge = priorityColor.copy(alpha = if (task.done != 0L) 0.5f else 1f)
    val shape = RoundedCornerShape(8.dp)
    val large = singleDay && width >= 120.dp
    val time = timeOf(task.due!!) + (task.end?.let { " – ${timeOf(it)}" } ?: "")
    Box(
        Modifier.offset(x = width * block.lane, y = timelineHourHeight * (block.start / 60f))
            .width(width).height(timelineHourHeight * ((block.end - block.start) / 60f))
            .padding(horizontal = if (singleDay) 3.dp else 2.dp, vertical = 1.dp)
            .clip(shape).background(fill).border(1.dp, edge.copy(alpha = edge.alpha * 0.65f), shape)
            .clickable { onEdit(task._id) },
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(edge))
        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(start = if (large) 10.dp else 6.dp, end = 4.dp, top = 3.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                task.title,
                fontSize = if (large) 13.sp else 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (task.done != 0L) scheme.onSurfaceVariant else scheme.onSurface,
                textDecoration = if (task.done != 0L) TextDecoration.LineThrough else null,
                maxLines = if (large) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (large) {
                Text(time, fontSize = 11.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
