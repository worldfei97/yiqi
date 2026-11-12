package io.github.wufei.yiqi.core

import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)

/**
 * 待办分组口径（两端共用）：逾期（COALESCE(end,due) 的自然日早于今天）→ 今天 → 明天
 * → 未来 7 天 → 计划 → 无日期 → 已完成。组内排序：未完成优先 → 优先级降序 → 时间升序。
 */
object TaskGrouper {

    fun group(
        tasks: List<io.github.wufei.yiqi.db.Tasks>,
        listKey: String,
        zone: TimeZone,
        nowMillis: Long,
    ): List<Pair<String, List<io.github.wufei.yiqi.db.Tasks>>> {
        val todayStart = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
            .atStartOfDayIn(zone).toEpochMilliseconds()
        val tomorrowStart = todayStart + 86400000L
        val dayAfter = tomorrowStart + 86400000L
        val weekEnd = todayStart + 7 * 86400000L

        val alive = when (listKey) {
            "inbox" -> tasks.filter { it.list_id == null }
            "today" -> tasks.filter { it.done == 0L && it.due != null && (it.end ?: it.due!!) < tomorrowStart }
            "week" -> tasks.filter { it.done == 0L && it.due != null && (it.end ?: it.due!!) < weekEnd }
            "plan" -> tasks.filter { it.done == 0L && it.due != null && (it.end ?: it.due!!) >= tomorrowStart }
            "done" -> tasks.filter { it.done != 0L }
            else -> {
                val id = listKey.removePrefix("list:").toLongOrNull()
                tasks.filter { it.list_id == id }
            }
        }

        fun deadline(t: io.github.wufei.yiqi.db.Tasks): Long = t.end ?: t.due ?: 0L
        val notDone = alive.filter { it.done == 0L }.sortedWith(
            compareByDescending<io.github.wufei.yiqi.db.Tasks> { it.priority }.thenBy { it.due ?: Long.MAX_VALUE }
        )
        val done = alive.filter { it.done != 0L }.sortedByDescending { it.completed ?: 0L }

        val g = linkedMapOf(
            "逾期" to notDone.filter { it.due != null && deadline(it) > 0 && deadline(it) < todayStart },
            "今天" to notDone.filter { it.due != null && deadline(it) in todayStart until tomorrowStart },
            "明天" to notDone.filter { it.due != null && deadline(it) in tomorrowStart until dayAfter },
            "未来 7 天" to notDone.filter { it.due != null && deadline(it) in dayAfter until weekEnd },
            "计划" to notDone.filter { it.due != null && deadline(it) >= weekEnd },
            "无日期" to notDone.filter { it.due == null },
            "已完成" to done,
        )
        return g.filter { it.value.isNotEmpty() }.map { it.key to it.value }
    }
}
