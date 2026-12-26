@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 旧版 CoreInstrumentation 的月末/DST 断言平移，加上边界补充。 */
class RecurrenceTest {

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, zone: String): Long =
        kotlinx.datetime.LocalDateTime(year, month, day, hour, minute)
            .toInstant(TimeZone.of(zone)).toEpochMilliseconds()

    private fun dayOf(millis: Long, zone: String): Int =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.of(zone)).dayOfMonth

    private fun hourOf(millis: Long, zone: String): Int =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.of(zone)).hour

    @Test fun `月末钳到二月最后一天`() {
        val jan31 = at(2026, 1, 31, 9, 0, "Asia/Shanghai")
        assertEquals(28, dayOf(Recurrence.occurrence(jan31, "Asia/Shanghai", 3, 1, 1), "Asia/Shanghai"))
    }

    @Test fun `锚点两月后复原`() {
        val jan31 = at(2026, 1, 31, 9, 0, "Asia/Shanghai")
        assertEquals(31, dayOf(Recurrence.occurrence(jan31, "Asia/Shanghai", 3, 1, 2), "Asia/Shanghai"))
    }

    @Test fun `闰年二月二十九`() {
        val jan31 = at(2024, 1, 31, 9, 0, "Asia/Shanghai")
        assertEquals(29, dayOf(Recurrence.occurrence(jan31, "Asia/Shanghai", 3, 1, 1), "Asia/Shanghai"))
    }

    @Test fun `夏令时边界保持本地钟点`() {
        // 2026-03-07（纽约春季前进前一天）+ 1 周 = 03-14，钟点应仍是 9 点
        val dst = at(2026, 3, 7, 9, 0, "America/New_York")
        assertEquals(9, hourOf(Recurrence.occurrence(dst, "America/New_York", 1, 1, 1), "America/New_York"))
    }

    @Test fun `周频率按七天走`() {
        val jan1 = at(2026, 1, 1, 8, 0, "Asia/Shanghai")
        val next = Recurrence.occurrence(jan1, "Asia/Shanghai", 2, 2, 1)
        assertEquals(at(2026, 1, 15, 8, 0, "Asia/Shanghai"), next)
    }

    @Test fun `日频率带间隔`() {
        val jan1 = at(2026, 1, 1, 8, 0, "Asia/Shanghai")
        // 1月1日 + 3×3 天 = 1月10日
        assertEquals(at(2026, 1, 10, 8, 0, "Asia/Shanghai"), Recurrence.occurrence(jan1, "Asia/Shanghai", 1, 3, 3))
    }

    @Test fun `索引溢出显式报错`() {
        val jan1 = at(2026, 1, 1, 8, 0, "Asia/Shanghai")
        assertFailsWith<ArithmeticException> {
            Recurrence.occurrence(jan1, "Asia/Shanghai", 1, Int.MAX_VALUE, 4)
        }
    }
}
