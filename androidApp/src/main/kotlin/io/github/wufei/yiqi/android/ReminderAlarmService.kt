package io.github.wufei.yiqi.android

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat

/**
 * 强提醒闹钟前台服务：
 * 支持待办提醒与习惯未达标提醒；锁屏持续响铃与震动，提供「完成/打卡 · 延后 10 分钟 · 关闭」。
 */
class ReminderAlarmService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var currentReminderId: Long = -1L
    private var currentHabitId: Long = -1L
    private var currentAlarmTag: String? = null
    private var currentAlarmNotifId: Int = 0
    private var currentAlarmForegroundId: Int = 0
    private var currentAlarmNotification: Notification? = null
    private var currentIsTest = false
    private var timedOutStop = false

    private val autoStopRunnable = Runnable {
        timedOutStop = true
        val rid = currentReminderId
        val hid = currentHabitId
        stopSelf()
        if (hid > 0L) {
            Reminders.postHabit(applicationContext, hid)
        } else if (rid > 0L) {
            Reminders.post(applicationContext, rid)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val isTest = intent?.getBooleanExtra(EXTRA_TEST_MODE, false) == true
        val reminderId = intent?.getLongExtra(EXTRA_REMINDER_ID, -1L) ?: -1L
        val habitId = intent?.getLongExtra(EXTRA_HABIT_ID, -1L) ?: -1L
        val app = applicationContext.app
        val displayTitle: String
        val taskId: Long
        val dueMs: Long?
        when {
            isTest -> {
                displayTitle = "这是一条强提醒测试"
                taskId = -1L
                dueMs = System.currentTimeMillis()
            }
            habitId > 0L -> {
                val now = System.currentTimeMillis()
                val habit = Reminders.shouldFireHabitNow(app, habitId, now)
                if (habit == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val showTitle = app.prefs.getBoolean("show_title", false)
                displayTitle = Reminders.bodyText(showTitle, habit.title)
                taskId = -1L
                dueMs = now
            }
            else -> {
                if (reminderId <= 0L) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val row = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList().firstOrNull { it._id == reminderId }
                val taskRow = row?.let { app.db.yiqi.tasksQueries.selectTaskById(it.task).executeAsOneOrNull() }
                if (row == null || taskRow == null || taskRow.deleted != 0L || taskRow.done != 0L) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val showTitle = app.prefs.getBoolean("show_title", false)
                displayTitle = Reminders.bodyText(showTitle, taskRow.title)
                taskId = taskRow._id
                dueMs = taskRow.due
            }
        }

        currentReminderId = reminderId
        currentHabitId = habitId
        timedOutStop = false
        handler.removeCallbacks(autoStopRunnable)
        stopMediaAndVibration()

        val notification = if (habitId > 0L) {
            buildHabitAlarmNotification(habitId, displayTitle, dueMs)
        } else {
            buildAlarmNotification(reminderId, taskId, displayTitle, dueMs)
        }

        // 当前提醒用「tag + id」标识；新提醒接管前台服务前，先把上一条转成普通通知，
        // 避免并发强提醒在通知栏里被后一条直接覆盖（任务与习惯即使数字 id 相同也按 tag 区分）。
        val alarmTag = if (habitId > 0L) "habit" else "task"
        val alarmNotifId = when {
            isTest -> TEST_ALARM_NOTIF_ID
            habitId > 0L -> habitId.toInt()
            else -> reminderId.toInt()
        }
        // 前台通知无 tag，任务与习惯的数字 id 可能相同：习惯侧加偏移避免互相覆盖
        val alarmForegroundId = when {
            isTest -> TEST_ALARM_NOTIF_ID
            habitId > 0L -> HABIT_FG_NOTIF_OFFSET + habitId.toInt()
            else -> reminderId.toInt()
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        val previousNotification = currentAlarmNotification
        val previousTag = currentAlarmTag
        val previousId = currentAlarmNotifId
        if (previousNotification != null && previousTag != null && previousId != 0 &&
            (previousTag != alarmTag || previousId != alarmNotifId)
        ) {
            runCatching { notificationManager.notify(previousTag, previousId, previousNotification) }
        }

        currentAlarmTag = alarmTag
        currentAlarmNotifId = alarmNotifId
        currentAlarmForegroundId = alarmForegroundId
        currentAlarmNotification = notification
        currentIsTest = isTest
        activeAlarmKey.set(
            when {
                isTest -> "task:-99"
                habitId > 0L -> "habit:$habitId"
                else -> "task:$reminderId"
            },
        )

        val fgStarted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(alarmForegroundId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(alarmForegroundId, notification)
            }
        }.isSuccess
        if (!fgStarted) {
            // 前台服务启动失败时退回普通高优先级通知，保证提醒仍可见。
            runCatching { notificationManager.notify(alarmTag, alarmNotifId, notification) }
            stopSelf()
            return START_NOT_STICKY
        }

        val durationMs = app.prefs.getInt(Reminders.PREF_ALARM_DURATION_SEC, 60).coerceIn(15, 300) * 1000L
        acquireWakeLock(durationMs)
        startAlarmSound()
        startAlarmVibration()
        handler.postDelayed(autoStopRunnable, durationMs)
        return START_NOT_STICKY
    }

    private fun buildAlarmNotification(
        reminderId: Long,
        taskId: Long,
        displayTitle: String,
        dueMs: Long?,
    ): Notification {
        val fullScreenIntent = ReminderAlarmActivity.intent(this, reminderId, taskId, displayTitle, dueMs)
        val fullScreenPi = PendingIntent.getActivity(
            this,
            reminderId.toInt(),
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val completePi = PendingIntent.getBroadcast(
            this,
            reminderId.toInt(),
            Intent(this, AlarmReceiver::class.java)
                .setAction(Reminders.ACTION_COMPLETE)
                .setData(Uri.parse("task://reminder/$reminderId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val snoozePi = PendingIntent.getBroadcast(
            this,
            reminderId.toInt(),
            Intent(this, AlarmReceiver::class.java)
                .setAction(Reminders.ACTION_SNOOZE)
                .setData(Uri.parse("task://reminder/$reminderId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val dismissPi = PendingIntent.getBroadcast(
            this,
            reminderId.toInt(),
            Intent(this, AlarmReceiver::class.java)
                .setAction(Reminders.ACTION_DISMISS)
                .setData(Uri.parse("task://reminder/$reminderId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, App.CHANNEL_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("意栖 · 待办提醒")
            .setContentText(displayTitle)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPi)
            .setFullScreenIntent(fullScreenPi, true)
            .addAction(0, "完成", completePi)
            .addAction(0, "延后 10 分钟", snoozePi)
            .addAction(0, "关闭", dismissPi)
            .build()
    }

    private fun buildHabitAlarmNotification(
        habitId: Long,
        displayTitle: String,
        dueMs: Long?,
    ): Notification {
        val req = Reminders.habitAlarmRequestCode(habitId)
        val fullScreenIntent = ReminderAlarmActivity.habitIntent(this, habitId, displayTitle, dueMs)
        val fullScreenPi = PendingIntent.getActivity(
            this,
            req,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val checkInPi = PendingIntent.getBroadcast(
            this,
            req,
            Intent(this, AlarmReceiver::class.java)
                .setAction(Reminders.ACTION_HABIT_CHECKIN)
                .setData(Uri.parse("habit://reminder/$habitId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val snoozePi = PendingIntent.getBroadcast(
            this,
            req,
            Intent(this, AlarmReceiver::class.java)
                .setAction(Reminders.ACTION_HABIT_SNOOZE)
                .setData(Uri.parse("habit://reminder/$habitId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val dismissPi = PendingIntent.getBroadcast(
            this,
            req,
            Intent(this, AlarmReceiver::class.java)
                .setAction(Reminders.ACTION_HABIT_DISMISS)
                .setData(Uri.parse("habit://reminder/$habitId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, App.CHANNEL_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("意栖 · 习惯提醒")
            .setContentText(displayTitle)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPi)
            .setFullScreenIntent(fullScreenPi, true)
            .addAction(0, "打卡", checkInPi)
            .addAction(0, "延后 10 分钟", snoozePi)
            .addAction(0, "关闭", dismissPi)
            .build()
    }

    private fun acquireWakeLock(durationMs: Long) {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "yiqi:ReminderAlarmLock").apply {
                setReferenceCounted(false)
                acquire(durationMs + 5_000L)
            }
        }
    }

    private fun startAlarmSound() {
        val prefs = applicationContext.app.prefs
        val mode = prefs.getString(Reminders.PREF_ALARM_SOUND_MODE, Reminders.SOUND_MODE_DEFAULT)
            ?: Reminders.SOUND_MODE_DEFAULT
        if (mode == Reminders.SOUND_MODE_VIBRATE_ONLY) return

        val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val customUri = if (mode == Reminders.SOUND_MODE_CUSTOM) {
            prefs.getString(Reminders.PREF_ALARM_RINGTONE_URI, null)
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Uri.parse(it) }.getOrNull() }
        } else {
            null
        }

        val candidates = listOfNotNull(customUri, fallbackUri).distinct()
        for (uri in candidates) {
            val started = runCatching {
                player = MediaPlayer().apply {
                    setDataSource(this@ReminderAlarmService, uri)
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    isLooping = true
                    prepare()
                    start()
                }
            }.isSuccess
            if (started) return
            runCatching { player?.release() }
            player = null
        }
    }

    private fun startAlarmVibration() {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            if (vib == null || !vib.hasVibrator()) return
            vibrator = vib
            val effect = VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vib.vibrate(
                    effect,
                    VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build(),
                )
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(
                    effect,
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
                )
            }
        }
    }

    private fun stopMediaAndVibration() {
        runCatching {
            player?.apply {
                if (isPlaying) stop()
                release()
            }
        }
        player = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoStopRunnable)
        stopMediaAndVibration()
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
        if (currentIsTest) {
            runCatching { getSystemService(NotificationManager::class.java).cancel("task", TEST_ALARM_NOTIF_ID) }
        }
        activeAlarmKey.set(null)
        sendBroadcast(Intent(ACTION_ALARM_STOPPED).setPackage(packageName))
        super.onDestroy()
    }

    companion object {
        private const val TEST_ALARM_NOTIF_ID = 9005
        private const val HABIT_FG_NOTIF_OFFSET = 1_000_000
        private val activeAlarmKey = java.util.concurrent.atomic.AtomicReference<String?>(null)
        const val EXTRA_REMINDER_ID = "reminder_id"
        const val EXTRA_HABIT_ID = "habit_id"
        const val EXTRA_TEST_MODE = "test_mode"
        const val ACTION_STOP = "io.github.wufei.yiqi.STOP_ALARM_SERVICE"
        const val ACTION_ALARM_STOPPED = "io.github.wufei.yiqi.ALARM_STOPPED"

        fun startIntent(context: Context, reminderId: Long): Intent =
            Intent(context, ReminderAlarmService::class.java).putExtra(EXTRA_REMINDER_ID, reminderId)

        fun startHabitIntent(context: Context, habitId: Long): Intent =
            Intent(context, ReminderAlarmService::class.java).putExtra(EXTRA_HABIT_ID, habitId)

        fun startTestIntent(context: Context): Intent =
            Intent(context, ReminderAlarmService::class.java)
                .putExtra(EXTRA_REMINDER_ID, -99L)
                .putExtra(EXTRA_TEST_MODE, true)

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, ReminderAlarmService::class.java))
            }
        }

        /** 仅当目标提醒仍是当前响铃的那一条时才停止服务，避免旧通知误停新提醒。 */
        fun stopFor(context: Context, alarmKey: String) {
            if (activeAlarmKey.get() == alarmKey) stop(context)
        }
    }
}
