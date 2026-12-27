package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.TaskReschedule
import io.github.wufei.yiqi.core.TimelineDragMath
import io.github.wufei.yiqi.db.Tasks
import kotlinx.coroutines.delay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant

/** 日历月视图：日期 + 最多三个优先级圆点 + +N；下方是选中日的任务列表（看，不是记）。 */
@Composable
fun CalendarScreen(
    dataVersion: Int,
    selectedDate: LocalDate,
    onSelectedDateChange: (LocalDate) -> Unit,
    onBump: () -> Unit,
    onEdit: (Long, Long?) -> Unit,
) {
    val app = LocalContext.current.app
    // 跨零点 / 回到前台时自动刷新「今天」，避免常驻跨日高亮停在昨天
    var dayTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_RESUME) {
                dayTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val today = remember(dataVersion, dayTick) { Ui.local(System.currentTimeMillis()).date }
    LaunchedEffect(today) {
        val nextMidnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(Ui.zone).toEpochMilliseconds()
        delay((nextMidnight - System.currentTimeMillis()).coerceAtLeast(1_000L) + 1_000L)
        dayTick++
    }
    var year by remember { mutableIntStateOf(today.year) }
    var month by remember { mutableIntStateOf(today.month.number) }
    val selected = selectedDate
    var mode by remember { mutableIntStateOf(0) } // 0 月 1 周 2 日
    // 选中态统一归待办域天蓝：与底栏「待办」Tab、时间胶囊同色相，避免同屏两种蓝
    val selectedDayColors = toyKindSolid(ToyKind.SKY)
    val todayColors = toyTint(ToyKind.SKY)
    val skyTint = toyTint(ToyKind.SKY)

    val tasks = remember(dataVersion) { app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    val subCountsByTask = remember(dataVersion) {
        app.db.yiqi.subsQueries.selectAllSubs().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
    }
    val byDay = remember(tasks) {
        // 跨天任务在开始日与延续日都要出现（与桌面 tasksOverlapping 同口径）：
        // end 恰好落在某日零点时该日不占（e-1 归到前一日）。
        tasks.filter { it.due != null }.flatMap { t ->
            val due = t.due!!
            val startDay = Ui.local(due).date
            val lastDay = t.end?.takeIf { it > 0L }?.let { Ui.local(it - 1).date }
            if (lastDay == null || lastDay <= startDay) {
                listOf(startDay to t)
            } else {
                generateSequence(startDay) { it.plus(DatePeriod(days = 1)) }
                    .takeWhile { it <= lastDay }
                    .map { it to t }
                    .toList()
            }
        }.groupBy({ it.first }, { it.second })
    }

    fun commitTimelineReschedule(task: Tasks, day: LocalDate, newStartMin: Int, newEndMin: Int?) {
        val clampedStart = newStartMin.coerceIn(0, TimelineDragMath.MAX_START_MINUTE)
        val newDue = day.atTime(clampedStart / 60, clampedStart % 60).toInstant(Ui.zone).toEpochMilliseconds()
        val newEnd = newEndMin?.let { endMin ->
            val clampedEnd = endMin.coerceIn(clampedStart + TimelineDragMath.STEP_MINUTES, TimelineDragMath.DAY_MINUTES)
            if (clampedEnd >= TimelineDragMath.DAY_MINUTES) {
                day.plus(DatePeriod(days = 1)).atStartOfDayIn(Ui.zone).toEpochMilliseconds()
            } else {
                day.atTime(clampedEnd / 60, clampedEnd % 60).toInstant(Ui.zone).toEpochMilliseconds()
            }
        }
        if (newDue == task.due && newEnd == task.end) return
        val now = System.currentTimeMillis()
        // 只改时间，不悄悄补提醒：用户在编辑器里明确选过「不提醒」的任务，
        // 拖拽改时后依旧保持不提醒（既有提醒由 rescheduleAll 重排）；同时清除旧 snooze。
        TaskReschedule.rescheduleTaskRange(app.db, task._id, newDue, newEnd, now)
        Reminders.rescheduleAll(app)
        onBump()
    }

    fun dotColor(t: Tasks) = when {
        t.done != 0L -> Pal.priorityNone
        t.priority == 0L -> Toy.skyLine
        else -> Pal.priority(t.priority)
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = {
                when (mode) {
                    0 -> { month -= 1; if (month == 0) { month = 12; year -= 1 } }
                    1 -> onSelectedDateChange(selected.minus(DatePeriod(days = 7)))
                    else -> onSelectedDateChange(selected.minus(DatePeriod(days = 1)))
                }
            }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上一个月 / 前一周 / 前一天", Modifier.size(22.dp)) }
            Text(
                when (mode) {
                    0 -> "$year 年 $month 月"
                    1 -> {
                        val ws = selected.minus(DatePeriod(days = selected.dayOfWeek.ordinal))
                        "${ws.month.number}月${ws.day}日 起一周"
                    }
                    else -> Ui.dateHead(selected.atStartOfDayIn(Ui.zone).toEpochMilliseconds())
                },
                fontSize = 16.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
            )
            TextButton(onClick = {
                when (mode) {
                    0 -> { month += 1; if (month == 13) { month = 1; year += 1 } }
                    1 -> onSelectedDateChange(selected.plus(DatePeriod(days = 7)))
                    else -> onSelectedDateChange(selected.plus(DatePeriod(days = 1)))
                }
            }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下一个月 / 后一周 / 后一天", Modifier.size(22.dp)) }
            // 「今天」快捷回跳：不在今日或不在本月时出现，一键回到今天并选中
            val offToday = selected != today || (mode == 0 && (year != today.year || month != today.month.number))
            if (offToday) {
                TextButton(onClick = {
                    year = today.year
                    month = today.month.number
                    onSelectedDateChange(today)
                }) { Text("今天", fontSize = 13.sp, maxLines = 1) }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(50))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(0 to "月", 1 to "周", 2 to "日").forEach { (m, name) ->
                val selectedMode = mode == m
                val itemInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .bouncyPress(itemInteraction, pressedScale = 0.94f)
                        .clip(RoundedCornerShape(50))
                        .background(if (selectedMode) selectedDayColors.fill else Color.Transparent)
                        .clickable(
                            interactionSource = itemInteraction,
                            indication = androidx.compose.foundation.LocalIndication.current,
                        ) {
                            if (m == 0) {
                                year = selected.year
                                month = selected.month.number
                            }
                            mode = m
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        name,
                        fontSize = 13.sp,
                        fontWeight = if (selectedMode) FontWeight.Bold else FontWeight.Medium,
                        color = if (selectedMode) selectedDayColors.content else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (mode == 0) {
        val first = LocalDate(year, month, 1)
        val gridStart = first.minus(DatePeriod(days = first.dayOfWeek.ordinal))
        val cells = remember(year, month) {
            (0 until 42).map { gridStart.plus(DatePeriod(days = it)) }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                        Text(it, fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
                    }
                }
                // 6 行网格：日期 + 最多三个圆点 + +N（大字号下适当放大圆圈与行高避免数字碰边）
                val fontScale = LocalDensity.current.fontScale
                val rowHeight = if (fontScale > 1.2f) 56.dp else 50.dp
                val dayCircleSize = if (fontScale > 1.2f) 34.dp else 30.dp
                Column(Modifier.fillMaxWidth()) {
                    for (week in 0 until 6) {
                        Row(Modifier.fillMaxWidth().height(rowHeight)) {
                            cells.subList(week * 7, week * 7 + 7).forEach { day ->
                                val inMonth = day.month.number == month
                                val isSelected = day == selected
                                val isToday = day == today
                                val dayTasks = byDay[day].orEmpty().filter { it.done == 0L }
                                    .sortedWith(compareByDescending<Tasks> { it.priority }.thenBy { it.due!! })
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Top,
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                        .clickable { onSelectedDateChange(day) }
                                        .padding(top = 4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier.size(dayCircleSize)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    isSelected -> selectedDayColors.fill
                                                    isToday -> todayColors.fill
                                                    else -> Color.Transparent
                                                },
                                            )
                                            .then(
                                                if (isToday && !isSelected) {
                                                    Modifier.border(1.dp, todayColors.border, CircleShape)
                                                } else Modifier,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${day.day}",
                                            fontSize = 14.sp,
                                            lineHeight = 16.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            fontWeight = if (isToday || isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = when {
                                                isSelected -> selectedDayColors.content
                                                isToday -> todayColors.content
                                                !inMonth -> MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                                                else -> MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        dayTasks.take(3).forEach { t ->
                                            Box(Modifier.size(6.dp).background(dotColor(t), CircleShape))
                                        }
                                        if (dayTasks.size > 3) Text("+${dayTasks.size - 3}", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Text(
            Ui.dateHead(selected.atStartOfDayIn(Ui.zone).toEpochMilliseconds()),
            fontSize = 13.sp, fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        val dayList = byDay[selected].orEmpty().filter { it.done == 0L }
            .sortedWith(compareByDescending<Tasks> { it.priority }.thenBy { it.due!! })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 84.dp)) {
            items(dayList.size, key = { "cal-${dayList[it]._id}" }) { i ->
                val t = dayList[i]
                androidx.compose.material3.Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { onEdit(t._id, null) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Box(Modifier.size(10.dp).background(dotColor(t), CircleShape))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            t.title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val subProgress = subCountsByTask[t._id]
                        if (subProgress != null && subProgress.second > 0) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    "${subProgress.first}/${subProgress.second}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        val deadline = t.end?.takeIf { it > 0L } ?: t.due!!
                        val missed = deadline < System.currentTimeMillis()
                        val dueDate = Ui.local(t.due!!).date
                        val missedPrefix = when {
                            !missed -> ""
                            dueDate < today -> "逾期 · "
                            else -> "已过 · "
                        }
                        Box(
                            modifier = Modifier
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                .background(
                                    if (missed) MaterialTheme.colorScheme.error
                                    else skyTint.fill,
                                )
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(
                                missedPrefix +
                                    Ui.time(t.due!!) + (t.end?.takeIf { it > 0L }?.let { " – " + Ui.time(it) } ?: ""),
                                fontSize = 12.sp,
                                fontWeight = if (missed) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (missed) MaterialTheme.colorScheme.onError
                                else skyTint.content,
                            )
                        }
                    }
                }
            }
            if (dayList.isEmpty()) {
                item {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    ) {
                        YiqiMascot(mood = MascotMood.IDLE, size = 64.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("这一天还没有任务", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(2.dp))
                        Text("点右下角 + 给这一天安排件小事", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
        }
        if (mode == 1) {
            WeekView(
                weekStart = selected.minus(DatePeriod(days = selected.dayOfWeek.ordinal)),
                tasksByDay = byDay,
                subCountsByTask = subCountsByTask,
                onSelectDay = { onSelectedDateChange(it); mode = 2 },
                onReschedule = ::commitTimelineReschedule,
                onEdit = { onEdit(it, null) },
            )
        }
        if (mode == 2) {
            DayView(
                day = selected,
                dayTasks = byDay[selected].orEmpty(),
                subCountsByTask = subCountsByTask,
                onReschedule = ::commitTimelineReschedule,
                onEdit = { onEdit(it, null) },
            )
        }
    }
}
