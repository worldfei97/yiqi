@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/**
 * 源码拆分回归（TasksPane 选择/撤销/快捷键 + ProjectsPane 象限视图）：
 * 只使用内存 SQLite 与隔离的 Compose 离屏渲染，不读取或写入真实用户数据。
 */
class DesktopSourceRefactorBehaviorTest {

    private val now = 1_797_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    private fun withDb(block: (Db) -> Unit) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            block(db)
        } finally {
            driver.close()
        }
    }

    private fun task(db: Db, id: Long) = db.yiqi.tasksQueries.selectTaskById(id).executeAsOne()

    @Test
    fun selectionPrunesHiddenRowsAndSelectAllTracksVisibleOrder() {
        val visible = listOf(4L, 9L, 2L, 7L)
        // Ctrl 选两条、Shift 扩选一条后再按筛选裁剪：被筛掉的 ID 必须移除，锚点失效时安全归一。
        var (sel, anchor) = updateSelectionOnRowClick(visible, emptySet(), null, 9L, ctrlPressed = true, shiftPressed = false)
        assertEquals(setOf(9L), sel)
        assertEquals(9L, anchor)
        (sel to anchor).let { (s, a) ->
            val next = updateSelectionOnRowClick(visible, s, a, 7L, ctrlPressed = false, shiftPressed = true)
            sel = next.first
            anchor = next.second
        }
        assertEquals(setOf(9L, 2L, 7L), sel)
        assertEquals(9L, anchor)

        // 筛选变化后只保留可见集合内的选中项，锚点被筛掉后置空。
        val visibleAfterFilter = listOf(7L, 1L)
        val pruned = sel.intersect(visibleAfterFilter.toSet())
        assertEquals(setOf(7L), pruned)
        assertNull(anchor?.takeIf { it in visibleAfterFilter })

        // Ctrl+A 只全选当前可见项，不包含被筛掉的 9L/2L/4L。
        assertEquals(setOf(7L, 1L), selectAllVisible(visibleAfterFilter))
        assertFalse(2L in selectAllVisible(visibleAfterFilter))
        assertFalse(9L in selectAllVisible(visibleAfterFilter))
    }

    @Test
    fun multiSelectBatchActionUndoRestoresAllSelectedTasks() {
        withDb { db ->
            val p = ProjectActions.createProject(db, "批量撤销", color = 1L, nowMillis = now)!!
            val a = ProjectActions.addMainTask(db, p, "任务 A", priority = 3L, due = now + day, nowMillis = now + 1)!!
            val b = ProjectActions.addMainTask(db, p, "任务 B", priority = 2L, due = now + day, nowMillis = now + 2)!!
            val c = ProjectActions.addMainTask(db, p, "任务 C", priority = 0L, due = now + day, nowMillis = now + 3)!!
            val visible = listOf(a, b, c)
            val (first, anchor) = updateSelectionOnRowClick(visible, emptySet(), null, a, ctrlPressed = true, shiftPressed = false)
            val (selected, _) = updateSelectionOnRowClick(visible, first, anchor, c, ctrlPressed = false, shiftPressed = true)
            assertEquals(setOf(a, b, c), selected)

            val stack = TaskUndoStack()
            val (doneCount, undoDone) = TaskActions.setTasksDone(db, selected, true, now + 10)
            assertEquals(3, doneCount)
            stack.pushAction(undoDone)
            selected.forEach { assertEquals(1L, task(db, it).done) }

            val (prioCount, undoPrio) = TaskActions.setTasksPriority(db, selected, 3L, now + 20)
            assertEquals(3, prioCount)
            stack.pushAction(undoPrio)
            selected.forEach { assertEquals(3L, task(db, it).priority) }

            assertTrue(stack.popAndUndo(db, now + 30))
            assertEquals(listOf(3L, 2L, 0L), listOf(a, b, c).map { task(db, it).priority })
            assertTrue(stack.popAndUndo(db, now + 31))
            selected.forEach { assertEquals(0L, task(db, it).done) }
            assertFalse(stack.canUndo)
        }
    }

    @Test
    fun undoStackRemoveActionAndCustomCleanupPreventDoubleUndo() {
        withDb { db ->
            val id = ProjectActions.addMainTask(
                db, ProjectActions.createProject(db, "撤销清理", color = 1L, nowMillis = now)!!,
                "任务", priority = 3L, nowMillis = now + 1,
            )!!
            val stack = TaskUndoStack()
            var customA = 0
            var customB = 0
            stack.pushCustom("复制待办") { customA++ }
            stack.pushCustom("移动至项目") { customB++ }
            // 仅精确移除最新一条指定 summary 的自定义撤销（旧条目仍保留）
            stack.removeLatestCustom("复制待办")
            assertEquals(1, stack.size)
            assertTrue(stack.popAndUndo(db, now + 2))
            assertEquals(0, customA)
            assertEquals(1, customB)
            stack.pushCustom("复制待办") { customA++ }
            stack.removeLatestCustom("复制待办")
            assertEquals(0, stack.size)

            val (_, undoPriority) = TaskActions.setTasksPriority(db, listOf(id), 0L, now + 10)
            stack.pushAction(undoPriority)
            // 横幅按钮精确撤销后从栈中移除，Ctrl+Z 不得再次执行
            stack.removeAction(undoPriority)
            assertFalse(stack.canUndo)
            assertFalse(stack.popAndUndo(db, now + 11))
            assertEquals(0L, task(db, id).priority)
            // 仍可通过快照手动还原
            TaskActions.undoBatchAction(db, undoPriority, now + 12)
            assertEquals(3L, task(db, id).priority)

            stack.pushCustom("x") { customA++ }
            stack.pushCustom("y") { customB++ }
            stack.clear()
            assertFalse(stack.canUndo)
            assertEquals(0, stack.size)
        }
    }

    @Test
    fun shortcutsYieldOnAltAndCtrlShiftButKeepPlainActions() {
        // 带 Alt 或 Ctrl+Shift 的组合不误触发任务动作
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.N, ctrl = true, alt = true))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Delete, alt = true, focusedTaskId = 1L))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Spacebar, shift = true, selectedIds = setOf(1L)))
        // 多选态 Esc 退出多选，详情抽屉打开时 Esc 关闭抽屉，无状态时 Esc 不消费
        assertEquals(TaskListShortcut.ESCAPE, resolveTaskListShortcut(key = Key.Escape, hasSelectingMode = true, selectedIds = setOf(1L, 2L)))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Escape, canUndo = true))
        // 仅焦点行、无选择时也能删除/完成/打开详情；只有选择没有焦点时 Enter 不打开详情
        assertEquals(TaskListShortcut.DELETE, resolveTaskListShortcut(key = Key.Delete, focusedTaskId = 7L))
        assertEquals(TaskListShortcut.TOGGLE_DONE, resolveTaskListShortcut(key = Key.Spacebar, selectedIds = setOf(7L, 8L)))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Enter, selectedIds = setOf(7L)))
        // 文本输入中 Ctrl+Z / Ctrl+A 让位原生编辑，Esc 仍可用于关闭补全
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.Z, ctrl = true, textInputFocused = true, canUndo = true))
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.A, ctrl = true, textInputFocused = true))
        assertEquals(TaskListShortcut.ESCAPE, resolveTaskListShortcut(key = Key.Escape, textInputFocused = true))
        // 自动补全打开时 Ctrl+N 让位，Esc 关闭补全
        assertEquals(TaskListShortcut.NONE, resolveTaskListShortcut(key = Key.N, ctrl = true, hasAutocompleteOpen = true))
        assertEquals(TaskListShortcut.ESCAPE, resolveTaskListShortcut(key = Key.Escape, hasAutocompleteOpen = true))
    }

    @Test
    fun unscheduledProjectTaskStaysInProjectAndNeverEntersAgendaOrReminders() {
        withDb { db ->
            val p1 = ProjectActions.createProject(db, "项目一", color = 1L, nowMillis = now)!!
            val p2 = ProjectActions.createProject(db, "项目二", color = 2L, nowMillis = now)!!
            val scheduled = ProjectActions.addMainTask(db, p1, "已排期", priority = 2L, due = now + day, nowMillis = now + 1)!!
            val unscheduled = ProjectActions.addMainTask(db, p1, "待规划", priority = 3L, due = null, nowMillis = now + 2)!!
            // 待规划主任务不写提醒，也不会进入任何日程分组
            assertTrue(Reminds.load(db, unscheduled).isEmpty())
            val allTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            // 「今天 / 未来 7 天 / 计划 / 已完成」视图均不包含待规划任务（只出现于项目详情）
            val agendaIds = listOf("today", "week", "plan", "done").flatMap { key ->
                TaskGrouper.group(allTasks, key, desktopZone, now + 10).flatMap { it.second }.map { it._id }
            }
            assertTrue(scheduled in agendaIds)
            assertFalse(unscheduled in agendaIds)

            // 项目归属：待规划任务仍在原项目摘要的 unscheduledTasks 中，不落入其他项目
            val summaries = ExplicitProjectModel.summarizeProjects(
                db.yiqi.projectsQueries.selectAllProjects().executeAsList(),
                allTasks,
                db.yiqi.subsQueries.selectAllSubs().executeAsList(),
                desktopZone, now + 20,
            )
            val s1 = summaries.first { it.summary.project._id == p1 }
            val s2 = summaries.first { it.summary.project._id == p2 }
            assertEquals(listOf(unscheduled), s1.unscheduledTasks.map { it.task._id })
            assertEquals(listOf(scheduled), s1.scheduledTasks.map { it.task._id })
            assertTrue(s2.unscheduledTasks.isEmpty() && s2.scheduledTasks.isEmpty())

            // 跨项目切换：各项目默认视图相互独立，切换不改变任务归属
            ProjectActions.setProjectDefaultView(db, p1, ProjectMath.ProjectView.KANBAN, now + 30)
            ProjectActions.setProjectDefaultView(db, p2, ProjectMath.ProjectView.PRIORITY, now + 31)
            assertEquals(ProjectViewMode.KANBAN, ProjectViewMode.fromKey(ProjectActions.selectProject(db, p1)!!.default_view))
            assertEquals(ProjectViewMode.PRIORITY, ProjectViewMode.fromKey(ProjectActions.selectProject(db, p2)!!.default_view))
            assertEquals(p1, task(db, unscheduled).project_id)

            // 将待规划任务排期后仍留在原项目，并进入日程分组
            val due = now + 2 * day
            ProjectActions.scheduleMainTask(db, unscheduled, dueMillis = due, nowMillis = now + 40)
            assertEquals(due, task(db, unscheduled).due)
            assertEquals(p1, task(db, unscheduled).project_id)

            // 跨项目批量移动：保留排期与归属，仅 project_id 改变，撤销可还原
            val snapshot = ProjectActions.moveTasksToProject(db, listOf(unscheduled), p2, now + 50)
            assertEquals(1, snapshot.entries.size)
            assertEquals(p2, task(db, unscheduled).project_id)
            assertEquals(due, task(db, unscheduled).due)
            assertEquals(1, ProjectActions.undoMoveTasksToProject(db, snapshot, now + 51))
            assertEquals(p1, task(db, unscheduled).project_id)
            assertEquals(p1, task(db, scheduled).project_id)
        }
    }

    @Test
    fun extractedQuadrantViewRendersWideAndNarrowAndHandlesCardInteractions() {
        withDb { db ->
            val p = ProjectActions.createProject(db, "象限交互", color = 1L, nowMillis = now)!!
            val high = ProjectActions.addMainTask(db, p, "高优先级任务", priority = 3L, due = now + day, nowMillis = now + 1)!!
            val medium = ProjectActions.addMainTask(db, p, "中优先级任务", priority = 2L, due = now + day, nowMillis = now + 2)!!
            val low = ProjectActions.addMainTask(db, p, "普通任务", priority = 0L, due = null, nowMillis = now + 3)!!
            val items = listOf(high, medium, low).map { id ->
                val t = task(db, id)
                ProjectTaskItem(
                    task = t,
                    subs = emptyList(),
                    subTree = emptyList(),
                    doneSubs = 0,
                    totalSubs = 0,
                    progress = 0f,
                    overdue = false,
                    timeStatus = TaskTime.classify(false, t.due, t.end, desktopZone, now + 10),
                    allSubsDone = false,
                    quadrant = TaskGrouper.quadrantOf(t.priority),
                )
            }
            val buckets = ProjectTaskModel.bucketByPriority(items)
            assertEquals(listOf(high), buckets[0].items.map { it.task._id })
            assertEquals(listOf(medium), buckets[1].items.map { it.task._id })
            assertEquals(listOf(low), buckets[2].items.map { it.task._id })

            // 宽屏三列 + 窄屏纵向单列都应正常渲染
            for (width in listOf(900, 560)) {
                val toggled = mutableListOf<Long>()
                val edited = mutableListOf<Long>()
                val created = mutableListOf<Long>()
                val scene = ImageComposeScene(
                    width = width,
                    height = 540,
                    density = Density(1f),
                    coroutineContext = Dispatchers.Unconfined,
                ) {
                    MaterialTheme(colorScheme = Pal.colorScheme(false)) {
                        ProjectQuadrantsBoard(
                            dark = false,
                            buckets = buckets,
                            onCreateWithPriority = { created += it },
                            onToggleDone = { toggled += it.task._id },
                            onEdit = { edited += it },
                            onChangePriority = { _, _ -> },
                            onFocusInGraph = { },
                            onDelete = { },
                            onRequestDeleteSub = { },
                            modifier = androidx.compose.ui.Modifier,
                        )
                    }
                }
                try {
                    // 首帧完成布局；宽屏首列起点 x=0，窄屏卡片位于 x≈10
                    renderFrame(scene)
                    val colX = 0f
                    // 卡片复选框：Box padding 10 + 卡片 padding 10 + 复选框中心 x≈8、y≈2+8.5
                    scene.sendPointerEvent(PointerEventType.Press, Offset(colX + 28f, 79f))
                    scene.sendPointerEvent(PointerEventType.Release, Offset(colX + 28f, 79f))
                    renderFrame(scene)
                    assertEquals(listOf(high), toggled, "checkbox click @ width=$width")

                    // 点击卡片标题触发编辑
                    scene.sendPointerEvent(PointerEventType.Press, Offset(colX + 120f, 79f))
                    scene.sendPointerEvent(PointerEventType.Release, Offset(colX + 120f, 79f))
                    renderFrame(scene)
                    assertEquals(listOf(high), edited, "title click @ width=$width")

                    // 列头「+」按钮：宽屏首列宽 ≈ (900-24)/3=292，右侧按钮中心 ≈ 270, 24
                    val plusX = if (width == 900) 292f - 8f - 14f else width - 8f - 14f
                    scene.sendPointerEvent(PointerEventType.Press, Offset(plusX, 24f))
                    scene.sendPointerEvent(PointerEventType.Release, Offset(plusX, 24f))
                    renderFrame(scene)
                    assertEquals(listOf(3L), created, "create click @ width=$width")
                } finally {
                    scene.close()
                }
            }
        }
    }

    private fun renderFrame(scene: ImageComposeScene) {
        scene.render(1_000_000_000L).close()
        scene.render(1_500_000_000L).close()
    }
}
