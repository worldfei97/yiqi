package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Reminders
import io.github.wufei.yiqi.db.Tasks

/**
 * 提醒触发时刻的判定逻辑（纯函数，两端通用）。
 * Android 的 AlarmManager 精确闹钟与桌面的 ScheduledExecutor 巡检共用同一口径：
 * 触发时刻 = 贪睡 ?: due - minutes*60000（即使设置了结束时间，也优先以开始时间 due 为准）。
 */
object ReminderScanner {

    /** 该提醒的触发时刻；任务不在册/已完成/无开始时刻或提醒已软删时返回 null（不提醒）。 */
    fun triggerOf(task: Tasks, reminder: Reminders): Long? {
        if (task.deleted != 0L || task.done != 0L || reminder.deleted != 0L) return null
        val anchor = task.due ?: return null
        return reminder.snooze ?: (anchor - reminder.minutes * 60000L)
    }
}
