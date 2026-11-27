package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.memDb
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

/** 抽屉固定五条徽标口径：与 group 的 alive 集一致，时间窗用 UTC 对齐日初构造。 */
class TaskGrouperCountsTest {

    private val zone = TimeZone.UTC
    private val todayStart = 1_800_000_000_000L / 86_400_000L * 86_400_000L // 对齐 UTC 日初
    private val now = todayStart + 3_600_000L // 当天 01:00 UTC
    private val day = 86_400_000L

    private fun seed(listId: Long?, due: Long?, done: Long = 0L): io.github.wufei.yiqi.db.Tasks {
        val db = memDb()
        db.yiqi.tasksQueries.insertOneOff("t", "", 0, 1, now, due, null, listId, null, now)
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
}
