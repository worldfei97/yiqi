package io.github.wufei.yiqi.android

import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import java.util.UUID

internal data class HabitWindowRate(
    val days: Int,
    val completedDays: Int,
    val scheduledDays: Int,
    val rate: Float,
)

internal object HabitCheckIn {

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
            if (mask == 31) {
                "工作日"
            } else {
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

    /** 与桌面端 `HabitPeriodStats.computeHabitWindowRate` 同口径计算近 N 天完成率。 */
    fun computeWindowRate(
        habit: Habits,
        logs: List<Habit_logs>,
        today: LocalDate,
        windowDays: Int,
    ): HabitWindowRate {
        val safeWindow = windowDays.coerceAtLeast(1)
        val startYmd = habit.start_date.toInt()
        val startDate = if (startYmd <= 0) today else runCatching { HabitMath.fromYmd(startYmd) }.getOrDefault(today)
        if (startDate > today) return HabitWindowRate(safeWindow, 0, 0, 0f)
        val rawFrom = today.minus(DatePeriod(days = safeWindow - 1))
        val fromDate = if (rawFrom < startDate) startDate else rawFrom
        val activeLogs = HashMap<Int, Long>()
        for (log in logs) {
            if (log.deleted == 0L) activeLogs[log.log_date.toInt()] = log.count
        }
        val target = habit.target_count.coerceAtLeast(1L)
        var activeDays = 0
        var completedDays = 0
        var scheduledCount = 0
        var cursor = fromDate
        while (cursor <= today) {
            activeDays++
            val count = activeLogs[HabitMath.toYmd(cursor)] ?: 0L
            if (count >= target) completedDays++
            if (HabitMath.isScheduledOn(habit, cursor)) scheduledCount++
            cursor = cursor.plus(DatePeriod(days = 1))
        }
        val scheduledDays = if (habit.freq_type.toInt() == HabitMath.FreqType.WEEKLY_QUOTA) {
            val quota = habit.freq_value.toInt().coerceIn(1, 7)
            if (activeDays <= 0) 0 else ((activeDays * quota + 6) / 7).coerceIn(1, activeDays)
        } else {
            scheduledCount
        }
        val rate = if (scheduledDays > 0) (completedDays.toFloat() / scheduledDays.toFloat()).coerceIn(0f, 1f) else 0f
        return HabitWindowRate(safeWindow, completedDays, scheduledDays, rate)
    }

    /** 保存某天打卡短评（`habit_logs.memo`）；无记录且短评非空时创建 count=0 记录，仅更新 memo 与 updated_at。 */
    fun setDayMemo(db: Db, habit: Habits, ymd: Long, memo: String, nowMillis: Long) {
        val clean = memo.trim()
        db.yiqi.transaction {
            val existing = db.yiqi.habit_logsQueries.selectLogForDay(habit._id, ymd).executeAsOneOrNull()
            if (existing == null) {
                if (clean.isNotEmpty()) {
                    db.yiqi.habit_logsQueries.insertLog(
                        habit = habit._id,
                        habit_uuid = habit.uuid.orEmpty(),
                        log_date = ymd,
                        count = 0L,
                        memo = clean,
                        created = nowMillis,
                        uuid = UUID.randomUUID().toString(),
                        updated_at = nowMillis,
                    )
                }
            } else {
                db.yiqi.habit_logsQueries.updateLog(
                    count = if (existing.deleted == 0L) existing.count else 0L,
                    memo = clean,
                    deleted = 0L,
                    updated_at = nowMillis,
                    _id = existing._id,
                )
            }
        }
    }

    /**
     * 幂等写入某天打卡次数（严格使用 `selectLogForDay` + `insertLog`/`updateLog`，
     * 兼容 Android minSdk 26 SQLite 3.18，不使用 `ON CONFLICT DO UPDATE`）。
     */
    fun setDayCount(db: Db, habit: Habits, ymd: Long, newCount: Int, nowMillis: Long) {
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

    fun incrementDay(db: Db, habit: Habits, ymd: Long, delta: Int, nowMillis: Long): Int {
        val current = db.yiqi.habit_logsQueries.selectLogForDay(habit._id, ymd).executeAsOneOrNull()
            ?.takeIf { it.deleted == 0L }?.count?.toInt() ?: 0
        val next = (current + delta).coerceAtLeast(0)
        setDayCount(db, habit, ymd, next, nowMillis)
        return next
    }

    fun toggleSingleOrIncrement(db: Db, habit: Habits, ymd: Long, nowMillis: Long): Int {
        val current = db.yiqi.habit_logsQueries.selectLogForDay(habit._id, ymd).executeAsOneOrNull()
            ?.takeIf { it.deleted == 0L }?.count?.toInt() ?: 0
        val target = habit.target_count.toInt().coerceAtLeast(1)
        val next = if (target <= 1) {
            if (current >= 1) 0 else 1
        } else {
            current + 1
        }
        setDayCount(db, habit, ymd, next, nowMillis)
        return next
    }
}
