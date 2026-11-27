package io.github.wufei.yiqi.android

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.ReminderScanner

/**
 * 后台常驻守护前台服务：
 * 在通知栏保留一条低打扰的守护通知，降低被系统清理或从最近任务划掉时被回收的概率；
 * 仅在用户主动关闭「后台常驻守护」开关或系统应用管理中「强行停止」时停止。
 */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext.app
        if (!isEnabled(app)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildGuardNotification(app)
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(GUARD_NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(GUARD_NOTIF_ID, notification)
            }
        }.isSuccess
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = applicationContext.app
        if (isEnabled(app)) {
            // 部分机型划掉最近任务卡片时会尝试销毁服务，挂一个 1 秒后的兜底唤醒
            runCatching {
                val am = getSystemService(AlarmManager::class.java)
                val pi = PendingIntent.getBroadcast(
                    this,
                    GUARD_RESTART_REQ,
                    Intent(this, AlarmReceiver::class.java).setAction(ACTION_RESTART_GUARD),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 1_000L, pi)
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun buildGuardNotification(app: App): Notification {
        val now = System.currentTimeMillis()
        val pendingTaskCount = runCatching {
            val rows = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            rows.count { r ->
                val task = app.db.yiqi.tasksQueries.selectTaskById(r.task).executeAsOneOrNull() ?: return@count false
                val trigger = ReminderScanner.triggerOf(task, r) ?: return@count false
                trigger > now
            }
        }.getOrDefault(0)
        val pendingHabitCount = runCatching {
            val logsByHabit = app.db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
                .filter { it.deleted == 0L }
                .groupBy { it.habit }
            app.db.yiqi.habitsQueries.selectActiveHabits().executeAsList().count { h ->
                h.remind_time != null &&
                    HabitMath.nextReminderTriggerMillis(h, logsByHabit[h._id].orEmpty(), now, Ui.zone) != null
            }
        }.getOrDefault(0)
        val pendingCount = pendingTaskCount + pendingHabitCount

        val openPi = PendingIntent.getActivity(
            this,
            GUARD_OPEN_REQ,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_TASKS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val text = if (pendingCount > 0) {
            "后台运行中，共有 $pendingCount 条待办与习惯等待准时提醒"
        } else {
            "后台运行中，保障待办与习惯到点准时强提醒"
        }

        return NotificationCompat.Builder(this, App.CHANNEL_GUARD)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("意栖提醒守护中")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPi)
            .build()
    }

    companion object {
        const val PREF_KEEP_ALIVE = "keep_alive"
        const val ACTION_RESTART_GUARD = "io.github.wufei.yiqi.RESTART_GUARD"
        private const val GUARD_NOTIF_ID = 9002
        private const val GUARD_OPEN_REQ = 9003
        private const val GUARD_RESTART_REQ = 9004

        fun isEnabled(context: Context): Boolean =
            context.app.prefs.getBoolean(PREF_KEEP_ALIVE, true)

        fun sync(context: Context) {
            runCatching {
                val intent = Intent(context, KeepAliveService::class.java)
                if (isEnabled(context)) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.stopService(intent)
                }
            }
        }
    }
}
