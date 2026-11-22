package io.github.wufei.yiqi.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.ReminderScanner

/**
 * 周期性后台兜底巡检服务（基于系统 JobScheduler，15 分钟周期 + 重启持久化）：
 * 1. 展开重复任务未来实例并重新挂载系统闹钟；
 * 2. 若应用此前被系统冻结导致个别提醒错过了原触发窗口（最近 30 分钟内），自动补发通知避免漏提醒。
 */
class ReminderMaintenanceJob : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext.app
        val now = System.currentTimeMillis()
        val lastCheck = app.prefs.getLong(PREF_LAST_JOB_CHECK, now - CATCH_UP_WINDOW_MS)
        val windowStart = maxOf(lastCheck, now - CATCH_UP_WINDOW_MS)

        runCatching {
            Recurrence.expand(app.db, now)
            val rows = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            for (r in rows) {
                val task = app.db.yiqi.tasksQueries.selectTaskById(r.task).executeAsOneOrNull() ?: continue
                val trigger = ReminderScanner.triggerOf(task, r) ?: continue
                if (trigger in (windowStart + 1)..now) {
                    Reminders.post(applicationContext, r._id)
                }
            }
            Reminders.rescheduleAll(applicationContext)
            app.runAutoBackupIfDue()
            app.runTrashAutoPurgeIfEnabled()
            app.prefs.edit().putLong(PREF_LAST_JOB_CHECK, now).apply()
        }

        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = true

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
