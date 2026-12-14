@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.core.TaskTime.TaskTimeStatus
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class Phase1DesktopLogicTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val today = LocalDate(2026, 12, 15)
    private val now = LocalDateTime(2026, 12, 15, 12, 0).toInstant(zone).toEpochMilliseconds()

    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int, z: TimeZone = zone): Long =
        LocalDateTime(year, month, day, hour, minute).toInstant(z).toEpochMilliseconds()

    private fun task(
        id: Long,
        title: String = "任务$id",
        done: Long = 0L,
        due: Long? = null,
        end: Long? = null,
        priority: Long = 0L,
        completed: Long? = null,
        deleted: Long = 0L,
    ) = Tasks(
        _id = id,
        title = title,
        done = done,
        created = now - 1_000_000L,
        due = due,
        remind = null,
        note = "",
        priority = priority,
        private_ = 0L,
        series = null,
        slot = null,
        completed = completed,
        list_id = null,
        end = end,
        deleted = deleted,
        project_id = null,
        sort = id,
        uuid = "t-$id",
        updated_at = now,
        exec_status = if (done != 0L) 3L else 0L,
        follow_up_date = null,
    )

    private fun sub(id: Long, taskId: Long) = Subs(
        _id = id,
        task = taskId,
        parent_id = null,
        title = "子任务$id",
        done = 0L,
        priority = 0L,
        sort = id,
        deleted = 0L,
        uuid = "s-$id",
        updated_at = now,
    )

    @Test
    fun quickAddDraftPreservesTitleTimeRangeAndPriority() {
        val draft = extractQuickAddDraft("明天14:00-15:30 现场测量 !高", now, zone)
        assertEquals("现场测量", draft.title)
        assertEquals(millis(2026, 12, 16, 14, 0), draft.due)
        assertEquals(millis(2026, 12, 16, 15, 30), draft.end)
        assertEquals(3, draft.priority)
        assertEquals("明天14:00-15:30 现场测量 !高", draft.rawText)

        val plain = extractQuickAddDraft("写周报", now, zone)
        assertEquals("写周报", plain.title)
        assertEquals(null, plain.due)
        assertEquals(null, plain.end)
        assertEquals(0, plain.priority)

        val empty = extractQuickAddDraft("   ", now, zone)
        assertEquals("", empty.title)
        assertEquals(null, empty.due)
        assertEquals(null, empty.end)
        assertEquals(0, empty.priority)
    }

    @Test
    fun enterCommitGuardBlocksImeModifiersAndRepeat() {
        val enterKeyDown = { ctrl: Boolean, alt: Boolean, shift: Boolean, meta: Boolean, comp: Boolean, repeat: Boolean ->
            shouldCommitOnEnter(
                key = Key.Enter,
                type = KeyEventType.KeyDown,
                isCtrl = ctrl,
                isAlt = alt,
                isShift = shift,
                isMeta = meta,
                hasComposition = comp,
                isRepeat = repeat,
            )
        }
        assertTrue(enterKeyDown(false, false, false, false, false, false))
        assertFalse(enterKeyDown(false, false, false, false, true, false), "中文 IME 组合态按 Enter 不得提交")
        assertFalse(enterKeyDown(true, false, false, false, false, false), "Ctrl+Enter 不得触发快速提交")
        assertFalse(enterKeyDown(false, true, false, false, false, false), "Alt+Enter 不得触发快速提交")
        assertFalse(enterKeyDown(false, false, true, false, false, false), "Shift+Enter 不得触发快速提交")
        assertFalse(enterKeyDown(false, false, false, true, false, false), "Meta+Enter 不得触发快速提交")
        assertFalse(enterKeyDown(false, false, false, false, false, true), "按键自动重复不得重复提交")
        assertFalse(
            shouldCommitOnEnter(
                key = Key.Enter,
                type = KeyEventType.KeyUp,
                isCtrl = false,
                isAlt = false,
                isShift = false,
                isMeta = false,
                hasComposition = false,
            ),
        )
        assertFalse(
            shouldCommitOnEnter(
                key = Key.Spacebar,
                type = KeyEventType.KeyDown,
                isCtrl = false,
                isAlt = false,
                isShift = false,
                isMeta = false,
                hasComposition = false,
            ),
        )
    }

    @Test
    fun submitThrottleBlocksWithinWindowAndAllowsAfterWindow() {
        val throttle = SubmitThrottle(minIntervalMs = 250L)
        assertTrue(throttle.tryAcquire("写周报", 1_000L))
        assertFalse(throttle.tryAcquire("写周报", 1_100L), "节流窗口内重复提交必须被拦截")
        assertFalse(throttle.tryAcquire("另一条", 1_249L), "节流窗口内任意文本重复触发都要拦截")
        assertTrue(throttle.tryAcquire("写周报", 1_250L), "窗口外应放行")
        assertFalse(throttle.tryAcquire("写周报", 1_400L))
        throttle.reset()
        assertTrue(throttle.tryAcquire("写周报", 1_401L), "reset 后应立即放行")
    }

    @Test
    fun timeBadgeMatchesTaskTimeClassifyForAllStatuses() {
        val completedDue = millis(2026, 12, 14, 9, 0)
        val completedEnd = millis(2026, 12, 14, 10, 0)
        val overdueDue = millis(2026, 12, 14, 10, 0)
        val overdueEnd = millis(2026, 12, 14, 11, 0)
        val todayPastDue = millis(2026, 12, 15, 9, 0)
        val todayPastEnd = millis(2026, 12, 15, 10, 0)
        val inProgressDue = millis(2026, 12, 15, 11, 0)
        val inProgressEnd = millis(2026, 12, 15, 13, 0)
        val upcomingDue = millis(2026, 12, 15, 14, 0)
        val upcomingEnd = millis(2026, 12, 15, 15, 30)

        val cases = listOf(
            listOf(1L, true, completedDue, completedEnd),
            listOf(2L, false, overdueDue, overdueEnd),
            listOf(3L, false, todayPastDue, todayPastEnd),
            listOf(4L, false, inProgressDue, inProgressEnd),
            listOf(5L, false, upcomingDue, upcomingEnd),
        )
        val expectedStatuses = listOf(
            TaskTimeStatus.COMPLETED,
            TaskTimeStatus.OVERDUE_PAST_DAY,
            TaskTimeStatus.TODAY_PAST,
            TaskTimeStatus.IN_PROGRESS,
            TaskTimeStatus.UPCOMING,
        )
        cases.forEachIndexed { index, (_, done, due, end) ->
            val status = TaskTime.classify(done as Boolean, due as Long?, end as Long?, zone, now)
            assertEquals(expectedStatuses[index], status)
            val badge = formatTaskTimeBadge(status, due, end, today, zone)
            when (status) {
                TaskTimeStatus.COMPLETED -> {
                    assertFalse(badge.text.contains("逾期"), "已完成任务绝不显示逾期")
                    assertEquals(TaskTimeBadgeTone.MUTED, badge.tone)
                }
                TaskTimeStatus.OVERDUE_PAST_DAY -> {
                    assertEquals("逾期 · 12月14日 10:00–11:00", badge.text)
                    assertEquals(TaskTimeBadgeTone.DANGER, badge.tone)
                }
                TaskTimeStatus.TODAY_PAST -> {
                    assertEquals("已过 · 今天 09:00–10:00", badge.text)
                    assertEquals(TaskTimeBadgeTone.WARNING, badge.tone)
                }
                TaskTimeStatus.IN_PROGRESS -> {
                    assertEquals("进行中 · 今天 11:00–13:00", badge.text)
                    assertEquals(TaskTimeBadgeTone.ACCENT, badge.tone)
                }
                TaskTimeStatus.UPCOMING -> {
                    assertEquals("今天 14:00–15:30", badge.text)
                    assertEquals(TaskTimeBadgeTone.ACCENT, badge.tone)
                }
                TaskTimeStatus.UNSCHEDULED -> error("unexpected")
            }
        }

        val tomorrowDue = millis(2026, 12, 16, 9, 0)
        val tomorrowStatus = TaskTime.classify(false, tomorrowDue, null, zone, now)
        assertEquals(TaskTimeStatus.UPCOMING, tomorrowStatus)
        assertEquals("明天 09:00", formatTaskTimeBadge(tomorrowStatus, tomorrowDue, null, today, zone).text)
        assertEquals("", formatTaskTimeBadge(TaskTimeStatus.UNSCHEDULED, null, null, today, zone).text)
    }

    @Test
    fun formatTaskTimeBadgeUsesProvidedZoneForDateAndTime() {
        val utc = TimeZone.UTC
        val newYork = TimeZone.of("America/New_York")
        // 2026-12-16 02:00 UTC == 2026-12-15 21:00 America/New_York
        val due = LocalDateTime(2026, 12, 16, 2, 0).toInstant(utc).toEpochMilliseconds()
        val end = LocalDateTime(2026, 12, 16, 3, 30).toInstant(utc).toEpochMilliseconds()
        val todayDate = LocalDate(2026, 12, 15)
        val status = TaskTimeStatus.UPCOMING

        val utcBadge = formatTaskTimeBadge(status, due, end, todayDate, utc)
        assertEquals("明天 02:00–03:30", utcBadge.text)
        assertEquals(TaskTimeBadgeTone.NORMAL, utcBadge.tone)

        val nyBadge = formatTaskTimeBadge(status, due, end, todayDate, newYork)
        assertEquals("今天 21:00–22:30", nyBadge.text)
        assertEquals(TaskTimeBadgeTone.ACCENT, nyBadge.tone)

        // 状态前缀存在时同样必须使用传入 zone 的日期与时分
        val overdueStatus = TaskTimeStatus.OVERDUE_PAST_DAY
        assertEquals(
            "逾期 · 明天 02:00–03:30",
            formatTaskTimeBadge(overdueStatus, due, end, todayDate, utc).text,
        )
        assertEquals(
            "逾期 · 今天 21:00–22:30",
            formatTaskTimeBadge(overdueStatus, due, end, todayDate, newYork).text,
        )
    }

    @Test
    fun projectTaskModelAndFiltersUseTaskTimeOnDstDays() {
        // 夏令时结束日（25h）：2026-11-01 America/New_York
        val fallZone = TimeZone.of("America/New_York")
        val fallNow = millis(2026, 11, 1, 23, 50, fallZone)
        val fallDayStart = millis(2026, 11, 1, 0, 0, fallZone)
        val fallNextStart = millis(2026, 11, 2, 0, 0, fallZone)
        assertEquals(25 * 3_600_000L, fallNextStart - fallDayStart)
        assertEquals(fallDayStart to fallNextStart, TaskTime.dayBounds(fallZone, fallNow))

        val fallCompleted = millis(2026, 11, 1, 23, 30, fallZone)
        val fallTask = task(10L, done = 1L, due = fallCompleted, completed = fallCompleted)
        assertTrue(
            ProjectTaskModel.isCompletedToday(fallTask, fallZone, fallNow),
            "25h 夏令时日 23:30 完成必须仍算今天完成，不能被 86400000 截断到 23:00",
        )
        val fallItems = ProjectTaskModel.collect(listOf(fallTask), listOf(sub(100L, 10L)), fallZone, fallNow)
        assertEquals(TaskTimeStatus.COMPLETED, fallItems.single().timeStatus)
        assertFalse(fallItems.single().overdue)
        val fallTodayGroups = DesktopTaskFilters.todayGroupsWithCompleted(listOf(fallTask), fallZone, fallNow)
        assertTrue(fallTodayGroups.any { it.first == "今日已完成" && it.second.any { t -> t._id == 10L } })

        // 夏令时开始日（23h）：2026-03-08 America/New_York
        val springZone = TimeZone.of("America/New_York")
        val springNow = millis(2026, 3, 8, 12, 0, springZone)
        val springDayStart = millis(2026, 3, 8, 0, 0, springZone)
        val springNextStart = millis(2026, 3, 9, 0, 0, springZone)
        assertEquals(23 * 3_600_000L, springNextStart - springDayStart)
        assertEquals(springDayStart to springNextStart, TaskTime.dayBounds(springZone, springNow))

        val nextDayEarly = millis(2026, 3, 9, 0, 30, springZone)
        val springTask = task(11L, done = 1L, due = nextDayEarly, completed = nextDayEarly)
        assertFalse(
            ProjectTaskModel.isCompletedToday(springTask, springZone, springNow),
            "23h 夏令时日次日 00:30 不能被错误的 86400000 边界算作今天",
        )
        val springTodayGroups = DesktopTaskFilters.todayGroupsWithCompleted(listOf(springTask), springZone, springNow)
        assertFalse(springTodayGroups.any { it.first == "今日已完成" && it.second.any { t -> t._id == 11L } })

        // 项目任务时间状态与 TaskTime.classify 完全一致，已完成不标逾期
        val due = LocalDateTime(2026, 12, 14, 10, 0).toInstant(zone).toEpochMilliseconds()
        val statusTasks = listOf(
            task(21L, done = 1L, due = due, completed = now),
            task(22L, done = 0L, due = millis(2026, 12, 14, 9, 0), end = millis(2026, 12, 14, 10, 0)),
            task(23L, done = 0L, due = millis(2026, 12, 15, 9, 0), end = millis(2026, 12, 15, 10, 0)),
            task(24L, done = 0L, due = millis(2026, 12, 15, 11, 0), end = millis(2026, 12, 15, 13, 0)),
            task(25L, done = 0L, due = millis(2026, 12, 15, 14, 0), end = millis(2026, 12, 15, 15, 30)),
        )
        val statusSubs = statusTasks.mapIndexed { idx, t -> sub(200L + idx, t._id) }
        val items = ProjectTaskModel.collect(statusTasks, statusSubs, zone, now)
        items.forEach { item ->
            val expected = TaskTime.classify(
                item.task.done != 0L,
                item.task.due,
                item.task.end,
                zone,
                now,
            )
            assertEquals(expected, item.timeStatus, "item ${item.task._id} timeStatus 必须来自 TaskTime.classify")
            assertEquals(
                TaskTime.isCrossDayOverdue(item.task.done != 0L, item.task.due, item.task.end, zone, now),
                item.overdue,
            )
            assertFalse(item.task.done != 0L && item.overdue, "已完成任务 overdue 必须为 false")
        }
        assertEquals(
            setOf(
                TaskTimeStatus.COMPLETED,
                TaskTimeStatus.OVERDUE_PAST_DAY,
                TaskTimeStatus.TODAY_PAST,
                TaskTimeStatus.IN_PROGRESS,
                TaskTimeStatus.UPCOMING,
            ),
            items.map { it.timeStatus }.toSet(),
        )
        assertEquals(TaskTimeStatus.COMPLETED, items.first { it.task._id == 21L }.timeStatus)

        // 桌面筛选在 DST 25h 日同样以 TaskTime 边界决定“今日已完成”
        val planCompleted = task(30L, done = 1L, due = fallNextStart + 3_600_000L, completed = fallCompleted)
        val planGroups = DesktopTaskFilters.planListGroupsWithCompletedToday(listOf(planCompleted), fallZone, fallNow)
        assertTrue(planGroups.any { it.first == "今日已完成" && it.second.any { t -> t._id == 30L } })
        val quadrants = DesktopTaskFilters.planQuadrantsWithCompletedToday(listOf(planCompleted), fallZone, fallNow)
        assertTrue(quadrants.flatMap { it.tasks }.any { it._id == 30L })
    }

    @Test
    fun taskTimeDefaultsAndQuarterHelpersStayConsistentAcrossDst() {
        val fallZone = TimeZone.of("America/New_York")
        val lateNow = millis(2026, 11, 1, 22, 30, fallZone)
        val expectedLate = millis(2026, 11, 1, 23, 30, fallZone)
        assertEquals(expectedLate, TaskTime.defaultTodayDueMillis(lateNow, fallZone))
        val target = LocalDate(2026, 11, 2)
        assertEquals(millis(2026, 11, 2, 9, 0, fallZone), TaskTime.defaultDateDueMillis(target, fallZone))

        // 跨天任务平移保留原始持续时长
        val crossDue = millis(2026, 12, 15, 22, 0)
        val crossEnd = millis(2026, 12, 16, 4, 0)
        val movedDue = millis(2026, 12, 16, 21, 0)
        val pair = TaskTime.shiftStartKeepingDuration(crossDue, crossEnd, movedDue)
        assertEquals(movedDue, pair.due)
        assertEquals(crossEnd - crossDue, pair.end!! - pair.due)
        assertFalse(pair.end == millis(2026, 12, 17, 0, 0))

        // 三象限桶与 TaskTime 口径一致（明天及之后）
        val tomorrow = LocalDateTime(2026, 12, 16, 9, 0).toInstant(zone).toEpochMilliseconds()
        val buckets = TaskGrouper.planQuadrants(listOf(task(40L, due = tomorrow, priority = 3L)), zone, now)
        assertEquals(listOf(40L), buckets.first { it.quadrant == TaskGrouper.PlanQuadrant.HIGH }.tasks.map { it._id })
        assertEquals(listOf(40L), TaskGrouper.planQuadrants(listOf(task(40L, due = tomorrow, priority = 3L)), zone, now)
            .flatMap { it.tasks }.map { it._id })
    }
}
