@file:OptIn(kotlin.time.ExperimentalTime::class)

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
import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ReminderScanner
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.core.TrashAutoPurge
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.sync.SyncEngine
import io.github.wufei.yiqi.sync.SyncErrorText
import io.github.wufei.yiqi.sync.SyncResult
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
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
    val habitId: Long = -1L,
    val isHabit: Boolean = false,
    val isSummary: Boolean = false,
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
            0xBA -> ";"
            0xBB -> "="
            0xBC -> ","
            0xBD -> "-"
            0xBE -> "."
            0xBF -> "/"
            0xC0 -> "`"
            0xDB -> "["
            0xDC -> "\\"
            0xDD -> "]"
            0xDE -> "'"
            else -> runCatching { KeyEvent.getKeyText(vk) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "0x${vk.toString(16).uppercase()}"
        }

        /**
         * AWT 的标点键码与 Win32 RegisterHotKey 的 VK_OEM_* 并不一致，
         * 直接透传会导致 `Ctrl+Alt+;` / `-` / `/` 等热键注册失败。
         */
        fun fromAwtKeyCode(code: Int): Int = when (code) {
            KeyEvent.VK_SEMICOLON -> 0xBA
            KeyEvent.VK_EQUALS -> 0xBB
            KeyEvent.VK_COMMA -> 0xBC
            KeyEvent.VK_MINUS -> 0xBD
            KeyEvent.VK_PERIOD -> 0xBE
            KeyEvent.VK_SLASH -> 0xBF
            KeyEvent.VK_BACK_QUOTE -> 0xC0
            KeyEvent.VK_OPEN_BRACKET -> 0xDB
            KeyEvent.VK_BACK_SLASH -> 0xDC
            KeyEvent.VK_CLOSE_BRACKET -> 0xDD
            KeyEvent.VK_QUOTE -> 0xDE
            KeyEvent.VK_PRINTSCREEN -> 0x2C
            KeyEvent.VK_INSERT -> 0x2D
            KeyEvent.VK_DELETE -> 0x2E
            KeyEvent.VK_ENTER -> 0x0D
            else -> code
        }
    }
}

data class HotkeyStatus(
    val spec: HotkeySpec,
    val registered: Boolean,
    val message: String,
)

/**
 * 线程安全的待弹提醒 FIFO 队列：
 * 同一巡检窗口内多条待办/习惯同时到点时依次弹出，不再互相覆盖漏提醒。
 */
internal class ReminderQueue {
    private val queue = ArrayDeque<ReminderAlert>()

    @Synchronized
    fun enqueue(alert: ReminderAlert) {
        queue.addLast(alert)
    }

    @Synchronized
    fun pollNextIfIdle(hasActive: Boolean): ReminderAlert? {
        if (hasActive) return null
        return queue.removeFirstOrNull()
    }

    @Synchronized
    fun clear() {
        queue.clear()
    }

    @Synchronized
    fun removeAllWhere(predicate: (ReminderAlert) -> Boolean): Int {
        val before = queue.size
        queue.removeAll(predicate)
        return before - queue.size
    }

    @Synchronized
    fun pendingCount(): Int = queue.size
}

/** 提醒巡检单 JOIN 查询映射后的轻量行模型（纯逻辑可单测）。 */
internal data class ActiveReminderTick(
    val reminderId: Long,
    val taskId: Long,
    val title: String,
    val due: Long?,
    val minutes: Long,
    val snooze: Long?,
) {
    fun triggerOrNull(): Long? {
        val anchor = due ?: return null
        return snooze ?: (anchor - minutes * 60_000L)
    }
}

internal data class ReminderTickOutcome(
    val liveAlerts: List<ReminderAlert>,
    val missedTitles: List<String>,
)

/**
 * 提醒巡检纯判定：仅依赖存活未完成已排期提醒行，严格保留 30 分钟实时弹窗窗口、
 * 已触发去重与休眠唤醒补发汇总规则。
 */
internal fun evaluateActiveReminderTicks(
    rows: List<ActiveReminderTick>,
    now: Long,
    previousTick: Long,
    sleptMs: Long,
    fired: MutableMap<Long, Long>,
): ReminderTickOutcome {
    val activeIds = rows.mapTo(HashSet(rows.size)) { it.reminderId }
    fired.keys.retainAll(activeIds)
    val liveAlerts = ArrayList<ReminderAlert>()
    val missed = ArrayList<String>()
    for (r in rows) {
        val trigger = r.triggerOrNull() ?: continue
        if (fired[r.reminderId] == trigger) continue
        if (trigger <= now) {
            fired[r.reminderId] = trigger
            if (trigger > now - 30 * 60_000L) {
                liveAlerts += ReminderAlert(r.reminderId, r.taskId, r.title, r.due)
            } else if (sleptMs > 30 * 60_000L && trigger > previousTick) {
                missed += r.title
            }
        }
    }
    return ReminderTickOutcome(liveAlerts, missed)
}

enum class ToggleFocusResult { ADDED, REMOVED, LIMIT_REACHED }

/**
 * Phase 4「今日重点」纯逻辑存储（不触碰任何磁盘/环境）：
 * - 跨天自动丢弃昨日重点；
 * - 最多保留 3 项，重复点击即取消；
 * - 其余非法/重复 ID 一律清洗，序列化为逗号分隔。
 */
internal object TodayFocusStore {
    fun parse(storedDateIso: String?, rawIds: String?, currentDateIso: String): List<Long> {
        if (storedDateIso != currentDateIso) return emptyList()
        val raw = rawIds ?: return emptyList()
        return raw.split(',')
            .mapNotNull { it.trim().toLongOrNull()?.takeIf { id -> id > 0L } }
            .distinct()
            .take(3)
    }

    fun toggle(currentIds: List<Long>, taskId: Long, maxCount: Int = 3): Pair<List<Long>, ToggleFocusResult> {
        val clean = currentIds.distinct()
        return when {
            taskId in clean -> (clean - taskId) to ToggleFocusResult.REMOVED
            clean.size >= maxCount -> clean to ToggleFocusResult.LIMIT_REACHED
            else -> (clean + taskId) to ToggleFocusResult.ADDED
        }
    }

    fun serialize(ids: List<Long>): String = ids.distinct().joinToString(",")
}

/**
 * 桌面端应用单例：库（%APPDATA%/yiqi/tasks.db）、单实例互斥、托盘常驻、
 * ScheduledExecutor 提醒巡检与桌面强提醒弹窗、偏好 Properties、窗口状态记忆、自动滚动备份、可自定义全局热键。
 */
object DesktopApp {
    lateinit var db: Db
    val dataDir = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "yiqi").apply { mkdirs() }
    val mediaDir = File(dataDir, "media").apply { mkdirs() }
    val backupsDir = File(dataDir, "backups").apply { mkdirs() }
    val syncDir = File(dataDir, "sync").apply { mkdirs() }

    /** 账号云同步引擎（未登录时完全离线可用）。 */
    val syncEngine: SyncEngine by lazy {
        SyncEngine(
            db = db,
            mediaDir = mediaDir,
            stateDir = syncDir,
            deviceId = syncDeviceId(),
            deviceName = syncDeviceName(),
        )
    }
    private val syncExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "yiqi-sync").apply { isDaemon = true } }
    private val activeSyncCount = java.util.concurrent.atomic.AtomicInteger(0)
    fun isSyncRunning(): Boolean = activeSyncCount.get() > 0
    @Volatile private var lastAutoSyncAttemptMs = 0L
    @Volatile private var importInProgress: Boolean = false
    private val importLock = Any()

    fun isImportInProgress(): Boolean = importInProgress

    /** 导入备份前加锁置位：与后台同步互斥，期间抑制周期自动同步。 */
    fun beginImport(): Boolean = synchronized(importLock) {
        if (importInProgress || isSyncRunning()) return false
        importInProgress = true
        true
    }

    fun endImport() {
        synchronized(importLock) {
            importInProgress = false
        }
    }

    /** 数据变更版本号：界面读它重组，任何线程 bump。 */
    val dataVersion = mutableStateOf(0L)

    /** 启动状态：升级前备份失败或数据库迁移失败时阻止进入主界面，并提供重试。 */
    val startupError = mutableStateOf<String?>(null)
    val startupReady = mutableStateOf(false)
    private var servicesStarted = false

    /** Phase 4：今日重点（最多 3 项，按本地自然日自动过期）。 */
    val todayFocusIds = mutableStateOf<List<Long>>(emptyList())
    @Volatile private var todayFocusDateIso: String =
        TaskTime.localDateOf(System.currentTimeMillis(), TimeZone.currentSystemDefault()).toString()

    private fun currentDateIso(nowMillis: Long = System.currentTimeMillis()): String =
        TaskTime.localDateOf(nowMillis, TimeZone.currentSystemDefault()).toString()

    private val prefsLock = Any()

    private fun storePrefsAtomicLocked() {
        runCatching {
            val target = prefsFile()
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.outputStream().use { prefs.store(it, null) }
            if (target.exists() && !tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            } else if (!target.exists()) {
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
        }
    }

    private fun persistTodayFocusLocked() {
        prefs.setProperty("today_focus_date", todayFocusDateIso)
        prefs.setProperty("today_focus_ids", TodayFocusStore.serialize(todayFocusIds.value))
        storePrefsAtomicLocked()
    }

    /** 跨天检查：若自然日已变化，清空昨日重点并立即刷新界面。 */
    fun refreshFocusDateIfNeeded(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val today = currentDateIso(nowMillis)
        if (today == todayFocusDateIso) return false
        synchronized(prefsLock) {
            todayFocusDateIso = today
            todayFocusIds.value = emptyList()
            persistTodayFocusLocked()
        }
        return true
    }

    /** 切换今日重点：自动处理跨天重置、3 项上限与持久化，并 bump 界面。 */
    fun toggleTodayFocus(taskId: Long): ToggleFocusResult {
        val now = System.currentTimeMillis()
        val today = currentDateIso(now)
        if (today != todayFocusDateIso) {
            refreshFocusDateIfNeeded(now)
        }
        val (next, result) = synchronized(prefsLock) {
            if (today != todayFocusDateIso) {
                todayFocusDateIso = today
                todayFocusIds.value = emptyList()
            }
            val pair = TodayFocusStore.toggle(todayFocusIds.value, taskId)
            todayFocusDateIso = today
            todayFocusIds.value = pair.first
            persistTodayFocusLocked()
            pair
        }
        runCatching { bump() }
        return result
    }

    /** 分钟级心跳（供日历红线、相对时间徽标与跨天日期刷新使用）。 */
    val minuteTick = mutableStateOf(System.currentTimeMillis() / 60_000L)

    /** 窗口从托盘/最小化恢复或托盘菜单进入今日待办时：校验跨天并刷新所有派生数据。 */
    fun onWindowRestored() {
        val now = System.currentTimeMillis()
        val today = TaskTime.localDateOf(now, TimeZone.currentSystemDefault())
        if (today != lastRolloverDay) {
            lastRolloverDay = today
            // 跨天恢复窗口时异步补跑回收站自动清理，不阻塞界面线程
            scheduler.execute { runCatching { runTrashAutoPurgeIfEnabled() } }
        }
        refreshFocusDateIfNeeded(now)
        minuteTick.value = now / 60_000L
        try {
            bump()
        } catch (_: Throwable) {
            SwingUtilities.invokeLater { runCatching { bump() } }
        }
    }

    /** Windows 系统深浅色实时状态（启动与 15s 巡检自动刷新）。 */
    val systemDark = mutableStateOf(false)

    /** 桌面强提醒弹窗状态（非空时弹出独立置顶提醒窗，即使主窗缩进托盘）。 */
    val activeAlert = mutableStateOf<ReminderAlert?>(null)
    val pendingAlertCount = mutableStateOf(0)
    val pendingReminderTaskId = mutableStateOf<Long?>(null)
    var openTaskFromReminder: ((Long) -> Unit)? = null

    /** 右下角柔彩 Toast 浮窗状态（替代丑陋的 dorkbox Notify）。 */
    val activeToast = mutableStateOf<ReminderAlert?>(null)

    /** 托盘退出请求：由 MainRoot 先做未保存草稿确认，再执行真正退出。 */
    val taskDraft = TaskDraftController()
    val exitRequested = mutableStateOf(false)

    /** 后台自动同步的最近错误（用于侧边栏红点与错误文案）。 */
    val autoSyncError = mutableStateOf<String?>(null)
    val autoSyncRunningUi = mutableStateOf(false)
    val syncUiTick = mutableStateOf(0L)

    /** 托盘右键自绘浮层菜单锚点（打开主窗 / 快速记想法 / 立即同步 / 退出，跟随主题圆角渲染）。 */
    val trayMenuAnchor = mutableStateOf<TrayMenuAnchor?>(null)

    /** 全局热键注册状态（用于设置页展示及冲突提示）。 */
    val hotkeyStatus = mutableStateOf(HotkeyStatus(HotkeySpec.DEFAULT, false, "正在注册…"))

    /** 最近一次自动备份时间戳（毫秒）。 */
    val lastAutoBackupMs = mutableStateOf(0L)

    /** Phase 3 响应式界面偏好：列表密度与三栏自定义宽度/折叠状态。 */
    val textScalePercent = mutableStateOf(100)
    val taskListDensity = mutableStateOf(TaskListDensity.COMFORTABLE)
    val sidebarWidthOverrideDp = mutableStateOf<Float?>(null)
    val drawerWidthOverrideDp = mutableStateOf<Float?>(null)
    val sidebarCollapsedState = mutableStateOf(false)
    val todayOverviewEnabled = mutableStateOf(true)
    val quickCaptureNotice = mutableStateOf<String?>(null)

    fun postQuickCaptureNotice(message: String) {
        quickCaptureNotice.value = message
    }

    private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "yiqi-reminders") }
    /** 响铃播放独立线程：音频设备唤醒阻塞时不拖慢提醒巡检。 */
    private val audioAlertExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "yiqi-audio-alerts").apply { isDaemon = true }
    }
    private val backupExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "yiqi-backup").apply { isDaemon = true } }
    private val fired = ConcurrentHashMap<Long, Long>()

    /** 待弹提醒队列：同一巡检窗口内多条待办/习惯同时到点时依次弹出，不再互相覆盖漏提醒。 */
    private val reminderQueue = ReminderQueue()
    private val firedHabits = ConcurrentHashMap<Long, String>()
    private val prefs = Properties()
    private var lockChannel: FileChannel? = null
    private var lock: FileLock? = null
    @Volatile private var ipcServer: ServerSocket? = null
    @Volatile private var trayIcon: TrayIcon? = null
    @Volatile private var lastTrayOpenMs: Long = 0L
    @Volatile private var trayMenuSeq: Long = 0L
    @Volatile private var alarmRingFuture: ScheduledFuture<*>? = null
    @Volatile private var alarmStopFuture: ScheduledFuture<*>? = null
    @Volatile private var lastRolloverDay: kotlinx.datetime.LocalDate =
        TaskTime.localDateOf(System.currentTimeMillis(), TimeZone.currentSystemDefault())
    @Volatile private var hotkeyThreadId: Int = 0
    @Volatile private var hotkeyThread: Thread? = null
    @Volatile private var autoBackupRunning: Boolean = false
    @Volatile private var exiting: Boolean = false
    @Volatile private var lastTickMs: Long = 0L
    var showWindow: () -> Unit = {}

    /** 独立轻量速记浮条触发序号（> 0 时展示屏幕居中偏上的速记浮窗，不拉起主窗）。 */
    val quickCaptureSeq = mutableStateOf(0L)

    /** 全局快捷键触发时 bump（供打开主窗后跳转场景）。 */
    val quickAddSignal = mutableStateOf(0L)
    /** 托盘菜单「查看今日待办」信号：自增后由主窗口导航到待办 / 今天。 */
    val openTodayTasksSignal = mutableStateOf(0L)
    var onHotkey: () -> Unit = {}

    fun openQuickCapture() {
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot {
                quickCaptureSeq.value = quickCaptureSeq.value + 1L
            }
        }
    }

    /** 托盘菜单「查看今日待办」：唤起主窗并让待办页切到「今天」。 */
    fun openTodayTasks() {
        SwingUtilities.invokeLater {
            onWindowRestored()
            showWindow()
            Snapshot.withMutableSnapshot {
                openTodayTasksSignal.value = openTodayTasksSignal.value + 1L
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
            ipcServer = server
            Thread {
                while (!server.isClosed) {
                    runCatching {
                        server.accept().use { client ->
                            client.soTimeout = 1500
                            val cmd = client.getInputStream().bufferedReader(Charsets.UTF_8).readLine()
                            if (cmd == "SHOW") {
                                SwingUtilities.invokeLater {
                                    onWindowRestored()
                                    showWindow()
                                }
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

    /**
     * 打开数据库前做升级前一致性备份：
     * - 仅对已存在且版本低于当前 schema 的库执行；
     * - `VACUUM INTO` 快照包含 WAL 中已提交数据，随后只读校验 quick_check、user_version 与行数；
     * - 任何失败都抛错并阻止迁移，启动页显示原因与重试。
     */
    private fun writePreUpgradeDbCopyIfNeeded(dbFile: File) {
        if (!dbFile.isFile || dbFile.length() <= 0L) return
        val version = sqliteUserVersion(dbFile) ?: return
        if (version >= SchemaMigrations.CURRENT_VERSION) return
        writePreUpgradeDbCopyTo(dbFile, backupsDir, version)
    }

    internal fun writePreUpgradeDbCopyTo(
        dbFile: File,
        backupRoot: File,
        sourceVersion: Long = sqliteUserVersion(dbFile) ?: 0L,
        availableBytes: (File) -> Long = { it.usableSpace },
    ) {
        if (sourceVersion >= SchemaMigrations.CURRENT_VERSION) return
        if (backupRoot.exists() && !backupRoot.isDirectory) {
            throw java.io.IOException("备份路径不是目录：${backupRoot.absolutePath}")
        }
        if (!backupRoot.exists() && !backupRoot.mkdirs()) {
            throw java.io.IOException("无法创建备份目录：${backupRoot.absolutePath}")
        }
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"))
        val targetDir = File(backupRoot, "pre-upgrade-v$sourceVersion-$stamp")
        if (!targetDir.mkdirs()) {
            throw java.io.IOException("无法创建升级前备份目录：${targetDir.absolutePath}")
        }
        val target = File(targetDir, "tasks.db")
        try {
            // VACUUM 可能压缩空闲页，使用实际已分配的非空闲页作为空间下限。
            java.sql.DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
                val required = conn.createStatement().use { st ->
                    fun pragma(name: String) = st.executeQuery("PRAGMA $name").use { rs -> rs.next(); rs.getLong(1) }
                    (pragma("page_count") - pragma("freelist_count")) * pragma("page_size")
                }
                if (availableBytes(targetDir) < required) {
                    throw java.io.IOException("升级前备份空间不足，请释放磁盘空间后重试")
                }
                val escaped = target.absolutePath.replace("'", "''")
                conn.createStatement().use { st -> st.execute("VACUUM INTO '$escaped'") }
            }
            if (!target.isFile || target.length() <= 0L) {
                throw java.io.IOException("备份文件未生成或为空：${target.absolutePath}")
            }
            val readOnlyUrl = "jdbc:sqlite:" + target.absoluteFile.toURI().toASCIIString() + "?mode=ro"
            java.sql.DriverManager.getConnection(readOnlyUrl).use { conn ->
                val check = conn.createStatement().use { st ->
                    st.executeQuery("PRAGMA quick_check").use { rs ->
                        val lines = ArrayList<String>()
                        while (rs.next()) lines += rs.getString(1) ?: ""
                        lines
                    }
                }
                if (check.isEmpty() || check.any { it.lowercase() != "ok" }) {
                    throw java.io.IOException("备份完整性校验失败：${check.joinToString(";")}")
                }
                val backedUpVersion = conn.createStatement().use { st ->
                    st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getLong(1) else -1L }
                }
                if (backedUpVersion != sourceVersion) {
                    throw java.io.IOException("备份版本不一致：source=$sourceVersion backup=$backedUpVersion")
                }
            }
            val sourceCount = sqliteTableCount(dbFile, "tasks")
            val backupCount = sqliteTableCount(target, "tasks")
            if (sourceCount != null && backupCount != null && sourceCount != backupCount) {
                throw java.io.IOException("备份行数不一致：source=$sourceCount backup=$backupCount")
            }
        } catch (t: Throwable) {
            runCatching { target.delete() }
            runCatching { targetDir.deleteRecursively() }
            if (t is java.io.IOException && t.message?.startsWith("升级前") == true) throw t
            throw java.io.IOException("升级前备份失败：${t.message ?: t.javaClass.simpleName}", t)
        }
    }

    private fun sqliteUserVersion(file: File): Long? = runCatching {
        java.sql.DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getLong(1) else null }
            }
        }
    }.getOrNull()

    private fun sqliteTableCount(file: File, table: String): Long? = runCatching {
        java.sql.DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.executeQuery("SELECT COUNT(*) FROM $table").use { rs -> if (rs.next()) rs.getLong(1) else null }
            }
        }
    }.getOrNull()

    fun retryStartup() {
        if (::db.isInitialized) runCatching { db.driver.close() }
        init()
    }

    fun init() {
        startupError.value = null
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val dbFile = File(dataDir, "tasks.db")
        val firstLaunch = !dbFile.exists() && !prefsFile().exists() && !File(dataDir, "pet.json").exists()
        try {
            writePreUpgradeDbCopyIfNeeded(dbFile)
        } catch (t: Throwable) {
            startupError.value = t.message ?: "升级前备份失败"
            return
        }
        // 与服务端 Database.kt 保持一致：WAL + busy_timeout + synchronous=NORMAL，
        // 避免 UI / 提醒巡检 / 同步 / 备份 4 线程并发读写同一 tasks.db 时抛 SQLITE_BUSY。
        val connProps = Properties().apply {
            put("journal_mode", "WAL")
            put("busy_timeout", "10000")
            put("synchronous", "NORMAL")
        }
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + dbFile.absolutePath, connProps)
        val initNow = System.currentTimeMillis()
        try {
            db = SchemaMigrations.openAndMigrate(driver, initNow, runDataMigration = true)
        } catch (t: Throwable) {
            runCatching { driver.close() }
            startupError.value = "数据库升级失败：${t.message ?: t.javaClass.simpleName}"
            return
        }
        ensureUnfiledList()
        runCatching {
            prefsFile().takeIf { it.exists() }?.inputStream()?.use { prefs.load(it) }
        }
        val initDateIso = currentDateIso(initNow)
        todayFocusDateIso = initDateIso
        todayFocusIds.value = TodayFocusStore.parse(
            prefs.getProperty("today_focus_date"),
            prefs.getProperty("today_focus_ids"),
            initDateIso,
        )
        loadFiredHabitsFromPrefs()
        Pal.themeMode = prefThemeMode()
        Pal.accentIndex = prefAccent()
        Pal.dynamicMotion = prefDynamicMotion()
        textScalePercent.value = prefValue("text_scale").toIntOrNull()?.takeIf { it in listOf(90, 100, 110) } ?: 100
        SavedTaskViews.load()
        taskListDensity.value = prefTaskListDensity()
        sidebarWidthOverrideDp.value = prefSidebarWidthDp()
        drawerWidthOverrideDp.value = prefDrawerWidthDp()
        sidebarCollapsedState.value = prefSidebarCollapsed()
        todayOverviewEnabled.value = prefTodayOverviewEnabled()
        lastAutoBackupMs.value = prefLastAutoBackupMs()
        systemDark.value = querySystemDark()
        lastRolloverDay = TaskTime.localDateOf(System.currentTimeMillis(), TimeZone.currentSystemDefault())
        lastTickMs = System.currentTimeMillis()
        runCatching { runTrashAutoPurgeIfEnabled() }
        if (!servicesStarted) {
            servicesStarted = true
            startTray()
            startHotkey(prefHotkeySpec())
            if (firstLaunch) setPref("pet_choice_pending", "true")
            DesktopPetController.offerPet.value = prefValue("pet_choice_pending").toBoolean()
            DesktopPetController.hideWhileWriting.value = prefValue("pet_hide_writing").toBoolean()
            DesktopPetController.init()
            scheduler.scheduleAtFixedRate({ runCatching { periodicTick() } }, 10, 15, TimeUnit.SECONDS)
        }
        startupReady.value = true
    }

    fun ensureUnfiledList() {
        val existing = db.yiqi.listsQueries.selectAllLists().executeAsList().firstOrNull { it.uuid == UNFILED_LIST_UUID }
        val now = System.currentTimeMillis()
        if (existing == null) {
            db.yiqi.listsQueries.insertList(
                "未分类", Color(0xFF8E8E93).toArgb().toLong(), 0L, 2L,
                UNFILED_LIST_UUID, now,
            )
        } else if (existing.deleted != 0L) {
            val resurrectedAt = maxOf(now, existing.updated_at + 1L)
            db.driver.execute(
                identifier = null,
                sql = "UPDATE lists SET deleted = 0, updated_at = ? WHERE _id = ?",
                parameters = 2,
                binders = {
                    bindLong(0, resurrectedAt)
                    bindLong(1, existing._id)
                },
            )
        }
    }

    fun unfiledListId(): Long {
        val active = db.yiqi.listsQueries.selectAllLists().executeAsList()
            .firstOrNull { it.uuid == UNFILED_LIST_UUID && it.deleted == 0L }
        if (active != null) return active._id
        ensureUnfiledList()
        return db.yiqi.listsQueries.selectAllLists().executeAsList()
            .first { it.uuid == UNFILED_LIST_UUID && it.deleted == 0L }._id
    }

    fun bump() {
        Snapshot.withMutableSnapshot {
            if (::db.isInitialized) DesktopDataCache.invalidate(db)
            dataVersion.value = dataVersion.value + 1
        }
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
    fun prefNoteSortAsc(): Boolean = prefs.getProperty("note_sort_asc", "false").toBoolean()
    fun prefValue(key: String, default: String = ""): String = prefs.getProperty(key, default)
    fun prefCalendarMode(): Int = (prefs.getProperty("calendar_mode", "1").toIntOrNull() ?: 1).coerceIn(0, 2)
    fun setCalendarMode(mode: Int) = setPref("calendar_mode", mode.coerceIn(0, 2).toString())
    fun prefTodayGroupMode(): String = prefs.getProperty("today_group_mode", "time")
    fun setTodayGroupMode(mode: String) = setPref("today_group_mode", mode)
    fun prefPlanBoardMode(): Boolean = prefs.getProperty("plan_board_mode", "true").toBoolean()
    fun setPlanBoardMode(board: Boolean) = setPref("plan_board_mode", board.toString())
    fun prefTaskSortMode(): String = prefs.getProperty("task_sort_mode", "default")
    fun setTaskSortMode(mode: String) = setPref("task_sort_mode", mode)

    fun prefAutoBackupEnabled(): Boolean = prefs.getProperty("auto_backup_enabled", "true").toBoolean()
    fun prefTrashAutoPurge(): Boolean = prefs.getProperty("trash_auto_purge", "true").toBoolean()
    fun prefAutoSyncEnabled(): Boolean = prefs.getProperty("sync_auto_enabled", "true").toBoolean()

    fun prefSidebarCollapsed(): Boolean = prefs.getProperty("sidebar_collapsed", "false").toBoolean()
    fun setSidebarCollapsed(collapsed: Boolean) {
        sidebarCollapsedState.value = collapsed
        setPref("sidebar_collapsed", collapsed.toString())
    }
    fun prefTodayOverviewEnabled(): Boolean = prefs.getProperty("today_overview", "true").toBoolean()
    fun setTodayOverviewEnabled(enabled: Boolean) {
        todayOverviewEnabled.value = enabled
        setPref("today_overview", enabled.toString())
    }
    fun prefSidebarSectionCollapsed(section: String): Boolean = prefs.getProperty("sidebar_sec_$section", "false").toBoolean()
    fun setSidebarSectionCollapsed(section: String, collapsed: Boolean) = setPref("sidebar_sec_$section", collapsed.toString())

    fun prefTaskListDensity(): TaskListDensity =
        TaskListDensity.fromPref(prefs.getProperty("task_list_density"))

    fun setTaskListDensity(density: TaskListDensity) {
        taskListDensity.value = density
        setPref("task_list_density", density.prefKey)
    }

    fun prefSidebarWidthDp(): Float? = prefs.getProperty("sidebar_width_dp")?.toFloatOrNull()
        ?.takeIf { it.isFinite() && it in DesignTokens.SIDEBAR_MIN_DP..DesignTokens.SIDEBAR_MAX_DP }

    fun setSidebarWidthDp(widthDp: Float?) {
        if (widthDp == null) {
            sidebarWidthOverrideDp.value = null
            clearPref("sidebar_width_dp")
        } else {
            val clamped = widthDp.coerceIn(DesignTokens.SIDEBAR_MIN_DP, DesignTokens.SIDEBAR_MAX_DP)
            sidebarWidthOverrideDp.value = clamped
            setPref("sidebar_width_dp", clamped.toString())
        }
    }

    fun prefDrawerWidthDp(): Float? = prefs.getProperty("drawer_width_dp")?.toFloatOrNull()
        ?.takeIf { it.isFinite() && it in DesignTokens.DRAWER_MIN_DP..DesignTokens.DRAWER_MAX_DP }

    fun setDrawerWidthDp(widthDp: Float?) {
        if (widthDp == null) {
            drawerWidthOverrideDp.value = null
            clearPref("drawer_width_dp")
        } else {
            val clamped = widthDp.coerceIn(DesignTokens.DRAWER_MIN_DP, DesignTokens.DRAWER_MAX_DP)
            drawerWidthOverrideDp.value = clamped
            setPref("drawer_width_dp", clamped.toString())
        }
    }

    /** 单次清除左右栏宽度覆盖并把侧栏恢复展开，然后统一落盘。 */
    fun resetLayoutDefaults() {
        synchronized(prefsLock) {
            prefs.remove("sidebar_width_dp")
            prefs.remove("drawer_width_dp")
            prefs.setProperty("sidebar_collapsed", "false")
            storePrefsAtomicLocked()
        }
        sidebarWidthOverrideDp.value = null
        drawerWidthOverrideDp.value = null
        sidebarCollapsedState.value = false
    }

    fun setAutoSyncEnabled(enabled: Boolean) = setPref("sync_auto_enabled", enabled.toString())

    fun syncServerUrl(): String = prefs.getProperty("sync_server_url", "http://127.0.0.1:8742")

    fun setSyncServerUrl(url: String) = setPref("sync_server_url", url.trim())

    private fun syncDeviceId(): String {
        val existing = prefs.getProperty("sync_device_id")?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val generated = "windows-" + UUID.randomUUID().toString()
        setPref("sync_device_id", generated)
        return generated
    }

    private fun syncDeviceName(): String {
        val os = System.getProperty("os.name").orEmpty().ifBlank { "Windows" }
        val arch = System.getProperty("os.arch").orEmpty()
        return listOf(os, arch).filter { it.isNotBlank() }.joinToString(" ").take(128)
    }

    private fun syncProducedChanges(r: SyncResult): Boolean =
        r.pulled > 0 || r.pushed > 0 || r.rejected > 0 || r.uploadedMedia > 0 || r.downloadedMedia > 0

    /** 后台执行一次同步；与自动同步共享同一运行态计数，回调在主线程（Compose/Swing）收到结果。 */
    fun syncNowAsync(onDone: (Result<SyncResult>) -> Unit = {}) {
        val rejected = synchronized(importLock) {
            if (importInProgress) {
                true
            } else {
                activeSyncCount.incrementAndGet()
                false
            }
        }
        if (rejected) {
            SwingUtilities.invokeLater {
                onDone(Result.failure(IllegalStateException("正在导入备份，请稍后再同步")))
            }
            return
        }
        lastAutoSyncAttemptMs = System.currentTimeMillis()
        SwingUtilities.invokeLater { autoSyncRunningUi.value = true }
        syncExecutor.execute {
            var result: Result<SyncResult>? = null
            var preloaded: Pair<Long, Long>? = null
            try {
                result = runCatching { syncEngine.syncNow(preSyncBackupDir = backupsDir) }
                if (result.isSuccess) {
                    ensureUnfiledList()
                    val r = result.getOrNull()
                    if (r != null && syncProducedChanges(r)) {
                        // 在后台线程提前构建下一版本共享快照，避免切回主线程后 Compose/EDT 阻塞做全表扫描
                        val baseVersion = dataVersion.value
                        val nextVer = baseVersion + 1L
                        if (runCatching { DesktopDataCache.preload(db, nextVer) }.isSuccess) {
                            preloaded = baseVersion to nextVer
                        }
                    }
                }
            } finally {
                val stillRunning = activeSyncCount.decrementAndGet() > 0
                val finished = result ?: Result.failure(IllegalStateException("同步中断"))
                SwingUtilities.invokeLater {
                    autoSyncRunningUi.value = stillRunning
                    finished.onSuccess { r ->
                        autoSyncError.value = if (r.failedMediaUploads > 0 || r.failedMediaDownloads > 0) {
                            r.lastSyncResult
                        } else {
                            null
                        }
                        if (syncProducedChanges(r)) {
                            val prepared = preloaded
                            if (prepared != null && dataVersion.value == prepared.first) {
                                // 期间无本地 bump：直接切换到已预加载好的 nextVer 快照
                                dataVersion.value = prepared.second
                            } else {
                                // 期间发生本地写入：丢弃可能陈旧的预加载快照并推进版本强制重新读取
                                DesktopDataCache.invalidate(db)
                                dataVersion.value = dataVersion.value + 1L
                            }
                        } else {
                            syncUiTick.value = syncUiTick.value + 1L
                        }
                    }.onFailure { err ->
                        autoSyncError.value = SyncErrorText.sync(err).take(120)
                        syncUiTick.value = syncUiTick.value + 1L
                    }
                    onDone(finished)
                }
            }
        }
    }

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
        val previous = prefHotkeySpec()
        startHotkey(spec) { ok ->
            if (ok) {
                setPref("hotkey_mods", spec.modifiers.toString())
                setPref("hotkey_vk", spec.vk.toString())
            } else if (previous != spec) {
                // 新热键注册失败时自动恢复旧热键，不覆盖仍可用的持久化配置
                startHotkey(previous) { prevOk ->
                    val errMsg = "注册失败：${spec.label()} 可能已被其他程序占用" +
                        if (prevOk) "（已保留原热键 ${previous.label()}）" else ""
                    SwingUtilities.invokeLater {
                        Snapshot.withMutableSnapshot {
                            hotkeyStatus.value = HotkeyStatus(previous, prevOk, errMsg)
                        }
                    }
                }
            }
        }
    }

    fun pauseHotkeyForCapture() {
        stopHotkey()
    }

    fun resumeHotkeyAfterCapture() {
        startHotkey(prefHotkeySpec())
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
        AutoBackup.prune(backupsDir, keep)
        setPref("auto_backup_last_ms", now.toString())
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot { lastAutoBackupMs.value = now }
        }
        target
    }

    /** 导入/恢复/首次同步前的安全副本：统一写入备份目录并参与滚动清理。 */
    fun writeSafetyBackup(kind: String): File = AutoBackup.writeSafetyCopy(
        backupDir = backupsDir,
        db = db,
        nowMillis = System.currentTimeMillis(),
        kind = kind,
        maxKeep = prefAutoBackupKeepCount(),
        settings = exportStylePrefs(),
    ) { name -> mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }

    fun listAutoBackups(): List<File> = AutoBackup.list(backupsDir)

    fun exportStylePrefs(): JsonObject = synchronized(prefsLock) {
        buildJsonObject {
            prefs.stringPropertyNames()
                .filter { it.startsWith("list_color:") || it.startsWith("list_icon:") }
                .forEach { k ->
                    prefs.getProperty(k)?.toIntOrNull()?.let { put(k, it) }
                }
        }
    }

    fun importStylePrefs(settings: JsonObject?) {
        if (settings == null) return
        synchronized(prefsLock) {
            var changed = false
            settings.forEach { (k, v) ->
                if (k.startsWith("list_color:") || k.startsWith("list_icon:")) {
                    val iv = (v as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return@forEach
                    prefs.setProperty(k, iv.toString())
                    changed = true
                }
            }
            if (changed) storePrefsAtomicLocked()
        }
    }

    fun prefWindowBounds(): SavedWindowBounds {
        val rawW = (prefs.getProperty("win_w")?.toIntOrNull() ?: 1280).coerceIn(840, 3840)
        val rawH = (prefs.getProperty("win_h")?.toIntOrNull() ?: 840).coerceIn(580, 2160)
        val rawX = prefs.getProperty("win_x")?.toIntOrNull()
        val rawY = prefs.getProperty("win_y")?.toIntOrNull()
        val validPos = if (rawX != null && rawY != null && isBoundsOnAnyScreen(rawX, rawY, rawW, rawH)) rawX to rawY else null
        val workArea = runCatching {
            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val dev = if (validPos != null) {
                ge.screenDevices.firstOrNull { d -> d.defaultConfiguration.bounds.contains(validPos.first + 40, validPos.second + 20) }
                    ?: ge.defaultScreenDevice
            } else {
                ge.defaultScreenDevice
            }
            val gc = dev.defaultConfiguration
            val b = gc.bounds
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
            (b.width - insets.left - insets.right) to (b.height - insets.top - insets.bottom)
        }.getOrNull()
        val (w, h) = if (workArea != null) clampWindowSizeToWorkArea(rawW, rawH, workArea.first, workArea.second) else rawW to rawH
        val max = prefs.getProperty("win_max", "false").toBoolean()
        return SavedWindowBounds(validPos?.first, validPos?.second, w, h, max)
    }

    private fun isBoundsOnAnyScreen(x: Int, y: Int, w: Int, h: Int): Boolean {
        if (x < -10_000 || y < -10_000) return false
        return runCatching {
            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            ge.screenDevices.any { dev ->
                val gc = dev.defaultConfiguration
                val b = gc.bounds
                val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
                val workTop = b.y + insets.top
                val workBottom = b.y + b.height - insets.bottom
                val workLeft = b.x + insets.left
                val workRight = b.x + b.width - insets.right
                val overlapX = minOf(x + w, workRight) - maxOf(x, workLeft)
                // 标题栏必须位于可用工作区内，且水平可见至少 120px，防止拔掉副屏后窗口无法拖动
                overlapX >= 120 && y >= workTop - 8 && y < workBottom - 40
            }
        }.getOrDefault(true)
    }

    fun saveWindowBounds(x: Int?, y: Int?, width: Int, height: Int, maximized: Boolean) {
        synchronized(prefsLock) {
            if (!maximized) {
                if (x != null && y != null && x > -10_000 && y > -10_000) {
                    prefs.setProperty("win_x", x.toString())
                    prefs.setProperty("win_y", y.toString())
                }
                prefs.setProperty("win_w", width.coerceIn(840, 3840).toString())
                prefs.setProperty("win_h", height.coerceIn(580, 2160).toString())
            }
            prefs.setProperty("win_max", maximized.toString())
            storePrefsAtomicLocked()
        }
    }

    fun setPref(key: String, value: String) {
        synchronized(prefsLock) {
            prefs.setProperty(key, value)
            storePrefsAtomicLocked()
        }
    }

    private fun clearPref(key: String) {
        synchronized(prefsLock) {
            prefs.remove(key)
            storePrefsAtomicLocked()
        }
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
        val alert = activeAlert.value ?: return
        clearReminderAndShowNext { activeAlert.value = null }
        if (!alert.isTest && alert.reminderId > 0) {
            val now = System.currentTimeMillis()
            val snoozeAt = now + minutes * 60_000L
            db.yiqi.remindersQueries.setSnooze(snoozeAt, now, alert.reminderId)
            fired.remove(alert.reminderId)
            bump()
        }
    }

    fun completeActiveAlert() {
        val alert = activeAlert.value ?: return
        clearReminderAndShowNext { activeAlert.value = null }
        if (!alert.isTest && alert.taskId > 0) {
            val now = System.currentTimeMillis()
            db.yiqi.tasksQueries.markCompleted(now, now, alert.taskId)
            bump()
        }
    }

    fun dismissActiveAlert() {
        clearReminderAndShowNext { activeAlert.value = null }
    }

    fun dismissActiveToast() {
        clearReminderAndShowNext { activeToast.value = null }
    }

    /** 导入备份覆盖整库后清理内存提醒状态与旧库今日重点/同步游标，防止旧 ID 或旧游标污染新库。 */
    fun resetReminderRuntimeAfterImport() {
        fired.clear()
        clearFiredHabitsPrefs()
        stopAlarmSoundLoop()
        // 旧库自增 _id 在新库可能对应完全不同的任务：清空内存与持久化的今日重点
        synchronized(prefsLock) {
            todayFocusDateIso = currentDateIso()
            todayFocusIds.value = emptyList()
            prefs.setProperty("today_focus_date", todayFocusDateIso)
            prefs.setProperty("today_focus_ids", "")
            storePrefsAtomicLocked()
        }
        // 整库恢复后同步游标/已推送修订不再可信：登录态下重置本地同步状态
        runCatching {
            if (syncEngine.currentSession() != null) syncEngine.resetLocalSyncState()
        }
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot {
                reminderQueue.clear()
                pendingAlertCount.value = 0
                activeAlert.value = null
                activeToast.value = null
                DesktopPetController.syncClearYiqiReminder()
            }
        }
    }

    /** 对习惯在指定 YYYYMMDD 日期增量打卡（+1 / -1），并返回更新后计数；若已达标则收起活跃习惯提醒。 */
    fun incrementHabitCount(
        habit: Habits,
        ymd: Int,
        delta: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int {
        var nextCount = 0
        db.yiqi.transaction {
            val existing = db.yiqi.habit_logsQueries.selectLogForDay(habit._id, ymd.toLong()).executeAsOneOrNull()
            if (existing == null) {
                nextCount = delta.coerceAtLeast(0)
                if (nextCount > 0) {
                    db.yiqi.habit_logsQueries.insertLog(
                        habit = habit._id,
                        habit_uuid = habit.uuid.orEmpty(),
                        log_date = ymd.toLong(),
                        count = nextCount.toLong(),
                        memo = "",
                        created = nowMillis,
                        uuid = UUID.randomUUID().toString(),
                        updated_at = nowMillis,
                    )
                }
            } else {
                val base = if (existing.deleted == 0L) existing.count.toInt().coerceAtLeast(0) else 0
                nextCount = (base + delta).coerceAtLeast(0)
                db.yiqi.habit_logsQueries.updateLog(
                    count = nextCount.toLong(),
                    memo = existing.memo,
                    deleted = 0L,
                    updated_at = nowMillis,
                    _id = existing._id,
                )
            }
        }
        val todayYmd = HabitMath.todayYmd(nowMillis, desktopZone)
        if (ymd == todayYmd && nextCount.toLong() >= habit.target_count.coerceAtLeast(1L)) {
            dismissHabitAlertsIfMatches(habit._id)
        }
        return nextCount
    }

    internal fun dismissHabitAlertsIfMatches(habitId: Long) {
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot {
                var changed = false
                if (activeAlert.value?.let { it.isHabit && it.habitId == habitId } == true) {
                    stopAlarmSoundLoop()
                    activeAlert.value = null
                    changed = true
                }
                if (activeToast.value?.let { it.isHabit && it.habitId == habitId } == true) {
                    activeToast.value = null
                    changed = true
                }
                val petAlert = DesktopPetController.activeAlert.value
                if (petAlert is PetBubbleAlert.Yiqi && petAlert.alert.isHabit && petAlert.alert.habitId == habitId) {
                    DesktopPetController.syncClearYiqiReminder()
                    changed = true
                }
                val removedQueued = reminderQueue.removeAllWhere { it.isHabit && it.habitId == habitId }
                if (removedQueued > 0) {
                    pendingAlertCount.value = reminderQueue.pendingCount()
                    changed = true
                }
                if (changed) showNextQueuedReminder()
            }
        }
    }

    fun checkInActiveHabitAlert() {
        val alert = activeAlert.value ?: return
        clearReminderAndShowNext { activeAlert.value = null }
        if (!alert.isTest && alert.isHabit && alert.habitId > 0L) {
            val now = System.currentTimeMillis()
            val habit = db.yiqi.habitsQueries.selectHabitById(alert.habitId).executeAsOneOrNull()
            if (habit != null && habit.deleted == 0L) {
                val ymd = HabitMath.todayYmd(now, desktopZone)
                incrementHabitCount(habit, ymd, +1, now)
                bump()
            }
        }
    }

    fun checkInActiveHabitToast() {
        val alert = activeToast.value ?: return
        clearReminderAndShowNext { activeToast.value = null }
        if (!alert.isTest && alert.isHabit && alert.habitId > 0L) {
            val now = System.currentTimeMillis()
            val habit = db.yiqi.habitsQueries.selectHabitById(alert.habitId).executeAsOneOrNull()
            if (habit != null && habit.deleted == 0L) {
                val ymd = HabitMath.todayYmd(now, desktopZone)
                incrementHabitCount(habit, ymd, +1, now)
                bump()
            }
        }
    }

    @Synchronized
    private fun loadFiredHabitsFromPrefs() {
        firedHabits.clear()
        prefs.stringPropertyNames()
            .filter { it.startsWith("habit_fired:") }
            .forEach { key ->
                val id = key.removePrefix("habit_fired:").toLongOrNull() ?: return@forEach
                val v = prefs.getProperty(key)?.takeIf { it.isNotBlank() } ?: return@forEach
                firedHabits[id] = v
            }
    }

    private fun markHabitFired(habitId: Long, fireKey: String) {
        synchronized(prefsLock) {
            firedHabits[habitId] = fireKey
            prefs.setProperty("habit_fired:$habitId", fireKey)
            storePrefsAtomicLocked()
        }
    }

    private fun clearFiredHabitsPrefs() {
        synchronized(prefsLock) {
            firedHabits.clear()
            val keys = prefs.stringPropertyNames().filter { it.startsWith("habit_fired:") }
            if (keys.isNotEmpty()) {
                keys.forEach { prefs.remove(it) }
                storePrefsAtomicLocked()
            }
        }
    }

    fun snoozeActiveToast(minutes: Int) {
        val alert = activeToast.value ?: return
        clearReminderAndShowNext { activeToast.value = null }
        if (!alert.isTest && alert.reminderId > 0) {
            val now = System.currentTimeMillis()
            val snoozeAt = now + minutes * 60_000L
            db.yiqi.remindersQueries.setSnooze(snoozeAt, now, alert.reminderId)
            fired.remove(alert.reminderId)
            bump()
        }
    }

    fun completeActiveToast() {
        val alert = activeToast.value ?: return
        clearReminderAndShowNext { activeToast.value = null }
        if (!alert.isTest && alert.taskId > 0) {
            val now = System.currentTimeMillis()
            db.yiqi.tasksQueries.markCompleted(now, now, alert.taskId)
            bump()
        }
    }

    private fun startAlarmSoundLoop() {
        stopAlarmSoundLoop()
        val durationSec = prefAlarmDurationSec().toLong()
        alarmRingFuture = audioAlertExecutor.scheduleAtFixedRate({
            runCatching { WindowsAudio.playAlertTone() }
        }, 0, 2500, TimeUnit.MILLISECONDS)
        alarmStopFuture = audioAlertExecutor.schedule({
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
        val displayTitle = when {
            alert.isTest || prefShowTitle() -> alert.title
            alert.isHabit -> "你有一条习惯提醒"
            else -> "你有一条待办提醒"
        }
        SwingUtilities.invokeLater {
            reminderQueue.enqueue(alert.copy(title = displayTitle))
            pendingAlertCount.value = reminderQueue.pendingCount()
            showNextQueuedReminder()
        }
    }

    /** 弹出队列中的下一条提醒（当前已有提醒展示时不打扰）；强提醒模式弹置顶窗并联动桌宠，弱提醒模式优先桌宠气泡接管。 */
    private fun showNextQueuedReminder() {
        val hasActive = activeAlert.value != null || activeToast.value != null || DesktopPetController.hasActiveYiqiReminder()
        val next = reminderQueue.pollNextIfIdle(hasActive) ?: return
        pendingAlertCount.value = reminderQueue.pendingCount()
        if (next.isSummary) {
            // 错过汇总保持原本的轻提示呈现（强提醒模式下也不弹置顶闹钟窗）
            audioAlertExecutor.execute { runCatching { WindowsAudio.playAlertTone() } }
            if (!DesktopPetController.presentYiqiReminder(next, strongMode = false)) {
                activeToast.value = next
            }
        } else if (prefStrongReminder()) {
            startAlarmSoundLoop()
            activeAlert.value = next
            DesktopPetController.presentYiqiReminder(next, strongMode = true)
        } else {
            audioAlertExecutor.execute { runCatching { WindowsAudio.playAlertTone() } }
            if (!DesktopPetController.presentYiqiReminder(next, strongMode = false)) {
                activeToast.value = next
            }
        }
    }

    private fun clearReminderAndShowNext(clear: () -> Unit) {
        stopAlarmSoundLoop()
        clear()
        DesktopPetController.syncClearYiqiReminder()
        showNextQueuedReminder()
    }

    fun completeYiqiAlertFromPet(alert: ReminderAlert) {
        clearReminderAndShowNext { activeAlert.value = null; activeToast.value = null }
        if (!alert.isTest && alert.taskId > 0L) {
            val now = System.currentTimeMillis()
            db.yiqi.tasksQueries.markCompleted(now, now, alert.taskId)
            bump()
            DesktopPetController.onYiqiGoalCompleted(alert.title)
        }
    }

    fun snoozeYiqiAlertFromPet(alert: ReminderAlert, minutes: Int) {
        if (!alert.isTest && alert.reminderId > 0L) {
            val now = System.currentTimeMillis()
            val snoozeAt = now + minutes * 60_000L
            db.yiqi.remindersQueries.setSnooze(snoozeAt, now, alert.reminderId)
            fired.remove(alert.reminderId)
            bump()
        }
        val hadPending = reminderQueue.pendingCount() > 0
        clearReminderAndShowNext { activeAlert.value = null; activeToast.value = null }
        if (!hadPending) {
            DesktopPetController.showBubble("好的，${minutes} 分钟后再提醒你~", 2200L)
        }
    }

    fun checkInHabitFromPet(alert: ReminderAlert) {
        clearReminderAndShowNext { activeAlert.value = null; activeToast.value = null }
        if (!alert.isTest && alert.isHabit && alert.habitId > 0L) {
            val now = System.currentTimeMillis()
            val habit = db.yiqi.habitsQueries.selectHabitById(alert.habitId).executeAsOneOrNull()
            if (habit != null && habit.deleted == 0L) {
                val ymd = HabitMath.todayYmd(now, desktopZone)
                incrementHabitCount(habit, ymd, +1, now)
                bump()
                DesktopPetController.onYiqiGoalCompleted(habit.title)
            }
        }
    }

    fun dismissYiqiAlertFromPet() {
        clearReminderAndShowNext { activeAlert.value = null; activeToast.value = null }
    }

    private fun prefsFile() = File(dataDir, "settings.properties")

    /** 15 秒周期巡检：同步系统深浅色、跨天清理检查、30 分钟窗口待办与习惯智能提醒、自动滚动备份检查。 */
    private fun periodicTick() {
        val darkNow = querySystemDark()
        if (darkNow != systemDark.value) {
            SwingUtilities.invokeLater { systemDark.value = darkNow }
        }
        val now = System.currentTimeMillis()
        val previousTick = lastTickMs
        val sleptMs = if (previousTick > 0L) now - previousTick else 0L
        lastTickMs = now
        val missedTitles = mutableListOf<String>()
        val today = TaskTime.localDateOf(now, TimeZone.currentSystemDefault())
        if (today != lastRolloverDay) {
            lastRolloverDay = today
            runCatching { runTrashAutoPurgeIfEnabled() }
            runCatching { refreshFocusDateIfNeeded(now) }
            SwingUtilities.invokeLater { bump() }
        }
        val reminderRows = db.yiqi.remindersQueries.selectActiveRemindersWithTask().executeAsList()
            .map { row ->
                ActiveReminderTick(
                    reminderId = row._id,
                    taskId = row.task,
                    title = row.task_title,
                    due = row.task_due,
                    minutes = row.minutes,
                    snooze = row.snooze,
                )
            }
        val tickOutcome = evaluateActiveReminderTicks(reminderRows, now, previousTick, sleptMs, fired)
        tickOutcome.liveAlerts.forEach { fireReminderUI(it) }
        missedTitles += tickOutcome.missedTitles

        // 习惯未达标智能提醒：已归档、今日非打卡日、本周已达标或今日已达标一律静默跳过
        val todayLocal = HabitMath.todayDate(now, desktopZone)
        val todayYmd = HabitMath.toYmd(todayLocal)
        val nowLocal = local(now)
        val nowMin = nowLocal.hour * 60 + nowLocal.minute
        val activeHabits = db.yiqi.habitsQueries.selectActiveHabits().executeAsList()
        val activeHabitIds = activeHabits.mapTo(HashSet(activeHabits.size)) { it._id }
        firedHabits.keys.retainAll(activeHabitIds)
        val todayLogsByHabit = db.yiqi.habit_logsQueries.selectLogsForDate(todayYmd.toLong()).executeAsList()
            .associateBy { it.habit }
        var allLogsCache: Map<Long, List<io.github.wufei.yiqi.db.Habit_logs>>? = null
        fun weekDoneFor(h: io.github.wufei.yiqi.db.Habits): Int {
            if (h.freq_type.toInt() != HabitMath.FreqType.WEEKLY_QUOTA) return 0
            val map = allLogsCache ?: db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
                .filter { it.deleted == 0L }
                .groupBy { it.habit }
                .also { allLogsCache = it }
            return HabitMath.weekCompletedDays(h, map[h._id].orEmpty(), todayLocal)
        }
        for (h in activeHabits) {
            val remindMin = h.remind_time?.toInt() ?: continue
            if (remindMin !in 0 until 1440) continue
            val fireKey = "$todayYmd:$remindMin"
            if (firedHabits[h._id] == fireKey) continue
            val deltaMin = nowMin - remindMin
            if (deltaMin < 0) continue
            val triggerMillis = todayLocal.atTime(remindMin / 60, remindMin % 60)
                .toInstant(desktopZone).toEpochMilliseconds()
            if (deltaMin > 30) {
                if (sleptMs > 30 * 60_000L && triggerMillis > previousTick &&
                    HabitMath.shouldFireHabitReminder(h, todayLogsByHabit[h._id], todayLocal, weekDoneFor(h))
                ) {
                    markHabitFired(h._id, fireKey)
                    missedTitles += h.title
                }
                continue
            }
            val todayLog = todayLogsByHabit[h._id]
            if (HabitMath.shouldFireHabitReminder(h, todayLog, todayLocal, weekDoneFor(h))) {
                markHabitFired(h._id, fireKey)
                fireReminderUI(
                    ReminderAlert(
                        reminderId = -h._id,
                        taskId = -1L,
                        title = h.title,
                        dueMillis = triggerMillis,
                        isTest = false,
                        habitId = h._id,
                        isHabit = true,
                    ),
                )
            }
        }
        if (missedTitles.isNotEmpty()) {
            fireMissedSummary(missedTitles.distinct())
        }
        // 自动增量同步：登录且开启自动同步时每 5 分钟一次；
        // 失败写入 autoSyncError 供侧边栏红点提示，无数据变化时只刷新同步状态而不重组全部数据。
        if (!exiting && !importInProgress && prefAutoSyncEnabled() && !isSyncRunning() && syncEngine.currentSession() != null) {
            val baseIntervalMs = 5 * 60_000L
            val intervalMs = if (syncEngine.currentState().consecutiveFailures > 0) {
                maxOf(baseIntervalMs, syncEngine.retryDelayMs())
            } else {
                baseIntervalMs
            }
            if (now - lastAutoSyncAttemptMs >= intervalMs) {
                syncNowAsync()
            }
        }
        // 自动滚动备份检查
        if (!exiting && prefAutoBackupEnabled() && !autoBackupRunning) {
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

    private fun fireMissedSummary(titles: List<String>) {
        val text = formatMissedSummaryText(titles, prefShowTitle())
        SwingUtilities.invokeLater {
            reminderQueue.enqueue(
                ReminderAlert(
                    reminderId = -2L,
                    taskId = -1L,
                    title = text,
                    dueMillis = null,
                    isSummary = true,
                ),
            )
            pendingAlertCount.value = reminderQueue.pendingCount()
            showNextQueuedReminder()
        }
    }

    private fun loadTrayImage(): BufferedImage {
        // 优先使用专门为任务栏 1:1 像素生成的 tray-32.png，避免 AWT 缩放大图在高分屏托盘发虚
        val resBytes = runCatching {
            DesktopApp::class.java.classLoader.getResourceAsStream("icon/tray-32.png")?.use { it.readBytes() }
                ?: DesktopApp::class.java.classLoader.getResourceAsStream("icon/icon-64.png")?.use { it.readBytes() }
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
        SwingUtilities.invokeLater {
            onWindowRestored()
            showWindow()
        }
    }

    fun dismissTrayMenu() {
        SwingUtilities.invokeLater {
            Snapshot.withMutableSnapshot {
                trayMenuAnchor.value = null
            }
        }
    }

    internal fun hasUnsavedDrafts() = taskDraft.hasChanges || NoteDraftRegistry.anyChanges()

    /** 托盘「退出」入口：有未保存的待办或记事草稿时先请求 MainRoot 弹确认，否则直接安全退出。 */
    fun exitApp() {
        if (hasUnsavedDrafts()) {
            Snapshot.withMutableSnapshot { exitRequested.value = true }
            SwingUtilities.invokeLater { showWindow() }
        } else {
            exitAfterCleanup()
        }
    }

    /**
     * 真正退出前的清理：
     * 1) 取消所有正在进行的录音并删除 .rec-*.pcm 临时文件；
     * 2) 停止应用内音频播放与提醒响铃循环；
     * 3) 等待正在写入的自动备份/自动同步完成（最多 12 秒，避免强杀半成品）；
     * 4) 关闭 IPC 监听与数据库连接；
     * 5) 释放热键/托盘/单实例锁后退出。
     */
    @Volatile private var exitStarted = false

    fun exitAfterCleanup() {
        if (exitStarted) return
        exitStarted = true
        exiting = true
        val cleanup: () -> Unit = {
            DesktopPetController.shutdown()
            WindowsAudioRecorder.cancelAll()
            DesktopAudioPlayer.stop()
            stopAlarmSoundLoop()
            val deadline = System.currentTimeMillis() + 12_000L
            while ((autoBackupRunning || isSyncRunning()) && System.currentTimeMillis() < deadline) {
                runCatching { Thread.sleep(50L) }
            }
            runCatching { syncExecutor.shutdown() }
            runCatching { syncExecutor.awaitTermination(3, TimeUnit.SECONDS) }
            runCatching { scheduler.shutdownNow() }
            runCatching { ipcServer?.close() }
            runCatching { db.driver.close() }
            stopHotkey()
            removeTrayIcon()
            runCatching { lock?.release() }
            runCatching { lockChannel?.close() }
            exitProcess(0)
        }
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            Thread(cleanup, "yiqi-exit-cleanup").apply { isDaemon = true }.start()
        } else {
            cleanup()
        }
    }

    private fun removeTrayIcon() {
        val icon = trayIcon ?: return
        trayIcon = null
        runCatching { SystemTray.getSystemTray().remove(icon) }
    }

    private fun startTray() {
        if (!SystemTray.isSupported()) return
        val icon = TrayIcon(loadTrayImage(), "意栖 · 意有所栖，行有所归").apply {
            isImageAutoSize = true
            // 左键单击或双击托盘图标直接唤起主窗口；右键弹 Windows 11 风格自绘菜单（打开主窗 / 快速记想法 / 立即同步 / 退出）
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
    private fun startHotkey(spec: HotkeySpec, onResult: ((Boolean) -> Unit)? = null) {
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
                onResult?.invoke(false)
                return@Thread
            }
            SwingUtilities.invokeLater {
                Snapshot.withMutableSnapshot {
                    hotkeyStatus.value = HotkeyStatus(spec, true, "已生效")
                }
            }
            onResult?.invoke(true)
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

    fun autostartEnabled(): Boolean {
        val exe = launcherPath() ?: return false
        val value = runCatching {
            Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, "yiqi")
        }.getOrNull() ?: return false
        // 校验注册表项确实指向当前安装目录（旧安装位置的残留项不再误报已启用）
        return value.contains(exe, ignoreCase = true)
    }

    fun setAutostart(enable: Boolean): Boolean {
        val exe = launcherPath() ?: return false
        return runCatching {
            // 静默启动进托盘，与设置页「自动启动并常驻系统托盘」文案一致
            if (enable) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, "yiqi", "\"$exe\" --tray")
            else Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, "yiqi")
        }.isSuccess
    }
}

const val UNFILED_LIST_UUID = "7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e"
private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
private const val HOTKEY_ID = 1
private const val VK_Y = 0x59


/** 回收站中的可选恢复项目：仅做只读诊断，绝不自动恢复或推断归属。 */
data class DeletedProjectCandidate(
    val project: Projects,
    val coDeletedTaskCount: Int,
)

data class ProjectRecoveryReport(
    val aliveProjectCount: Int,
    val deletedProjects: List<DeletedProjectCandidate>,
    val unlinkedAliveTasks: List<Tasks>,
)

/**
 * 只读诊断已软删项目与当前失去项目归属的存活待办：
 * - 列出所有软删项目及其同毫秒墓碑被删的任务数量；
 * - 列出当前存活且 `project_id == null` 的待办供用户自行选择；
 * - 不修改任何数据，也不推断这些无归属任务原本属于哪个项目。
 */
internal fun inspectProjectRecovery(db: Db): ProjectRecoveryReport {
    val allTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
    val aliveProjectCount = db.yiqi.projectsQueries.selectAliveProjects().executeAsList().size
    val deletedProjects = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
        .filter { it.deleted != 0L }
        .sortedByDescending { it.deleted }
        .map { p ->
            DeletedProjectCandidate(
                project = p,
                coDeletedTaskCount = allTasks.count { it.project_id == p._id && it.deleted == p.deleted },
            )
        }
    val unlinkedAliveTasks = allTasks
        .filter { it.deleted == 0L && it.project_id == null }
        .sortedWith(
            compareBy<Tasks> { it.done }
                .thenBy { it.due ?: Long.MAX_VALUE }
                .thenBy { it._id },
        )
    return ProjectRecoveryReport(aliveProjectCount, deletedProjects, unlinkedAliveTasks)
}

/**
 * 仅在用户明确勾选项目时恢复对应软删项目（保留原 UUID）。
 * 复用 [ProjectActions.restoreProject]；绝不一键恢复全部软删记录。
 */
internal fun restoreSelectedProjects(
    db: Db,
    projectIds: Collection<Long>,
    restoreCoDeletedTasks: Boolean,
    nowMillis: Long,
): Int {
    if (projectIds.isEmpty()) return 0
    var restored = 0
    db.yiqi.transaction {
        for (id in projectIds.distinct()) {
            val project = db.yiqi.projectsQueries.selectProjectById(id).executeAsOneOrNull() ?: continue
            if (project.deleted == 0L) continue
            ProjectActions.restoreProject(db, id, restoreCoDeletedTasks, nowMillis)
            restored++
        }
    }
    return restored
}

/**
 * 仅在用户明确选择任务与目标存活项目时恢复归属关系。
 * 不修改 UUID / due / end / priority / 子任务 / created / 提醒；目标项目不存在或已删除时返回 0 且不写入。
 */
internal fun relinkSelectedTasksToProject(
    db: Db,
    taskIds: Collection<Long>,
    targetProjectId: Long,
    nowMillis: Long,
): Int {
    if (taskIds.isEmpty()) return 0
    var relinked = 0
    db.yiqi.transaction {
        val target = db.yiqi.projectsQueries.selectProjectById(targetProjectId).executeAsOneOrNull()
        if (target == null || target.deleted != 0L) return@transaction
        for (id in taskIds.distinct()) {
            val task = db.yiqi.tasksQueries.selectTaskById(id).executeAsOneOrNull() ?: continue
            if (task.deleted != 0L) continue
            if (task.project_id == targetProjectId) continue
            ProjectActions.assignTaskToProject(db, id, targetProjectId, nowMillis)
            relinked++
        }
    }
    return relinked
}

internal fun clampWindowSizeToWorkArea(w: Int, h: Int, workW: Int, workH: Int): Pair<Int, Int> {
    val maxW = workW.coerceAtLeast(840).coerceAtMost(3840)
    val maxH = workH.coerceAtLeast(580).coerceAtMost(2160)
    return w.coerceIn(840, maxW) to h.coerceIn(580, maxH)
}

internal fun formatMissedSummaryText(titles: List<String>, showTitle: Boolean): String {
    if (!showTitle) return "休眠期间错过 ${titles.size} 条提醒"
    val preview = titles.take(3).joinToString("、")
    val suffix = if (titles.size > 3) " 等 ${titles.size} 条" else ""
    return "休眠期间错过提醒：$preview$suffix"
}
