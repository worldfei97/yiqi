@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
import kotlin.time.ExperimentalTime

/** 日历页（Windows 宽屏左右分栏）：左侧月视图网格 + 右侧选中日任务列表。 */
@Composable
fun CalendarPane(dark: Boolean, version: Long, onEdit: (Long, Long?) -> Unit) {
    val today = local(System.currentTimeMillis()).date
    var year by remember { mutableStateOf(today.year) }
    var month by remember { mutableStateOf(today.monthNumber) }
    var selected by remember { mutableStateOf(today) }
    val tasks = remember(version) {
        DesktopApp.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
    }
    val byDay = remember(tasks) {
        tasks.filter { it.done == 0L && it.due != null }.groupBy { local(it.due!!).date }
    }

    Row(Modifier.fillMaxSize().padding(20.dp)) {
        // 左侧：月历网格
        Column(Modifier.weight(1.15f).fillMaxHeight().padding(end = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("日历", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    month -= 1
                    if (month == 0) { month = 12; year -= 1 }
                }) { Text("‹") }
                Text("$year 年 $month 月", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                TextButton(onClick = {
                    month += 1
                    if (month == 13) { month = 1; year += 1 }
                }) { Text("›") }
                TextButton(onClick = { year = today.year; month = today.monthNumber; selected = today }) { Text("今天") }
            }
            Spacer(Modifier.height(10.dp))
            val first = LocalDate(year, month, 1)
            val gridStart = first.minus(DatePeriod(days = first.dayOfWeek.ordinal))
            val cells = remember(year, month) { (0 until 42).map { gridStart.plus(DatePeriod(days = it)) } }
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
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
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) Pal.accent.copy(alpha = 0.14f) else Color.Transparent)
                                    .then(
                                        if (isSelected) Modifier.border(1.dp, Pal.accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                        else Modifier
                                    )
                                    .clickable { selected = day },
                            ) {
                                Text(
                                    "${day.dayOfMonth}",
                                    fontSize = 13.sp,
                                    fontWeight = if (day == today || isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = when {
                                        day == today -> Pal.accent
                                        day.monthNumber != month -> MaterialTheme.colorScheme.outline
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

        Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))

        // 右侧：选中日任务列表
        Column(Modifier.weight(0.85f).fillMaxHeight().padding(start = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    dateHead(selected.atStartOfDayIn(desktopZone).toEpochMilliseconds()),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    onEdit(-1L, selected.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds())
                }) {
                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建")
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val dayList = tasks.filter { it.done == 0L && it.due != null && local(it.due!!).date == selected }
                .sortedWith(compareByDescending<Tasks> { it.priority }.thenBy { it.due!! })
            LazyColumn(Modifier.fillMaxSize()) {
                items(dayList.size, key = { "c-${dayList[it]._id}" }) { i ->
                    val t = dayList[i]
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onEdit(t._id, null) }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                    ) {
                        Box(Modifier.size(9.dp).background(Pal.priorityRing(t.priority, dark), CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Text(t.title, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(timeOf(t.due!!), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                if (dayList.isEmpty()) {
                    item { Text("这一天还没有待办", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(16.dp)) }
                }
            }
        }
    }
}
