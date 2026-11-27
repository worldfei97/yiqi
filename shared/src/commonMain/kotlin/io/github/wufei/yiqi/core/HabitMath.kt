@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 习惯周期、当日待打卡、连续坚持（Streak）、月历/热力图矩阵与未达标智能提醒引擎。
 */
object HabitMath {

    object FreqType {
        const val DAILY = 1
        const val WEEKLY_DAYS = 2
        const val WEEKLY_QUOTA = 3
    }

    object PeriodTag {
        const val ANY = 0
        const val MORNING = 1
        const val NOON = 2
        const val EVENING = 3
    }

    enum class TodayBucket {
        DUE_PENDING,
        COMPLETED_TODAY,
        WEEKLY_QUOTA_MET,
        REST_DAY,
        NOT_STARTED,
        ARCHIVED,
    }

    data class TodayHabitStatus(
        val bucket: TodayBucket,
        val todayCount: Int,
        val targetCount: Int,
        val weekCompletedDays: Int,
        val weeklyQuota: Int?,
        val isTodayCompleted: Boolean,
    )

    data class HabitStats(
        val currentDayStreak: Int,
        val currentWeekStreak: Int,
        val bestStreak: Int,
        val totalCompletedDays: Int,
        val weekCompletedDays: Int,
    )

    data class CalendarDayCell(
        val date: LocalDate,
        val ymd: Int,
        val inMonth: Boolean,
        val scheduled: Boolean,
        val count: Int,
        val targetCount: Int,
        val completed: Boolean,
        val beforeStart: Boolean,
        val isFuture: Boolean,
    )

    data class HeatmapCell(
        val date: LocalDate,
        val ymd: Int,
        val scheduled: Boolean,
        val count: Int,
        val targetCount: Int,
        val completed: Boolean,
        val level: Int,
        val ratio: Float,
    )

    fun toYmd(date: LocalDate): Int =
        date.year * 10000 + date.month.number * 100 + date.day

    fun fromYmd(ymd: Int): LocalDate =
        LocalDate(ymd / 10000, (ymd / 100) % 100, ymd % 100)

    private fun safeFromYmd(ymd: Int, fallback: LocalDate): LocalDate =
        if (ymd <= 0) fallback else runCatching { fromYmd(ymd) }.getOrDefault(fallback)

    fun todayDate(nowMillis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): LocalDate =
        Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date

    fun todayYmd(nowMillis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Int =
        toYmd(todayDate(nowMillis, zone))

    /** 周一位掩码：Mon=bit0(1) .. Sun=bit6(64)，工作日=31。 */
    fun dayBit(date: LocalDate): Int = 1 shl date.dayOfWeek.ordinal

    fun weekStart(date: LocalDate): LocalDate =
        date.minus(date.dayOfWeek.ordinal, DateTimeUnit.DAY)

    fun weekEnd(date: LocalDate): LocalDate =
        weekStart(date).plus(6, DateTimeUnit.DAY)

    fun isScheduledOn(habit: Habits, date: LocalDate): Boolean {
        if (habit.deleted != 0L) return false
        if (toYmd(date) < habit.start_date.toInt()) return false
        return when (habit.freq_type.toInt()) {
            FreqType.DAILY -> true
            FreqType.WEEKLY_DAYS -> (habit.freq_value.toInt() and dayBit(date)) != 0
            FreqType.WEEKLY_QUOTA -> true
            else -> false
        }
    }

    fun isDayCompleted(habit: Habits, log: Habit_logs?): Boolean {
        val target = habit.target_count.coerceAtLeast(1L)
        return log != null && log.deleted == 0L && log.count >= target
    }

    fun weekCompletedDays(habit: Habits, logs: List<Habit_logs>, date: LocalDate): Int {
        val ws = toYmd(weekStart(date))
        val we = toYmd(weekEnd(date))
        val startYmd = habit.start_date.toInt()
        val target = habit.target_count.coerceAtLeast(1L)
        val doneDays = HashSet<Int>()
        for (log in logs) {
            if (log.deleted != 0L) continue
            val d = log.log_date.toInt()
            if (d >= startYmd && d in ws..we && log.count >= target) {
                doneDays.add(d)
            }
        }
        return doneDays.size
    }

    fun statusOnDate(habit: Habits, logs: List<Habit_logs>, date: LocalDate): TodayHabitStatus {
        val target = habit.target_count.toInt().coerceAtLeast(1)
        val ymd = toYmd(date)
        val todayLog = logs.firstOrNull { it.deleted == 0L && it.log_date.toInt() == ymd }
        val todayCount = todayLog?.count?.toInt()?.coerceAtLeast(0) ?: 0
        val completedToday = isDayCompleted(habit, todayLog)
        val freqType = habit.freq_type.toInt()
        val quota = if (freqType == FreqType.WEEKLY_QUOTA) habit.freq_value.toInt().coerceIn(1, 7) else null
        val weekDone = weekCompletedDays(habit, logs, date)

        val bucket = when {
            habit.deleted != 0L || habit.archived != 0L -> TodayBucket.ARCHIVED
            ymd < habit.start_date.toInt() -> TodayBucket.NOT_STARTED
            freqType == FreqType.WEEKLY_DAYS && !isScheduledOn(habit, date) -> TodayBucket.REST_DAY
            completedToday -> TodayBucket.COMPLETED_TODAY
            freqType == FreqType.WEEKLY_QUOTA && quota != null && weekDone >= quota -> TodayBucket.WEEKLY_QUOTA_MET
            else -> TodayBucket.DUE_PENDING
        }

        return TodayHabitStatus(
            bucket = bucket,
            todayCount = todayCount,
            targetCount = target,
            weekCompletedDays = weekDone,
            weeklyQuota = quota,
            isTodayCompleted = completedToday,
        )
    }

    fun computeStats(habit: Habits, logs: List<Habit_logs>, today: LocalDate): HabitStats {
        val activeMap = HashMap<Int, Habit_logs>()
        for (log in logs) {
            if (log.deleted == 0L) {
                activeMap[log.log_date.toInt()] = log
            }
        }
        val startDate = safeFromYmd(habit.start_date.toInt(), today)
        val startYmd = toYmd(startDate)
        val todayYmdVal = toYmd(today)
        val target = habit.target_count.coerceAtLeast(1L)
        val completedLogs = activeMap.values.filter { it.log_date >= startYmd && it.count >= target }
        val totalCompletedDays = completedLogs.size
        val weekDone = weekCompletedDays(habit, logs, today)
        val freqType = habit.freq_type.toInt()

        if (freqType == FreqType.WEEKLY_QUOTA) {
            val quota = habit.freq_value.toInt().coerceIn(1, 7)
            val currentWeekStart = weekStart(today)
            val firstWeekStart = weekStart(startDate)
            var currentWeekStreak = if (weekCompletedDays(habit, logs, currentWeekStart) >= quota) 1 else 0
            var backWeek = currentWeekStart.minus(7, DateTimeUnit.DAY)
            while (backWeek >= firstWeekStart) {
                if (weekCompletedDays(habit, logs, backWeek) >= quota) {
                    currentWeekStreak++
                    backWeek = backWeek.minus(7, DateTimeUnit.DAY)
                } else {
                    break
                }
            }

            val earliestYmd = completedLogs
                .filter { it.log_date.toInt() <= toYmd(weekEnd(today)) }
                .minOfOrNull { it.log_date.toInt() }
            var best = 0
            if (earliestYmd != null) {
                val earliestWeek = weekStart(safeFromYmd(earliestYmd, today))
                var w = if (earliestWeek > firstWeekStart) earliestWeek else firstWeekStart
                var run = 0
                while (w <= currentWeekStart) {
                    if (weekCompletedDays(habit, logs, w) >= quota) {
                        run++
                        if (run > best) best = run
                    } else {
                        run = 0
                    }
                    w = w.plus(7, DateTimeUnit.DAY)
                }
            }
            best = maxOf(best, currentWeekStreak)

            return HabitStats(
                currentDayStreak = 0,
                currentWeekStreak = currentWeekStreak,
                bestStreak = best,
                totalCompletedDays = totalCompletedDays,
                weekCompletedDays = weekDone,
            )
        }

        if (freqType == FreqType.WEEKLY_DAYS && (habit.freq_value.toInt() and 0x7F) == 0) {
            return HabitStats(
                currentDayStreak = 0,
                currentWeekStreak = 0,
                bestStreak = 0,
                totalCompletedDays = totalCompletedDays,
                weekCompletedDays = weekDone,
            )
        }

        var currentDayStreak = 0
        if (todayYmdVal >= startYmd) {
            if (isScheduledOn(habit, today) && isDayCompleted(habit, activeMap[todayYmdVal])) {
                currentDayStreak = 1
            }
            var d = today.minus(1, DateTimeUnit.DAY)
            while (d >= startDate) {
                if (!isScheduledOn(habit, d)) {
                    d = d.minus(1, DateTimeUnit.DAY)
                    continue
                }
                if (isDayCompleted(habit, activeMap[toYmd(d)])) {
                    currentDayStreak++
                    d = d.minus(1, DateTimeUnit.DAY)
                } else {
                    break
                }
            }
        }

        val earliestYmd = completedLogs
            .filter { it.log_date.toInt() <= todayYmdVal }
            .minOfOrNull { it.log_date.toInt() }
        var best = 0
        if (earliestYmd != null) {
            val earliestDate = safeFromYmd(earliestYmd, today)
            var d = if (earliestDate > startDate) earliestDate else startDate
            var run = 0
            while (d <= today) {
                if (isScheduledOn(habit, d)) {
                    if (isDayCompleted(habit, activeMap[toYmd(d)])) {
                        run++
                        if (run > best) best = run
                    } else {
                        run = 0
                    }
                }
                d = d.plus(1, DateTimeUnit.DAY)
            }
        }
        best = maxOf(best, currentDayStreak)

        return HabitStats(
            currentDayStreak = currentDayStreak,
            currentWeekStreak = 0,
            bestStreak = best,
            totalCompletedDays = totalCompletedDays,
            weekCompletedDays = weekDone,
        )
    }

    fun monthCalendar(
        habit: Habits,
        logs: List<Habit_logs>,
        year: Int,
        month: Int,
        today: LocalDate,
    ): List<CalendarDayCell> {
        val activeMap = HashMap<Int, Habit_logs>()
        for (log in logs) {
            if (log.deleted == 0L) {
                activeMap[log.log_date.toInt()] = log
            }
        }
        val firstDay = LocalDate(year, month, 1)
        val nextMonthFirst = if (month == 12) LocalDate(year + 1, 1, 1) else LocalDate(year, month + 1, 1)
        val lastDay = nextMonthFirst.minus(1, DateTimeUnit.DAY)
        val gridStart = weekStart(firstDay)
        val gridEnd = weekEnd(lastDay)
        val target = habit.target_count.toInt().coerceAtLeast(1)
        val startYmd = habit.start_date.toInt()

        val cells = ArrayList<CalendarDayCell>(42)
        var d = gridStart
        while (d <= gridEnd) {
            val ymd = toYmd(d)
            val log = activeMap[ymd]
            val count = log?.count?.toInt()?.coerceAtLeast(0) ?: 0
            cells.add(
                CalendarDayCell(
                    date = d,
                    ymd = ymd,
                    inMonth = d.year == year && d.month.number == month,
                    scheduled = isScheduledOn(habit, d),
                    count = count,
                    targetCount = target,
                    completed = isDayCompleted(habit, log),
                    beforeStart = ymd < startYmd,
                    isFuture = d > today,
                )
            )
            d = d.plus(1, DateTimeUnit.DAY)
        }
        return cells
    }

    fun yearHeatmap(
        habit: Habits,
        logs: List<Habit_logs>,
        endDate: LocalDate,
        weeks: Int = 53,
    ): List<List<HeatmapCell>> {
        val safeWeeks = weeks.coerceAtLeast(1)
        val activeMap = HashMap<Int, Habit_logs>()
        for (log in logs) {
            if (log.deleted == 0L) {
                activeMap[log.log_date.toInt()] = log
            }
        }
        val startMonday = weekStart(endDate).minus(safeWeeks - 1, DateTimeUnit.WEEK)
        val target = habit.target_count.toInt().coerceAtLeast(1)
        val startYmd = habit.start_date.toInt()

        val columns = ArrayList<List<HeatmapCell>>(safeWeeks)
        for (w in 0 until safeWeeks) {
            val weekMonday = startMonday.plus(w, DateTimeUnit.WEEK)
            val col = ArrayList<HeatmapCell>(7)
            for (dayIdx in 0 until 7) {
                val d = weekMonday.plus(dayIdx, DateTimeUnit.DAY)
                val ymd = toYmd(d)
                val isFuture = d > endDate
                val beforeStart = ymd < startYmd
                val log = if (isFuture || beforeStart) null else activeMap[ymd]
                val count = log?.count?.toInt()?.coerceAtLeast(0) ?: 0
                val ratio = if (isFuture || beforeStart) 0f else (count.toFloat() / target.toFloat()).coerceAtLeast(0f)
                val completed = !isFuture && !beforeStart && isDayCompleted(habit, log)
                val level = when {
                    isFuture || beforeStart || count <= 0 -> 0
                    count >= target -> 4
                    ratio < 0.25f -> 1
                    ratio < 0.5f -> 2
                    else -> 3
                }
                col.add(
                    HeatmapCell(
                        date = d,
                        ymd = ymd,
                        scheduled = !isFuture && isScheduledOn(habit, d),
                        count = count,
                        targetCount = target,
                        completed = completed,
                        level = level,
                        ratio = ratio,
                    )
                )
            }
            columns.add(col)
        }
        return columns
    }

    fun shouldFireHabitReminder(
        habit: Habits,
        todayLog: Habit_logs?,
        date: LocalDate,
        weekCompletedDays: Int = 0,
    ): Boolean {
        if (habit.deleted != 0L || habit.archived != 0L) return false
        val remindTime = habit.remind_time ?: return false
        if (remindTime < 0L || remindTime >= 1440L) return false
        if (toYmd(date) < habit.start_date.toInt()) return false
        if (isDayCompleted(habit, todayLog)) return false
        val freqType = habit.freq_type.toInt()
        if (freqType == FreqType.WEEKLY_DAYS && !isScheduledOn(habit, date)) return false
        if (freqType == FreqType.WEEKLY_QUOTA) {
            val quota = habit.freq_value.toInt().coerceIn(1, 7)
            if (weekCompletedDays >= quota) return false
        }
        return true
    }

    fun nextReminderTriggerMillis(
        habit: Habits,
        logs: List<Habit_logs>,
        nowMillis: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): Long? {
        if (habit.deleted != 0L || habit.archived != 0L) return null
        val remindMinutes = habit.remind_time?.toInt() ?: return null
        if (remindMinutes !in 0 until 1440) return null
        if (habit.freq_type.toInt() == FreqType.WEEKLY_DAYS && (habit.freq_value.toInt() and 0x7F) == 0) {
            return null
        }

        val activeMap = HashMap<Int, Habit_logs>()
        for (log in logs) {
            if (log.deleted == 0L) {
                activeMap[log.log_date.toInt()] = log
            }
        }

        val today = todayDate(nowMillis, zone)
        val startDate = safeFromYmd(habit.start_date.toInt(), today)
        val scanStart = if (startDate > today) startDate else today
        val hour = remindMinutes / 60
        val minute = remindMinutes % 60

        for (offset in 0..14) {
            val d = scanStart.plus(offset, DateTimeUnit.DAY)
            val ymd = toYmd(d)
            val log = activeMap[ymd]
            val weekDone = weekCompletedDays(habit, logs, d)
            if (!shouldFireHabitReminder(habit, log, d, weekDone)) continue
            val triggerMillis = d.atTime(hour, minute).toInstant(zone).toEpochMilliseconds()
            if (triggerMillis > nowMillis) return triggerMillis
        }
        return null
    }
}
