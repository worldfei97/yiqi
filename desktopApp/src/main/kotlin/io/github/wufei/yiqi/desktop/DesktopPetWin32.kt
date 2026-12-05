package io.github.wufei.yiqi.desktop

import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Toolkit
import kotlin.math.abs

data class ScreenWorkArea(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

/**
 * Windows 桌宠窗口辅助工具：
 * - 通过 shell32 SHQueryUserNotificationState 检测全屏游戏 / 全屏视频 / 演示模式；
 * - 计算去除任务栏的多屏可用工作区；
 * - 拖拽松手时自动边界钳制与任务栏底边磁吸。
 */
object DesktopPetWin32 {

    private const val QUNS_BUSY = 2
    private const val QUNS_RUNNING_D3D_FULLSCREEN = 3
    private const val QUNS_PRESENTATION_MODE = 4
    private const val WS_CAPTION_AND_THICKFRAME = 0x00C40000

    private val SHELL_WINDOW_CLASSES = setOf(
        "Progman",
        "WorkerW",
        "Shell_TrayWnd",
        "Shell_SecondaryTrayWnd",
        "Windows.UI.Core.CoreWindow",
    )

    private interface Shell32Ext : StdCallLibrary {
        fun SHQueryUserNotificationState(pquns: IntByReference): Int

        companion object {
            val INSTANCE: Shell32Ext? by lazy {
                runCatching { Native.load("shell32", Shell32Ext::class.java) }.getOrNull()
            }
        }
    }

    fun isRectCoveringMonitor(
        winLeft: Int,
        winTop: Int,
        winRight: Int,
        winBottom: Int,
        monLeft: Int,
        monTop: Int,
        monRight: Int,
        monBottom: Int,
    ): Boolean = winLeft <= monLeft + 2 &&
        winTop <= monTop + 2 &&
        winRight >= monRight - 2 &&
        winBottom >= monBottom - 2

    fun isFullscreenAppActive(): Boolean = runCatching {
        val api = Shell32Ext.INSTANCE ?: return false
        val state = IntByReference(0)
        val hr = api.SHQueryUserNotificationState(state)
        if (hr != 0) return false
        when (state.value) {
            QUNS_RUNNING_D3D_FULLSCREEN, QUNS_PRESENTATION_MODE -> true
            QUNS_BUSY -> isForegroundWindowFullscreen()
            else -> false
        }
    }.getOrDefault(false)

    private fun isForegroundWindowFullscreen(): Boolean {
        val u = User32.INSTANCE
        val fg = u.GetForegroundWindow() ?: return false
        val pidRef = IntByReference(0)
        u.GetWindowThreadProcessId(fg, pidRef)
        if (pidRef.value.toLong() == ProcessHandle.current().pid()) return false

        val classBuf = CharArray(256)
        val classLen = u.GetClassName(fg, classBuf, classBuf.size)
        if (classLen > 0) {
            val cls = String(classBuf, 0, classLen)
            if (cls in SHELL_WINDOW_CLASSES) return false
        }

        val style = u.GetWindowLong(fg, WinUser.GWL_STYLE)
        if ((style and WS_CAPTION_AND_THICKFRAME) == WS_CAPTION_AND_THICKFRAME) return false

        val winRect = WinDef.RECT()
        if (!u.GetWindowRect(fg, winRect)) return false
        val hMon = u.MonitorFromWindow(fg, WinUser.MONITOR_DEFAULTTONEAREST) ?: return false
        val monInfo = WinUser.MONITORINFO().apply { cbSize = size() }
        if (!u.GetMonitorInfo(hMon, monInfo).booleanValue()) return false
        val mon = monInfo.rcMonitor
        return isRectCoveringMonitor(
            winRect.left,
            winRect.top,
            winRect.right,
            winRect.bottom,
            mon.left,
            mon.top,
            mon.right,
            mon.bottom,
        )
    }

    private fun workAreaFromConfig(gc: GraphicsConfiguration): ScreenWorkArea {
        val b = gc.bounds
        val insets = runCatching { Toolkit.getDefaultToolkit().getScreenInsets(gc) }.getOrNull()
        val left = insets?.left ?: 0
        val top = insets?.top ?: 0
        val right = insets?.right ?: 0
        val bottom = insets?.bottom ?: 0
        val w = (b.width - left - right).coerceAtLeast(320)
        val h = (b.height - top - bottom).coerceAtLeast(240)
        return ScreenWorkArea(b.x + left, b.y + top, w, h)
    }

    fun primaryWorkArea(): ScreenWorkArea = runCatching {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val maxBounds = ge.maximumWindowBounds
        if (maxBounds.width > 0 && maxBounds.height > 0) {
            ScreenWorkArea(maxBounds.x, maxBounds.y, maxBounds.width, maxBounds.height)
        } else {
            workAreaFromConfig(ge.defaultScreenDevice.defaultConfiguration)
        }
    }.getOrDefault(ScreenWorkArea(0, 0, 1920, 1032))

    fun workAreaForPoint(x: Int, y: Int): ScreenWorkArea = runCatching {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val matched = ge.screenDevices.firstOrNull { dev ->
            dev.defaultConfiguration.bounds.contains(x, y)
        }
        if (matched != null) workAreaFromConfig(matched.defaultConfiguration)
        else primaryWorkArea()
    }.getOrElse { primaryWorkArea() }

    fun snapPetPosition(
        x: Int,
        y: Int,
        winW: Int,
        winH: Int,
        area: ScreenWorkArea,
        snapThresholdPx: Int = 80,
    ): Pair<Int, Int> {
        val minX = area.x
        val maxX = (area.x + area.width - winW).coerceAtLeast(minX)
        val clampedX = x.coerceIn(minX, maxX)

        val minY = area.y
        val bottomY = (area.y + area.height - winH).coerceAtLeast(minY)
        val targetY = if (abs(y - bottomY) <= snapThresholdPx) {
            bottomY
        } else {
            y.coerceIn(minY, bottomY)
        }
        return clampedX to targetY
    }

    fun defaultBottomRightPosition(
        winW: Int,
        winH: Int,
        area: ScreenWorkArea = primaryWorkArea(),
    ): Pair<Int, Int> {
        val minX = area.x
        val maxX = (area.x + area.width - winW).coerceAtLeast(minX)
        val x = (area.x + area.width - winW - 24).coerceIn(minX, maxX)
        val y = (area.y + area.height - winH).coerceAtLeast(area.y)
        return x to y
    }

    fun cursorScreenPoint(): Pair<Int, Int>? = runCatching {
        MouseInfo.getPointerInfo()?.location?.let { it.x to it.y }
    }.getOrNull()
}
