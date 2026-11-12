@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 日历实例的生成与完成状态无关（旧版 Recurrence.java 的 Kotlin 平移）。 */
object Recurrence {

    /**
     * 算第 index 个实例的绝对时刻。月末钳到当月最后一天：
     * 1月31日 → 2月28/29日 → 3月31日回到锚点（旧版验收的两条断言）。
     * 时区换算在本地时意义上进行，跨夏令时边界保持本地钟点。
     */
    fun occurrence(start: Long, zone: String, frequency: Int, interval: Int, index: Long): Long {
        val tz = TimeZone.of(zone)
        val anchor = Instant.fromEpochMilliseconds(start).toLocalDateTime(tz)
        val amount = interval.toLong() * index
        val step = if (amount in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) amount.toInt()
        else throw ArithmeticException("recurrence index overflow: $amount")
        val date = when (frequency) {
            1 -> anchor.date.plus(DatePeriod(days = step))
            2 -> anchor.date.plus(DatePeriod(days = step * 7))
            // 旧版的三元 else 分支即按月；未知 frequency 也走这里
            else -> plusMonths(anchor.date, step)
        }
        return date.atTime(anchor.time).toInstant(tz).toEpochMilliseconds()
    }

    /** 1月31日 + 1月 = 2月28日，+2月 = 3月31日：钳到当月最后一天，且钳制不累积（java.time 语义）。 */
    private fun plusMonths(base: LocalDate, months: Int): LocalDate {
        val total = base.year.toLong() * 12 + (base.monthNumber - 1) + months
        val year = floorDiv(total, 12).toInt()
        val month = mod(total, 12).toInt() + 1
        val day = base.dayOfMonth.coerceAtMost(daysInMonth(year, month))
        return LocalDate(year, month, day)
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        return if (a % b != 0L && (a < 0L) != (b < 0L)) q - 1 else q
    }

    private fun mod(a: Long, b: Long): Long = a - floorDiv(a, b) * b

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        else -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
    }

    /**
     * 把每条规则补足到视野期（now+32 天）内的实例。
     * INSERT OR IGNORE + (series, slot) 唯一索引保证：补跑不重复、软删/物理删的实例不复活；
     * 只有真正新插入的实例才带提醒偏移。闹钟重排是平台层的事，这里只管库。
     */
    fun expand(db: Db, nowMillis: Long) {
        val horizon = nowMillis + 32L * 86400000
        val yiqi = db.yiqi
        yiqi.transaction {
            yiqi.seriesQueries.selectAllSeries().executeAsList().forEach { s ->
                val until = s.until_time ?: Long.MAX_VALUE
                val offsets = Reminds.parse(s.minutes)
                var index = s.cursor
                var generated = 0
                while (generated < 1000) {
                    val due = occurrence(s.start, s.zone, s.frequency.toInt(), s.interval.toInt(), index)
                    if (due > until || due > maxOf(horizon, s.start)) break
                    val inserted = yiqi.tasksQueries.insertInstance(
                        s.title, s.note, s.priority, s.list_id, nowMillis, s._id, index, due,
                    ).value > 0
                    if (inserted) {
                        val taskId = yiqi.tasksQueries.selectInstanceId(s._id, index).executeAsOne()
                        offsets.forEach { yiqi.remindersQueries.insertForTask(taskId, it.toLong()) }
                    }
                    index++
                    generated++
                }
                yiqi.seriesQueries.updateCursor(index, s._id)
            }
        }
    }
}
