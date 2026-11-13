package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Reminders
import io.github.wufei.yiqi.db.Tasks

/**
 * 桌面提醒巡检的判定逻辑（纯函数，两端通用）。
 * Android 的 AlarmManager 精确闹钟与桌面的 ScheduledExecutor 巡检共用同一口径：
 * 触发时刻 = 贪睡 ?: COALESCE(end, due) - minutes*60000。
 */
object ReminderScanner {

    /** 该提醒的触发时刻；任务不在册/已完成/无时刻时返回 null（不提醒）。 */
    fun triggerOf(task: Tasks, reminder: Reminders): Long? {
        if (task.deleted != 0L || task.done != 0L || task.due == null) return null
        val deadline = task.end ?: task.due!!
        return reminder.snooze ?: (deadline - reminder.minutes * 60000L)
    }
}
