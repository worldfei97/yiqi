package io.github.wufei.yiqi.desktop

import androidx.compose.runtime.mutableStateOf
import dorkbox.notify.Notify
import dorkbox.systemTray.MenuItem
import dorkbox.systemTray.SystemTray
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.YiqiDatabase
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.awt.image.BufferedImage
import java.io.File
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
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
    private val fired = HashSet<Long>()
    private val prefs = Properties()
    var showWindow: () -> Unit = {}

    fun init() {
        val dbFile = File(dataDir, "tasks.db")
        val isNew = !dbFile.exists()
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + dbFile.absolutePath)
        if (isNew) YiqiDatabase.Schema.create(driver).value
        db = Db(driver)
        prefsFile().takeIf { it.exists() }?.inputStream()?.use { prefs.load(it) }
        Recurrence.expand(db, System.currentTimeMillis())
        startTray()
        scheduler.scheduleAtFixedRate({ runCatching { checkReminders() } }, 10, 15, TimeUnit.SECONDS)
    }

    fun bump() {
        dataVersion.value = dataVersion.value + 1
        fired.clear()
    }

    fun prefShowTitle(): Boolean = prefs.getProperty("show_title", "false").toBoolean()
    fun setPref(key: String, value: String) {
        prefs.setProperty(key, value)
        prefsFile().outputStream().use { prefs.store(it, null) }
    }

    private fun prefsFile() = File(dataDir, "settings.properties")

    /** 提醒巡检：到点的提醒弹桌面通知；只报刚过的（5 分钟内），旧账不轰炸。 */
    private fun checkReminders() {
        val now = System.currentTimeMillis()
        val rows = db.yiqi.remindersQueries.selectAllReminders().executeAsList()
        println("SWEEP rows=${rows.joinToString { "(${it._id},task${it.task},${it.minutes})" }} fired=$fired")
        for (r in rows) {
            if (r._id in fired) continue
            val t = db.yiqi.tasksQueries.selectTaskById(r.task).executeAsOneOrNull() ?: continue
            val trigger = io.github.wufei.yiqi.core.ReminderScanner.triggerOf(t, r) ?: continue
            println("SWEEP r=${r._id} task=${t.title} trigger=$trigger now=$now dueIn=${trigger - now}")
            if (trigger <= now) {
                fired.add(r._id)
                if (trigger > now - 5 * 60000L) {
                    println("SWEEP firing r=${r._id}")
                    Notify.create()
                        .title("意栖")
                        .text(if (prefShowTitle()) t.title else "你有一条提醒")
                        .hideAfter(60000)
                        .show()
                    println("SWEEP fired r=${r._id}")
                }
            }
        }
    }

    private fun startTray() {
        val iconFile = File(dataDir, "tray.png")
        if (!iconFile.exists()) {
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
}
