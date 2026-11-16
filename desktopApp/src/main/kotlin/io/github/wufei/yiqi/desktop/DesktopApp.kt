package io.github.wufei.yiqi.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.WinUser
import dorkbox.notify.Notify
import dorkbox.systemTray.MenuItem
import dorkbox.systemTray.SystemTray
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.YiqiDatabase
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.awt.Desktop
import java.awt.image.BufferedImage
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.time.LocalDate
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

/**
 * 桌面端应用单例：库（%APPDATA%/yiqi/tasks.db）、托盘常驻、
 * ScheduledExecutor 提醒巡检（roadmap 阶段 D 的 v1 提醒方案）、偏好 Properties。
 */
object DesktopApp {
    lateinit var db: Db
    val dataDir = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "yiqi").apply { mkdirs() }
    val mediaDir = File(dataDir, "media").apply { mkdirs() }

    /** 数据变更版本号：界面读它重组，任何线程 bump。 */
    val dataVersion = mutableStateOf(0L)

    private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "yiqi-reminders") }
    private val fired = ConcurrentHashMap<Long, Long>()
    private val prefs = Properties()
    private var lockChannel: FileChannel? = null
    private var lock: FileLock? = null
    @Volatile private var lastExpandDay: LocalDate = LocalDate.now()
    var showWindow: () -> Unit = {}

    /** 全局快捷键触发时 bump：界面切到收集箱并聚焦快速添加（对应旧版「记一笔」）。 */
    val quickAddSignal = mutableStateOf(0L)
    var onHotkey: () -> Unit = {}

    /**
     * 单实例互斥：抢占锁文件并监听本地唤醒端口。
     * 若已有实例在运行，向其发送 SHOW 指令并返回 false。
     */
    fun acquireSingleInstance(): Boolean {
        val lockFile = File(dataDir, "yiqi.lock").toPath()
        val portFile = File(dataDir, "instance.port")
        val ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val acquired = runCatching { ch.tryLock() }.getOrNull()
        if (acquired == null) {
            runCatching { ch.close() }
            val port = runCatching { portFile.readText().trim().toInt() }.getOrNull()
            if (port != null) {
                runCatching {
                    Socket(InetAddress.getLoopbackAddress(), port).use { s ->
                        s.soTimeout = 1000
                        s.getOutputStream().write("SHOW\n".toByteArray(Charsets.UTF_8))
                        s.getOutputStream().flush()
                    }
                }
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
                            val cmd = client.getInputStream().bufferedReader().readLine()
                            if (cmd == "SHOW") SwingUtilities.invokeLater { showWindow() }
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
        if (isNew) YiqiDatabase.Schema.create(driver).value
        db = Db(driver)
        ensureUnfiledList()
        prefsFile().takeIf { it.exists() }?.inputStream()?.use { prefs.load(it) }
        Pal.themeMode = prefThemeMode()
        Pal.accentIndex = prefAccent()
        lastExpandDay = LocalDate.now()
        Recurrence.expand(db, System.currentTimeMillis())
        startTray()
        startHotkey()
        scheduler.scheduleAtFixedRate({ runCatching { checkReminders() } }, 10, 15, TimeUnit.SECONDS)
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

    fun prefShowTitle(): Boolean = prefs.getProperty("show_title", "false").toBoolean()
    fun prefThemeMode(): Int = prefs.getProperty("theme_mode", "0").toIntOrNull() ?: 0
    fun prefAccent(): Int = prefs.getProperty("accent", "0").toIntOrNull() ?: 0

    fun setPref(key: String, value: String) {
        prefs.setProperty(key, value)
        prefsFile().outputStream().use { prefs.store(it, null) }
    }

    fun isSystemDark(): Boolean = runCatching {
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

    fun importMediaFile(source: File): Pair<String, String> {
        val ext = source.extension.lowercase()
        val name = UUID.randomUUID().toString() + if (ext.isNotEmpty()) ".$ext" else ""
        val dest = mediaDir.resolve(name)
        source.copyTo(dest, overwrite = true)
        val mime = runCatching { Files.probeContentType(dest.toPath()) }.getOrNull() ?: when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "mkv", "mov" -> "video/$ext"
            "m4a", "mp3", "wav", "ogg" -> "audio/$ext"
            else -> "application/octet-stream"
        }
        return name to mime
    }

    private fun prefsFile() = File(dataDir, "settings.properties")

    /** 提醒巡检：到点的提醒弹桌面通知；只报刚过的（5 分钟内），旧账不轰炸。 */
    private fun checkReminders() {
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        if (today != lastExpandDay) {
            lastExpandDay = today
            Recurrence.expand(db, now)
            SwingUtilities.invokeLater { bump() }
        }
        val rows = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
        val activeIds = rows.mapTo(HashSet(rows.size)) { it._id }
        fired.keys.retainAll(activeIds)
        for (r in rows) {
            val t = db.yiqi.tasksQueries.selectTaskById(r.task).executeAsOneOrNull() ?: continue
            val trigger = io.github.wufei.yiqi.core.ReminderScanner.triggerOf(t, r) ?: continue
            if (fired[r._id] == trigger) continue
            if (trigger <= now) {
                fired[r._id] = trigger
                if (trigger > now - 5 * 60000L) {
                    Notify.create()
                        .title("意栖")
                        .text(if (prefShowTitle()) t.title else "你有一条提醒")
                        .hideAfter(60000)
                        .show()
                }
            }
        }
    }

    private fun startTray() {
        val iconFile = File(dataDir, "tray.png")
        val resBytes = runCatching {
            DesktopApp::class.java.classLoader.getResourceAsStream("icon/tray-32.png")?.use { it.readBytes() }
        }.getOrNull()
        if (resBytes != null) {
            // 每次启动覆盖写：托盘图跟随应用版本更新，不残留旧图
            iconFile.writeBytes(resBytes)
        } else {
            // 兜底：资源缺失（不应发生）时仍画一枚占位圆点
            val img = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB)
            val g = img.createGraphics()
            g.setColor(java.awt.Color(0x47, 0x78, 0xE8))
            g.fillOval(4, 4, 24, 24)
            g.setColor(java.awt.Color.WHITE)
            g.fillOval(13, 13, 6, 6)
            g.dispose()
            ImageIO.write(img, "png", iconFile)
        }
        val tray = SystemTray.get()
        tray.setImage(iconFile.absolutePath)
        tray.setTooltip("意栖 · 想法有落脚处")
        tray.menu.add(MenuItem("显示主窗口") { SwingUtilities.invokeLater { showWindow() } })
        tray.menu.add(MenuItem("退出") {
            tray.shutdown()
            exitProcess(0)
        })
    }

    /**
     * 全局快捷键 Ctrl+Alt+Y：RegisterHotKey 绑定到本线程，GetMessage 泵收 WM_HOTKEY。
     * 注册与取消息必须同线程；触发后回 EDT 唤起窗口 + 聚焦快速添加。
     */
    private fun startHotkey() {
        val t = Thread {
            val u = User32.INSTANCE
            if (!u.RegisterHotKey(null, HOTKEY_ID, WinUser.MOD_CONTROL or WinUser.MOD_ALT, VK_Y)) {
                System.err.println("yiqi: RegisterHotKey 失败（Ctrl+Alt+Y 可能被占用）")
                return@Thread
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
        t.start()
    }

    /** 安装版启动器 exe 路径；从 Gradle/IDE 跑（java.exe）时返回 null，开机自启不适用。 */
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
