package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.LegacyDataGuard
import io.github.wufei.yiqi.db.Tasks

/**
 * 编辑器对主任务的字段级补丁。
 * `*Touched` 表示「用户本次明确改过该字段」（以编辑器打开时快照 / 持久化草稿基线判断），
 * 未触碰的字段一律沿用保存时数据库中的最新值，从而不覆盖另一台设备的并发修改。
 */
data class TaskEditPatch(
    val title: String = "",
    val titleTouched: Boolean = false,
    val note: String = "",
    val noteTouched: Boolean = false,
    val priority: Long = 0L,
    val priorityTouched: Boolean = false,
    val due: Long? = null,
    val dueTouched: Boolean = false,
    val end: Long? = null,
    val endTouched: Boolean = false,
    val listId: Long? = null,
    val listTouched: Boolean = false,
    val projectId: Long? = null,
    val projectTouched: Boolean = false,
    val done: Boolean = false,
    val doneTouched: Boolean = false,
    val execStatus: Long = ProjectMath.TaskExecStatus.TODO,
    val execTouched: Boolean = false,
    val followUpDate: Long? = null,
    val followUpTouched: Boolean = false,
    val reminders: List<Int> = emptyList(),
    val remindersTouched: Boolean = false,
)

data class TaskEditMergeResult(
    val wroteTask: Boolean,
    val finalDue: Long?,
    val finalProjectId: Long?,
    val finalDone: Boolean,
    val finalReminders: List<Int>,
)

/**
 * 双端共用的主任务字段级合并保存：
 * - 事务内重新读取最新行（保存时可能已被同步刷新）；未触碰字段取最新值；
 * - 无任何有效变化时不写主任务行、不推进 `updated_at`；
 * - 日期/结束时间/项目/pending 语义自洽；仅日期变化时清 snooze；已关闭提醒不被重新开启；
 * - 用户显式移动/解绑（projectTouched）时清理旧版解绑保护。
 */
object TaskEditMerge {

    fun apply(
        db: Db,
        taskId: Long,
        patch: TaskEditPatch,
        nowMillis: Long,
    ): TaskEditMergeResult? {
        val current = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: return null
        // 已移入回收站（墓碑）的待办绝不静默覆盖；需调用方显式恢复后再保存
        if (current.deleted != 0L) return null

        val title = if (patch.titleTouched) patch.title.trim() else current.title
        if (title.isEmpty()) return null
        val note = if (patch.noteTouched) patch.note.trimEnd() else current.note
        val priority = if (patch.priorityTouched) patch.priority else current.priority
        val due = if (patch.dueTouched) patch.due else current.due
        val endCandidate = if (patch.dueTouched || patch.endTouched) {
            if (due == null) null else patch.end?.takeIf { it > due }
        } else {
            current.end?.takeIf { due != null && it > due }
        }
        val listId = if (patch.listTouched) patch.listId else current.list_id
        val projectId = if (patch.projectTouched) patch.projectId else current.project_id
        val followUpDate = if (patch.followUpTouched) patch.followUpDate else current.follow_up_date

        val doneChanged = patch.doneTouched && patch.done != (current.done != 0L)
        val execRequested = if (patch.doneTouched) {
            if (patch.done) ProjectMath.TaskExecStatus.DONE
            else if (patch.execTouched) patch.execStatus else current.exec_status
        } else if (patch.execTouched) {
            patch.execStatus
        } else {
            current.exec_status
        }
        val doneFlag = if (patch.doneTouched) patch.done else (current.done != 0L || execRequested == ProjectMath.TaskExecStatus.DONE)
        val execStatus = if (doneFlag) ProjectMath.TaskExecStatus.DONE else ProjectMath.TaskExecStatus.normalize(execRequested, 0L)
        val finalDone = doneFlag || execStatus == ProjectMath.TaskExecStatus.DONE
        val completed = when {
            !finalDone -> null
            current.done != 0L && !doneChanged && !(patch.doneTouched && !patch.done) -> current.completed ?: nowMillis
            else -> current.completed?.takeIf { current.done != 0L && patch.doneTouched && patch.done } ?: nowMillis
        }

        val dueChanged = due != current.due
        val currentReminders = Reminds.load(db, taskId)
        var desiredReminders = currentReminders
        if (due == null) {
            if (currentReminders.isNotEmpty()) desiredReminders = emptyList()
        } else if (patch.remindersTouched) {
            desiredReminders = patch.reminders.filter { it >= 0 }.distinct().sorted()
        } else if (dueChanged && current.due == null && currentReminders.isEmpty()) {
            val everConfigured = db.yiqi.remindersQueries.countAllForTask(taskId).executeAsOne() > 0L
            if (!everConfigured) desiredReminders = listOf(0)
        }
        val remindersChanged = desiredReminders != currentReminders

        val coreChanged = title != current.title || note != current.note || priority != current.priority ||
            due != current.due || endCandidate != current.end || listId != current.list_id ||
            projectId != current.project_id
        val statusChanged = finalDone != (current.done != 0L) || execStatus != current.exec_status ||
            completed != current.completed
        val followUpChanged = followUpDate != current.follow_up_date
        val wrote = coreChanged || statusChanged || followUpChanged || remindersChanged

        if (wrote) {
            db.yiqi.transaction {
                if (coreChanged) {
                    db.yiqi.tasksQueries.updateTaskWithProject(
                        title = title,
                        note = note,
                        priority = priority,
                        due = due,
                        end = endCandidate,
                        list_id = listId,
                        project_id = projectId,
                        updated_at = nowMillis,
                        _id = taskId,
                    )
                    if (projectId != current.project_id && projectId != null) {
                        val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(projectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                        db.yiqi.tasksQueries.setTaskSort(sort, nowMillis, taskId)
                    }
                }
                if (statusChanged && !coreChanged) {
                    // 仅状态变化时单独推进 updated_at 并保持其他字段不变
                    db.yiqi.tasksQueries.setTaskExecStatus(
                        exec_status = execStatus,
                        done = if (finalDone) 1L else 0L,
                        completed = completed,
                        updated_at = nowMillis,
                        _id = taskId,
                    )
                } else if (statusChanged) {
                    db.yiqi.tasksQueries.setTaskExecStatus(
                        exec_status = execStatus,
                        done = if (finalDone) 1L else 0L,
                        completed = completed,
                        updated_at = nowMillis,
                        _id = taskId,
                    )
                }
                if (followUpChanged) {
                    db.yiqi.tasksQueries.setTaskFollowUpDate(followUpDate, nowMillis, taskId)
                }
                if (dueChanged) {
                    db.yiqi.remindersQueries.clearSnoozeForTask(nowMillis, taskId)
                }
                if (remindersChanged) {
                    if (coreChanged || statusChanged) {
                        Reminds.replace(db, taskId, desiredReminders, nowMillis)
                    } else {
                        Reminds.replace(db, taskId, desiredReminders, nowMillis)
                    }
                }
                if (patch.projectTouched) {
                    // 用户显式改项目归属（含重新选择「无项目」/解绑）
                    LegacyDataGuard.clearTaskProtection(db, current.uuid)
                }
            }
        } else if (patch.projectTouched) {
            LegacyDataGuard.clearTaskProtection(db, current.uuid)
        }
        return TaskEditMergeResult(wrote, due, projectId, finalDone, desiredReminders)
    }
}
