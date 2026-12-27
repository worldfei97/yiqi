package io.github.wufei.yiqi.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.HabitMath
import kotlinx.datetime.number

/**
 * 习惯详情与统计页：连续坚持卡片（Streak）、可补打的月度日历、53 周年度热力图。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitDetailSheet(
    dark: Boolean,
    habitId: Long,
    dataVersion: Int,
    onBump: () -> Unit,
    onEdit: () -> Unit,
    onClose: () -> Unit,
) {
    val app = LocalContext.current.app
    val habit = remember(habitId, dataVersion) {
        app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull()
    }
    if (habit == null || habit.deleted != 0L) {
        LaunchedEffect(habitId) { onClose() }
        return
    }
    val logs = remember(habitId, dataVersion) {
        app.db.yiqi.habit_logsQueries.selectLogsForHabit(habitId).executeAsList()
    }
    val today = remember(dataVersion) { HabitMath.todayDate(System.currentTimeMillis(), Ui.zone) }
    val todayYmd = remember(today) { HabitMath.toYmd(today).toLong() }
    val status = remember(habit, logs, today) { HabitMath.statusOnDate(habit, logs, today) }
    val stats = remember(habit, logs, today) { HabitMath.computeStats(habit, logs, today) }
    val rate7 = remember(habit, logs, today) { HabitCheckIn.computeWindowRate(habit, logs, today, 7) }
    val rate30 = remember(habit, logs, today) { HabitCheckIn.computeWindowRate(habit, logs, today, 30) }
    val todayMemoStored = remember(logs, todayYmd) {
        logs.firstOrNull { it.deleted == 0L && it.log_date == todayYmd }?.memo.orEmpty()
    }
    var memoDraft by remember(habitId, todayMemoStored) { mutableStateOf(todayMemoStored) }
    val habitColor = Pal.paint(Color(habit.color.toInt()), dark)
    val habitInk = if (!dark && habitColor.luminance() > 0.55f) {
        Toy.blend(habitColor, MaterialTheme.colorScheme.onSurface, 0.42f)
    } else habitColor

    var viewYear by remember(habitId) { mutableIntStateOf(today.year) }
    var viewMonth by remember(habitId) { mutableIntStateOf(today.month.number) }
    val monthCells = remember(habit, logs, viewYear, viewMonth, today) {
        HabitMath.monthCalendar(habit, logs, viewYear, viewMonth, today)
    }
    val heatmapCols = remember(habit, logs, today) {
        HabitMath.yearHeatmap(habit, logs, today, weeks = 53)
    }

    fun shiftMonth(delta: Int) {
        val total = viewYear * 12 + (viewMonth - 1) + delta
        viewYear = total / 12
        viewMonth = (total % 12) + 1
    }

    fun toggleCell(cell: HabitMath.CalendarDayCell) {
        if (!cell.inMonth || cell.beforeStart || cell.isFuture) return
        val ts = System.currentTimeMillis()
        val target = habit.target_count.toInt().coerceAtLeast(1)
        val next = if (target <= 1) {
            if (cell.count >= 1) 0 else 1
        } else {
            if (cell.count >= target) 0 else cell.count + 1
        }
        HabitCheckIn.setDayCount(app.db, habit, cell.ymd.toLong(), next, ts)
        Reminders.rescheduleHabit(app, habit._id)
        onBump()
    }

    fun closeWithMemoSave() {
        if (memoDraft.trim() != todayMemoStored.trim()) {
            HabitCheckIn.setDayMemo(app.db, habit, todayYmd, memoDraft, System.currentTimeMillis())
            onBump()
        }
        onClose()
    }

    Dialog(
        onDismissRequest = { closeWithMemoSave() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        DialogSystemBars(darkBackground = dark)
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { closeWithMemoSave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    },
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp))
                                    .background(habitColor.copy(alpha = if (dark) 0.24f else 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(listIcon(habit.icon), null, Modifier.size(16.dp), tint = habitColor)
                            }
                            Text(habit.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    actions = {
                        IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "编辑习惯") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )

                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (habit.description.isNotBlank() || habit.archived != 0L) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = Pal.softCardBorder(MaterialTheme.colorScheme),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (habit.archived != 0L) {
                                    Text("已暂停归档", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline)
                                }
                                if (habit.description.isNotBlank()) {
                                    Text(habit.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }

                    // 今日快速打卡条
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("今日打卡", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                val sub = if (status.targetCount > 1) {
                                    "${status.todayCount} / ${status.targetCount} ${habit.unit}"
                                } else {
                                    if (status.isTodayCompleted) "已完成今日打卡" else "点击右侧圆环完成今日打卡"
                                }
                                Text(sub, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (status.targetCount > 1 && status.todayCount > 0) {
                                TextButton(onClick = {
                                    HabitCheckIn.incrementDay(app.db, habit, todayYmd, -1, System.currentTimeMillis())
                                    Reminders.rescheduleHabit(app, habit._id)
                                    onBump()
                                }) { Text("-1") }
                            }
                            HabitCheckButton(
                                todayCount = status.todayCount,
                                targetCount = status.targetCount,
                                completed = status.isTodayCompleted,
                                accentColor = habitColor,
                                title = habit.title,
                                onClick = {
                                    HabitCheckIn.toggleSingleOrIncrement(app.db, habit, todayYmd, System.currentTimeMillis())
                                    Reminders.rescheduleHabit(app, habit._id)
                                    onBump()
                                },
                            )
                        }
                    }

                    // Streak 统计卡片
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 10.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                val isQuota = habit.freq_type.toInt() == HabitMath.FreqType.WEEKLY_QUOTA
                                StatMetric(
                                    value = if (isQuota) "${stats.currentWeekStreak}周" else "${stats.currentDayStreak}天",
                                    label = "当前连续",
                                    color = habitInk,
                                    modifier = Modifier.weight(1f),
                                )
                                StatMetric(
                                    value = if (isQuota) "${stats.bestStreak}周" else "${stats.bestStreak}天",
                                    label = "历史最长",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                StatMetric(
                                    value = if (isQuota) "${stats.weekCompletedDays}/${habit.freq_value.coerceIn(1, 7)}" else "${stats.weekCompletedDays}天",
                                    label = "本周完成",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                StatMetric(
                                    value = "${stats.totalCompletedDays}天",
                                    label = "累计达标",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf("近 7 天完成率" to rate7, "近 30 天完成率" to rate30).forEach { (label, wr) ->
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                if (wr.scheduledDays > 0) "${(wr.rate * 100).toInt()}% (${wr.completedDays}/${wr.scheduledDays})" else "暂无应打卡日",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (wr.scheduledDays > 0) habitInk else MaterialTheme.colorScheme.outline,
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { wr.rate.coerceIn(0f, 1f) },
                                            color = habitColor,
                                            trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 今日打卡短评
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text("今日打卡短评", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                if (memoDraft.trim() != todayMemoStored.trim()) {
                                    TextButton(onClick = {
                                        HabitCheckIn.setDayMemo(app.db, habit, todayYmd, memoDraft, System.currentTimeMillis())
                                        onBump()
                                    }) { Text("保存") }
                                }
                            }
                            TextField(
                                value = memoDraft,
                                onValueChange = { memoDraft = it },
                                placeholder = { Text("记录今天的感受或细节…", fontSize = 13.5.sp) },
                                minLines = 1,
                                maxLines = 3,
                                shape = RoundedCornerShape(14.dp),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    // 月度打卡日历
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text("月度打卡（轻点可补打/调整）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                IconButton(onClick = { shiftMonth(-1) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上个月")
                                }
                                Text("${viewYear}年${viewMonth}月", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                IconButton(onClick = { shiftMonth(1) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下个月")
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth()) {
                                HabitCheckIn.weekdayNames.forEach { w ->
                                    Text(
                                        w,
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            monthCells.chunked(7).forEach { week ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    week.forEach { cell ->
                                        val isTodayCell = cell.date == today
                                        val bg = when {
                                            !cell.inMonth -> Color.Transparent
                                            cell.completed -> habitColor
                                            cell.count > 0 -> habitColor.copy(alpha = 0.35f)
                                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                        }
                                        val fg = when {
                                            !cell.inMonth -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                            cell.completed -> if (habitColor.luminance() > 0.55f) Color(0xFF1E2230) else Color.White
                                            cell.isFuture || cell.beforeStart -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(vertical = 2.dp)
                                                .aspectRatio(1f)
                                                .clip(CircleShape)
                                                .background(bg)
                                                .then(
                                                    if (isTodayCell) Modifier.border(1.5.dp, habitColor, CircleShape) else Modifier,
                                                )
                                                .clickable(enabled = cell.inMonth && !cell.beforeStart && !cell.isFuture) {
                                                    toggleCell(cell)
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                "${cell.date.day}",
                                                fontSize = 12.sp,
                                                fontWeight = if (isTodayCell || cell.completed) FontWeight.Bold else FontWeight.Normal,
                                                color = fg,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 53 周年度热力图
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Text("年度坚持热力图（近 53 周）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(10.dp))
                            val emptyCellColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                            val scrollState = rememberScrollState(Int.MAX_VALUE)
                            val cellSize = 11.dp
                            val cellGap = 3.dp
                            val totalW = cellSize * heatmapCols.size + cellGap * (heatmapCols.size - 1).coerceAtLeast(0)
                            val totalH = cellSize * 7 + cellGap * 6
                            Box(Modifier.fillMaxWidth().horizontalScroll(scrollState)) {
                                Canvas(Modifier.width(totalW).height(totalH)) {
                                    val cs = cellSize.toPx()
                                    val gp = cellGap.toPx()
                                    val rad = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                                    heatmapCols.forEachIndexed { colIdx, col ->
                                        col.forEachIndexed { rowIdx, cell ->
                                            val c = when (cell.level) {
                                                1 -> habitColor.copy(alpha = 0.28f)
                                                2 -> habitColor.copy(alpha = 0.50f)
                                                3 -> habitColor.copy(alpha = 0.76f)
                                                4 -> habitColor
                                                else -> emptyCellColor
                                            }
                                            drawRoundRect(
                                                color = c,
                                                topLeft = Offset(colIdx * (cs + gp), rowIdx * (cs + gp)),
                                                size = Size(cs, cs),
                                                cornerRadius = rad,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun StatMetric(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
