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

    /** 编码重复系列的子任务模板（每行一条，转义反斜杠与换行，跨平台无额外依赖）。 */
    fun encodeSubTemplates(titles: List<String>): String = titles
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n") { it.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n") }

    /** 解码重复系列的子任务模板列表。 */
    fun decodeSubTemplates(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.split('\n').mapNotNull { line ->
            if (line.isEmpty()) return@mapNotNull null
            val sb = StringBuilder(line.length)
            var i = 0
            while (i < line.length) {
                if (line[i] == '\\' && i + 1 < line.length) {
                    when (line[i + 1]) {
                        'n' -> sb.append('\n')
                        '\\' -> sb.append('\\')
                        else -> sb.append(line[i + 1])
                    }
                    i += 2
                } else {
                    sb.append(line[i++])
                }
            }
            sb.toString().trim().takeIf { it.isNotEmpty() }
        }
    }

    /**
     * 创建重复待办系列并立即展开实例，支持携带子任务模板（首条实例同步当前勾选状态，其余及未来展开实例均为未完成模板）。
     * 返回新创建的 series._id。
     */
    fun createSeriesWithSubs(
        db: Db,
        title: String,
        note: String,
        priority: Long,
        start: Long,
        frequency: Int,
        zone: String,
        listId: Long?,
        reminders: List<Int>,
        subs: List<Pair<String, Boolean>>,
        nowMillis: Long,
        interval: Int = 1,
        untilTime: Long? = null,
    ): Long {
        val cleanSubs = subs.mapNotNull { (t, done) -> t.trim().takeIf { it.isNotEmpty() }?.to(done) }
        val encodedSubs = encodeSubTemplates(cleanSubs.map { it.first })
        val effectiveReminders = if (reminders.isEmpty()) listOf(0) else reminders
        var seriesId = -1L
        db.yiqi.transaction {
            db.yiqi.seriesQueries.insertSeries(
                title, note, priority, 0, start, frequency.toLong(), interval.toLong(),
                untilTime, zone, 0, 0, listId, Reminds.join(effectiveReminders),
            )
            seriesId = db.yiqi.tasksQueries.lastInsertRowId().executeAsOne()
            if (encodedSubs.isNotEmpty()) {
                db.yiqi.seriesQueries.setSeriesSubs(encodedSubs, nowMillis, seriesId)
            }
        }
        expand(db, nowMillis)
        // 若首条实例（slot 0）存在且用户预设了已完成子任务，同步首条实例的勾选状态
        if (cleanSubs.any { it.second }) {
            val firstTaskId = db.yiqi.tasksQueries.selectInstanceId(seriesId, 0L).executeAsOneOrNull()
            if (firstTaskId != null) {
                db.yiqi.transaction {
                    db.yiqi.subsQueries.deleteForTask(firstTaskId)
                    cleanSubs.forEachIndexed { idx, (subTitle, done) ->
                        db.yiqi.subsQueries.insertSub(firstTaskId, subTitle, if (done) 1L else 0L, idx.toLong())
                    }
                }
            }
        }
        return seriesId
    }

    /** 将已有一次性待办转为重复待办（软删原一次性待办，创建携带其子任务的重复系列并展开）。 */
    fun convertOneOffToSeries(
        db: Db,
        existingTaskId: Long,
        title: String,
        note: String,
        priority: Long,
        start: Long,
        frequency: Int,
        zone: String,
        listId: Long?,
        reminders: List<Int>,
        subs: List<Pair<String, Boolean>>,
        nowMillis: Long,
    ): Long {
        db.yiqi.tasksQueries.softDeleteTask(nowMillis, nowMillis, existingTaskId)
        return createSeriesWithSubs(
            db = db,
            title = title,
            note = note,
            priority = priority,
            start = start,
            frequency = frequency,
            zone = zone,
            listId = listId,
            reminders = reminders,
            subs = subs,
            nowMillis = nowMillis,
        )
    }

    /**
     * 把每条规则补足到视野期（now+32 天）内的实例。
     * INSERT OR IGNORE + (series, slot) 唯一索引保证：补跑不重复、软删/物理删的实例不复活；
     * 只有真正新插入的实例才带提醒偏移与子任务模板。闹钟重排是平台层的事，这里只管库。
     */
    fun expand(db: Db, nowMillis: Long) {
        val horizon = nowMillis + 32L * 86400000
        val yiqi = db.yiqi
        yiqi.transaction {
            yiqi.seriesQueries.selectAllSeries().executeAsList().forEach { s ->
                if (s.deleted != 0L) return@forEach
                val until = s.until_time ?: Long.MAX_VALUE
                val offsets = Reminds.parse(s.minutes)
                val subTemplates = decodeSubTemplates(s.subs_json)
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
                        subTemplates.forEachIndexed { subIdx, subTitle ->
                            yiqi.subsQueries.insertSub(taskId, subTitle, 0L, subIdx.toLong())
                        }
                    }
                    index++
                    generated++
                }
                yiqi.seriesQueries.updateCursor(index, s._id)
            }
        }
    }
}
