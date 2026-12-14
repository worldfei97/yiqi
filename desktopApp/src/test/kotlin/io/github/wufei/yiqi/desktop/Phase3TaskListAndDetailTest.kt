@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class Phase3TaskListAndDetailTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = LocalDateTime(2026, 12, 15, 10, 0).toInstant(zone).toEpochMilliseconds()

    private fun sub(
        key: String,
        title: String = key,
        parent: String? = null,
        done: Boolean = false,
        priority: Long = 0L,
    ) = SubDraft(key = key, title = title, parentKey = parent, done = done, priority = priority)

    private fun withDb(block: (Db) -> Unit) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            block(db)
        } finally {
            driver.close()
        }
    }

    private fun insertTask(
        db: Db,
        title: String,
        uuid: String,
        due: Long?,
        end: Long? = null,
        done: Boolean = false,
    ): Long {
        db.yiqi.tasksQueries.insertOneOff(title, "", 0L, 0L, now, due, end, null, uuid, now)
        val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
        if (done) db.yiqi.tasksQueries.markCompleted(now, now, id)
        return id
    }

    @Test
    fun moveDraftSubSiblingSwapsWithinSameParentAndStaysBoundarySafe() {
        val root = listOf(sub("a"), sub("b"), sub("c"))
        assertEquals(listOf("b", "a", "c"), moveDraftSubSibling(root, "b", up = true).map { it.key })
        assertEquals(listOf("a", "c", "b"), moveDraftSubSibling(root, "b", up = false).map { it.key })
        assertEquals(listOf("a", "b", "c"), moveDraftSubSibling(root, "a", up = true).map { it.key })
        assertEquals(listOf("a", "b", "c"), moveDraftSubSibling(root, "c", up = false).map { it.key })
        assertEquals(root, moveDraftSubSibling(root, "missing", up = true))

        val tree = listOf(
            sub("a"),
            sub("a1", parent = "a"),
            sub("a2", parent = "a"),
            sub("b"),
            sub("b1", parent = "b"),
        )
        val movedChildUp = moveDraftSubSibling(tree, "a2", up = true)
        assertEquals(listOf("a", "a2", "a1", "b", "b1"), movedChildUp.map { it.key })
        assertEquals("a", movedChildUp.first { it.key == "a2" }.parentKey)
        assertEquals("a", movedChildUp.first { it.key == "a1" }.parentKey)

        // 子级下移 / 首项上移 / 末项下移都不跨父节点
        assertEquals(listOf("a", "a1", "a2", "b", "b1"), moveDraftSubSibling(tree, "a2", up = false).map { it.key })
        assertEquals(listOf("a", "a1", "a2", "b", "b1"), moveDraftSubSibling(tree, "a1", up = true).map { it.key })
        assertEquals(listOf("a", "a1", "a2", "b", "b1"), moveDraftSubSibling(tree, "b1", up = false).map { it.key })

        // 根级交换时连同各自子树整体移动，不改变 parentKey
        val rootsSwapped = moveDraftSubSibling(tree, "b", up = true)
        assertEquals(listOf("b", "b1", "a", "a1", "a2"), rootsSwapped.map { it.key })
        assertNull(rootsSwapped.first { it.key == "b" }.parentKey)
        assertNull(rootsSwapped.first { it.key == "a" }.parentKey)
        assertEquals("b", rootsSwapped.first { it.key == "b1" }.parentKey)
    }

    @Test
    fun indentDraftSubAttachesToPreviousSiblingAsLastChildWithoutCycle() {
        val subs = listOf(
            sub("a"),
            sub("b"),
            sub("b1", parent = "b"),
            sub("b2", parent = "b1"),
            sub("c"),
        )
        val indented = indentDraftSub(subs, "b")
        val b = indented.first { it.key == "b" }
        assertEquals("a", b.parentKey)
        // 原有后代层级完整保留
        assertEquals("b", indented.first { it.key == "b1" }.parentKey)
        assertEquals("b1", indented.first { it.key == "b2" }.parentKey)
        assertEquals(listOf("a", "b", "b1", "b2", "c"), indented.map { it.key })

        // 首条根级子任务不可再缩进
        assertEquals(subs, indentDraftSub(subs, "a"))

        // 再次缩进 c：挂到根级前一个兄弟 a 的末尾子节点，不产生环
        val indentedAgain = indentDraftSub(indented, "c")
        assertEquals("a", indentedAgain.first { it.key == "c" }.parentKey)
        val aChildren = orderedDraftTree(indentedAgain)
            .filter { it.second == 1 && it.first.parentKey == "a" }
            .map { it.first.key }
        assertEquals(listOf("b", "c"), aChildren)
        for (item in indentedAgain) {
            var cursor: String? = item.key
            val seen = HashSet<String>()
            while (cursor != null) {
                assertTrue(seen.add(cursor), "parent chain of ${item.key} must be acyclic")
                cursor = indentedAgain.firstOrNull { it.key == cursor }?.parentKey
            }
        }
    }

    @Test
    fun outdentDraftSubPromotesLevelsAndKeepsRootsUnchanged() {
        val subs = listOf(
            sub("root"),
            sub("lvl2", parent = "root"),
            sub("lvl3", parent = "lvl2"),
            sub("lvl3b", parent = "lvl2"),
        )
        // 三级提升到二级（父节点变为原父节点的 parentKey）
        val promoted3 = outdentDraftSub(subs, "lvl3")
        assertEquals("root", promoted3.first { it.key == "lvl3" }.parentKey)
        assertEquals("lvl2", promoted3.first { it.key == "lvl3b" }.parentKey)

        // 二级提升到一级
        val promoted2 = outdentDraftSub(subs, "lvl2")
        assertNull(promoted2.first { it.key == "lvl2" }.parentKey)
        assertEquals("lvl2", promoted2.first { it.key == "lvl3" }.parentKey)

        // 已是一级保持不变
        val rootUnchanged = outdentDraftSub(subs, "root")
        assertEquals(subs, rootUnchanged)
        assertNull(rootUnchanged.first { it.key == "root" }.parentKey)
    }

    @Test
    fun formatReminderSummaryAndDensityRowHeightMappingAreExact() {
        assertNull(formatReminderSummary(emptyList()))
        assertEquals("准点提醒", formatReminderSummary(listOf(0)))
        assertEquals("提前15分钟提醒", formatReminderSummary(listOf(15)))
        assertEquals("提前1小时提醒", formatReminderSummary(listOf(60)))
        assertEquals("提前1天提醒", formatReminderSummary(listOf(1440)))
        assertEquals("提前15分钟 · 提前1小时提醒", formatReminderSummary(listOf(60, 15, 15)))
        assertTrue(formatReminderSummary(listOf(15, 30))!!.contains("提前15分钟"))
        assertTrue(formatReminderSummary(listOf(15, 30))!!.contains("提前30分钟"))

        assertEquals(DesignTokens.comfortableRowMinHeight, taskRowMinHeight(TaskListDensity.COMFORTABLE))
        assertEquals(DesignTokens.compactRowMinHeight, taskRowMinHeight(TaskListDensity.COMPACT))
        assertEquals(DesignTokens.compactItemGap, taskListItemGap(TaskListDensity.COMPACT))
        assertTrue(taskRowMinHeight(TaskListDensity.COMFORTABLE).value in 52f..60f)
        assertTrue(taskRowMinHeight(TaskListDensity.COMPACT).value in 38f..44f)
        assertEquals("舒适", TaskListDensity.COMFORTABLE.label)
        assertEquals("紧凑", TaskListDensity.COMPACT.label)
    }

    @Test
    fun isTaskDoneFlagTreatsNullAndZeroAsNotDone() {
        assertEquals(false, isTaskDoneFlag(null))
        assertEquals(false, isTaskDoneFlag(0L))
        assertEquals(true, isTaskDoneFlag(1L))
    }

    @Test
    fun weekViewMatchesTaskGrouperAndKeepsFarTasksInPlan() {
        val day = 24 * 60 * 60 * 1000L
        fun at(dayOffset: Int, hour: Int = 9): Long =
            LocalDateTime(2026, 12, 15 + dayOffset, hour, 0).toInstant(zone).toEpochMilliseconds()

        withDb { db ->
            val overdue = insertTask(db, "今日逾期", "w-overdue", at(-1))
            val today = insertTask(db, "今天", "w-today", at(0, 11))
            val tomorrow = insertTask(db, "明天", "w-tomorrow", at(1))
            val dayAfter = insertTask(db, "后天", "w-day-after", at(2))
            val futureSix = insertTask(db, "第六天", "w-six", at(6))
            val beyondWeek = insertTask(db, "一周后", "w-seven", at(7))
            val farPlan = insertTask(db, "更远期", "w-far", at(9))
            val doneToday = insertTask(db, "已完成", "w-done", at(0), done = true)
            // 跨天结束时间以 end 为准
            val spanEnd = insertTask(db, "跨天时段", "w-span", at(0, 22), end = at(1, 2))

            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            val weekGroups = TaskGrouper.group(tasks, "week", zone, now)
            val weekIds = weekGroups.flatMap { it.second }.map { it._id }
            assertTrue(weekIds.containsAll(listOf(overdue, today, tomorrow, dayAfter, futureSix, spanEnd)))
            assertFalse(beyondWeek in weekIds)
            assertFalse(farPlan in weekIds)
            assertFalse(doneToday in weekIds)

            val weekByName = weekGroups.toMap()
            assertTrue(weekByName["逾期"].orEmpty().any { it._id == overdue })
            assertTrue(weekByName["今天"].orEmpty().any { it._id == today })
            assertTrue(weekByName["明天"].orEmpty().any { it._id == tomorrow })
            assertTrue(weekByName["未来 7 天"].orEmpty().any { it._id == dayAfter })
            assertTrue(weekByName["未来 7 天"].orEmpty().any { it._id == futureSix })
            assertTrue(weekByName["未来 7 天"].orEmpty().none { it._id == beyondWeek })

            // 更远期任务进入计划视图而不进入 week
            val planGroups = TaskGrouper.group(tasks, "plan", zone, now)
            val planIds = planGroups.flatMap { it.second }.map { it._id }
            assertTrue(beyondWeek in planIds)
            assertTrue(farPlan in planIds)
            assertFalse(today in planIds)
            assertFalse(overdue in planIds)

            assertEquals(weekIds.size, TaskGrouper.counts(tasks, zone, now)["week"])
            assertEquals("未来 7 天", taskListPageTitle("week"))
            assertEquals("未来 7 天还没有待办", taskListEmptyText("week", ""))
            assertEquals("没有匹配的待办", taskListEmptyText("week", "关键词"))
            assertTrue(day > 0 && at(0) >= now - day)
        }
    }

    @Test
    fun relatedNotesMatchAliveRecordsByTitleTokensOrProjectName() {
        withDb { db ->
            listOf(
                "装修预算清单" to "客户预算明细",
                "客户预算方案" to "报价单",
                "周末采购" to "家庭装修材料",
                "无关记事" to "其他内容",
            ).forEachIndexed { idx, (title, body) ->
                db.yiqi.notesQueries.insertNote(
                    null, title, body, null, now + idx, now + idx, "note-$idx", now + idx,
                )
            }
            val deletedId = db.yiqi.notesQueries.selectAllNotes().executeAsList()
                .first { it.title == "客户预算方案" }._id
            db.yiqi.notesQueries.softDeleteNote(now + 100, now + 100, deletedId)
            val notes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            val matched = matchRelatedNotes(notes, "提交客户预算", "家庭装修")
            assertTrue(matched.any { it.title == "装修预算清单" })
            assertTrue(matched.any { it.title == "周末采购" })
            assertFalse(matched.any { it.title == "客户预算方案" }) // 已删除不参与
            assertFalse(matched.any { it.title == "无关记事" })
            assertTrue(matched.size <= 5)
        }
    }

    @Test
    fun relatedNotesDoNotMatchOnSingleCjkBigramAcrossStopChar() {
        withDb { db ->
            listOf(
                "Windows 客户端重构设计方案" to "三栏布局与导航说明",
                "2026 年度阅读清单" to "非虚构与一本技术书籍",
            ).forEachIndexed { idx, (title, body) ->
                db.yiqi.notesQueries.insertNote(
                    null, title, body, null, now + idx, now + idx, "note-o1-$idx", now + idx,
                )
            }
            val notes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            val matched = matchRelatedNotes(
                notes,
                "完成 Phase 3 三栏自适应界面重构与全分辨率对比度深度走查验证任务",
                "Windows 客户端重构",
            )
            assertTrue(matched.any { it.title == "Windows 客户端重构设计方案" })
            assertFalse(matched.any { it.title == "2026 年度阅读清单" })
        }
    }
}
