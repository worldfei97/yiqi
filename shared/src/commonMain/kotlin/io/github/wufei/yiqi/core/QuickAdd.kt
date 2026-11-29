@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 中文一行输入，产出任务的日期与优先级。旧版 `QuickAdd.java` 的 Kotlin 平移，语义逐条对齐。 */
object QuickAdd {

    class Result {
        var title = ""
        var due = 0L      // 0 表示输入没带日期或时间
        var end = 0L      // 只与 due 一起出现
        var priority = 0
        var summary = ""
    }

    private class Token {
        var start = -1
        var end = -1
        var hour = -1
        var minute = -1
        var endHour = -1
        var endMinute = -1
        var day: LocalDate? = null
    }

    private val PRIORITY = Regex("!([1-3高中低])")
    private val TIME_COLON = Regex("(凌晨|清晨|早上|上午|中午|下午|傍晚|晚上)?\\s*(?<!\\d)([01]?[0-9]|2[0-3])[:：]([0-5][0-9])")
    private val TIME_RANGE = Regex("(凌晨|清晨|早上|上午|中午|下午|傍晚|晚上)?\\s*(?<!\\d)([01]?[0-9]|2[0-3])[:：]([0-5][0-9])\\s*[-~～—]+\\s*(?:凌晨|清晨|早上|上午|中午|下午|傍晚|晚上)?\\s*(?<!\\d)([01]?[0-9]|2[0-3])(?:[:：]([0-5][0-9]))?")
    private val TIME_CN = Regex("(凌晨|清晨|早上|上午|中午|下午|傍晚|晚上)?\\s*(?<!\\d)([01]?[0-9]|2[0-3])\\s*[点时](半|[0-5]?[0-9]分?)?")
    private val NOON = Regex("(?<![0-9])中午(?![0-9点时])")
    private val RELATIVE = Regex("(大后天|后天|明天|今天|今日)")
    private val WEEKDAY = Regex("(下下周|下周|本周|这周|周|星期|礼拜)([一二三四五六日天])")
    private val NUMERIC_DATE = Regex("(\\d{4})[年\\-/](\\d{1,2})[月\\-/](\\d{1,2})[日号]?|(\\d{1,2})月(\\d{1,2})[日号]|(?<!\\d)(\\d{1,2})/(\\d{1,2})(?!\\d)")
    private val SPACES = Regex("[\\s,，、]+")

    fun parse(raw: String?, nowMillis: Long): Result = parse(raw, nowMillis, TimeZone.currentSystemDefault())

    fun parse(raw: String?, nowMillis: Long, zone: TimeZone): Result {
        val out = Result()
        val now = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
        var text = readPriority((raw ?: "").trim(), out)
        val time = readTime(text)
        val date = readDate(text, now.date)
        val found = ArrayList<Token>()
        if (time.start >= 0) found.add(time)
        if (date.start >= 0) found.add(date)
        text = cut(text, found)
        if (date.day != null || time.hour >= 0) {
            val target = date.day ?: now.date
            out.due = target
                .atTime(if (time.hour < 0) 9 else time.hour, if (time.minute < 0) 0 else time.minute)
                .toInstant(zone).toEpochMilliseconds()
            if (time.endHour >= 0) {
                val finish = target.atTime(time.endHour, time.endMinute).toInstant(zone).toEpochMilliseconds()
                if (finish > out.due) out.end = finish
            }
        }
        out.title = text.replace(SPACES, " ").trim()
        out.summary = summary(out, zone)
        return out
    }

    /** 摘掉已识别的片段，剩下的就是标题。 */
    private fun cut(text: String, tokens: List<Token>): String {
        val rest = StringBuilder(text)
        var last = text.length
        for (token in tokens.sortedByDescending { it.start }) {
            if (token.end > last || token.start < 0) continue
            rest.replace(token.start, token.end, " ")
            last = token.start
        }
        return rest.toString()
    }

    private fun readPriority(text: String, out: Result): String {
        val matcher = PRIORITY.find(text) ?: return text
        val token = matcher.groupValues[1]
        // !1 和 !低 仍可解析，但退役的低档现在等于无。
        out.priority = if ("1低".contains(token)) 0 else if ("2中".contains(token)) 2 else 3
        return PRIORITY.replaceFirst(text, " ")
    }

    private fun readTime(text: String): Token {
        val token = Token()
        TIME_RANGE.find(text)?.let { range ->
            val part = range.groupValues[1].ifEmpty { null }
            token.start = range.range.first
            token.end = range.range.last + 1
            token.hour = shift(range.groupValues[2].toInt(), part)
            token.minute = range.groupValues[3].toInt()
            token.endHour = shift(range.groupValues[4].toInt(), part)
            token.endMinute = if (range.groupValues[5].isEmpty()) 0 else range.groupValues[5].toInt()
            return token
        }
        val colon = TIME_COLON.find(text)
        val spoken = TIME_CN.find(text)
        if (colon != null && (spoken == null || colon.range.first <= spoken.range.first)) {
            token.start = colon.range.first
            token.end = colon.range.last + 1
            token.hour = shift(colon.groupValues[2].toInt(), colon.groupValues[1].ifEmpty { null })
            token.minute = colon.groupValues[3].toInt()
            return token
        }
        if (spoken != null) {
            token.start = spoken.range.first
            token.end = spoken.range.last + 1
            token.hour = shift(spoken.groupValues[2].toInt(), spoken.groupValues[1].ifEmpty { null })
            val tail = spoken.groupValues[3]
            token.minute = when {
                tail == "半" -> 30
                tail.isEmpty() -> 0
                else -> tail.replace("分", "").toInt()
            }
            return token
        }
        NOON.find(text)?.let { noon ->
            token.start = noon.range.first
            token.end = noon.range.last + 1
            token.hour = 12
            token.minute = 0
        }
        return token
    }

    private fun shift(hour: Int, part: String?): Int {
        if (part == null) return hour
        if ((part == "下午" || part == "傍晚" || part == "晚上") && hour < 12) return hour + 12
        if (part == "中午" && hour < 4) return if (hour == 0) 12 else hour + 12
        if ((part == "早上" || part == "上午" || part == "凌晨" || part == "清晨") && hour == 12) return 0
        return hour
    }

    private fun readDate(text: String, today: LocalDate): Token {
        val token = Token()
        RELATIVE.find(text)?.let { relative ->
            token.start = relative.range.first
            token.end = relative.range.last + 1
            token.day = today.plus(DatePeriod(days = when (relative.groupValues[1]) {
                "大后天" -> 3
                "后天" -> 2
                else -> if (relative.groupValues[1].startsWith("明")) 1 else 0
            }))
            return token
        }
        WEEKDAY.find(text)?.let { weekday ->
            token.start = weekday.range.first
            token.end = weekday.range.last + 1
            val symbol = weekday.groupValues[2]
            val iso = if (symbol == "日" || symbol == "天") 7 else "一二三四五六".indexOf(symbol) + 1
            token.day = weekdayOnOrAfter(today, iso, when (weekday.groupValues[1]) {
                "下下周" -> 2
                "下周" -> 1
                else -> 0
            })
            return token
        }
        NUMERIC_DATE.find(text)?.let { numeric ->
            try {
                val base = if (numeric.groupValues[1].isNotEmpty()) {
                    LocalDate(numeric.groupValues[1].toInt(), numeric.groupValues[2].toInt(), numeric.groupValues[3].toInt())
                } else if (numeric.groupValues[4].isNotEmpty()) {
                    LocalDate(today.year, numeric.groupValues[4].toInt(), numeric.groupValues[5].toInt())
                } else {
                    LocalDate(today.year, numeric.groupValues[6].toInt(), numeric.groupValues[7].toInt())
                }
                val candidate = if (numeric.groupValues[1].isEmpty() && base < today) base.plus(DatePeriod(years = 1)) else base
                token.start = numeric.range.first
                token.end = numeric.range.last + 1
                token.day = candidate
            } catch (_: RuntimeException) {
                // 不存在的日期（如 2月30日）整体放弃，原文留在标题里。
                return token
            }
        }
        return token
    }

    /** 周一为一周之首，与日历屏保持同一约定。 */
    private fun weekdayOnOrAfter(today: LocalDate, iso: Int, weeksAhead: Int): LocalDate {
        // kotlinx 的 DayOfWeek 以 MONDAY 起头，恰好就是 ISO 次序
        val current = today.dayOfWeek.ordinal + 1
        if (weeksAhead == 0) return today.plus((iso - current + 7) % 7, DateTimeUnit.DAY)
        return today.minus(current - 1, DateTimeUnit.DAY)
            .plus(weeksAhead, DateTimeUnit.WEEK)
            .plus(iso - 1, DateTimeUnit.DAY)
    }

    private fun summary(out: Result, zone: TimeZone): String {
        val parts = ArrayList<String>()
        if (out.due > 0L) {
            val start = Instant.fromEpochMilliseconds(out.due).toLocalDateTime(zone)
            // 0.8 里 month 属性返回 Month 枚举，格式化要 Int 故用旧名 monthNumber（有弃用警告但语义正确）
            val head = "${start.monthNumber}月${start.dayOfMonth}日 ${"%02d".format(start.hour)}:${"%02d".format(start.minute)}"
            parts.add(if (out.end > 0L) {
                val finish = Instant.fromEpochMilliseconds(out.end).toLocalDateTime(zone)
                "$head – ${"%02d".format(finish.hour)}:${"%02d".format(finish.minute)}"
            } else head)
        }
        if (out.priority > 0) parts.add(arrayOf("", "低优先级", "中优先级", "高优先级")[out.priority])
        return parts.joinToString("   ·   ")
    }
}
