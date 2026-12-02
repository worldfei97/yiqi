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

    enum class PlanQuadrant(
        val priorityValue: Long,
        val title: String,
        val shortTitle: String,
        val subtitle: String,
    ) {
        HIGH(3L, "高优先级计划", "高计划", "重要且优先推进"),
        MEDIUM(2L, "中优先级计划", "中计划", "稳步安排与跟进"),
        LOW(0L, "低 / 普通计划", "低计划", "常规与弹性安排"),
    }

    data class PlanQuadrantBucket(
        val quadrant: PlanQuadrant,
        val tasks: List<io.github.wufei.yiqi.db.Tasks>,
    )

    fun quadrantOf(priority: Long): PlanQuadrant = when (priority) {
        3L -> PlanQuadrant.HIGH
        2L -> PlanQuadrant.MEDIUM
        else -> PlanQuadrant.LOW
    }

    /**
     * 「计划」三象限分桶（两端共用）：
     * 口径与 group("plan") / counts()["plan"] 完全一致：未删除、未完成、有日期且截止时间 >= 明天 0 点；
     * 固定返回 [HIGH, MEDIUM, LOW] 三个分桶（空桶保留），桶内按开始时间升序、id 升序排列。
     */
    fun planQuadrants(
        tasks: List<io.github.wufei.yiqi.db.Tasks>,
        zone: TimeZone,
        nowMillis: Long,
    ): List<PlanQuadrantBucket> {
        val (_, tomorrowStart, _) = anchors(zone, nowMillis)
        fun deadline(t: io.github.wufei.yiqi.db.Tasks): Long =
            t.end?.takeIf { it > 0L } ?: t.due ?: 0L
        val alive = tasks.filter {
            it.deleted == 0L && it.done == 0L && it.due != null && deadline(it) >= tomorrowStart
        }.sortedWith(compareBy<io.github.wufei.yiqi.db.Tasks> { it.due ?: Long.MAX_VALUE }.thenBy { it._id })
        val byQuadrant = alive.groupBy { quadrantOf(it.priority) }
        return listOf(PlanQuadrant.HIGH, PlanQuadrant.MEDIUM, PlanQuadrant.LOW).map { q ->
            PlanQuadrantBucket(q, byQuadrant[q].orEmpty())
        }
    }

    /** 三个时间锚点（UTC 日初口径）：今天 0 点 / 明天 0 点 / 7 天后 0 点。 */
    private fun anchors(zone: TimeZone, nowMillis: Long): Triple<Long, Long, Long> {
        val todayStart = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
            .atStartOfDayIn(zone).toEpochMilliseconds()
        val tomorrowStart = todayStart + 86400000L
        val weekEnd = todayStart + 7 * 86400000L
        return Triple(todayStart, tomorrowStart, weekEnd)
    }

    fun group(
        tasks: List<io.github.wufei.yiqi.db.Tasks>,
        listKey: String,
        zone: TimeZone,
        nowMillis: Long,
    ): List<Pair<String, List<io.github.wufei.yiqi.db.Tasks>>> {
        val (todayStart, tomorrowStart, weekEnd) = anchors(zone, nowMillis)
        val dayAfter = tomorrowStart + 86400000L

        /** 旧数据（含桌面端内联快速添加）可能把「无结束时间」写成 0，统一按没有 end 处理。 */
        fun deadline(t: io.github.wufei.yiqi.db.Tasks): Long =
            t.end?.takeIf { it > 0L } ?: t.due ?: 0L

        val alive = when (listKey) {
            // 无日期桶：未完成且没定日子（Android 待办域的五条固定视图之一）
            "nodate" -> tasks.filter { it.done == 0L && it.due == null }
            // inbox/list: 为桌面端遗留口径（Android 已改为想法域 + 无日期桶）
            "inbox" -> tasks.filter { it.list_id == null }
            "today" -> tasks.filter { it.done == 0L && it.due != null && deadline(it) < tomorrowStart }
            "week" -> tasks.filter { it.done == 0L && it.due != null && deadline(it) < weekEnd }
            "plan" -> tasks.filter { it.done == 0L && it.due != null && deadline(it) >= tomorrowStart }
            "done" -> tasks.filter { it.done != 0L }
            else -> {
                val id = listKey.removePrefix("list:").toLongOrNull()
                tasks.filter { it.list_id == id }
            }
        }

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

    /**
     * 抽屉固定视图的数量徽标（两端共用）。调用方先滤掉软删。
     * 口径与 group 的 alive 集一致：今天/最近7天/计划只数未完成（负担指示），
     * 无日期数未定日子的未完成，inbox 为桌面遗留口径，已完成数完成态。
     */
    fun counts(
        tasks: List<io.github.wufei.yiqi.db.Tasks>,
        zone: TimeZone,
        nowMillis: Long,
    ): Map<String, Int> {
        val (_, tomorrowStart, weekEnd) = anchors(zone, nowMillis)
        fun deadline(t: io.github.wufei.yiqi.db.Tasks): Long =
            t.end?.takeIf { it > 0L } ?: t.due ?: 0L
        return linkedMapOf(
            "nodate" to tasks.count { it.done == 0L && it.due == null },
            "inbox" to tasks.count { it.list_id == null && it.done == 0L },
            "today" to tasks.count { it.done == 0L && it.due != null && deadline(it) < tomorrowStart },
            "week" to tasks.count { it.done == 0L && it.due != null && deadline(it) < weekEnd },
            "plan" to tasks.count { it.done == 0L && it.due != null && deadline(it) >= tomorrowStart },
            "done" to tasks.count { it.done != 0L },
        )
    }
}
