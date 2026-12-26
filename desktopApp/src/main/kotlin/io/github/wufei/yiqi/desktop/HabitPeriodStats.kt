package io.github.wufei.yiqi.desktop

import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

internal data class HabitWindowRate(
    val days: Int,
    val completedDays: Int,
    val scheduledDays: Int,
    val rate: Float,
)

internal data class HabitPeriodOverview(
    val last7: HabitWindowRate,
    val last30: HabitWindowRate,
    val currentStreak: Int,
    val bestStreak: Int,
    val isWeeklyQuota: Boolean,
)

private fun safeHabitStartDate(ymd: Int, fallback: LocalDate): LocalDate =
    if (ymd <= 0) fallback else runCatching { HabitMath.fromYmd(ymd) }.getOrDefault(fallback)

internal fun computeHabitWindowRate(
    habit: Habits,
    logs: List<Habit_logs>,
    today: LocalDate,
    windowDays: Int,
): HabitWindowRate {
    val safeWindow = windowDays.coerceAtLeast(1)
    val startDate = safeHabitStartDate(habit.start_date.toInt(), today)
    if (startDate > today) {
        return HabitWindowRate(
            days = safeWindow,
            completedDays = 0,
            scheduledDays = 0,
            rate = 0f,
        )
    }

    val rawFrom = today.minus(DatePeriod(days = safeWindow - 1))
    val fromDate = if (rawFrom < startDate) startDate else rawFrom
    val activeLogs = HashMap<Int, Long>()
    for (log in logs) {
        if (log.deleted == 0L) {
            activeLogs[log.log_date.toInt()] = log.count
        }
    }
    val target = habit.target_count.coerceAtLeast(1L)
    var activeDays = 0
    var completedDays = 0
    var scheduledCount = 0

    var cursor = fromDate
    while (cursor <= today) {
        activeDays++
        val ymd = HabitMath.toYmd(cursor)
        val count = activeLogs[ymd] ?: 0L
        val done = count >= target
        if (done) completedDays++
        if (HabitMath.isScheduledOn(habit, cursor)) {
            scheduledCount++
        }
        cursor = cursor.plus(DatePeriod(days = 1))
    }

    val scheduledDays = if (habit.freq_type.toInt() == HabitMath.FreqType.WEEKLY_QUOTA) {
        val quota = habit.freq_value.toInt().coerceIn(1, 7)
        if (activeDays <= 0) 0 else ((activeDays * quota + 6) / 7).coerceIn(1, activeDays)
    } else {
        scheduledCount
    }
    val rate = if (scheduledDays > 0) {
        (completedDays.toFloat() / scheduledDays.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    return HabitWindowRate(
        days = safeWindow,
        completedDays = completedDays,
        scheduledDays = scheduledDays,
        rate = rate,
    )
}

internal fun computeHabitPeriodOverview(
    habit: Habits,
    logs: List<Habit_logs>,
    today: LocalDate,
): HabitPeriodOverview {
    val stats = HabitMath.computeStats(habit, logs, today)
    val isWeeklyQuota = habit.freq_type.toInt() == HabitMath.FreqType.WEEKLY_QUOTA
    return HabitPeriodOverview(
        last7 = computeHabitWindowRate(habit, logs, today, 7),
        last30 = computeHabitWindowRate(habit, logs, today, 30),
        currentStreak = if (isWeeklyQuota) stats.currentWeekStreak else stats.currentDayStreak,
        bestStreak = stats.bestStreak,
        isWeeklyQuota = isWeeklyQuota,
    )
}
