package io.github.wufei.yiqi.android

import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TodayFocusMath
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.number

/** 按日过期的「今日重点」本地存储（最多 3 项，与桌面端 `TodayFocusStore` 口径一致）。 */
internal object AndroidTodayFocus {
    private const val PREF_DATE = "today_focus_date"
    private const val PREF_IDS = "today_focus_ids"
    const val MAX_COUNT = TodayFocusMath.MAX_COUNT

    private fun todayKey(): String {
        val d = Ui.local(System.currentTimeMillis()).date
        return "${d.year}-${d.month.number}-${d.day}"
    }

    /**
     * 读取今日重点；传入 [validTodayUndoneIds] 时自动裁剪已完成/已删除/已改期/非今日的失效 ID
     * 并回写 prefs，避免过期 ID 泄漏占用 3 个名额。
     */
    fun load(app: App, validTodayUndoneIds: Set<Long>? = null): List<Long> {
        val storedDate = app.prefs.getString(PREF_DATE, null)
        if (storedDate != todayKey()) return emptyList()
        val raw = app.prefs.getString(PREF_IDS, null) ?: return emptyList()
        val parsed = raw.split(',')
            .mapNotNull { it.trim().toLongOrNull()?.takeIf { id -> id > 0L } }
            .distinct()
            .take(MAX_COUNT)
        val pruned = TodayFocusMath.prune(parsed, validTodayUndoneIds, MAX_COUNT)
        if (validTodayUndoneIds != null && pruned != parsed) {
            app.prefs.edit()
                .putString(PREF_DATE, todayKey())
                .putString(PREF_IDS, pruned.joinToString(","))
                .apply()
        }
        return pruned
    }

    /** 切换重点标记，返回 (是否成功加入, 更新后列表)。若裁剪后仍满 3 项且为新增则返回 false。 */
    fun toggle(app: App, taskId: Long, validTodayUndoneIds: Set<Long>? = null): Pair<Boolean, List<Long>> {
        val current = load(app, validTodayUndoneIds)
        val (added, next) = TodayFocusMath.toggle(current, taskId, validTodayUndoneIds, MAX_COUNT)
        app.prefs.edit()
            .putString(PREF_DATE, todayKey())
            .putString(PREF_IDS, next.joinToString(","))
            .apply()
        return added to next
    }
}

/** 待办页撤销快照：完成切换、改期、优先级、状态、删除恢复。 */
internal data class TaskUndoEntry(
    val message: String,
    val restore: (Db, Long) -> Unit,
)

internal fun undoCompleteEntry(task: Tasks): TaskUndoEntry {
    val wasDone = task.done != 0L
    val prevCompleted = task.completed
    val prevExec = task.exec_status
    val title = task.title.take(12)
    return TaskUndoEntry(
        message = if (wasDone) "已取消完成「$title」" else "已完成「$title」",
        restore = { db, now ->
            db.yiqi.tasksQueries.setTaskExecStatus(
                exec_status = prevExec,
                done = if (wasDone) 1L else 0L,
                completed = prevCompleted,
                updated_at = now,
                _id = task._id,
            )
        },
    )
}

internal fun undoScheduleEntry(task: Tasks, label: String): TaskUndoEntry {
    val prevDue = task.due
    val prevEnd = task.end
    val prevReminders = emptyList<Int>()
    return TaskUndoEntry(
        message = "已改期到$label",
        restore = { db, now ->
            db.yiqi.tasksQueries.setTaskDue(prevDue, prevEnd, now, task._id)
        },
    )
}

internal fun undoPriorityEntry(task: Tasks, newPriority: Long): TaskUndoEntry {
    val prev = task.priority
    val name = when (newPriority) {
        3L -> "高"
        2L -> "中"
        else -> "无"
    }
    return TaskUndoEntry(
        message = "已设为${name}优先级",
        restore = { db, now ->
            val t = db.yiqi.tasksQueries.selectTaskById(task._id).executeAsOneOrNull() ?: return@TaskUndoEntry
            db.yiqi.tasksQueries.updateOneOff(t.title, t.note, prev, t.due, t.end?.takeIf { it > 0L }, t.list_id, now, t._id)
        },
    )
}

internal fun undoDeleteEntry(task: Tasks): TaskUndoEntry {
    val title = task.title.take(12)
    return TaskUndoEntry(
        message = "已删除「$title」",
        restore = { db, now ->
            ProjectActions.restoreMainTask(db, task._id, now)
        },
    )
}

internal fun undoExecStatusEntry(task: Tasks, newStatus: Long): TaskUndoEntry {
    val prevStatus = task.exec_status
    val prevDone = task.done
    val prevCompleted = task.completed
    return TaskUndoEntry(
        message = "已改为「${execStatusLabel(newStatus)}」",
        restore = { db, now ->
            db.yiqi.tasksQueries.setTaskExecStatus(prevStatus, prevDone, prevCompleted, now, task._id)
        },
    )
}
