@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.ReminderScanner
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant

/**
 * 周期性后台兜底巡检服务（基于系统 JobScheduler，15 分钟周期 + 重启持久化）：
 * 1. 重新挂载待办与习惯系统闹钟；
 * 2. 若应用此前被系统冻结导致待办或未达标习惯错过了原触发窗口（最近 30 分钟内），自动补发通知避免漏提醒。
 */
class ReminderMaintenanceJob : JobService() {

    @Volatile
    private var stopped = false

    @Volatile
    private var workerThread: Thread? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext.app
        stopped = false
        val thread = Thread({
            try {
                val now = System.currentTimeMillis()
                val lastCheck = app.prefs.getLong(PREF_LAST_JOB_CHECK, now - CATCH_UP_WINDOW_MS)
                val windowStart = maxOf(lastCheck, now - CATCH_UP_WINDOW_MS)

                runCatching {
                    val activeRows = app.db.yiqi.remindersQueries.selectActiveRemindersWithTask().executeAsList()
                    for (r in activeRows) {
                        if (stopped || Thread.currentThread().isInterrupted) return@runCatching
                        val due = r.task_due ?: continue
                        val trigger = r.snooze ?: (due - r.minutes * 60_000L)
                        if (trigger in (windowStart + 1)..now) {
                            // 已正常触发 / 已关闭 / 已延后 / 已完成的同一触发点不再重复补偿
                            if (Reminders.isTaskFired(applicationContext, r._id, trigger)) continue
                            Reminders.post(applicationContext, r._id)
                            Reminders.markTaskFired(applicationContext, r._id, trigger)
                        }
                    }

                    val today = HabitMath.todayDate(now, Ui.zone)
                    val todayYmd = HabitMath.toYmd(today).toLong()
                    val habits = app.db.yiqi.habitsQueries.selectActiveHabits().executeAsList()
                    val logsByHabit = app.db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
                        .filter { it.deleted == 0L }
                        .groupBy { it.habit }
                    for (h in habits) {
                        if (stopped || Thread.currentThread().isInterrupted) return@runCatching
                        val remindMin = h.remind_time?.toInt() ?: continue
                        if (remindMin !in 0 until 1440) continue
                        val hLogs = logsByHabit[h._id].orEmpty()
                        val todayLog = hLogs.firstOrNull { it.log_date == todayYmd }
                        val weekDone = HabitMath.weekCompletedDays(h, hLogs, today)
                        if (!HabitMath.shouldFireHabitReminder(h, todayLog, today, weekDone)) continue
                        val todayTrigger = today.atTime(remindMin / 60, remindMin % 60).toInstant(Ui.zone).toEpochMilliseconds()
                        if (todayTrigger in (windowStart + 1)..now) {
                            if (Reminders.isHabitFired(applicationContext, h._id, todayTrigger)) continue
                            Reminders.postHabit(applicationContext, h._id)
                            Reminders.markHabitFired(applicationContext, h._id, todayTrigger)
                        }
                    }

                    if (stopped || Thread.currentThread().isInterrupted) return@runCatching
                    Reminders.rescheduleAllSync(applicationContext)

                    // 后台增量云同步（复用并发锁、失败退避与 UI 状态刷新）
                    if (!stopped && !Thread.currentThread().isInterrupted &&
                        app.isAutoSyncEnabled() && app.syncEngine.currentSession() != null
                    ) {
                        val syncRes = app.runAutoSyncIfDue(minIntervalMs = 0L)
                        if (syncRes?.isSuccess == true) {
                            Reminders.rescheduleAllSync(applicationContext)
                        }
                    }

                    if (stopped || Thread.currentThread().isInterrupted) return@runCatching
                    app.runAutoBackupIfDue()
                    if (stopped || Thread.currentThread().isInterrupted) return@runCatching
                    app.runTrashAutoPurgeIfEnabled()
                    app.prefs.edit().putLong(PREF_LAST_JOB_CHECK, now).apply()
                }
            } finally {
                workerThread = null
                jobFinished(params, false)
            }
        }, "yiqi-maintenance-job")
        workerThread = thread
        thread.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        stopped = true
        workerThread?.interrupt()
        return true
    }

    companion object {
        private const val JOB_ID = 7101
        private const val INTERVAL_MS = 15 * 60 * 1000L
        private const val CATCH_UP_WINDOW_MS = 30 * 60 * 1000L
        private const val PREF_LAST_JOB_CHECK = "last_maintenance_job_check"

        fun schedule(context: Context) {
            runCatching {
                val js = context.getSystemService(JobScheduler::class.java)
                if (js.getPendingJob(JOB_ID) != null) return
                val info = JobInfo.Builder(JOB_ID, ComponentName(context, ReminderMaintenanceJob::class.java))
                    .setPeriodic(INTERVAL_MS)
                    .setPersisted(true)
                    .build()
                js.schedule(info)
            }
        }
    }
}
