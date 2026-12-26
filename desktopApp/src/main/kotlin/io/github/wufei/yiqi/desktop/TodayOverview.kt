package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Habits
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

internal data class TodayOverviewHabitItem(
    val habit: Habits,
    val status: HabitMath.TodayHabitStatus,
)

internal data class TodayOverviewSummary(
    val totalTasks: Int,
    val doneTasks: Int,
    val overdueCount: Int,
    val upcomingTasks: List<Tasks>,
    val todayHabits: List<TodayOverviewHabitItem>,
    val doneHabits: Int,
    val allTasksDone: Boolean,
    val allHabitsDone: Boolean,
)

/**
 * 构建右侧今日概览摘要（严格遵守四域正交模型）：
 * - 待办统计防御性排除 `due == null` 待排期项；
 * - 习惯严格仅包含当日应打或当日已完成项（隔天翻篇，不堆积历史漏打卡）。
 */
internal fun buildTodayOverviewSummary(
    tasks: List<Tasks>,
    snapshot: DesktopTaskDataSnapshot,
    nowMillis: Long,
    zone: TimeZone = desktopZone,
): TodayOverviewSummary {
    val date = TaskTime.localDateOf(nowMillis, zone)
    val dayStart = TaskTime.dayStartMillis(date, zone)
    val upcoming = selectUpcomingTodayTasks(tasks, nowMillis, zone)
    val overdueCount = tasks.count { task ->
        if (task.done != 0L) return@count false
        val due = task.due ?: return@count false
        val deadline = TaskTime.deadlineOf(due, task.end) ?: due
        deadline < dayStart
    }
    val doneTasks = tasks.count { it.done != 0L }
    val todayHabits = snapshot.activeHabits
        .map { h ->
            TodayOverviewHabitItem(
                habit = h,
                status = HabitMath.statusOnDate(h, snapshot.habitLogsByHabit[h._id].orEmpty(), date),
            )
        }
        .filter { item ->
            item.status.bucket == HabitMath.TodayBucket.DUE_PENDING ||
                item.status.bucket == HabitMath.TodayBucket.COMPLETED_TODAY
        }
        .sortedBy { it.status.isTodayCompleted }
    val doneHabits = todayHabits.count { it.status.isTodayCompleted }
    val allTasksDone = tasks.isNotEmpty() && doneTasks == tasks.size && overdueCount == 0
    val allHabitsDone = todayHabits.isNotEmpty() && doneHabits == todayHabits.size
    return TodayOverviewSummary(
        totalTasks = tasks.size,
        doneTasks = doneTasks,
        overdueCount = overdueCount,
        upcomingTasks = upcoming,
        todayHabits = todayHabits,
        doneHabits = doneHabits,
        allTasksDone = allTasksDone,
        allHabitsDone = allHabitsDone,
    )
}

/**
 * 计算指定分组头在 `LazyColumn` 中的 item 下标。
 * 每项为 `(sectionKey, itemCount, isCollapsed)`；返回 null 表示不存在该分组。
 */
internal fun findSectionHeaderLazyIndex(
    sections: List<Triple<String, Int, Boolean>>,
    targetKey: String,
): Int? {
    var index = 0
    for ((key, itemCount, isCollapsed) in sections) {
        if (key == targetKey) return index
        index += 1 // 分组头
        if (!isCollapsed) index += itemCount.coerceAtLeast(0)
    }
    return null
}

@Composable
internal fun TodayOverview(
    tasks: List<Tasks>,
    snapshot: DesktopTaskDataSnapshot,
    onTask: (Long) -> Unit,
    onHabit: (Long) -> Unit,
    onCalendar: () -> Unit,
    modifier: Modifier,
    onToggleTaskDone: (Tasks) -> Unit = {},
    onCheckInHabit: (Habits) -> Unit = {},
    onJumpToOverdue: () -> Unit = {},
) {
    val now = remember(DesktopApp.minuteTick.value, snapshot.version) { System.currentTimeMillis() }
    val summary = remember(now, tasks, snapshot) {
        buildTodayOverviewSummary(tasks, snapshot, now, desktopZone)
    }
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.3f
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "已完成 ${summary.doneTasks} / ${summary.totalTasks}",
                                fontSize = 13.sp,
                                color = scheme.onSurfaceVariant,
                            )
                            if (summary.overdueCount > 0) {
                                val danger = Pal.dangerColor(dark)
                                DesktopTooltip("点击定位逾期项") {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = danger.copy(alpha = if (dark) 0.18f else 0.12f),
                                        border = BorderStroke(1.dp, danger.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable(onClick = onJumpToOverdue),
                                    ) {
                                        Text(
                                            "含 ${summary.overdueCount} 项逾期",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = danger,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                        LinearProgressIndicator(
                            progress = { summary.doneTasks.toFloat() / summary.totalTasks.coerceAtLeast(1) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (summary.allTasksDone && (summary.todayHabits.isEmpty() || summary.allHabitsDone)) {
                            Text(
                                "今日安排已全部完成，好好休息一下",
                                fontSize = 12.sp,
                                color = Candy.ink(DomainKind.HABIT, dark),
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("接下来", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = onCalendar) { Text("日历") }
                }
                if (summary.upcomingTasks.isEmpty()) {
                    Text(
                        if (summary.allTasksDone) "今天的待办已全部完成" else "今天没有后续安排",
                        color = scheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
                summary.upcomingTasks.forEach { task ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onTask(task._id) }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        DesktopTooltip("标记为已完成") {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, Pal.priorityColor(task.priority, dark).copy(alpha = 0.7f), CircleShape)
                                    .clickable { onToggleTaskDone(task) },
                            ) {}
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(timeOf(checkNotNull(task.due)), fontSize = 13.sp, color = scheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            task.title,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                HorizontalDivider(color = Pal.hairlineDivider(scheme))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "今日习惯   ${summary.doneHabits} / ${summary.todayHabits.size}",
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (summary.allHabitsDone) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Candy.soft(DomainKind.HABIT, dark),
                        ) {
                            Text(
                                "已达标",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Candy.ink(DomainKind.HABIT, dark),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (summary.todayHabits.isEmpty()) Text("今天没有打卡安排", color = scheme.onSurfaceVariant, fontSize = 13.sp)
                summary.todayHabits.forEach { (habit, status) ->
                    val isSingle = status.targetCount <= 1
                    val habitDone = status.isTodayCompleted
                    val habitInk = Candy.ink(DomainKind.HABIT, dark)
                    val habitSoft = Candy.soft(DomainKind.HABIT, dark)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onHabit(habit._id) }
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                    ) {
                        Text(
                            habit.title,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 14.sp,
                            color = if (habitDone) scheme.onSurfaceVariant else scheme.onSurface,
                        )
                        Spacer(Modifier.width(8.dp))
                        val chipLabel = when {
                            isSingle && habitDone -> "已完成"
                            isSingle -> "打卡"
                            habitDone -> "${status.todayCount}/${status.targetCount}"
                            else -> "+1 (${status.todayCount}/${status.targetCount})"
                        }
                        DesktopTooltip(
                            when {
                                isSingle && habitDone -> "点击取消今日打卡"
                                isSingle -> "点击完成今日打卡"
                                else -> "点击今日打卡 +1"
                            },
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (habitDone) habitSoft else Pal.subtleSurfaceBg(dark),
                                border = BorderStroke(
                                    1.dp,
                                    if (habitDone) habitInk.copy(alpha = 0.25f) else scheme.outlineVariant.copy(alpha = 0.55f),
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onCheckInHabit(habit) },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    if (habitDone) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = habitInk,
                                            modifier = Modifier.size(12.dp),
                                        )
                                        Spacer(Modifier.width(3.dp))
                                    }
                                    Text(
                                        chipLabel,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (habitDone) FontWeight.Medium else FontWeight.Normal,
                                        color = if (habitDone) habitInk else scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            DesktopVerticalScrollbar(scroll)
        }
    }
}
