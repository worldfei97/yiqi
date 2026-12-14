@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.memDb
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 统一改期事务业务层验收：保留时分/时长/提醒偏移/UUID 与其它字段，清除 snooze，批量原子性。 */
class TaskRescheduleTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val newYork = TimeZone.of("America/New_York")
    private val now = ms(LocalDate(2026, 12, 14), 10, 0, zone)

    private fun ms(date: LocalDate, hour: Int, minute: Int, zone: TimeZone = this.zone): Long =
        LocalDateTime(date.year, date.monthNumber, date.dayOfMonth, hour, minute)
            .toInstant(zone).toEpochMilliseconds()

    private fun local(millis: Long, zone: TimeZone = this.zone) =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)

    private fun insertTask(
        db: Db,
        title: String,
        due: Long?,
        end: Long? = null,
        uuid: String = "task-$title",
        listId: Long? = null,
        priority: Long = 0L,
        createdAt: Long = now,
        projectId: Long? = null,
        note: String = "note-$title",
    ): Long {
        db.yiqi.tasksQueries.insertOneOff(
            title, note, priority, 0L, createdAt, due, end, listId, uuid, createdAt,
        )
        val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
        if (projectId != null) {
            db.yiqi.tasksQueries.setTaskProject(projectId, createdAt, id)
        }
        return id
    }

    private fun insertReminder(
        db: Db,
        taskId: Long,
        minutes: Long,
        uuid: String,
        snooze: Long? = null,
        deleted: Long = 0L,
        updatedAt: Long = now,
    ) {
        db.yiqi.remindersQueries.insertReminderFull(
            task = taskId,
            minutes = minutes,
            snooze = snooze,
            deleted = deleted,
            uuid = uuid,
            updated_at = updatedAt,
        )
    }

    private fun selectTask(db: Db, id: Long) =
        db.yiqi.tasksQueries.selectTaskById(id).executeAsOne()

    private fun activeReminders(db: Db, taskId: Long) =
        db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()

    @Test fun `14点至15点半提前15分钟提醒移到明天保留时段与提醒UUID且不改其它字段`() {
        val db = memDb()
        try {
            val projectId = ProjectActions.createProject(db, "项目A", color = 1L, nowMillis = now)!!
            val due = ms(LocalDate(2026, 12, 14), 14, 0)
            val end = ms(LocalDate(2026, 12, 14), 15, 30)
            val taskId = insertTask(
                db = db,
                title = "现场测量",
                due = due,
                end = end,
                uuid = "task-measure",
                listId = 7L,
                priority = 3L,
                createdAt = now - 100_000L,
                projectId = projectId,
                note = "备注",
            )
            ProjectActions.addSubtask(db, taskId, "带卷尺", nowMillis = now - 50_000L)
            insertReminder(db, taskId, minutes = 15, uuid = "rem-15")

            val before = selectTask(db, taskId)
            val beforeSubs = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
            val beforeReminders = activeReminders(db, taskId)
            val rescheduleAt = now + 5_000L

            val pair = TaskReschedule.rescheduleTaskToDate(
                db, taskId, LocalDate(2026, 12, 15), zone, rescheduleAt,
            )!!
            val newDue = ms(LocalDate(2026, 12, 15), 14, 0)
            val newEnd = ms(LocalDate(2026, 12, 15), 15, 30)
            assertEquals(newDue, pair.due)
            assertEquals(newEnd, pair.end)

            val after = selectTask(db, taskId)
            assertEquals(newDue, after.due)
            assertEquals(newEnd, after.end)
            assertEquals(rescheduleAt, after.updated_at)
            // 其它字段一律原样保留
            assertEquals(before.copy(due = newDue, end = newEnd, updated_at = rescheduleAt), after)
            assertEquals(projectId, after.project_id)
            assertEquals(3L, after.priority)
            assertEquals(before.uuid, after.uuid)
            assertEquals(before.created, after.created)
            assertEquals(before.list_id, after.list_id)
            assertEquals(before.done, after.done)
            assertEquals(beforeSubs, db.yiqi.subsQueries.selectForTask(taskId).executeAsList())

            // 提醒偏移与 UUID 不变，未 snooze 的提醒不被重建或新增
            val afterReminders = activeReminders(db, taskId)
            assertEquals(1, afterReminders.size)
            assertEquals(beforeReminders, afterReminders)
            assertEquals(listOf(15L), db.yiqi.remindersQueries.selectMinutesForTask(taskId).executeAsList())
            assertEquals("rem-15", afterReminders.single().uuid)
            assertEquals(1, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `已关闭提醒的任务改期后仍保持关闭不补默认提醒`() {
        val db = memDb()
        try {
            val due = ms(LocalDate(2026, 12, 14), 14, 0)
            val end = ms(LocalDate(2026, 12, 14), 15, 30)
            val taskId = insertTask(db, "closed", due, end)
            // 模拟用户关闭提醒后的软删墓碑
            insertReminder(db, taskId, minutes = 30, uuid = "rem-closed", deleted = now, updatedAt = now)
            assertEquals(0, activeReminders(db, taskId).size)
            val totalBefore = db.yiqi.remindersQueries.selectAllReminders().executeAsList().size

            val pair = TaskReschedule.rescheduleTaskToDate(
                db, taskId, LocalDate(2026, 12, 15), zone, now + 1_000L,
            )!!
            assertEquals(ms(LocalDate(2026, 12, 15), 14, 0), pair.due)
            assertEquals(ms(LocalDate(2026, 12, 15), 15, 30), pair.end)
            assertTrue(activeReminders(db, taskId).isEmpty(), "已关闭提醒的任务改期后不得重新启用")
            assertEquals(totalBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `带旧snooze的任务改期后清除snooze并保留minutes与UUID`() {
        val db = memDb()
        try {
            val due = ms(LocalDate(2026, 12, 14), 14, 0)
            val end = ms(LocalDate(2026, 12, 14), 15, 30)
            val taskId = insertTask(db, "snooze", due, end)
            val oldSnooze = due + 10 * 60_000L
            insertReminder(
                db, taskId, minutes = 15, uuid = "rem-snooze", snooze = oldSnooze, updatedAt = now - 1_000L,
            )
            insertReminder(db, taskId, minutes = 30, uuid = "rem-plain", snooze = null, updatedAt = now - 2_000L)
            // 已软删提醒上的 snooze 不应受影响
            insertReminder(
                db, taskId, minutes = 60, uuid = "rem-deleted", snooze = oldSnooze, deleted = now, updatedAt = now,
            )
            val rescheduleAt = now + 3_000L

            TaskReschedule.rescheduleTaskToDate(
                db, taskId, LocalDate(2026, 12, 15), zone, rescheduleAt,
            )

            val active = activeReminders(db, taskId)
            assertEquals(listOf(15L, 30L), active.map { it.minutes })
            assertEquals(listOf("rem-snooze", "rem-plain"), active.map { it.uuid })
            assertTrue(active.all { it.snooze == null })
            assertEquals(rescheduleAt, active.first { it.minutes == 15L }.updated_at)

            val deleted = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
                .single { it.uuid == "rem-deleted" }
            assertEquals(oldSnooze, deleted.snooze)
            assertEquals(3, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `跨天任务22点到次日2点移到明天仍保持4小时跨天时段`() {
        val db = memDb()
        try {
            val due = ms(LocalDate(2026, 12, 14), 22, 0)
            val end = ms(LocalDate(2026, 12, 15), 2, 0)
            val taskId = insertTask(db, "night", due, end)
            val pair = TaskReschedule.rescheduleTaskToDate(
                db, taskId, LocalDate(2026, 12, 15), zone, now + 1_000L,
            )!!
            val expectedDue = ms(LocalDate(2026, 12, 15), 22, 0)
            val expectedEnd = ms(LocalDate(2026, 12, 16), 2, 0)
            assertEquals(expectedDue, pair.due)
            assertEquals(expectedEnd, pair.end)
            assertEquals(4 * 3_600_000L, pair.end!! - pair.due)
            val task = selectTask(db, taskId)
            assertEquals(expectedDue, task.due)
            assertEquals(expectedEnd, task.end)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `无结束时间与旧end为0的任务移到明天仍无结束时间`() {
        val db = memDb()
        try {
            val due = ms(LocalDate(2026, 12, 14), 14, 0)
            val noEndId = insertTask(db, "noend", due, null)
            val legacyId = insertTask(db, "legacy", due, 0L)

            val noEndPair = TaskReschedule.rescheduleTaskToDate(
                db, noEndId, LocalDate(2026, 12, 15), zone, now + 1_000L,
            )!!
            val legacyPair = TaskReschedule.rescheduleTaskToDate(
                db, legacyId, LocalDate(2026, 12, 15), zone, now + 2_000L,
            )!!
            val expectedDue = ms(LocalDate(2026, 12, 15), 14, 0)
            assertEquals(expectedDue, noEndPair.due)
            assertNull(noEndPair.end)
            assertEquals(expectedDue, legacyPair.due)
            assertNull(legacyPair.end)
            assertNull(selectTask(db, noEndId).end)
            assertNull(selectTask(db, legacyId).end)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `无日期待办首次改期使用fallback时间且不新增提醒`() {
        val db = memDb()
        try {
            val taskId = insertTask(db, "unscheduled", due = null, end = null)
            val pair = TaskReschedule.rescheduleTaskToDate(
                db, taskId, LocalDate(2026, 12, 15), zone, now + 1_000L,
            )!!
            assertEquals(ms(LocalDate(2026, 12, 15), 9, 0), pair.due)
            assertNull(pair.end)
            assertTrue(activeReminders(db, taskId).isEmpty())
            assertEquals(0, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)

            val customTaskId = insertTask(db, "unscheduled-custom", due = null, end = null)
            val custom = TaskReschedule.rescheduleTaskToDate(
                db, customTaskId, LocalDate(2026, 12, 16), zone, now + 2_000L,
                fallbackHour = 10, fallbackMinute = 15,
            )!!
            assertEquals(ms(LocalDate(2026, 12, 16), 10, 15), custom.due)
            assertNull(custom.end)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `时区与夏令时日改期保留本地时分与精确时长`() {
        val db = memDb()
        try {
            val oldDue = ms(LocalDate(2026, 3, 7), 14, 0, newYork)
            val oldEnd = ms(LocalDate(2026, 3, 7), 15, 30, newYork)
            val taskId = insertTask(db, "dst", oldDue, oldEnd)
            val pair = TaskReschedule.rescheduleTaskToDate(
                db, taskId, LocalDate(2026, 3, 8), newYork, now + 1_000L,
            )!!
            val dueLocal = local(pair.due, newYork)
            val endLocal = local(pair.end!!, newYork)
            assertEquals(LocalDate(2026, 3, 8), dueLocal.date)
            assertEquals(14, dueLocal.hour)
            assertEquals(0, dueLocal.minute)
            assertEquals(15, endLocal.hour)
            assertEquals(30, endLocal.minute)
            assertEquals(90 * 60_000L, pair.end!! - pair.due)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `批量改期单事务成功并跳过不存在与已软删任务`() {
        val db = memDb()
        try {
            val oldDue = ms(LocalDate(2026, 12, 14), 14, 0)
            val oldEnd = ms(LocalDate(2026, 12, 14), 15, 30)
            val t1 = insertTask(db, "b1", oldDue, oldEnd)
            insertReminder(db, t1, minutes = 15, uuid = "b1-rem", snooze = oldDue - 60_000L)
            val t2 = insertTask(db, "b2", ms(LocalDate(2026, 12, 14), 22, 0), ms(LocalDate(2026, 12, 15), 2, 0))
            insertReminder(db, t2, minutes = 30, uuid = "b2-rem", deleted = now, updatedAt = now)
            val deletedId = insertTask(db, "b3", oldDue, oldEnd)
            db.yiqi.tasksQueries.softDeleteTask(now, now, deletedId)
            val deletedBefore = selectTask(db, deletedId)
            val rescheduleAt = now + 9_000L

            val count = TaskReschedule.rescheduleTasksToDate(
                db,
                taskIds = listOf(t1, 999_999L, t2, deletedId),
                targetDate = LocalDate(2026, 12, 15),
                zone = zone,
                nowMillis = rescheduleAt,
            )
            assertEquals(2, count)

            val after1 = selectTask(db, t1)
            assertEquals(ms(LocalDate(2026, 12, 15), 14, 0), after1.due)
            assertEquals(ms(LocalDate(2026, 12, 15), 15, 30), after1.end)
            assertEquals(rescheduleAt, after1.updated_at)
            val rem1 = activeReminders(db, t1).single()
            assertEquals(15L, rem1.minutes)
            assertEquals("b1-rem", rem1.uuid)
            assertNull(rem1.snooze)

            val after2 = selectTask(db, t2)
            assertEquals(ms(LocalDate(2026, 12, 15), 22, 0), after2.due)
            assertEquals(ms(LocalDate(2026, 12, 16), 2, 0), after2.end)
            assertTrue(activeReminders(db, t2).isEmpty(), "批量改期也不得重新启用已关闭提醒")

            // 已软删任务跳过：原样不动
            assertEquals(deletedBefore, selectTask(db, deletedId))
        } finally {
            db.driver.close()
        }
    }

    @Test fun `批量改期中途抛错全部回滚不部分成功`() {
        val db = memDb()
        try {
            val oldDue = ms(LocalDate(2026, 12, 14), 14, 0)
            val oldEnd = ms(LocalDate(2026, 12, 14), 15, 30)
            val t1 = insertTask(db, "r1", oldDue, oldEnd)
            val t2 = insertTask(db, "r2", oldDue, oldEnd)
            val t3 = insertTask(db, "r3", oldDue, oldEnd)
            insertReminder(db, t1, minutes = 15, uuid = "r1-rem", snooze = oldDue - 60_000L)
            insertReminder(db, t2, minutes = 30, uuid = "r2-rem", snooze = oldDue - 120_000L)
            val beforeTasks = listOf(t1, t2, t3).map { selectTask(db, it) }
            val beforeReminders = db.yiqi.remindersQueries.selectAllReminders().executeAsList()

            val error = assertFailsWith<IllegalStateException> {
                TaskReschedule.rescheduleTasksToDate(
                    db,
                    taskIds = listOf(t1, t2, t3),
                    targetDate = LocalDate(2026, 12, 15),
                    zone = zone,
                    nowMillis = now + 20_000L,
                    beforeUpdate = { task ->
                        if (task._id == t2) throw IllegalStateException("模拟中途校验失败")
                    },
                )
            }
            assertEquals("模拟中途校验失败", error.message)

            assertEquals(beforeTasks, listOf(t1, t2, t3).map { selectTask(db, it) })
            assertEquals(beforeReminders, db.yiqi.remindersQueries.selectAllReminders().executeAsList())
        } finally {
            db.driver.close()
        }
    }

    @Test fun `按精确起止时间改期规范化结束时间并清除snooze`() {
        val db = memDb()
        try {
            val projectId = ProjectActions.createProject(db, "项目B", color = 2L, nowMillis = now)!!
            val oldDue = ms(LocalDate(2026, 12, 14), 14, 0)
            val oldEnd = ms(LocalDate(2026, 12, 14), 15, 30)
            val taskId = insertTask(
                db, "range", oldDue, oldEnd, uuid = "task-range",
                listId = 3L, priority = 2L, createdAt = now - 10_000L, projectId = projectId,
            )
            insertReminder(db, taskId, minutes = 15, uuid = "range-rem", snooze = oldDue - 60_000L)
            val before = selectTask(db, taskId)

            val newDue = ms(LocalDate(2026, 12, 16), 10, 0)
            val newEnd = ms(LocalDate(2026, 12, 16), 12, 0)
            assertTrue(TaskReschedule.rescheduleTaskRange(db, taskId, newDue, newEnd, now + 500L))
            val after = selectTask(db, taskId)
            assertEquals(newDue, after.due)
            assertEquals(newEnd, after.end)
            assertEquals(before.copy(due = newDue, end = newEnd, updated_at = now + 500L), after)
            val rem = activeReminders(db, taskId).single()
            assertEquals(15L, rem.minutes)
            assertEquals("range-rem", rem.uuid)
            assertNull(rem.snooze)
            assertEquals(now + 500L, rem.updated_at)

            // newEnd <= newDue 规范化为 null
            assertTrue(TaskReschedule.rescheduleTaskRange(db, taskId, newDue, newDue, now + 600L))
            assertNull(selectTask(db, taskId).end)
            assertTrue(TaskReschedule.rescheduleTaskRange(db, taskId, newDue, newDue - 1_000L, now + 700L))
            assertNull(selectTask(db, taskId).end)
            assertTrue(TaskReschedule.rescheduleTaskRange(db, taskId, newDue, null, now + 800L))
            assertNull(selectTask(db, taskId).end)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `改期不存在或已软删任务返回空且不重建提醒`() {
        val db = memDb()
        try {
            val oldDue = ms(LocalDate(2026, 12, 14), 14, 0)
            val deletedId = insertTask(db, "gone", oldDue, null)
            db.yiqi.tasksQueries.softDeleteTask(now, now, deletedId)
            val closedId = insertTask(db, "closed-range", oldDue, null)
            insertReminder(db, closedId, minutes = 5, uuid = "closed-rem", deleted = now, updatedAt = now)

            assertNull(
                TaskReschedule.rescheduleTaskToDate(
                    db, deletedId, LocalDate(2026, 12, 15), zone, now + 1_000L,
                ),
            )
            assertNull(
                TaskReschedule.rescheduleTaskToDate(
                    db, 888_888L, LocalDate(2026, 12, 15), zone, now + 1_000L,
                ),
            )
            assertFalse(TaskReschedule.rescheduleTaskRange(db, deletedId, oldDue, null, now + 1_000L))
            assertFalse(TaskReschedule.rescheduleTaskRange(db, 888_888L, oldDue, null, now + 1_000L))

            assertTrue(
                TaskReschedule.rescheduleTaskRange(
                    db, closedId, ms(LocalDate(2026, 12, 15), 9, 0), null, now + 2_000L,
                ),
            )
            assertTrue(activeReminders(db, closedId).isEmpty(), "精确改期也不得重新启用已关闭提醒")
            assertEquals(1, db.yiqi.remindersQueries.selectAllReminders().executeAsList().size)
        } finally {
            db.driver.close()
        }
    }
}
