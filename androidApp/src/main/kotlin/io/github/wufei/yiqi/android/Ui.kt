@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.android

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 时刻格式化：分组标题带日期与星期，行内到期标签带相对日期。 */
object Ui {

    val zone: TimeZone get() = TimeZone.currentSystemDefault()

    fun local(millis: Long): LocalDateTime = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)

    fun time(millis: Long): String {
        val t = local(millis)
        return "%02d:%02d".format(t.hour, t.minute)
    }

    /** 行内到期标签：±1 天用 今天/明天/昨天，其余 M月d日 周X，后接 HH:mm。 */
    fun dueTag(millis: Long): String {
        val d = local(millis)
        val today = Instant.fromEpochMilliseconds(System.currentTimeMillis()).toLocalDateTime(zone).date
        val rel = when (d.date) {
            today -> "今天"
            today.plus(DatePeriod(days = 1)) -> "明天"
            today.minus(DatePeriod(days = 1)) -> "昨天"
            else -> "${d.monthNumber}月${d.dayOfMonth}日 周" + "一二三四五六日"[d.dayOfWeek.ordinal]
        }
        return "$rel ${time(millis)}"
    }

    fun weekday(d: LocalDateTime): String = when (d.dayOfWeek.ordinal) {
        0 -> "星期一"
        1 -> "星期二"
        2 -> "星期三"
        3 -> "星期四"
        4 -> "星期五"
        5 -> "星期六"
        else -> "星期日"
    }

    fun dateHead(millis: Long): String {
        val d = local(millis)
        return "${d.monthNumber}月${d.dayOfMonth}日 " + weekday(d)
    }
}
