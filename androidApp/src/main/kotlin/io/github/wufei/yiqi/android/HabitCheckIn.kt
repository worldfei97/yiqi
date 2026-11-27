package io.github.wufei.yiqi.android

import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Habits
import java.util.UUID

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
