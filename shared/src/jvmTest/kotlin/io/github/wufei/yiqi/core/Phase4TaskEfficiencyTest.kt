@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Phase 4 共享核心业务层验收：今天 5 分区 / 分组筛选 / 未来 7 天 / TaskActions 事务与撤销。 */
class Phase4TaskEfficiencyTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val newYork = TimeZone.of("America/New_York")
    private val baseNow = ms(LocalDate(2026, 12, 15), 10, 0)
    private var uuidSeq = 0

    private fun newDb(now: Long = baseNow): Db {
        val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        return SchemaMigrations.openAndMigrate(driver, now, runDataMigration = false)
    }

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
        priority: Long = 0L,
        projectId: Long? = null,
        listId: Long? = null,
        note: String = "note-$title",
        createdAt: Long = baseNow - 100_000L,
        uuid: String = "task-uuid-${uuidSeq++}",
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

    private fun markDone(db: Db, taskId: Long, completedAt: Long, updatedAt: Long = baseNow) {
        db.yiqi.tasksQueries.markCompleted(completedAt, updatedAt, taskId)
    }

    private fun softDeleteTask(db: Db, taskId: Long, deletedAt: Long = baseNow) {
        db.yiqi.tasksQueries.softDeleteTask(deletedAt, deletedAt, taskId)
    }

    private fun insertReminder(
        db: Db,
        taskId: Long,
        minutes: Long,
        uuid: String,
        snooze: Long? = null,
        deleted: Long = 0L,
        updatedAt: Long = baseNow,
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

    private fun task(db: Db, id: Long): Tasks = db.yiqi.tasksQueries.selectTaskById(id).executeAsOne()

    private fun activeReminders(db: Db, taskId: Long) =
        db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()

    private fun allReminders(db: Db) =
        db.yiqi.remindersQueries.selectAllReminders().executeAsList()

    private fun allTasks(db: Db) = db.yiqi.tasksQueries.selectAllTasks().executeAsList()

    private fun isValidUuidV4(value: String?): Boolean =
        value != null && Regex(
            "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$",
            RegexOption.IGNORE_CASE,
        ).matches(value)

    // ------------------------------------------------------------------
    // 4.1 今天 5 分区 / 分组切换 / 组合筛选
    // ------------------------------------------------------------------

    @Test fun `今天TIME模式五分区顺序互斥且定时按开始时间同时间高优先级在前`() {
        val db = newDb()
        try {
            val today = LocalDate(2026, 12, 15)
            val yesterday = LocalDate(2026, 12, 14)

            val overdueLate = insertTask(db, "逾期晚", ms(yesterday, 18, 0), priority = 3L)
            val overdueEarly = insertTask(db, "逾期早", ms(yesterday, 9, 0), priority = 0L)

            val focus1 = insertTask(db, "重点1", ms(today, 11, 0), priority = 0L)
            val focus2 = insertTask(db, "重点2", ms(today, 9, 0), priority = 3L)
            val focus3 = insertTask(db, "重点3", ms(today, 16, 0), priority = 2L)
            val focus4 = insertTask(db, "重点4", ms(today, 9, 0), priority = 0L)

            val timedA = insertTask(db, "定时A", ms(today, 14, 0), priority = 0L)
            val timedB = insertTask(db, "定时B", ms(today, 14, 0), priority = 3L)
            val timedC = insertTask(db, "定时C", ms(today, 11, 0), priority = 2L)
            val timedRangeDefault = insertTask(
                db, "定时D", ms(today, 9, 0), end = ms(today, 10, 0), priority = 0L,
            )

            val otherA = insertTask(db, "其他A", ms(today, 9, 0), priority = 0L)
            val otherB = insertTask(db, "其他B", ms(today, 9, 0), priority = 3L)
            val otherC = insertTask(db, "其他C", ms(today, 9, 0), priority = 2L)

            val doneEarlier = insertTask(db, "今日完成早", ms(today, 8, 0))
            markDone(db, doneEarlier, ms(today, 8, 30))
            val doneLater = insertTask(db, "今日完成晚", ms(today, 8, 0))
            markDone(db, doneLater, ms(today, 9, 30))
            val doneOld = insertTask(db, "历史完成", ms(yesterday, 8, 0))
            markDone(db, doneOld, ms(yesterday, 8, 30))

            val deleted = insertTask(db, "已删", ms(today, 9, 0))
            softDeleteTask(db, deleted)
            val tomorrow = insertTask(db, "明天", ms(LocalDate(2026, 12, 16), 9, 0))
            val noDate = insertTask(db, "无日期", null)
            val future = insertTask(db, "远期", ms(LocalDate(2026, 12, 20), 9, 0))

            val all = allTasks(db)
            val sections = TaskGrouper.todaySections(
                tasks = all,
                projectsById = emptyMap(),
                focusTaskIds = listOf(focus3, focus1, focus2, focus4, focus1),
                groupMode = TodayGroupMode.TIME,
                zone = zone,
                nowMillis = baseNow,
            )

            assertEquals(
                listOf("overdue", "focus", "timed", "other", "done"),
                sections.map { it.key },
            )
            assertEquals(
                listOf("逾期", "今日重点", "今日定时安排", "今日其他待办", "今日已完成"),
                sections.map { it.title },
            )

            val byKey = sections.associateBy { it.key }
            assertTrue(byKey.getValue("overdue").collapsible)
            assertFalse(byKey.getValue("overdue").defaultCollapsed)
            assertFalse(byKey.getValue("focus").collapsible)
            assertFalse(byKey.getValue("timed").collapsible)
            assertFalse(byKey.getValue("other").collapsible)
            val doneSection = byKey.getValue("done")
            assertTrue(doneSection.collapsible)
            assertTrue(doneSection.defaultCollapsed)

            // 逾期按 due 升序
            assertEquals(
                listOf(overdueEarly, overdueLate),
                byKey.getValue("overdue").tasks.map { it._id },
            )
            // 重点最多 3 项，保持用户指定顺序（去重）
            assertEquals(
                listOf(focus3, focus1, focus2),
                byKey.getValue("focus").tasks.map { it._id },
            )
            // 定时安排按开始时间升序，同时间高优先级在前；09:00-10:00 带 end 也属于定时
            assertEquals(
                listOf(timedRangeDefault, timedC, timedB, timedA),
                byKey.getValue("timed").tasks.map { it._id },
            )
            // 其他待办按优先级降序、due 升序、_id 升序
            assertEquals(
                listOf(otherB, otherC, focus4, otherA),
                byKey.getValue("other").tasks.map { it._id },
            )
            // 今日已完成按 completed 降序
            assertEquals(
                listOf(doneLater, doneEarlier),
                doneSection.tasks.map { it._id },
            )

            // 任一待办至多出现在一个分区（严格互斥）
            val allIds = sections.flatMap { s -> s.tasks.map { it._id } }
            assertEquals(allIds.size, allIds.toSet().size, "同一待办不得在多个分区重复出现")
            assertEquals(
                setOf(
                    overdueLate, overdueEarly, focus1, focus2, focus3, focus4,
                    timedA, timedB, timedC, timedRangeDefault,
                    otherA, otherB, otherC, doneEarlier, doneLater,
                ),
                allIds.toSet(),
            )
            assertTrue(
                listOf(deleted, tomorrow, noDate, future, doneOld).none { it in allIds },
                "已删 / 明天 / 无日期 / 远期 / 非今日完成不应进入今日分区",
            )
        } finally {
            db.driver.close()
        }
    }

    @Test fun `今天PROJECT与PRIORITY分组及组合筛选计数严格一致`() {
        val db = newDb()
        try {
            val today = LocalDate(2026, 12, 15)
            val p1 = ProjectActions.createProject(db, "项目一", color = 1L, nowMillis = baseNow)!!
            val p2 = ProjectActions.createProject(db, "项目二", color = 2L, nowMillis = baseNow + 1)!!
            ProjectActions.setProjectPin(db, p2, 1L, baseNow + 2)
            val projectsById = mapOf(p1 to ProjectActions.selectProject(db, p1)!!, p2 to ProjectActions.selectProject(db, p2)!!)

            val p1High = insertTask(db, "p1高", ms(today, 9, 0), priority = 3L, projectId = p1)
            val p1Timed = insertTask(db, "p1定时", ms(today, 14, 0), priority = 0L, projectId = p1)
            val p2Task = insertTask(db, "p2", ms(today, 9, 0), priority = 2L, projectId = p2)
            val noProject = insertTask(db, "无项目", ms(today, 9, 0), priority = 2L)
            val unknownProject = insertTask(db, "幽灵项目", ms(today, 9, 0), priority = 0L, projectId = 9999L)
            val doneToday = insertTask(db, "今日完成", ms(today, 9, 0))
            markDone(db, doneToday, ms(today, 10, 30))
            val legacyLow = insertTask(db, "旧低优先级", ms(today, 9, 0), priority = 1L)

            val all = allTasks(db)
            val projectSections = TaskGrouper.todaySections(
                all, projectsById, emptyList(), TodayGroupMode.PROJECT, zone, baseNow,
            )
            assertEquals(
                listOf("project:$p2", "project:$p1", "no_project", "done"),
                projectSections.map { it.key },
            )
            assertEquals(
                listOf("项目二", "项目一", "无所属项目", "今日已完成"),
                projectSections.map { it.title },
            )
            assertEquals(
                listOf(p2Task),
                projectSections[0].tasks.map { it._id },
            )
            // 组内按 due 升序、priority 降序
            assertEquals(
                listOf(p1High, p1Timed),
                projectSections[1].tasks.map { it._id },
            )
            // 无项目 + 不存在于 projectsById 的项目都归入「无所属项目」
            assertEquals(
                setOf(noProject, unknownProject, legacyLow),
                projectSections[2].tasks.map { it._id }.toSet(),
            )
            val projectDone = projectSections.last()
            assertTrue(projectDone.defaultCollapsed)
            assertEquals(listOf(doneToday), projectDone.tasks.map { it._id })

            val prioritySections = TaskGrouper.todaySections(
                all, projectsById, emptyList(), TodayGroupMode.PRIORITY, zone, baseNow,
            )
            assertEquals(
                listOf("priority:high", "priority:medium", "priority:low", "done"),
                prioritySections.map { it.key },
            )
            assertEquals(
                listOf("高优先级", "中优先级", "低优先级", "今日已完成"),
                prioritySections.map { it.title },
            )
            val prioByKey = prioritySections.associateBy { it.key }
            // 高：p1High
            assertEquals(listOf(p1High), prioByKey.getValue("priority:high").tasks.map { it._id })
            // 中：p2Task(14? no 9:00) 和 noProject 都是 9:00，按 _id 升序
            assertEquals(
                listOf(p2Task, noProject),
                prioByKey.getValue("priority:medium").tasks.map { it._id },
            )
            // 低：优先级 1 归并到低档，与 0 同桶；按 due 升序、_id 升序
            assertEquals(
                listOf(unknownProject, legacyLow, p1Timed),
                prioByKey.getValue("priority:low").tasks.map { it._id },
            )
            assertTrue(prioByKey.getValue("done").defaultCollapsed)

            // ---- filterTasks 组合筛选 ----
            val fProjHighRemSub = insertTask(db, "筛选1", ms(today, 9, 0), priority = 3L, projectId = p1)
            val fProjLowDone = insertTask(db, "筛选2", ms(today, 9, 0), priority = 0L, projectId = p1)
            markDone(db, fProjLowDone, ms(today, 9, 30))
            val fNoProjMid = insertTask(db, "筛选3", ms(today, 9, 0), priority = 2L)
            val fNoProjLegacy = insertTask(db, "筛选4", ms(today, 9, 0), priority = 1L)
            val fProjMidP2 = insertTask(db, "筛选5", ms(today, 9, 0), priority = 2L, projectId = p2)
            val fDeleted = insertTask(db, "筛选6", ms(today, 9, 0), priority = 3L)
            softDeleteTask(db, fDeleted)

            val tasks = listOf(
                fProjHighRemSub, fProjLowDone, fNoProjMid, fNoProjLegacy, fProjMidP2, fDeleted,
            ).map { task(db, it) }
            val reminderIds = setOf(fProjHighRemSub, fNoProjMid, fDeleted)
            val subtaskIds = setOf(fProjHighRemSub, fNoProjLegacy, fDeleted)

            val defaultResult = TaskGrouper.filterTasks(tasks, TaskFilterSpec(), reminderIds, subtaskIds)
            assertTrue(TaskFilterSpec().isDefault)
            assertEquals(5, defaultResult.size, "默认筛选忽略软删")

            assertEquals(
                listOf(fProjHighRemSub, fProjLowDone),
                TaskGrouper.filterTasks(tasks, TaskFilterSpec(projectId = p1), reminderIds, subtaskIds).map { it._id },
            )
            assertEquals(
                listOf(fNoProjMid, fNoProjLegacy),
                TaskGrouper.filterTasks(tasks, TaskFilterSpec(onlyNoProject = true), reminderIds, subtaskIds).map { it._id },
            )
            assertEquals(
                listOf(fProjHighRemSub),
                TaskGrouper.filterTasks(tasks, TaskFilterSpec(priority = 3L), reminderIds, subtaskIds).map { it._id },
            )
            assertEquals(
                listOf(fProjLowDone, fNoProjLegacy),
                TaskGrouper.filterTasks(tasks, TaskFilterSpec(priority = 1L), reminderIds, subtaskIds).map { it._id },
                "优先级 1 必须归并到 0 档",
            )
            assertEquals(
                listOf(fProjHighRemSub, fNoProjMid),
                TaskGrouper.filterTasks(tasks, TaskFilterSpec(onlyWithReminders = true), reminderIds, subtaskIds).map { it._id },
            )
            assertEquals(
                listOf(fProjHighRemSub, fNoProjLegacy),
                TaskGrouper.filterTasks(tasks, TaskFilterSpec(onlyWithSubtasks = true), reminderIds, subtaskIds).map { it._id },
            )
            val incomplete = TaskGrouper.filterTasks(
                tasks, TaskFilterSpec(completionFilter = CompletionFilter.INCOMPLETE), reminderIds, subtaskIds,
            )
            val completed = TaskGrouper.filterTasks(
                tasks, TaskFilterSpec(completionFilter = CompletionFilter.COMPLETED), reminderIds, subtaskIds,
            )
            assertEquals(4, incomplete.size)
            assertEquals(1, completed.size)
            assertEquals(defaultResult.size, incomplete.size + completed.size)

            val combined = TaskGrouper.filterTasks(
                tasks,
                TaskFilterSpec(
                    onlyNoProject = true,
                    priority = 2L,
                    onlyWithReminders = true,
                    completionFilter = CompletionFilter.INCOMPLETE,
                ),
                reminderIds,
                subtaskIds,
            )
            assertEquals(listOf(fNoProjMid), combined.map { it._id })
            val combinedSpec = TaskFilterSpec(onlyNoProject = true, priority = 2L)
            assertFalse(combinedSpec.isDefault)
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 4.2 未来 7 天
    // ------------------------------------------------------------------

    @Test fun `未来7天逾期独立分组今天及未来6自然日带星期并排除第8天以后`() {
        val db = newDb()
        try {
            val today = LocalDate(2026, 12, 15)
            val overdueLater = insertTask(db, "逾期晚", ms(LocalDate(2026, 12, 14), 18, 0), priority = 3L)
            val overdueEarlier = insertTask(db, "逾期早", ms(LocalDate(2026, 12, 14), 9, 0), priority = 0L)

            val todayLow = insertTask(db, "今天低", ms(today, 14, 0), priority = 0L)
            val todayHigh = insertTask(db, "今天高", ms(today, 14, 0), priority = 3L)
            val todayLate = insertTask(db, "今天晚", ms(today, 23, 30), priority = 0L)
            val tomorrow = insertTask(db, "明天", ms(LocalDate(2026, 12, 16), 9, 0))
            val day2 = insertTask(db, "后天", ms(LocalDate(2026, 12, 17), 9, 0))
            val day6 = insertTask(db, "第六天", ms(LocalDate(2026, 12, 21), 9, 0))
            val day7 = insertTask(db, "第七天", ms(LocalDate(2026, 12, 22), 0, 30))
            val day10 = insertTask(db, "十天后", ms(LocalDate(2026, 12, 25), 9, 0))
            val doneToday = insertTask(db, "已完成", ms(today, 9, 0))
            markDone(db, doneToday, ms(today, 10, 0))
            val deletedToday = insertTask(db, "已删", ms(today, 9, 0))
            softDeleteTask(db, deletedToday)
            val noDate = insertTask(db, "无日期", null)

            val sections = TaskGrouper.next7DaysSections(allTasks(db), zone, baseNow)
            assertEquals(
                listOf("overdue", "day:2026-12-15", "day:2026-12-16", "day:2026-12-17", "day:2026-12-21"),
                sections.map { it.key },
            )
            val overdueSection = sections.first()
            assertEquals("逾期", overdueSection.title)
            assertNull(overdueSection.targetDate)
            assertTrue(overdueSection.collapsible)
            assertFalse(overdueSection.defaultCollapsed)
            assertEquals(
                listOf(overdueEarlier, overdueLater),
                overdueSection.tasks.map { it._id },
            )

            val todaySection = sections.first { it.key == "day:2026-12-15" }
            assertEquals("今天 · 12月15日 周二", todaySection.title)
            assertEquals(today, todaySection.targetDate)
            // 按开始时间升序、同时间优先级降序
            assertEquals(
                listOf(todayHigh, todayLow, todayLate),
                todaySection.tasks.map { it._id },
            )
            val tomorrowSection = sections.first { it.key == "day:2026-12-16" }
            assertEquals("明天 · 12月16日 周三", tomorrowSection.title)
            assertEquals(listOf(tomorrow), tomorrowSection.tasks.map { it._id })
            val day2Section = sections.first { it.key == "day:2026-12-17" }
            assertEquals("12月17日 周四", day2Section.title)
            assertEquals(listOf(day2), day2Section.tasks.map { it._id })
            val day6Section = sections.first { it.key == "day:2026-12-21" }
            assertEquals("12月21日 周一", day6Section.title)
            assertEquals(listOf(day6), day6Section.tasks.map { it._id })

            // 逾期绝不混入今天或未来分组；第 8 天及以后、已完成、已删、无日期都不出现
            val allIds = sections.flatMap { s -> s.tasks.map { it._id } }
            assertTrue(overdueEarlier !in todaySection.tasks.map { it._id })
            assertTrue(overdueLater !in todaySection.tasks.map { it._id })
            assertTrue(listOf(day7, day10, doneToday, deletedToday, noDate).none { it in allIds })
            assertEquals(allIds.size, allIds.toSet().size)

            // includeEmptyDays = true：补齐 7 个自然日（今天 + 未来 6 天）
            val withEmpty = TaskGrouper.next7DaysSections(allTasks(db), zone, baseNow, includeEmptyDays = true)
            assertEquals(8, withEmpty.size)
            assertEquals(
                listOf(
                    "overdue",
                    "day:2026-12-15", "day:2026-12-16", "day:2026-12-17",
                    "day:2026-12-18", "day:2026-12-19", "day:2026-12-20", "day:2026-12-21",
                ),
                withEmpty.map { it.key },
            )
            assertTrue(withEmpty.first { it.key == "day:2026-12-18" }.tasks.isEmpty())

            // 无逾期时 includeEmptyDays 只有 7 个自然日分组
            val emptyWeek = TaskGrouper.next7DaysSections(emptyList(), zone, baseNow, includeEmptyDays = true)
            assertEquals(7, emptyWeek.size)
            assertEquals("12月21日 周一", emptyWeek.last().title)
            assertEquals(today.plus(DatePeriod(days = 6)), emptyWeek.last().targetDate)
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 4.5 / 4.6 TaskActions
    // ------------------------------------------------------------------

    @Test fun `延后1小时保留时长与提醒不重开且可精确撤销`() {
        val db = newDb()
        try {
            val projectId = ProjectActions.createProject(db, "项目", color = 1L, nowMillis = baseNow)!!
            val due = ms(LocalDate(2026, 12, 15), 14, 0)
            val end = ms(LocalDate(2026, 12, 15), 15, 30)
            val taskId = insertTask(
                db, "现场测量", due, end,
                priority = 3L, projectId = projectId, listId = 7L, note = "备注",
                createdAt = baseNow - 50_000L, uuid = "defer-main",
            )
            ProjectActions.addSubtask(db, taskId, "带卷尺", nowMillis = baseNow - 10_000L)
            val oldSnooze = due - 15 * 60_000L
            insertReminder(db, taskId, minutes = 15, uuid = "rem-15", snooze = oldSnooze)
            insertReminder(db, taskId, minutes = 30, uuid = "rem-30", snooze = null)

            val before = task(db, taskId)
            val beforeReminders = activeReminders(db, taskId)
            val beforeReminderCount = allReminders(db).size
            val at = baseNow + 5_000L
            val result = TaskActions.deferTaskOneHour(db, taskId, at)
            assertNotNull(result)
            val (pair, undo) = result

            assertEquals(due + 3_600_000L, pair.due)
            assertEquals(end + 3_600_000L, pair.end)
            assertEquals(90 * 60_000L, pair.end!! - pair.due)

            val after = task(db, taskId)
            assertEquals(before.copy(due = pair.due, end = pair.end, updated_at = at), after)
            assertEquals(projectId, after.project_id)
            assertEquals(7L, after.list_id)
            assertEquals(before.uuid, after.uuid)
            assertEquals(before.created, after.created)

            // 提醒不重开、不新增、minutes / uuid 不变，snooze 清除
            val afterReminders = activeReminders(db, taskId)
            assertEquals(listOf(15L, 30L), afterReminders.map { it.minutes })
            assertEquals(beforeReminders.map { it.uuid }, afterReminders.map { it.uuid })
            assertTrue(afterReminders.all { it.snooze == null })
            assertEquals(beforeReminderCount, allReminders(db).size)
            assertEquals(1, undo.snapshots.size)
            assertEquals(taskId, undo.snapshots.single().id)

            // 撤销恢复原 due / end 与原 snooze
            assertEquals(1, TaskActions.undoBatchAction(db, undo, at + 1_000L))
            val restored = task(db, taskId)
            assertEquals(due, restored.due)
            assertEquals(end, restored.end)
            val restoredReminders = activeReminders(db, taskId)
            assertEquals(listOf(15L, 30L), restoredReminders.map { it.minutes })
            assertEquals(beforeReminders.map { it.uuid }, restoredReminders.map { it.uuid })
            assertEquals(oldSnooze, restoredReminders.first { it.minutes == 15L }.snooze)
            assertNull(restoredReminders.first { it.minutes == 30L }.snooze)

            // 无日期 / 已删 / 不存在任务不凭空改期
            val unscheduled = insertTask(db, "待规划", null)
            val deleted = insertTask(db, "已删", due)
            softDeleteTask(db, deleted)
            assertNull(TaskActions.deferTaskOneHour(db, unscheduled, at))
            assertNull(TaskActions.deferTaskOneHour(db, deleted, at))
            assertNull(TaskActions.deferTaskOneHour(db, 999_999L, at))
            assertNull(task(db, unscheduled).due)
            assertEquals(due, task(db, deleted).due)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `批量改期到指定日期单事务异常全回滚且撤销恢复`() {
        val db = newDb()
        try {
            val due1 = ms(LocalDate(2026, 12, 15), 14, 0)
            val end1 = ms(LocalDate(2026, 12, 15), 15, 30)
            val t1 = insertTask(db, "t1", due1, end1, priority = 2L, listId = 3L)
            insertReminder(db, t1, minutes = 15, uuid = "t1-rem", snooze = due1 - 60_000L)
            val due2 = ms(LocalDate(2026, 12, 15), 22, 0)
            val end2 = ms(LocalDate(2026, 12, 16), 2, 0)
            val t2 = insertTask(db, "t2", due2, end2)
            insertReminder(db, t2, minutes = 30, uuid = "t2-rem", snooze = due2 - 120_000L)
            val unscheduled = insertTask(db, "待规划", null)
            val deleted = insertTask(db, "已删", due1)
            softDeleteTask(db, deleted)

            val target = LocalDate(2026, 12, 16)
            val at = baseNow + 7_000L
            val (count, undo) = TaskActions.rescheduleTasksToDateWithUndo(
                db,
                taskIds = listOf(t1, t2, unscheduled, deleted, 888_888L),
                targetDate = target,
                zone = zone,
                nowMillis = at,
            )
            assertEquals(3, count)
            assertEquals(3, undo.snapshots.size)

            val after1 = task(db, t1)
            assertEquals(ms(LocalDate(2026, 12, 16), 14, 0), after1.due)
            assertEquals(ms(LocalDate(2026, 12, 16), 15, 30), after1.end)
            assertEquals(at, after1.updated_at)
            assertEquals(listOf(15L), activeReminders(db, t1).map { it.minutes })
            assertEquals(listOf("t1-rem"), activeReminders(db, t1).map { it.uuid })
            assertNull(activeReminders(db, t1).single().snooze)

            val after2 = task(db, t2)
            assertEquals(ms(LocalDate(2026, 12, 16), 22, 0), after2.due)
            assertEquals(ms(LocalDate(2026, 12, 17), 2, 0), after2.end)
            assertNull(activeReminders(db, t2).single().snooze)

            val afterUnscheduled = task(db, unscheduled)
            assertEquals(ms(LocalDate(2026, 12, 16), 9, 0), afterUnscheduled.due)
            assertNull(afterUnscheduled.end)
            assertTrue(activeReminders(db, unscheduled).isEmpty())
            assertEquals(due1, task(db, deleted).due)

            // 中途抛错：整个事务回滚，三个任务与提醒都保持操作前状态
            val snapshotTasks = listOf(t1, t2, unscheduled).map { task(db, it) }
            val snapshotReminders = allReminders(db)
            val error = assertFailsWith<IllegalStateException> {
                TaskActions.rescheduleTasksToDateWithUndo(
                    db,
                    taskIds = listOf(t1, t2, unscheduled),
                    targetDate = LocalDate(2026, 12, 20),
                    zone = zone,
                    nowMillis = at + 5_000L,
                    beforeUpdate = { existing ->
                        if (existing._id == t2) throw IllegalStateException("模拟失败")
                    },
                )
            }
            assertEquals("模拟失败", error.message)
            assertEquals(snapshotTasks, listOf(t1, t2, unscheduled).map { task(db, it) })
            assertEquals(snapshotReminders, allReminders(db))

            // 撤销恢复到 12 月 15 日原时间与原 snooze
            assertEquals(3, TaskActions.undoBatchAction(db, undo, at + 6_000L))
            assertEquals(due1, task(db, t1).due)
            assertEquals(end1, task(db, t1).end)
            assertEquals(due2, task(db, t2).due)
            assertEquals(end2, task(db, t2).end)
            assertNull(task(db, unscheduled).due)
            assertEquals(due1 - 60_000L, activeReminders(db, t1).single().snooze)
            assertEquals(due2 - 120_000L, activeReminders(db, t2).single().snooze)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `批量改期下周跨DST与周末保持本地时分与时长`() {
        val db = newDb()
        try {
            val now = ms(LocalDate(2026, 3, 1), 10, 0, newYork)
            // 2026-03-08 为纽约夏令时春跳日（23 小时自然日）
            val dstDue = ms(LocalDate(2026, 3, 1), 14, 0, newYork)
            val dstEnd = ms(LocalDate(2026, 3, 1), 15, 30, newYork)
            val dstTask = insertTask(db, "dst", dstDue, dstEnd, uuid = "dst-task")
            insertReminder(db, dstTask, minutes = 15, uuid = "dst-rem", snooze = dstDue - 60_000L)

            val friday = LocalDate(2026, 3, 6)
            val fridayDue = ms(friday, 14, 0, newYork)
            val fridayEnd = ms(friday, 15, 0, newYork)
            val fridayTask = insertTask(db, "friday", fridayDue, fridayEnd, uuid = "friday-task")
            val unscheduled = insertTask(db, "待规划", null, uuid = "unsched-task")

            val at = now + 10_000L
            val (count, undo) = TaskActions.rescheduleTasksNextWeek(
                db, listOf(dstTask, fridayTask, unscheduled, 777_777L), newYork, at,
            )
            assertEquals(2, count)
            assertEquals(2, undo.snapshots.size)

            val movedDst = task(db, dstTask)
            val localDue = local(movedDst.due!!, newYork)
            val localEnd = local(movedDst.end!!, newYork)
            assertEquals(LocalDate(2026, 3, 8), localDue.date)
            assertEquals(14, localDue.hour)
            assertEquals(0, localDue.minute)
            assertEquals(LocalDate(2026, 3, 8), localEnd.date)
            assertEquals(15, localEnd.hour)
            assertEquals(30, localEnd.minute)
            assertEquals(90 * 60_000L, movedDst.end!! - movedDst.due!!)
            assertEquals(listOf("dst-rem"), activeReminders(db, dstTask).map { it.uuid })
            assertEquals(listOf(15L), activeReminders(db, dstTask).map { it.minutes })
            assertNull(activeReminders(db, dstTask).single().snooze)

            val movedFriday = task(db, fridayTask)
            val fridayDueLocal = local(movedFriday.due!!, newYork)
            val fridayEndLocal = local(movedFriday.end!!, newYork)
            assertEquals(LocalDate(2026, 3, 13), fridayDueLocal.date)
            assertEquals(LocalDate(2026, 3, 13).dayOfWeek, fridayDueLocal.date.dayOfWeek)
            assertEquals(14, fridayDueLocal.hour)
            assertEquals(15, fridayEndLocal.hour)
            assertEquals(60 * 60_000L, movedFriday.end!! - movedFriday.due!!)

            // 未排期任务保持 due == null
            assertNull(task(db, unscheduled).due)

            // 撤销恢复原日期与原 snooze
            assertEquals(2, TaskActions.undoBatchAction(db, undo, at + 1_000L))
            assertEquals(dstDue, task(db, dstTask).due)
            assertEquals(dstEnd, task(db, dstTask).end)
            assertEquals(fridayDue, task(db, fridayTask).due)
            assertEquals(fridayEnd, task(db, fridayTask).end)
            assertEquals(dstDue - 60_000L, activeReminders(db, dstTask).single().snooze)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `批量设置优先级绝不改变日期提醒项目且可撤销`() {
        val db = newDb()
        try {
            val projectId = ProjectActions.createProject(db, "项目", color = 1L, nowMillis = baseNow)!!
            insertTask(db, "maxer", ms(LocalDate(2026, 12, 15), 9, 0), projectId = projectId)
            val due = ms(LocalDate(2026, 12, 15), 14, 0)
            val end = ms(LocalDate(2026, 12, 15), 15, 30)
            val taskId = insertTask(
                db, "重点任务", due, end,
                priority = 2L, projectId = projectId, listId = 7L, note = "备注",
                createdAt = baseNow - 80_000L, uuid = "prio-task",
            )
            ProjectActions.addSubtask(db, taskId, "子任务", nowMillis = baseNow - 20_000L)
            insertReminder(db, taskId, minutes = 15, uuid = "prio-rem-15", snooze = due - 30_000L)
            insertReminder(db, taskId, minutes = 60, uuid = "prio-rem-60", snooze = null)
            val deleted = insertTask(db, "已删", due, priority = 3L)
            softDeleteTask(db, deleted)

            val before = task(db, taskId)
            val beforeReminders = activeReminders(db, taskId)
            val beforeAllReminders = allReminders(db)
            val beforeSubs = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
            val at = baseNow + 2_000L

            val (count, undo) = TaskActions.setTasksPriority(
                db, listOf(taskId, deleted, 555_555L), 3L, at,
            )
            assertEquals(1, count)
            val afterHigh = task(db, taskId)
            assertEquals(3L, afterHigh.priority)
            assertEquals(before.copy(priority = 3L, updated_at = at), afterHigh)
            assertEquals(projectId, afterHigh.project_id)
            assertEquals(7L, afterHigh.list_id)
            assertEquals(due, afterHigh.due)
            assertEquals(end, afterHigh.end)
            assertEquals(before.title, afterHigh.title)
            assertEquals(before.note, afterHigh.note)
            assertEquals(before.done, afterHigh.done)
            assertEquals(before.completed, afterHigh.completed)
            assertEquals(before.uuid, afterHigh.uuid)
            assertEquals(before.created, afterHigh.created)
            assertEquals(beforeReminders, activeReminders(db, taskId))
            assertEquals(beforeAllReminders, allReminders(db))
            assertEquals(beforeSubs, db.yiqi.subsQueries.selectForTask(taskId).executeAsList())

            // 优先级 1 / 非法值归一化到 0 档
            val at2 = at + 1_000L
            val (count2, undo2) = TaskActions.setTasksPriority(db, listOf(taskId), 1L, at2)
            assertEquals(1, count2)
            val afterLow = task(db, taskId)
            assertEquals(0L, afterLow.priority)
            assertEquals(before.copy(priority = 0L, updated_at = at2), afterLow)
            assertEquals(beforeReminders, activeReminders(db, taskId))

            val (_, undo3) = TaskActions.setTasksPriority(db, listOf(taskId), 99L, at2 + 1_000L)
            assertEquals(0L, task(db, taskId).priority)
            TaskActions.undoBatchAction(db, undo3, at2 + 2_000L)
            assertEquals(0L, task(db, taskId).priority)
            TaskActions.undoBatchAction(db, undo2, at2 + 3_000L)
            assertEquals(3L, task(db, taskId).priority)
            TaskActions.undoBatchAction(db, undo, at2 + 4_000L)
            assertEquals(2L, task(db, taskId).priority)
            assertEquals(due, task(db, taskId).due)
            assertEquals(end, task(db, taskId).end)
            assertEquals(projectId, task(db, taskId).project_id)
            assertEquals(beforeReminders, activeReminders(db, taskId))
        } finally {
            db.driver.close()
        }
    }

    @Test fun `批量完成与软删可精确撤销恢复原completed与snooze`() {
        val db = newDb()
        try {
            val due = ms(LocalDate(2026, 12, 15), 14, 0)
            val tOpen = insertTask(db, "未完成", due, priority = 1L)
            insertReminder(db, tOpen, minutes = 15, uuid = "open-rem", snooze = due - 60_000L)
            val tDone = insertTask(db, "已完成", due, priority = 3L)
            val oldCompleted = baseNow - 3_600_000L
            markDone(db, tDone, oldCompleted, baseNow - 3_500_000L)
            val tDeleted = insertTask(db, "已删", due)
            softDeleteTask(db, tDeleted, baseNow - 10_000L)

            val at = baseNow + 1_000L
            val (doneCount, doneUndo) = TaskActions.setTasksDone(
                db, listOf(tOpen, tDone, tDeleted, 999_999L), done = true, nowMillis = at,
            )
            assertEquals(2, doneCount)
            assertEquals(setOf(tOpen, tDone), doneUndo.snapshots.map { it.id }.toSet())
            assertEquals(1L, task(db, tOpen).done)
            assertEquals(at, task(db, tOpen).completed)
            assertEquals(at, task(db, tDone).completed)

            // 撤销精确恢复：tDone 戻回旧 completed，tOpen 回到未完成
            assertEquals(2, TaskActions.undoBatchAction(db, doneUndo, at + 1_000L))
            assertEquals(0L, task(db, tOpen).done)
            assertNull(task(db, tOpen).completed)
            assertEquals(1L, task(db, tDone).done)
            assertEquals(oldCompleted, task(db, tDone).completed)
            assertEquals(due - 60_000L, activeReminders(db, tOpen).single().snooze)

            // 批量取消完成（含原已完成任务）→ 撤销恢复 done=1 与原 completed
            val (reopenCount, reopenUndo) = TaskActions.setTasksDone(
                db, listOf(tDone, tOpen), done = false, nowMillis = at + 2_000L,
            )
            assertEquals(2, reopenCount)
            assertEquals(0L, task(db, tDone).done)
            assertNull(task(db, tDone).completed)
            assertEquals(2, TaskActions.undoBatchAction(db, reopenUndo, at + 3_000L))
            assertEquals(1L, task(db, tDone).done)
            assertEquals(oldCompleted, task(db, tDone).completed)

            // 批量软删 + 撤销
            val beforeOpen = task(db, tOpen)
            val beforeDone = task(db, tDone)
            val beforeDeleted = task(db, tDeleted)
            val beforeReminders = allReminders(db)
            val (deleteCount, deleteUndo) = TaskActions.softDeleteTasks(
                db, listOf(tOpen, tDone, tDeleted, 999_999L), at + 4_000L,
            )
            assertEquals(2, deleteCount)
            assertEquals(at + 4_000L, task(db, tOpen).deleted)
            assertEquals(at + 4_000L, task(db, tDone).deleted)
            assertEquals(beforeDeleted, task(db, tDeleted), "已软删任务跳过不重复记录快照")
            // 软删不破坏提醒行
            assertEquals(beforeReminders, allReminders(db))

            assertEquals(2, TaskActions.undoBatchAction(db, deleteUndo, at + 5_000L))
            assertEquals(beforeOpen.copy(updated_at = at + 5_000L), task(db, tOpen))
            assertEquals(beforeDone.copy(updated_at = at + 5_000L), task(db, tDone))
            assertEquals(0L, task(db, tOpen).deleted)
            assertEquals(0L, task(db, tDone).deleted)
            assertEquals(due - 60_000L, activeReminders(db, tOpen).single().snooze)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `深拷贝多级子树与提醒且全部生成新UUIDv4`() {
        val db = newDb()
        try {
            val projectId = ProjectActions.createProject(db, "项目", color = 1L, nowMillis = baseNow)!!
            insertTask(db, "已有任务", ms(LocalDate(2026, 12, 15), 9, 0), projectId = projectId)
            val due = ms(LocalDate(2026, 12, 15), 14, 0)
            val end = ms(LocalDate(2026, 12, 15), 15, 30)
            val originalId = insertTask(
                db, "原任务", due, end,
                priority = 2L, projectId = projectId, listId = 9L, note = "原备注",
                createdAt = baseNow - 77_000L, uuid = "orig-main",
            )
            db.yiqi.tasksQueries.setTaskSort(5L, baseNow - 10_000L, originalId)
            insertReminder(db, originalId, minutes = 15, uuid = "orig-rem-15", snooze = due - 60_000L)
            insertReminder(db, originalId, minutes = 60, uuid = "orig-rem-60", snooze = null)
            insertReminder(db, originalId, minutes = 30, uuid = "orig-rem-deleted", deleted = baseNow)

            val rootA = ProjectActions.addSubtask(
                db, originalId, "阶段A", nowMillis = baseNow - 9_000L, parentId = null, priority = 3L,
            )!!
            val rootB = ProjectActions.addSubtask(
                db, originalId, "阶段B", nowMillis = baseNow - 8_000L, parentId = null, priority = 0L,
            )!!
            val childA = ProjectActions.addSubtask(
                db, originalId, "子A1", nowMillis = baseNow - 7_000L, parentId = rootA, priority = 2L,
            )!!
            val grandA = ProjectActions.addSubtask(
                db, originalId, "孙A1a", nowMillis = baseNow - 6_000L, parentId = childA, priority = 1L,
            )!!
            val deletedSub = ProjectActions.addSubtask(
                db, originalId, "已删子任务", nowMillis = baseNow - 5_000L,
            )!!
            ProjectActions.toggleSubtask(db, childA, true, baseNow - 4_000L)
            ProjectActions.softDeleteSubtask(db, deletedSub, baseNow - 3_000L)

            val beforeOriginal = task(db, originalId)
            val beforeSubs = db.yiqi.subsQueries.selectForTask(originalId).executeAsList()
            val beforeReminders = activeReminders(db, originalId)
            val duplicateAt = baseNow + 10_000L
            val copyId = TaskActions.duplicateTask(db, originalId, duplicateAt)
            assertNotNull(copyId)
            assertNotEquals(originalId, copyId)
            assertNull(TaskActions.duplicateTask(db, 999_999L, duplicateAt))

            val copy = task(db, copyId)
            assertEquals("原任务 (副本)", copy.title)
            assertEquals("原备注", copy.note)
            assertEquals(2L, copy.priority)
            assertEquals(0L, copy.done)
            assertNull(copy.completed)
            assertEquals(duplicateAt, copy.created)
            assertEquals(due, copy.due)
            assertEquals(end, copy.end)
            assertEquals(9L, copy.list_id)
            assertEquals(projectId, copy.project_id)
            assertEquals(6L, copy.sort, "项目内副本 sort = maxSort + 1")
            assertEquals(0L, copy.deleted)
            assertNotEquals(beforeOriginal.uuid, copy.uuid)
            assertTrue(isValidUuidV4(copy.uuid), "副本主任务 UUID 应为 v4：${copy.uuid}")

            // 原任务及其子任务 / 提醒保持原样
            assertEquals(beforeOriginal, task(db, originalId))
            assertEquals(beforeSubs, db.yiqi.subsQueries.selectForTask(originalId).executeAsList())
            assertEquals(beforeReminders, activeReminders(db, originalId))

            // 存活子任务 4 条全部复制，done 清零，拓扑与 parent_id 重映射正确
            val copiedSubs = db.yiqi.subsQueries.selectForTask(copyId).executeAsList()
            assertEquals(4, copiedSubs.size)
            val oldSubIds = setOf(rootA, rootB, childA, grandA)
            val oldUuids = beforeSubs.mapNotNull { it.uuid }.toSet()
            val copiedUuids = copiedSubs.map { it.uuid }
            assertTrue(copiedSubs.none { it._id in oldSubIds })
            assertTrue(copiedSubs.all { it.done == 0L })
            assertTrue(copiedSubs.all { it.deleted == 0L })
            assertTrue(copiedSubs.all { it.updated_at == duplicateAt })
            assertTrue(copiedUuids.all { isValidUuidV4(it) })
            assertTrue(copiedUuids.none { it in oldUuids })
            assertEquals(copiedSubs.size, copiedUuids.toSet().size)

            val byTitle = copiedSubs.associateBy { it.title }
            val newRootA = byTitle.getValue("阶段A")
            val newRootB = byTitle.getValue("阶段B")
            val newChildA = byTitle.getValue("子A1")
            val newGrandA = byTitle.getValue("孙A1a")
            assertNull(newRootA.parent_id)
            assertNull(newRootB.parent_id)
            assertEquals(newRootA._id, newChildA.parent_id)
            assertEquals(newChildA._id, newGrandA.parent_id)
            assertEquals(3L, newRootA.priority)
            assertEquals(0L, newRootB.priority)
            assertEquals(2L, newChildA.priority)
            assertEquals(0L, newGrandA.priority, "子任务历史优先级 1 归一化到 0 后复制")
            assertEquals(beforeSubs.first { it.title == "阶段A" }.sort, newRootA.sort)
            assertEquals(beforeSubs.first { it.title == "子A1" }.sort, newChildA.sort)

            // 已排期：只复制存活提醒的 minutes，全部新 UUID v4、snooze 清空
            val copiedReminders = activeReminders(db, copyId)
            assertEquals(listOf(15L, 60L), copiedReminders.map { it.minutes })
            assertTrue(copiedReminders.all { it.snooze == null })
            assertTrue(copiedReminders.all { isValidUuidV4(it.uuid) })
            val oldRemUuids = beforeReminders.map { it.uuid }.toSet()
            assertTrue(copiedReminders.none { it.uuid in oldRemUuids })
            assertEquals(copiedReminders.size, copiedReminders.map { it.uuid }.toSet().size)
            assertEquals(duplicateAt, copiedReminders.last().updated_at)

            // 未排期（due == null）不复制提醒
            val unscheduled = insertTask(db, "待规划", null, uuid = "unsched-duplicate")
            insertReminder(db, unscheduled, minutes = 15, uuid = "unsched-rem")
            val unschedCopyId = TaskActions.duplicateTask(db, unscheduled, duplicateAt + 1_000L, " (副本2)")
            assertNotNull(unschedCopyId)
            val unschedCopy = task(db, unschedCopyId)
            assertEquals("待规划 (副本2)", unschedCopy.title)
            assertNull(unschedCopy.due)
            assertNull(unschedCopy.end)
            assertEquals(0L, unschedCopy.sort)
            assertTrue(activeReminders(db, unschedCopyId).isEmpty())

            // 已删原任务不复制
            val deleted = insertTask(db, "已删", due)
            softDeleteTask(db, deleted)
            assertNull(TaskActions.duplicateTask(db, deleted, duplicateAt))
        } finally {
            db.driver.close()
        }
    }

    @Test fun datedCopyAndReminderBatchRespectScheduleAndCompletion() {
        val db = newDb()
        try {
            val id = insertTask(db, "会议", baseNow, baseNow + 1_800_000)
            val unscheduled = insertTask(db, "待排期", null)
            val done = insertTask(db, "已完成", baseNow)
            val deleted = insertTask(db, "已删除", baseNow)
            markDone(db, done, baseNow)
            softDeleteTask(db, deleted)
            Reminds.replace(db, id, listOf(30), baseNow)
            val date = LocalDate(2026, 12, 18)
            val copy = assertNotNull(TaskActions.duplicateTask(db, id, baseNow, targetDate = date, zone = zone))
            assertEquals(ms(date, 10, 0), task(db, copy).due)
            assertEquals(ms(date, 10, 30), task(db, copy).end)
            assertEquals(baseNow, task(db, id).due)
            assertEquals(listOf(30), Reminds.load(db, copy))
            val ids = setOf(id, copy, done, deleted, unscheduled)
            assertEquals(2, TaskActions.replaceScheduledReminders(db, ids, listOf(5), baseNow + 1))
            assertEquals(0, TaskActions.replaceScheduledReminders(db, ids, listOf(5), baseNow + 2))
            for (skipped in listOf(unscheduled, done, deleted)) assertTrue(Reminds.load(db, skipped).isEmpty())
            assertEquals(2, TaskActions.replaceScheduledReminders(db, ids, emptyList(), baseNow + 3))
        } finally {
            db.driver.close()
        }
    }
}
