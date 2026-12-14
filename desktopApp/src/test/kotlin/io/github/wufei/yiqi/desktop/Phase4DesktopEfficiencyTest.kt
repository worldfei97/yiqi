@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.ui.input.key.Key
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.CompletionFilter
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.core.TaskFilterSpec
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/**
 * Phase 4 桌面端执行效率纯逻辑回归：
 * 全部使用纯函数与 IN_MEMORY SQLite，绝不读取或写入真实 %APPDATA%\yiqi 下的任何文件。
 */
class Phase4DesktopEfficiencyTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = LocalDateTime(2026, 12, 15, 10, 0).toInstant(zone).toEpochMilliseconds()
    private val todayIso = "2026-12-15"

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
        uuid: String,
        title: String,
        due: Long? = now,
        priority: Long = 0L,
        done: Boolean = false,
    ): Long {
        db.yiqi.tasksQueries.insertOneOff(title, "", priority, 0L, now, due, null, null, uuid, now)
        val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
        if (done) db.yiqi.tasksQueries.markCompleted(now, now, id)
        return id
    }

    private fun taskById(db: Db, id: Long): Tasks =
        db.yiqi.tasksQueries.selectTaskById(id).executeAsOne()

    // ------------------------------------------------------------------
    // 1. TodayFocusStore：上限 3 / 重复点击移除 / 跨天清空 / 序列化
    // ------------------------------------------------------------------

    @Test
    fun todayFocusStoreCapsAtThreeAndTogglesRemoval() {
        var ids = emptyList<Long>()
        fun toggle(id: Long): ToggleFocusResult {
            val (next, result) = TodayFocusStore.toggle(ids, id)
            ids = next
            return result
        }
        assertEquals(ToggleFocusResult.ADDED, toggle(1L))
        assertEquals(ToggleFocusResult.ADDED, toggle(2L))
        assertEquals(ToggleFocusResult.ADDED, toggle(3L))
        assertEquals(listOf(1L, 2L, 3L), ids)
        // 达到 3 项上限：拒绝新增并保持原列表顺序
        assertEquals(ToggleFocusResult.LIMIT_REACHED, toggle(4L))
        assertEquals(listOf(1L, 2L, 3L), ids)
        // 重复点击已存在的任务：从重点中移除
        assertEquals(ToggleFocusResult.REMOVED, toggle(2L))
        assertEquals(listOf(1L, 3L), ids)
        // 空出名额后可再添加
        assertEquals(ToggleFocusResult.ADDED, toggle(4L))
        assertEquals(listOf(1L, 3L, 4L), ids)
        // 自定义上限
        val (limited, r) = TodayFocusStore.toggle(listOf(7L, 8L), 9L, maxCount = 2)
        assertEquals(listOf(7L, 8L), limited)
        assertEquals(ToggleFocusResult.LIMIT_REACHED, r)

        assertEquals("1,3,4", TodayFocusStore.serialize(listOf(1L, 3L, 4L)))
        assertEquals("1,3,4", TodayFocusStore.serialize(listOf(1L, 1L, 3L, 4L, 4L)))
    }

    @Test
    fun todayFocusStoreParseClearsStaleDayAndSanitizesIds() {
        // 跨天：昨日存储的重点必须自动清空
        assertEquals(emptyList(), TodayFocusStore.parse("2026-12-14", "1,2,3", todayIso))
        assertEquals(emptyList(), TodayFocusStore.parse(null, "1,2,3", todayIso))
        // 同日：过滤非法、重复、非正数，并最多取 3 个
        assertEquals(
            listOf(5L, 9L, 2L),
            TodayFocusStore.parse(todayIso, "5, abc, -1, 0, 5, 9, 2, 8, 7", todayIso),
        )
        assertEquals(emptyList(), TodayFocusStore.parse(todayIso, null, todayIso))
        assertEquals(emptyList(), TodayFocusStore.parse(todayIso, " , bad, ", todayIso))
        assertEquals(listOf(11L), TodayFocusStore.parse(todayIso, "11", todayIso))
    }

    // ------------------------------------------------------------------
    // 2. updateSelectionOnRowClick：Ctrl 单切换 / Shift 区间 / 边界安全
    // ------------------------------------------------------------------

    @Test
    fun selectionClickSupportsCtrlToggleAndShiftRangeWithSafeBoundaries() {
        val visible = listOf(10L, 20L, 30L, 40L, 50L)

        // Ctrl+单击：切换单条并更新锚点
        var (sel, anchor) = updateSelectionOnRowClick(visible, emptySet(), null, 30L, ctrlPressed = true, shiftPressed = false)
        assertEquals(setOf(30L), sel)
        assertEquals(30L, anchor)

        val (sel2, anchor2) = updateSelectionOnRowClick(visible, sel, anchor, 50L, ctrlPressed = true, shiftPressed = false)
        assertEquals(setOf(30L, 50L), sel2)
        assertEquals(50L, anchor2)

        val (sel3, anchor3) = updateSelectionOnRowClick(visible, sel2, anchor2, 30L, ctrlPressed = true, shiftPressed = false)
        assertEquals(setOf(50L), sel3)
        assertEquals(30L, anchor3)

        // Shift+单击：从锚点 30 到 10 闭区间（含端点），逆序方向也正确
        val (rangeBack, rangeAnchor) = updateSelectionOnRowClick(visible, setOf(50L), 30L, 10L, ctrlPressed = false, shiftPressed = true)
        assertEquals(setOf(50L, 10L, 20L, 30L), rangeBack)
        assertEquals(30L, rangeAnchor)

        // Shift+单击向前扩展：保留原选中并补齐闭区间
        val (rangeForward, _) = updateSelectionOnRowClick(visible, emptySet(), 20L, 40L, ctrlPressed = false, shiftPressed = true)
        assertEquals(setOf(20L, 30L, 40L), rangeForward)

        // 普通单击（多选态）：切换单条
        val (single, singleAnchor) = updateSelectionOnRowClick(visible, setOf(10L, 30L), 10L, 30L, ctrlPressed = false, shiftPressed = false)
        assertEquals(setOf(10L), single)
        assertEquals(30L, singleAnchor)
    }

    @Test
    fun selectionClickIsSafeForInvalidAnchorOrHiddenClickedRow() {
        val visible = listOf(1L, 2L, 3L)
        // 无锚点时 Shift 退化为安全选择当前条
        val (noAnchor, newAnchor) = updateSelectionOnRowClick(visible, setOf(2L), null, 1L, ctrlPressed = false, shiftPressed = true)
        assertEquals(setOf(2L, 1L), noAnchor)
        assertEquals(1L, newAnchor)

        // 锚点不在可见列表（被筛掉）：不得越界计算区间
        val (staleAnchor, staleAnchorOut) = updateSelectionOnRowClick(visible, setOf(2L), 99L, 3L, ctrlPressed = false, shiftPressed = true)
        assertEquals(setOf(2L, 3L), staleAnchor)
        assertEquals(3L, staleAnchorOut)

        // 点击被筛掉且不可见的行：原状态原样返回
        val (hiddenClick, hiddenAnchor) = updateSelectionOnRowClick(visible, setOf(1L), 1L, 404L, ctrlPressed = true, shiftPressed = false)
        assertEquals(setOf(1L), hiddenClick)
        assertEquals(1L, hiddenAnchor)
        val (hiddenShift, hiddenShiftAnchor) = updateSelectionOnRowClick(visible, setOf(1L), 1L, 404L, ctrlPressed = false, shiftPressed = true)
        assertEquals(setOf(1L), hiddenShift)
        assertEquals(1L, hiddenShiftAnchor)

        // 空列表 / 单元素边界
        val (emptyListSel, emptyAnchor) = updateSelectionOnRowClick(emptyList(), setOf(1L), 1L, 1L, ctrlPressed = false, shiftPressed = true)
        assertEquals(setOf(1L), emptyListSel)
        assertEquals(1L, emptyAnchor)
        val (singleListSel, _) = updateSelectionOnRowClick(listOf(7L), emptySet(), 7L, 7L, ctrlPressed = false, shiftPressed = true)
        assertEquals(setOf(7L), singleListSel)
    }

    // ------------------------------------------------------------------
    // 2b. resolveWeekDropDate：未来 7 天日期分区命中（含空日 / 逾期区）
    // ------------------------------------------------------------------

    @Test
    fun resolveWeekDropDateMatchesVisibleDayHeadersIncludingEmptyDaysAndRejectsOverdue() {
        val d15 = LocalDate(2026, 12, 15)
        val d16 = LocalDate(2026, 12, 16)
        val d17 = LocalDate(2026, 12, 17)
        val d18 = LocalDate(2026, 12, 18)
        // d16 为「空日分区」：仍由分组头记录 topY，可正常命中
        // 故意乱序传入 Map，函数内部须按 y 排序
        val tops = linkedMapOf(
            d17 to 340f,
            d15 to 100f,
            d18 to 460f,
            d16 to 220f,
        )
        // 高于首个日期区（今天分组头之上，如逾期区/空白区）→ null
        assertNull(resolveWeekDropDate(tops, pointerY = 99f))
        assertNull(resolveWeekDropDate(tops, pointerY = -20f))
        // 分组头边界：topY <= pointerY 命中该日期，直到下一分区头之前
        assertEquals(d15, resolveWeekDropDate(tops, pointerY = 100f))
        assertEquals(d15, resolveWeekDropDate(tops, pointerY = 219.9f))
        assertEquals(d16, resolveWeekDropDate(tops, pointerY = 220f))
        assertEquals(d16, resolveWeekDropDate(tops, pointerY = 300f))
        assertEquals(d17, resolveWeekDropDate(tops, pointerY = 340f))
        assertEquals(d18, resolveWeekDropDate(tops, pointerY = 1000f))

        // 逾期区在其底边及上方（y <= overdueBottomY）→ 一律返回 null
        assertNull(resolveWeekDropDate(tops, pointerY = 40f, overdueBottomY = 80f))
        assertNull(resolveWeekDropDate(tops, pointerY = 80f, overdueBottomY = 80f))
        // 逾期区底边之下但仍高于首个日期区 → 仍为 null
        assertNull(resolveWeekDropDate(tops, pointerY = 90f, overdueBottomY = 80f))
        // 越过首个日期区后不受 overdueBottomY 影响
        assertEquals(d15, resolveWeekDropDate(tops, pointerY = 120f, overdueBottomY = 80f))

        // 空 Map 安全返回 null
        assertNull(resolveWeekDropDate(emptyMap(), pointerY = 100f))
    }

    // ------------------------------------------------------------------
    // 3. 筛选裁剪守卫 + 全选可见
    // ------------------------------------------------------------------

    @Test
    fun filterPrunesHiddenTasksFromVisibleIdsAndSelectionGuard() {
        withDb { db ->
            val high = insertTask(db, "fh", "高优先级任务", priority = 3L)
            val medium = insertTask(db, "fm", "中优先级任务", priority = 2L)
            val low = insertTask(db, "fl", "普通任务", priority = 0L)
            val done = insertTask(db, "fd", "已完成任务", priority = 3L, done = true)
            val all = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }

            val byPriority = TaskGrouper.filterTasks(
                all,
                TaskFilterSpec(priority = 3L, completionFilter = CompletionFilter.INCOMPLETE),
                reminderTaskIds = emptySet(),
                subtaskTaskIds = emptySet(),
            )
            val visibleIds = byPriority.map { it._id }
            assertEquals(listOf(high), visibleIds)
            assertFalse(medium in visibleIds || low in visibleIds || done in visibleIds)

            // 切换筛选前曾选中高/中/低三条；筛选变化后模拟 LaunchedEffect 守卫裁剪
            val previousSelection = setOf(high, medium, low)
            val pruned = previousSelection.intersect(visibleIds.toSet())
            assertEquals(setOf(high), pruned)
            assertFalse(medium in pruned)
            assertFalse(low in pruned)

            // 全选只返回当前筛选后真实可见的 ID 集合
            assertEquals(setOf(high), selectAllVisible(visibleIds))
            assertFalse(selectAllVisible(visibleIds).contains(medium))
            assertFalse(selectAllVisible(visibleIds).contains(done))
        }
    }

    // ------------------------------------------------------------------
    // 4. TaskUndoStack：连续压栈 / 弹出撤销 / 精确逆序还原（IN_MEMORY SQLite）
    // ------------------------------------------------------------------

    @Test
    fun undoStackPopsAndRestoresBatchActionsInReverseOrder() {
        withDb { db ->
            val id = insertTask(db, "undo-1", "撤销测试", due = now, priority = 3L)
            val stack = TaskUndoStack()

            val (u1, undoPriority) = TaskActions.setTasksPriority(db, listOf(id), 0L, now + 1)
            assertEquals(1, u1)
            stack.pushAction(undoPriority)
            assertEquals(0L, taskById(db, id).priority)

            val (u2, undoDone) = TaskActions.setTasksDone(db, listOf(id), true, now + 2)
            assertEquals(1, u2)
            stack.pushAction(undoDone)
            assertEquals(1L, taskById(db, id).done)

            val (u3, undoReschedule) = TaskActions.rescheduleTasksToDateWithUndo(
                db, listOf(id), kotlinx.datetime.LocalDate(2026, 12, 16), zone, now + 3,
            )
            assertEquals(1, u3)
            stack.pushAction(undoReschedule)
            assertTrue(taskById(db, id).due!! > now)

            val (u4, undoDelete) = TaskActions.softDeleteTasks(db, listOf(id), now + 4)
            assertEquals(1, u4)
            stack.pushAction(undoDelete)
            assertTrue(taskById(db, id).deleted != 0L)
            assertEquals(4, stack.size)
            assertTrue(stack.canUndo)

            // LIFO：删除 → 改期 → 完成 → 优先级逐层还原
            assertTrue(stack.popAndUndo(db, now + 10))
            assertEquals(0L, taskById(db, id).deleted)
            assertEquals(1L, taskById(db, id).done)
            assertEquals(0L, taskById(db, id).priority)

            assertTrue(stack.popAndUndo(db, now + 11))
            assertEquals(now, taskById(db, id).due)

            assertTrue(stack.popAndUndo(db, now + 12))
            assertEquals(0L, taskById(db, id).done)
            assertEquals(0L, taskById(db, id).priority)

            assertTrue(stack.popAndUndo(db, now + 13))
            assertEquals(3L, taskById(db, id).priority)
            assertEquals(now, taskById(db, id).due)
            assertFalse(stack.canUndo)
            assertEquals(0, stack.size)
            // 空栈弹出安全返回 false
            assertFalse(stack.popAndUndo(db, now + 14))
        }
    }

    @Test
    fun undoStackSupportsCustomUndoAndCapsAtThirtyEntries() {
        withDb { db ->
            val id = insertTask(db, "undo-2", "自定义撤销", priority = 3L)
            val stack = TaskUndoStack(maxEntries = 30)
            var customUndone = 0
            stack.pushCustom("自定义") { customUndone++ }
            assertTrue(stack.canUndo)
            assertTrue(stack.popAndUndo(db, now))
            assertEquals(1, customUndone)

            repeat(40) { index ->
                val (_, undo) = TaskActions.setTasksPriority(db, listOf(id), if (index % 2 == 0) 3L else 0L, now + 100L + index)
                stack.pushAction(undo)
            }
            assertEquals(30, stack.size)
            assertFalse(stack.canUndo.not())
            // 栈已裁到 30 条，连续弹出 30 次后为空，不会多弹
            var popped = 0
            while (stack.popAndUndo(db, now + 500L + popped)) popped++
            assertEquals(30, popped)
            assertFalse(stack.canUndo)
        }
    }

    // ------------------------------------------------------------------
    // 5. resolveTaskListShortcut：全量快捷键规则 + 文本/IME/模态让位
    // ------------------------------------------------------------------

    @Test
    fun shortcutsMapToTaskActionsWhenListHasFocus() {
        assertEquals(
            TaskListShortcut.NEW_TASK,
            resolveTaskListShortcut(key = Key.N, ctrl = true),
        )
        assertEquals(
            TaskListShortcut.UNDO,
            resolveTaskListShortcut(key = Key.Z, ctrl = true, canUndo = true),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.Z, ctrl = true, canUndo = false),
        )
        assertEquals(
            TaskListShortcut.DUPLICATE,
            resolveTaskListShortcut(key = Key.D, ctrl = true, focusedTaskId = 5L),
        )
        assertEquals(
            TaskListShortcut.DUPLICATE,
            resolveTaskListShortcut(key = Key.D, ctrl = true, selectedIds = setOf(1L, 2L)),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.D, ctrl = true),
        )
        assertEquals(
            TaskListShortcut.SELECT_ALL,
            resolveTaskListShortcut(key = Key.A, ctrl = true),
        )
        assertEquals(
            TaskListShortcut.DELETE,
            resolveTaskListShortcut(key = Key.Delete, focusedTaskId = 5L),
        )
        assertEquals(
            TaskListShortcut.DELETE,
            resolveTaskListShortcut(key = Key.Delete, selectedIds = setOf(1L, 2L)),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.Delete),
        )
        assertEquals(
            TaskListShortcut.TOGGLE_DONE,
            resolveTaskListShortcut(key = Key.Spacebar, focusedTaskId = 5L),
        )
        assertEquals(
            TaskListShortcut.TOGGLE_DONE,
            resolveTaskListShortcut(key = Key.Spacebar, selectedIds = setOf(1L)),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.Spacebar),
        )
        assertEquals(TaskListShortcut.MOVE_UP, resolveTaskListShortcut(key = Key.DirectionUp, focusedTaskId = 5L))
        assertEquals(TaskListShortcut.MOVE_DOWN, resolveTaskListShortcut(key = Key.DirectionDown, focusedTaskId = 5L))
        assertEquals(
            TaskListShortcut.OPEN_DETAIL,
            resolveTaskListShortcut(key = Key.Enter, focusedTaskId = 5L),
        )
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Enter))
        // 带修饰键不误触
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Delete, shift = true, focusedTaskId = 5L))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Spacebar, ctrl = true, focusedTaskId = 5L))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Enter, ctrl = true, focusedTaskId = 5L))
        // Esc 逐层关闭条件
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Escape))
        assertEquals(TaskListShortcut.ESCAPE, resolveTaskListShortcut(key = Key.Escape, hasSelectingMode = true))
        assertEquals(TaskListShortcut.ESCAPE, resolveTaskListShortcut(key = Key.Escape, hasDrawerOpen = true))
        assertEquals(TaskListShortcut.ESCAPE, resolveTaskListShortcut(key = Key.Escape, hasAutocompleteOpen = true))
    }

    @Test
    fun textInputImeCompositionAndModalYieldToNativeEditing() {
        val editingKeys = listOf(
            Key.Spacebar to false,
            Key.Delete to false,
            Key.DirectionUp to false,
            Key.DirectionDown to false,
            Key.Enter to false,
            Key.D to true,
            Key.Z to true,
            Key.A to true,
        )
        for ((key, ctrl) in editingKeys) {
            // 文本输入框获焦：绝不允许触发任务完成/删除/复制/撤销/全选/方向/详情
            assertEquals(
                TaskListShortcut.NONE,
                resolveTaskListShortcut(
                    key = key, ctrl = ctrl, textInputFocused = true,
                    focusedTaskId = 1L, selectedIds = setOf(1L, 2L), canUndo = true, hasSelectingMode = true,
                ),
                "textInputFocused must swallow $key ctrl=$ctrl",
            )
            // IME 组合态（即使 textInputFocused 标记漏报）：同样全部让位
            assertEquals(
                TaskListShortcut.NONE,
                resolveTaskListShortcut(
                    key = key, ctrl = ctrl, imeComposing = true,
                    focusedTaskId = 1L, selectedIds = setOf(1L, 2L), canUndo = true,
                ),
                "imeComposing must swallow $key ctrl=$ctrl",
            )
            // 模态弹窗打开：任务快捷键全部失效
            assertEquals(
                TaskListShortcut.NONE,
                resolveTaskListShortcut(
                    key = key, ctrl = ctrl, hasModalOpen = true,
                    focusedTaskId = 1L, selectedIds = setOf(1L, 2L), canUndo = true,
                ),
                "hasModalOpen must swallow $key ctrl=$ctrl",
            )
        }
        // 文本输入框中 Esc 允许关闭补全/退出输入（但 IME 组合态 Esc 交还输入法）
        assertEquals(
            TaskListShortcut.ESCAPE,
            resolveTaskListShortcut(key = Key.Escape, textInputFocused = true, hasAutocompleteOpen = true),
        )
        assertEquals(
            TaskListShortcut.ESCAPE,
            resolveTaskListShortcut(key = Key.Escape, textInputFocused = true),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.Escape, imeComposing = true, hasAutocompleteOpen = true),
        )
        // 模态弹窗单独存在时 Esc 也不能穿透
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.Escape, hasModalOpen = true, hasSelectingMode = true, hasDrawerOpen = true),
        )
        // 自动补全打开时除 Esc 外全部交给输入框局部处理（Tab/方向键/Enter）
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.Enter, hasAutocompleteOpen = true, focusedTaskId = 9L),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.DirectionDown, hasAutocompleteOpen = true),
        )
        // Ctrl+Enter / Ctrl+S 在详情抽屉保存由编辑器自身处理，不在任务快捷键中消费
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.Enter, ctrl = true, hasDrawerOpen = true, focusedTaskId = 9L),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(key = Key.S, ctrl = true, hasDrawerOpen = true),
        )
        assertNotNull(resolveTaskListShortcut(key = Key.A, ctrl = true))
        assertNull(
            resolveTaskListShortcut(key = Key.A, ctrl = true, textInputFocused = true)
                .takeIf { it != TaskListShortcut.NONE },
        )
    }
}
