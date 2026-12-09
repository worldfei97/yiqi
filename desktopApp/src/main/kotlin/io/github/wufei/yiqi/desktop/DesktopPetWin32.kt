package io.github.wufei.yiqi.desktop

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.ByteByReference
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

    /** 扩展窗口样式：GWL_EXSTYLE 与点击穿透位。 */
    private const val GWL_EXSTYLE = -20
    private const val WS_EX_TRANSPARENT = 0x00000020
    private const val WS_EX_TOOLWINDOW = 0x00000080
    private const val WS_EX_LAYERED = 0x00080000
    private const val WS_EX_NOACTIVATE = 0x08000000
    private const val LWA_ALPHA = 0x00000002

    private const val DWMWA_EXTENDED_FRAME_BOUNDS = 9
    private const val DWMWA_CLOAKED = 14

    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010
    private const val SWP_FRAMECHANGED = 0x0020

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

    /**
     * 取 AWT 窗口的原生句柄；窗口尚未 displayable 时返回 0。
     *
     * 坐标要留意：AWT / Compose Desktop 的窗口坐标、鼠标坐标都是「用户空间」（dp），
     * 而 GetWindowRect / GetCursorPos 这类 Win32 API 返回「设备像素」。125% / 150%
     * 缩放下两者差一个系统缩放系数，后续做窗口吸附时必须换算，否则整体偏移。
     */
    fun windowHandle(window: java.awt.Window): Long = runCatching {
        Native.getWindowPointer(window)?.let { Pointer.nativeValue(it) } ?: 0L
    }.getOrDefault(0L)

    /** 系统缩放系数（125% → 1.25），用于 Win32 设备像素与 AWT 用户空间互转。 */
    fun systemScale(): Float = runCatching {
        GraphicsEnvironment.getLocalGraphicsEnvironment()
            .defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX.toFloat()
    }.getOrDefault(1f)

    /**
     * 切换整窗点击穿透：开启后鼠标消息直接落到下层窗口/桌面，
     * 透明像素就不会再「吃掉」图标点击。
     */
    fun setClickThrough(hwnd: Long, through: Boolean) {
        if (hwnd == 0L) return
        runCatching {
            val u = User32.INSTANCE
            val handle = WinDef.HWND(Pointer(hwnd))
            val current = u.GetWindowLong(handle, GWL_EXSTYLE)
            val next = if (through) current or WS_EX_TRANSPARENT else current and WS_EX_TRANSPARENT.inv()
            if (next == current) return
            u.SetWindowLong(handle, GWL_EXSTYLE, next)
            // FRAMECHANGED 让新样式立即作用于命中测试
            u.SetWindowPos(
                handle,
                null,
                0,
                0,
                0,
                0,
                SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED,
            )
        }
    }

    // --- 顶层窗口枚举与 z 序（坐窗口用） ---

    private fun hwndOf(value: Long): WinDef.HWND = WinDef.HWND(Pointer(value))

    private interface DwmApiLib : StdCallLibrary {
        fun DwmGetWindowAttribute(hwnd: WinDef.HWND, dwAttribute: Int, value: Pointer, size: Int): Int

        companion object {
            val INSTANCE: DwmApiLib? by lazy {
                runCatching { Native.load("dwmapi", DwmApiLib::class.java) }.getOrNull()
            }
        }
    }

    /** JNA 的 User32 里没有 IsIconic，单独补一个。 */
    private interface User32Ext : StdCallLibrary {
        fun IsIconic(hwnd: WinDef.HWND): Boolean

        companion object {
            val INSTANCE: User32Ext? by lazy {
                runCatching { Native.load("user32", User32Ext::class.java) }.getOrNull()
            }
        }
    }

    private fun isIconic(hwnd: WinDef.HWND): Boolean =
        User32Ext.INSTANCE?.IsIconic(hwnd) ?: false

    /**
     * 枚举当前显示器上可落座的顶层窗口，按 z 序由前到后返回。
     *
     * 设备像素 → 用户空间的换算以「桌宠所在显示器」为基准：
     * `user = gc.bounds.origin + (device - monitor.physicalOrigin) / scale`，
     * 这样混合 DPI 的多屏也不会整体偏移（跨屏窗口会被过滤掉）。
     */
    fun listSeatWindows(petWindow: java.awt.Window, petHwnd: Long, excludePid: Long): List<SeatCandidate> {
        if (petHwnd == 0L) return emptyList()
        return runCatching {
            val gc = petWindow.graphicsConfiguration ?: return emptyList()
            val scale = gc.defaultTransform.scaleX.toFloat().coerceAtLeast(0.5f)
            val user = gc.bounds
            val u = User32.INSTANCE
            val petMon = u.MonitorFromWindow(hwndOf(petHwnd), WinUser.MONITOR_DEFAULTTONEAREST)
                ?: return emptyList()
            val mi = WinUser.MONITORINFO().apply { cbSize = size() }
            if (!u.GetMonitorInfo(petMon, mi).booleanValue()) return emptyList()
            val mon = mi.rcMonitor

            val rectMem = Memory(16)
            val result = ArrayList<SeatCandidate>(64)

            u.EnumWindows({ hwnd, _ ->
                if (!isSeatableWindow(hwnd, excludePid)) return@EnumWindows true
                val dev = dwmRect(hwnd, rectMem) ?: run {
                    val r = WinDef.RECT()
                    if (!u.GetWindowRect(hwnd, r)) return@EnumWindows true
                    r
                }
                val cx = (dev.left + dev.right) / 2
                val cy = (dev.top + dev.bottom) / 2
                if (cx < mon.left || cx >= mon.right || cy < mon.top || cy >= mon.bottom) {
                    return@EnumWindows true
                }

                val left = user.x + ((dev.left - mon.left) / scale).toInt()
                val top = user.y + ((dev.top - mon.top) / scale).toInt()
                val right = user.x + ((dev.right - mon.left) / scale).toInt()
                val bottom = user.y + ((dev.bottom - mon.top) / scale).toInt()
                if (right - left < 160 || bottom - top < 100) return@EnumWindows true

                result += SeatCandidate(Pointer.nativeValue(hwnd.pointer), left, top, right, bottom)
                true
            }, null)
            result
        }.getOrDefault(emptyList())
    }

    /** 取目标窗口当前的位置（用户空间）；跨屏或句柄失效返回 null。 */
    fun windowSeatRect(
        petWindow: java.awt.Window,
        petHwnd: Long,
        targetHwnd: Long,
    ): SeatCandidate? {
        if (petHwnd == 0L || targetHwnd == 0L) return null
        return runCatching {
            val gc = petWindow.graphicsConfiguration ?: return null
            val scale = gc.defaultTransform.scaleX.toFloat().coerceAtLeast(0.5f)
            val user = gc.bounds
            val u = User32.INSTANCE
            val petMon = u.MonitorFromWindow(hwndOf(petHwnd), WinUser.MONITOR_DEFAULTTONEAREST) ?: return null
            val mi = WinUser.MONITORINFO().apply { cbSize = size() }
            if (!u.GetMonitorInfo(petMon, mi).booleanValue()) return null
            val mon = mi.rcMonitor

            val dev = dwmRect(hwndOf(targetHwnd), Memory(16)) ?: run {
                val r = WinDef.RECT()
                if (!u.GetWindowRect(hwndOf(targetHwnd), r)) return null
                r
            }
            SeatCandidate(
                hwnd = targetHwnd,
                left = user.x + ((dev.left - mon.left) / scale).toInt(),
                top = user.y + ((dev.top - mon.top) / scale).toInt(),
                right = user.x + ((dev.right - mon.left) / scale).toInt(),
                bottom = user.y + ((dev.bottom - mon.top) / scale).toInt(),
            )
        }.getOrNull()
    }

    fun isWindowAlive(hwnd: Long): Boolean = hwnd != 0L && runCatching {
        User32.INSTANCE.IsWindow(hwndOf(hwnd))
    }.getOrDefault(false)

    fun isMinimized(hwnd: Long): Boolean = runCatching {
        isIconic(hwndOf(hwnd))
    }.getOrDefault(false)

    fun sameMonitor(a: Long, b: Long): Boolean {
        if (a == 0L || b == 0L) return false
        return runCatching {
            val u = User32.INSTANCE
            val ma = u.MonitorFromWindow(hwndOf(a), WinUser.MONITOR_DEFAULTTONEAREST) ?: return false
            val mb = u.MonitorFromWindow(hwndOf(b), WinUser.MONITOR_DEFAULTTONEAREST) ?: return false
            Pointer.nativeValue(ma.pointer) == Pointer.nativeValue(mb.pointer)
        }.getOrDefault(false)
    }

    /** 紧贴在 [hwnd] 上方的那个窗口；用于判断 z 序是否被打破。 */
    fun windowAbove(hwnd: Long): Long = runCatching {
        if (hwnd == 0L) return 0L
        User32.INSTANCE
            .GetWindow(hwndOf(hwnd), WinDef.DWORD(WinUser.GW_HWNDPREV.toLong()))
            ?.let { Pointer.nativeValue(it.pointer) } ?: 0L
    }.getOrDefault(0L)

    /** 把 [belowHwnd] 插到 [targetHwnd] 的正下方，实现「被窗口遮挡」。 */
    fun placeDirectlyBelow(belowHwnd: Long, targetHwnd: Long): Boolean {
        if (belowHwnd == 0L || targetHwnd == 0L) return false
        return runCatching {
            User32.INSTANCE.SetWindowPos(
                hwndOf(belowHwnd),
                hwndOf(targetHwnd),
                0,
                0,
                0,
                0,
                SWP_NOMOVE or SWP_NOSIZE or SWP_NOACTIVATE or WinUser.SWP_NOOWNERZORDER,
            )
        }.getOrDefault(false)
    }

    private fun isSeatableWindow(hwnd: WinDef.HWND, excludePid: Long): Boolean = runCatching {
        val u = User32.INSTANCE
        if (!u.IsWindowVisible(hwnd)) return false
        if (isIconic(hwnd)) return false

        val pid = IntByReference()
        u.GetWindowThreadProcessId(hwnd, pid)
        if (pid.value.toLong() == excludePid) return false

        val classBuf = CharArray(256)
        val classLen = u.GetClassName(hwnd, classBuf, classBuf.size)
        val className = if (classLen > 0) String(classBuf, 0, classLen) else ""
        if (className in SHELL_WINDOW_CLASSES) return false

        val ex = u.GetWindowLong(hwnd, GWL_EXSTYLE)
        if (ex and WS_EX_TOOLWINDOW != 0) return false
        if (ex and WS_EX_TRANSPARENT != 0) return false
        if (ex and WS_EX_NOACTIVATE != 0) return false

        // 半透明浮层（提示框、水印）不坐
        if (ex and WS_EX_LAYERED != 0) {
            val key = IntByReference()
            val alpha = ByteByReference()
            val flags = IntByReference()
            u.GetLayeredWindowAttributes(hwnd, key, alpha, flags)
            if ((flags.value and LWA_ALPHA) != 0 && (alpha.value.toInt() and 0xFF) < 230) return false
        }

        // UWP 幽灵窗口：可见但被 DWM cloak
        if ((dwmInt(hwnd, DWMWA_CLOAKED) ?: 0) != 0) return false

        true
    }.getOrDefault(false)

    private fun dwmRect(hwnd: WinDef.HWND, mem: Memory): WinDef.RECT? {
        val api = DwmApiLib.INSTANCE ?: return null
        if (api.DwmGetWindowAttribute(hwnd, DWMWA_EXTENDED_FRAME_BOUNDS, mem, 16) != 0) return null
        return WinDef.RECT().apply {
            left = mem.getInt(0)
            top = mem.getInt(4)
            right = mem.getInt(8)
            bottom = mem.getInt(12)
        }
    }

    private fun dwmInt(hwnd: WinDef.HWND, attribute: Int): Int? {
        val api = DwmApiLib.INSTANCE ?: return null
        val mem = Memory(4)
        return if (api.DwmGetWindowAttribute(hwnd, attribute, mem, 4) == 0) mem.getInt(0) else null
    }
}
