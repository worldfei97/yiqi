package io.github.wufei.yiqi.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import kotlinx.coroutines.delay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.coroutines.launch

private data class HabitUiEntry(
    val habit: Habits,
    val status: HabitMath.TodayHabitStatus,
    val stats: HabitMath.HabitStats,
    val weekCounts: List<Int>,
)

/**
 * 习惯页：今日打卡（按晨间/午间/晚间/任意时段分组 + 本周已完成折叠区）与全部习惯管理（含已归档）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitsScreen(
    dark: Boolean,
    dataVersion: Int,
    drawerState: DrawerState,
    onBump: () -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onOpenDetail: (Long) -> Unit,
    onEditHabit: (Long?) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    var filterMode by rememberSaveable { mutableIntStateOf(0) } // 0 = 今日, 1 = 全部
    var quotaExpanded by rememberSaveable { mutableStateOf(false) }
    var archivedExpanded by rememberSaveable { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Habits?>(null) }
    var menuTarget by remember { mutableStateOf<Habits?>(null) }

    // 跨零点 / 从后台回到前台时刷新“今天”，避免停留在昨天的打卡状态。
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

    val now = System.currentTimeMillis()
    val today = remember(dataVersion, dayTick) { HabitMath.todayDate(now, Ui.zone) }
    val todayYmd = remember(today) { HabitMath.toYmd(today).toLong() }
    LaunchedEffect(today) {
        val nextMidnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(Ui.zone).toEpochMilliseconds()
        delay((nextMidnight - System.currentTimeMillis()).coerceAtLeast(1_000L) + 1_000L)
        dayTick++
    }

    val snapshot = remember(dataVersion) { AndroidDataCache.getOrLoad(app.db, dataVersion) }
    val entries = remember(snapshot, today) {
        val habits = snapshot.aliveHabits
        val logsByHabit = snapshot.habitLogsByHabit
        val monday = today.minus(DatePeriod(days = today.dayOfWeek.ordinal))
        habits.map { h ->
            val hLogs = logsByHabit[h._id].orEmpty()
            val byYmd = hLogs.associate { it.log_date.toInt() to it.count.toInt() }
            val weekCounts = (0..6).map { d ->
                byYmd[HabitMath.toYmd(monday.plus(DatePeriod(days = d)))] ?: 0
            }
            HabitUiEntry(
                habit = h,
                status = HabitMath.statusOnDate(h, hLogs, today),
                stats = HabitMath.computeStats(h, hLogs, today),
                weekCounts = weekCounts,
            )
        }
    }

    fun checkIn(h: Habits, delta: Int? = null) {
        val ts = System.currentTimeMillis()
        if (delta == null) {
            HabitCheckIn.toggleSingleOrIncrement(app.db, h, todayYmd, ts)
        } else {
            HabitCheckIn.incrementDay(app.db, h, todayYmd, delta, ts)
        }
        Reminders.rescheduleHabit(app, h._id)
        onBump()
    }

    fun toggleArchive(h: Habits) {
        val ts = System.currentTimeMillis()
        val next = if (h.archived == 0L) 1L else 0L
        app.db.yiqi.habitsQueries.setHabitArchived(next, ts, h._id)
        Reminders.rescheduleHabit(app, h._id)
        onBump()
    }

    val pendingCount = entries.count { it.status.bucket == HabitMath.TodayBucket.DUE_PENDING }
    val completedTodayCount = entries.count { it.status.bucket == HabitMath.TodayBucket.COMPLETED_TODAY }
    val todayTotal = pendingCount + completedTodayCount

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            ToyFab(
                container = Toy.macaronMint,
                content = Toy.macaronMintDeep,
                description = "新建习惯",
            ) { onEditHabit(null) }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "打开导航抽屉") }
                },
                title = { Text("习惯", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    IconButton(onClick = onOpenGlobalSearch) {
                        Icon(Icons.Filled.Search, "全局搜索")
                    }
                },
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                ToyChoicePill(
                    label = if (todayTotal > 0) "今日 $completedTodayCount/$todayTotal" else "今日",
                    selected = filterMode == 0,
                    onClick = { filterMode = 0 },
                    selectedFill = Toy.mint,
                    selectedText = Toy.macaronMintDeep,
                )
                ToyChoicePill(
                    label = if (entries.isNotEmpty()) "全部 ${entries.size}" else "全部",
                    selected = filterMode == 1,
                    onClick = { filterMode = 1 },
                    selectedFill = Toy.mint,
                    selectedText = Toy.macaronMintDeep,
                )
            }

            if (entries.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                        HabitMascot(size = 104.dp)
                        Spacer(Modifier.height(12.dp))
                        Text("养成每天的小习惯", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text("轻点右下角 + 建立每天或每周规律打卡", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else if (filterMode == 0) {
                val todayCards = entries.filter {
                    it.status.bucket == HabitMath.TodayBucket.DUE_PENDING ||
                        it.status.bucket == HabitMath.TodayBucket.COMPLETED_TODAY
                }
                val quotaMetCards = entries.filter { it.status.bucket == HabitMath.TodayBucket.WEEKLY_QUOTA_MET }

                if (todayCards.isEmpty() && quotaMetCards.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                            HabitMascot(size = 104.dp)
                            Spacer(Modifier.height(12.dp))
                            Text("今天没有待打卡的习惯", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                            Spacer(Modifier.height(4.dp))
                            Text("切换到「全部」可查看休息日与已归档习惯", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                    ) {
                        HabitCheckIn.periodOrder.forEach { period ->
                            val group = todayCards.filter { it.habit.period_tag.toInt() == period }
                            if (group.isNotEmpty()) {
                                item(key = "period-$period") {
                                    Text(
                                        HabitCheckIn.periodLabel(period.toLong()),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                                    )
                                }
                                items(group.size, key = { "h-today-${group[it].habit._id}" }) { idx ->
                                    val entry = group[idx]
                                    HabitCard(
                                        dark = dark,
                                        entry = entry,
                                        todayIdx = today.dayOfWeek.ordinal,
                                        onOpenDetail = { onOpenDetail(entry.habit._id) },
                                        onLongClick = { menuTarget = entry.habit },
                                        onCheckIn = { checkIn(entry.habit) },
                                        onDecrement = { checkIn(entry.habit, -1) },
                                        onDelete = { deleteTarget = entry.habit },
                                    )
                                }
                            }
                        }

                        if (quotaMetCards.isNotEmpty()) {
                            item(key = "head-quota-met") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable { quotaExpanded = !quotaExpanded }
                                        .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
                                ) {
                                    Text(
                                        "本周已完成",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "${quotaMetCards.size}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        if (quotaExpanded) "▾" else "▸",
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                }
                            }
                            if (quotaExpanded) {
                                items(quotaMetCards.size, key = { "h-quota-${quotaMetCards[it].habit._id}" }) { idx ->
                                    val entry = quotaMetCards[idx]
                                    HabitCard(
                                        dark = dark,
                                        entry = entry,
                                        extraTag = "本周已达标 · 可加练",
                                        todayIdx = today.dayOfWeek.ordinal,
                                        onOpenDetail = { onOpenDetail(entry.habit._id) },
                                        onLongClick = { menuTarget = entry.habit },
                                        onCheckIn = { checkIn(entry.habit) },
                                        onDecrement = { checkIn(entry.habit, -1) },
                                        onDelete = { deleteTarget = entry.habit },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val activeEntries = entries.filter { it.habit.archived == 0L }
                val archivedEntries = entries.filter { it.habit.archived != 0L }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                ) {
                    if (activeEntries.isNotEmpty()) {
                        item(key = "all-active-head") {
                            Text(
                                "进行中 (${activeEntries.size})",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
                            )
                        }
                        items(activeEntries.size, key = { "h-all-${activeEntries[it].habit._id}" }) { idx ->
                            val entry = activeEntries[idx]
                            val tag = when (entry.status.bucket) {
                                HabitMath.TodayBucket.REST_DAY -> "今日休息"
                                HabitMath.TodayBucket.NOT_STARTED -> "未开始"
                                HabitMath.TodayBucket.WEEKLY_QUOTA_MET -> "本周已达标"
                                else -> null
                            }
                            HabitCard(
                                dark = dark,
                                entry = entry,
                                extraTag = tag,
                                todayIdx = today.dayOfWeek.ordinal,
                                onOpenDetail = { onOpenDetail(entry.habit._id) },
                                onLongClick = { menuTarget = entry.habit },
                                onCheckIn = { checkIn(entry.habit) },
                                onDecrement = { checkIn(entry.habit, -1) },
                                onDelete = { deleteTarget = entry.habit },
                            )
                        }
                    }
                    if (archivedEntries.isNotEmpty()) {
                        item(key = "all-archived-head") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable { archivedExpanded = !archivedExpanded }
                                    .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
                            ) {
                                Text(
                                    "已归档 (${archivedEntries.size})",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    if (archivedExpanded) "▾" else "▸",
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                        if (archivedExpanded) {
                            items(archivedEntries.size, key = { "h-arch-${archivedEntries[it].habit._id}" }) { idx ->
                                val entry = archivedEntries[idx]
                                ArchivedHabitCard(
                                    dark = dark,
                                    entry = entry,
                                    onOpenDetail = { onOpenDetail(entry.habit._id) },
                                    onRestoreActive = { toggleArchive(entry.habit) },
                                    onDelete = { deleteTarget = entry.habit },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    menuTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { menuTarget = null },
            title = { Text(target.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { menuTarget = null; onEditHabit(target._id) }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    ) { Text("编辑习惯", fontSize = 15.sp) }
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { menuTarget = null; toggleArchive(target) }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    ) { Text(if (target.archived == 0L) "暂停归档" else "恢复打卡", fontSize = 15.sp) }
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { menuTarget = null; deleteTarget = target }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    ) { Text("删除习惯", fontSize = 15.sp, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { menuTarget = null }) { Text("取消") } },
        )
    }

    deleteTarget?.let { target ->
        val dissolve = LocalDissolveController.current
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除习惯") },
            text = { Text("将「${target.title}」移入回收站？可在回收站恢复，历史打卡记录保留。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    val commit = {
                        val ts = System.currentTimeMillis()
                        app.db.yiqi.habitsQueries.softDeleteHabit(ts, ts, target._id)
                        Reminders.rescheduleAll(app)
                        onBump()
                    }
                    if (dissolve != null) dissolve.trigger("habit-${target._id}", DissolvePreset.SHATTER, commit) else commit()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HabitCard(
    dark: Boolean,
    entry: HabitUiEntry,
    extraTag: String? = null,
    todayIdx: Int = 0,
    onOpenDetail: () -> Unit,
    onLongClick: () -> Unit = {},
    onCheckIn: () -> Unit,
    onDecrement: () -> Unit,
    onDelete: () -> Unit,
) {
    val h = entry.habit
    val status = entry.status
    val stats = entry.stats
    val habitColor = Pal.paint(Color(h.color.toInt()), dark)
    // 高亮度习惯色（鹅黄/浅青等）作正文时压深，浅色模式下保证可读
    val habitInk = if (!dark && habitColor.luminance() > 0.55f) {
        Toy.blend(habitColor, MaterialTheme.colorScheme.onSurface, 0.42f)
    } else habitColor
    val currentOnDelete by rememberUpdatedState(onDelete)
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false
    })

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            if (LocalDissolveController.current?.isHidden("habit-${h._id}") != true) {
                Box(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp)
                        .background(MaterialTheme.colorScheme.error, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 20.dp), tint = MaterialTheme.colorScheme.onError)
                }
            }
        },
    ) {
        val habitCardShape = RoundedCornerShape(18.dp)
        Surface(
            shape = habitCardShape,
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .toyShadow(habitCardShape, 2.dp)
                .dissolvable("habit-${h._id}")
                .clip(habitCardShape)
                .combinedClickable(onClick = onOpenDetail, onLongClick = onLongClick),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(habitColor.copy(alpha = if (dark) 0.22f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(listIcon(h.icon), null, Modifier.size(20.dp), tint = habitColor)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            h.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!extraTag.isNullOrBlank()) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            ) {
                                Text(extraTag, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    val streakText = if (h.freq_type.toInt() == HabitMath.FreqType.WEEKLY_QUOTA) {
                        "本周 ${status.weekCompletedDays}/${status.weeklyQuota ?: h.freq_value} 天 · 连续 ${stats.currentWeekStreak} 周"
                    } else {
                        "${HabitCheckIn.freqSummary(h)} · 连续 ${stats.currentDayStreak} 天"
                    }
                    val countPart = if (status.targetCount > 1) {
                        " · 今日 ${status.todayCount}/${status.targetCount}${h.unit}"
                    } else ""
                    Text(
                        streakText + countPart,
                        fontSize = 12.sp,
                        color = if (status.isTodayCompleted) habitInk else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        val targetCount = status.targetCount.coerceAtLeast(1)
                        entry.weekCounts.forEachIndexed { idx, cnt ->
                            val isTodayDot = idx == todayIdx
                            val isDone = cnt >= targetCount
                            val dotBg = when {
                                isDone -> habitColor
                                cnt > 0 -> habitColor.copy(alpha = 0.42f)
                                idx > todayIdx -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                            }
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(dotBg)
                                    .then(
                                        if (isTodayDot) Modifier.border(1.3.dp, habitColor, CircleShape) else Modifier,
                                    ),
                            )
                        }
                    }
                }
                if (status.targetCount > 1 && status.todayCount > 0) {
                    TextButton(
                        onClick = onDecrement,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) {
                        Text("-1", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HabitCheckButton(
                    todayCount = status.todayCount,
                    targetCount = status.targetCount,
                    completed = status.isTodayCompleted,
                    accentColor = habitColor,
                    title = h.title,
                    onClick = onCheckIn,
                )
            }
        }
    }
}

@Composable
private fun ArchivedHabitCard(
    dark: Boolean,
    entry: HabitUiEntry,
    onOpenDetail: () -> Unit,
    onRestoreActive: () -> Unit,
    onDelete: () -> Unit,
) {
    val h = entry.habit
    val habitColor = Pal.paint(Color(h.color.toInt()), dark)
    val currentOnDelete by rememberUpdatedState(onDelete)
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false
    })
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            if (LocalDissolveController.current?.isHidden("habit-${h._id}") != true) {
                Box(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp)
                        .background(MaterialTheme.colorScheme.error, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 20.dp), tint = MaterialTheme.colorScheme.onError)
                }
            }
        },
    ) {
        val habitDoneShape = RoundedCornerShape(18.dp)
        Surface(
            shape = habitDoneShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .toyShadow(habitDoneShape, 1.5.dp)
                .dissolvable("habit-${h._id}")
                .clip(habitDoneShape)
                .clickable(onClick = onOpenDetail),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(listIcon(h.icon), null, Modifier.size(19.dp), tint = habitColor.copy(alpha = 0.7f))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(h.title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("已暂停 · 累计达标 ${entry.stats.totalCompletedDays} 天", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
                TextButton(onClick = onRestoreActive) { Text("恢复打卡") }
            }
        }
    }
}

@Composable
internal fun HabitCheckButton(
    todayCount: Int,
    targetCount: Int,
    completed: Boolean,
    accentColor: Color,
    title: String,
    onClick: () -> Unit,
) {
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    // 亮黄色/自定义浅色习惯底上改用深墨色勾选，避免白勾看不见
    val onAccent = if (accentColor.luminance() > 0.55f) Color(0xFF1E2230) else Color.White
    // 画在浅色背景上的 +1 / 勾选需要更深的同色文字
    val accentInk = if (MaterialTheme.colorScheme.background.luminance() > 0.4f && accentColor.luminance() > 0.55f) {
        Toy.blend(accentColor, MaterialTheme.colorScheme.onSurface, 0.42f)
    } else accentColor
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .semantics { contentDescription = "打卡 $title" }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (targetCount <= 1) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(if (completed) accentColor else Color.Transparent, CircleShape)
                    .border(2.dp, if (completed) accentColor else trackColor, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (completed) {
                    Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = onAccent)
                }
            }
        } else {
            val progress = (todayCount.toFloat() / targetCount.toFloat()).coerceIn(0f, 1f)
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 3.dp.toPx()
                    drawArc(
                        color = trackColor.copy(alpha = 0.6f),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                    if (progress > 0f) {
                        drawArc(
                            color = accentColor,
                            startAngle = -90f,
                            sweepAngle = 360f * progress,
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
                if (completed) {
                    Icon(Icons.Filled.Check, null, Modifier.size(15.dp), tint = accentInk)
                } else {
                    Text(
                        "+1",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (todayCount > 0) accentInk else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
