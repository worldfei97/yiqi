package io.github.wufei.yiqi.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.WinUser
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.ReminderScanner
import io.github.wufei.yiqi.core.TrashAutoPurge
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.YiqiDatabase
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

data class ReminderAlert(
    val reminderId: Long,
    val taskId: Long,
    val title: String,
    val dueMillis: Long?,
    val isTest: Boolean = false,
)

data class SavedWindowBounds(
    val x: Int?,
    val y: Int?,
    val width: Int,
    val height: Int,
    val maximized: Boolean,
)

data class TrayMenuAnchor(
    val x: Int,
    val y: Int,
    val seq: Long,
)

data class HotkeySpec(
    val modifiers: Int,
    val vk: Int,
) {
    fun label(): String = buildList {
        if ((modifiers and WinUser.MOD_CONTROL) != 0) add("Ctrl")
        if ((modifiers and WinUser.MOD_ALT) != 0) add("Alt")
        if ((modifiers and WinUser.MOD_SHIFT) != 0) add("Shift")
        if ((modifiers and WinUser.MOD_WIN) != 0) add("Win")
        add(vkName(vk))
    }.joinToString(" + ")

    companion object {
        val DEFAULT = HotkeySpec(WinUser.MOD_CONTROL or WinUser.MOD_ALT, VK_Y)

        fun vkName(vk: Int): String = when (vk) {
            in 0x41..0x5A -> ('A' + (vk - 0x41)).toString()
            in 0x30..0x39 -> ('0' + (vk - 0x30)).toString()
            in 0x70..0x7B -> "F${vk - 0x70 + 1}"
            KeyEvent.VK_SPACE -> "Space"
            else -> runCatching { KeyEvent.getKeyText(vk) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "0x${vk.toString(16).uppercase()}"
        }
    }
}

data class HotkeyStatus(
    val spec: HotkeySpec,
    val registered: Boolean,
    val message: String,
)

/**
 * 桌面端应用单例：库（%APPDATA%/yiqi/tasks.db）、单实例互斥、托盘常驻、
 * ScheduledExecutor 提醒巡检与桌面强提醒弹窗、偏好 Properties、窗口状态记忆、自动滚动备份、可自定义全局热键。
 */
object DesktopApp {
    lateinit var db: Db
    val dataDir = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "yiqi").apply { mkdirs() }
    val mediaDir = File(dataDir, "media").apply { mkdirs() }
    val backupsDir = File(dataDir, "backups").apply { mkdirs() }

    /** 数据变更版本号：界面读它重组，任何线程 bump。 */
    val dataVersion = mutableStateOf(0L)

    /** Windows 系统深浅色实时状态（启动与 15s 巡检自动刷新）。 */
    val systemDark = mutableStateOf(false)

    /** 桌面强提醒弹窗状态（非空时弹出独立置顶提醒窗，即使主窗缩进托盘）。 */
    val activeAlert = mutableStateOf<ReminderAlert?>(null)

    /** 右下角柔彩 Toast 浮窗状态（替代丑陋的 dorkbox Notify）。 */
    val activeToast = mutableStateOf<ReminderAlert?>(null)

    /** 托盘右键自绘浮层菜单锚点（仅含「退出」，跟随主题圆角渲染）。 */
    val trayMenuAnchor = mutableStateOf<TrayMenuAnchor?>(null)

    /** 全局热键注册状态（用于设置页展示及冲突提示）。 */
    val hotkeyStatus = mutableStateOf(HotkeyStatus(HotkeySpec.DEFAULT, false, "正在注册…"))

    /** 最近一次自动备份时间戳（毫秒）。 */
    val lastAutoBackupMs = mutableStateOf(0L)

    private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "yiqi-reminders") }
    private val backupExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "yiqi-backup").apply { isDaemon = true } }
    private val fired = ConcurrentHashMap<Long, Long>()
    private val prefs = Properties()
    private var lockChannel: FileChannel? = null
    private var lock: FileLock? = null
    @Volatile private var trayIcon: TrayIcon? = null
    @Volatile private var lastTrayOpenMs: Long = 0L
    @Volatile private var trayMenuSeq: Long = 0L
    @Volatile private var alarmRingFuture: ScheduledFuture<*>? = null
    @Volatile private var alarmStopFuture: ScheduledFuture<*>? = null
    @Volatile private var lastExpandDay: LocalDate = LocalDate.now()
    @Volatile private var hotkeyThreadId: Int = 0
    @Volatile private var hotkeyThread: Thread? = null
    @Volatile private var autoBackupRunning: Boolean = false
    var showWindow: () -> Unit = {}

    /** 独立轻量速记浮条触发序号（> 0 时展示屏幕居中偏上的速记浮窗，不拉起主窗）。 */
    val quickCaptureSeq = mutableStateOf(0L)

    /** 全局快捷键触发时 bump（供打开主窗后跳转场景）。 */
    val quickAddSignal = mutableStateOf(0L)
    var onHotkey: () -> Unit = {}

    fun openQuickCapture() {
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot {
                quickCaptureSeq.value = quickCaptureSeq.value + 1L
            }
        }
    }

    fun dismissQuickCapture() {
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot {
                quickCaptureSeq.value = 0L
            }
        }
    }

    fun acquireSingleInstance(): Boolean {
        val lockFile = File(dataDir, "yiqi.lock").toPath()
        val portFile = File(dataDir, "instance.port")
        val ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val acquired = runCatching { ch.tryLock() }.getOrNull()
        if (acquired == null) {
            runCatching { ch.close() }
            for (attempt in 0 until 2) {
                val port = runCatching { portFile.readText().trim().toInt() }.getOrNull()
                if (port != null && port in 1..65535) {
                    val sent = runCatching {
                        Socket(InetAddress.getLoopbackAddress(), port).use { s ->
                            s.soTimeout = 1500
                            s.getOutputStream().write("SHOW\n".toByteArray(Charsets.UTF_8))
                            s.getOutputStream().flush()
                            s.getInputStream().bufferedReader(Charsets.UTF_8).readLine() == "OK"
                        }
                    }.getOrDefault(false)
                    if (sent) break
                }
                if (attempt == 0) runCatching { Thread.sleep(150) }
            }
            return false
        }
        lockChannel = ch
        lock = acquired
        runCatching {
            val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
            portFile.writeText(server.localPort.toString())
            Thread {
                while (!server.isClosed) {
                    runCatching {
                        server.accept().use { client ->
                            client.soTimeout = 1500
                            val cmd = client.getInputStream().bufferedReader(Charsets.UTF_8).readLine()
                            if (cmd == "SHOW") {
                                SwingUtilities.invokeLater { showWindow() }
                                runCatching {
                                    client.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
                                    client.getOutputStream().flush()
                                }
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "yiqi-ipc"
                start()
            }
        }
        return true
    }

    fun init() {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val dbFile = File(dataDir, "tasks.db")
        val isNew = !dbFile.exists()
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + dbFile.absolutePath)
        if (isNew) {
            YiqiDatabase.Schema.create(driver).value
        } else {
            fun tableColumns(table: String): Set<String> = driver.executeQuery(null, "PRAGMA table_info($table)", { cursor ->
                val set = HashSet<String>()
                while (cursor.next().value) {
                    cursor.getString(1)?.let { set.add(it) }
                }
                app.cash.sqldelight.db.QueryResult.Value(set)
            }, 0).value
            val noteCols = tableColumns("notes")
            if ("body_format" !in noteCols) YiqiDatabase.Schema.migrate(driver, 1, 2).value
            if ("pin" !in noteCols) YiqiDatabase.Schema.migrate(driver, 2, 3).value
            val seriesCols = tableColumns("series")
            if ("subs_json" !in seriesCols) YiqiDatabase.Schema.migrate(driver, 3, 4).value
        }
        db = Db(driver)
        ensureUnfiledList()
        prefsFile().takeIf { it.exists() }?.inputStream()?.use { prefs.load(it) }
        Pal.themeMode = prefThemeMode()
        Pal.accentIndex = prefAccent()
        Pal.dynamicMotion = prefDynamicMotion()
        lastAutoBackupMs.value = prefLastAutoBackupMs()
        systemDark.value = querySystemDark()
        lastExpandDay = LocalDate.now()
        Recurrence.expand(db, System.currentTimeMillis())
        runCatching { runTrashAutoPurgeIfEnabled() }
        startTray()
        startHotkey(prefHotkeySpec())
        scheduler.scheduleAtFixedRate({ runCatching { periodicTick() } }, 10, 15, TimeUnit.SECONDS)
    }

    fun ensureUnfiledList() {
        if (db.yiqi.listsQueries.selectAllLists().executeAsList().none { it.uuid == UNFILED_LIST_UUID }) {
            db.yiqi.listsQueries.insertList(
                "未分类", Color(0xFF8E8E93).toArgb().toLong(), 0L, 2L,
                UNFILED_LIST_UUID, System.currentTimeMillis(),
            )
        }
    }

    fun unfiledListId(): Long =
        db.yiqi.listsQueries.selectAllLists().executeAsList().first { it.uuid == UNFILED_LIST_UUID }._id

    fun bump() {
        dataVersion.value = dataVersion.value + 1
    }

    fun prefShowTitle(): Boolean = prefs.getProperty("show_title", "true").toBoolean()
    fun prefThemeMode(): Int = prefs.getProperty("theme_mode", "0").toIntOrNull() ?: 0
    fun prefAccent(): Int = prefs.getProperty("accent", "0").toIntOrNull() ?: 0
    fun prefDynamicMotion(): Boolean = prefs.getProperty("dynamic_motion", "true").toBoolean()
    fun prefStrongReminder(): Boolean = prefs.getProperty("strong_reminder", "true").toBoolean()
    fun prefAlarmDurationSec(): Int = (prefs.getProperty("alarm_duration_sec", "60").toIntOrNull() ?: 60)
        .let { if (it in listOf(30, 60, 120)) it else 60 }

    fun prefNoteSort(): String = prefs.getProperty("note_sort", "updated")
        .takeIf { it in listOf("updated", "created", "title") } ?: "updated"

    fun prefAutoBackupEnabled(): Boolean = prefs.getProperty("auto_backup_enabled", "true").toBoolean()
    fun prefTrashAutoPurge(): Boolean = prefs.getProperty("trash_auto_purge", "true").toBoolean()

    fun runTrashAutoPurgeIfEnabled(): TrashAutoPurge.Result {
        if (!prefTrashAutoPurge()) return TrashAutoPurge.Result(0, 0, 0)
        val res = TrashAutoPurge.purgeExpired(db, System.currentTimeMillis()) { rel ->
            val f = File(mediaDir, rel)
            if (f.isFile) f.delete()
        }
        if (res.totalPurged > 0) {
            SwingUtilities.invokeLater { bump() }
        }
        return res
    }
    fun prefAutoBackupKeepCount(): Int = (prefs.getProperty("auto_backup_keep", "10").toIntOrNull() ?: 10)
        .let { if (it in listOf(5, 10, 20)) it else 10 }
    fun prefAutoBackupIntervalHours(): Int = (prefs.getProperty("auto_backup_interval_hours", "24").toIntOrNull() ?: 24)
        .coerceIn(1, 168)
    fun prefLastAutoBackupMs(): Long = prefs.getProperty("auto_backup_last_ms", "0").toLongOrNull() ?: 0L

    fun prefHotkeySpec(): HotkeySpec {
        val mods = prefs.getProperty("hotkey_mods")?.toIntOrNull() ?: HotkeySpec.DEFAULT.modifiers
        val vk = prefs.getProperty("hotkey_vk")?.toIntOrNull() ?: HotkeySpec.DEFAULT.vk
        return if (mods != 0 && vk > 0) HotkeySpec(mods, vk) else HotkeySpec.DEFAULT
    }

    fun updateHotkey(spec: HotkeySpec) {
        setPref("hotkey_mods", spec.modifiers.toString())
        setPref("hotkey_vk", spec.vk.toString())
        startHotkey(spec)
    }

    fun resetHotkeyToDefault() {
        updateHotkey(HotkeySpec.DEFAULT)
    }

    /** 执行一次本地自动滚动备份（写入 %APPDATA%/yiqi/backups/ 并仅保留最近 N 份）。 */
    fun runAutoBackupNow(): Result<File> = runCatching {
        backupsDir.mkdirs()
        val now = System.currentTimeMillis()
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val target = File(backupsDir, "yiqi-auto-backup-$stamp.zip")
        val tmp = File(backupsDir, "yiqi-auto-backup-$stamp.tmp")
        val stylePrefs = exportStylePrefs()
        tmp.outputStream().use { out ->
            Backup.exportTo(out, db, stylePrefs) { name ->
                mediaDir.resolve(name).takeIf { it.isFile }?.readBytes()
            }
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        val keep = prefAutoBackupKeepCount()
        val allBackups = backupsDir.listFiles { f -> f.isFile && f.name.startsWith("yiqi-auto-backup-") && f.name.endsWith(".zip") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        allBackups.drop(keep).forEach { runCatching { it.delete() } }
        setPref("auto_backup_last_ms", now.toString())
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot { lastAutoBackupMs.value = now }
        }
        target
    }

    fun listAutoBackups(): List<File> =
        backupsDir.listFiles { f -> f.isFile && f.name.startsWith("yiqi-auto-backup-") && f.name.endsWith(".zip") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

    @Synchronized
    fun exportStylePrefs(): JsonObject = buildJsonObject {
        prefs.stringPropertyNames()
            .filter { it.startsWith("list_color:") || it.startsWith("list_icon:") }
            .forEach { k ->
                prefs.getProperty(k)?.toIntOrNull()?.let { put(k, it) }
            }
    }

    @Synchronized
    fun importStylePrefs(settings: JsonObject?) {
        if (settings == null) return
        var changed = false
        settings.forEach { (k, v) ->
            if (k.startsWith("list_color:") || k.startsWith("list_icon:")) {
                val iv = (v as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return@forEach
                prefs.setProperty(k, iv.toString())
                changed = true
            }
        }
        if (changed) runCatching { prefsFile().outputStream().use { prefs.store(it, null) } }
    }

    fun prefWindowBounds(): SavedWindowBounds {
        val w = (prefs.getProperty("win_w")?.toIntOrNull() ?: 1080).coerceIn(760, 3840)
        val h = (prefs.getProperty("win_h")?.toIntOrNull() ?: 720).coerceIn(520, 2160)
        val rawX = prefs.getProperty("win_x")?.toIntOrNull()
        val rawY = prefs.getProperty("win_y")?.toIntOrNull()
        val validPos = if (rawX != null && rawY != null && isBoundsOnAnyScreen(rawX, rawY, w, h)) rawX to rawY else null
        val max = prefs.getProperty("win_max", "false").toBoolean()
        return SavedWindowBounds(validPos?.first, validPos?.second, w, h, max)
    }

    private fun isBoundsOnAnyScreen(x: Int, y: Int, w: Int, h: Int): Boolean {
        if (x < -10_000 || y < -10_000) return false
        return runCatching {
            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            ge.screenDevices.any { dev ->
                val b = dev.defaultConfiguration.bounds
                x + w > b.x + 80 && x < b.x + b.width - 80 &&
                    y + h > b.y + 80 && y < b.y + b.height - 80
            }
        }.getOrDefault(true)
    }

    @Synchronized
    fun saveWindowBounds(x: Int?, y: Int?, width: Int, height: Int, maximized: Boolean) {
        if (!maximized) {
            if (x != null && y != null && x > -10_000 && y > -10_000) {
                prefs.setProperty("win_x", x.toString())
                prefs.setProperty("win_y", y.toString())
            }
            prefs.setProperty("win_w", width.coerceIn(760, 3840).toString())
            prefs.setProperty("win_h", height.coerceIn(520, 2160).toString())
        }
        prefs.setProperty("win_max", maximized.toString())
        runCatching { prefsFile().outputStream().use { prefs.store(it, null) } }
    }

    @Synchronized
    fun setPref(key: String, value: String) {
        prefs.setProperty(key, value)
        prefsFile().outputStream().use { prefs.store(it, null) }
    }

    fun querySystemDark(): Boolean = runCatching {
        Advapi32Util.registryGetIntValue(
            WinReg.HKEY_CURRENT_USER,
            "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
            "AppsUseLightTheme",
        ) == 0
    }.getOrDefault(false)

    fun openMediaFile(relPath: String) {
        val file = mediaDir.resolve(relPath)
        if (!file.isFile) return
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(file)
        }
    }

    /** 保留原始可读文件名，重名自动加 (2)、(3) 后缀（与 Android uniqueMediaName 一致）。 */
    fun importMediaFile(source: File): Pair<String, String> {
        val raw = source.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        val ext = source.extension.lowercase()
        val candidate = raw.ifBlank { UUID.randomUUID().toString() + if (ext.isNotEmpty()) ".$ext" else "" }
        val name = uniqueMediaName(mediaDir, candidate)
        val dest = mediaDir.resolve(name)
        source.copyTo(dest, overwrite = true)
        val mime = runCatching { Files.probeContentType(dest.toPath()) }.getOrNull() ?: when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "mp4", "mkv", "mov" -> "video/$ext"
            "m4a", "mp3", "wav", "ogg" -> "audio/$ext"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
        return name to mime
    }

    fun nextUniqueMediaName(candidate: String): String = uniqueMediaName(mediaDir, candidate)

    private fun uniqueMediaName(dir: File, candidate: String): String {
        if (!File(dir, candidate).exists()) return candidate
        val dot = candidate.lastIndexOf('.')
        val stem = if (dot > 0) candidate.substring(0, dot) else candidate
        val suffix = if (dot > 0) candidate.substring(dot) else ""
        var n = 2
        while (File(dir, "$stem ($n)$suffix").exists()) n++
        return "$stem ($n)$suffix"
    }

    /** 5 秒测试提醒（与 Android 诊断入口一致）。 */
    fun scheduleTestReminder5s() {
        scheduler.schedule({
            val alert = ReminderAlert(
                reminderId = -1L,
                taskId = -1L,
                title = "这是一条 5 秒提醒测试",
                dueMillis = System.currentTimeMillis(),
                isTest = true,
            )
            fireReminderUI(alert)
        }, 5, TimeUnit.SECONDS)
    }

    fun snoozeActiveAlert(minutes: Int) {
        stopAlarmSoundLoop()
        val alert = activeAlert.value ?: return
        activeAlert.value = null
        if (!alert.isTest && alert.reminderId > 0) {
            val snoozeAt = System.currentTimeMillis() + minutes * 60_000L
            db.yiqi.remindersQueries.setSnooze(snoozeAt, alert.reminderId)
            fired.remove(alert.reminderId)
            bump()
        }
    }

    fun completeActiveAlert() {
        stopAlarmSoundLoop()
        val alert = activeAlert.value ?: return
        activeAlert.value = null
        if (!alert.isTest && alert.taskId > 0) {
            val now = System.currentTimeMillis()
            db.yiqi.tasksQueries.markCompleted(now, now, alert.taskId)
            bump()
        }
    }

    fun dismissActiveAlert() {
        stopAlarmSoundLoop()
        activeAlert.value = null
    }

    fun dismissActiveToast() {
        activeToast.value = null
    }

    /** 导入备份覆盖整库后清理内存提醒状态，防止新库提醒因旧 ID 缓存被跳过。 */
    fun resetReminderRuntimeAfterImport() {
        fired.clear()
        stopAlarmSoundLoop()
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot {
                activeAlert.value = null
                activeToast.value = null
            }
        }
    }

    fun snoozeActiveToast(minutes: Int) {
        val alert = activeToast.value ?: return
        activeToast.value = null
        if (!alert.isTest && alert.reminderId > 0) {
            val snoozeAt = System.currentTimeMillis() + minutes * 60_000L
            db.yiqi.remindersQueries.setSnooze(snoozeAt, alert.reminderId)
            fired.remove(alert.reminderId)
            bump()
        }
    }

    fun completeActiveToast() {
        val alert = activeToast.value ?: return
        activeToast.value = null
        if (!alert.isTest && alert.taskId > 0) {
            val now = System.currentTimeMillis()
            db.yiqi.tasksQueries.markCompleted(now, now, alert.taskId)
            bump()
        }
    }

    private fun startAlarmSoundLoop() {
        stopAlarmSoundLoop()
        val durationSec = prefAlarmDurationSec().toLong()
        alarmRingFuture = scheduler.scheduleAtFixedRate({
            runCatching { Toolkit.getDefaultToolkit().beep() }
        }, 0, 2500, TimeUnit.MILLISECONDS)
        alarmStopFuture = scheduler.schedule({
            stopAlarmSoundLoop()
        }, durationSec, TimeUnit.SECONDS)
    }

    private fun stopAlarmSoundLoop() {
        alarmRingFuture?.cancel(false)
        alarmRingFuture = null
        alarmStopFuture?.cancel(false)
        alarmStopFuture = null
    }

    private fun fireReminderUI(alert: ReminderAlert) {
        val displayTitle = if (alert.isTest || prefShowTitle()) alert.title else "你有一条待办提醒"
        if (prefStrongReminder()) {
            startAlarmSoundLoop()
            SwingUtilities.invokeLater {
                activeToast.value = null
                activeAlert.value = alert.copy(title = displayTitle)
            }
        } else {
            runCatching { Toolkit.getDefaultToolkit().beep() }
            SwingUtilities.invokeLater {
                activeToast.value = alert.copy(title = displayTitle)
            }
        }
    }

    private fun prefsFile() = File(dataDir, "settings.properties")

    /** 15 秒周期巡检：同步系统深浅色、跨天展开重复任务、30 分钟窗口提醒补发、自动滚动备份检查。 */
    private fun periodicTick() {
        val darkNow = querySystemDark()
        if (darkNow != systemDark.value) {
            SwingUtilities.invokeLater { systemDark.value = darkNow }
        }
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        if (today != lastExpandDay) {
            lastExpandDay = today
            Recurrence.expand(db, now)
            runCatching { runTrashAutoPurgeIfEnabled() }
            SwingUtilities.invokeLater { bump() }
        }
        val rows = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
        val activeIds = rows.mapTo(HashSet(rows.size)) { it._id }
        fired.keys.retainAll(activeIds)
        for (r in rows) {
            val t = db.yiqi.tasksQueries.selectTaskById(r.task).executeAsOneOrNull() ?: continue
            val trigger = ReminderScanner.triggerOf(t, r) ?: continue
            if (fired[r._id] == trigger) continue
            if (trigger <= now) {
                fired[r._id] = trigger
                if (trigger > now - 30 * 60_000L) {
                    fireReminderUI(ReminderAlert(r._id, t._id, t.title, t.due))
                }
            }
        }
        // 自动滚动备份检查
        if (prefAutoBackupEnabled() && !autoBackupRunning) {
            val intervalMs = prefAutoBackupIntervalHours() * 3_600_000L
            val last = prefLastAutoBackupMs()
            if (now - last >= intervalMs) {
                autoBackupRunning = true
                backupExecutor.execute {
                    try {
                        runAutoBackupNow()
                    } finally {
                        autoBackupRunning = false
                    }
                }
            }
        }
    }

    private fun loadTrayImage(): BufferedImage {
        val resBytes = runCatching {
            DesktopApp::class.java.classLoader.getResourceAsStream("icon/icon-64.png")?.use { it.readBytes() }
                ?: DesktopApp::class.java.classLoader.getResourceAsStream("icon/tray-32.png")?.use { it.readBytes() }
        }.getOrNull()
        if (resBytes != null) {
            runCatching { ImageIO.read(ByteArrayInputStream(resBytes)) }.getOrNull()?.let { return it }
        }
        return BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).apply {
            val g = createGraphics()
            g.color = java.awt.Color(0x47, 0x78, 0xE8)
            g.fillOval(4, 4, 24, 24)
            g.color = java.awt.Color.WHITE
            g.fillOval(13, 13, 6, 6)
            g.dispose()
        }
    }

    private fun triggerShowFromTray() {
        dismissTrayMenu()
        val now = System.currentTimeMillis()
        if (now - lastTrayOpenMs < 250L) return
        lastTrayOpenMs = now
        SwingUtilities.invokeLater { showWindow() }
    }

    fun dismissTrayMenu() {
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot {
                trayMenuAnchor.value = null
            }
        }
    }

    fun exitApp() {
        stopHotkey()
        removeTrayIcon()
        runCatching { lock?.release() }
        runCatching { lockChannel?.close() }
        exitProcess(0)
    }

    private fun removeTrayIcon() {
        val icon = trayIcon ?: return
        trayIcon = null
        runCatching { SystemTray.getSystemTray().remove(icon) }
    }

    private fun startTray() {
        if (!SystemTray.isSupported()) return
        val icon = TrayIcon(loadTrayImage(), "意栖 · 想法有落脚处").apply {
            isImageAutoSize = true
            // 左键单击或双击托盘图标直接唤起主窗口；右键弹 Windows 11 风格自绘菜单（仅「退出」）
            addActionListener { triggerShowFromTray() }
            addMouseListener(object : MouseAdapter() {
                override fun mouseReleased(e: MouseEvent) {
                    when {
                        e.button == MouseEvent.BUTTON3 || e.isPopupTrigger -> {
                            val pt = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: e.locationOnScreen
                            val nextSeq = ++trayMenuSeq
                            SwingUtilities.invokeLater {
                                Snapshot.withMutableSnapshot {
                                    trayMenuAnchor.value = TrayMenuAnchor(pt.x, pt.y, nextSeq)
                                }
                            }
                        }
                        e.button == MouseEvent.BUTTON1 -> triggerShowFromTray()
                    }
                }
            })
        }
        runCatching {
            SystemTray.getSystemTray().add(icon)
            trayIcon = icon
            Runtime.getRuntime().addShutdownHook(Thread { removeTrayIcon() })
        }
    }

    @Synchronized
    private fun stopHotkey() {
        val tid = hotkeyThreadId
        val prev = hotkeyThread
        hotkeyThreadId = 0
        hotkeyThread = null
        if (tid != 0) {
            runCatching {
                User32.INSTANCE.PostThreadMessage(tid, WinUser.WM_QUIT, WinDef.WPARAM(0), WinDef.LPARAM(0))
            }
        }
        if (prev != null && prev !== Thread.currentThread()) {
            runCatching { prev.join(600) }
        }
    }

    @Synchronized
    private fun startHotkey(spec: HotkeySpec) {
        stopHotkey()
        val t = Thread {
            val u = User32.INSTANCE
            val tid = Kernel32.INSTANCE.GetCurrentThreadId()
            hotkeyThreadId = tid
            if (!u.RegisterHotKey(null, HOTKEY_ID, spec.modifiers, spec.vk)) {
                val msg = "注册失败：${spec.label()} 可能已被其他程序占用"
                System.err.println("yiqi: $msg")
                hotkeyThreadId = 0
                SwingUtilities.invokeLater {
                    Snapshot.withMutableSnapshot {
                        hotkeyStatus.value = HotkeyStatus(spec, false, msg)
                    }
                }
                return@Thread
            }
            SwingUtilities.invokeLater {
                Snapshot.withMutableSnapshot {
                    hotkeyStatus.value = HotkeyStatus(spec, true, "已生效")
                }
            }
            val msg = WinUser.MSG()
            while (true) {
                val r = u.GetMessage(msg, null, 0, 0)
                if (r <= 0) break
                if (msg.message == WinUser.WM_HOTKEY) SwingUtilities.invokeLater { onHotkey() }
            }
            u.UnregisterHotKey(null, HOTKEY_ID)
        }
        t.isDaemon = true
        t.name = "yiqi-hotkey"
        hotkeyThread = t
        t.start()
    }

    fun launcherPath(): String? {
        val cmd = ProcessHandle.current().info().command().orElse(null) ?: return null
        val n = File(cmd).name.lowercase()
        return if (n == "java.exe" || n == "javaw.exe") null else cmd
    }

    fun autostartEnabled(): Boolean = runCatching {
        Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, "yiqi")
    }.isSuccess

    fun setAutostart(enable: Boolean): Boolean {
        val exe = launcherPath() ?: return false
        return runCatching {
            if (enable) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, "yiqi", "\"$exe\"")
            else Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, "yiqi")
        }.isSuccess
    }
}

const val UNFILED_LIST_UUID = "7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e"
private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
private const val HOTKEY_ID = 1
private const val VK_Y = 0x59
