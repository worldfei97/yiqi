@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.memDb
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime

/** 抽屉固定五条徽标口径：与 group 的 alive 集一致，时间窗用 UTC 对齐日初构造。 */
class TaskGrouperCountsTest {

    private val zone = TimeZone.UTC
    private val todayStart = 1_800_000_000_000L / 86_400_000L * 86_400_000L // 对齐 UTC 日初
    private val now = todayStart + 3_600_000L // 当天 01:00 UTC
    private val day = 86_400_000L

    private fun seed(listId: Long?, due: Long?, done: Long = 0L, priority: Long = 0L): io.github.wufei.yiqi.db.Tasks {
        val db = memDb()
        db.yiqi.tasksQueries.insertOneOff("t", "", priority, 1, now, due, null, listId, null, now)
        if (done != 0L) {
            val id = db.yiqi.tasksQueries.selectAllTasks().executeAsList().last()._id
            db.yiqi.tasksQueries.markCompleted(now, now, id)
        }
        return db.yiqi.tasksQueries.selectAllTasks().executeAsList().last()
    }

    @Test fun `固定五条口径`() {
        val rows = listOf(
            seed(null, todayStart - day), // 逾期 → today/week，也进收集箱
            seed(null, todayStart + 3_600_000L), // 今天 → today/week/收集箱
            seed(null, todayStart + day), // 明天 → week/plan/收集箱
            seed(null, todayStart + 8 * day), // 8 天后 → plan/收集箱
            seed(null, null), // 无日期 → 无日期桶/收集箱
            seed(1L, todayStart + day), // 归清单 → 不进收集箱，进 week/plan
            seed(null, todayStart, done = 1L), // 已完成
        )
        val c = TaskGrouper.counts(rows, zone, now)
        assertEquals(1, c["nodate"]) // 只有无日期那条
        assertEquals(5, c["inbox"])
        assertEquals(2, c["today"]) // 逾期 + 今天
        assertEquals(4, c["week"]) // 逾期/今天/明天/清单那条（8 天后超周窗）
        assertEquals(3, c["plan"]) // 明天/8天后/清单那条
        assertEquals(1, c["done"])
    }

    @Test fun `完成态不进负担徽标`() {
        val rows = listOf(
            seed(null, todayStart - day, done = 1L), // 完成的逾期任务
            seed(2L, todayStart + day, done = 1L),
            seed(null, null, done = 1L), // 完成的无日期任务
        )
        val c = TaskGrouper.counts(rows, zone, now)
        assertEquals(0, c["nodate"])
        assertEquals(0, c["inbox"])
        assertEquals(0, c["today"])
        assertEquals(0, c["week"])
        assertEquals(0, c["plan"])
        assertEquals(3, c["done"])
    }

    @Test fun `无日期桶口径`() {
        val rows = listOf(
            seed(null, null), // 无日期未完成 → 进桶
            seed(3L, null), // 有清单的无日期（桌面遗留）→ 也进桶（按日期口径不按清单）
            seed(null, todayStart), // 有日期 → 不进桶
        )
        val c = TaskGrouper.counts(rows, zone, now)
        assertEquals(2, c["nodate"])
        val g = TaskGrouper.group(rows, "nodate", zone, now)
        assertEquals(listOf("无日期"), g.map { it.first })
        assertEquals(2, g.first().second.size)
    }

    @Test fun `结束时间为 0 的旧数据按截止时间归组而非被丢弃`() {
        // 桌面端内联快速添加曾把「无结束时间」写成 0，导致 deadline=0，任务不出现在任何分组。
        val legacy = seed(null, todayStart + 3_600_000L).copy(end = 0L)
        val g = TaskGrouper.group(listOf(legacy), "today", zone, now)
        assertEquals(listOf("今天"), g.map { it.first })
        assertEquals(1, g.first().second.size)

        val c = TaskGrouper.counts(listOf(legacy), zone, now)
        assertEquals(1, c["today"])
        assertEquals(1, c["week"])
        assertEquals(0, c["plan"])
    }

    @Test fun `计划三象限按高中低分桶并与计划徽标口径一致`() {
        val emptyBuckets = TaskGrouper.planQuadrants(emptyList(), zone, now)
        assertEquals(
            listOf(TaskGrouper.PlanQuadrant.HIGH, TaskGrouper.PlanQuadrant.MEDIUM, TaskGrouper.PlanQuadrant.LOW),
            emptyBuckets.map { it.quadrant },
        )
        assertEquals(listOf(0, 0, 0), emptyBuckets.map { it.tasks.size })

        val highLater = seed(null, todayStart + 5 * day, priority = 3L)
        val highEarlier = seed(null, todayStart + day + 3_600_000L, priority = 3L)
        val midTask = seed(null, todayStart + 2 * day, priority = 2L)
        val lowZero = seed(null, todayStart + 3 * day, priority = 0L)
        val lowLegacyOne = seed(null, todayStart + 4 * day, priority = 1L).copy(end = 0L)
        val excluded = listOf(
            seed(null, todayStart - day, priority = 3L), // 逾期
            seed(null, todayStart + 7_200_000L, priority = 3L), // 今天
            seed(null, null, priority = 2L), // 无日期
            seed(null, todayStart + 2 * day, done = 1L, priority = 3L), // 已完成
            seed(null, todayStart + 2 * day, priority = 3L).copy(deleted = now), // 软删
        )

        val all = listOf(highLater, highEarlier, midTask, lowZero, lowLegacyOne) + excluded
        val buckets = TaskGrouper.planQuadrants(all, zone, now)
        assertEquals(3, buckets.size)
        assertEquals(listOf(highEarlier._id, highLater._id), buckets[0].tasks.map { it._id })
        assertEquals(listOf(midTask._id), buckets[1].tasks.map { it._id })
        assertEquals(listOf(lowZero._id, lowLegacyOne._id), buckets[2].tasks.map { it._id })

        val nonDeleted = all.filter { it.deleted == 0L }
        assertEquals(TaskGrouper.counts(nonDeleted, zone, now)["plan"], buckets.sumOf { it.tasks.size })
    }

    @Test fun `夏令时23小时春跳日按本地自然日分组`() {
        val ny = TimeZone.of("America/New_York")
        fun nyMs(month: Int, day: Int, hour: Int, minute: Int): Long =
            LocalDateTime(2026, month, day, hour, minute).toInstant(ny).toEpochMilliseconds()
        val dstNow = nyMs(3, 8, 12, 0)
        val lateToday = seed(null, nyMs(3, 8, 23, 30))
        val tomorrowEarly = seed(null, nyMs(3, 9, 0, 30))
        val weekEndAfter = seed(null, nyMs(3, 15, 0, 30))
        val rows = listOf(lateToday, tomorrowEarly, weekEndAfter)

        val grouped = TaskGrouper.group(rows, "inbox", ny, dstNow).toMap()
        assertEquals(listOf(lateToday._id), grouped["今天"]?.map { it._id })
        assertEquals(listOf(tomorrowEarly._id), grouped["明天"]?.map { it._id })
        assertEquals(listOf(weekEndAfter._id), grouped["计划"]?.map { it._id })

        val c = TaskGrouper.counts(rows, ny, dstNow)
        assertEquals(1, c["today"])
        assertEquals(2, c["week"])
        assertEquals(2, c["plan"])
    }

    @Test fun `夏令时25小时秋跳日按本地自然日分组`() {
        val ny = TimeZone.of("America/New_York")
        fun nyMs(month: Int, day: Int, hour: Int, minute: Int): Long =
            LocalDateTime(2026, month, day, hour, minute).toInstant(ny).toEpochMilliseconds()
        val dstNow = nyMs(11, 1, 12, 0)
        val lateToday = seed(null, nyMs(11, 1, 23, 30))
        val tomorrowEarly = seed(null, nyMs(11, 2, 0, 30))
        val nearWeekEnd = seed(null, nyMs(11, 7, 23, 30))
        val weekEndAfter = seed(null, nyMs(11, 8, 0, 30))
        val rows = listOf(lateToday, tomorrowEarly, nearWeekEnd, weekEndAfter)

        val grouped = TaskGrouper.group(rows, "inbox", ny, dstNow).toMap()
        assertEquals(listOf(lateToday._id), grouped["今天"]?.map { it._id })
        assertEquals(listOf(tomorrowEarly._id), grouped["明天"]?.map { it._id })
        assertEquals(listOf(nearWeekEnd._id), grouped["未来 7 天"]?.map { it._id })
        assertEquals(listOf(weekEndAfter._id), grouped["计划"]?.map { it._id })

        val c = TaskGrouper.counts(rows, ny, dstNow)
        assertEquals(1, c["today"])
        assertEquals(3, c["week"])
        assertEquals(3, c["plan"])
    }

    @Test fun `结束时间决定分组截止时间`() {
        val yesterdayStart = todayStart - day
        val taskWithEnd = seed(null, yesterdayStart + 18 * 3_600_000L)
            .copy(end = todayStart + 26 * 3_600_000L) // 截止到明天 02:00
        val grouped = TaskGrouper.group(listOf(taskWithEnd), "inbox", zone, now).toMap()
        assertEquals(listOf(taskWithEnd._id), grouped["明天"]?.map { it._id })
        val c = TaskGrouper.counts(listOf(taskWithEnd), zone, now)
        assertEquals(0, c["today"])
        assertEquals(1, c["week"])
        assertEquals(1, c["plan"])
    }
}
