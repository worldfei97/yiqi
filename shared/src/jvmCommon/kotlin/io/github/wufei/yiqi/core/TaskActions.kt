package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.LegacyDataGuard
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.db.randomUuid
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.time.ExperimentalTime

/**
 * Phase 4 快捷操作与批量操作统一业务层（Android / Windows 双端共用）：
 * - 所有写操作均在单个 `db.yiqi.transaction` 中完成，异常全量回滚；
 * - 每条操作记录 [TaskSnapshot] 快照，[undoBatchAction] 可精确还原字段与提醒 snooze；
 * - 改期保留原本地时分 / 持续时长与提醒偏移 / UUID，不重开已关闭提醒、不新增默认提醒。
 */
@OptIn(ExperimentalTime::class)
object TaskActions {

    data class TaskSnapshot(
        val id: Long,
        val done: Long,
        val completed: Long?,
        val priority: Long,
        val due: Long?,
        val end: Long?,
        val deleted: Long,
        val reminderSnoozes: Map<Long, Long?> = emptyMap(),
        val execStatus: Long = 0L,
        val followUpDate: Long? = null,
    )

    data class BatchActionUndo(
        val summary: String,
        val snapshots: List<TaskSnapshot>,
    )

    private fun snapshotOf(db: Db, task: Tasks): TaskSnapshot {
        val reminders = db.yiqi.remindersQueries.selectForTask(task._id).executeAsList()
        return TaskSnapshot(
            id = task._id,
            done = task.done,
            completed = task.completed,
            priority = task.priority,
            due = task.due,
            end = task.end,
            deleted = task.deleted,
            reminderSnoozes = reminders.associate { it._id to it.snooze },
            execStatus = task.exec_status,
            followUpDate = task.follow_up_date,
        )
    }

    private fun normalizePriority(priority: Long): Long = when (priority) {
        3L -> 3L
        2L -> 2L
        else -> 0L
    }

    /**
     * 单条待办延后 1 小时（单事务）：保留原持续时长，清 snooze，不改提醒 minutes / uuid，
     * 不新增默认提醒。任务不存在、已软删或无日期时返回 null。
     */
    fun deferTaskOneHour(
        db: Db,
        taskId: Long,
        nowMillis: Long,
    ): Pair<TaskTime.SchedulePair, BatchActionUndo>? {
        var result: Pair<TaskTime.SchedulePair, BatchActionUndo>? = null
        db.yiqi.transaction {
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
            if (task == null || task.deleted != 0L) return@transaction
            val oldDue = task.due ?: return@transaction
            val newDue = oldDue + 3_600_000L
            val oldEnd = task.end
            val newEnd = if (oldEnd != null && oldEnd > oldDue) newDue + (oldEnd - oldDue) else null
            val snapshot = snapshotOf(db, task)
            db.yiqi.tasksQueries.setTaskDue(newDue, newEnd, nowMillis, taskId)
            db.yiqi.remindersQueries.clearSnoozeForTask(nowMillis, taskId)
            result = TaskTime.SchedulePair(newDue, newEnd) to BatchActionUndo(
                summary = "延后 1 小时",
                snapshots = listOf(snapshot),
            )
        }
        return result
    }

    /** 批量改期到指定日期（单事务），保留原本地时分 / 持续时长，返回更新计数与撤销快照。 */
    fun rescheduleTasksToDateWithUndo(
        db: Db,
        taskIds: Collection<Long>,
        targetDate: LocalDate,
        zone: TimeZone,
        nowMillis: Long,
        fallbackHour: Int = 9,
        fallbackMinute: Int = 0,
        beforeUpdate: ((Tasks) -> Unit)? = null,
    ): Pair<Int, BatchActionUndo> {
        var updated = 0
        val snapshots = ArrayList<TaskSnapshot>()
        db.yiqi.transaction {
            for (taskId in taskIds.distinct()) {
                val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
                if (existing == null || existing.deleted != 0L) continue
                beforeUpdate?.invoke(existing)
                val snapshot = snapshotOf(db, existing)
                val pair = TaskTime.shiftToDate(
                    oldDue = existing.due,
                    oldEnd = existing.end,
                    targetDate = targetDate,
                    zone = zone,
                    fallbackHour = fallbackHour,
                    fallbackMinute = fallbackMinute,
                )
                db.yiqi.tasksQueries.setTaskDue(pair.due, pair.end, nowMillis, taskId)
                db.yiqi.remindersQueries.clearSnoozeForTask(nowMillis, taskId)
                snapshots += snapshot
                updated++
            }
        }
        return updated to BatchActionUndo(
            summary = "改期到 $targetDate",
            snapshots = snapshots,
        )
    }

    /** 批量改期到下周同一天（原本地日期 + 7 天，单事务）；跳过未排期待办（due == null）。 */
    fun rescheduleTasksNextWeek(
        db: Db,
        taskIds: Collection<Long>,
        zone: TimeZone,
        nowMillis: Long,
    ): Pair<Int, BatchActionUndo> {
        var updated = 0
        val snapshots = ArrayList<TaskSnapshot>()
        db.yiqi.transaction {
            for (taskId in taskIds.distinct()) {
                val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
                if (existing == null || existing.deleted != 0L) continue
                val oldDue = existing.due ?: continue
                val targetDate = TaskTime.localDateOf(oldDue, zone).plus(DatePeriod(days = 7))
                val snapshot = snapshotOf(db, existing)
                val pair = TaskTime.shiftToDate(
                    oldDue = oldDue,
                    oldEnd = existing.end,
                    targetDate = targetDate,
                    zone = zone,
                )
                db.yiqi.tasksQueries.setTaskDue(pair.due, pair.end, nowMillis, taskId)
                db.yiqi.remindersQueries.clearSnoozeForTask(nowMillis, taskId)
                snapshots += snapshot
                updated++
            }
        }
        return updated to BatchActionUndo(
            summary = "改期到下周",
            snapshots = snapshots,
        )
    }

    /**
     * 批量设置优先级（单事务）：仅改 priority 与 updated_at，严格保持
     * title / note / done / due / end / list_id / project_id / 提醒 等其余字段不变。
     */
    fun setTasksPriority(
        db: Db,
        taskIds: Collection<Long>,
        priority: Long,
        nowMillis: Long,
    ): Pair<Int, BatchActionUndo> {
        var updated = 0
        val snapshots = ArrayList<TaskSnapshot>()
        val norm = normalizePriority(priority)
        db.yiqi.transaction {
            for (taskId in taskIds.distinct()) {
                val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
                if (existing == null || existing.deleted != 0L) continue
                val snapshot = snapshotOf(db, existing)
                db.yiqi.tasksQueries.updateTaskWithProject(
                    title = existing.title,
                    note = existing.note,
                    priority = norm,
                    due = existing.due,
                    end = existing.end,
                    list_id = existing.list_id,
                    project_id = existing.project_id,
                    updated_at = nowMillis,
                    _id = taskId,
                )
                snapshots += snapshot
                updated++
            }
        }
        return updated to BatchActionUndo(
            summary = "调整优先级",
            snapshots = snapshots,
        )
    }

    /** 批量完成 / 重新打开（单事务），保留原 completed 以便精确撤销。 */
    fun setTasksDone(
        db: Db,
        taskIds: Collection<Long>,
        done: Boolean,
        nowMillis: Long,
    ): Pair<Int, BatchActionUndo> {
        var updated = 0
        val snapshots = ArrayList<TaskSnapshot>()
        db.yiqi.transaction {
            for (taskId in taskIds.distinct()) {
                val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
                if (existing == null || existing.deleted != 0L) continue
                snapshots += snapshotOf(db, existing)
                if (done) {
                    db.yiqi.tasksQueries.markCompleted(nowMillis, nowMillis, taskId)
                } else {
                    db.yiqi.tasksQueries.unmarkTask(nowMillis, taskId)
                }
                updated++
            }
        }
        return updated to BatchActionUndo(
            summary = if (done) "标记完成" else "重新打开",
            snapshots = snapshots,
        )
    }

    /** 批量软删待办（单事务），记录快照供撤销。 */
    fun softDeleteTasks(
        db: Db,
        taskIds: Collection<Long>,
        nowMillis: Long,
    ): Pair<Int, BatchActionUndo> {
        var updated = 0
        val snapshots = ArrayList<TaskSnapshot>()
        db.yiqi.transaction {
            for (taskId in taskIds.distinct()) {
                val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
                if (existing == null || existing.deleted != 0L) continue
                snapshots += snapshotOf(db, existing)
                LegacyDataGuard.clearTaskProtection(db, existing.uuid)
                db.yiqi.tasksQueries.softDeleteTask(nowMillis, nowMillis, taskId)
                updated++
            }
        }
        return updated to BatchActionUndo(
            summary = "删除 $updated 项待办",
            snapshots = snapshots,
        )
    }

    /** 单事务精确撤销批量操作：还原 done / completed / priority / due / end / deleted 与提醒 snooze。 */
    fun undoBatchAction(
        db: Db,
        undo: BatchActionUndo,
        nowMillis: Long,
    ): Int {
        var restored = 0
        db.yiqi.transaction {
            for (snapshot in undo.snapshots) {
                val current = db.yiqi.tasksQueries.selectTaskById(snapshot.id).executeAsOneOrNull() ?: continue
                db.yiqi.tasksQueries.updateTaskWithProject(
                    title = current.title,
                    note = current.note,
                    priority = snapshot.priority,
                    due = snapshot.due,
                    end = snapshot.end,
                    list_id = current.list_id,
                    project_id = current.project_id,
                    updated_at = nowMillis,
                    _id = snapshot.id,
                )
                val restoredExecStatus = if (snapshot.done != 0L) {
                    ProjectMath.TaskExecStatus.DONE
                } else if (snapshot.execStatus in ProjectMath.TaskExecStatus.TODO..ProjectMath.TaskExecStatus.WAITING) {
                    snapshot.execStatus
                } else {
                    ProjectMath.TaskExecStatus.TODO
                }
                db.yiqi.tasksQueries.setTaskExecStatus(
                    exec_status = restoredExecStatus,
                    done = if (snapshot.done != 0L) 1L else 0L,
                    completed = if (snapshot.done != 0L) snapshot.completed else null,
                    updated_at = nowMillis,
                    _id = snapshot.id,
                )
                db.yiqi.tasksQueries.setTaskFollowUpDate(snapshot.followUpDate, nowMillis, snapshot.id)
                if (snapshot.deleted == 0L) {
                    db.yiqi.tasksQueries.restoreTask(nowMillis, snapshot.id)
                } else if (current.deleted == 0L) {
                    db.yiqi.tasksQueries.softDeleteTask(snapshot.deleted, nowMillis, snapshot.id)
                }
                if (snapshot.reminderSnoozes.isNotEmpty()) {
                    val currentReminders = db.yiqi.remindersQueries
                        .selectForTask(snapshot.id).executeAsList().associateBy { it._id }
                    for ((reminderId, snooze) in snapshot.reminderSnoozes) {
                        val existing = currentReminders[reminderId] ?: continue
                        if (existing.snooze != snooze) {
                            db.yiqi.remindersQueries.setSnooze(snooze, nowMillis, reminderId)
                        }
                    }
                }
                restored++
            }
        }
        return restored
    }

    /**
     * 深拷贝待办（单事务）：
     * - 主任务标题追加 [titleSuffix]，保留备注 / 优先级 / 日期 / 所属项目 / 清单，完成态清零，全新 UUID；
     * - 复制全部存活子任务（按父子拓扑逐层插入并重映射 parent_id），完成态清零，保留优先级 / sort，全新 UUID；
     * - 已排期（due != null）时复制全部存活提醒的 minutes（全新 UUID、snooze = null）。
     */
    fun duplicateTask(
        db: Db,
        taskId: Long,
        nowMillis: Long,
        titleSuffix: String = " (副本)",
        targetDate: LocalDate? = null,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): Long? {
        var newTaskId: Long? = null
        db.yiqi.transaction {
            val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: return@transaction
            if (existing.deleted != 0L) return@transaction
            val newSort = if (existing.project_id != null) {
                (db.yiqi.tasksQueries.selectMaxSortInProject(existing.project_id).executeAsOneOrNull()?.MAX ?: 0L) + 1L
            } else {
                0L
            }
            val schedule = targetDate?.let {
                TaskTime.shiftToDate(existing.due, existing.end, it, zone, 9, 0)
            }
            val newTaskUuid = randomUuid()
            db.yiqi.tasksQueries.insertProjectTask(
                title = existing.title + titleSuffix,
                note = existing.note,
                priority = existing.priority,
                created = nowMillis,
                due = schedule?.due ?: existing.due,
                end = if (schedule == null) existing.end else schedule.end,
                project_id = existing.project_id,
                sort = newSort,
                uuid = newTaskUuid,
                updated_at = nowMillis,
            )
            val createdId = db.yiqi.tasksQueries.selectTaskIdByUuid(newTaskUuid).executeAsOne()
            if (existing.list_id != null) {
                db.yiqi.tasksQueries.setTaskList(existing.list_id, nowMillis, createdId)
            }

            // 复制存活子任务：按父子拓扑顺序逐层插入并重映射 parent_id
            val aliveSubs = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
            val oldIds = aliveSubs.map { it._id }.toSet()
            val pending = aliveSubs.toMutableList()
            val idMap = HashMap<Long, Long>()
            var guard = 0
            while (pending.isNotEmpty() && guard <= aliveSubs.size + 2) {
                guard++
                val ready = pending.filter { sub ->
                    val parent = sub.parent_id
                    parent == null || parent !in oldIds || parent in idMap
                }
                if (ready.isEmpty()) {
                    // 防御异常环路：剩余节点按根节点复制，保证不死循环
                    val fallback = pending.first()
                    insertDuplicatedSub(db, createdId, null as Long?, fallback, nowMillis)?.let { idMap[fallback._id] = it }
                    pending.remove(fallback)
                    continue
                }
                for (sub in ready) {
                    val parentId = sub.parent_id?.takeIf { it in oldIds }?.let { idMap[it] }
                    insertDuplicatedSub(db, createdId, parentId, sub, nowMillis)?.let { idMap[sub._id] = it }
                    pending.remove(sub)
                }
            }

            // 已排期才复制提醒；全部新 UUID、snooze = null
            if (existing.due != null) {
                val reminders = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()
                for (reminder in reminders) {
                    db.yiqi.remindersQueries.insertReminderFull(
                        task = createdId,
                        minutes = reminder.minutes,
                        snooze = null,
                        deleted = 0L,
                        uuid = randomUuid(),
                        updated_at = nowMillis,
                    )
                }
            }
            newTaskId = createdId
        }
        return newTaskId
    }

    private fun insertDuplicatedSub(
        db: Db,
        newTaskId: Long,
        parentId: Long?,
        source: Subs,
        nowMillis: Long,
    ): Long? {
        val newUuid = randomUuid()
        db.yiqi.subsQueries.insertSubTree(
            task = newTaskId,
            parent_id = parentId,
            title = source.title,
            done = 0L,
            priority = source.priority,
            sort = source.sort,
            deleted = 0L,
            uuid = newUuid,
            updated_at = nowMillis,
        )
        return db.yiqi.subsQueries.selectSubIdByUuid(newUuid).executeAsOneOrNull()
    }

    /** 多选提醒只影响未完成且有日期的待办，事务内重读，跳过同步期间失效的选择。 */
    fun replaceScheduledReminders(db: Db, ids: Set<Long>, minutes: List<Int>, now: Long): Int {
        require(minutes.all { it >= 0 })
        var changed = 0
        db.yiqi.transaction {
            for (id in ids) {
                val task = db.yiqi.tasksQueries.selectTaskById(id).executeAsOneOrNull() ?: continue
                if (task.deleted != 0L || task.done != 0L || task.due == null) continue
                if (Reminds.load(db, id).sorted() == minutes.distinct().sorted()) continue
                Reminds.replace(db, id, minutes, now)
                changed++
            }
        }
        return changed
    }
}
