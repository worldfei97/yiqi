package io.github.wufei.yiqi.android

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.ReminderScanner

/**
 * 提醒链路：每条提醒一支精确闹钟（id 做requestCode），到点发通知，
 * 通知带「完成 / 延后 10 分钟」；正文只由全局开关决定（旧版语义）。
 */
object Reminders {

    fun rescheduleAll(context: Context) {
        val app = context.app
        val am = context.getSystemService(AlarmManager::class.java)
        val rows = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList()
        val now = System.currentTimeMillis()
        // 先全量取消，避免已删提醒的旧闹钟残留
        for (r in rows) alarmPendingIntent(context, r._id)?.let { am.cancel(it) }
        val showIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_TASKS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        var scheduledCount = 0
        for (r in rows) {
            val task = app.db.yiqi.tasksQueries.selectTaskById(r.task).executeAsOneOrNull() ?: continue
            val trigger = ReminderScanner.triggerOf(task, r) ?: continue
            if (trigger <= now) continue
            val pi = alarmPendingIntent(context, r._id) ?: continue
            val usedAlarmClock = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
                // 使用系统闹钟级调度，锁屏与划掉后台后仍能高优先级唤醒
                runCatching {
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, showIntent), pi)
                }.isSuccess
            } else {
                false
            }
            if (!usedAlarmClock) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
            }
            scheduledCount++
        }
        if (scheduledCount > 0) {
            app.prefs.edit().putLong(PREF_LAST_SCHEDULED, now).apply()
        }
        KeepAliveService.sync(context)
    }

    /** 安排一次 5 秒后的强提醒测试闹钟（用于锁屏与后台清理实测）。 */
    fun scheduleTest(context: Context, delayMs: Long = 5_000L) {
        val am = context.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        val trigger = now + delayMs
        val pi = PendingIntent.getBroadcast(
            context,
            TEST_REQ_CODE,
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_TEST_ALARM),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val showIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_TASKS, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val usedAlarmClock = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
            runCatching {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, showIntent), pi)
            }.isSuccess
        } else {
            false
        }
        if (!usedAlarmClock) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
        }
        context.app.prefs.edit().putLong(PREF_LAST_SCHEDULED, now).apply()
    }

    private fun alarmPendingIntent(context: Context, reminderId: Long): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).setData(android.net.Uri.parse("task://reminder/$reminderId"))
        return try {
            PendingIntent.getBroadcast(context, reminderId.toInt(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        } catch (_: IllegalArgumentException) { null }
    }

    fun cancelNotification(context: Context, reminderId: Long) {
        context.getSystemService(android.app.NotificationManager::class.java).cancel("task", reminderId.toInt())
    }

    /** 通知正文只由全局开关决定（旧版语义）；抽纯函数供仪器断言两分支。 */
    fun bodyText(showTitle: Boolean, title: String): String = if (showTitle) title else "你有一条提醒"

    fun post(context: Context, reminderId: Long) {
        val app = context.app
        val row = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList().firstOrNull { it._id == reminderId } ?: return
        val taskRow = app.db.yiqi.tasksQueries.selectTaskById(row.task).executeAsOneOrNull() ?: return
        if (taskRow.deleted != 0L || taskRow.done != 0L) return
        val showTitle = app.prefs.getBoolean("show_title", false)
        val openIntent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_TASKS, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(
            context, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val complete = PendingIntent.getBroadcast(
            context, reminderId.toInt(),
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_COMPLETE).setData(android.net.Uri.parse("task://reminder/$reminderId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val snooze = PendingIntent.getBroadcast(
            context, reminderId.toInt(),
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_SNOOZE).setData(android.net.Uri.parse("task://reminder/$reminderId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(context, App.CHANNEL_REMINDERS)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("意栖")
            .setContentText(bodyText(showTitle, taskRow.title))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(if (showTitle) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .addAction(0, "完成", complete)
            .addAction(0, "延后 10 分钟", snooze)
            .setAutoCancel(true)
            .build()
        context.getSystemService(android.app.NotificationManager::class.java).notify("task", reminderId.toInt(), notification)
    }

    const val ACTION_COMPLETE = "io.github.wufei.yiqi.COMPLETE"
    const val ACTION_SNOOZE = "io.github.wufei.yiqi.SNOOZE"
    const val ACTION_DISMISS = "io.github.wufei.yiqi.DISMISS"
    const val ACTION_TEST_ALARM = "io.github.wufei.yiqi.TEST_ALARM"
    const val PREF_LAST_SCHEDULED = "last_alarm_scheduled"
    const val PREF_LAST_FIRED = "last_alarm_fired"
    const val PREF_ALARM_STRONG = "alarm_strong"
    const val PREF_ALARM_DURATION_SEC = "alarm_duration_sec"
    const val PREF_ALARM_SOUND_MODE = "alarm_sound_mode"
    const val PREF_ALARM_RINGTONE_URI = "alarm_ringtone_uri"
    const val PREF_ALARM_RINGTONE_NAME = "alarm_ringtone_name"
    const val SOUND_MODE_DEFAULT = "default"
    const val SOUND_MODE_CUSTOM = "custom"
    const val SOUND_MODE_VIBRATE_ONLY = "vibrate_only"
    private const val TEST_REQ_CODE = 9999
}

/** 到点广播：启动强提醒闹钟服务 / 处理完成、延后、关闭与每日维护。 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        when (intent.action) {
            App.ACTION_DAILY_MAINTENANCE -> {
                Recurrence.expand(app.db, System.currentTimeMillis())
                Reminders.rescheduleAll(context)
                Thread {
                    runCatching { app.runAutoBackupIfDue() }
                    runCatching { app.runTrashAutoPurgeIfEnabled() }
                }.start()
            }
            KeepAliveService.ACTION_RESTART_GUARD -> {
                KeepAliveService.sync(context)
            }
            Reminders.ACTION_COMPLETE -> {
                val id = reminderId(intent) ?: return
                val row = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList().firstOrNull { it._id == id }
                if (row != null) {
                    app.db.yiqi.tasksQueries.markCompleted(System.currentTimeMillis(), System.currentTimeMillis(), row.task)
                }
                ReminderAlarmService.stop(context)
                Reminders.cancelNotification(context, id)
                Reminders.rescheduleAll(context)
            }
            Reminders.ACTION_SNOOZE -> {
                val id = reminderId(intent) ?: return
                app.db.yiqi.remindersQueries.setSnooze(System.currentTimeMillis() + 10 * 60000L, id)
                ReminderAlarmService.stop(context)
                Reminders.cancelNotification(context, id)
                Reminders.rescheduleAll(context)
            }
            Reminders.ACTION_DISMISS -> {
                val id = reminderId(intent) ?: return
                ReminderAlarmService.stop(context)
                Reminders.cancelNotification(context, id)
            }
            Reminders.ACTION_TEST_ALARM -> {
                app.prefs.edit().putLong(Reminders.PREF_LAST_FIRED, System.currentTimeMillis()).apply()
                runCatching {
                    ContextCompat.startForegroundService(context, ReminderAlarmService.startTestIntent(context))
                }
            }
            else -> {
                val id = reminderId(intent) ?: return
                app.prefs.edit().putLong(Reminders.PREF_LAST_FIRED, System.currentTimeMillis()).apply()
                if (app.prefs.getBoolean(Reminders.PREF_ALARM_STRONG, true)) {
                    runCatching {
                        ContextCompat.startForegroundService(context, ReminderAlarmService.startIntent(context, id))
                    }.onFailure {
                        Reminders.post(context, id)
                    }
                } else {
                    Reminders.post(context, id)
                }
            }
        }
    }

    private fun reminderId(intent: Intent): Long? =
        intent.data?.lastPathSegment?.toLongOrNull()
}

/** 开机与更新后恢复未来提醒与后台守护。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.MY_PACKAGE_REPLACED") {
            val app = context.app
            Recurrence.expand(app.db, System.currentTimeMillis())
            Reminders.rescheduleAll(context)
            KeepAliveService.sync(context)
            ReminderMaintenanceJob.schedule(context)
        }
    }
}
