@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 双端共用的时间与逾期判断工具（纯函数，无平台依赖）。
 *
 * 所有自然日边界都基于 [LocalDate] 与 [DatePeriod] 计算，禁止使用固定 86400000 毫秒，
 * 从而在时区切换与夏令时 23h/25h 自然日下保持精确。
 */
object TaskTime {

    /** 以本地自然日计算的四个时间锚点（毫秒时间戳）。 */
    data class DayAnchors(
        val todayStart: Long,
        val tomorrowStart: Long,
        val dayAfterTomorrowStart: Long,
        val weekEnd: Long,
    )

    /** 统一时间状态，用于区分跨天逾期、当天已过时间与进行中的时段任务。 */
    enum class TaskTimeStatus {
        COMPLETED,
        OVERDUE_PAST_DAY,
        TODAY_PAST,
        IN_PROGRESS,
        UPCOMING,
        UNSCHEDULED,
    }

    /** 改期后的起止时间对。 */
    data class SchedulePair(
        val due: Long,
        val end: Long?,
    )

    /** 将毫秒时间戳转换为指定时区下的本地自然日。 */
    fun localDateOf(millis: Long, zone: TimeZone): LocalDate =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).date

    /** 指定本地自然日在该时区的 00:00 毫秒时间戳。 */
    fun dayStartMillis(date: LocalDate, zone: TimeZone): Long =
        date.atStartOfDayIn(zone).toEpochMilliseconds()

    /** 当前本地自然日的 `[todayStart, tomorrowStart)` 边界。 */
    fun dayBounds(zone: TimeZone, nowMillis: Long): Pair<Long, Long> {
        val today = localDateOf(nowMillis, zone)
        return dayStartMillis(today, zone) to dayStartMillis(today.plus(DatePeriod(days = 1)), zone)
    }

    /** 今天 / 明天 / 后天 / 7 天后四个本地自然日锚点。 */
    fun dayAnchors(zone: TimeZone, nowMillis: Long): DayAnchors {
        val today = localDateOf(nowMillis, zone)
        return DayAnchors(
            todayStart = dayStartMillis(today, zone),
            tomorrowStart = dayStartMillis(today.plus(DatePeriod(days = 1)), zone),
            dayAfterTomorrowStart = dayStartMillis(today.plus(DatePeriod(days = 2)), zone),
            weekEnd = dayStartMillis(today.plus(DatePeriod(days = 7)), zone),
        )
    }

    /**
     * 统一截止时间：有结束时间时以结束时间为准，否则使用开始时间。
     * 兼容历史数据中 `end = 0` 表示「无结束时间」。
     */
    fun deadlineOf(due: Long?, end: Long?): Long? =
        if (end != null && end > 0L) end else due

    /**
     * 统一状态判定：
     * - 已完成绝不显示逾期；
     * - 无开始时间视为未排期；
     * - 进行中的时段任务（`due <= now < end`）绝不显示为逾期；
     * - 跨天逾期（截止早于今天 0 点）与当天已过时间分开。
     */
    fun classify(
        done: Boolean,
        due: Long?,
        end: Long?,
        zone: TimeZone,
        nowMillis: Long,
    ): TaskTimeStatus {
        if (done) return TaskTimeStatus.COMPLETED
        if (due == null) return TaskTimeStatus.UNSCHEDULED
        if (end != null && end > due && nowMillis in due until end) {
            return TaskTimeStatus.IN_PROGRESS
        }
        val deadline = deadlineOf(due, end)!!
        val (todayStart, tomorrowStart) = dayBounds(zone, nowMillis)
        return when {
            deadline < todayStart -> TaskTimeStatus.OVERDUE_PAST_DAY
            deadline in todayStart until tomorrowStart && deadline < nowMillis -> TaskTimeStatus.TODAY_PAST
            else -> TaskTimeStatus.UPCOMING
        }
    }

    fun isCrossDayOverdue(
        done: Boolean,
        due: Long?,
        end: Long?,
        zone: TimeZone,
        nowMillis: Long,
    ): Boolean = classify(done, due, end, zone, nowMillis) == TaskTimeStatus.OVERDUE_PAST_DAY

    fun isTodayPast(
        done: Boolean,
        due: Long?,
        end: Long?,
        zone: TimeZone,
        nowMillis: Long,
    ): Boolean = classify(done, due, end, zone, nowMillis) == TaskTimeStatus.TODAY_PAST

    fun isInProgress(
        done: Boolean,
        due: Long?,
        end: Long?,
        zone: TimeZone,
        nowMillis: Long,
    ): Boolean = classify(done, due, end, zone, nowMillis) == TaskTimeStatus.IN_PROGRESS

    /**
     * 各入口统一的「今天」默认时间：
     * 当前本地小时 `< 22` 时取 `(hour + 1):00`，否则取当天 `23:30`。
     */
    fun defaultTodayDueMillis(nowMillis: Long, zone: TimeZone): Long {
        val local = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
        return if (local.hour < 22) {
            local.date.atTime(local.hour + 1, 0).toInstant(zone).toEpochMilliseconds()
        } else {
            local.date.atTime(23, 30).toInstant(zone).toEpochMilliseconds()
        }
    }

    /** 指定日期的默认时间（默认上午 9 点）。 */
    fun defaultDateDueMillis(
        date: LocalDate,
        zone: TimeZone,
        hour: Int = 9,
        minute: Int = 0,
    ): Long = date.atTime(hour, minute).toInstant(zone).toEpochMilliseconds()

    /**
     * 纯函数改期到目标日期：
     * - 有原开始时间：保留原本地时分；原有效结束时间存在时保留精确持续时长（支持跨天时段）；
     * - 无原开始时间（首次排期）：使用目标日期的 [fallbackHour]:[fallbackMinute]，无结束时间。
     */
    fun shiftToDate(
        oldDue: Long?,
        oldEnd: Long?,
        targetDate: LocalDate,
        zone: TimeZone,
        fallbackHour: Int = 9,
        fallbackMinute: Int = 0,
    ): SchedulePair {
        if (oldDue == null) {
            return SchedulePair(
                due = targetDate.atTime(fallbackHour, fallbackMinute).toInstant(zone).toEpochMilliseconds(),
                end = null,
            )
        }
        val oldLocal = Instant.fromEpochMilliseconds(oldDue).toLocalDateTime(zone)
        val newDue = targetDate.atTime(oldLocal.hour, oldLocal.minute).toInstant(zone).toEpochMilliseconds()
        val duration = if (oldEnd != null && oldEnd > oldDue) oldEnd - oldDue else null
        return SchedulePair(due = newDue, end = duration?.let { newDue + it })
    }

    /**
     * 修改开始时间但保留原持续时长（用于项目排期 / 日历拖动等已有精确新开始时间的入口）。
     * 原任务不存在有效结束时间时返回无结束时间。
     */
    fun shiftStartKeepingDuration(
        oldDue: Long?,
        oldEnd: Long?,
        newDue: Long,
    ): SchedulePair {
        val duration = if (oldDue != null && oldEnd != null && oldEnd > oldDue) oldEnd - oldDue else null
        return SchedulePair(due = newDue, end = duration?.let { newDue + it })
    }
}

/** 顶层别名：允许调用方按 `TaskTime.X` 或直接 `X` 两种方式引用。 */
typealias DayAnchors = TaskTime.DayAnchors
typealias SchedulePair = TaskTime.SchedulePair
typealias TaskTimeStatus = TaskTime.TaskTimeStatus
