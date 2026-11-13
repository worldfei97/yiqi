package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant

/** 日历月视图：日期 + 最多三个优先级圆点 + +N；下方是选中日的任务列表（看，不是记）。 */
@Composable
fun CalendarScreen(dataVersion: Int, onBump: () -> Unit, onEdit: (Long, Long?) -> Unit) {
    val app = LocalContext.current.app
    val today = Ui.local(System.currentTimeMillis()).date
    var year by remember { mutableIntStateOf(today.year) }
    var month by remember { mutableIntStateOf(today.monthNumber) }
    var selected by remember { mutableStateOf(today) }
    var mode by remember { mutableIntStateOf(0) } // 0 月 1 周 2 日

    val tasks = remember(dataVersion) { app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    val byDay = remember(tasks) {
        tasks.filter { it.done == 0L && it.due != null }.groupBy { Ui.local(it.due!!).date }
    }

    fun dotColor(t: Tasks) = if (t.done != 0L) Pal.priorityNone else Pal.priority(t.priority)

    Scaffold(floatingActionButton = {
        FloatingActionButton(onClick = {
            onEdit(-1L, selected.atTime(9, 0).toInstant(Ui.zone).toEpochMilliseconds())
        }) { Icon(Icons.Filled.Add, "新建") }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    when (mode) {
                        0 -> { month -= 1; if (month == 0) { month = 12; year -= 1 } }
                        1 -> selected = selected.minus(DatePeriod(days = 7))
                        else -> selected = selected.minus(DatePeriod(days = 1))
                    }
                }) { Text("‹") }
                Text(
                    when (mode) {
                        0 -> "$year 年 $month 月"
                        1 -> {
                            val ws = selected.minus(DatePeriod(days = selected.dayOfWeek.ordinal))
                            "${ws.monthNumber}月${ws.dayOfMonth}日 起一周"
                        }
                        else -> Ui.dateHead(selected.atStartOfDayIn(Ui.zone).toEpochMilliseconds())
                    },
                    modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                )
                TextButton(onClick = {
                    when (mode) {
                        0 -> { month += 1; if (month == 13) { month = 1; year += 1 } }
                        1 -> selected = selected.plus(DatePeriod(days = 7))
                        else -> selected = selected.plus(DatePeriod(days = 1))
                    }
                }) { Text("›") }
                TextButton(onClick = { year = today.year; month = today.monthNumber; selected = today }) { Text("今天") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                listOf(0 to "月", 1 to "周", 2 to "日").forEach { (m, name) ->
                    TextButton(onClick = { mode = m }) { Text(name, color = if (mode == m) Pal.accent else MaterialTheme.colorScheme.outline) }
                }
            }
            if (mode == 0) {
            val first = LocalDate(year, month, 1)
            val gridStart = first.minus(DatePeriod(days = first.dayOfWeek.ordinal))
            val cells = remember(year, month) {
                (0 until 42).map { gridStart.plus(DatePeriod(days = it)) }
            }
            Row(Modifier.fillMaxWidth()) {
                listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                    Text(it, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
                }
            }
            // 6 行网格：日期 + 最多三个圆点 + +N
            Column(Modifier.fillMaxWidth()) {
                for (week in 0 until 6) {
                    Row(Modifier.fillMaxWidth().height(52.dp)) {
                        cells.subList(week * 7, week * 7 + 7).forEach { day ->
                            val inMonth = day.monthNumber == month
                            val dayTasks = byDay[day].orEmpty()
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                                    .clickable { selected = day },
                            ) {
                                Text(
                                    "${day.dayOfMonth}",
                                    fontSize = 13.sp,
                                    color = when {
                                        day == today -> Pal.accent
                                        !inMonth -> MaterialTheme.colorScheme.outline
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    dayTasks.take(3).forEach { t ->
                                        Box(Modifier.size(6.dp).background(dotColor(t), CircleShape))
                                    }
                                    if (dayTasks.size > 3) Text("+${dayTasks.size - 3}", fontSize = 9.sp)
                                }
                            }
                        }
                    }
                }
            }
            Text(
                Ui.dateHead(selected.atStartOfDayIn(Ui.zone).toEpochMilliseconds()),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            val dayList = tasks.filter { it.done == 0L && it.due != null && Ui.local(it.due!!).date == selected }
                .sortedWith(compareByDescending<Tasks> { it.priority }.thenBy { it.due!! })
            LazyColumn(Modifier.fillMaxSize()) {
                items(dayList.size, key = { "cal-${dayList[it]._id}" }) { i ->
                    val t = dayList[i]
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { onEdit(t._id, null) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Box(Modifier.size(10.dp).background(dotColor(t), CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Text(t.title, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(Ui.time(t.due!!) + (t.end?.let { " – " + Ui.time(it) } ?: ""), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                if (dayList.isEmpty()) {
                    item { Text("这一天还没有任务", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(24.dp)) }
                }
                item { Spacer(Modifier.height(64.dp)) }
            }
            }
            if (mode == 1) {
                WeekView(selected.minus(DatePeriod(days = selected.dayOfWeek.ordinal)), tasks) { onEdit(it, null) }
            }
            if (mode == 2) {
                DayView(selected, tasks) { onEdit(it, null) }
            }
        }
    }
}
