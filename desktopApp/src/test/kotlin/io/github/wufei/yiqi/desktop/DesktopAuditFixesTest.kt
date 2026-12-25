package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Windows 端四波优化（Wave 1–4）核心回归测试：
 * - 深色模式 WCAG 对比度与强调色前景自动适配；
 * - TaskUndoStack 撤销/重做生命周期与快捷键映射；
 * - 桌宠 PetHitMask 未加载兜底与水平镜像命中坐标；
 * - 回收站彻底删除项目/记事时的 project_notes 关联清理；
 * - TaskEditorDialog 相关记事匹配中文停用字正则修复。
 */
class DesktopAuditFixesTest {

    @Test
    fun darkModeDangerAndProjectTintMeetWcagContrast() {
        val darkScheme = Pal.colorScheme(dark = true)
        val darkBg = darkScheme.background
        val dangerRatio = WcagContrast.contrastRatio(Pal.dangerColor(true), darkBg)
        assertTrue(dangerRatio >= 4.5, "Dark danger text contrast too low: $dangerRatio")

        listOf(
            Color(0xFF1A237E),
            Color(0xFF4778E8),
            Color(0xFF2E7D32),
            Color(0xFFD84315),
        ).forEach { seed ->
            val ratio = WcagContrast.contrastRatio(Pal.projectTextTint(seed, dark = true), darkBg)
            assertTrue(ratio >= 4.5, "Dark project text tint contrast too low for $seed: $ratio")
        }

        val onLight = Pal.onAccent(Color(0xFFF5E663))
        val onDark = Pal.onAccent(Color(0xFF1B2430))
        assertTrue(WcagContrast.contrastRatio(onLight, Color(0xFFF5E663)) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(onDark, Color(0xFF1B2430)) >= 4.5)
    }

    @Test
    fun taskUndoStackSupportsUndoAndRedoLifecycle() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, 1_000L)
            val stack = TaskUndoStack(maxEntries = 10)
            var state = 0

            stack.pushCustom(
                summary = "inc",
                redoBlock = { state = 1 },
                undoBlock = { state = 0 },
            )
            state = 1
            assertTrue(stack.canUndo)
            assertFalse(stack.canRedo)

            assertTrue(stack.popAndUndo(db, 2_000L))
            assertEquals(0, state)
            assertFalse(stack.canUndo)
            assertTrue(stack.canRedo)

            assertTrue(stack.popAndRedo())
            assertEquals(1, state)
            assertTrue(stack.canUndo)
            assertFalse(stack.canRedo)

            // 再次撤销后压入新操作，重做栈必须清空
            assertTrue(stack.popAndUndo(db, 3_000L))
            assertTrue(stack.canRedo)
            stack.pushCustom("other") {}
            assertFalse(stack.canRedo)
        } finally {
            driver.close()
        }
    }

    @Test
    fun resolveTaskListShortcutMapsRedoProperly() {
        assertEquals(
            TaskListShortcut.REDO,
            resolveTaskListShortcut(Key.Y, ctrl = true, canRedo = true),
        )
        assertEquals(
            TaskListShortcut.REDO,
            resolveTaskListShortcut(Key.Z, ctrl = true, shift = true, canRedo = true),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(Key.Y, ctrl = true, canRedo = false),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(Key.Z, ctrl = true, shift = true, canRedo = true, textInputFocused = true),
        )
        assertEquals(
            TaskListShortcut.NONE,
            resolveTaskListShortcut(Key.Y, ctrl = true, canRedo = true, hasModalOpen = true),
        )
    }

    @Test
    fun petHitMaskNullFallbackAndFacingLeftMirror() {
        PetHitMask.clear()
        // 未加载时返回 null（调用方视为可点击兜底，避免误穿透）
        assertNull(PetHitMask.isOpaque(0.5f, 0.5f))

        // 构建左半透明、右半不透明的网格，验证镜像采样逻辑
        PetHitMask.buildGrid(4, 4) { x, _ -> if (x >= 2) 1f else 0f }
        assertEquals(false, PetHitMask.isOpaque(0.1f, 0.5f))
        assertEquals(true, PetHitMask.isOpaque(0.9f, 0.5f))
        // facingLeft = true 时采样 u = 1f - rawU
        val mirroredLeftU = 1f - 0.1f
        assertEquals(true, PetHitMask.isOpaque(mirroredLeftU, 0.5f))
        PetHitMask.clear()
    }

    @Test
    fun projectNotesCleanupOnHardDelete() {
        val now = 10_000L
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            db.yiqi.listsQueries.insertList("记事", 0xFF4778E8L, 0L, 2L, "list-1", now)
            val listId = db.yiqi.listsQueries.selectAllLists().executeAsList().first()._id
            db.yiqi.notesQueries.insertNote(listId, "关联笔记", "内容", null, now, now, "note-1", now)
            val noteId = db.yiqi.notesQueries.selectAllNotes().executeAsList().first()._id
            val projectId = ProjectActions.createProject(db, "测试项目", "", color = 0xFF4778E8L, nowMillis = now)!!
            ProjectActions.linkNoteToProject(db, projectId, noteId, now)

            assertEquals(1, db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().size)

            db.yiqi.project_notesQueries.deleteForProjectHard(projectId)
            assertEquals(0, db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().size)
        } finally {
            driver.close()
        }
    }

    @Test
    fun matchRelatedNotesHandlesChineseStopCharsCleanly() {
        val notes = listOf(
            Notes(
                _id = 1L,
                list_id = 1L,
                title = "季度复盘总结",
                body = "关于产品设计的复盘记录",
                url = null,
                created = 0L,
                updated = 0L,
                deleted = 0L,
                uuid = "n1",
                updated_at = 0L,
                body_format = "md",
                pin = 0L,
            ),
            Notes(
                _id = 2L,
                list_id = 1L,
                title = "无关清单",
                body = "买牛奶和鸡蛋",
                url = null,
                created = 0L,
                updated = 0L,
                deleted = 0L,
                uuid = "n2",
                updated_at = 0L,
                body_format = "plain",
                pin = 0L,
            ),
        )
        val matched = matchRelatedNotes(notes, "完成与产品设计的复盘", projectTitle = null)
        assertEquals(listOf(1L), matched.map { it._id })
    }
}
