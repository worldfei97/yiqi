package io.github.wufei.yiqi.android

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** 时刻格式化：分组标题带日期与星期，行内只带 HH:mm（旧版 TaskAdapter 的口径）。 */
object Ui {

    val zone: TimeZone get() = TimeZone.currentSystemDefault()

    fun local(millis: Long): LocalDateTime = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)

    fun time(millis: Long): String {
        val t = local(millis)
        return "%02d:%02d".format(t.hour, t.minute)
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
