package io.github.wufei.yiqi.desktop

import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.db.Db

// 待办批量操作撤销栈（从 TasksPane.kt 拆出，行为保持不变）。

/** 统一撤销/重做栈（最近最多 30 条，超出丢弃最旧）：支持 TaskActions 事务快照与自定义 undo/redo 闭包。 */
internal class TaskUndoStack(private val maxEntries: Int = 30) {
    private sealed interface Entry {
        class Action(val action: TaskActions.BatchActionUndo, val redoBlock: (() -> Unit)? = null) : Entry
        class Custom(val summary: String, val undoBlock: () -> Unit, val redoBlock: (() -> Unit)? = null) : Entry
    }

    private val entries = ArrayDeque<Entry>()
    private val redoEntries = ArrayDeque<Entry>()
    val canUndo: Boolean get() = entries.isNotEmpty()
    val canRedo: Boolean get() = redoEntries.isNotEmpty()
    val size: Int get() = entries.size
    val redoSize: Int get() = redoEntries.size

    private fun trim() {
        while (entries.size > maxEntries) entries.removeFirst()
        while (redoEntries.size > maxEntries) redoEntries.removeFirst()
    }

    fun pushAction(action: TaskActions.BatchActionUndo, redoBlock: (() -> Unit)? = null) {
        entries.addLast(Entry.Action(action, redoBlock))
        redoEntries.clear()
        trim()
    }

    fun pushCustom(summary: String, redoBlock: (() -> Unit)? = null, undoBlock: () -> Unit) {
        entries.addLast(Entry.Custom(summary, undoBlock, redoBlock))
        redoEntries.clear()
        trim()
    }

    /** 弹出栈顶并执行撤销；若带 redoBlock 或可重放，压入重做栈。空栈返回 false。 */
    fun popAndUndo(db: Db, nowMillis: Long): Boolean {
        val entry = entries.removeLastOrNull() ?: return false
        when (entry) {
            is Entry.Action -> TaskActions.undoBatchAction(db, entry.action, nowMillis)
            is Entry.Custom -> entry.undoBlock()
        }
        val hasRedo = when (entry) {
            is Entry.Action -> entry.redoBlock != null
            is Entry.Custom -> entry.redoBlock != null
        }
        if (hasRedo) {
            redoEntries.addLast(entry)
            trim()
        }
        return true
    }

    /** 弹出重做栈顶并重新应用；空栈返回 false。 */
    fun popAndRedo(): Boolean {
        val entry = redoEntries.removeLastOrNull() ?: return false
        val redo = when (entry) {
            is Entry.Action -> entry.redoBlock
            is Entry.Custom -> entry.redoBlock
        } ?: return false
        redo()
        entries.addLast(entry)
        trim()
        return true
    }

    /** 横幅按钮/精确撤销：若该快照仍在栈中则同步移除，避免 Ctrl+Z 重复撤销。 */
    fun removeAction(action: TaskActions.BatchActionUndo) {
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (e is Entry.Action && e.action === action) {
                iterator.remove()
                break
            }
        }
    }

    fun removeLatestCustom(summary: String) {
        val iterator = entries.iterator()
        var target: Entry.Custom? = null
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (e is Entry.Custom && e.summary == summary) target = e
        }
        if (target != null) entries.remove(target)
    }

    fun clear() {
        entries.clear()
        redoEntries.clear()
    }
}
