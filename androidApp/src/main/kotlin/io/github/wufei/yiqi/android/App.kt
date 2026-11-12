package io.github.wufei.yiqi.android

import android.app.Application
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.YiqiDatabase
import java.io.File

/** 应用级单例：驱动 + 偏好 + 提醒渠道。打开应用即补实例、重挂闹钟（与旧版一致）。 */
class App : Application() {

    lateinit var db: Db
    val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    val mediaDir: File by lazy { File(getExternalFilesDir(null) ?: filesDir, "media").apply { mkdirs() } }

    override fun onCreate() {
        super.onCreate()
        db = Db(AndroidSqliteDriver(YiqiDatabase.Schema, this, "tasks.db"))
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, "任务提醒", NotificationManager.IMPORTANCE_HIGH)
        )
        Recurrence.expand(db, System.currentTimeMillis())
        Reminders.rescheduleAll(this)
        // 每日维护：补未来实例（旧版 Recurrence 自闹钟的等价物）
        val am = getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            this, 0, Intent(this, AlarmReceiver::class.java).setAction(ACTION_DAILY_MAINTENANCE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 86400000L, pi)
    }

    companion object {
        const val CHANNEL_REMINDERS = "reminders"
        const val ACTION_DAILY_MAINTENANCE = "io.github.wufei.yiqi.DAILY_MAINTENANCE"
    }
}

/** 全包可用的应用单例入口。 */
val Context.app: App get() = applicationContext as App
