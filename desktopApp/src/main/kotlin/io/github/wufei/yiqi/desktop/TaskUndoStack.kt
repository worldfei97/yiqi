package io.github.wufei.yiqi.desktop

import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.db.Db

// 待办批量操作撤销栈（从 TasksPane.kt 拆出，行为保持不变）。

/** 统一撤销栈（最近最多 30 条，超出丢弃最旧）：支持 TaskActions 事务快照与自定义撤销。 */
internal class TaskUndoStack(private val maxEntries: Int = 30) {
    private sealed interface Entry {
        class Action(val action: TaskActions.BatchActionUndo) : Entry
        class Custom(val summary: String, val block: () -> Unit) : Entry
    }

    private val entries = ArrayDeque<Entry>()
    val canUndo: Boolean get() = entries.isNotEmpty()
    val size: Int get() = entries.size

    private fun trim() {
        while (entries.size > maxEntries) entries.removeFirst()
    }

    fun pushAction(action: TaskActions.BatchActionUndo) {
        entries.addLast(Entry.Action(action))
        trim()
    }

    fun pushCustom(summary: String, undoBlock: () -> Unit) {
        entries.addLast(Entry.Custom(summary, undoBlock))
        trim()
    }

    /** 弹出栈顶并执行撤销；空栈返回 false。 */
    fun popAndUndo(db: Db, nowMillis: Long): Boolean {
        val entry = entries.removeLastOrNull() ?: return false
        when (entry) {
            is Entry.Action -> TaskActions.undoBatchAction(db, entry.action, nowMillis)
            is Entry.Custom -> entry.block()
        }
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

    fun clear() = entries.clear()
}
