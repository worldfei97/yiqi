package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.atStartOfDayIn

/** 时间轴块：start/end 分钟 + 重叠簇内贪心分列（旧版 Timeline.geometry 的口径）。 */
private data class TBlock(val task: Tasks, val start: Int, val end: Int, val lane: Int, val lanes: Int)

private fun minOfDay(millis: Long): Int {
    val t = Ui.local(millis)
    return t.hour * 60 + t.minute
}

private const val DAY_MINUTES = 24 * 60
private const val MIN_BLOCK_MINUTES = 36

private fun layoutBlocks(tasks: List<Tasks>): List<TBlock> {
    val items = tasks.mapNotNull { task ->
        val due = task.due ?: return@mapNotNull null
        val local = Ui.local(due)
        val minute = local.hour * 60 + local.minute
        val nextDay = local.date.plus(DatePeriod(days = 1)).atStartOfDayIn(Ui.zone).toEpochMilliseconds()
        val endMinute = task.end?.let { if (it >= nextDay) DAY_MINUTES else minOfDay(it) }
        val end = maxOf(endMinute ?: minute, minute + MIN_BLOCK_MINUTES)
        Triple(task, minute, end)
    }.sortedBy { it.second }
    val out = mutableListOf<TBlock>()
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
        cluster.forEachIndexed { k, (t, s, e) -> out.add(TBlock(t, s, e, assigned[k], lanes)) }
        i = j + 1
    }
    return out
}

private val timelineHourHeight = 64.dp
private val timeGutter = 46.dp

@Composable
private fun Timeline(tasksByDate: List<List<Tasks>>, modifier: Modifier, onEdit: (Long) -> Unit) {
    val scroll = rememberScrollState()
    val pxPerMin = with(LocalDensity.current) { timelineHourHeight.toPx() } / 60f
    val earliest = tasksByDate.minOfOrNull { tasks -> tasks.minOfOrNull { minOfDay(it.due!!) } ?: DAY_MINUTES }
        ?.takeIf { it < DAY_MINUTES }
    LaunchedEffect(tasksByDate, pxPerMin) {
        val first = earliest ?: 9 * 60
        scroll.scrollTo(((first - 45).coerceAtLeast(0) * pxPerMin).toInt())
    }
    val singleDay = tasksByDate.size == 1
    val scheme = MaterialTheme.colorScheme
    val grid = scheme.outlineVariant.copy(alpha = 0.65f)
    Box(modifier.fillMaxWidth().verticalScroll(scroll)) {
        Column(Modifier.fillMaxWidth()) {
            repeat(24) { hour ->
                Row(Modifier.fillMaxWidth().height(timelineHourHeight)) {
                    Text(
                        "%02d:00".format(hour), fontSize = 11.sp, color = scheme.onSurfaceVariant,
                        modifier = Modifier.width(timeGutter).padding(start = 5.dp),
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
                        val width = laneWidth / block.lanes
                        TimelineCard(block, width, singleDay, onEdit)
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineCard(block: TBlock, width: Dp, singleDay: Boolean, onEdit: (Long) -> Unit) {
    val task = block.task
    val scheme = MaterialTheme.colorScheme
    val priorityColor = Pal.priority(task.priority)
    val fill = priorityColor.copy(alpha = if (task.done != 0L) 0.14f else if (singleDay) 0.28f else 0.38f)
        .compositeOver(scheme.surface)
    val edge = priorityColor.copy(alpha = if (task.done != 0L) 0.5f else 1f)
    val shape = RoundedCornerShape(5.dp)
    val large = singleDay && width >= 112.dp
    val time = Ui.time(task.due!!) + (task.end?.let { " – ${Ui.time(it)}" } ?: "")
    Box(
        Modifier.offset(x = width * block.lane, y = timelineHourHeight * (block.start / 60f))
            .width(width).height(timelineHourHeight * ((block.end - block.start) / 60f))
            .padding(horizontal = if (singleDay) 2.dp else 1.dp, vertical = 1.dp)
            .clip(shape).background(fill).border(1.dp, edge.copy(alpha = edge.alpha * 0.65f), shape)
            .semantics { contentDescription = "$time ${task.title}" }
            .clickable { onEdit(task._id) },
    ) {
        Box(Modifier.width(if (singleDay) 3.dp else 2.dp).fillMaxHeight().background(edge))
        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(start = if (large) 8.dp else 4.dp, end = 2.dp, top = 3.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                task.title, fontSize = if (large) 13.sp else 10.sp, fontWeight = FontWeight.SemiBold,
                color = if (task.done != 0L) scheme.onSurfaceVariant else scheme.onSurface,
                textDecoration = if (task.done != 0L) TextDecoration.LineThrough else null,
                maxLines = if (large) 1 else 2, overflow = TextOverflow.Ellipsis,
                lineHeight = if (large) 16.sp else 12.sp,
            )
            if (large) {
                Text(time, fontSize = 11.sp, lineHeight = 13.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun WeekView(weekStart: LocalDate, tasksByDay: Map<LocalDate, List<Tasks>>, onSelectDay: (LocalDate) -> Unit, onEdit: (Long) -> Unit) {
    val days = remember(weekStart) { (0..6).map { weekStart.plus(DatePeriod(days = it)) } }
    val today = Ui.local(System.currentTimeMillis()).date
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = timeGutter, end = 4.dp)) {
            days.forEach { d ->
                val scheme = MaterialTheme.colorScheme
                val active = d == today
                Column(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (active) scheme.primaryContainer else Color.Transparent)
                        .clickable { onSelectDay(d) }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("一二三四五六日"[d.dayOfWeek.ordinal].toString(), fontSize = 11.sp, color = scheme.onSurfaceVariant)
                    Text("${d.monthNumber}/${d.dayOfMonth}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center, color = if (active) scheme.onPrimaryContainer else scheme.onSurface)
                }
            }
        }
        val tasks = remember(days, tasksByDay) { days.map { tasksByDay[it].orEmpty() } }
        if (tasks.all { it.isEmpty() }) {
            Text("本周没有安排", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        }
        Timeline(tasks, Modifier.weight(1f), onEdit)
    }
}

@Composable
fun DayView(dayTasks: List<Tasks>, onEdit: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (dayTasks.isEmpty()) {
            Text("这一天还没有任务", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        }
        Timeline(remember(dayTasks) { listOf(dayTasks) }, Modifier.weight(1f), onEdit)
    }
}
