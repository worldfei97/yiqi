package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime

/**
 * 待办改期统一事务业务层（Android / Windows 双端共用）。
 *
 * 共同不变量：
 * - 仅更新 tasks.due / tasks.end 与 reminders.snooze（清除旧贪睡），不触碰其它任务字段；
 * - 保留原有提醒偏移（minutes）与 UUID，不重建提醒；
 * - 提醒为空（已关闭提醒）的任务绝不自动补默认提醒；
 * - 批量改期在单事务内完成，任意异常全量回滚，绝不部分成功。
 */
@OptIn(ExperimentalTime::class)
object TaskReschedule {

    /**
     * 将单条待办改期到 [targetDate]，保留原本地时分与持续时长，并清除旧 snooze。
     * 任务不存在或已软删时返回 null。
     */
    fun rescheduleTaskToDate(
        db: Db,
        taskId: Long,
        targetDate: LocalDate,
        zone: TimeZone,
        nowMillis: Long,
        fallbackHour: Int = 9,
        fallbackMinute: Int = 0,
    ): TaskTime.SchedulePair? {
        var result: TaskTime.SchedulePair? = null
        db.yiqi.transaction {
            val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
            if (existing == null || existing.deleted != 0L) return@transaction
            val pair = TaskTime.shiftToDate(
                oldDue = existing.due,
                oldEnd = existing.end,
                targetDate = targetDate,
                zone = zone,
                fallbackHour = fallbackHour,
                fallbackMinute = fallbackMinute,
            )
            applyReschedule(db, taskId, pair, nowMillis)
            result = pair
        }
        return result
    }

    /**
     * 批量将待办改期到 [targetDate]（单事务）。不存在或已软删的任务跳过，返回实际更新条数。
     * [beforeUpdate] 为可选的校验/钩子（测试事务回滚也使用它），抛出异常时整个事务回滚。
     */
    fun rescheduleTasksToDate(
        db: Db,
        taskIds: Collection<Long>,
        targetDate: LocalDate,
        zone: TimeZone,
        nowMillis: Long,
        fallbackHour: Int = 9,
        fallbackMinute: Int = 0,
        beforeUpdate: ((Tasks) -> Unit)? = null,
    ): Int {
        var updated = 0
        db.yiqi.transaction {
            for (taskId in taskIds.distinct()) {
                val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
                if (existing == null || existing.deleted != 0L) continue
                beforeUpdate?.invoke(existing)
                val pair = TaskTime.shiftToDate(
                    oldDue = existing.due,
                    oldEnd = existing.end,
                    targetDate = targetDate,
                    zone = zone,
                    fallbackHour = fallbackHour,
                    fallbackMinute = fallbackMinute,
                )
                applyReschedule(db, taskId, pair, nowMillis)
                updated++
            }
        }
        return updated
    }

    /**
     * 将待办调整到精确起止时间（日历拖动 / 精确时间编辑），规范化非法结束时间：
     * `effectiveEnd = newEnd?.takeIf { it > newDue }`。任务不存在或已软删时返回 false。
     */
    fun rescheduleTaskRange(
        db: Db,
        taskId: Long,
        newDue: Long,
        newEnd: Long?,
        nowMillis: Long,
    ): Boolean {
        var updated = false
        db.yiqi.transaction {
            val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
            if (existing == null || existing.deleted != 0L) return@transaction
            val effectiveEnd = newEnd?.takeIf { it > newDue }
            applyReschedule(db, taskId, TaskTime.SchedulePair(due = newDue, end = effectiveEnd), nowMillis)
            updated = true
        }
        return updated
    }

    private fun applyReschedule(
        db: Db,
        taskId: Long,
        pair: TaskTime.SchedulePair,
        nowMillis: Long,
    ) {
        db.yiqi.tasksQueries.setTaskDue(pair.due, pair.end, nowMillis, taskId)
        db.yiqi.remindersQueries.clearSnoozeForTask(nowMillis, taskId)
    }
}
