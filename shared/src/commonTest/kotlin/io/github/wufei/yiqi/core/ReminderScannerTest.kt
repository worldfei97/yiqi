package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Reminders
import io.github.wufei.yiqi.db.Tasks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 提醒触发口径：贪睡优先、结束时间优先于开始时间、软删/完成/无日期不提醒。 */
class ReminderScannerTest {

    private fun task(due: Long?, end: Long? = null, done: Long = 0, deleted: Long = 0) = Tasks(
        _id = 1, title = "t", done = done, created = 0, due = due, remind = null, note = "",
        priority = 0, private_ = 0, series = null, slot = null, completed = null,
        list_id = null, end = end, deleted = deleted, uuid = null, updated_at = 0,
    )

    private fun reminder(minutes: Long = 0, snooze: Long? = null) = Reminders(
        _id = 9, task = 1, minutes = minutes, snooze = snooze, uuid = null, updated_at = 0,
    )

    private val due = 1_800_000_000_000L

    @Test fun `准时提醒的触发时刻即截止`() {
        assertEquals(due, ReminderScanner.triggerOf(task(due), reminder()))
    }

    @Test fun `提前量从截止时间回退`() {
        assertEquals(due - 300_000, ReminderScanner.triggerOf(task(due), reminder(5)))
    }

    @Test fun `有结束时间按结束算`() {
        // 结束时间 1 小时后，提前 5 分钟 → due + 55 分钟
        assertEquals(due + 3_300_000, ReminderScanner.triggerOf(task(due, end = due + 3_600_000), reminder(5)))
    }

    @Test fun `贪睡覆盖原触发时刻`() {
        assertEquals(due + 600_000, ReminderScanner.triggerOf(task(due), reminder(0, snooze = due + 600_000)))
    }

    @Test fun `已完成或软删或无日期不提醒`() {
        assertNull(ReminderScanner.triggerOf(task(due, done = 1), reminder()))
        assertNull(ReminderScanner.triggerOf(task(due, deleted = 123), reminder()))
        assertNull(ReminderScanner.triggerOf(task(null), reminder()))
    }
}
