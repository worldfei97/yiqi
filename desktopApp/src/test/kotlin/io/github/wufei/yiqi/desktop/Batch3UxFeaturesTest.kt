@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Batch3UxFeaturesTest {

    private val zone = TimeZone.of("Asia/Shanghai")

    private fun ms(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime(year, month, day, hour, minute).toInstant(zone).toEpochMilliseconds()

    // ==================== A: 命令面板 ====================

    @Test
    fun commandPaletteQueryDetectionAndPrefixStripping() {
        assertTrue(isCommandPaletteQuery(">"))
        assertTrue(isCommandPaletteQuery("> 同步"))
        assertTrue(isCommandPaletteQuery("  >new"))
        assertTrue(isCommandPaletteQuery("＞深色"))
        assertFalse(isCommandPaletteQuery(""))
        assertFalse(isCommandPaletteQuery("会议 > 复盘"))
        assertFalse(isCommandPaletteQuery("待办"))

        assertEquals("", stripCommandPrefix(">"))
        assertEquals("同步", stripCommandPrefix(">  同步  "))
        assertEquals("深色", stripCommandPrefix("  ＞ 深色"))
        assertEquals("普通词", stripCommandPrefix(" 普通词 "))
    }

    @Test
    fun commandPaletteFilteringRankingAndAvailability() {
        val commands = listOf(
            DesktopCommand("go_notes", "前往记事", "全部记事", DesktopCommandCategory.NAVIGATE, listOf("notes", "笔记")),
            DesktopCommand("new_note", "新建记事", "打开 Markdown 编辑器", DesktopCommandCategory.CREATE, listOf("note", "文档")),
            DesktopCommand("theme_dark", "切换深色主题", "夜间界面", DesktopCommandCategory.VIEW, listOf("dark", "theme")),
            DesktopCommand("sync_now", "同步", "立即同步", DesktopCommandCategory.SYNC, listOf("sync", "cloud")),
            DesktopCommand("focus", "进入记事专注模式", "隐藏导航", DesktopCommandCategory.VIEW, listOf("zen"), available = false),
        )

        // 空查询返回全部可用项，过滤掉 available=false
        val all = filterDesktopCommands(commands, "")
        assertEquals(listOf("go_notes", "new_note", "theme_dark", "sync_now"), all.map { it.id })

        // 精确标题匹配优先
        assertEquals(listOf("sync_now"), filterDesktopCommands(commands, "同步").map { it.id })

        // 多词 AND 匹配（忽略大小写）
        assertEquals(listOf("new_note"), filterDesktopCommands(commands, "MARKDOWN 记事").map { it.id })

        // 不可用命令不会出现
        assertTrue(filterDesktopCommands(commands, "zen").isEmpty())

        // 标题前缀/子串优先于副标题/关键词
        val ranked = filterDesktopCommands(
            listOf(
                DesktopCommand("sub", "打开设置", "包含记事配置", DesktopCommandCategory.NAVIGATE),
                DesktopCommand("contains", "批量导出记事", "", DesktopCommandCategory.SYNC),
                DesktopCommand("prefix", "记事本", "", DesktopCommandCategory.NAVIGATE),
                DesktopCommand("exact", "记事", "", DesktopCommandCategory.NAVIGATE),
            ),
            "记事",
        )
        assertEquals(listOf("exact", "prefix", "contains", "sub"), ranked.map { it.id })
    }

    // ==================== B: 今日概览工作台 ====================

    @Test
    fun todayOverviewSummaryRespectsFourDomainModel() {
        // 2026-12-26 是周六 (dayOfWeek=6, bit=1 shl 5 = 32)
        val today = LocalDate(2026, 12, 26)
        val yesterday = today.minus(DatePeriod(days = 1))
        val now = ms(2026, 12, 26, 10, 0)
        val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), now)
        try {
            val pid = ProjectActions.createProject(db, "项目A", color = 1L, nowMillis = now)!!
            // 待排期项目任务 (due=null)：不得计入逾期或接下来
            ProjectActions.addMainTask(db, pid, "待排期任务", due = null, nowMillis = now)

            // 昨日逾期未完成
            db.yiqi.tasksQueries.insertOneOff("昨日逾期", "", 0L, 0L, now, ms(2026, 12, 25, 9, 0), ms(2026, 12, 25, 10, 0), null, "t-overdue", now)
            // 今日已完成
            db.yiqi.tasksQueries.insertOneOff("已完成任务", "", 0L, 0L, now, ms(2026, 12, 26, 8, 0), ms(2026, 12, 26, 9, 0), null, "t-done", now)
            val doneTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-done").executeAsOne()
            TaskActions.setTasksDone(db, listOf(doneTaskId), true, now)
            // 今日已过期但未完成 (9:00 < 10:00)
            db.yiqi.tasksQueries.insertOneOff("刚才任务", "", 0L, 0L, now, ms(2026, 12, 26, 9, 0), ms(2026, 12, 26, 9, 30), null, "t-past", now)
            // 今日接下来未完成
            db.yiqi.tasksQueries.insertOneOff("午后会议", "", 2L, 0L, now, ms(2026, 12, 26, 14, 0), ms(2026, 12, 26, 15, 0), null, "t-next", now)

            // 习惯1：每日应打（未完成）
            db.yiqi.habitsQueries.insertHabit("喝水", "", 0L, 0xFF10B981L, 0L, HabitMath.FreqType.DAILY.toLong(), 0L, 2L, "杯", null, ms(2026, 12, 20, 0, 0), 0L, 0L, now, "h-daily", now)
            // 习惯2：每日应打（今日已完成，昨日未完成不应影响今日）
            db.yiqi.habitsQueries.insertHabit("早起", "", 0L, 0xFF10B981L, 1L, HabitMath.FreqType.DAILY.toLong(), 0L, 1L, "", null, ms(2026, 12, 20, 0, 0), 0L, 1L, now, "h-done", now)
            // 习惯3：仅周一 (bit 0 = 1) -> 周六休息日不应出现
            db.yiqi.habitsQueries.insertHabit("周一复盘", "", 0L, 0xFF10B981L, 0L, HabitMath.FreqType.WEEKLY_DAYS.toLong(), 1L, 1L, "", null, ms(2026, 12, 20, 0, 0), 0L, 2L, now, "h-rest", now)
            // 习惯4：已归档 -> 不应出现
            db.yiqi.habitsQueries.insertHabit("旧习惯", "", 0L, 0xFF10B981L, 0L, HabitMath.FreqType.DAILY.toLong(), 0L, 1L, "", null, ms(2026, 12, 20, 0, 0), 1L, 3L, now, "h-arch", now)

            val doneHabit = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "h-done" }
            val todayYmd = HabitMath.todayYmd(now, zone).toLong()
            val yesterdayYmd = (yesterday.year * 10000 + yesterday.month.number * 100 + yesterday.day).toLong()
            assertEquals(1, HabitCheckIn.toggleSingleOrIncrementIn(db, doneHabit, todayYmd, now))

            // 给每日计次习惯写入昨日记录，确认不串入今日
            val dailyHabit = db.yiqi.habitsQueries.selectAllHabits().executeAsList().first { it.uuid == "h-daily" }
            HabitCheckIn.setDayCountIn(db, dailyHabit, yesterdayYmd, 2, now)

            val snapshot = DesktopDataCache.loadSnapshot(db, 1L)
            val allAlive = snapshot.aliveTasks
            val summary = buildTodayOverviewSummary(allAlive, snapshot, now, zone)

            assertEquals(5, summary.totalTasks)
            assertEquals(1, summary.doneTasks)
            assertEquals(1, summary.overdueCount) // 排除 due=null 待排期任务
            assertEquals(listOf("午后会议"), summary.upcomingTasks.map { it.title })
            assertEquals(listOf("喝水", "早起"), summary.todayHabits.map { it.habit.title })
            assertEquals(1, summary.doneHabits)
            assertEquals(0, summary.todayHabits.first { it.habit.uuid == "h-daily" }.status.todayCount)
            assertFalse(summary.allTasksDone)
            assertFalse(summary.allHabitsDone)

            // 验证单次 toggle 0 -> 1 -> 0 与计次 0 -> 1 -> 2，且不影响昨日记录
            assertEquals(0, HabitCheckIn.toggleSingleOrIncrementIn(db, doneHabit, todayYmd, now + 10))
            assertEquals(1, HabitCheckIn.toggleSingleOrIncrementIn(db, dailyHabit, todayYmd, now + 20))
            assertEquals(2, HabitCheckIn.toggleSingleOrIncrementIn(db, dailyHabit, todayYmd, now + 30))
            val yLog = db.yiqi.habit_logsQueries.selectLogForDay(dailyHabit._id, yesterdayYmd).executeAsOneOrNull()
            assertEquals(2L, yLog?.count)
            val summaryAfter = buildTodayOverviewSummary(allAlive, DesktopDataCache.loadSnapshot(db, 2L), now, zone)
            assertEquals(1, summaryAfter.doneHabits)
            assertEquals(2, summaryAfter.todayHabits.first { it.habit.uuid == "h-daily" }.status.todayCount)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun findSectionHeaderLazyIndexAccountsForCollapsedGroups() {
        val sections = listOf(
            Triple("focus", 2, false),   // header=0, items=1,2
            Triple("done", 3, true),     // header=3 (collapsed -> no item rows)
            Triple("overdue", 4, false), // header=4
            Triple("today", 5, false),   // header=9
        )
        assertEquals(0, findSectionHeaderLazyIndex(sections, "focus"))
        assertEquals(4, findSectionHeaderLazyIndex(sections, "overdue"))
        assertEquals(9, findSectionHeaderLazyIndex(sections, "today"))
        assertNull(findSectionHeaderLazyIndex(sections, "missing"))
    }

    // ==================== C: 记事查找与替换 ====================

    @Test
    fun findNoteMatchesHandlesCaseOverlapAndMultiline() {
        assertTrue(findNoteMatches("", "abc", false).isEmpty())
        assertTrue(findNoteMatches("abc", "", false).isEmpty())

        // 非重叠匹配：aaaa 中找 aa -> [0,2), [2,4)
        assertEquals(
            listOf(NoteFindMatch(0, 2), NoteFindMatch(2, 4)),
            findNoteMatches("aaaa", "aa", matchCase = true),
        )

        // 大小写控制
        assertEquals(2, findNoteMatches("Yiqi and yiqi", "YIQI", matchCase = false).size)
        assertEquals(1, findNoteMatches("Yiqi and yiqi", "yiqi", matchCase = true).size)

        // 中文 + 多行
        val text = "第一行：意栖\n第二行：意栖桌面端"
        val matches = findNoteMatches(text, "意栖", matchCase = false)
        assertEquals(2, matches.size)
        assertEquals("意栖", text.substring(matches[0].start, matches[0].endExclusive))
        assertEquals("意栖", text.substring(matches[1].start, matches[1].endExclusive))
    }

    @Test
    fun stepMatchIndexWrapsAroundCorrectly() {
        assertEquals(-1, stepMatchIndex(0, 0, 1))
        assertEquals(0, stepMatchIndex(-1, 3, 1))
        assertEquals(2, stepMatchIndex(-1, 3, -1))
        assertEquals(0, stepMatchIndex(2, 3, 1))
        assertEquals(2, stepMatchIndex(0, 3, -1))
        assertEquals(1, stepMatchIndex(0, 3, 1))
    }

    @Test
    fun replaceMatchAtAndReplaceAllAvoidInfiniteLoop() {
        val (s1, r1) = replaceMatchAt("hello world", NoteFindMatch(0, 5), "hi")
        assertEquals("hi world", s1)
        assertEquals(0 until 2, r1)

        val (s2, r2) = replaceMatchAt("hello world", NoteFindMatch(6, 11), "意栖")
        assertEquals("hello 意栖", s2)
        assertEquals(6 until 8, r2)

        // 替换词包含查找词时，单遍替换不会死循环
        val (allText, count) = replaceAllMatches("todo: a, TODO: b", "todo", "todo_done", matchCase = false)
        assertEquals("todo_done: a, todo_done: b", allText)
        assertEquals(2, count)

        val (unchanged, zero) = replaceAllMatches("abc", "xyz", "123", matchCase = false)
        assertEquals("abc", unchanged)
        assertEquals(0, zero)
    }

    @Test
    fun estimateScrollFractionForOffsetClampsProperly() {
        assertEquals(0f, estimateScrollFractionForOffset("", 10))
        assertEquals(0f, estimateScrollFractionForOffset("单行文本", 2))
        val doc = "L0\nL1\nL2\nL3\nL4"
        assertEquals(0f, estimateScrollFractionForOffset(doc, -5))
        assertEquals(0.5f, estimateScrollFractionForOffset(doc, doc.indexOf("L2")))
        assertEquals(1f, estimateScrollFractionForOffset(doc, 999))
    }
}
