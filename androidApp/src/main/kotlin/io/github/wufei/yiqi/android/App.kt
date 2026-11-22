package io.github.wufei.yiqi.android

import android.app.Application
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.TrashAutoPurge
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.YiqiDatabase
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** 应用级单例：驱动 + 偏好 + 提醒渠道。打开应用即补实例、重挂闹钟（与旧版一致）。 */
class App : Application() {

    lateinit var db: Db
    val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    val mediaDir: File by lazy { File(getExternalFilesDir(null) ?: filesDir, "media").apply { mkdirs() } }
    val autoBackupDir: File by lazy { File(getExternalFilesDir(null) ?: filesDir, "auto-backups").apply { mkdirs() } }
    private val autoBackupLock = Any()

    fun collectStylePrefs(): JsonObject = buildJsonObject {
        prefs.all.filterKeys { it.startsWith("list_color:") || it.startsWith("list_icon:") }
            .forEach { (k, v) -> (v as? Int)?.let { put(k, it) } }
    }

    fun isAutoBackupEnabled(): Boolean = prefs.getBoolean(PREF_AUTO_BACKUP, true)

    fun isTrashAutoPurgeEnabled(): Boolean = prefs.getBoolean(PREF_TRASH_AUTO_PURGE, true)

    fun runTrashAutoPurgeIfEnabled(): TrashAutoPurge.Result {
        if (!isTrashAutoPurgeEnabled()) return TrashAutoPurge.Result(0, 0, 0)
        return TrashAutoPurge.purgeExpired(db, System.currentTimeMillis()) { rel ->
            val f = File(mediaDir, rel)
            if (f.isFile) f.delete()
        }
    }

    fun runAutoBackupIfDue(): File? = synchronized(autoBackupLock) {
        if (!isAutoBackupEnabled()) return null
        val now = System.currentTimeMillis()
        val last = prefs.getLong(PREF_LAST_AUTO_BACKUP, 0L)
        val created = AutoBackup.runIfDue(
            backupDir = autoBackupDir,
            db = db,
            nowMillis = now,
            lastBackupMillis = last,
            settings = collectStylePrefs(),
        ) { name -> mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
        if (created != null) {
            prefs.edit().putLong(PREF_LAST_AUTO_BACKUP, now).apply()
        }
        created
    }

    fun runAutoBackupNow(): File = synchronized(autoBackupLock) {
        val now = System.currentTimeMillis()
        val created = AutoBackup.runNow(
            backupDir = autoBackupDir,
            db = db,
            nowMillis = now,
            settings = collectStylePrefs(),
        ) { name -> mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
        prefs.edit().putLong(PREF_LAST_AUTO_BACKUP, now).apply()
        created
    }

    override fun onCreate() {
        super.onCreate()
        db = Db(AndroidSqliteDriver(YiqiDatabase.Schema, this, "tasks.db"))
        ensureUnfiledList()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, "任务提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 150, 300)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALARM, "强提醒闹钟", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // 铃声由 ReminderAlarmService 以闹钟通道持续播放
                enableVibration(false) // 震动由 ReminderAlarmService 持续控制
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_GUARD, "后台提醒守护", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
        )
        Recurrence.expand(db, System.currentTimeMillis())
        Reminders.rescheduleAll(this)
        ReminderMaintenanceJob.schedule(this)
        Thread {
            runCatching { runAutoBackupIfDue() }
            runCatching { runTrashAutoPurgeIfEnabled() }
        }.start()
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
        const val CHANNEL_ALARM = "alarm_strong"
        const val CHANNEL_GUARD = "keep_alive_guard"
        const val ACTION_DAILY_MAINTENANCE = "io.github.wufei.yiqi.DAILY_MAINTENANCE"
        const val PREF_AUTO_BACKUP = "auto_backup_enabled"
        const val PREF_LAST_AUTO_BACKUP = "auto_backup_last_ms"
        const val PREF_TRASH_AUTO_PURGE = "trash_auto_purge"
    }
}

/** 全包可用的应用单例入口。 */
val Context.app: App get() = applicationContext as App

/**
 * 「未分类」系统清单的固定身份：想法转记事的默认落点（记事域的入口清单）。
 * 固定 uuid 防止备份往返时重复生成；启动与导入备份后确保存在。
 */
const val UNFILED_LIST_UUID = "7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e"

fun App.ensureUnfiledList() {
    if (db.yiqi.listsQueries.selectAllLists().executeAsList().none { it.uuid == UNFILED_LIST_UUID }) {
        db.yiqi.listsQueries.insertList(
            "未分类", Color(0xFF8E8E93).toArgb().toLong(), 0L, 2L,
            UNFILED_LIST_UUID, System.currentTimeMillis(),
        )
    }
}

/** 「未分类」的 _id（启动与导入后已确保存在）。 */
fun App.unfiledListId(): Long =
    db.yiqi.listsQueries.selectAllLists().executeAsList().first { it.uuid == UNFILED_LIST_UUID }._id
