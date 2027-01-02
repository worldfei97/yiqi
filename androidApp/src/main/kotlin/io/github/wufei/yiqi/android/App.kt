package io.github.wufei.yiqi.android

import android.app.Application
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.core.ProjectShare
import io.github.wufei.yiqi.core.TrashAutoPurge
import io.github.wufei.yiqi.db.DataMigrator
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.YiqiDatabase
import io.github.wufei.yiqi.sync.SyncEngine
import io.github.wufei.yiqi.sync.SyncResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** 应用级单例：驱动 + 偏好 + 提醒渠道。打开应用即补实例、重挂闹钟（与旧版一致）。 */
class App : Application() {

    lateinit var db: Db
    val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    val mediaDir: File by lazy { File(getExternalFilesDir(null) ?: filesDir, "media").apply { mkdirs() } }
    val autoBackupDir: File by lazy { File(getExternalFilesDir(null) ?: filesDir, "auto-backups").apply { mkdirs() } }
    val syncDir: File by lazy { File(filesDir, "sync").apply { mkdirs() } }
    val syncEngine: SyncEngine by lazy {
        SyncEngine(
            db = db,
            mediaDir = mediaDir,
            stateDir = syncDir,
            deviceId = syncDeviceId(),
            deviceName = syncDeviceName(),
        )
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoBackupLock = Any()
    private val autoSyncInFlight = AtomicBoolean(false)
    @Volatile
    private var lastAutoSyncAttemptMs: Long = 0L

    /** 后台/抽屉同步完成或状态变化时递增，驱动 Root 与抽屉状态条即时刷新。 */
    val syncVersion = mutableIntStateOf(0)
    val syncRunning = mutableStateOf(false)

    /** 后台写库（通知栏完成/打卡/延后、系统分享入库）后递增，驱动前台 Root 刷新缓存与数据版本。 */
    val dataChangedVersion = mutableIntStateOf(0)

    /** 系统分享入库成功后递增：驱动前台切回想法页并刷新列表（Activity 旋转重建不丢失）。 */
    val sharedImportedVersion = mutableIntStateOf(0)

    /** 外部导入的项目分享包（需先经用户预览确认再落库）。 */
    val pendingProjectShare = mutableStateOf<ProjectShare.ProjectShareBundle?>(null)

    /** 应用级 IO 作用域：与 Activity 生命周期解耦，旋转重建不会取消图片拷贝/写库。 */
    val appScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    fun postPendingProjectShare(bundle: ProjectShare.ProjectShareBundle?) {
        mainHandler.post { pendingProjectShare.value = bundle }
    }

    fun notifySyncStateChanged() {
        mainHandler.post { syncVersion.intValue++ }
    }

    fun notifyDataChanged() {
        AndroidDataCache.invalidate(db)
        mainHandler.post { dataChangedVersion.intValue++ }
    }

    fun notifySharedImported() {
        AndroidDataCache.invalidate(db)
        mainHandler.post {
            dataChangedVersion.intValue++
            sharedImportedVersion.intValue++
        }
    }

    private fun setSyncRunning(running: Boolean) {
        mainHandler.post { syncRunning.value = running }
    }

    fun isAutoSyncEnabled(): Boolean = prefs.getBoolean(PREF_SYNC_AUTO, true)

    fun setAutoSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SYNC_AUTO, enabled).apply()
    }

    /** 节流并发防护的自动增量同步（供 ON_RESUME、前台轮询、后台维护与抽屉刷新共用）。 */
    fun runAutoSyncIfDue(minIntervalMs: Long = 0L, ignoreAutoToggle: Boolean = false): Result<SyncResult>? {
        if ((!ignoreAutoToggle && !isAutoSyncEnabled()) || syncEngine.currentSession() == null) return null
        val now = System.currentTimeMillis()
        val failures = syncEngine.currentState().consecutiveFailures
        val effectiveMin = if (failures > 0 && !ignoreAutoToggle) {
            maxOf(minIntervalMs, syncEngine.retryDelayMs())
        } else {
            minIntervalMs
        }
        if (effectiveMin > 0L && now - lastAutoSyncAttemptMs < effectiveMin) return null
        if (!autoSyncInFlight.compareAndSet(false, true)) return null
        setSyncRunning(true)
        return try {
            val checkNow = System.currentTimeMillis()
            if (effectiveMin > 0L && checkNow - lastAutoSyncAttemptMs < effectiveMin) {
                null
            } else {
                lastAutoSyncAttemptMs = checkNow
                runCatching { syncEngine.syncNow(preSyncBackupDir = autoBackupDir) }
                    .onSuccess {
                        AndroidDataCache.invalidate(db)
                        ensureUnfiledList()
                        Reminders.rescheduleAll(this)
                    }
            }
        } finally {
            autoSyncInFlight.set(false)
            setSyncRunning(false)
            notifySyncStateChanged()
        }
    }

    private fun syncDeviceId(): String {
        val existing = prefs.getString(PREF_SYNC_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val secureId = runCatching {
            android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        }.getOrNull()
        val generated = if (!secureId.isNullOrBlank() && secureId != "9774d56d682e549c") {
            "android-$secureId"
        } else {
            "android-" + java.util.UUID.randomUUID().toString()
        }
        prefs.edit().putString(PREF_SYNC_DEVICE_ID, generated).apply()
        return generated
    }

    private fun syncDeviceName(): String {
        val manufacturer = Build.MANUFACTURER?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() } ?: "Android"
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: ""
        return listOf(manufacturer, model).filter { it.isNotBlank() }.joinToString(" ").take(128)
    }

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
        var upgradedFromVersion: Int? = null
        val callback = object : AndroidSqliteDriver.Callback(YiqiDatabase.Schema) {
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                upgradedFromVersion = oldVersion
                super.onUpgrade(db, oldVersion, newVersion)
            }
        }
        val driver = AndroidSqliteDriver(
            schema = YiqiDatabase.Schema,
            context = this,
            name = "tasks.db",
            callback = callback,
        )
        db = Db(driver)
        SchemaMigrations.normalizeTaskEnds(driver)
        SchemaMigrations.normalizeTaskExecStatuses(driver)
        // 对齐桌面端保护口径：非旧版（<5）首次升级的打开路径一律保护带未删子任务的无日期待办
        val preserveUndatedWithSubs = upgradedFromVersion == null || upgradedFromVersion!! >= 5
        DataMigrator.migrate(db, System.currentTimeMillis(), preserveUndatedTasksWithSubs = preserveUndatedWithSubs)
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
        Reminders.rescheduleAll(this)
        ReminderMaintenanceJob.schedule(this)
        Thread {
            runCatching { runAutoBackupIfDue() }
            runCatching { runTrashAutoPurgeIfEnabled() }
        }.start()
        // 每日维护：重排提醒与执行滚动备份/回收站自动清理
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
        const val PREF_SYNC_AUTO = "sync_auto_enabled"
        const val PREF_SYNC_DEVICE_ID = "sync_device_id"
        const val PREF_SYNC_SERVER_URL = "sync_server_url"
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
    val existing = db.yiqi.listsQueries.selectAllLists().executeAsList().firstOrNull { it.uuid == UNFILED_LIST_UUID }
    val now = System.currentTimeMillis()
    if (existing == null) {
        db.yiqi.listsQueries.insertList(
            "未分类", Color(0xFF8E8E93).toArgb().toLong(), 0L, 2L,
            UNFILED_LIST_UUID, now,
        )
    } else if (existing.deleted != 0L) {
        db.yiqi.listsQueries.tombstoneList(0L, maxOf(now, existing.updated_at + 1L), existing._id)
    }
}

/** 「未分类」的 _id（启动与导入后已确保存在）。 */
fun App.unfiledListId(): Long {
    val active = db.yiqi.listsQueries.selectAllLists().executeAsList()
        .firstOrNull { it.uuid == UNFILED_LIST_UUID && it.deleted == 0L }
    if (active != null) return active._id
    ensureUnfiledList()
    return db.yiqi.listsQueries.selectAllLists().executeAsList()
        .first { it.uuid == UNFILED_LIST_UUID && it.deleted == 0L }._id
}
