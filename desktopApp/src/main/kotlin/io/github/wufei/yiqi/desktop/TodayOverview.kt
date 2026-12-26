package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.TimeZone

internal fun showTodayOverview(widthDp: Float, listKey: String, drawer: Boolean, enabled: Boolean) =
    widthDp >= 1300f && listKey == "today" && !drawer && enabled

internal fun selectUpcomingTodayTasks(
    tasks: List<Tasks>,
    nowMillis: Long,
    zone: TimeZone = desktopZone,
): List<Tasks> {
    val (dayStart, dayEnd) = TaskTime.dayBounds(zone, nowMillis)
    return tasks.filter { task ->
        if (task.done != 0L) return@filter false
        val due = task.due ?: return@filter false
        val deadline = TaskTime.deadlineOf(due, task.end) ?: due
        deadline >= nowMillis && due < dayEnd && deadline >= dayStart
    }.sortedBy { it.due }.take(5)
}

@Composable
internal fun TodayOverview(
    tasks: List<Tasks>,
    snapshot: DesktopTaskDataSnapshot,
    onTask: (Long) -> Unit,
    onHabit: (Long) -> Unit,
    onCalendar: () -> Unit,
    modifier: Modifier,
) {
    val now = remember(DesktopApp.minuteTick.value, snapshot.version) { System.currentTimeMillis() }
    val date = local(now).date
    val dayStart = remember(date) { TaskTime.dayStartMillis(date, desktopZone) }
    val upcoming = remember(now, tasks) {
        selectUpcomingTodayTasks(tasks, now, desktopZone)
    }
    val overdueCount = remember(dayStart, tasks) {
        tasks.count { task ->
            if (task.done != 0L) return@count false
            val deadline = TaskTime.deadlineOf(task.due, task.end) ?: return@count false
            deadline < dayStart
        }
    }
    val habits = remember(snapshot, date) {
        snapshot.activeHabits.map { h ->
            h to HabitMath.statusOnDate(h, snapshot.habitLogsByHabit[h._id].orEmpty(), date)
        }.filter { (_, status) ->
            status.bucket == HabitMath.TodayBucket.DUE_PENDING || status.bucket == HabitMath.TodayBucket.COMPLETED_TODAY
        }.sortedBy { it.second.isTodayCompleted }
    }
    val done = tasks.count { it.done != 0L }
    val scheme = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    Row(modifier) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(Pal.hairlineDivider(scheme)))
        Spacer(Modifier.width(14.dp))
        Box(Modifier.weight(1f).fillMaxHeight()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = MaterialTheme.shapes.medium, color = scheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("今日概览", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        "已完成 $done / ${tasks.size}" + if (overdueCount > 0) "   ·   含 $overdueCount 项此前逾期" else "",
                        fontSize = 13.sp,
                        color = scheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(progress = { done.toFloat() / tasks.size.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth())
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("接下来", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onCalendar) { Text("日历") }
            }
            if (upcoming.isEmpty()) Text("今天没有后续安排", color = scheme.onSurfaceVariant, fontSize = 13.sp)
            upcoming.forEach { task ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onTask(task._id) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    Text(timeOf(checkNotNull(task.due)), fontSize = 13.sp, color = scheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(task.title, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            HorizontalDivider(color = Pal.hairlineDivider(scheme))
            Text("今日习惯   ${habits.count { it.second.isTodayCompleted }} / ${habits.size}", fontWeight = FontWeight.SemiBold)
            if (habits.isEmpty()) Text("今天没有打卡安排", color = scheme.onSurfaceVariant, fontSize = 13.sp)
            habits.forEach { (habit, status) ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onHabit(habit._id) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    Text(habit.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(if (status.isTodayCompleted) "已完成" else "${status.todayCount}/${status.targetCount}",
                        fontSize = 13.sp, color = if (status.isTodayCompleted) scheme.primary else scheme.onSurfaceVariant)
                }
            }
        }
        DesktopVerticalScrollbar(scroll)
        }
    }
}
