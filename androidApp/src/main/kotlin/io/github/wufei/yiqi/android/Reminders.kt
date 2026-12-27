package io.github.wufei.yiqi.android

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.ReminderScanner
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Habits
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 提醒链路：
 * - 待办：每条提醒一支精确闹钟（requestCode = reminderId, URI task://reminder/{id}, 通知 tag "task"）
 * - 习惯：每个习惯一支精确闹钟（requestCode = 1_000_000 + habitId, URI habit://reminder/{id}, 通知 tag "habit"），
 *   到点实时查库判定 `HabitMath.shouldFireHabitReminder`，已达标或休息日静默跳过并重排下一有效日。
 */
object Reminders {

    internal const val HABIT_REQ_OFFSET = 1_000_000L
    internal const val HABIT_SNOOZE_REQ_OFFSET = 2_000_000L

    internal fun habitAlarmRequestCode(habitId: Long): Int = (HABIT_REQ_OFFSET + habitId).toInt()
    internal fun habitSnoozeRequestCode(habitId: Long): Int = (HABIT_SNOOZE_REQ_OFFSET + habitId).toInt()

    private val rescheduleExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "yiqi-reminders").apply { isDaemon = true }
    }
    private val reschedulePending = AtomicBoolean(false)

    /**
     * 异步合并重排全部提醒闹钟（主线程零阻塞）。
     * 若短时间内连续触发多次保存/同步，自动合并为最少一次实际重排。
     */
    fun rescheduleAll(context: Context) {
        val appCtx = context.applicationContext
        if (!reschedulePending.compareAndSet(false, true)) return
        rescheduleExecutor.execute {
            try {
                while (reschedulePending.compareAndSet(true, false)) {
                    runCatching { rescheduleAllSync(appCtx) }
                }
            } finally {
                reschedulePending.set(false)
            }
        }
    }

    /** 同步执行全量重排（仅在后台线程/维护任务中调用），待办调度采用单 JOIN 查询消除 N+1。 */
    fun rescheduleAllSync(context: Context) {
        val app = context.app
        val am = context.getSystemService(AlarmManager::class.java)
        val allRows = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList()
        val now = System.currentTimeMillis()
        // 先全量取消，避免已删提醒的旧闹钟残留
        for (r in allRows) alarmPendingIntent(context, r._id)?.let { am.cancel(it) }
        val taskShowIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_TASKS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        var scheduledCount = 0
        val activeRows = app.db.yiqi.remindersQueries.selectActiveRemindersWithTask().executeAsList()
        for (r in activeRows) {
            val due = r.task_due ?: continue
            val trigger = r.snooze ?: (due - r.minutes * 60_000L)
            if (trigger <= now) continue
            val pi = alarmPendingIntent(context, r._id) ?: continue
            scheduleAlarm(am, trigger, taskShowIntent, pi)
            scheduledCount++
        }

        // 习惯智能提醒：先取消全部历史习惯闹钟，再为活跃且设了提醒时刻的习惯排下一有效触发日
        val allHabits = app.db.yiqi.habitsQueries.selectAllHabits().executeAsList()
        for (h in allHabits) {
            habitAlarmPendingIntent(context, h._id)?.let { am.cancel(it) }
            if (h.deleted != 0L || h.archived != 0L || h.remind_time == null) {
                habitSnoozePendingIntent(context, h._id)?.let { am.cancel(it) }
            }
        }
        // 裁剪已失效/过期的已触发记录，避免 prefs 无限增长
        val activeHabitIds = allHabits.asSequence()
            .filter { it.deleted == 0L && it.archived == 0L && it.remind_time != null }
            .map { it._id }
            .toHashSet()
        pruneFiredPrefs(context, activeRows.mapTo(HashSet()) { it._id }, activeHabitIds, now)
        val logsByHabit = app.db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy { it.habit }
        val habitShowIntent = PendingIntent.getActivity(
            context,
            HABIT_SHOW_REQ_CODE,
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_HABITS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        for (h in allHabits) {
            if (h.deleted != 0L || h.archived != 0L || h.remind_time == null) continue
            val trigger = HabitMath.nextReminderTriggerMillis(h, logsByHabit[h._id].orEmpty(), now, Ui.zone) ?: continue
            val pi = habitAlarmPendingIntent(context, h._id) ?: continue
            scheduleAlarm(am, trigger, habitShowIntent, pi)
            scheduledCount++
        }

        if (scheduledCount > 0) {
            app.prefs.edit().putLong(PREF_LAST_SCHEDULED, now).apply()
        }
        KeepAliveService.sync(context)
    }

    fun rescheduleHabit(context: Context, habitId: Long) {
        val app = context.app
        val am = context.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        habitAlarmPendingIntent(context, habitId)?.let { am.cancel(it) }
        val habit = app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull()
        if (habit != null && habit.deleted == 0L && habit.archived == 0L && habit.remind_time != null) {
            val logs = app.db.yiqi.habit_logsQueries.selectLogsForHabit(habitId).executeAsList()
            val trigger = HabitMath.nextReminderTriggerMillis(habit, logs, now, Ui.zone)
            if (trigger != null) {
                val showIntent = PendingIntent.getActivity(
                    context,
                    HABIT_SHOW_REQ_CODE,
                    Intent(context, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_OPEN_HABITS, true)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                habitAlarmPendingIntent(context, habitId)?.let { pi ->
                    scheduleAlarm(am, trigger, showIntent, pi)
                    app.prefs.edit().putLong(PREF_LAST_SCHEDULED, now).apply()
                }
            }
        } else {
            // 习惯已删除/归档/关闭提醒：同步清理残留的贪睡闹钟
            habitSnoozePendingIntent(context, habitId)?.let { am.cancel(it) }
        }
        KeepAliveService.sync(context)
    }

    fun scheduleHabitSnooze(context: Context, habitId: Long, delayMs: Long = 10 * 60_000L) {
        val am = context.getSystemService(AlarmManager::class.java)
        val trigger = System.currentTimeMillis() + delayMs
        val pi = habitSnoozePendingIntent(context, habitId) ?: return
        val showIntent = PendingIntent.getActivity(
            context,
            HABIT_SHOW_REQ_CODE,
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_HABITS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        scheduleAlarm(am, trigger, showIntent, pi)
    }

    fun cancelHabitSnooze(context: Context, habitId: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        habitSnoozePendingIntent(context, habitId)?.let { am.cancel(it) }
    }

    private fun scheduleAlarm(
        am: AlarmManager,
        trigger: Long,
        showIntent: PendingIntent,
        pi: PendingIntent,
    ) {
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
        scheduleAlarm(am, trigger, showIntent, pi)
        context.app.prefs.edit().putLong(PREF_LAST_SCHEDULED, now).apply()
    }

    private fun alarmPendingIntent(context: Context, reminderId: Long): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).setData(Uri.parse("task://reminder/$reminderId"))
        return try {
            PendingIntent.getBroadcast(
                context, reminderId.toInt(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } catch (_: IllegalArgumentException) { null }
    }

    private fun habitAlarmPendingIntent(context: Context, habitId: Long): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).setData(Uri.parse("habit://reminder/$habitId"))
        return try {
            PendingIntent.getBroadcast(
                context, habitAlarmRequestCode(habitId), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } catch (_: IllegalArgumentException) { null }
    }

    private fun habitSnoozePendingIntent(context: Context, habitId: Long): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).setData(Uri.parse("habit://snooze/$habitId"))
        return try {
            PendingIntent.getBroadcast(
                context, habitSnoozeRequestCode(habitId), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } catch (_: IllegalArgumentException) { null }
    }

    fun cancelNotification(context: Context, reminderId: Long) {
        context.getSystemService(android.app.NotificationManager::class.java).cancel("task", reminderId.toInt())
    }

    fun cancelHabitNotification(context: Context, habitId: Long) {
        context.getSystemService(android.app.NotificationManager::class.java).cancel("habit", habitId.toInt())
    }

    // ------------------------------------------------------------------
    // 已触发/已关闭触发点记录（防止维护任务对同一触发点重复补偿推送）
    // ------------------------------------------------------------------

    private const val PREF_FIRED_TASK_PREFIX = "fired_task:"
    private const val PREF_FIRED_HABIT_PREFIX = "fired_habit:"
    private const val FIRED_KEY_RETENTION_MS = 7L * 24L * 60L * 60L * 1000L

    /** 待办提醒当前触发点：snooze 优先，否则 due - minutes。 */
    internal fun taskTriggerMillis(app: App, reminderId: Long): Long? {
        val row = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            .firstOrNull { it._id == reminderId } ?: return null
        val due = app.db.yiqi.tasksQueries.selectTaskById(row.task).executeAsOneOrNull()?.due ?: return null
        return row.snooze ?: (due - row.minutes * 60_000L)
    }

    /** 习惯今日提醒触发点（今天 remind_time 对应的本地毫秒）。 */
    internal fun habitTodayTriggerMillis(habit: Habits, nowMillis: Long): Long? {
        val minute = habit.remind_time?.toInt() ?: return null
        if (minute !in 0 until 1440) return null
        return HabitMath.todayDate(nowMillis, Ui.zone)
            .atTime(minute / 60, minute % 60)
            .toInstant(Ui.zone)
            .toEpochMilliseconds()
    }

    internal fun markTaskFired(context: Context, reminderId: Long, triggerMillis: Long) {
        context.app.prefs.edit().putLong(PREF_FIRED_TASK_PREFIX + reminderId, triggerMillis).apply()
    }

    internal fun markHabitFired(context: Context, habitId: Long, triggerMillis: Long) {
        context.app.prefs.edit().putLong(PREF_FIRED_HABIT_PREFIX + habitId, triggerMillis).apply()
    }

    internal fun isTaskFired(context: Context, reminderId: Long, triggerMillis: Long): Boolean =
        context.app.prefs.getLong(PREF_FIRED_TASK_PREFIX + reminderId, Long.MIN_VALUE) == triggerMillis

    internal fun isHabitFired(context: Context, habitId: Long, triggerMillis: Long): Boolean =
        context.app.prefs.getLong(PREF_FIRED_HABIT_PREFIX + habitId, Long.MIN_VALUE) == triggerMillis

    /** 仅保留仍在活跃集合中且未超过保留期的已触发记录。 */
    internal fun pruneFiredPrefs(
        context: Context,
        activeTaskIds: Set<Long>,
        activeHabitIds: Set<Long>,
        nowMillis: Long,
    ) {
        val prefs = context.app.prefs
        val editor = prefs.edit()
        for ((key, value) in prefs.all) {
            val ts = (value as? Long) ?: continue
            when {
                key.startsWith(PREF_FIRED_TASK_PREFIX) -> {
                    val id = key.removePrefix(PREF_FIRED_TASK_PREFIX).toLongOrNull()
                    if (id == null || id !in activeTaskIds || nowMillis - ts > FIRED_KEY_RETENTION_MS) {
                        editor.remove(key)
                    }
                }
                key.startsWith(PREF_FIRED_HABIT_PREFIX) -> {
                    val id = key.removePrefix(PREF_FIRED_HABIT_PREFIX).toLongOrNull()
                    if (id == null || id !in activeHabitIds || nowMillis - ts > FIRED_KEY_RETENTION_MS) {
                        editor.remove(key)
                    }
                }
            }
        }
        editor.apply()
    }

    /** 通知正文只由全局开关决定（旧版语义）；抽纯函数供仪器断言两分支。 */
    fun bodyText(showTitle: Boolean, title: String): String = if (showTitle) title else "你有一条提醒"

    /** 触发前实时查库校验：未归档、今天应执行且尚未达标才允许响铃/发通知，否则静默跳过。 */
    fun shouldFireHabitNow(app: App, habitId: Long, nowMillis: Long): Habits? {
        val habit = app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull() ?: return null
        val today = HabitMath.todayDate(nowMillis, Ui.zone)
        val todayYmd = HabitMath.toYmd(today).toLong()
        val logs = app.db.yiqi.habit_logsQueries.selectLogsForHabit(habitId).executeAsList()
        val todayLog = logs.firstOrNull { it.log_date == todayYmd }
        val weekDone = HabitMath.weekCompletedDays(habit, logs, today)
        return if (HabitMath.shouldFireHabitReminder(habit, todayLog, today, weekDone)) habit else null
    }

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
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_COMPLETE).setData(Uri.parse("task://reminder/$reminderId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val snooze = PendingIntent.getBroadcast(
            context, reminderId.toInt(),
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_SNOOZE).setData(Uri.parse("task://reminder/$reminderId")),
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

    fun postHabit(context: Context, habitId: Long) {
        val app = context.app
        val habit = shouldFireHabitNow(app, habitId, System.currentTimeMillis()) ?: return
        val showTitle = app.prefs.getBoolean("show_title", false)
        val openIntent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_HABITS, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(
            context, HABIT_SHOW_REQ_CODE, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val checkIn = PendingIntent.getBroadcast(
            context, habitAlarmRequestCode(habitId),
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_HABIT_CHECKIN).setData(Uri.parse("habit://reminder/$habitId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val snooze = PendingIntent.getBroadcast(
            context, habitAlarmRequestCode(habitId),
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_HABIT_SNOOZE).setData(Uri.parse("habit://reminder/$habitId")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(context, App.CHANNEL_REMINDERS)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("意栖 · 习惯提醒")
            .setContentText(bodyText(showTitle, habit.title))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(if (showTitle) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .addAction(0, "打卡", checkIn)
            .addAction(0, "延后 10 分钟", snooze)
            .setAutoCancel(true)
            .build()
        context.getSystemService(android.app.NotificationManager::class.java).notify("habit", habitId.toInt(), notification)
    }

    const val ACTION_COMPLETE = "io.github.wufei.yiqi.COMPLETE"
    const val ACTION_SNOOZE = "io.github.wufei.yiqi.SNOOZE"
    const val ACTION_DISMISS = "io.github.wufei.yiqi.DISMISS"
    const val ACTION_HABIT_CHECKIN = "io.github.wufei.yiqi.HABIT_CHECKIN"
    const val ACTION_HABIT_SNOOZE = "io.github.wufei.yiqi.HABIT_SNOOZE"
    const val ACTION_HABIT_DISMISS = "io.github.wufei.yiqi.HABIT_DISMISS"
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
    private const val HABIT_SHOW_REQ_CODE = 9998
}

/** 到点广播：启动强提醒闹钟服务 / 处理待办与习惯打卡、延后、关闭与每日维护。 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        when (intent.action) {
            App.ACTION_DAILY_MAINTENANCE -> {
                Reminders.rescheduleAll(context)
                Thread {
                    runCatching { app.runAutoBackupIfDue() }
                    runCatching { app.runTrashAutoPurgeIfEnabled() }
                }.start()
                // 续挂下一次每日维护闹钟
                runCatching {
                    val am = context.getSystemService(AlarmManager::class.java)
                    val pi = PendingIntent.getBroadcast(
                        context, 0,
                        Intent(context, AlarmReceiver::class.java).setAction(App.ACTION_DAILY_MAINTENANCE),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 86_400_000L, pi)
                }
            }
            KeepAliveService.ACTION_RESTART_GUARD -> {
                KeepAliveService.sync(context)
            }
            Reminders.ACTION_COMPLETE -> {
                val id = reminderId(intent) ?: return
                val trigger = Reminders.taskTriggerMillis(app, id)
                val row = app.db.yiqi.remindersQueries.selectAllReminders().executeAsList().firstOrNull { it._id == id }
                if (row != null) {
                    app.db.yiqi.tasksQueries.markCompleted(System.currentTimeMillis(), System.currentTimeMillis(), row.task)
                }
                if (trigger != null) Reminders.markTaskFired(context, id, trigger)
                ReminderAlarmService.stopFor(context, "task:$id")
                Reminders.cancelNotification(context, id)
                Reminders.rescheduleAll(context)
                app.notifyDataChanged()
            }
            Reminders.ACTION_SNOOZE -> {
                val id = reminderId(intent) ?: return
                val now = System.currentTimeMillis()
                val trigger = Reminders.taskTriggerMillis(app, id)
                app.db.yiqi.remindersQueries.setSnooze(now + 10 * 60000L, now, id)
                if (trigger != null) Reminders.markTaskFired(context, id, trigger)
                ReminderAlarmService.stopFor(context, "task:$id")
                Reminders.cancelNotification(context, id)
                Reminders.rescheduleAll(context)
                app.notifyDataChanged()
            }
            Reminders.ACTION_DISMISS -> {
                val id = reminderId(intent) ?: return
                val trigger = Reminders.taskTriggerMillis(app, id)
                if (trigger != null) Reminders.markTaskFired(context, id, trigger)
                ReminderAlarmService.stopFor(context, "task:$id")
                Reminders.cancelNotification(context, id)
            }
            Reminders.ACTION_HABIT_CHECKIN -> {
                val habitId = reminderId(intent) ?: return
                val now = System.currentTimeMillis()
                val habit = app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull()
                if (habit != null && habit.deleted == 0L) {
                    val ymd = HabitMath.todayYmd(now, Ui.zone).toLong()
                    HabitCheckIn.incrementDay(app.db, habit, ymd, 1, now)
                    Reminders.habitTodayTriggerMillis(habit, now)?.let {
                        Reminders.markHabitFired(context, habitId, it)
                    }
                }
                ReminderAlarmService.stopFor(context, "habit:$habitId")
                Reminders.cancelHabitNotification(context, habitId)
                Reminders.cancelHabitSnooze(context, habitId)
                Reminders.rescheduleHabit(context, habitId)
                app.notifyDataChanged()
            }
            Reminders.ACTION_HABIT_SNOOZE -> {
                val habitId = reminderId(intent) ?: return
                val now = System.currentTimeMillis()
                app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull()?.let { habit ->
                    Reminders.habitTodayTriggerMillis(habit, now)?.let {
                        Reminders.markHabitFired(context, habitId, it)
                    }
                }
                Reminders.scheduleHabitSnooze(context, habitId)
                ReminderAlarmService.stopFor(context, "habit:$habitId")
                Reminders.cancelHabitNotification(context, habitId)
            }
            Reminders.ACTION_HABIT_DISMISS -> {
                val habitId = reminderId(intent) ?: return
                val now = System.currentTimeMillis()
                app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull()?.let { habit ->
                    Reminders.habitTodayTriggerMillis(habit, now)?.let {
                        Reminders.markHabitFired(context, habitId, it)
                    }
                }
                ReminderAlarmService.stopFor(context, "habit:$habitId")
                Reminders.cancelHabitNotification(context, habitId)
            }
            Reminders.ACTION_TEST_ALARM -> {
                app.prefs.edit().putLong(Reminders.PREF_LAST_FIRED, System.currentTimeMillis()).apply()
                runCatching {
                    ContextCompat.startForegroundService(context, ReminderAlarmService.startTestIntent(context))
                }
            }
            else -> {
                if (intent.data?.scheme == "habit") {
                    val habitId = reminderId(intent) ?: return
                    val now = System.currentTimeMillis()
                    val habit = Reminders.shouldFireHabitNow(app, habitId, now)
                    if (habit == null) {
                        // 静默跳过（已打卡 / 本周已达标 / 休息日 / 已归档），仅重排下一有效触发日
                        Reminders.rescheduleHabit(context, habitId)
                        return
                    }
                    app.prefs.edit().putLong(Reminders.PREF_LAST_FIRED, now).apply()
                    // 仅对常规闹钟记录已触发时间戳，避免跨午夜的延后闹钟误吞次日提醒补偿
                    if (intent.data?.host != "snooze") {
                        Reminders.habitTodayTriggerMillis(habit, now)?.takeIf { it <= now }?.let {
                            Reminders.markHabitFired(context, habitId, it)
                        }
                    }
                    Reminders.rescheduleHabit(context, habitId)
                    if (app.prefs.getBoolean(Reminders.PREF_ALARM_STRONG, true)) {
                        runCatching {
                            ContextCompat.startForegroundService(context, ReminderAlarmService.startHabitIntent(context, habitId))
                        }.onFailure {
                            Reminders.postHabit(context, habitId)
                        }
                    } else {
                        Reminders.postHabit(context, habitId)
                    }
                    return
                }
                val id = reminderId(intent) ?: return
                app.prefs.edit().putLong(Reminders.PREF_LAST_FIRED, System.currentTimeMillis()).apply()
                Reminders.taskTriggerMillis(app, id)?.let {
                    Reminders.markTaskFired(context, id, it)
                }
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
            Reminders.rescheduleAll(context)
            KeepAliveService.sync(context)
            ReminderMaintenanceJob.schedule(context)
        }
    }
}
