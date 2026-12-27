package io.github.wufei.yiqi.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import io.github.wufei.yiqi.core.HabitMath

/**
 * 锁屏/全屏强提醒页面：
 * 闹钟触发后在锁屏之上点亮屏幕并展示待办或习惯内容，支持一键完成/打卡、延后 10 分钟或关闭提醒。
 */
class ReminderAlarmActivity : ComponentActivity() {

    private var reminderId by mutableStateOf(-1L)
    private var taskId by mutableStateOf(-1L)
    private var habitId by mutableStateOf(-1L)
    private var displayTitle by mutableStateOf("")
    private var dueMs by mutableStateOf<Long?>(null)

    private fun alarmKey(): String = if (habitId > 0L) "habit:$habitId" else "task:$reminderId"

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            finish()
        }
    }

    private fun applyIntent(intent: Intent) {
        reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
        taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
        habitId = intent.getLongExtra(EXTRA_HABIT_ID, -1L)
        val isHabit = habitId > 0L
        displayTitle = intent.getStringExtra(EXTRA_TITLE) ?: if (isHabit) "你有一条习惯提醒" else "你有一条待办提醒"
        dueMs = intent.getLongExtra(EXTRA_DUE_MS, -1L).takeIf { it > 0L }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )

        applyIntent(intent)

        ContextCompat.registerReceiver(
            this,
            stopReceiver,
            IntentFilter(ReminderAlarmService.ACTION_ALARM_STOPPED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        setContent {
            val mode = app.prefs.getInt("theme_mode", 0)
            val dark = mode == 2 || (mode == 0 && isSystemInDarkTheme())
            val isHabit = habitId > 0L
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
                AlarmScreen(
                    headerText = if (isHabit) "意栖 · 习惯提醒" else "意栖 · 待办提醒",
                    primaryActionLabel = if (isHabit) "打卡" else "标记完成",
                    title = displayTitle,
                    timeText = dueMs?.let { Ui.dateHead(it) + " " + Ui.time(it) },
                    onComplete = {
                        if (isHabit) {
                            val now = System.currentTimeMillis()
                            val habit = app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull()
                            if (habit != null && habit.deleted == 0L) {
                                HabitCheckIn.incrementDay(app.db, habit, HabitMath.todayYmd(now, Ui.zone).toLong(), 1, now)
                                Reminders.habitTodayTriggerMillis(habit, now)?.let {
                                    Reminders.markHabitFired(this, habitId, it)
                                }
                                app.notifyDataChanged()
                            }
                            Reminders.cancelHabitNotification(this, habitId)
                            Reminders.cancelHabitSnooze(this, habitId)
                            ReminderAlarmService.stopFor(this, alarmKey())
                            Reminders.rescheduleHabit(this, habitId)
                        } else {
                            if (taskId > 0L) {
                                val now = System.currentTimeMillis()
                                val trigger = if (reminderId > 0L) Reminders.taskTriggerMillis(app, reminderId) else null
                                app.db.yiqi.tasksQueries.markCompleted(now, now, taskId)
                                if (reminderId > 0L && trigger != null) Reminders.markTaskFired(this, reminderId, trigger)
                                app.notifyDataChanged()
                            }
                            if (reminderId > 0L) Reminders.cancelNotification(this, reminderId)
                            ReminderAlarmService.stopFor(this, alarmKey())
                            Reminders.rescheduleAll(this)
                        }
                        finish()
                    },
                    onSnooze = {
                        if (isHabit) {
                            val now = System.currentTimeMillis()
                            app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull()?.let { habit ->
                                Reminders.habitTodayTriggerMillis(habit, now)?.let {
                                    Reminders.markHabitFired(this, habitId, it)
                                }
                            }
                            Reminders.scheduleHabitSnooze(this, habitId)
                            Reminders.cancelHabitNotification(this, habitId)
                            ReminderAlarmService.stopFor(this, alarmKey())
                        } else {
                            if (reminderId > 0L) {
                                val now = System.currentTimeMillis()
                                val trigger = Reminders.taskTriggerMillis(app, reminderId)
                                app.db.yiqi.remindersQueries.setSnooze(now + 10 * 60000L, now, reminderId)
                                if (trigger != null) Reminders.markTaskFired(this, reminderId, trigger)
                                app.notifyDataChanged()
                                Reminders.cancelNotification(this, reminderId)
                            }
                            ReminderAlarmService.stopFor(this, alarmKey())
                            Reminders.rescheduleAll(this)
                        }
                        finish()
                    },
                    onDismiss = {
                        val now = System.currentTimeMillis()
                        if (isHabit) {
                            app.db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOneOrNull()?.let { habit ->
                                Reminders.habitTodayTriggerMillis(habit, now)?.let {
                                    Reminders.markHabitFired(this, habitId, it)
                                }
                            }
                            Reminders.cancelHabitNotification(this, habitId)
                        } else if (reminderId > 0L) {
                            Reminders.taskTriggerMillis(app, reminderId)?.let {
                                Reminders.markTaskFired(this, reminderId, it)
                            }
                            Reminders.cancelNotification(this, reminderId)
                        }
                        ReminderAlarmService.stopFor(this, alarmKey())
                        finish()
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(stopReceiver) }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_REMINDER_ID = "reminder_id"
        private const val EXTRA_TASK_ID = "task_id"
        private const val EXTRA_HABIT_ID = "habit_id"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_DUE_MS = "due_ms"

        fun intent(
            context: Context,
            reminderId: Long,
            taskId: Long,
            title: String,
            dueMs: Long?,
        ): Intent = Intent(context, ReminderAlarmActivity::class.java)
            .putExtra(EXTRA_REMINDER_ID, reminderId)
            .putExtra(EXTRA_TASK_ID, taskId)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_DUE_MS, dueMs ?: -1L)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        fun habitIntent(
            context: Context,
            habitId: Long,
            title: String,
            dueMs: Long?,
        ): Intent = Intent(context, ReminderAlarmActivity::class.java)
            .putExtra(EXTRA_HABIT_ID, habitId)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_DUE_MS, dueMs ?: -1L)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

@Composable
private fun AlarmScreen(
    headerText: String,
    primaryActionLabel: String,
    title: String,
    timeText: String?,
    onComplete: () -> Unit,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(24.dp))
                YiqiMascot(mood = MascotMood.ALARM, size = 104.dp)
                Spacer(Modifier.height(16.dp))
                Text(
                    text = headerText,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = title,
                    fontSize = 26.sp,
                    lineHeight = 34.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!timeText.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Button(
                    onClick = onComplete,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                ) {
                    Icon(Icons.Filled.Check, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(primaryActionLabel, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onSnooze,
                        modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("延后 10 分钟", fontSize = 14.sp)
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Filled.Close, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("关闭提醒", fontSize = 14.sp)
                    }
                }
            }
        }
    }
}
