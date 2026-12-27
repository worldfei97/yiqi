package io.github.wufei.yiqi.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import kotlinx.datetime.LocalDate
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import java.util.UUID

/** 打卡工具：单次勾选 / 计次递增 / 指定日补打（桌面与 Android 共用同一幂等语义）。 */
object HabitCheckIn {
    val periodOrder = listOf(
        HabitMath.PeriodTag.MORNING,
        HabitMath.PeriodTag.NOON,
        HabitMath.PeriodTag.EVENING,
        HabitMath.PeriodTag.ANY,
    )

    fun periodLabel(periodTag: Long): String = when (periodTag.toInt()) {
        HabitMath.PeriodTag.MORNING -> "晨间"
        HabitMath.PeriodTag.NOON -> "午间"
        HabitMath.PeriodTag.EVENING -> "晚间"
        else -> "任意时段"
    }

    val weekdayNames = listOf("一", "二", "三", "四", "五", "六", "日")

    fun freqSummary(habit: Habits): String = when (habit.freq_type.toInt()) {
        HabitMath.FreqType.WEEKLY_DAYS -> {
            val mask = habit.freq_value.toInt()
            if (mask == 31) "工作日" else {
                val days = (0..6).filter { (mask and (1 shl it)) != 0 }.joinToString("、") { "周${weekdayNames[it]}" }
                days.ifBlank { "每周指定日" }
            }
        }
        HabitMath.FreqType.WEEKLY_QUOTA -> "每周 ${habit.freq_value.coerceIn(1L, 7L)} 天"
        else -> "每天"
    }

    fun remindLabel(remindMinutes: Long?): String {
        if (remindMinutes == null) return "未开启"
        val m = remindMinutes.toInt().coerceIn(0, 1439)
        return "%02d:%02d".format(m / 60, m % 60)
    }

    private fun dismissIfGoalReached(habit: Habits, ymd: Long, count: Int, nowMillis: Long) {
        val todayYmd = HabitMath.todayYmd(nowMillis, desktopZone).toLong()
        if (ymd == todayYmd && count.toLong() >= habit.target_count.coerceAtLeast(1L)) {
            DesktopApp.dismissHabitAlertsIfMatches(habit._id)
        }
    }

    fun setDayCount(habit: Habits, ymd: Long, newCount: Int, nowMillis: Long) {
        setDayCountIn(DesktopApp.db, habit, ymd, newCount, nowMillis)
        dismissIfGoalReached(habit, ymd, newCount, nowMillis)
    }

    internal fun setDayCountIn(db: Db, habit: Habits, ymd: Long, newCount: Int, nowMillis: Long) {
        val clamped = newCount.coerceAtLeast(0).toLong()
        db.yiqi.transaction {
            val existing = db.yiqi.habit_logsQueries.selectLogForDay(habit._id, ymd).executeAsOneOrNull()
            if (existing == null) {
                if (clamped > 0L) {
                    db.yiqi.habit_logsQueries.insertLog(
                        habit = habit._id,
                        habit_uuid = habit.uuid.orEmpty(),
                        log_date = ymd,
                        count = clamped,
                        memo = "",
                        created = nowMillis,
                        uuid = UUID.randomUUID().toString(),
                        updated_at = nowMillis,
                    )
                }
            } else {
                db.yiqi.habit_logsQueries.updateLog(
                    count = clamped,
                    memo = existing.memo,
                    deleted = 0L,
                    updated_at = nowMillis,
                    _id = existing._id,
                )
            }
        }
    }

    fun incrementDay(habit: Habits, ymd: Long, delta: Int, nowMillis: Long): Int {
        val next = incrementDayIn(DesktopApp.db, habit, ymd, delta, nowMillis)
        dismissIfGoalReached(habit, ymd, next, nowMillis)
        return next
    }

    internal fun incrementDayIn(db: Db, habit: Habits, ymd: Long, delta: Int, nowMillis: Long): Int {
        val current = db.yiqi.habit_logsQueries.selectLogForDay(habit._id, ymd).executeAsOneOrNull()
            ?.takeIf { it.deleted == 0L }?.count?.toInt() ?: 0
        val next = (current + delta).coerceAtLeast(0)
        setDayCountIn(db, habit, ymd, next, nowMillis)
        return next
    }

    fun toggleSingleOrIncrement(habit: Habits, ymd: Long, nowMillis: Long): Int {
        val next = toggleSingleOrIncrementIn(DesktopApp.db, habit, ymd, nowMillis)
        dismissIfGoalReached(habit, ymd, next, nowMillis)
        return next
    }

    internal fun toggleSingleOrIncrementIn(db: Db, habit: Habits, ymd: Long, nowMillis: Long): Int {
        val current = db.yiqi.habit_logsQueries.selectLogForDay(habit._id, ymd).executeAsOneOrNull()
            ?.takeIf { it.deleted == 0L }?.count?.toInt() ?: 0
        val target = habit.target_count.toInt().coerceAtLeast(1)
        val next = if (target <= 1) {
            if (current >= 1) 0 else 1
        } else {
            current + 1
        }
        setDayCountIn(db, habit, ymd, next, nowMillis)
        return next
    }
}

private data class WeekDot(
    val completed: Boolean,
    val scheduled: Boolean,
    val future: Boolean,
)

private data class DesktopHabitEntry(
    val habit: Habits,
    val status: HabitMath.TodayHabitStatus,
    val stats: HabitMath.HabitStats,
    val weekDots: List<WeekDot>,
)

/** Windows 习惯域：今日打卡（按时段分组 + 本周达标折叠）、全部/归档管理、详情统计。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HabitsPane(
    dark: Boolean,
    version: Long,
    filterMode: Int = 0,
    onFilterChange: (Int) -> Unit = {},
    onEdit: (Long?) -> Unit,
    onOpenDetail: (Long) -> Unit,
    onModalStateChange: (Boolean) -> Unit = {},
) {
    val db = DesktopApp.db
    var quotaExpanded by remember { mutableStateOf(false) }
    var archivedExpanded by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Habits?>(null) }

    val localModalOpen = deleteTarget != null
    LaunchedEffect(localModalOpen) { onModalStateChange(localModalOpen) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }
    val habitScroll = rememberScrollState()

    val minuteTick = DesktopApp.minuteTick.value
    val today = remember(version, minuteTick) { HabitMath.todayDate(System.currentTimeMillis(), desktopZone) }
    val entries = remember(version, today) {
        val habits = db.yiqi.habitsQueries.selectAliveHabits().executeAsList()
        val logsByHabit = db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy { it.habit }
        habits.map { h ->
            val logs = logsByHabit[h._id].orEmpty()
            val monday = today.minus(DatePeriod(days = today.dayOfWeek.ordinal))
            val target = h.target_count.toInt().coerceAtLeast(1)
            val dots = (0..6).map { offset ->
                val d = monday.plus(DatePeriod(days = offset))
                val ymd = HabitMath.toYmd(d)
                val bucket = HabitMath.statusOnDate(h, logs, d).bucket
                val count = logs.firstOrNull { it.log_date.toInt() == ymd }?.count?.toInt() ?: 0
                WeekDot(
                    completed = count >= target,
                    scheduled = bucket == HabitMath.TodayBucket.DUE_PENDING ||
                        bucket == HabitMath.TodayBucket.COMPLETED_TODAY ||
                        bucket == HabitMath.TodayBucket.WEEKLY_QUOTA_MET,
                    future = d > today,
                )
            }
            DesktopHabitEntry(
                h,
                HabitMath.statusOnDate(h, logs, today),
                HabitMath.computeStats(h, logs, today),
                dots,
            )
        }
    }

    fun checkIn(habit: Habits, delta: Int? = null) {
        val checkInNow = System.currentTimeMillis()
        val liveTodayYmd = HabitMath.todayYmd(checkInNow, desktopZone).toLong()
        val next = if (delta == null) HabitCheckIn.toggleSingleOrIncrement(habit, liveTodayYmd, checkInNow)
        else HabitCheckIn.incrementDay(habit, liveTodayYmd, delta, checkInNow)
        DesktopApp.bump()
        if (next >= habit.target_count.toInt().coerceAtLeast(1)) {
            DesktopPetController.onYiqiGoalCompleted(habit.title)
        }
    }

    val pending = entries.count { it.status.bucket == HabitMath.TodayBucket.DUE_PENDING }
    val completed = entries.count { it.status.bucket == HabitMath.TodayBucket.COMPLETED_TODAY }
    val todayTotal = pending + completed
    var hideDone by remember { mutableStateOf(DesktopApp.prefValue("habit_hide_done").toBoolean()) }
    val todayCards = entries.filter {
        it.status.bucket == HabitMath.TodayBucket.DUE_PENDING || (!hideDone && it.status.bucket == HabitMath.TodayBucket.COMPLETED_TODAY)
    }
    val quotaMet = entries.filter { it.status.bucket == HabitMath.TodayBucket.WEEKLY_QUOTA_MET }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val contentWidth = if (maxWidth > 1180.dp) 1180.dp else maxWidth
        val columns = habitColumnCount(contentWidth.value)
        Column(Modifier.widthIn(max = 1180.dp).fillMaxSize().padding(horizontal = DesignTokens.pagePaddingH, vertical = DesignTokens.pagePaddingV)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("习惯", fontSize = DesignTokens.pageTitle, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text(
                    "今日 $completed/$todayTotal",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.width(2.dp))
                DesktopHelpTooltipIcon("隔天自动翻篇，绝不堆积逾期焦虑，只记录连续坚持", dark)
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onEdit(null) },
                    shape = RoundedCornerShape(DesignTokens.button),
                    modifier = Modifier.height(36.dp),
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建习惯", fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HabitFilterPill("今日", selected = filterMode == 0, dark = dark) { onFilterChange(0) }
                HabitFilterPill(
                    if (entries.isEmpty()) "全部" else "全部 ${entries.size}",
                    selected = filterMode == 1,
                    dark = dark,
                ) { onFilterChange(1) }
                if (filterMode == 0 && (completed > 0 || hideDone)) {
                    HabitFilterPill(if (hideDone) "显示已完成 $completed" else "收起已完成 $completed", hideDone, dark) {
                        hideDone = !hideDone
                        DesktopApp.setPref("habit_hide_done", hideDone.toString())
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            if (entries.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    EmptyMascotState(
                        text = "养成每天的小习惯",
                        kind = DomainKind.HABIT,
                        hint = "点击右上角「新建习惯」，让每一次打卡都算数",
                    )
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize().verticalScroll(habitScroll).padding(end = 10.dp)) {
                    if (filterMode == 0) {
                        if (todayTotal > 0 && pending == 0 && completed == todayTotal) {
                            val habitInk = Candy.ink(DomainKind.HABIT, dark)
                            val habitSoft = Candy.soft(DomainKind.HABIT, dark)
                            Surface(
                                shape = RoundedCornerShape(DesignTokens.card),
                                color = habitSoft,
                                border = BorderStroke(1.dp, habitInk.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Icon(Icons.Filled.Check, contentDescription = null, tint = habitInk, modifier = Modifier.size(16.dp))
                                    Text(
                                        "今日 $completed 项习惯已全部达成，明天继续轻装上阵",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = habitInk,
                                    )
                                }
                            }
                        }
                        if (todayCards.isEmpty() && quotaMet.isEmpty()) {
                            Text(
                                if (hideDone && completed > 0) "今日打卡已完成" else "今天没有待打卡的习惯，切到「全部」可看休息日与已归档习惯",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp),
                            )
                        }
                        HabitCheckIn.periodOrder.forEach { period ->
                            val group = todayCards.filter { it.habit.period_tag.toInt() == period }
                            if (group.isNotEmpty()) {
                                Text(
                                    HabitCheckIn.periodLabel(period.toLong()),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                                )
                                HabitCardGrid(
                                    entries = group,
                                    columns = columns,
                                    dark = dark,
                                    tag = { null },
                                    onOpenDetail = { onOpenDetail(it.habit._id) },
                                    onEdit = { onEdit(it.habit._id) },
                                    onCheckIn = { checkIn(it.habit) },
                                    onDecrement = { checkIn(it.habit, -1) },
                                    onDelete = { deleteTarget = it.habit },
                                )
                            }
                        }
                        if (quotaMet.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { quotaExpanded = !quotaExpanded }.padding(vertical = 10.dp),
                            ) {
                                Text("本周已完成 ${quotaMet.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                Text(if (quotaExpanded) "▾" else "▸", color = MaterialTheme.colorScheme.outline)
                            }
                            if (quotaExpanded) {
                                HabitCardGrid(
                                    entries = quotaMet,
                                    columns = columns,
                                    dark = dark,
                                    tag = { "本周已达标 · 可加练" },
                                    onOpenDetail = { onOpenDetail(it.habit._id) },
                                    onEdit = { onEdit(it.habit._id) },
                                    onCheckIn = { checkIn(it.habit) },
                                    onDecrement = { checkIn(it.habit, -1) },
                                    onDelete = { deleteTarget = it.habit },
                                )
                            }
                        }
                    } else {
                        val active = entries.filter { it.habit.archived == 0L }
                        val archived = entries.filter { it.habit.archived != 0L }
                        if (active.isNotEmpty()) {
                            Text("进行中 ${active.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
                            HabitCardGrid(
                                entries = active,
                                columns = columns,
                                dark = dark,
                                tag = { entry ->
                                    when (entry.status.bucket) {
                                        HabitMath.TodayBucket.REST_DAY -> "今日休息"
                                        HabitMath.TodayBucket.NOT_STARTED -> "未开始"
                                        HabitMath.TodayBucket.WEEKLY_QUOTA_MET -> "本周已达标"
                                        else -> null
                                    }
                                },
                                onOpenDetail = { onOpenDetail(it.habit._id) },
                                onEdit = { onEdit(it.habit._id) },
                                onCheckIn = { checkIn(it.habit) },
                                onDecrement = { checkIn(it.habit, -1) },
                                onDelete = { deleteTarget = it.habit },
                            )
                        }
                        if (archived.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { archivedExpanded = !archivedExpanded }.padding(vertical = 12.dp),
                            ) {
                                Text("已归档 ${archived.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f))
                                Text(if (archivedExpanded) "▾" else "▸", color = MaterialTheme.colorScheme.outline)
                            }
                            if (archivedExpanded) {
                                archived.forEach { entry ->
                                    val h = entry.habit
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).clickable { onOpenDetail(h._id) },
                                    ) {
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(listIcon(h.icon), null, Modifier.size(18.dp), tint = Pal.paint(Color(h.color.toInt()), dark))
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(h.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("已暂停 · 累计达标 ${entry.stats.totalCompletedDays} 天", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                            }
                                            TextButton(onClick = {
                                                val ts = System.currentTimeMillis()
                                                db.yiqi.habitsQueries.setHabitArchived(0L, ts, h._id)
                                                DesktopApp.bump()
                                            }) { Text("恢复打卡") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
                DesktopVerticalScrollbar(habitScroll)
                }
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除习惯") },
            text = { Text("将「${target.title}」移入回收站？可在回收站恢复，历史打卡保留。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    val ts = System.currentTimeMillis()
                    db.yiqi.habitsQueries.softDeleteHabit(ts, ts, target._id)
                    DesktopApp.bump()
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun HabitCard(
    dark: Boolean,
    entry: DesktopHabitEntry,
    extraTag: String?,
    modifier: Modifier = Modifier,
    onOpenDetail: () -> Unit,
    onEdit: () -> Unit,
    onCheckIn: () -> Unit,
    onDecrement: () -> Unit,
    onDelete: () -> Unit,
) {
    val h = entry.habit
    val status = entry.status
    val color = Pal.paint(Color(h.color.toInt()), dark)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val density = LocalDensity.current
    var contextMenuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }

    Box(modifier) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.card),
            color = when {
                hovered || focused -> Pal.hoverSurfaceBg(dark)
                status.isTodayCompleted -> MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                else -> MaterialTheme.colorScheme.surface
            },
            border = if (focused) {
                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            } else if (hovered) {
                BorderStroke(1.dp, color.copy(alpha = 0.4f))
            } else {
                Pal.subtleCardBorder(MaterialTheme.colorScheme)
            },
            modifier = Modifier.fillMaxWidth()
                .hoverLift(hovered, RoundedCornerShape(Pal.radiusCard))
                .hoverable(interaction)
                .focusable(interactionSource = interaction)
                .pointerInput(h._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                }
                                contextMenuOpen = true
                            }
                        }
                    }
                }
                .clip(RoundedCornerShape(Pal.radiusCard))
                .clickable(onClick = onOpenDetail),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(color.copy(alpha = if (dark) 0.22f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(listIcon(h.icon), null, Modifier.size(19.dp), tint = color) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(h.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (!extraTag.isNullOrBlank()) {
                            Text(
                                extraTag,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    val streak = if (h.freq_type.toInt() == HabitMath.FreqType.WEEKLY_QUOTA) {
                        "本周 ${status.weekCompletedDays}/${status.weeklyQuota ?: h.freq_value} 天 · 连续 ${entry.stats.currentWeekStreak} 周"
                    } else {
                        "${HabitCheckIn.freqSummary(h)} · 连续 ${entry.stats.currentDayStreak} 天"
                    }
                    val countPart = if (status.targetCount > 1) " · 今日 ${status.todayCount}/${status.targetCount}${h.unit}" else ""
                    val habitTextColor = Pal.projectTextTint(Color(h.color.toInt()), dark)
                    Text(streak + countPart, fontSize = 12.sp, color = if (status.isTodayCompleted) habitTextColor else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 5.dp),
                    ) {
                        entry.weekDots.forEach { dot ->
                            val dotColor = when {
                                dot.completed -> color
                                dot.future -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                dot.scheduled -> color.copy(alpha = 0.22f)
                                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                            }
                            Box(
                                Modifier.size(7.dp).clip(CircleShape).background(dotColor)
                                    .then(
                                        if (dot.scheduled && !dot.completed && !dot.future) {
                                            Modifier.border(1.dp, color.copy(alpha = 0.55f), CircleShape)
                                        } else Modifier
                                    ),
                            )
                        }
                    }
                }
                val showActions = hovered || focused || contextMenuOpen
                if (showActions) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 2.dp),
                    ) {
                        DesktopTooltip("编辑习惯") {
                            IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Filled.Edit, "编辑习惯", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                        DesktopTooltip("删除习惯") {
                            IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Filled.Delete, "删除", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
                if (status.targetCount > 1 && status.todayCount > 0) {
                    TextButton(onClick = onDecrement, modifier = Modifier.heightIn(min = 30.dp)) { Text("-1", fontSize = 12.sp) }
                }
                HabitCheckButton(status.todayCount, status.targetCount, status.isTodayCompleted, color, onCheckIn)
            }
        }
        DesktopContextMenu(
            expanded = contextMenuOpen,
            offset = menuOffset,
            onDismissRequest = { contextMenuOpen = false },
        ) {
            DesktopMenuItem("编辑习惯", Icons.Filled.Edit) { contextMenuOpen = false; onEdit() }
            DesktopMenuItem("查看详情", Icons.Filled.DateRange) { contextMenuOpen = false; onOpenDetail() }
            DesktopMenuDivider()
            DesktopMenuItem("删除习惯", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { contextMenuOpen = false; onDelete() }
        }
    }
}

@Composable
private fun HabitFilterPill(label: String, selected: Boolean, dark: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(DesignTokens.chip))
            .background(
                when {
                    selected -> Candy.soft(DomainKind.HABIT, dark)
                    hovered -> Pal.hoverSurfaceBg(dark)
                    else -> Pal.subtleSurfaceBg(dark)
                },
            )
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Candy.ink(DomainKind.HABIT, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 2~3 列自适应习惯卡片矩阵（大屏一屏多览）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HabitCardGrid(
    entries: List<DesktopHabitEntry>,
    columns: Int,
    dark: Boolean,
    tag: (DesktopHabitEntry) -> String?,
    onOpenDetail: (DesktopHabitEntry) -> Unit,
    onEdit: (DesktopHabitEntry) -> Unit,
    onCheckIn: (DesktopHabitEntry) -> Unit,
    onDecrement: (DesktopHabitEntry) -> Unit,
    onDelete: (DesktopHabitEntry) -> Unit,
) {
    // Row 在扣除边距、滚动条和列间距后分配实际像素，避免高 DPI 下取整导致换行。
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        entries.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { entry ->
                    HabitCard(
                        dark = dark,
                        entry = entry,
                        extraTag = tag(entry),
                        modifier = Modifier.weight(1f),
                        onOpenDetail = { onOpenDetail(entry) },
                        onEdit = { onEdit(entry) },
                        onCheckIn = { onCheckIn(entry) },
                        onDecrement = { onDecrement(entry) },
                        onDelete = { onDelete(entry) },
                    )
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

internal fun habitColumnCount(widthDp: Float) = when {
    widthDp < 700f -> 1
    widthDp < 1040f -> 2
    else -> 3
}

@Composable
private fun HabitCheckButton(todayCount: Int, targetCount: Int, completed: Boolean, accent: Color, onClick: () -> Unit) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val scale = remember { Animatable(1f) }
    var prevCount by remember { mutableIntStateOf(todayCount) }
    LaunchedEffect(todayCount, completed) {
        val progressed = todayCount > prevCount
        prevCount = todayCount
        if (progressed && Pal.dynamicMotion) {
            scale.animateTo(1.18f, animationSpec = tween(90))
            scale.animateTo(0.95f, animationSpec = tween(80))
            scale.animateTo(1f, animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f))
        } else if (!Pal.dynamicMotion && scale.value != 1f) {
            scale.snapTo(1f)
        }
    }
    Box(
        Modifier.size(42.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (targetCount <= 1) {
            Box(
                Modifier.size(26.dp)
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                    }
                    .background(if (completed) accent else Color.Transparent, CircleShape)
                    .border(2.dp, if (completed) accent else track, CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (completed) Icon(Icons.Filled.Check, null, Modifier.size(15.dp), tint = Pal.onAccent(accent)) }
        } else {
            val progress = (todayCount.toFloat() / targetCount.toFloat()).coerceIn(0f, 1f)
            Box(
                Modifier.size(32.dp).graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 3.dp.toPx()
                    drawArc(track.copy(alpha = 0.6f), -90f, 360f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    if (progress > 0f) {
                        drawArc(accent, -90f, 360f * progress, false, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    }
                }
                if (completed) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = accent)
                else Text("+1", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (todayCount > 0) accent else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 习惯编辑器：新建 / 编辑 / 从想法一键转习惯。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HabitEditorDialog(
    habitId: Long?,
    sourceIdeaId: Long? = null,
    prefillTitle: String = "",
    prefillDescription: String = "",
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.3f
    val existing = remember(habitId) { habitId?.let { db.yiqi.habitsQueries.selectHabitById(it).executeAsOneOrNull() } }
    val today = HabitMath.todayDate(System.currentTimeMillis(), desktopZone)
    var title by remember(habitId, sourceIdeaId) { mutableStateOf(existing?.title ?: prefillTitle) }
    var description by remember(habitId, sourceIdeaId) { mutableStateOf(existing?.description ?: prefillDescription) }
    var icon by remember(habitId) { mutableStateOf(existing?.icon ?: 0L) }
    var color by remember(habitId) { mutableStateOf(existing?.let { Color(it.color.toInt()) } ?: Pal.listColors.first()) }
    var periodTag by remember(habitId) { mutableIntStateOf(existing?.period_tag?.toInt() ?: HabitMath.PeriodTag.ANY) }
    var freqType by remember(habitId) { mutableIntStateOf(existing?.freq_type?.toInt() ?: HabitMath.FreqType.DAILY) }
    var weeklyMask by remember(habitId) {
        mutableIntStateOf(
            if (existing?.freq_type?.toInt() == HabitMath.FreqType.WEEKLY_DAYS) existing.freq_value.toInt().takeIf { it and 0x7F != 0 } ?: 31 else 31,
        )
    }
    var quota by remember(habitId) {
        mutableIntStateOf(if (existing?.freq_type?.toInt() == HabitMath.FreqType.WEEKLY_QUOTA) existing.freq_value.toInt().coerceIn(1, 7) else 3)
    }
    var targetCount by remember(habitId) { mutableIntStateOf(existing?.target_count?.toInt()?.coerceAtLeast(1) ?: 1) }
    var unit by remember(habitId) { mutableStateOf(existing?.unit ?: "次") }
    var remindEnabled by remember(habitId) { mutableStateOf(existing?.remind_time != null) }
    var remindText by remember(habitId) {
        mutableStateOf(existing?.remind_time?.let { m -> "%02d:%02d".format((m.toInt() / 60).coerceIn(0, 23), (m.toInt() % 60).coerceIn(0, 59)) } ?: "09:00")
    }
    var archived by remember(habitId) { mutableStateOf((existing?.archived ?: 0L) != 0L) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val effectiveFreqValue = when (freqType) {
        HabitMath.FreqType.WEEKLY_DAYS -> weeklyMask.takeIf { it and 0x7F != 0 } ?: HabitMath.dayBit(today)
        HabitMath.FreqType.WEEKLY_QUOTA -> quota.coerceIn(1, 7)
        else -> 1
    }.toLong()
    val remindParts = remindText.split(":")
    val remindHour = remindParts.getOrNull(0)?.toIntOrNull()
    val remindMinute = remindParts.getOrNull(1)?.toIntOrNull()
    val remindValid = !remindEnabled ||
        (remindParts.size == 2 && remindHour != null && remindMinute != null &&
            remindHour in 0..23 && remindMinute in 0..59 && remindText.length in 4..5)
    val remindMinutes = if (!remindEnabled || !remindValid) null else (remindHour!! * 60 + remindMinute!!).toLong()
    val canSave = title.isNotBlank() && remindValid &&
        (freqType != HabitMath.FreqType.WEEKLY_DAYS || weeklyMask and 0x7F != 0)

    // 未保存退出防丢稿：与表单初值逐项比对
    val hasUnsavedChanges = title.trim() != (existing?.title ?: prefillTitle) ||
        description.trim() != (existing?.description ?: prefillDescription) ||
        icon != (existing?.icon ?: 0L) ||
        color != (existing?.let { Color(it.color.toInt()) } ?: Pal.listColors.first()) ||
        periodTag != (existing?.period_tag?.toInt() ?: HabitMath.PeriodTag.ANY) ||
        freqType != (existing?.freq_type?.toInt() ?: HabitMath.FreqType.DAILY) ||
        weeklyMask != (if (existing?.freq_type?.toInt() == HabitMath.FreqType.WEEKLY_DAYS) existing.freq_value.toInt().takeIf { it and 0x7F != 0 } ?: 31 else 31) ||
        quota != (if (existing?.freq_type?.toInt() == HabitMath.FreqType.WEEKLY_QUOTA) existing.freq_value.toInt().coerceIn(1, 7) else 3) ||
        targetCount != (existing?.target_count?.toInt()?.coerceAtLeast(1) ?: 1) ||
        unit != (existing?.unit ?: "次") ||
        remindMinutes != existing?.remind_time ||
        archived != ((existing?.archived ?: 0L) != 0L)

    fun requestClose() {
        if (hasUnsavedChanges) confirmDiscard = true else onClose()
    }

    fun save() {
        val now = System.currentTimeMillis()
        val colorLong = color.toArgb().toLong()
        val startYmd = existing?.start_date ?: HabitMath.toYmd(today).toLong()
        val cleanUnit = unit.trim().ifEmpty { "次" }
        when {
            sourceIdeaId != null -> IdeaActions.convertIdeaToHabit(
                db = db,
                ideaId = sourceIdeaId,
                title = title.trim(),
                description = description.trim(),
                icon = icon,
                color = colorLong,
                periodTag = periodTag.toLong(),
                freqType = freqType.toLong(),
                freqValue = effectiveFreqValue,
                targetCount = targetCount.toLong(),
                unit = cleanUnit,
                remindTime = remindMinutes,
                startDate = startYmd,
                nowMillis = now,
            )
            existing == null -> db.yiqi.habitsQueries.insertHabit(
                title = title.trim(),
                description = description.trim(),
                icon = icon,
                color = colorLong,
                period_tag = periodTag.toLong(),
                freq_type = freqType.toLong(),
                freq_value = effectiveFreqValue,
                target_count = targetCount.toLong(),
                unit = cleanUnit,
                remind_time = remindMinutes,
                start_date = startYmd,
                archived = 0L,
                sort = 0L,
                created = now,
                uuid = UUID.randomUUID().toString(),
                updated_at = now,
            )
            else -> db.yiqi.transaction {
                db.yiqi.habitsQueries.updateHabit(
                    title = title.trim(),
                    description = description.trim(),
                    icon = icon,
                    color = colorLong,
                    period_tag = periodTag.toLong(),
                    freq_type = freqType.toLong(),
                    freq_value = effectiveFreqValue,
                    target_count = targetCount.toLong(),
                    unit = cleanUnit,
                    remind_time = remindMinutes,
                    start_date = startYmd,
                    updated_at = now,
                    _id = existing._id,
                )
                db.yiqi.habitsQueries.setHabitArchived(if (archived) 1L else 0L, now, existing._id)
            }
        }
        DesktopApp.bump()
        onClose()
    }

    Dialog(onDismissRequest = { requestClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            modifier = Modifier.widthIn(max = 640.dp).fillMaxHeight(0.92f)
                // Ctrl+S / Ctrl+Enter 快捷保存（与记事编辑弹窗一致）
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed &&
                        (ev.key == Key.S || ev.key == Key.Enter)
                    ) {
                        if (canSave) {
                            save()
                            true
                        } else {
                            true
                        }
                    } else {
                        false
                    }
                },
        ) {
            Column(Modifier.fillMaxSize().padding(20.dp)) {
                Text(
                    when {
                        sourceIdeaId != null -> "转为习惯"
                        existing == null -> "新建习惯"
                        else -> "编辑习惯"
                    },
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                val formScroll = rememberScrollState()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(formScroll).padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                    OutlinedTextField(title, { title = it }, label = { Text("习惯名称") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().trackTextFocus())
                    OutlinedTextField(description, { description = it }, label = { Text("备注或动机（可选）") }, minLines = 2, maxLines = 4, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().trackTextFocus())

                    Text("图标与颜色", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ColorPickerSection(
                        selectedArgb = color.toArgb(),
                        onSelect = { color = Color(it) },
                    )
                    ListIconPicker(
                        selected = icon.toInt(),
                        chosenColor = color.toArgb(),
                        onSelect = { icon = it.toLong() },
                    )

                    Text("执行时段", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            HabitMath.PeriodTag.ANY to "任意时段",
                            HabitMath.PeriodTag.MORNING to "晨间",
                            HabitMath.PeriodTag.NOON to "午间",
                            HabitMath.PeriodTag.EVENING to "晚间",
                        ).forEach { (tag, label) ->
                            FilterChip(selected = periodTag == tag, onClick = { periodTag = tag }, label = { Text(label, fontSize = 12.sp) })
                        }
                    }

                    Text("打卡周期", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            HabitMath.FreqType.DAILY to "每天",
                            HabitMath.FreqType.WEEKLY_DAYS to "每周指定日",
                            HabitMath.FreqType.WEEKLY_QUOTA to "每周 N 次",
                        ).forEach { (ft, label) ->
                            FilterChip(selected = freqType == ft, onClick = { freqType = ft }, label = { Text(label, fontSize = 12.sp) })
                        }
                    }
                    if (freqType == HabitMath.FreqType.WEEKLY_DAYS) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            HabitCheckIn.weekdayNames.forEachIndexed { idx, label ->
                                val bit = 1 shl idx
                                FilterChip(
                                    selected = weeklyMask and bit != 0,
                                    onClick = { val candidate = weeklyMask xor bit; if (candidate and 0x7F != 0) weeklyMask = candidate },
                                    label = { Text("周$label", fontSize = 11.sp) },
                                )
                            }
                        }
                    } else if (freqType == HabitMath.FreqType.WEEKLY_QUOTA) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            (1..7).forEach { q -> FilterChip(selected = quota == q, onClick = { quota = q }, label = { Text("${q}天", fontSize = 11.sp) }) }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("单日目标", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { if (targetCount > 1) targetCount-- }, enabled = targetCount > 1) { Text("-") }
                        Text("$targetCount", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { targetCount = (targetCount + 1).coerceAtMost(99) }) { Text("+") }
                        OutlinedTextField(unit, { unit = it.take(8) }, label = { Text("单位") }, singleLine = true, shape = RoundedCornerShape(10.dp), modifier = Modifier.width(96.dp).trackTextFocus())
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("未达标智能提醒", fontSize = 14.sp)
                            Text("当天已达标或休息日自动静默跳过", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        Switch(remindEnabled, { remindEnabled = it })
                    }
                    if (remindEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    remindText,
                                    { remindText = it },
                                    label = { Text("提醒时间 (HH:mm)") },
                                    singleLine = true,
                                    isError = remindEnabled && !remindValid,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.width(170.dp).trackTextFocus(),
                                )
                                listOf("07:30", "09:00", "12:00", "20:00", "22:00").forEach { preset ->
                                    FilterChip(selected = remindText == preset, onClick = { remindText = preset }, label = { Text(preset, fontSize = 12.sp) })
                                }
                            }
                            if (remindEnabled && !remindValid) {
                                Text(
                                    "请输入 00:00–23:59 范围内的有效时间",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                    if (existing != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("暂停并归档", fontSize = 14.sp)
                                Text("暂停后不出现在今日打卡页，历史统计保留", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            Switch(archived, { archived = it })
                        }
                    }
                    }
                    DesktopVerticalScrollbar(formScroll)
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                val danger = Pal.dangerColor(dark)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (existing != null) {
                        TextButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Filled.Delete, null, Modifier.size(16.dp), tint = danger)
                            Spacer(Modifier.width(4.dp))
                            Text("删除", color = danger)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { requestClose() }) { Text("取消") }
                    Button(enabled = canSave, onClick = { save() }) { Text("保存") }
                }
            }
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除习惯") },
            text = { Text("将「${existing.title}」移入回收站？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val now = System.currentTimeMillis()
                    db.yiqi.habitsQueries.softDeleteHabit(now, now, existing._id)
                    DesktopApp.bump()
                    onClose()
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }

    // 未保存退出确认：防止误触取消/关闭丢稿
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("有未保存的修改") },
            text = { Text("习惯表单尚未保存，关闭将丢弃这些修改。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    onClose()
                }) { Text("放弃修改", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } },
        )
    }
}

/** 习惯详情：Streak、可选月补打日历、近 53 周热力图。 */
@Composable
fun HabitDetailDialog(
    dark: Boolean,
    habitId: Long,
    onEdit: () -> Unit,
    onClose: () -> Unit,
    drawer: Boolean = false,
    drawerWidth: Dp = 420.dp,
    drawerOverlay: Boolean = false,
) {
    val db = DesktopApp.db
    val version = DesktopApp.dataVersion.value
    val habit = remember(habitId, version) { db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull() }
    val missing = habit == null || habit.deleted != 0L
    LaunchedEffect(missing) {
        if (missing) onClose()
    }
    if (habit == null || habit.deleted != 0L) return
    val logs = remember(habitId, version) { db.yiqi.habit_logsQueries.selectLogsForHabit(habitId).executeAsList() }
    val minuteTick = DesktopApp.minuteTick.value
    val today = remember(version, minuteTick) { HabitMath.todayDate(System.currentTimeMillis(), desktopZone) }
    val todayYmd = HabitMath.toYmd(today).toLong()
    val status = HabitMath.statusOnDate(habit, logs, today)
    val stats = HabitMath.computeStats(habit, logs, today)
    val habitColor = Pal.paint(Color(habit.color.toInt()), dark)
    var viewYear by remember(habitId) { mutableIntStateOf(today.year) }
    var viewMonth by remember(habitId) { mutableIntStateOf(today.month.number) }
    val monthCells = remember(habitId, version, viewYear, viewMonth, today) { HabitMath.monthCalendar(habit, logs, viewYear, viewMonth, today) }
    val heatmap = remember(habitId, version, today) { HabitMath.yearHeatmap(habit, logs, today, weeks = 53) }

    fun shiftMonth(delta: Int) {
        val total = viewYear * 12 + (viewMonth - 1) + delta
        viewYear = total / 12
        viewMonth = total % 12 + 1
    }

    @Composable
    fun Panel(surfaceModifier: Modifier, shadowElevation: Dp = 0.dp) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            shadowElevation = shadowElevation,
            modifier = surfaceModifier,
        ) {
            Column(Modifier.fillMaxSize().padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(habitColor.copy(alpha = if (dark) 0.24f else 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(listIcon(habit.icon), null, Modifier.size(17.dp), tint = habitColor) }
                    Spacer(Modifier.width(10.dp))
                    Text(habit.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    DesktopTooltip("编辑习惯") {
                        IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "编辑习惯", Modifier.size(18.dp)) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                val detailScroll = rememberScrollState()
                val heatScroll = rememberScrollState()
                LaunchedEffect(habitId, heatmap.size) {
                    heatScroll.scrollTo(heatScroll.maxValue)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize().verticalScroll(detailScroll).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (habit.description.isNotBlank() || habit.archived != 0L) {
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                if (habit.archived != 0L) Text("已暂停归档", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline)
                                if (habit.description.isNotBlank()) Text(habit.description, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    // 今日快速打卡
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("今日打卡", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (status.targetCount > 1) "${status.todayCount} / ${status.targetCount} ${habit.unit}"
                                else if (status.isTodayCompleted) "已完成今日打卡" else "点击右侧圆环完成今日打卡",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (status.targetCount > 1 && status.todayCount > 0) {
                            TextButton(onClick = { HabitCheckIn.incrementDay(habit, todayYmd, -1, System.currentTimeMillis()); DesktopApp.bump() }) { Text("-1") }
                        }
                        HabitCheckButton(status.todayCount, status.targetCount, status.isTodayCompleted, habitColor) {
                            val nextCount = HabitCheckIn.toggleSingleOrIncrement(habit, todayYmd, System.currentTimeMillis())
                            DesktopApp.bump()
                            if (nextCount >= habit.target_count.toInt().coerceAtLeast(1)) {
                                DesktopPetController.onYiqiGoalCompleted(habit.title)
                            }
                        }
                    }

                    val isQuota = habit.freq_type.toInt() == HabitMath.FreqType.WEEKLY_QUOTA
                    val periodOverview = remember(habit, logs, today) { computeHabitPeriodOverview(habit, logs, today) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatMetric(if (isQuota) "${stats.currentWeekStreak}周" else "${stats.currentDayStreak}天", "当前连续", habitColor, Modifier.weight(1f))
                        StatMetric(if (isQuota) "${stats.bestStreak}周" else "${stats.bestStreak}天", "历史最长", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        StatMetric(if (isQuota) "${stats.weekCompletedDays}/${habit.freq_value.coerceIn(1, 7)}" else "${stats.weekCompletedDays}天", "本周完成", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        StatMetric("${stats.totalCompletedDays}天", "累计达标", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    }

                    // 近期节奏：近 7 天 / 近 30 天完成率与历史最佳对比（正向趋势，不堆积逾期焦虑）
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Pal.subtleSurfaceBg(dark),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("近期节奏", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            HabitRateRow("近 7 天", periodOverview.last7, habitColor)
                            HabitRateRow("近 30 天", periodOverview.last30, habitColor)
                            if (periodOverview.bestStreak > 0) {
                                val unitStr = if (periodOverview.isWeeklyQuota) "周" else "天"
                                val ratio = (periodOverview.currentStreak.toFloat() / periodOverview.bestStreak.toFloat()).coerceIn(0f, 1f)
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        if (periodOverview.currentStreak >= periodOverview.bestStreak) {
                                            "已追平历史最佳连续（${periodOverview.bestStreak}$unitStr）"
                                        } else {
                                            "当前连续 ${periodOverview.currentStreak} / 历史最佳 ${periodOverview.bestStreak}$unitStr"
                                        },
                                        fontSize = 11.5.sp,
                                        color = if (periodOverview.currentStreak >= periodOverview.bestStreak) habitColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    LinearProgressIndicator(
                                        progress = { ratio },
                                        color = habitColor,
                                        trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                    )
                                }
                            }
                        }
                    }

                    // 月度日历
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("月度打卡（点击补打）", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (viewYear != today.year || viewMonth != today.month.number) {
                            TextButton(
                                onClick = { viewYear = today.year; viewMonth = today.month.number },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.height(26.dp),
                            ) { Text("本月", fontSize = 12.sp) }
                        }
                        DesktopTooltip("上个月") {
                            IconButton(onClick = { shiftMonth(-1) }, modifier = Modifier.size(30.dp)) { Icon(Icons.Filled.KeyboardArrowLeft, "上个月", Modifier.size(18.dp)) }
                        }
                        Text("${viewYear}年${viewMonth}月", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        DesktopTooltip("下个月") {
                            IconButton(onClick = { shiftMonth(1) }, modifier = Modifier.size(30.dp)) { Icon(Icons.Filled.KeyboardArrowRight, "下个月", Modifier.size(18.dp)) }
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        HabitCheckIn.weekdayNames.forEach { w ->
                            Text(w, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                        }
                    }
                    monthCells.chunked(7).forEach { week ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            week.forEach { cell ->
                                val bg = when {
                                    !cell.inMonth -> Color.Transparent
                                    cell.completed -> habitColor
                                    cell.count > 0 -> habitColor.copy(alpha = 0.35f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                }
                                val fg = when {
                                    !cell.inMonth -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                    cell.completed -> Pal.onAccent(habitColor)
                                    cell.isFuture || cell.beforeStart -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                                val target = habit.target_count.toInt().coerceAtLeast(1)
                                Box(
                                    Modifier.weight(1f).aspectRatio(1f).clip(CircleShape).background(bg)
                                        .clickable(enabled = cell.inMonth && !cell.beforeStart && !cell.isFuture) {
                                            val next = if (target <= 1) {
                                                if (cell.count >= 1) 0 else 1
                                            } else {
                                                if (cell.count >= target) 0 else cell.count + 1
                                            }
                                            HabitCheckIn.setDayCount(habit, cell.ymd.toLong(), next, System.currentTimeMillis())
                                            DesktopApp.bump()
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            "${cell.date.day}",
                                            fontSize = 12.sp,
                                            lineHeight = 13.sp,
                                            fontWeight = if (cell.date == today || cell.completed) FontWeight.Bold else FontWeight.Normal,
                                            color = fg,
                                        )
                                        if (cell.inMonth && target > 1 && cell.count > 0 && !cell.completed) {
                                            Text(
                                                "${cell.count}/$target",
                                                fontSize = 9.sp,
                                                lineHeight = 10.sp,
                                                color = fg,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Text("年度坚持热力图（近 53 周）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    val emptyColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    val cellSize = 10.dp
                    val gap = 3.dp
                    val colStepDp = cellSize + gap
                    val totalW = cellSize * heatmap.size + gap * (heatmap.size - 1).coerceAtLeast(0)
                    val totalH = cellSize * 7 + gap * 6
                    var hoveredHeatCell by remember(habitId, version) { mutableStateOf<HabitMath.HeatmapCell?>(null) }
                    val monthLabels = remember(heatmap) {
                        var lastMonth = -1
                        heatmap.mapIndexedNotNull { idx, col ->
                            val d = col.firstOrNull()?.date ?: return@mapIndexedNotNull null
                            if (d.monthNumber != lastMonth && d.dayOfMonth <= 7 || (idx == 0 && lastMonth == -1)) {
                                lastMonth = d.monthNumber
                                idx to "${d.monthNumber}月"
                            } else null
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.padding(top = 18.dp, end = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            listOf("一", "", "三", "", "五", "", "日").forEach { lbl ->
                                Box(Modifier.height(cellSize), contentAlignment = Alignment.CenterEnd) {
                                    if (lbl.isNotEmpty()) {
                                        Text(lbl, fontSize = 9.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                                    }
                                }
                            }
                        }
                        Box(Modifier.weight(1f).horizontalScroll(heatScroll)) {
                            Column {
                                Box(Modifier.width(totalW).height(16.dp)) {
                                    monthLabels.forEach { (colIdx, lbl) ->
                                        Text(
                                            lbl,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.outline,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(start = colStepDp * colIdx),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Canvas(
                                    Modifier.width(totalW).height(totalH)
                                        .pointerInput(heatmap) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    if (ev.type == androidx.compose.ui.input.pointer.PointerEventType.Exit) {
                                                        hoveredHeatCell = null
                                                    } else {
                                                        val pos = ev.changes.firstOrNull()?.position
                                                        if (pos != null) {
                                                            val step = (cellSize + gap).toPx()
                                                            val col = (pos.x / step).toInt()
                                                            val row = (pos.y / step).toInt()
                                                            hoveredHeatCell = heatmap.getOrNull(col)?.getOrNull(row)
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                ) {
                                    val cs = cellSize.toPx()
                                    val gp = gap.toPx()
                                    heatmap.forEachIndexed { colIdx, col ->
                                        col.forEachIndexed { rowIdx, cell ->
                                            val c = when (cell.level) {
                                                1 -> habitColor.copy(alpha = 0.28f)
                                                2 -> habitColor.copy(alpha = 0.50f)
                                                3 -> habitColor.copy(alpha = 0.76f)
                                                4 -> habitColor
                                                else -> emptyColor
                                            }
                                            drawRoundRect(
                                                color = c,
                                                topLeft = Offset(colIdx * (cs + gp), rowIdx * (cs + gp)),
                                                size = Size(cs, cs),
                                                cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    hoveredHeatCell?.let { hc ->
                        Text(
                            formatHabitHeatmapTooltip(hc, today, habit.target_count, habit.unit),
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                DesktopVerticalScrollbar(detailScroll)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("关闭") }
                }
            }
        }
    }

    if (drawer) {
        Box(
            modifier = Modifier.fillMaxHeight().fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Panel(
                Modifier.fillMaxHeight().width(drawerWidth).padding(vertical = 10.dp),
                shadowElevation = if (drawerOverlay) 16.dp else 6.dp,
            )
        }
    } else {
        Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Panel(Modifier.widthIn(max = 720.dp).fillMaxHeight(0.92f).padding(horizontal = 12.dp))
        }
    }
}

@Composable
private fun HabitRateRow(label: String, rate: HabitWindowRate, accent: Color) {
    val pct = (rate.rate * 100f).toInt().coerceIn(0, 100)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(54.dp))
        LinearProgressIndicator(
            progress = { rate.rate },
            color = accent,
            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            modifier = Modifier.weight(1f).height(6.dp).clip(CircleShape),
        )
        Text(
            if (rate.scheduledDays > 0) "$pct% (${rate.completedDays}/${rate.scheduledDays}天)" else "未开始",
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun StatMetric(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier.widthIn(min = 56.dp)) {
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal fun formatHabitHeatmapTooltip(
    hc: HabitMath.HeatmapCell,
    today: LocalDate,
    targetCount: Long,
    unit: String,
): String {
    val unitLabel = unit.ifBlank { "次" }
    val status = when {
        hc.count > 0 -> "已打卡 ${hc.count}/$targetCount $unitLabel"
        hc.date > today -> "未来日期"
        !hc.scheduled -> "休息日"
        else -> "未打卡"
    }
    return "${hc.date} · $status"
}
