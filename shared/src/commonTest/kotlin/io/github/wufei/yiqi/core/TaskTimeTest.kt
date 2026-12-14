@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 共享自然日锚点、统一状态判定、默认时间与纯函数改期测试（覆盖多时区与夏令时 23h/25h 日）。 */
class TaskTimeTest {

    private val shanghai = TimeZone.of("Asia/Shanghai")
    private val newYork = TimeZone.of("America/New_York")
    private val berlin = TimeZone.of("Europe/Berlin")

    private fun ms(date: LocalDate, hour: Int, minute: Int, zone: TimeZone): Long =
        LocalDateTime(date.year, date.monthNumber, date.dayOfMonth, hour, minute)
            .toInstant(zone).toEpochMilliseconds()

    private fun local(millis: Long, zone: TimeZone) =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)

    @Test fun `自然日锚点-夏令时23小时春跳日`() {
        val date = LocalDate(2026, 3, 8)
        val now = ms(date, 12, 0, newYork)
        val a = TaskTime.dayAnchors(newYork, now)
        assertEquals(ms(LocalDate(2026, 3, 8), 0, 0, newYork), a.todayStart)
        assertEquals(ms(LocalDate(2026, 3, 9), 0, 0, newYork), a.tomorrowStart)
        assertEquals(ms(LocalDate(2026, 3, 10), 0, 0, newYork), a.dayAfterTomorrowStart)
        assertEquals(ms(LocalDate(2026, 3, 15), 0, 0, newYork), a.weekEnd)
        assertEquals(23 * 3_600_000L, a.tomorrowStart - a.todayStart)
        assertEquals(24 * 3_600_000L, a.dayAfterTomorrowStart - a.tomorrowStart)
        assertEquals(167 * 3_600_000L, a.weekEnd - a.todayStart)

        val (todayStart, tomorrowStart) = TaskTime.dayBounds(newYork, now)
        assertEquals(a.todayStart, todayStart)
        assertEquals(a.tomorrowStart, tomorrowStart)
    }

    @Test fun `自然日锚点-夏令时25小时秋跳日`() {
        val date = LocalDate(2026, 11, 1)
        val now = ms(date, 12, 0, newYork)
        val a = TaskTime.dayAnchors(newYork, now)
        assertEquals(ms(LocalDate(2026, 11, 1), 0, 0, newYork), a.todayStart)
        assertEquals(ms(LocalDate(2026, 11, 2), 0, 0, newYork), a.tomorrowStart)
        assertEquals(ms(LocalDate(2026, 11, 3), 0, 0, newYork), a.dayAfterTomorrowStart)
        assertEquals(ms(LocalDate(2026, 11, 8), 0, 0, newYork), a.weekEnd)
        assertEquals(25 * 3_600_000L, a.tomorrowStart - a.todayStart)
        assertEquals(24 * 3_600_000L, a.dayAfterTomorrowStart - a.tomorrowStart)
        assertEquals(169 * 3_600_000L, a.weekEnd - a.todayStart)
    }

    @Test fun `自然日锚点-柏林与上海时区`() {
        val berlinSpring = ms(LocalDate(2026, 3, 29), 8, 0, berlin)
        assertEquals(
            23 * 3_600_000L,
            TaskTime.dayAnchors(berlin, berlinSpring).let { it.tomorrowStart - it.todayStart },
        )
        val berlinFall = ms(LocalDate(2026, 10, 25), 8, 0, berlin)
        assertEquals(
            25 * 3_600_000L,
            TaskTime.dayAnchors(berlin, berlinFall).let { it.tomorrowStart - it.todayStart },
        )
        val shanghaiNow = ms(LocalDate(2026, 12, 14), 10, 0, shanghai)
        assertEquals(
            24 * 3_600_000L,
            TaskTime.dayAnchors(shanghai, shanghaiNow).let { it.tomorrowStart - it.todayStart },
        )
        assertEquals(LocalDate(2026, 12, 14), TaskTime.localDateOf(shanghaiNow, shanghai))
        assertEquals(LocalDate(2026, 12, 13), TaskTime.localDateOf(shanghaiNow, newYork))
        assertEquals(
            ms(LocalDate(2026, 12, 14), 0, 0, shanghai),
            TaskTime.dayStartMillis(LocalDate(2026, 12, 14), shanghai),
        )
    }

    @Test fun `统一截止时间-结束时间优先并兼容0`() {
        assertEquals(200L, TaskTime.deadlineOf(100L, 200L))
        assertEquals(100L, TaskTime.deadlineOf(100L, null))
        assertEquals(100L, TaskTime.deadlineOf(100L, 0L))
        assertEquals(100L, TaskTime.deadlineOf(100L, -5L))
        assertNull(TaskTime.deadlineOf(null, null))
        assertNull(TaskTime.deadlineOf(null, 0L))
        assertEquals(500L, TaskTime.deadlineOf(null, 500L))
    }

    @Test fun `状态判定-已完成不逾期`() {
        val now = ms(LocalDate(2026, 12, 14), 16, 0, shanghai)
        assertEquals(
            TaskTime.TaskTimeStatus.COMPLETED,
            TaskTime.classify(true, ms(LocalDate(2026, 12, 13), 10, 0, shanghai), null, shanghai, now),
        )
        assertFalse(
            TaskTime.isCrossDayOverdue(
                true, ms(LocalDate(2026, 12, 13), 10, 0, shanghai), null, shanghai, now,
            ),
        )
    }

    @Test fun `状态判定-无日期与跨天逾期与当天已过`() {
        val now = ms(LocalDate(2026, 12, 14), 16, 0, shanghai)
        val yesterday = ms(LocalDate(2026, 12, 13), 10, 0, shanghai)
        val todayEarlier = ms(LocalDate(2026, 12, 14), 14, 0, shanghai)
        val todayLater = ms(LocalDate(2026, 12, 14), 17, 0, shanghai)
        val tomorrow = ms(LocalDate(2026, 12, 15), 9, 0, shanghai)

        assertEquals(TaskTime.TaskTimeStatus.UNSCHEDULED, TaskTime.classify(false, null, null, shanghai, now))
        assertEquals(TaskTime.TaskTimeStatus.OVERDUE_PAST_DAY, TaskTime.classify(false, yesterday, null, shanghai, now))
        assertEquals(TaskTime.TaskTimeStatus.TODAY_PAST, TaskTime.classify(false, todayEarlier, null, shanghai, now))
        assertEquals(TaskTime.TaskTimeStatus.UPCOMING, TaskTime.classify(false, todayLater, null, shanghai, now))
        assertEquals(TaskTime.TaskTimeStatus.UPCOMING, TaskTime.classify(false, tomorrow, null, shanghai, now))

        assertTrue(TaskTime.isCrossDayOverdue(false, yesterday, null, shanghai, now))
        assertTrue(TaskTime.isTodayPast(false, todayEarlier, null, shanghai, now))
        assertFalse(TaskTime.isTodayPast(false, todayLater, null, shanghai, now))
        assertFalse(TaskTime.isCrossDayOverdue(false, todayEarlier, null, shanghai, now))
    }

    @Test fun `状态判定-进行中时段任务不逾期且结束时间优先`() {
        val date = LocalDate(2026, 12, 14)
        val due = ms(date, 14, 0, shanghai)
        val end = ms(date, 15, 30, shanghai)

        val atDue = TaskTime.classify(false, due, end, shanghai, due)
        val inMiddle = TaskTime.classify(false, due, end, shanghai, ms(date, 15, 0, shanghai))
        val afterEnd = TaskTime.classify(false, due, end, shanghai, ms(date, 16, 0, shanghai))
        val beforeDue = TaskTime.classify(false, due, end, shanghai, ms(date, 13, 0, shanghai))

        assertEquals(TaskTime.TaskTimeStatus.IN_PROGRESS, atDue)
        assertEquals(TaskTime.TaskTimeStatus.IN_PROGRESS, inMiddle)
        assertEquals(TaskTime.TaskTimeStatus.TODAY_PAST, afterEnd)
        assertEquals(TaskTime.TaskTimeStatus.UPCOMING, beforeDue)
        assertTrue(TaskTime.isInProgress(false, due, end, shanghai, inMiddle.let { ms(date, 15, 0, shanghai) }))
        assertFalse(TaskTime.isTodayPast(false, due, end, shanghai, ms(date, 15, 0, shanghai)))

        // 结束时间跨到今天：开始时间在昨天，截止时间以今天结束时间为准 → 不跨天逾期
        val yesterdayDue = ms(LocalDate(2026, 12, 13), 14, 0, shanghai)
        val todayEnd = ms(date, 17, 0, shanghai)
        assertEquals(
            TaskTime.TaskTimeStatus.IN_PROGRESS,
            TaskTime.classify(false, yesterdayDue, todayEnd, shanghai, ms(date, 16, 0, shanghai)),
        )
        assertEquals(
            TaskTime.TaskTimeStatus.TODAY_PAST,
            TaskTime.classify(false, yesterdayDue, todayEnd, shanghai, ms(date, 18, 0, shanghai)),
        )
    }

    @Test fun `状态判定-跨天时段进行中与旧end为0兼容`() {
        val due = ms(LocalDate(2026, 12, 14), 22, 0, shanghai)
        val end = ms(LocalDate(2026, 12, 15), 2, 0, shanghai)
        val during = ms(LocalDate(2026, 12, 15), 1, 0, shanghai)
        val after = ms(LocalDate(2026, 12, 15), 3, 0, shanghai)
        assertEquals(TaskTime.TaskTimeStatus.IN_PROGRESS, TaskTime.classify(false, due, end, shanghai, during))
        assertEquals(TaskTime.TaskTimeStatus.TODAY_PAST, TaskTime.classify(false, due, end, shanghai, after))

        val earlierToday = ms(LocalDate(2026, 12, 14), 14, 0, shanghai)
        val now = ms(LocalDate(2026, 12, 14), 16, 0, shanghai)
        // end = 0 的历史数据按无结束时间处理，仍使用 due 判定为当天已过而非跨天逾期
        assertEquals(
            TaskTime.TaskTimeStatus.TODAY_PAST,
            TaskTime.classify(false, earlierToday, 0L, shanghai, now),
        )
    }

    @Test fun `默认今天时间-22点前取下一整点-22点后取23点半`() {
        val date = LocalDate(2026, 12, 14)
        assertEquals(
            ms(date, 11, 0, shanghai),
            TaskTime.defaultTodayDueMillis(ms(date, 10, 15, shanghai), shanghai),
        )
        assertEquals(
            ms(date, 22, 0, shanghai),
            TaskTime.defaultTodayDueMillis(ms(date, 21, 59, shanghai), shanghai),
        )
        assertEquals(
            ms(date, 23, 30, shanghai),
            TaskTime.defaultTodayDueMillis(ms(date, 22, 0, shanghai), shanghai),
        )
        assertEquals(
            ms(date, 23, 30, shanghai),
            TaskTime.defaultTodayDueMillis(ms(date, 23, 45, shanghai), shanghai),
        )
        // 按本地时区而非服务端时区计算
        val nyLate = ms(date, 23, 0, newYork)
        assertEquals(ms(date, 23, 30, newYork), TaskTime.defaultTodayDueMillis(nyLate, newYork))
    }

    @Test fun `默认指定日期时间`() {
        val date = LocalDate(2026, 12, 15)
        assertEquals(ms(date, 9, 0, shanghai), TaskTime.defaultDateDueMillis(date, shanghai))
        assertEquals(ms(date, 14, 30, shanghai), TaskTime.defaultDateDueMillis(date, shanghai, 14, 30))
        assertEquals(ms(date, 9, 0, berlin), TaskTime.defaultDateDueMillis(date, berlin))
    }

    @Test fun `改期到目标日期-保留时分与持续时长`() {
        val oldDue = ms(LocalDate(2026, 12, 14), 14, 0, shanghai)
        val oldEnd = ms(LocalDate(2026, 12, 14), 15, 30, shanghai)
        val pair = TaskTime.shiftToDate(oldDue, oldEnd, LocalDate(2026, 12, 15), shanghai)
        assertEquals(ms(LocalDate(2026, 12, 15), 14, 0, shanghai), pair.due)
        assertEquals(ms(LocalDate(2026, 12, 15), 15, 30, shanghai), pair.end)
        assertEquals(90 * 60_000L, pair.end!! - pair.due)
    }

    @Test fun `改期到目标日期-无结束时间与旧end为0`() {
        val oldDue = ms(LocalDate(2026, 12, 14), 14, 0, shanghai)
        val noEnd = TaskTime.shiftToDate(oldDue, null, LocalDate(2026, 12, 15), shanghai)
        assertEquals(ms(LocalDate(2026, 12, 15), 14, 0, shanghai), noEnd.due)
        assertNull(noEnd.end)

        val legacyZero = TaskTime.shiftToDate(oldDue, 0L, LocalDate(2026, 12, 15), shanghai)
        assertEquals(ms(LocalDate(2026, 12, 15), 14, 0, shanghai), legacyZero.due)
        assertNull(legacyZero.end)

        val invalidEnd = TaskTime.shiftToDate(oldDue, oldDue - 1_000L, LocalDate(2026, 12, 15), shanghai)
        assertNull(invalidEnd.end)
    }

    @Test fun `改期到目标日期-首次排期使用fallback时间`() {
        val date = LocalDate(2026, 12, 15)
        val defaultPair = TaskTime.shiftToDate(null, null, date, shanghai)
        assertEquals(ms(date, 9, 0, shanghai), defaultPair.due)
        assertNull(defaultPair.end)

        val customPair = TaskTime.shiftToDate(null, null, date, shanghai, fallbackHour = 10, fallbackMinute = 15)
        assertEquals(ms(date, 10, 15, shanghai), customPair.due)
        assertNull(customPair.end)
    }

    @Test fun `改期到目标日期-跨天时段保持精确4小时时长`() {
        val oldDue = ms(LocalDate(2026, 12, 14), 22, 0, shanghai)
        val oldEnd = ms(LocalDate(2026, 12, 15), 2, 0, shanghai)
        val pair = TaskTime.shiftToDate(oldDue, oldEnd, LocalDate(2026, 12, 15), shanghai)
        assertEquals(ms(LocalDate(2026, 12, 15), 22, 0, shanghai), pair.due)
        assertEquals(ms(LocalDate(2026, 12, 16), 2, 0, shanghai), pair.end)
        assertEquals(4 * 3_600_000L, pair.end!! - pair.due)
    }

    @Test fun `改期到目标日期-多时区本地时分与持续时长保持`() {
        // 同一时刻在上海是 12/14 14:00，在纽约是 12/14 01:00，在柏林是 12/14 07:00
        val oldDue = ms(LocalDate(2026, 12, 14), 14, 0, shanghai)
        val oldEnd = oldDue + 90 * 60_000L

        val shanghaiPair = TaskTime.shiftToDate(oldDue, oldEnd, LocalDate(2026, 12, 15), shanghai)
        val shanghaiLocal = local(shanghaiPair.due, shanghai)
        assertEquals(14, shanghaiLocal.hour)
        assertEquals(0, shanghaiLocal.minute)
        assertEquals(90 * 60_000L, shanghaiPair.end!! - shanghaiPair.due)

        val nyPair = TaskTime.shiftToDate(oldDue, oldEnd, LocalDate(2026, 12, 15), newYork)
        val nyLocal = local(nyPair.due, newYork)
        assertEquals(LocalDate(2026, 12, 15), nyLocal.date)
        assertEquals(1, nyLocal.hour)
        assertEquals(0, nyLocal.minute)
        assertEquals(90 * 60_000L, nyPair.end!! - nyPair.due)

        val berlinPair = TaskTime.shiftToDate(oldDue, oldEnd, LocalDate(2026, 12, 15), berlin)
        val berlinLocal = local(berlinPair.due, berlin)
        assertEquals(LocalDate(2026, 12, 15), berlinLocal.date)
        assertEquals(7, berlinLocal.hour)
        assertEquals(0, berlinLocal.minute)
        assertEquals(90 * 60_000L, berlinPair.end!! - berlinPair.due)
    }

    @Test fun `改期到目标日期-夏令时切换日保持本地时分与时长`() {
        val springOldDue = ms(LocalDate(2026, 3, 7), 14, 0, newYork)
        val springOldEnd = ms(LocalDate(2026, 3, 7), 15, 30, newYork)
        val spring = TaskTime.shiftToDate(springOldDue, springOldEnd, LocalDate(2026, 3, 8), newYork)
        val springDueLocal = local(spring.due, newYork)
        val springEndLocal = local(spring.end!!, newYork)
        assertEquals(LocalDate(2026, 3, 8), springDueLocal.date)
        assertEquals(14, springDueLocal.hour)
        assertEquals(0, springDueLocal.minute)
        assertEquals(15, springEndLocal.hour)
        assertEquals(30, springEndLocal.minute)
        assertEquals(90 * 60_000L, spring.end!! - spring.due)

        val fallOldDue = ms(LocalDate(2026, 10, 31), 14, 0, newYork)
        val fallOldEnd = ms(LocalDate(2026, 10, 31), 15, 30, newYork)
        val fall = TaskTime.shiftToDate(fallOldDue, fallOldEnd, LocalDate(2026, 11, 1), newYork)
        val fallDueLocal = local(fall.due, newYork)
        val fallEndLocal = local(fall.end!!, newYork)
        assertEquals(LocalDate(2026, 11, 1), fallDueLocal.date)
        assertEquals(14, fallDueLocal.hour)
        assertEquals(0, fallDueLocal.minute)
        assertEquals(15, fallEndLocal.hour)
        assertEquals(30, fallEndLocal.minute)
        assertEquals(90 * 60_000L, fall.end!! - fall.due)
    }

    @Test fun `改期到目标日期-柏林夏令时切换日`() {
        val oldDue = ms(LocalDate(2026, 3, 28), 9, 0, berlin)
        val oldEnd = ms(LocalDate(2026, 3, 28), 10, 0, berlin)
        val pair = TaskTime.shiftToDate(oldDue, oldEnd, LocalDate(2026, 3, 29), berlin)
        val dueLocal = local(pair.due, berlin)
        val endLocal = local(pair.end!!, berlin)
        assertEquals(LocalDate(2026, 3, 29), dueLocal.date)
        assertEquals(9, dueLocal.hour)
        assertEquals(10, endLocal.hour)
        assertEquals(60 * 60_000L, pair.end!! - pair.due)
    }

    @Test fun `仅替换开始时间时保留原持续时长`() {
        val oldDue = ms(LocalDate(2026, 12, 14), 14, 0, shanghai)
        val oldEnd = ms(LocalDate(2026, 12, 14), 15, 30, shanghai)
        val newDue = ms(LocalDate(2026, 12, 18), 9, 0, shanghai)
        val kept = TaskTime.shiftStartKeepingDuration(oldDue, oldEnd, newDue)
        assertEquals(newDue, kept.due)
        assertEquals(newDue + 90 * 60_000L, kept.end)

        assertNull(TaskTime.shiftStartKeepingDuration(oldDue, null, newDue).end)
        assertNull(TaskTime.shiftStartKeepingDuration(oldDue, oldDue, newDue).end)
        assertNull(TaskTime.shiftStartKeepingDuration(oldDue, oldDue - 1_000L, newDue).end)
        assertNull(TaskTime.shiftStartKeepingDuration(null, oldEnd, newDue).end)
    }
}
