@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.Density
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Batch3RemainingUxTest {

    private val zone = TimeZone.of("Asia/Shanghai")

    private fun ms(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime(year, month, day, hour, minute).toInstant(zone).toEpochMilliseconds()

    // ==================== D: 全局速记双模式 ====================

    @Test
    fun quickCaptureTaskParserDefaultsToTodayAndPreservesExplicitTimeAndPriority() {
        val now = ms(2026, 12, 26, 10, 0)
        val today = TaskTime.localDateOf(now, zone)
        val tomorrow = today.plus(DatePeriod(days = 1))

        assertNull(parseQuickCaptureTask("   ", now, zone))

        // 不带日期/时间：普通待办必带日期，默认落今天
        val implicit = parseQuickCaptureTask("买牛奶", now, zone)
        assertNotNull(implicit)
        assertFalse(implicit.hasExplicitDateOrTime)
        assertEquals("买牛奶", implicit.title)
        assertEquals(today, TaskTime.localDateOf(implicit.dueMillis, zone))
        assertNull(implicit.endMillis)
        assertTrue(implicit.summaryLabel.contains("今天"))
        assertTrue(implicit.summaryLabel.contains("准点提醒"))

        // 带明天时段与优先级
        val explicit = parseQuickCaptureTask("明天 15:00-16:30 评审方案 !高", now, zone)
        assertNotNull(explicit)
        assertTrue(explicit.hasExplicitDateOrTime)
        assertEquals("评审方案", explicit.title)
        assertEquals(tomorrow, TaskTime.localDateOf(explicit.dueMillis, zone))
        assertEquals(ms(2026, 12, 27, 15, 0), explicit.dueMillis)
        assertEquals(ms(2026, 12, 27, 16, 30), explicit.endMillis)
        assertEquals(3L, explicit.priority)
        assertTrue(explicit.summaryLabel.contains("明天"))
        assertTrue(explicit.summaryLabel.contains("15:00–16:30"))
        assertTrue(explicit.summaryLabel.contains(Pal.priorityFullLabel(3L)))
    }

    @Test
    fun saveQuickCaptureTaskPersistsDueDatePriorityAndReminder() {
        val now = ms(2026, 12, 26, 10, 0)
        val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), now)
        try {
            val preview = checkNotNull(parseQuickCaptureTask("明天 09:30 提交报告 !中", now, zone))
            val id = saveQuickCaptureTask(db, preview, now)
            val saved = db.yiqi.tasksQueries.selectTaskById(id).executeAsOne()
            assertEquals("提交报告", saved.title)
            assertEquals(preview.dueMillis, saved.due)
            assertNotNull(saved.due)
            assertEquals(2L, saved.priority)
            val reminders = db.yiqi.remindersQueries.selectForTask(id).executeAsList()
            assertEquals(listOf(0L), reminders.map { it.minutes })
        } finally {
            db.driver.close()
        }
    }

    // ==================== E: 习惯周期统计 ====================

    @Test
    fun habitPeriodStatsRespectStartDateWeekdaysQuotaAndFutureStart() {
        val today = LocalDate(2026, 12, 26) // 周六
        val now = ms(2026, 12, 26, 12, 0)
        val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), now)
        try {
            // 1) 新建仅 3 天的每日习惯（start = 20261224），完成 2 天 -> 近 7/30 天分母都截断为 3 天
            db.yiqi.habitsQueries.insertHabit(
                "拉伸", "", 0L, 0xFF10B981L, 0L,
                HabitMath.FreqType.DAILY.toLong(), 0L, 1L, "", null,
                HabitMath.toYmd(today.minus(DatePeriod(days = 2))).toLong(),
                0L, 0L, now, "h-new", now,
            )
            val hNew = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "h-new" }
            HabitCheckIn.setDayCountIn(db, hNew, HabitMath.toYmd(today.minus(DatePeriod(days = 2))).toLong(), 1, now)
            HabitCheckIn.setDayCountIn(db, hNew, HabitMath.toYmd(today).toLong(), 1, now)
            val hNewOverview = computeHabitPeriodOverview(hNew, db.yiqi.habit_logsQueries.selectLogsForHabit(hNew._id).executeAsList(), today)
            assertEquals(2, hNewOverview.last7.completedDays)
            assertEquals(3, hNewOverview.last7.scheduledDays)
            assertEquals(3, hNewOverview.last30.scheduledDays)
            assertTrue(hNewOverview.last7.rate in 0.66f..0.67f)

            // 2) 周指定日习惯：仅周一 (bit 0 = 1)，14 天前开始 -> 近 7 天仅 1 个应打日
            val twoWeeksAgo = today.minus(DatePeriod(days = 13))
            db.yiqi.habitsQueries.insertHabit(
                "周一复盘", "", 0L, 0xFF10B981L, 0L,
                HabitMath.FreqType.WEEKLY_DAYS.toLong(), 1L, 1L, "", null,
                HabitMath.toYmd(twoWeeksAgo).toLong(),
                0L, 1L, now, "h-wd", now,
            )
            val hWd = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "h-wd" }
            val mondayInWindow = LocalDate(2026, 12, 21)
            HabitCheckIn.setDayCountIn(db, hWd, HabitMath.toYmd(mondayInWindow).toLong(), 1, now)
            val wdRate = computeHabitWindowRate(hWd, db.yiqi.habit_logsQueries.selectLogsForHabit(hWd._id).executeAsList(), today, 7)
            assertEquals(1, wdRate.scheduledDays)
            assertEquals(1, wdRate.completedDays)
            assertEquals(1f, wdRate.rate)

            // 3) 每周 N 次习惯（配额 3 次/周），超额打卡完成率钳制到 1f
            db.yiqi.habitsQueries.insertHabit(
                "跑步", "", 0L, 0xFF10B981L, 0L,
                HabitMath.FreqType.WEEKLY_QUOTA.toLong(), 3L, 1L, "", null,
                HabitMath.toYmd(today.minus(DatePeriod(days = 6))).toLong(),
                0L, 2L, now, "h-q", now,
            )
            val hQ = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "h-q" }
            for (d in 0..4) {
                HabitCheckIn.setDayCountIn(db, hQ, HabitMath.toYmd(today.minus(DatePeriod(days = d))).toLong(), 1, now)
            }
            val qOverview = computeHabitPeriodOverview(hQ, db.yiqi.habit_logsQueries.selectLogsForHabit(hQ._id).executeAsList(), today)
            assertTrue(qOverview.isWeeklyQuota)
            assertEquals(3, qOverview.last7.scheduledDays)
            assertEquals(1f, qOverview.last7.rate)

            // 4) 尚未开始的习惯：0/0 且 rate=0
            db.yiqi.habitsQueries.insertHabit(
                "未来计划", "", 0L, 0xFF10B981L, 0L,
                HabitMath.FreqType.DAILY.toLong(), 0L, 1L, "", null,
                HabitMath.toYmd(today.plus(DatePeriod(days = 2))).toLong(),
                0L, 3L, now, "h-future", now,
            )
            val hFuture = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "h-future" }
            val futureRate = computeHabitWindowRate(hFuture, emptyList(), today, 7)
            assertEquals(0, futureRate.scheduledDays)
            assertEquals(0f, futureRate.rate)
        } finally {
            db.driver.close()
        }
    }

    // ==================== F: 回收站跨域筛选与批量操作 ====================

    @Test
    fun trashFilterRestoreAndPurgeRespectProjectTaskSafety() {
        val now = ms(2026, 12, 26, 11, 0)
        val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), now)
        try {
            // 造数据：想法（带附件）、项目（带主任务并同批删除）、独立待办、习惯、记事
            val ideaId = checkNotNull(
                IdeaActions.createIdea(
                    db,
                    "灵感关键词",
                    listOf(IdeaActions.IdeaAttachmentInput("idea_att.png", "image/png", 12L, 0L, "sha-idea")),
                    now,
                ),
            )
            IdeaActions.softDeleteIdea(db, ideaId, now + 10)

            val projId = ProjectActions.createProject(db, "废弃项目", color = 1L, nowMillis = now)!!
            val projTaskId = ProjectActions.addMainTask(db, projId, "项目任务关键词", due = null, nowMillis = now)!!
            ProjectActions.deleteProject(db, projId, deleteTasks = true, nowMillis = now + 20)

            db.yiqi.habitsQueries.insertHabit("旧习惯", "", 0L, 0xFF10B981L, 0L, 1L, 0L, 1L, "", null, 20261201L, 0L, 0L, now, "h-trash", now)
            val habitId = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "h-trash" }._id
            db.yiqi.habitsQueries.softDeleteHabit(now + 30, now + 30, habitId)

            db.yiqi.listsQueries.insertList("默认", 0xFF4778E8L, 0L, 1L, "list-t", now)
            val listId = db.yiqi.listsQueries.selectAllLists().executeAsList().first()._id
            db.yiqi.notesQueries.insertNote(listId, "旧记事", "正文含关键词", null, now, now, "n-trash", now)
            val noteId = db.yiqi.notesQueries.selectAllNotes().executeAsList().first { it.uuid == "n-trash" }._id
            db.yiqi.notesQueries.softDeleteNote(now + 40, now + 40, noteId)

            val items = listOf(
                UnifiedTrashItem(TrashItemKey(TrashDomain.IDEA, ideaId), "灵感关键词", "灵感关键词", now + 10, DomainKind.IDEA),
                UnifiedTrashItem(TrashItemKey(TrashDomain.PROJECT, projId), "废弃项目", "废弃项目", now + 20, DomainKind.TASK),
                UnifiedTrashItem(TrashItemKey(TrashDomain.TASK, projTaskId), "项目任务关键词", "项目任务关键词", now + 20, DomainKind.TASK),
                UnifiedTrashItem(TrashItemKey(TrashDomain.HABIT, habitId), "旧习惯", "旧习惯", now + 30, DomainKind.HABIT),
                UnifiedTrashItem(TrashItemKey(TrashDomain.NOTE, noteId), "旧记事", "旧记事 正文含关键词", now + 40, DomainKind.NOTE),
            )

            // ALL 跨域倒序 + 关键词过滤
            val allFiltered = filterTrashItems(items, TrashDomain.ALL, "")
            assertEquals(listOf(TrashDomain.NOTE, TrashDomain.HABIT, TrashDomain.PROJECT, TrashDomain.TASK, TrashDomain.IDEA), allFiltered.map { it.key.domain })
            assertEquals(listOf(TrashDomain.NOTE, TrashDomain.TASK, TrashDomain.IDEA), filterTrashItems(items, TrashDomain.ALL, "关键词").map { it.key.domain })
            assertEquals(listOf(TrashDomain.HABIT), filterTrashItems(items, TrashDomain.HABIT, "").map { it.key.domain })

            // 批量恢复项目（不带回同批任务）+ 想法 + 习惯
            val restored1 = restoreTrashItemsBatch(
                db,
                listOf(
                    TrashItemKey(TrashDomain.IDEA, ideaId),
                    TrashItemKey(TrashDomain.PROJECT, projId),
                    TrashItemKey(TrashDomain.HABIT, habitId),
                ),
                restoreCoDeletedProjectTasks = false,
                nowMillis = now + 100,
            )
            assertEquals(3, restored1)
            assertEquals(0L, db.yiqi.ideasQueries.selectAllIdeas().executeAsList().first { it._id == ideaId }.deleted)
            assertTrue(db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().all { it.deleted == 0L })
            assertEquals(0L, db.yiqi.projectsQueries.selectProjectById(projId).executeAsOne().deleted)
            assertTrue(db.yiqi.tasksQueries.selectTaskById(projTaskId).executeAsOne().deleted != 0L) // 同批任务未被自动带回
            assertEquals(0L, db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne().deleted)

            // 验证独立新项目的 restoreCoDeletedProjectTasks = true 能准确带回同批删除任务
            val proj2Id = ProjectActions.createProject(db, "同批项目", color = 2L, nowMillis = now + 110)!!
            val proj2TaskId = ProjectActions.addMainTask(db, proj2Id, "同批任务", due = null, nowMillis = now + 110)!!
            ProjectActions.deleteProject(db, proj2Id, deleteTasks = true, nowMillis = now + 120)
            restoreTrashItemsBatch(db, listOf(TrashItemKey(TrashDomain.PROJECT, proj2Id)), restoreCoDeletedProjectTasks = true, nowMillis = now + 130)
            assertEquals(0L, db.yiqi.projectsQueries.selectProjectById(proj2Id).executeAsOne().deleted)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(proj2TaskId).executeAsOne().deleted)

            // 重新软删想法 & 项目（保留任务在回收站），验证硬删收集附件且不误删项目任务
            IdeaActions.softDeleteIdea(db, ideaId, now + 150)
            ProjectActions.deleteProject(db, projId, deleteTasks = true, nowMillis = now + 150)
            val purgeRes = purgeTrashItemsBatch(
                db,
                listOf(
                    TrashItemKey(TrashDomain.IDEA, ideaId),
                    TrashItemKey(TrashDomain.PROJECT, projId),
                    TrashItemKey(TrashDomain.NOTE, noteId),
                ),
            )
            assertEquals(3, purgeRes.purgedCount)
            assertTrue("idea_att.png" in purgeRes.candidateMediaPaths)
            assertNull(db.yiqi.projectsQueries.selectProjectById(projId).executeAsOneOrNull())
            // 严守：硬删项目绝不静默删掉项目关联待办
            assertNotNull(db.yiqi.tasksQueries.selectTaskById(projTaskId).executeAsOneOrNull())
            assertTrue(db.yiqi.notesQueries.selectAllNotes().executeAsList().none { it._id == noteId })
        } finally {
            db.driver.close()
        }
    }

    // ==================== G: 快捷键速查与待办单键排期 ====================

    @Test
    fun shortcutRegistryAndOverlayTriggerWorkAsExpected() {
        val entries = buildDesktopShortcuts("Ctrl + Alt + Y")
        assertTrue(entries.isNotEmpty())
        assertTrue(entries.all { it.action.isNotBlank() && it.keys.isNotBlank() })
        assertEquals(ShortcutGroup.entries.toSet(), entries.map { it.group }.toSet())
        assertTrue(entries.any { it.keys.contains("Ctrl + /") })
        assertTrue(entries.any { it.keys == "T / M" })
        assertTrue(entries.any { it.keys.contains("1 / 2 / 3") })
        assertTrue(entries.any { it.keys.contains("Ctrl + F / Ctrl + H") })
        assertTrue(entries.any { it.keys == "Ctrl + K" })

        assertTrue(isShortcutOverlayTrigger(Key.Slash, ctrl = true, shift = false, alt = false))
        assertTrue(isShortcutOverlayTrigger(Key.Slash, ctrl = false, shift = true, alt = false))
        assertTrue(isShortcutOverlayTrigger(Key.Unknown, ctrl = false, shift = false, alt = false, utf16CodePoint = '?'.code))
        assertTrue(isShortcutOverlayTrigger(Key.Unknown, ctrl = false, shift = false, alt = false, utf16CodePoint = '？'.code))
        assertFalse(isShortcutOverlayTrigger(Key.Slash, ctrl = false, shift = false, alt = false))
        assertFalse(isShortcutOverlayTrigger(Key.Slash, ctrl = true, shift = false, alt = true))
        assertFalse(isShortcutOverlayTrigger(Key.A, ctrl = false, shift = false, alt = false))
    }

    @Test
    fun taskSingleKeyScheduleAndPriorityShortcutsRespectGuards() {
        assertEquals(TaskListShortcut.RESCHEDULE_TODAY, resolveTaskListShortcut(Key.T, focusedTaskId = 1L))
        assertEquals(TaskListShortcut.RESCHEDULE_TOMORROW, resolveTaskListShortcut(Key.M, selectedIds = setOf(2L)))
        assertEquals(TaskListShortcut.PRIORITY_HIGH, resolveTaskListShortcut(Key.One, focusedTaskId = 1L))
        assertEquals(TaskListShortcut.PRIORITY_MEDIUM, resolveTaskListShortcut(Key.Two, focusedTaskId = 1L))
        assertEquals(TaskListShortcut.PRIORITY_LOW, resolveTaskListShortcut(Key.Three, focusedTaskId = 1L))
        assertEquals(TaskListShortcut.PRIORITY_NONE, resolveTaskListShortcut(Key.Zero, focusedTaskId = 1L))

        // 无目标 / 输入框聚焦 / IME 组合 / 抽屉 / 弹窗 / 修饰键 必须让路
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(Key.T))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(Key.T, focusedTaskId = 1L, textInputFocused = true))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(Key.M, focusedTaskId = 1L, imeComposing = true))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(Key.One, focusedTaskId = 1L, hasDrawerOpen = true))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(Key.Two, focusedTaskId = 1L, hasModalOpen = true))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(Key.One, ctrl = true, focusedTaskId = 1L))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(Key.T, shift = true, focusedTaskId = 1L))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(Key.M, alt = true, focusedTaskId = 1L))
    }

    // ==================== 离屏渲染冒烟测试 ====================

    @Test
    fun offscreenRenderBatch3Components() {
        val now = System.currentTimeMillis()
        val today = TaskTime.localDateOf(now, desktopZone)
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val prevDbInitialized = runCatching { DesktopApp.db }.getOrNull()
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            DesktopApp.db = db

            // 1) 待办：逾期 + 已完成 + 未来今日
            db.yiqi.tasksQueries.insertOneOff("逾期任务", "", 3L, 0L, now, now - 86_400_000L, null, null, "b3-ov", now)
            db.yiqi.tasksQueries.insertOneOff("已完成任务", "", 0L, 0L, now, now - 60_000L, null, null, "b3-dn", now)
            val doneId = db.yiqi.tasksQueries.selectTaskIdByUuid("b3-dn").executeAsOne()
            TaskActions.setTasksDone(db, listOf(doneId), true, now)
            db.yiqi.tasksQueries.insertOneOff("稍后任务", "", 2L, 0L, now, now + 3_600_000L, null, null, "b3-up", now)

            // 2) 习惯：每日单次 + 每日计次（含打卡记录）
            val startYmd = HabitMath.toYmd(today.minus(DatePeriod(days = 5))).toLong()
            db.yiqi.habitsQueries.insertHabit("晨跑", "", 0L, 0xFF10B981L, 1L, HabitMath.FreqType.DAILY.toLong(), 0L, 1L, "", null, startYmd, 0L, 0L, now, "b3-h1", now)
            db.yiqi.habitsQueries.insertHabit("喝水", "", 0L, 0xFF38BDF8L, 0L, HabitMath.FreqType.DAILY.toLong(), 0L, 8L, "杯", null, startYmd, 0L, 1L, now, "b3-h2", now)
            val h1 = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "b3-h1" }
            val h2 = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "b3-h2" }
            HabitCheckIn.setDayCountIn(db, h1, HabitMath.toYmd(today).toLong(), 1, now)
            HabitCheckIn.setDayCountIn(db, h2, HabitMath.toYmd(today).toLong(), 3, now)

            // 3) 记事 & 软删跨域回收站条目
            db.yiqi.listsQueries.insertList("工作", 0xFF4778E8L, 0L, 1L, "b3-list", now)
            val listId = db.yiqi.listsQueries.selectAllLists().executeAsList().first()._id
            db.yiqi.notesQueries.insertNote(listId, "测试记事", "# 标题\n这是一段用于查找与替换测试的正文。\n意栖桌面端。", null, now, now, "b3-note", now)
            val noteId = db.yiqi.notesQueries.selectAllNotes().executeAsList().first { it.uuid == "b3-note" }._id

            val ideaDelId = checkNotNull(IdeaActions.createIdea(db, "已删灵感", emptyList(), now))
            IdeaActions.softDeleteIdea(db, ideaDelId, now + 1)
            db.yiqi.tasksQueries.insertOneOff("已删待办", "", 1L, 0L, now, now, null, null, "b3-tdel", now)
            val taskDelId = db.yiqi.tasksQueries.selectTaskIdByUuid("b3-tdel").executeAsOne()
            TaskActions.softDeleteTasks(db, listOf(taskDelId), now + 2)
            val projDelId = ProjectActions.createProject(db, "已删项目", color = 1L, nowMillis = now)!!
            ProjectActions.deleteProject(db, projDelId, deleteTasks = true, nowMillis = now + 3)
            db.yiqi.habitsQueries.insertHabit("已删习惯", "", 0L, 0xFF10B981L, 0L, 1L, 0L, 1L, "", null, startYmd, 0L, 2L, now, "b3-hdel", now)
            val habitDelId = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "b3-hdel" }._id
            db.yiqi.habitsQueries.softDeleteHabit(now + 4, now + 4, habitDelId)
            db.yiqi.notesQueries.insertNote(listId, "已删记事", "正文", null, now, now, "b3-ndel", now)
            val noteDelId = db.yiqi.notesQueries.selectAllNotes().executeAsList().first { it.uuid == "b3-ndel" }._id
            db.yiqi.notesQueries.softDeleteNote(now + 5, now + 5, noteDelId)

            DesktopApp.bump()
            val version = DesktopApp.dataVersion.value
            val snap = DesktopDataCache.loadSnapshot(db, version)

            fun renderOnce(w: Int, h: Int, dark: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) {
                val scene = ImageComposeScene(
                    width = w,
                    height = h,
                    density = Density(1f),
                    coroutineContext = Dispatchers.Unconfined,
                ) {
                    MaterialTheme(colorScheme = Pal.colorScheme(dark)) { content() }
                }
                try {
                    scene.render(1_000_000_000L).close()
                    scene.render(1_200_000_000L).close()
                } finally {
                    scene.close()
                }
            }

            for (dark in listOf(false, true)) {
                renderOnce(326, 680, dark) {
                    TodayOverview(
                        tasks = snap.aliveTasks,
                        snapshot = snap,
                        onTask = {},
                        onHabit = {},
                        onCalendar = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                renderOnce(420, 720, dark) {
                    HabitDetailDialog(
                        dark = dark,
                        habitId = h2._id,
                        onEdit = {},
                        onClose = {},
                        drawer = true,
                    )
                }
                renderOnce(900, 680, dark) {
                    TrashPane(version = version)
                }
                renderOnce(780, 680, dark) {
                    NoteEditorPanel(
                        noteId = noteId,
                        defaultListId = listId,
                        embedded = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        } finally {
            if (prevDbInitialized != null) {
                DesktopApp.db = prevDbInitialized
            }
            driver.close()
        }
    }
}
