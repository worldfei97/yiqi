package io.github.wufei.yiqi.desktop

import androidx.compose.ui.input.key.Key

// 待办列表快捷键模型与纯解析器（从 TasksPane.kt 拆出，行为保持不变）。

enum class TaskListShortcut {
    NONE,
    NEW_TASK,
    UNDO,
    REDO,
    DUPLICATE,
    SELECT_ALL,
    DELETE,
    TOGGLE_DONE,
    MOVE_UP,
    MOVE_DOWN,
    OPEN_DETAIL,
    RESCHEDULE_TODAY,
    RESCHEDULE_TOMORROW,
    PRIORITY_HIGH,
    PRIORITY_MEDIUM,
    PRIORITY_LOW,
    PRIORITY_NONE,
    ESCAPE,
}

/** 供 Main 窗口快捷键与 TasksPane 状态桥接的上下文。 */
data class TaskShortcutContext(
    val textInputFocused: Boolean = false,
    val imeComposing: Boolean = false,
    val hasAutocompleteOpen: Boolean = false,
    val hasSelectingMode: Boolean = false,
    val hasDrawerOpen: Boolean = false,
    val focusedTaskId: Long? = null,
    val selectedIds: Set<Long> = emptySet(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
)

/**
 * Phase 4.7 快捷键纯解析器：
 * 文本输入框聚焦 / IME 组合态时，Space、Delete、方向键、Enter、Ctrl+D/Z/A 全部让位原生编辑；
 * 模态弹窗打开时全部让位；自动补全打开时仅 Esc 可关闭（方向键/Tab/Enter 由输入框局部处理）；
 * 非文本输入状态下映射完整任务快捷键。
 */
internal fun resolveTaskListShortcut(
    key: Key,
    ctrl: Boolean = false,
    shift: Boolean = false,
    alt: Boolean = false,
    textInputFocused: Boolean = false,
    imeComposing: Boolean = false,
    hasModalOpen: Boolean = false,
    hasAutocompleteOpen: Boolean = false,
    hasSelectingMode: Boolean = false,
    hasDrawerOpen: Boolean = false,
    focusedTaskId: Long? = null,
    selectedIds: Set<Long> = emptySet(),
    canUndo: Boolean = false,
    canRedo: Boolean = false,
): TaskListShortcut {
    val plain = !ctrl && !shift && !alt
    // IME 组合期间所有按键（包括 Esc）都交还给输入法确认候选/取消组合
    if (imeComposing) return TaskListShortcut.NONE
    if (textInputFocused) {
        // 文本输入中仅允许 Esc 关闭补全/退出输入或浮层
        return if (key == Key.Escape && plain) TaskListShortcut.ESCAPE else TaskListShortcut.NONE
    }
    if (hasModalOpen) return TaskListShortcut.NONE
    if (hasAutocompleteOpen) {
        return if (key == Key.Escape && plain) TaskListShortcut.ESCAPE else TaskListShortcut.NONE
    }
    if (hasDrawerOpen) {
        return if (key == Key.Escape && plain) TaskListShortcut.ESCAPE else TaskListShortcut.NONE
    }
    val hasTarget = focusedTaskId != null || selectedIds.isNotEmpty()
    if (key == Key.Escape && plain) {
        return if (hasSelectingMode || hasDrawerOpen) TaskListShortcut.ESCAPE else TaskListShortcut.NONE
    }
    if (ctrl && shift && !alt && key == Key.Z) {
        return if (canRedo) TaskListShortcut.REDO else TaskListShortcut.NONE
    }
    if (ctrl && !shift && !alt) {
        return when (key) {
            Key.N -> TaskListShortcut.NEW_TASK
            Key.Z -> if (canUndo) TaskListShortcut.UNDO else TaskListShortcut.NONE
            Key.Y -> if (canRedo) TaskListShortcut.REDO else TaskListShortcut.NONE
            Key.D -> if (hasTarget) TaskListShortcut.DUPLICATE else TaskListShortcut.NONE
            Key.A -> TaskListShortcut.SELECT_ALL
            else -> TaskListShortcut.NONE
        }
    }
    if (!plain) return TaskListShortcut.NONE
    return when (key) {
        Key.Delete -> if (hasTarget) TaskListShortcut.DELETE else TaskListShortcut.NONE
        Key.Spacebar -> if (hasTarget) TaskListShortcut.TOGGLE_DONE else TaskListShortcut.NONE
        Key.DirectionUp -> TaskListShortcut.MOVE_UP
        Key.DirectionDown -> TaskListShortcut.MOVE_DOWN
        Key.Enter -> if (focusedTaskId != null) TaskListShortcut.OPEN_DETAIL else TaskListShortcut.NONE
        Key.T -> if (hasTarget) TaskListShortcut.RESCHEDULE_TODAY else TaskListShortcut.NONE
        Key.M -> if (hasTarget) TaskListShortcut.RESCHEDULE_TOMORROW else TaskListShortcut.NONE
        Key.One -> if (hasTarget) TaskListShortcut.PRIORITY_HIGH else TaskListShortcut.NONE
        Key.Two -> if (hasTarget) TaskListShortcut.PRIORITY_MEDIUM else TaskListShortcut.NONE
        Key.Three -> if (hasTarget) TaskListShortcut.PRIORITY_LOW else TaskListShortcut.NONE
        Key.Zero -> if (hasTarget) TaskListShortcut.PRIORITY_NONE else TaskListShortcut.NONE
        else -> TaskListShortcut.NONE
    }
}
