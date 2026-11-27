@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class HabitMathTest {

    private fun habit(
        id: Long = 1L,
        freqType: Int = HabitMath.FreqType.DAILY,
        freqValue: Int = 1,
        targetCount: Int = 1,
        remindTime: Long? = 9 * 60L,
        startDate: Int = 20261101,
        archived: Long = 0L,
        deleted: Long = 0L,
    ) = Habits(
        _id = id,
        title = "测试习惯",
        description = "",
        icon = 0L,
        color = 0xFF4778E8L,
        period_tag = HabitMath.PeriodTag.MORNING.toLong(),
        freq_type = freqType.toLong(),
        freq_value = freqValue.toLong(),
        target_count = targetCount.toLong(),
        unit = "次",
        remind_time = remindTime,
        start_date = startDate.toLong(),
        archived = archived,
        sort = 0L,
        created = 1_760_000_000_000L,
        deleted = deleted,
        uuid = "h-$id",
        updated_at = 1_760_000_000_000L,
    )

    private fun log(ymd: Int, count: Int = 1, deleted: Long = 0L, habitId: Long = 1L) = Habit_logs(
        _id = ymd.toLong(),
        habit = habitId,
        habit_uuid = "h-$habitId",
        log_date = ymd.toLong(),
        count = count.toLong(),
        memo = "",
        created = 1_760_000_000_000L,
        deleted = deleted,
        uuid = "hl-$ymd",
        updated_at = 1_760_000_000_000L,
    )

    @Test fun `DAILY 习惯今日状态与连续天数（含今日未打不断签与断签归零）`() {
        val h = habit(freqType = HabitMath.FreqType.DAILY, startDate = 20261110)
        val today = LocalDate(2026, 11, 15)

        // 1. 11/12, 11/13, 11/14 已打，今天 11/15 尚未打卡 -> streak 仍继承为 3
        val logsInProgress = listOf(log(20261112), log(20261113), log(20261114))
        val statusPending = HabitMath.statusOnDate(h, logsInProgress, today)
        assertEquals(HabitMath.TodayBucket.DUE_PENDING, statusPending.bucket)
        assertFalse(statusPending.isTodayCompleted)
        val statsPending = HabitMath.computeStats(h, logsInProgress, today)
        assertEquals(3, statsPending.currentDayStreak)
        assertEquals(3, statsPending.bestStreak)
        assertEquals(3, statsPending.totalCompletedDays)

        // 2. 今天打卡后 -> COMPLETED_TODAY，streak 升为 4
        val logsDone = logsInProgress + log(20261115)
        assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, HabitMath.statusOnDate(h, logsDone, today).bucket)
        assertEquals(4, HabitMath.computeStats(h, logsDone, today).currentDayStreak)

        // 3. 昨天 11/14 漏打但更早有 3 天连续（11/10..11/12）-> 当前 streak 为 0，历史 bestStreak 仍为 3
        val logsBroken = listOf(log(20261110), log(20261111), log(20261112))
        val brokenStats = HabitMath.computeStats(h, logsBroken, today)
        assertEquals(0, brokenStats.currentDayStreak)
        assertEquals(3, brokenStats.bestStreak)

        // 4. 未到开始日期 & 已归档
        assertEquals(HabitMath.TodayBucket.NOT_STARTED, HabitMath.statusOnDate(h, emptyList(), LocalDate(2026, 11, 9)).bucket)
        val archived = habit(archived = 1L)
        assertEquals(HabitMath.TodayBucket.ARCHIVED, HabitMath.statusOnDate(archived, emptyList(), today).bucket)
    }

    @Test fun `WEEKLY_DAYS 位掩码判定、非计划休息日跳过不断签与零掩码防护`() {
        // 周一(1) + 周三(4) + 周五(16) = 21
        val h = habit(freqType = HabitMath.FreqType.WEEKLY_DAYS, freqValue = 21, startDate = 20261101)
        // 2026-11-16 周一, 11/17 周二(休息), 11/18 周三, 11/19 周四(休息), 11/20 周五, 11/21 周六(休息)
        val sat = LocalDate(2026, 11, 21)
        assertTrue(HabitMath.isScheduledOn(h, LocalDate(2026, 11, 16)))
        assertFalse(HabitMath.isScheduledOn(h, LocalDate(2026, 11, 17)))
        assertEquals(HabitMath.TodayBucket.REST_DAY, HabitMath.statusOnDate(h, emptyList(), sat).bucket)

        val logs = listOf(log(20261116), log(20261118), log(20261120))
        val statsSat = HabitMath.computeStats(h, logs, sat)
        assertEquals(3, statsSat.currentDayStreak)
        assertEquals(3, statsSat.bestStreak)

        // 漏掉周三 11/18，仅周五月 11/20 完成 -> 周六当前连续=1，历史最佳=1
        val missedWed = listOf(log(20261116), log(20261120))
        val statsMissed = HabitMath.computeStats(h, missedWed, sat)
        assertEquals(1, statsMissed.currentDayStreak)
        assertEquals(1, statsMissed.bestStreak)

        // 零掩码不死循环且返回 0
        val zeroMask = habit(freqType = HabitMath.FreqType.WEEKLY_DAYS, freqValue = 0)
        val zeroStats = HabitMath.computeStats(zeroMask, logs, sat)
        assertEquals(0, zeroStats.currentDayStreak)
        assertEquals(0, zeroStats.bestStreak)
    }

    @Test fun `WEEKLY_QUOTA 提前达标折叠、超额打卡与连续周数统计`() {
        // 每周 3 次，2026-11-02 为周一
        val h = habit(freqType = HabitMath.FreqType.WEEKLY_QUOTA, freqValue = 3, startDate = 20261102)
        // 第1周 (11/02..11/08): 完成 3 天 (11/02, 11/04, 11/06)
        // 第2周 (11/09..11/15): 完成 4 天 (11/09, 11/10, 11/11, 11/13) -> 超额
        // 第3周 (11/16..11/22): 周一二三完成 3 天 (11/16, 11/17, 11/18)
        val logs = listOf(
            log(20261102), log(20261104), log(20261106),
            log(20261109), log(20261110), log(20261111), log(20261113),
            log(20261116), log(20261117), log(20261118),
        )
        // 周四 11/19 未打卡但本周已满 3 次 -> 折叠为 WEEKLY_QUOTA_MET
        val thu = LocalDate(2026, 11, 19)
        val statusThu = HabitMath.statusOnDate(h, logs, thu)
        assertEquals(HabitMath.TodayBucket.WEEKLY_QUOTA_MET, statusThu.bucket)
        assertEquals(3, statusThu.weekCompletedDays)
        assertEquals(3, statusThu.weeklyQuota)

        // 周四依然可以超额加练打卡 -> 状态变为 COMPLETED_TODAY
        val statusThuExtra = HabitMath.statusOnDate(h, logs + log(20261119), thu)
        assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, statusThuExtra.bucket)

        val statsThu = HabitMath.computeStats(h, logs, thu)
        assertEquals(3, statsThu.currentWeekStreak)
        assertEquals(3, statsThu.bestStreak)
        assertEquals(10, statsThu.totalCompletedDays)

        // 进入第4周周一 11/23（本周刚开局尚未达标）-> 继承前 3 周连续周数 3
        val monNext = LocalDate(2026, 11, 23)
        val statsWeek4Start = HabitMath.computeStats(h, logs, monNext)
        assertEquals(HabitMath.TodayBucket.DUE_PENDING, HabitMath.statusOnDate(h, logs, monNext).bucket)
        assertEquals(3, statsWeek4Start.currentWeekStreak)
    }

    @Test fun `计次型习惯 target_count 判定`() {
        val water = habit(targetCount = 8, startDate = 20261101)
        val today = LocalDate(2026, 11, 25)

        val partial = listOf(log(20261125, count = 7))
        val statusPartial = HabitMath.statusOnDate(water, partial, today)
        assertEquals(HabitMath.TodayBucket.DUE_PENDING, statusPartial.bucket)
        assertEquals(7, statusPartial.todayCount)
        assertEquals(8, statusPartial.targetCount)
        assertFalse(statusPartial.isTodayCompleted)

        val exact = listOf(log(20261125, count = 8))
        assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, HabitMath.statusOnDate(water, exact, today).bucket)

        val excess = listOf(log(20261125, count = 10))
        assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, HabitMath.statusOnDate(water, excess, today).bucket)
    }

    @Test fun `monthCalendar 闰年与周一起始对齐及 yearHeatmap 维度与色阶`() {
        val h = habit(targetCount = 4, startDate = 20240201)
        // 2024-02 闰年 29 天；2024-02-01 是周四 -> 前补 Mon..Wed 3 天，2/29 是周四 -> 后补 Fri..Sun 3 天，共 35 格
        val feb2024 = HabitMath.monthCalendar(
            h,
            listOf(log(20240201, 4), log(20240229, 2)),
            year = 2024,
            month = 2,
            today = LocalDate(2024, 2, 29),
        )
        assertEquals(35, feb2024.size)
        assertEquals(29, feb2024.count { it.inMonth })
        assertTrue(feb2024.first { it.ymd == 20240201 }.completed)
        assertFalse(feb2024.first { it.ymd == 20240229 }.completed)

        // 2021-02 非闰年且 2/1 恰好周一、2/28 恰好周日 -> 刚好 28 格
        val feb2021 = HabitMath.monthCalendar(h, emptyList(), 2021, 2, LocalDate(2021, 2, 15))
        assertEquals(28, feb2021.size)

        // yearHeatmap 53 列 * 7 天，校验 0..4 色阶与未来/起算前钳位
        val endDate = LocalDate(2024, 2, 29)
        val heatmap = HabitMath.yearHeatmap(
            h,
            listOf(log(20240115, 4), log(20240201, 1), log(20240202, 2), log(20240203, 4)),
            endDate = endDate,
            weeks = 53,
        )
        assertEquals(53, heatmap.size)
        assertTrue(heatmap.all { it.size == 7 })
        val cells = heatmap.flatten().associateBy { it.ymd }
        assertEquals(0, cells[20240115]?.level) // 早于 start_date 被钳为 0
        assertEquals(2, cells[20240201]?.level) // 1/4 = 0.25 -> level 2 (ratio < 0.5)
        assertEquals(3, cells[20240202]?.level) // 2/4 = 0.50 -> level 3
        assertEquals(4, cells[20240203]?.level) // 4/4 = 1.00 -> level 4
        assertEquals(0, cells[20240301]?.level) // 未来日期 -> 0
    }

    @Test fun `shouldFireHabitReminder 与 nextReminderTriggerMillis 智能不打扰判定`() {
        val zone = TimeZone.UTC
        val date = LocalDate(2026, 11, 25) // 周三
        val daily = habit(freqType = HabitMath.FreqType.DAILY, remindTime = 9 * 60L, startDate = 20261125)

        // 1. 未达标 -> 触发；达标/软删/归档 -> 跳过
        assertTrue(HabitMath.shouldFireHabitReminder(daily, null, date))
        assertFalse(HabitMath.shouldFireHabitReminder(daily, log(20261125, 1), date))
        assertFalse(HabitMath.shouldFireHabitReminder(habit(archived = 1L), null, date))
        assertFalse(HabitMath.shouldFireHabitReminder(habit(deleted = 100L), null, date))
        assertFalse(HabitMath.shouldFireHabitReminder(habit(remindTime = null), null, date))

        // 2. WEEKLY_DAYS 非执行日跳过，nextReminderTriggerMillis 自动跳到下一个执行日
        // 周一(1) + 周五(16) = 17；2026-11-25 是周三
        val monFri = habit(freqType = HabitMath.FreqType.WEEKLY_DAYS, freqValue = 17, remindTime = 9 * 60L, startDate = 20261101)
        assertFalse(HabitMath.shouldFireHabitReminder(monFri, null, date))
        val nowWedMorning = LocalDate(2026, 11, 25).atTime(8, 0).toInstant(zone).toEpochMilliseconds()
        val nextFri = HabitMath.nextReminderTriggerMillis(monFri, emptyList(), nowWedMorning, zone)
        assertNotNull(nextFri)
        assertEquals(LocalDate(2026, 11, 27).atTime(9, 0).toInstant(zone).toEpochMilliseconds(), nextFri)

        // 3. WEEKLY_QUOTA 本周已达标后，跳过本周剩余日子，下周一再提醒
        val quotaHabit = habit(freqType = HabitMath.FreqType.WEEKLY_QUOTA, freqValue = 2, remindTime = 9 * 60L, startDate = 20261101)
        val quotaLogs = listOf(log(20261123), log(20261124)) // 周一、周二已完成 2 次
        assertFalse(HabitMath.shouldFireHabitReminder(quotaHabit, null, date, weekCompletedDays = 2))
        val nextMon = HabitMath.nextReminderTriggerMillis(quotaHabit, quotaLogs, nowWedMorning, zone)
        assertEquals(LocalDate(2026, 11, 30).atTime(9, 0).toInstant(zone).toEpochMilliseconds(), nextMon)

        // 4. 今日已过提醒时间（09:30 > 09:00）-> 推到明天 09:00
        val nowAfterNine = LocalDate(2026, 11, 25).atTime(9, 30).toInstant(zone).toEpochMilliseconds()
        val nextTomorrow = HabitMath.nextReminderTriggerMillis(daily, emptyList(), nowAfterNine, zone)
        assertEquals(LocalDate(2026, 11, 26).atTime(9, 0).toInstant(zone).toEpochMilliseconds(), nextTomorrow)

        // 5. 零掩码返回 null
        assertNull(HabitMath.nextReminderTriggerMillis(habit(freqType = HabitMath.FreqType.WEEKLY_DAYS, freqValue = 0), emptyList(), nowWedMorning, zone))
    }
}
