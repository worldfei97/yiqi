@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Ideas
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Frame
import java.awt.Window as AwtWindow
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.system.exitProcess
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

val desktopZone = TimeZone.currentSystemDefault()

fun loadWindowIcon(): ImageBitmap? = runCatching {
    DesktopApp::class.java.classLoader.getResourceAsStream("icon/icon-64.png")
        ?.use { it.readBytes() }
        ?.decodeToImageBitmap()
}.getOrNull()

/** 按 design/icon.svg / GenIcon.java 同一几何生成多尺寸窗口图标，确保标题栏 16px 等小尺寸锐利清晰。 */
fun renderBrandWindowIcons(sizes: List<Int> = listOf(16, 20, 24, 32, 48, 64)): List<java.awt.Image> =
    sizes.map { size ->
        java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB).also { img ->
            val g = img.createGraphics()
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(java.awt.RenderingHints.KEY_STROKE_CONTROL, java.awt.RenderingHints.VALUE_STROKE_PURE)
            g.scale(size / 1024.0, size / 1024.0)
            g.paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0x4F83F2), 0f, 1024f, java.awt.Color(0x3E68DE))
            g.fill(java.awt.geom.RoundRectangle2D.Double(0.0, 0.0, 1024.0, 1024.0, 464.0, 464.0))
            val check = java.awt.geom.Path2D.Double().apply {
                moveTo(240.0, 578.0)
                lineTo(400.0, 720.0)
                curveTo(490.0, 650.0, 600.0, 520.0, 758.0, 504.0)
            }
            g.color = java.awt.Color.WHITE
            g.stroke = java.awt.BasicStroke(90f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
            g.draw(check)
            g.color = java.awt.Color(0xF2C94C)
            g.fill(java.awt.geom.Ellipse2D.Double(690.0 - 62.0, 414.0 - 62.0, 124.0, 124.0))
            g.dispose()
        }
    }

fun local(millis: Long) = Instant.fromEpochMilliseconds(millis).toLocalDateTime(desktopZone)

fun timeOf(millis: Long): String {
    val t = local(millis)
    return "%02d:%02d".format(t.hour, t.minute)
}

fun dateHead(millis: Long): String {
    val d = local(millis)
    val week = when (d.dayOfWeek.ordinal) {
        0 -> "星期一"; 1 -> "星期二"; 2 -> "星期三"; 3 -> "星期四"; 4 -> "星期五"; 5 -> "星期六"; else -> "星期日"
    }
    return "${d.month.number}月${d.day}日 $week"
}

/**
 * Phase 3.1 / 3.2 窗口自适应外壳布局（四档断点）：
 * - < 1200dp 自动紧凑侧栏 64dp；1200-1439dp 默认 200dp；>= 1440dp 默认 220dp；
 * - 详情栏默认 360dp（<1440）/ 420dp（>=1440），可被用户自定义宽度覆盖并钳制在 320..540dp；
 * - < 960dp 一律覆盖式抽屉；>= 960dp 仅有在中栏仍保留 >= 520dp 时才停靠并排，否则回退为覆盖式；
 * - 任何合法窗口宽度（>= 840dp）与合法自定义宽度下中栏始终 >= DesignTokens.MAIN_CONTENT_MIN_DOCKED_DP。
 */
data class AdaptiveShellLayout(
    val sidebarCompact: Boolean,
    val sidebarWidthDp: Int,
    val drawerOverlay: Boolean,
    val drawerWidthDp: Int,
    val contentWidthDp: Int,
)

fun computeAdaptiveShellLayout(
    windowWidthDp: Float,
    userCollapsedSidebar: Boolean,
    drawerOpen: Boolean,
    sidebarWidthOverrideDp: Float? = null,
    drawerWidthOverrideDp: Float? = null,
    compactSidebarExpanded: Boolean = false,
    focusMode: Boolean = false,
): AdaptiveShellLayout {
    if (focusMode) {
        return AdaptiveShellLayout(
            sidebarCompact = false,
            sidebarWidthDp = 0,
            drawerOverlay = false,
            drawerWidthDp = 0,
            contentWidthDp = windowWidthDp.toInt().coerceAtLeast(0),
        )
    }
    val sidebarCompact = windowWidthDp < 1200f
    // 紧凑档下用户可点击箭头 / Ctrl+\ 临时展开侧栏，不改写 sidebar_collapsed 偏好
    val collapsed = if (sidebarCompact) !compactSidebarExpanded else userCollapsedSidebar
    val sidebarWidthDp = when {
        collapsed -> DesignTokens.SIDEBAR_COMPACT_DP.toInt()
        sidebarWidthOverrideDp != null && sidebarWidthOverrideDp.isFinite() ->
            sidebarWidthOverrideDp.coerceIn(DesignTokens.SIDEBAR_MIN_DP, DesignTokens.SIDEBAR_MAX_DP).toInt()
        windowWidthDp >= 1440f -> DesignTokens.SIDEBAR_DEFAULT_WIDE_DP.toInt()
        else -> DesignTokens.SIDEBAR_DEFAULT_MEDIUM_DP.toInt()
    }
    val baseContentWidth = (windowWidthDp - sidebarWidthDp).toInt().coerceAtLeast(0)
    if (!drawerOpen) {
        return AdaptiveShellLayout(
            sidebarCompact = sidebarCompact,
            sidebarWidthDp = sidebarWidthDp,
            drawerOverlay = false,
            drawerWidthDp = 0,
            contentWidthDp = baseContentWidth,
        )
    }
    val desiredDrawerWidth = if (drawerWidthOverrideDp != null && drawerWidthOverrideDp.isFinite()) {
        drawerWidthOverrideDp.coerceIn(DesignTokens.DRAWER_MIN_DP, DesignTokens.DRAWER_MAX_DP)
    } else if (windowWidthDp >= 1440f) {
        DesignTokens.DRAWER_DEFAULT_WIDE_DP
    } else {
        DesignTokens.DRAWER_DEFAULT_MEDIUM_DP
    }
    val remaining = windowWidthDp - sidebarWidthDp - desiredDrawerWidth
    val canDock = windowWidthDp >= 960f && remaining >= DesignTokens.MAIN_CONTENT_MIN_DOCKED_DP
    if (!canDock) {
        val overlayCap = (windowWidthDp - 48f).coerceAtLeast(300f)
        val overlayWidth = minOf(desiredDrawerWidth, overlayCap).toInt()
        return AdaptiveShellLayout(
            sidebarCompact = sidebarCompact,
            sidebarWidthDp = sidebarWidthDp,
            drawerOverlay = true,
            drawerWidthDp = overlayWidth,
            contentWidthDp = baseContentWidth,
        )
    }
    return AdaptiveShellLayout(
        sidebarCompact = sidebarCompact,
        sidebarWidthDp = sidebarWidthDp,
        drawerOverlay = false,
        drawerWidthDp = desiredDrawerWidth.toInt(),
        contentWidthDp = remaining.toInt(),
    )
}

internal fun bringToFront(w: AwtWindow) {
    val frame = w as? Frame
    val wasIconified = frame != null && (frame.extendedState and Frame.ICONIFIED) != 0
    if (frame != null && wasIconified) {
        frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
    }
    if (!w.isVisible) {
        w.isVisible = true
    }
    // 突破 Windows 前台锁：先用 Win32 ShowWindow/SetForegroundWindow 激活，
    // 再瞬态置顶拉到最前并立即恢复，确保从托盘/快捷方式/热键唤起时必出现在最前层。
    if (w.isDisplayable) {
        runCatching {
            val ptr = Native.getComponentPointer(w)
            if (ptr != null) {
                val hwnd = WinDef.HWND(ptr)
                User32.INSTANCE.ShowWindow(hwnd, if (wasIconified) WinUser.SW_RESTORE else WinUser.SW_SHOW)
                User32.INSTANCE.SetForegroundWindow(hwnd)
            }
        }
    }
    val prevTop = w.isAlwaysOnTop
    runCatching {
        w.isAlwaysOnTop = true
        w.toFront()
        w.requestFocus()
    }
    SwingUtilities.invokeLater {
        runCatching {
            w.isAlwaysOnTop = prevTop
            w.toFront()
            w.requestFocus()
        }
    }
}

private interface DwmApi : Library {
    fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int

    companion object {
        val INSTANCE: DwmApi by lazy { Native.load("dwmapi", DwmApi::class.java) }
    }
}

/** 让 Windows 11 原生标题栏融入暖米色，同时保留系统拖拽、Aero Snap 与多显示器行为。 */
private fun applyWarmTitleBar(window: ComposeWindow, dark: Boolean) {
    runCatching {
        val hwnd = Pointer(window.windowHandle)
        // Win32 COLORREF 字节序为 0x00BBGGRR（低 8 位是 R，高 8 位是 B），红蓝不可写反
        fun set(attribute: Int, color: Color) {
            DwmApi.INSTANCE.DwmSetWindowAttribute(
                hwnd,
                attribute,
                IntByReference(
                    ((color.red * 255).toInt()) or
                        ((color.green * 255).toInt() shl 8) or
                        ((color.blue * 255).toInt() shl 16),
                ),
                4,
            )
        }
        DwmApi.INSTANCE.DwmSetWindowAttribute(hwnd, 20, IntByReference(if (dark) 1 else 0), 4)
        set(35, if (dark) Pal.sidebarDark else Pal.sidebar) // DWMWA_CAPTION_COLOR
        set(36, if (dark) Pal.textPrimaryDark else Pal.textPrimaryLight) // DWMWA_TEXT_COLOR
        set(34, if (dark) Pal.lineDark else Pal.line) // DWMWA_BORDER_COLOR
    }
}

fun main(args: Array<String>) {
    if (!DesktopApp.acquireSingleInstance()) exitProcess(0)
    // 开机自启（Run 注册表带 --tray）时静默常驻托盘，不把主窗弹在桌面上
    val startInTray = args.any { it.equals("--tray", ignoreCase = true) || it.equals("--minimized", ignoreCase = true) }
    application {
        remember { DesktopApp.init() }
        val windowIcons = remember { renderBrandWindowIcons() }
        val startupError = DesktopApp.startupError.value
        if (startupError != null) {
            Window(
                onCloseRequest = ::exitApplication,
                title = "意栖 · 启动失败",
                icon = null,
                state = rememberWindowState(size = DpSize(620.dp, 360.dp)),
            ) {
                LaunchedEffect(Unit) { window.iconImages = windowIcons }
                MaterialTheme(colorScheme = Pal.colorScheme(false)) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.fillMaxSize().padding(28.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text("升级前备份失败，已停止迁移", style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                startupError,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "原数据库未被修改。请检查磁盘空间、备份目录权限或同名文件，然后重试。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(18.dp))
                            TextButton(onClick = { DesktopApp.retryStartup() }) { Text("重试") }
                        }
                    }
                }
            }
            return@application
        }
        var visible by remember { mutableStateOf(!startInTray) }
        var showRequestSeq by remember { mutableStateOf(0L) }
        var showGlobalSearch by remember { mutableStateOf(false) }
        var showShortcutSheet by remember { mutableStateOf(false) }
        var hasActiveModal by remember { mutableStateOf(false) }
        var noteBodyFocused by remember { mutableStateOf(false) }
        var taskDrawerTextFocused by remember { mutableStateOf(false) }
        var domainShortcutHandler by remember { mutableStateOf<(Int) -> Unit>({}) }
        var sidebarToggleHandler by remember { mutableStateOf({}) }
        var noteFocusToggleHandler by remember { mutableStateOf<(() -> Boolean)?>(null) }
        var noteFindReplaceHandler by remember { mutableStateOf<((Boolean, Boolean) -> Boolean)?>(null) }
        var shellEscapeHandler by remember { mutableStateOf<(() -> Boolean)?>(null) }
        var taskShortcutContext by remember { mutableStateOf(TaskShortcutContext()) }
        var taskShortcutExecutor by remember { mutableStateOf<((TaskListShortcut) -> Boolean)?>(null) }
        val searchFocus = remember { FocusRequester() }
        val saved = remember { DesktopApp.prefWindowBounds() }
        val windowState = rememberWindowState(
            placement = if (saved.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = if (saved.x != null && saved.y != null) WindowPosition(saved.x.dp, saved.y.dp) else WindowPosition.Aligned(Alignment.Center),
            size = DpSize(saved.width.dp, saved.height.dp),
        )

        // --tray 静默启动时窗口内容尚未组合，showWindow 可能还没被 Window 内部赋值；
        // 先在应用层注册一个仅翻转状态的兜底，窗口拉起后由 LaunchedEffect(showRequestSeq) 补 bringToFront。
        fun requestShowWindow() {
            Snapshot.withMutableSnapshot {
                windowState.isMinimized = false
                visible = true
                showRequestSeq += 1L
            }
        }
        DesktopApp.showWindow = ::requestShowWindow
        DesktopApp.onHotkey = {
            DesktopApp.openQuickCapture()
        }
        DesktopApp.openTaskFromReminder = { taskId ->
            requestShowWindow()
            DesktopApp.pendingReminderTaskId.value = taskId
        }

        // Phase 4：窗口从最小化恢复时校验跨天并立即刷新今日重点/逾期/侧栏计数
        var wasMinimized by remember { mutableStateOf(windowState.isMinimized) }
        LaunchedEffect(windowState.isMinimized) {
            if (wasMinimized && !windowState.isMinimized) DesktopApp.onWindowRestored()
            wasMinimized = windowState.isMinimized
        }

        // 窗口大小、位置与最大化状态防抖持久化（隐藏进托盘或最小化时不覆盖有效坐标）
        LaunchedEffect(visible, windowState.isMinimized, windowState.size, windowState.position, windowState.placement) {
            if (!visible || windowState.isMinimized) return@LaunchedEffect
            delay(400)
            if (!visible || windowState.isMinimized) return@LaunchedEffect
            val max = windowState.placement == WindowPlacement.Maximized
            val pos = windowState.position
            val x = if (pos is WindowPosition.Absolute) pos.x.value.toInt() else null
            val y = if (pos is WindowPosition.Absolute) pos.y.value.toInt() else null
            DesktopApp.saveWindowBounds(
                x = x,
                y = y,
                width = windowState.size.width.value.toInt(),
                height = windowState.size.height.value.toInt(),
                maximized = max,
            )
        }

        val dark = when (Pal.themeMode) {
            1 -> false
            2 -> true
            else -> DesktopApp.systemDark.value
        }
        val activeSeedColor = (if (dark) Pal.accentPresetsDark else Pal.accentPresets)[Pal.accentIndex.coerceIn(0, Pal.accentPresets.lastIndex)]
        LaunchedEffect(Pal.accentIndex, dark) {
            Pal.applyAccent(Pal.accentIndex, dark)
        }

        Window(
            visible = visible,
            onCloseRequest = { visible = false },
            title = "意栖",
            icon = null,
            state = windowState,
            onPreviewKeyEvent = { ev ->
                if (ev.type != KeyEventType.KeyDown) {
                    false
                } else if (showShortcutSheet) {
                    if (ev.key == Key.Escape ||
                        (ev.isCtrlPressed && !ev.isShiftPressed && !ev.isAltPressed && ev.key == Key.Slash)
                    ) {
                        showShortcutSheet = false
                        true
                    } else false
                } else if (!hasActiveModal && ev.isCtrlPressed && !ev.isShiftPressed && !ev.isAltPressed && ev.key == Key.Slash) {
                    showShortcutSheet = true
                    true
                } else {
                    val existingHandled = if (!hasActiveModal && ev.isCtrlPressed && !ev.isAltPressed) {
                        when (ev.key) {
                            Key.K -> {
                                if (ev.isShiftPressed || noteBodyFocused) false
                                else {
                                    showGlobalSearch = !showGlobalSearch
                                    true
                                }
                            }
                            Key.F -> {
                                if (ev.isShiftPressed) {
                                    noteFocusToggleHandler?.invoke() ?: false
                                } else if (noteFindReplaceHandler?.invoke(false, noteBodyFocused) == true) {
                                    true
                                } else {
                                    runCatching { searchFocus.requestFocus() }
                                    true
                                }
                            }
                            Key.H -> {
                                if (ev.isShiftPressed) false
                                else noteFindReplaceHandler?.invoke(true, noteBodyFocused) ?: false
                            }
                            Key.Backslash -> {
                                if (ev.isShiftPressed) false
                                else {
                                    sidebarToggleHandler()
                                    true
                                }
                            }
                            // Ctrl+1/2/3 在记事正文内是 Markdown 标题快捷键，焦点在正文时让行内处理器消费
                            Key.One -> {
                                if (ev.isShiftPressed || noteBodyFocused) false
                                else {
                                    domainShortcutHandler(1); true
                                }
                            }
                            Key.Two -> {
                                if (ev.isShiftPressed || noteBodyFocused) false
                                else {
                                    domainShortcutHandler(2); true
                                }
                            }
                            Key.Three -> {
                                if (ev.isShiftPressed || noteBodyFocused) false
                                else {
                                    domainShortcutHandler(3); true
                                }
                            }
                            Key.Four -> {
                                if (ev.isShiftPressed || noteBodyFocused) false
                                else {
                                    domainShortcutHandler(4); true
                                }
                            }
                            Key.Five -> {
                                if (ev.isShiftPressed || noteBodyFocused) false
                                else {
                                    domainShortcutHandler(5); true
                                }
                            }
                            Key.Six -> {
                                if (ev.isShiftPressed || noteBodyFocused) false
                                else {
                                    domainShortcutHandler(6); true
                                }
                            }
                            Key.Comma -> {
                                if (ev.isShiftPressed || noteBodyFocused) false
                                else {
                                    domainShortcutHandler(7); true
                                }
                            }
                            else -> false
                        }
                    } else false
                    if (existingHandled) {
                        true
                    } else {
                        val executor = taskShortcutExecutor
                        val ctx = taskShortcutContext
                        val taskHandled = if (executor == null) {
                            false
                        } else {
                            val effectiveTextFocused = ctx.textInputFocused || taskDrawerTextFocused
                            val action = resolveTaskListShortcut(
                                key = ev.key,
                                ctrl = ev.isCtrlPressed,
                                shift = ev.isShiftPressed,
                                alt = ev.isAltPressed,
                                textInputFocused = effectiveTextFocused,
                                imeComposing = ctx.imeComposing || ev.imeComposing(null),
                                hasModalOpen = hasActiveModal,
                                hasAutocompleteOpen = ctx.hasAutocompleteOpen,
                                hasSelectingMode = ctx.hasSelectingMode,
                                hasDrawerOpen = ctx.hasDrawerOpen,
                                focusedTaskId = ctx.focusedTaskId,
                                selectedIds = ctx.selectedIds,
                                canUndo = ctx.canUndo,
                                canRedo = ctx.canRedo,
                            )
                            when {
                                action == TaskListShortcut.NONE -> false
                                // 文本输入框 / 详情抽屉内部由原生输入与编辑器自身处理 Esc（保留草稿保护）
                                action == TaskListShortcut.ESCAPE && effectiveTextFocused && !ctx.hasAutocompleteOpen -> false
                                else -> executor(action)
                            }
                        }
                        if (taskHandled) {
                            true
                        } else if (!hasActiveModal &&
                            ev.key == Key.Escape &&
                            !ev.isCtrlPressed && !ev.isAltPressed && !ev.isShiftPressed
                        ) {
                            shellEscapeHandler?.invoke() ?: false
                        } else {
                            false
                        }
                    }
                }
            },
            onKeyEvent = { ev ->
                if (ev.type == KeyEventType.KeyDown &&
                    !showShortcutSheet &&
                    !hasActiveModal &&
                    !noteBodyFocused &&
                    !taskDrawerTextFocused &&
                    !taskShortcutContext.textInputFocused &&
                    !DesktopTextFocusTracker.isTextInputFocused &&
                    !ev.isCtrlPressed &&
                    isShortcutOverlayTrigger(ev.key, false, ev.isShiftPressed, ev.isAltPressed, ev.utf16CodePoint)
                ) {
                    showShortcutSheet = true
                    true
                } else {
                    false
                }
            },
        ) {
            fun reopenWindow() {
                requestShowWindow()
                bringToFront(window)
            }
            DesktopApp.showWindow = ::reopenWindow
            LaunchedEffect(Unit) { window.iconImages = windowIcons }
            LaunchedEffect(dark, visible) {
                // 840×580：兼容 1080p@150% 缩放笔记本（可用逻辑高仅 ~672）与 Win11 左右半屏贴靠
                window.minimumSize = Dimension(840, 580)
                if (visible) {
                    applyWarmTitleBar(window, dark)
                }
            }
            LaunchedEffect(showRequestSeq) {
                if (showRequestSeq > 0L) {
                    bringToFront(window)
                }
            }
            MaterialTheme(colorScheme = Pal.colorScheme(dark, activeSeedColor)) {
                // 窗口可见性下发给组合树：缩进托盘或最小化到任务栏时暂停小栖等常驻无限动画，降低后台 CPU/耗电
                val systemDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalWindowVisible provides (visible && !windowState.isMinimized),
                    LocalDensity provides androidx.compose.ui.unit.Density(
                        systemDensity.density, systemDensity.fontScale * DesktopApp.textScalePercent.value / 100f,
                    ),
                ) {
                    DissolveOverlayHost {
                        MainRoot(
                            dark = dark,
                            searchFocus = searchFocus,
                            showGlobalSearch = showGlobalSearch,
                            onOpenGlobalSearch = { showGlobalSearch = true },
                            onCloseGlobalSearch = { showGlobalSearch = false },
                            showShortcutSheet = showShortcutSheet,
                            onOpenShortcutSheet = { showShortcutSheet = true },
                            onCloseShortcutSheet = { showShortcutSheet = false },
                            onModalStateChange = { hasActiveModal = it },
                            onNoteBodyFocusChange = { noteBodyFocused = it },
                            onTaskDrawerTextFocusChange = { taskDrawerTextFocused = it },
                            onRegisterDomainShortcut = { domainShortcutHandler = it },
                            onRegisterSidebarToggle = { sidebarToggleHandler = it },
                            onRegisterNoteFocusToggle = { noteFocusToggleHandler = it },
                            onRegisterNoteFindReplace = { noteFindReplaceHandler = it },
                            onRegisterShellEscape = { shellEscapeHandler = it },
                            onTaskShortcutContextChange = { taskShortcutContext = it },
                            onRegisterTaskShortcutExecutor = { taskShortcutExecutor = it },
                        )
                    }
                }
            }
        }

        // 全局热键唤起的独立轻量速记浮条（主窗隐藏在托盘时保持隐藏，不拉起大主窗）
        val captureSeq = DesktopApp.quickCaptureSeq.value
        if (captureSeq > 0L) {
            DesktopQuickCaptureWindow(
                seq = captureSeq,
                dark = dark,
                onOpenMainWindow = {
                    DesktopApp.dismissQuickCapture()
                    DesktopApp.showWindow()
                },
                onClose = { DesktopApp.dismissQuickCapture() },
            )
        }

        // 桌面强提醒独立置顶小窗：主窗口隐藏在托盘时也能直接弹到最前
        DesktopApp.activeAlert.value?.let { alert ->
            Window(
                onCloseRequest = { DesktopApp.dismissActiveAlert() },
                title = "意栖 · 提醒",
                icon = null,
                alwaysOnTop = true,
                resizable = false,
                state = rememberWindowState(
                    width = 420.dp,
                    height = 380.dp,
                    position = WindowPosition.Aligned(Alignment.Center),
                ),
            ) {
                LaunchedEffect(Unit) { window.iconImages = windowIcons }
                LaunchedEffect(alert) { bringToFront(window) }
                MaterialTheme(colorScheme = Pal.colorScheme(dark, activeSeedColor)) {
                    ReminderAlertContent(alert)
                }
            }
        }

        // 右下角柔彩 Toast 浮窗（关闭强提醒时显示，自绘跟随主题，替代丑陋的 dorkbox Notify）
        DesktopApp.activeToast.value?.let { toast ->
            key(toast) {
                DesktopToastWindow(toast, dark, activeSeedColor)
            }
        }

        // 托盘右键自绘菜单（打开主窗 / 快速记想法 / 立即同步 / 退出）
        DesktopApp.trayMenuAnchor.value?.let { anchor ->
            DesktopTrayMenuWindow(anchor, dark)
        }

        // Windows 2.5D 桌宠与伴生 4-Tab 面板
        DesktopPetWindow(dark = dark)
        DesktopPetPanelWindow(dark = dark)
    }
}

@Composable
fun MainRoot(
    dark: Boolean,
    searchFocus: FocusRequester,
    showGlobalSearch: Boolean,
    onOpenGlobalSearch: () -> Unit,
    onCloseGlobalSearch: () -> Unit,
    showShortcutSheet: Boolean = false,
    onOpenShortcutSheet: () -> Unit = {},
    onCloseShortcutSheet: () -> Unit = {},
    onModalStateChange: (Boolean) -> Unit = {},
    onNoteBodyFocusChange: (Boolean) -> Unit = {},
    onTaskDrawerTextFocusChange: (Boolean) -> Unit = {},
    onRegisterDomainShortcut: ((Int) -> Unit) -> Unit = {},
    onRegisterSidebarToggle: (() -> Unit) -> Unit = {},
    onRegisterNoteFocusToggle: ((() -> Boolean)?) -> Unit = {},
    onRegisterNoteFindReplace: (((Boolean, Boolean) -> Boolean)?) -> Unit = {},
    onRegisterShellEscape: ((() -> Boolean)?) -> Unit = {},
    onTaskShortcutContextChange: (TaskShortcutContext) -> Unit = {},
    onRegisterTaskShortcutExecutor: (((TaskListShortcut) -> Boolean)?) -> Unit = {},
) {
    val version = DesktopApp.dataVersion.value
    var pane by remember { mutableStateOf("tasks") } // ideas / tasks / notes / calendar / settings / trash
    var listKey by remember { mutableStateOf("today") }
    var habitsFilter by remember { mutableIntStateOf(0) } // 0 今日打卡 / 1 全部习惯
    var searchQuery by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Long?>(null) }
    var prefillDue by remember { mutableStateOf<Long?>(null) }
    var prefillPriority by remember { mutableStateOf<Long?>(null) }
    var prefillTitle by remember { mutableStateOf<String?>(null) }
    var prefillEnd by remember { mutableStateOf<Long?>(null) }
    var editorOnSaved by remember { mutableStateOf<(() -> Unit)?>(null) }
    var editorOnCancel by remember { mutableStateOf<(() -> Unit)?>(null) }
    var convertingIdea by remember { mutableStateOf<Ideas?>(null) }
    var conversionAllowDrop by remember { mutableStateOf(false) }
    var habitEditing by remember { mutableStateOf<Long?>(null) } // -1 = 新建
    var habitSourceIdea by remember { mutableStateOf<Ideas?>(null) }
    var habitDetail by remember { mutableStateOf<Long?>(null) }
    var noteEditing by remember { mutableStateOf<Long?>(null) } // -1 = 新建
    var pendingOpenNoteId by remember { mutableStateOf<Long?>(null) }
    var showNewList by remember { mutableStateOf(false) }
    var styleList by remember { mutableStateOf<Lists?>(null) }
    var renameList by remember { mutableStateOf<Lists?>(null) }
    var deleteList by remember { mutableStateOf<Lists?>(null) }
    var pendingIdeaOpen by remember { mutableStateOf<Long?>(null) }
    var editingFocusSubtask by remember { mutableStateOf(false) }
    var focusedProjectTaskId by remember { mutableStateOf<Long?>(null) }
    var selectedProjectId by remember { mutableStateOf<Long?>(null) }
    var projectNotesDrawerProjectId by remember { mutableStateOf<Long?>(null) }
    var noteFocusMode by remember { mutableStateOf(false) }
    var settingsCategory by remember { mutableStateOf(SettingsCategory.APPEARANCE) }
    var prefillProjectId by remember { mutableStateOf<Long?>(null) }
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var editingProjectTarget by remember { mutableStateOf<Long?>(null) }
    var archivingProjectTarget by remember { mutableStateOf<Pair<Projects, ProjectActions.ArchiveProjectImpact>?>(null) }
    var deletingProjectTarget by remember { mutableStateOf<Projects?>(null) }
    var globalUndoBanner by remember { mutableStateOf<DesktopUndoBanner?>(null) }
    var taskDrawerTextFocused by remember { mutableStateOf(false) }
    var projectsSecCollapsed by remember { mutableStateOf(DesktopApp.prefSidebarSectionCollapsed("projects")) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            DesktopApp.minuteTick.value = System.currentTimeMillis() / 60_000L
        }
    }
    val noteEditorController = remember { NoteEditorController() }
    var paneModalOpen by remember { mutableStateOf(false) }
    var pendingNavigation by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingTaskSwitch by remember { mutableStateOf<PendingTaskSwitch?>(null) }
    val taskDraft = DesktopApp.taskDraft
    var pendingExit by remember { mutableStateOf(false) }
    // 直接订阅响应式偏好：设置页点击「恢复默认布局」会同步刷新外壳，无需重启或本地镜像状态
    val sidebarCollapsed = DesktopApp.sidebarCollapsedState.value
    val sidebarOverrideDp = DesktopApp.sidebarWidthOverrideDp.value
    val drawerOverrideDp = DesktopApp.drawerWidthOverrideDp.value
    var tasksSecCollapsed by remember { mutableStateOf(DesktopApp.prefSidebarSectionCollapsed("tasks")) }
    var habitsSecCollapsed by remember { mutableStateOf(DesktopApp.prefSidebarSectionCollapsed("habits")) }
    var notesSecCollapsed by remember { mutableStateOf(DesktopApp.prefSidebarSectionCollapsed("notes")) }
    val exitRequested = DesktopApp.exitRequested.value
    // 紧凑窗口（< 1200dp）下侧栏的临时展开态：仅本次会话有效，不写入 sidebar_collapsed 偏好
    var compactSidebarExpanded by remember { mutableStateOf(false) }
    val currentWindowWidthDp = remember { mutableStateOf(1200f) }
    fun toggleSidebarCollapsed() {
        if (currentWindowWidthDp.value < 1200f) {
            compactSidebarExpanded = !compactSidebarExpanded
        } else {
            DesktopApp.setSidebarCollapsed(!sidebarCollapsed)
        }
    }

    // 右栏抽屉（编辑已有待办、习惯详情）不拦截主界面交互，不计入 modal
    val taskDrawerOpen = editing != null && editing!! > 0
    val modalOpen = pendingNavigation != null || pendingTaskSwitch != null || pendingExit || showGlobalSearch || showShortcutSheet ||
        (editing != null && !taskDrawerOpen) || noteEditing != null || showNewList || styleList != null || renameList != null ||
        deleteList != null || habitEditing != null || paneModalOpen ||
        showNewProjectDialog || editingProjectTarget != null || archivingProjectTarget != null || deletingProjectTarget != null
    LaunchedEffect(modalOpen) { onModalStateChange(modalOpen) }
    LaunchedEffect(pane) {
        paneModalOpen = false
        if (pane != "notes") {
            onNoteBodyFocusChange(false)
            noteFocusMode = false
        }
        if (pane != "projects") {
            projectNotesDrawerProjectId = null
        }
    }
    LaunchedEffect(selectedProjectId) {
        if (projectNotesDrawerProjectId != null && projectNotesDrawerProjectId != selectedProjectId) {
            projectNotesDrawerProjectId = null
        }
    }
    LaunchedEffect(exitRequested) {
        if (exitRequested) {
            pendingNavigation = null
            if (DesktopApp.hasUnsavedDrafts()) pendingExit = true else DesktopApp.exitAfterCleanup()
        }
    }

    fun guardedNavigate(action: () -> Unit) {
        if (noteEditorController.hasChanges) pendingNavigation = action else action()
    }

    fun replaceTaskDrawer(targetId: Long? = null, onCancel: (() -> Unit)? = null, action: () -> Unit) {
        if (shouldConfirmTaskReplacement(editing, taskDraft.hasChanges, targetId)) {
            pendingTaskSwitch = PendingTaskSwitch(action, onCancel)
        } else {
            action()
        }
    }

    fun resolveTaskJumpTarget(taskId: Long): Pair<String, Long?> {
        val task = DesktopApp.db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
        if (task != null && task.project_id != null && task.due == null) {
            return "projects" to task.project_id
        }
        val validTaskList = listKey == "today" || listKey == "week" || listKey == "plan" || listKey.startsWith("list:")
        if (validTaskList) return listKey to null
        val due = task?.due
        val today = local(System.currentTimeMillis()).date
        val targetKey = if (due != null && task.done == 0L && local(due).date <= today) "today" else "plan"
        return targetKey to null
    }

    LaunchedEffect(DesktopApp.pendingReminderTaskId.value) {
        val tid = DesktopApp.pendingReminderTaskId.value ?: return@LaunchedEffect
        DesktopApp.pendingReminderTaskId.value = null
        val applyJump = {
            val (targetKey, projId) = resolveTaskJumpTarget(tid)
            habitDetail = null
            projectNotesDrawerProjectId = null
            if (projId != null) {
                pane = "projects"
                listKey = "projects"
                selectedProjectId = projId
            } else {
                pane = "tasks"
                listKey = targetKey
            }
            editing = tid
        }
        guardedNavigate {
            if (editing != null && editing != tid) {
                replaceTaskDrawer(targetId = tid, action = applyJump)
            } else {
                applyJump()
            }
        }
    }

    fun openTaskEditor(
        id: Long,
        prefillDueMs: Long? = null,
        priority: Long? = null,
        focusSub: Boolean = false,
        title: String? = null,
        endMillis: Long? = null,
        onSaved: (() -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        projectId: Long? = null,
        sourceIdea: Ideas? = null,
        allowDropAttachments: Boolean = false,
    ) {
        replaceTaskDrawer(id, onCancel) {
            convertingIdea = sourceIdea
            conversionAllowDrop = allowDropAttachments
            if (habitDetail != null) habitDetail = null
            if (projectNotesDrawerProjectId != null) projectNotesDrawerProjectId = null
            editing = id
            prefillDue = prefillDueMs
            prefillPriority = priority
            prefillTitle = title
            prefillEnd = endMillis
            prefillProjectId = projectId
            editorOnSaved = onSaved
            editorOnCancel = onCancel
            editingFocusSubtask = focusSub
        }
    }

    // 托盘「查看今日待办」：切到待办页的今天分组（有未保存记事草稿时先走确认）
    LaunchedEffect(DesktopApp.openTodayTasksSignal.value) {
        if (DesktopApp.openTodayTasksSignal.value > 0L) {
            guardedNavigate {
                pane = "tasks"
                listKey = "today"
                searchQuery = ""
            }
        }
    }

    // Ctrl+1/2/3/4 高频切域：每次重组后重新登记最新闭包，避免捕获过期状态
    SideEffect {
        onRegisterSidebarToggle {
            if (pane == "notes" && noteFocusMode) noteFocusMode = false
            else toggleSidebarCollapsed()
        }
        onRegisterNoteFocusToggle {
            if (pane == "notes" && !modalOpen) {
                noteFocusMode = !noteFocusMode
                true
            } else false
        }
        onRegisterNoteFindReplace { replace, bodyFocused ->
            if (pane == "notes" && !modalOpen && (replace || bodyFocused || noteFocusMode) && noteEditorController.openFindReplace != null) {
                noteEditorController.openFindReplace?.invoke(replace)
                true
            } else false
        }
        onRegisterShellEscape {
            when {
                pane == "notes" && noteEditorController.closeFindBar?.invoke() == true -> true
                projectNotesDrawerProjectId != null -> { projectNotesDrawerProjectId = null; true }
                habitDetail != null -> { habitDetail = null; true }
                pane == "notes" && noteFocusMode -> { noteFocusMode = false; true }
                else -> false
            }
        }
        onRegisterDomainShortcut { idx ->
            when (idx) {
                1 -> guardedNavigate { pane = "ideas"; searchQuery = "" }
                2 -> guardedNavigate { pane = "tasks"; listKey = "today"; searchQuery = "" }
                3 -> guardedNavigate { pane = "habits"; habitsFilter = 0; searchQuery = "" }
                4 -> guardedNavigate { pane = "notes"; listKey = "note:all"; searchQuery = "" }
                5 -> guardedNavigate { pane = "projects"; listKey = "projects"; selectedProjectId = null; focusedProjectTaskId = null; searchQuery = "" }
                6 -> guardedNavigate { pane = "calendar"; searchQuery = "" }
                7 -> guardedNavigate { pane = "settings" }
            }
        }
    }

    var pendingView by remember { mutableStateOf<SavedTaskView?>(null) }
    fun openSavedView(view: SavedTaskView) {
        guardedNavigate {
            pane = "tasks"
            listKey = view.scope
            pendingView = view
            compactSidebarExpanded = false
        }
    }

    fun selectSidebar(key: String) {
        var targetPane = "tasks"
        var targetList = listKey
        var targetHabitsFilter: Int? = null
        when {
            key == "ideas" -> {
                targetPane = "ideas"
                targetList = listKey
            }
            key == "projects" -> {
                targetPane = "projects"
                targetList = "projects"
            }
            key == "habits" -> {
                targetPane = "habits"
                targetList = listKey
                targetHabitsFilter = 0
            }
            key == "habits_all" -> {
                targetPane = "habits"
                targetList = listKey
                targetHabitsFilter = 1
            }
            key == "calendar" -> {
                targetPane = "calendar"
                targetList = listKey
            }
            key.startsWith("note:") -> {
                val unfiledKey = "note:${DesktopApp.unfiledListId()}"
                targetPane = "notes"
                targetList = if (key == unfiledKey) "note:all" else key
            }
            else -> {
                targetPane = "tasks"
                targetList = key
            }
        }
        if (key == "projects" && selectedProjectId != null) {
            guardedNavigate {
                pane = "projects"
                listKey = "projects"
                selectedProjectId = null
                searchQuery = ""
            }
            return
        }
        if (targetPane == pane && targetList == listKey &&
            (targetHabitsFilter == null || targetHabitsFilter == habitsFilter)
        ) return
        guardedNavigate {
            pane = targetPane
            listKey = targetList
            if (key == "projects") selectedProjectId = null
            targetHabitsFilter?.let { habitsFilter = it }
            searchQuery = ""
        }
    }

    val quickAddFocus = remember { FocusRequester() }
    val focusSignal = DesktopApp.quickAddSignal.value
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            guardedNavigate {
                pane = "ideas"
                searchQuery = ""
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val windowWidthDp = maxWidth.value
            SideEffect { currentWindowWidthDp.value = windowWidthDp }
            LaunchedEffect(windowWidthDp >= 1200f) {
                if (windowWidthDp >= 1200f) compactSidebarExpanded = false
            }
            val activeFocusMode = pane == "notes" && noteFocusMode
            val writing = activeFocusMode && LocalWindowVisible.current
            DisposableEffect(writing) {
                DesktopPetController.writing.value = writing
                onDispose { DesktopPetController.writing.value = false }
            }
            val drawerOpen = !activeFocusMode && (
                (editing != null && editing!! > 0) || habitDetail != null || projectNotesDrawerProjectId != null
            )
            var sidebarPreviewDp by remember { mutableStateOf<Float?>(null) }
            var drawerPreviewDp by remember { mutableStateOf<Float?>(null) }
            val shellLayout = computeAdaptiveShellLayout(
                windowWidthDp = windowWidthDp,
                userCollapsedSidebar = sidebarCollapsed,
                drawerOpen = drawerOpen,
                sidebarWidthOverrideDp = sidebarPreviewDp ?: sidebarOverrideDp,
                drawerWidthOverrideDp = drawerPreviewDp ?: drawerOverrideDp,
                compactSidebarExpanded = compactSidebarExpanded,
                focusMode = activeFocusMode,
            )
            val sidebarVisuallyCollapsed = if (shellLayout.sidebarCompact) !compactSidebarExpanded else sidebarCollapsed
            val expandedSidebar = !activeFocusMode && !sidebarVisuallyCollapsed
            val sidebarColumnWidthDp = if (expandedSidebar) {
                (shellLayout.sidebarWidthDp - 6f).coerceAtLeast(DesignTokens.SIDEBAR_COMPACT_DP)
            } else {
                shellLayout.sidebarWidthDp.toFloat()
            }
            var drawerDismissSignal by remember { mutableIntStateOf(0) }
            Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            if (!activeFocusMode) {
            Sidebar(
                dark = dark,
                pane = pane,
                listKey = listKey,
                habitsFilter = habitsFilter,
                version = version,
                widthDp = sidebarColumnWidthDp,
                onSavedView = ::openSavedView,
                activeSearchQuery = searchQuery,
                collapsed = sidebarVisuallyCollapsed,
                onToggleCollapsed = {
                    if (shellLayout.sidebarCompact) compactSidebarExpanded = !compactSidebarExpanded
                    else DesktopApp.setSidebarCollapsed(!sidebarCollapsed)
                },
                tasksCollapsed = tasksSecCollapsed,
                onToggleTasksCollapsed = {
                    val next = !tasksSecCollapsed
                    tasksSecCollapsed = next
                    DesktopApp.setSidebarSectionCollapsed("tasks", next)
                },
                habitsCollapsed = habitsSecCollapsed,
                onToggleHabitsCollapsed = {
                    val next = !habitsSecCollapsed
                    habitsSecCollapsed = next
                    DesktopApp.setSidebarSectionCollapsed("habits", next)
                },
                notesCollapsed = notesSecCollapsed,
                onToggleNotesCollapsed = {
                    val next = !notesSecCollapsed
                    notesSecCollapsed = next
                    DesktopApp.setSidebarSectionCollapsed("notes", next)
                },
                onGlobalSearch = {
                    compactSidebarExpanded = false
                    onOpenGlobalSearch()
                },
                onSelect = { key ->
                    compactSidebarExpanded = false
                    selectSidebar(key)
                },
                onNewList = {
                    compactSidebarExpanded = false
                    showNewList = true
                },
                onStyleList = {
                    compactSidebarExpanded = false
                    styleList = it
                },
                onRenameList = {
                    compactSidebarExpanded = false
                    renameList = it
                },
                onDeleteList = {
                    compactSidebarExpanded = false
                    deleteList = it
                },
                onTrash = {
                    compactSidebarExpanded = false
                    guardedNavigate { pane = "trash" }
                },
                onSettings = {
                    compactSidebarExpanded = false
                    guardedNavigate { pane = "settings" }
                },
                onOpenSyncSettings = {
                    compactSidebarExpanded = false
                    settingsCategory = SettingsCategory.SYNC
                    guardedNavigate { pane = "settings" }
                },
                selectedProjectId = selectedProjectId,
                projectsCollapsed = projectsSecCollapsed,
                onToggleProjectsCollapsed = {
                    val next = !projectsSecCollapsed
                    projectsSecCollapsed = next
                    DesktopApp.setSidebarSectionCollapsed("projects", next)
                },
                onSelectProject = { id ->
                    compactSidebarExpanded = false
                    guardedNavigate {
                        pane = "projects"
                        listKey = "projects"
                        selectedProjectId = id
                        focusedProjectTaskId = null
                        searchQuery = ""
                    }
                },
                onCreateProject = {
                    compactSidebarExpanded = false
                    showNewProjectDialog = true
                },
                onEditProject = {
                    compactSidebarExpanded = false
                    editingProjectTarget = it._id
                },
                onArchiveProject = { p ->
                    val impact = ProjectActions.inspectArchiveProjectImpact(DesktopApp.db, p._id)
                    if (impact.incompleteTaskCount > 0) {
                        archivingProjectTarget = p to impact
                    } else {
                        ProjectActions.archiveProject(DesktopApp.db, p._id, false, System.currentTimeMillis())
                        DesktopApp.bump()
                    }
                },
                onDeleteProject = { p -> deletingProjectTarget = p },
            )
            if (expandedSidebar) {
                ShellResizeHandle(
                    dark = dark,
                    modifier = Modifier.width(6.dp).fillMaxHeight(),
                    onDragByDp = { deltaDp ->
                        val base = sidebarPreviewDp ?: shellLayout.sidebarWidthDp.toFloat()
                        sidebarPreviewDp = (base + deltaDp)
                            .coerceIn(DesignTokens.SIDEBAR_MIN_DP, DesignTokens.SIDEBAR_MAX_DP)
                    },
                    onDragEnd = {
                        sidebarPreviewDp?.let { DesktopApp.setSidebarWidthDp(it) }
                        sidebarPreviewDp = null
                    },
                    onDragCancel = { sidebarPreviewDp = null },
                    onDoubleClick = { DesktopApp.setSidebarWidthDp(null) },
                )
            } else {
                Box(Modifier.width(1.dp).fillMaxHeight().background(Pal.hairlineDivider(MaterialTheme.colorScheme)))
            }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .padding(end = if (drawerOpen && !shellLayout.drawerOverlay) shellLayout.drawerWidthDp.dp else 0.dp),
            ) {
                when (pane) {
                    "ideas" -> IdeasPane(
                        dark = dark,
                        version = version,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        searchFocus = searchFocus,
                        quickAddFocus = quickAddFocus,
                        focusSignal = focusSignal,
                        openIdeaId = pendingIdeaOpen,
                        onConsumedOpenIdea = { pendingIdeaOpen = null },
                        onConvertToTask = { idea, dueMillis, allowDropAttachments ->
                            openTaskEditor(-1L, dueMillis, sourceIdea = idea, allowDropAttachments = allowDropAttachments)
                        },
                        onConvertToHabit = { idea ->
                            habitSourceIdea = idea
                            habitEditing = -1L
                        },
                        onOpenNote = { id ->
                            guardedNavigate {
                                pane = "notes"
                                listKey = "note:all"
                                pendingOpenNoteId = id
                            }
                        },
                        onModalStateChange = { paneModalOpen = it },
                    )
                    "habits" -> HabitsPane(
                        dark = dark,
                        version = version,
                        filterMode = habitsFilter,
                        onFilterChange = { habitsFilter = it },
                        onEdit = { id -> habitEditing = id ?: -1L },
                        onOpenDetail = { id ->
                            replaceTaskDrawer {
                                editing = null
                                projectNotesDrawerProjectId = null
                                habitDetail = id
                            }
                        },
                        onModalStateChange = { paneModalOpen = it },
                    )
                    "notes" -> NotesPane(
                        dark = dark,
                        listKey = listKey,
                        version = version,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        searchFocus = searchFocus,
                        focusMode = noteFocusMode,
                        onToggleFocusMode = { noteFocusMode = !noteFocusMode },
                        onEdit = { noteEditing = it },
                        onEditorBodyFocusChange = onNoteBodyFocusChange,
                        editorController = noteEditorController,
                        onModalStateChange = { paneModalOpen = it },
                        onOpenProject = { projectId ->
                            guardedNavigate {
                                pane = "projects"
                                listKey = "projects"
                                selectedProjectId = projectId
                                focusedProjectTaskId = null
                                noteEditing = null
                                noteFocusMode = false
                                searchQuery = ""
                            }
                        },
                        openNoteId = pendingOpenNoteId,
                        onConsumedOpenNote = { pendingOpenNoteId = null },
                    )
                    "calendar" -> CalendarPane(
                        dark = dark,
                        version = version,
                        externalModalOpen = editing != null || showGlobalSearch || showShortcutSheet,
                        onEdit = { id, pre -> openTaskEditor(id, pre, null) },
                        onModalStateChange = { paneModalOpen = it },
                    )
                    "projects" -> ProjectsPane(
                        dark = dark,
                        version = version,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        searchFocus = searchFocus,
                        focusedTaskId = focusedProjectTaskId,
                        onFocusTaskChange = { focusedProjectTaskId = it },
                        onEditTask = { id, pre, prio, focusSub ->
                            openTaskEditor(id, pre, prio, focusSub)
                        },
                        onModalStateChange = { paneModalOpen = it },
                        selectedProjectId = selectedProjectId,
                        onSelectProject = { selectedProjectId = it },
                        onCreateProjectTask = { pid, due, prio, focusSub ->
                            openTaskEditor(-1L, due, prio, focusSub, projectId = pid)
                        },
                        onCreateProjectTaskDetailed = { pid, due, prio, title, endMillis, onSaved, onCancel ->
                            openTaskEditor(
                                id = -1L,
                                prefillDueMs = due,
                                priority = prio,
                                title = title,
                                endMillis = endMillis,
                                onSaved = onSaved,
                                onCancel = onCancel,
                                projectId = pid,
                            )
                        },
                        onOpenNote = { noteId ->
                            guardedNavigate {
                                pane = "notes"
                                listKey = "note:all"
                                pendingOpenNoteId = noteId
                                selectedProjectId = null
                                projectNotesDrawerProjectId = null
                                searchQuery = ""
                            }
                        },
                        linkedNotesDrawerOpen = projectNotesDrawerProjectId != null && projectNotesDrawerProjectId == selectedProjectId,
                        onToggleLinkedNotesDrawer = { pid ->
                            if (projectNotesDrawerProjectId == pid) {
                                projectNotesDrawerProjectId = null
                            } else {
                                replaceTaskDrawer {
                                    habitDetail = null
                                    editing = null
                                    projectNotesDrawerProjectId = pid
                                }
                            }
                        },
                    )
                    "settings" -> SettingsPane(
                        selectedCategory = settingsCategory,
                        onSelectCategory = { settingsCategory = it },
                        onModalStateChange = { paneModalOpen = it },
                        searchFocus = searchFocus,
                    )
                    "trash" -> TrashPane(
                        version,
                        onModalStateChange = { paneModalOpen = it },
                        searchFocus = searchFocus,
                    )
                    else -> TasksPane(
                        pendingView = pendingView,
                        onViewConsumed = { pendingView = null },
                        onOpenSavedView = ::openSavedView,
                        onOverviewHabit = { id -> replaceTaskDrawer { editing = null; habitDetail = id } },
                        dark = dark,
                        listKey = listKey,
                        version = version,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        searchFocus = searchFocus,
                        onEdit = { id, pre, prio ->
                            openTaskEditor(id, pre, prio)
                        },
                        onQuickAddDateEdit = { draft, onSaved, onCancel ->
                            openTaskEditor(
                                id = -1L,
                                prefillDueMs = draft.due,
                                priority = draft.priority.toLong(),
                                title = draft.title,
                                endMillis = draft.end,
                                onSaved = onSaved,
                                onCancel = onCancel,
                                projectId = draft.projectId,
                            )
                        },
                        onOpenCalendar = { guardedNavigate { pane = "calendar" } },
                        onOpenProjectTask = { taskId ->
                            guardedNavigate {
                                pane = "projects"
                                listKey = "projects"
                                focusedProjectTaskId = taskId
                                selectedProjectId = null
                                searchQuery = ""
                            }
                        },
                        onOpenProject = { projectId ->
                            guardedNavigate {
                                pane = "projects"
                                listKey = "projects"
                                selectedProjectId = projectId
                                focusedProjectTaskId = null
                                searchQuery = ""
                            }
                        },
                        onModalStateChange = { paneModalOpen = it },
                        selectedTaskId = editing?.takeIf { it > 0 },
                        onReturnEditingTask = { taskDraft.requestReturn?.invoke() },
                        onAddSubtask = { id -> openTaskEditor(id, focusSub = true) },
                        hasDetailDrawerOpen = editing != null || habitDetail != null || projectNotesDrawerProjectId != null || pendingTaskSwitch != null ||
                            pendingNavigation != null || pendingExit,
                        onCloseDetailDrawer = {
                            when {
                                editing != null && editing!! > 0 -> drawerDismissSignal += 1
                                editing != null -> Unit
                                habitDetail != null -> habitDetail = null
                                projectNotesDrawerProjectId != null -> projectNotesDrawerProjectId = null
                            }
                        },
                        onShortcutContextChange = onTaskShortcutContextChange,
                        onRegisterShortcutExecutor = onRegisterTaskShortcutExecutor,
                    )
                }
            }

        }

            // 覆盖式详情抽屉：底层主列表保持完整宽度，上层叠加半透明 scrim 遮罩 + 右对齐抽屉面板
            if (drawerOpen && shellLayout.drawerOverlay) {
                Box(
                    Modifier.fillMaxSize()
                        .background(Color.Black.copy(alpha = if (dark) 0.5f else 0.32f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (editing != null && editing!! > 0) {
                                drawerDismissSignal += 1
                            } else if (habitDetail != null) {
                                habitDetail = null
                            } else if (projectNotesDrawerProjectId != null) {
                                projectNotesDrawerProjectId = null
                            }
                        },
                )
            }

            // 待办编辑、习惯详情与项目资料抽屉以右栏抽屉呈现（窄窗自动改为覆盖式），列表保持完整宽度；新建待办仍走对话框
            if (editing != null && !(activeFocusMode && editing!! > 0)) {
                val sourceIdea = convertingIdea
                val ideaTitle = sourceIdea?.content?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.trimStart('#')?.trim()
                EditorDialog(
                    taskId = editing!!.takeIf { it > 0 },
                    prefillDue = prefillDue,
                    prefillTitle = prefillTitle ?: ideaTitle,
                    prefillNote = sourceIdea?.let { it.content },
                    prefillPriority = prefillPriority,
                    prefillEnd = prefillEnd,
                    prefillProjectId = prefillProjectId,
                    dark = dark,
                    focusSubtaskInput = editingFocusSubtask,
                    sourceIdeaId = sourceIdea?._id,
                    allowDropAttachments = conversionAllowDrop,
                    drawer = editing!! > 0,
                    drawerWidth = shellLayout.drawerWidthDp.takeIf { it > 0 }?.dp ?: 420.dp,
                    drawerOverlay = shellLayout.drawerOverlay,
                    dismissSignal = drawerDismissSignal,
                    draftController = taskDraft,
                    onSaved = editorOnSaved,
                    onCancel = editorOnCancel,
                    onSubtaskPromoted = { snapshot, title ->
                        globalUndoBanner = DesktopUndoBanner(
                            message = "已将子任务「$title」提升为独立待办",
                            onUndo = {
                                ProjectActions.undoPromoteSubtask(DesktopApp.db, snapshot, System.currentTimeMillis())
                                DesktopApp.bump()
                            },
                        )
                    },
                    onClose = {
                        onTaskDrawerTextFocusChange(false)
                        editing = null
                        prefillDue = null
                        prefillPriority = null
                        prefillTitle = null
                        prefillEnd = null
                        prefillProjectId = null
                        editorOnSaved = null
                        editorOnCancel = null
                        editingFocusSubtask = false
                        convertingIdea = null
                        conversionAllowDrop = false
                    },
                    onOpenNote = { noteId ->
                        val goNote = {
                            guardedNavigate {
                                editing = null
                                pane = "notes"
                                listKey = "note:all"
                                noteEditing = noteId
                            }
                        }
                        replaceTaskDrawer(action = goNote)
                    },
                    onTextInputFocusChange = onTaskDrawerTextFocusChange,
                )
            }
            globalUndoBanner?.let { banner ->
                UndoNoticeBanner(
                    banner = banner,
                    dark = dark,
                    onDismiss = { globalUndoBanner = null },
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp).widthIn(max = 560.dp),
                )
            }
            val qcNotice = DesktopApp.quickCaptureNotice.value
            LaunchedEffect(qcNotice) {
                if (qcNotice != null) {
                    delay(2600L)
                    if (DesktopApp.quickCaptureNotice.value == qcNotice) {
                        DesktopApp.quickCaptureNotice.value = null
                    }
                }
            }
            if (qcNotice != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).widthIn(max = 560.dp),
                ) {
                    Text(
                        qcNotice,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            if (habitDetail != null && !activeFocusMode) {
                val id = habitDetail!!
                HabitDetailDialog(
                    dark = dark,
                    habitId = id,
                    onEdit = {
                        habitDetail = null
                        habitEditing = id
                    },
                    onClose = { habitDetail = null },
                    drawer = true,
                    drawerWidth = shellLayout.drawerWidthDp.takeIf { it > 0 }?.dp ?: 420.dp,
                    drawerOverlay = shellLayout.drawerOverlay,
                )
            }
            if (!activeFocusMode) projectNotesDrawerProjectId?.let { pid ->
                ProjectLinkedNotesDrawer(
                    projectId = pid,
                    version = version,
                    dark = dark,
                    drawerWidth = shellLayout.drawerWidthDp.takeIf { it > 0 }?.dp ?: 380.dp,
                    drawerOverlay = shellLayout.drawerOverlay,
                    onOpenNote = { noteId ->
                        guardedNavigate {
                            projectNotesDrawerProjectId = null
                            pane = "notes"
                            listKey = "note:all"
                            pendingOpenNoteId = noteId
                        }
                    },
                    onUnlinked = { noteTitle, undoAction ->
                        globalUndoBanner = DesktopUndoBanner(
                            message = "已解除与「$noteTitle」的关联；原记事与附件完好保留",
                            undoLabel = "重新关联",
                            onUndo = undoAction,
                        )
                    },
                    onClose = { projectNotesDrawerProjectId = null },
                    onModalStateChange = { paneModalOpen = it },
                )
            }
            // 停靠态详情抽屉左边界可拖动调整宽度（向左拖增大，向右拖缩小，保证中栏 >= 520dp）
            if (drawerOpen && !shellLayout.drawerOverlay) {
                val currentDrawerWidth = shellLayout.drawerWidthDp.toFloat().coerceAtLeast(DesignTokens.DRAWER_MIN_DP)
                val maxDockedDrawer = (windowWidthDp - shellLayout.sidebarWidthDp - DesignTokens.MAIN_CONTENT_MIN_DOCKED_DP)
                    .coerceIn(DesignTokens.DRAWER_MIN_DP, DesignTokens.DRAWER_MAX_DP)
                ShellResizeHandle(
                    dark = dark,
                    modifier = Modifier.align(Alignment.CenterEnd)
                        .offset(x = (-(currentDrawerWidth - 3f)).dp)
                        .width(6.dp)
                        .fillMaxHeight(),
                    onDragByDp = { deltaDp ->
                        val base = drawerPreviewDp ?: shellLayout.drawerWidthDp.toFloat()
                        drawerPreviewDp = (base - deltaDp)
                            .coerceIn(DesignTokens.DRAWER_MIN_DP, maxDockedDrawer)
                    },
                    onDragEnd = {
                        drawerPreviewDp?.let { DesktopApp.setDrawerWidthDp(it) }
                        drawerPreviewDp = null
                    },
                    onDragCancel = { drawerPreviewDp = null },
                    onDoubleClick = { DesktopApp.setDrawerWidthDp(null) },
                )
            }
            }
        }
    }

    if (showGlobalSearch) {
        val signedIn = DesktopApp.syncEngine.currentSession() != null
        val overviewOn = DesktopApp.todayOverviewEnabled.value
        val paletteCommands = listOf(
            // 新建
            DesktopCommand("new_task", "新建待办", "创建带日期的单次待办", DesktopCommandCategory.CREATE, listOf("task", "todo", "add", "create", "任务")),
            DesktopCommand("new_idea", "快速记想法", "打开独立速记浮条捕获灵感", DesktopCommandCategory.CREATE, listOf("idea", "capture", "灵感", "速记"), shortcut = DesktopApp.prefHotkeySpec().label()),
            DesktopCommand("new_note", "新建记事", "打开新的 Markdown 记事编辑器", DesktopCommandCategory.CREATE, listOf("note", "markdown", "文档", "笔记")),
            DesktopCommand("new_project", "新建项目", "创建多任务项目空间", DesktopCommandCategory.CREATE, listOf("project", "空间")),
            // 跳转
            DesktopCommand("go_ideas", "前往想法", "灵感暂存池", DesktopCommandCategory.NAVIGATE, listOf("ideas", "灵感"), shortcut = "Ctrl+1"),
            DesktopCommand("go_today", "前往今天", "今日待办日程", DesktopCommandCategory.NAVIGATE, listOf("today", "tasks", "待办", "今日"), shortcut = "Ctrl+2"),
            DesktopCommand("go_week", "前往未来 7 天", "近一周待办安排", DesktopCommandCategory.NAVIGATE, listOf("week", "7", "七天")),
            DesktopCommand("go_plan", "前往计划", "按优先级/列表规划待办", DesktopCommandCategory.NAVIGATE, listOf("plan", "四象限", "优先级")),
            DesktopCommand("go_habits", "前往习惯", "今日打卡与习惯统计", DesktopCommandCategory.NAVIGATE, listOf("habits", "打卡"), shortcut = "Ctrl+3"),
            DesktopCommand("go_notes", "前往记事", "全部记事与多媒体附件", DesktopCommandCategory.NAVIGATE, listOf("notes", "笔记"), shortcut = "Ctrl+4"),
            DesktopCommand("go_projects", "前往项目", "全部项目总览", DesktopCommandCategory.NAVIGATE, listOf("projects", "总览"), shortcut = "Ctrl+5"),
            DesktopCommand("go_calendar", "前往日历", "月/周/日时间轴视图", DesktopCommandCategory.NAVIGATE, listOf("calendar", "时间轴"), shortcut = "Ctrl+6"),
            DesktopCommand("go_settings", "打开设置", "外观、提醒、同步与备份", DesktopCommandCategory.NAVIGATE, listOf("settings", "preferences", "偏好"), shortcut = "Ctrl+,"),
            DesktopCommand("go_trash", "打开回收站", "恢复或彻底删除已删内容", DesktopCommandCategory.NAVIGATE, listOf("trash", "bin", "删除")),
            // 外观与布局
            DesktopCommand("theme_light", "切换浅色主题", "奶油暖白纸感界面", DesktopCommandCategory.VIEW, listOf("theme", "light", "白天", "明亮")),
            DesktopCommand("theme_dark", "切换深色主题", "柔和暖暗夜间界面", DesktopCommandCategory.VIEW, listOf("theme", "dark", "夜间", "暗色")),
            DesktopCommand("theme_system", "主题跟随系统", "自动匹配 Windows 深浅色", DesktopCommandCategory.VIEW, listOf("theme", "system", "auto", "自动")),
            DesktopCommand("toggle_sidebar", "收起 / 展开侧边栏", "切换左侧导航栏宽度", DesktopCommandCategory.VIEW, listOf("sidebar", "nav", "侧栏"), shortcut = "Ctrl+\\"),
            DesktopCommand("toggle_today_overview", if (overviewOn) "隐藏右侧今日概览" else "显示右侧今日概览", "宽屏待办页「今天」右侧工作台", DesktopCommandCategory.VIEW, listOf("overview", "概览", "右栏", "工作台")),
            DesktopCommand("toggle_note_focus", if (noteFocusMode) "退出记事专注模式" else "进入记事专注模式", "隐藏导航与列表，居中沉浸写作", DesktopCommandCategory.VIEW, listOf("focus", "zen", "专注", "写作"), shortcut = "Ctrl+Shift+F", available = pane == "notes"),
            // 同步与系统
            DesktopCommand("sync_now", "立即同步", if (signedIn) "与服务端执行增量同步" else "当前未登录，将打开账号与同步设置", DesktopCommandCategory.SYNC, listOf("sync", "云同步", "刷新")),
            DesktopCommand("open_sync_settings", "账号与同步设置", "登录、服务器地址与自动同步", DesktopCommandCategory.SYNC, listOf("sync", "account", "login", "账号")),
            DesktopCommand("open_backup_settings", "数据与备份设置", "导出/恢复 ZIP 离线完整备份", DesktopCommandCategory.SYNC, listOf("backup", "zip", "export", "import", "备份")),
            DesktopCommand("show_shortcuts", "查看快捷键速查", "全局、待办与记事快捷键总览", DesktopCommandCategory.SYNC, listOf("shortcut", "hotkey", "help", "快捷键", "帮助"), shortcut = "Ctrl+/"),
        )
        DesktopGlobalSearchDialog(
            onOpenTask = { id ->
                guardedNavigate {
                    val (targetKey, projId) = resolveTaskJumpTarget(id)
                    habitDetail = null
                    projectNotesDrawerProjectId = null
                    if (projId != null) {
                        pane = "projects"
                        listKey = "projects"
                        selectedProjectId = projId
                    } else {
                        pane = "tasks"
                        listKey = targetKey
                    }
                    searchQuery = ""
                    openTaskEditor(id)
                }
            },
            onOpenHabit = { id ->
                guardedNavigate {
                    replaceTaskDrawer {
                        editing = null
                        projectNotesDrawerProjectId = null
                        pane = "habits"
                        habitDetail = id
                    }
                }
            },
            onOpenNote = { id ->
                guardedNavigate {
                    pane = "notes"
                    listKey = "note:all"
                    pendingOpenNoteId = id
                }
            },
            onOpenIdea = { id ->
                guardedNavigate {
                    pane = "ideas"
                    pendingIdeaOpen = id
                }
            },
            onOpenProject = { id ->
                guardedNavigate {
                    pane = "projects"
                    listKey = "projects"
                    selectedProjectId = id
                    focusedProjectTaskId = null
                    searchQuery = ""
                }
            },
            commands = paletteCommands,
            onExecuteCommand = { cmdId ->
                when (cmdId) {
                    "new_task" -> openTaskEditor(-1L, null, null)
                    "new_idea" -> DesktopApp.openQuickCapture()
                    "new_note" -> guardedNavigate {
                        pane = "notes"
                        listKey = "note:all"
                        pendingOpenNoteId = -1L
                        searchQuery = ""
                    }
                    "new_project" -> showNewProjectDialog = true
                    "go_ideas" -> guardedNavigate { pane = "ideas"; searchQuery = "" }
                    "go_today" -> guardedNavigate { pane = "tasks"; listKey = "today"; searchQuery = "" }
                    "go_week" -> guardedNavigate { pane = "tasks"; listKey = "week"; searchQuery = "" }
                    "go_plan" -> guardedNavigate { pane = "tasks"; listKey = "plan"; searchQuery = "" }
                    "go_habits" -> guardedNavigate { pane = "habits"; habitsFilter = 0; searchQuery = "" }
                    "go_notes" -> guardedNavigate { pane = "notes"; listKey = "note:all"; searchQuery = "" }
                    "go_projects" -> guardedNavigate { pane = "projects"; listKey = "projects"; selectedProjectId = null; focusedProjectTaskId = null; searchQuery = "" }
                    "go_calendar" -> guardedNavigate { pane = "calendar"; searchQuery = "" }
                    "go_settings" -> guardedNavigate { pane = "settings" }
                    "go_trash" -> guardedNavigate { pane = "trash" }
                    "theme_light" -> { Pal.themeMode = 1; DesktopApp.setPref("theme_mode", "1") }
                    "theme_dark" -> { Pal.themeMode = 2; DesktopApp.setPref("theme_mode", "2") }
                    "theme_system" -> { Pal.themeMode = 0; DesktopApp.setPref("theme_mode", "0") }
                    "toggle_sidebar" -> {
                        if (pane == "notes" && noteFocusMode) noteFocusMode = false
                        else toggleSidebarCollapsed()
                    }
                    "toggle_today_overview" -> DesktopApp.setTodayOverviewEnabled(!DesktopApp.todayOverviewEnabled.value)
                    "toggle_note_focus" -> if (pane == "notes") noteFocusMode = !noteFocusMode
                    "sync_now" -> {
                        if (DesktopApp.syncEngine.currentSession() != null) {
                            DesktopApp.syncNowAsync()
                        } else {
                            guardedNavigate { pane = "settings"; settingsCategory = SettingsCategory.SYNC }
                        }
                    }
                    "open_sync_settings" -> guardedNavigate { pane = "settings"; settingsCategory = SettingsCategory.SYNC }
                    "open_backup_settings" -> guardedNavigate { pane = "settings"; settingsCategory = SettingsCategory.BACKUP }
                    "show_shortcuts" -> onOpenShortcutSheet()
                }
            },
            onClose = onCloseGlobalSearch,
        )
    }
    if (showShortcutSheet) {
        ShortcutCheatSheetDialog(
            quickCaptureLabel = DesktopApp.prefHotkeySpec().label(),
            dark = dark,
            onClose = onCloseShortcutSheet,
        )
    }
    pendingTaskSwitch?.let { pending ->
        val continueEditing = {
            pendingTaskSwitch = null
            pending.cancel?.invoke()
            Unit
        }
        AlertDialog(
            onDismissRequest = continueEditing,
            title = { Text("有未保存的修改") },
            text = { Text("当前待办有未保存的修改，切换前是否保存？") },
            confirmButton = {
                TextButton(
                    enabled = taskDraft.commitSave != null,
                    onClick = {
                        pendingTaskSwitch = null
                        taskDraft.commitSave?.invoke()
                        pending.proceed()
                    },
                ) { Text("保存并切换", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = continueEditing) { Text("继续编辑", maxLines = 1, softWrap = false) }
                    TextButton(onClick = {
                        pendingTaskSwitch = null
                        pending.proceed()
                    }) { Text("放弃并切换", color = Pal.dangerColor(dark), maxLines = 1, softWrap = false) }
                }
            },
        )
    }
    if (habitEditing != null) {
        val source = habitSourceIdea
        val contentLines = source?.content?.lines()?.filter { it.isNotBlank() }.orEmpty()
        HabitEditorDialog(
            habitId = habitEditing!!.takeIf { it > 0 },
            sourceIdeaId = source?._id,
            prefillTitle = contentLines.firstOrNull()?.trimStart('#')?.trim() ?: "",
            prefillDescription = contentLines.drop(1).joinToString("\n").trim(),
            onClose = {
                habitEditing = null
                habitSourceIdea = null
            },
        )
    }
    if (noteEditing != null) {
        val defaultListId = if (pane == "notes") listKey.removePrefix("note:").toLongOrNull() else null
        NoteEditorDialog(
            noteId = noteEditing!!.takeIf { it > 0 },
            defaultListId = defaultListId,
            onOpenProject = { projectId ->
                noteEditing = null
                guardedNavigate {
                    pane = "projects"
                    listKey = "projects"
                    selectedProjectId = projectId
                    focusedProjectTaskId = null
                    searchQuery = ""
                }
            },
        ) {
            DesktopApp.bump()
            noteEditing = null
        }
    }
    if (showNewProjectDialog) {
        ProjectEditorDialog(
            projectId = null,
            dark = dark,
            onSaved = { id ->
                guardedNavigate {
                    pane = "projects"
                    listKey = "projects"
                    selectedProjectId = id
                    focusedProjectTaskId = null
                    searchQuery = ""
                }
            },
            onClose = { showNewProjectDialog = false },
        )
    }
    editingProjectTarget?.let { id ->
        ProjectEditorDialog(
            projectId = id,
            dark = dark,
            onSaved = {},
            onClose = { editingProjectTarget = null },
        )
    }
    archivingProjectTarget?.let { (p, impact) ->
        ArchiveProjectDialog(
            project = p,
            impact = impact,
            onClose = { archivingProjectTarget = null },
        )
    }
    deletingProjectTarget?.let { p ->
        DeleteProjectDialog(
            project = p,
            onClose = { deletingProjectTarget = null },
            onDeleted = { id -> if (selectedProjectId == id) selectedProjectId = null },
        )
    }
    if (showNewList) NewListDialog(
        onCreated = { id ->
            notesSecCollapsed = false
            DesktopApp.setSidebarSectionCollapsed("notes", false)
            selectSidebar("note:$id")
        },
        onDone = { showNewList = false },
    )
    styleList?.let { l -> ListStyleDialog(l) { styleList = null } }
    renameList?.let { l -> RenameListDialog(l) { renameList = null } }
    deleteList?.let { l ->
        DeleteListDialog(
            list = l,
            onDeleted = { deletedId ->
                if (pane == "notes" && listKey == "note:$deletedId") {
                    listKey = "note:all"
                }
            },
            onClose = { deleteList = null },
        )
    }

    // 跨域/切清单导航前的统一防丢稿确认
    pendingNavigation?.let { next ->
        AlertDialog(
            onDismissRequest = { pendingNavigation = null },
            title = { Text("有未保存的修改") },
            text = { Text("当前记事有未保存的改动，切换前是否保存？放弃将撤销本次新增或删除的附件。") },
            confirmButton = {
                TextButton(
                    enabled = noteEditorController.canSave,
                    onClick = {
                        pendingNavigation = null
                        noteEditorController.commitSave?.invoke(false)
                        next()
                    },
                ) { Text("保存", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { pendingNavigation = null }) {
                        Text("继续编辑", maxLines = 1, softWrap = false)
                    }
                    TextButton(
                        onClick = {
                            pendingNavigation = null
                            noteEditorController.discardStaged?.invoke()
                            next()
                        },
                    ) { Text("放弃", color = Pal.dangerColor(dark), maxLines = 1, softWrap = false) }
                }
            },
        )
    }

    // 托盘退出前的统一草稿确认（常驻面板与搜索直达弹窗都覆盖）
    if (pendingExit) {
        val changed = NoteDraftRegistry.changedControllers()
        val hasTask = taskDraft.hasChanges
        val canSaveAll = (hasTask || changed.isNotEmpty()) &&
            (!hasTask || taskDraft.commitSave != null) && changed.all { it.canSave && it.commitSave != null }
        val prompt = when {
            hasTask && changed.isNotEmpty() -> "待办和记事都有未保存的修改。退出前是否全部保存？"
            hasTask -> "退出前是否保存当前待办？"
            else -> "退出前是否保存当前记事？"
        }
        fun cancelExit() {
            pendingExit = false
            DesktopApp.exitRequested.value = false
        }
        AlertDialog(
            onDismissRequest = { cancelExit() },
            title = { Text("有未保存的修改") },
            text = {
                Text(prompt + if (changed.isNotEmpty()) "放弃将撤销本次新增或删除的附件。" else "")
            },
            confirmButton = {
                TextButton(
                    enabled = canSaveAll,
                    onClick = {
                        cancelExit()
                        if (hasTask) checkNotNull(taskDraft.commitSave).invoke()
                        changed.forEach { checkNotNull(it.commitSave).invoke(false) }
                        DesktopApp.exitAfterCleanup()
                    },
                ) { Text("保存并退出", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { cancelExit() }) {
                        Text("继续编辑", maxLines = 1, softWrap = false)
                    }
                    TextButton(
                        onClick = {
                            cancelExit()
                            changed.forEach { it.discardStaged?.invoke() }
                            DesktopApp.exitAfterCleanup()
                        },
                    ) { Text("放弃并退出", color = Pal.dangerColor(dark), maxLines = 1, softWrap = false) }
                }
            },
        )
    }
}

/** 6dp 宽可拖动分隔把手：1dp 视觉分割线 + 悬停高亮 + 双击恢复默认宽度。 */
@Composable
private fun ShellResizeHandle(
    dark: Boolean,
    modifier: Modifier = Modifier,
    onDragByDp: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onDoubleClick: () -> Unit,
) {
    val density = LocalDensity.current.density
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val dragByState = rememberUpdatedState(onDragByDp)
    val dragEndState = rememberUpdatedState(onDragEnd)
    val dragCancelState = rememberUpdatedState(onDragCancel)
    val doubleClickState = rememberUpdatedState(onDoubleClick)
    val cursor = remember { PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)) }
    var lastTapAt by remember { mutableStateOf(0L) }
    Box(
        modifier = modifier
            .hoverable(interaction)
            .pointerHoverIcon(cursor)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var dragStarted = false
                    var accumulatedX = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val delta = change.positionChange()
                        if (delta.x != 0f || delta.y != 0f) {
                            if (!dragStarted) {
                                accumulatedX += delta.x
                                if (abs(accumulatedX) > viewConfiguration.touchSlop) {
                                    dragStarted = true
                                    dragging = true
                                }
                            }
                            if (dragStarted) {
                                change.consume()
                                dragByState.value(delta.x / density)
                            }
                        }
                    }
                    if (dragStarted) {
                        dragging = false
                        dragEndState.value()
                    } else {
                        dragCancelState.value()
                        if (down.uptimeMillis - lastTapAt in
                            viewConfiguration.doubleTapMinTimeMillis..viewConfiguration.doubleTapTimeoutMillis
                        ) {
                            lastTapAt = 0L
                            doubleClickState.value()
                        } else {
                            lastTapAt = down.uptimeMillis
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(if (hovered || dragging) 2.dp else 1.dp)
                .fillMaxHeight()
                .background(
                    if (hovered || dragging) Pal.selectedTextColor(dark)
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                ),
        )
    }
}

@Composable
private fun Sidebar(
    dark: Boolean,
    pane: String,
    listKey: String,
    habitsFilter: Int,
    version: Long,
    widthDp: Float,
    onSavedView: (SavedTaskView) -> Unit,
    collapsed: Boolean,
    onToggleCollapsed: () -> Unit,
    tasksCollapsed: Boolean,
    onToggleTasksCollapsed: () -> Unit,
    habitsCollapsed: Boolean,
    onToggleHabitsCollapsed: () -> Unit,
    notesCollapsed: Boolean,
    onToggleNotesCollapsed: () -> Unit,
    onGlobalSearch: () -> Unit,
    onSelect: (String) -> Unit,
    onNewList: () -> Unit,
    onStyleList: (Lists) -> Unit,
    onRenameList: (Lists) -> Unit,
    onDeleteList: (Lists) -> Unit,
    onTrash: () -> Unit,
    onSettings: () -> Unit,
    onOpenSyncSettings: () -> Unit = onSettings,
    selectedProjectId: Long? = null,
    projectsCollapsed: Boolean = false,
    onToggleProjectsCollapsed: () -> Unit = {},
    onSelectProject: (Long) -> Unit = {},
    onCreateProject: () -> Unit = {},
    onEditProject: (Projects) -> Unit = {},
    onArchiveProject: (Projects) -> Unit = {},
    onDeleteProject: (Projects) -> Unit = {},
    activeSearchQuery: String = "",
) {
    val db = DesktopApp.db
    val density = LocalDensity.current
    val snapshot = remember(version) { DesktopDataCache.getOrLoad(db, version) }
    val lists = snapshot.aliveLists
    val allTasks = snapshot.aliveTasks
    val smartCounts = remember(version, allTasks) {
        TaskGrouper.counts(
            allTasks,
            desktopZone,
            System.currentTimeMillis(),
        )
    }
    val aliveProjects = snapshot.aliveProjects
    val activeProjectCount = remember(aliveProjects) {
        ExplicitProjectModel.countActiveProjects(aliveProjects)
    }
    val activeProjectsSorted = remember(aliveProjects) {
        ProjectMath.sortProjects(aliveProjects.filter { it.status == ProjectMath.ProjectStatus.ACTIVE })
    }
    val openTaskCountByProject = remember(version, allTasks) {
        allTasks.filter { it.project_id != null && it.done == 0L }
            .groupingBy { it.project_id!! }
            .eachCount()
    }
    val ideaCount = snapshot.ideaCount
    val minuteTick = DesktopApp.minuteTick.value
    val habitPending = remember(version, minuteTick, snapshot) {
        val today = HabitMath.todayDate(System.currentTimeMillis(), desktopZone)
        snapshot.activeHabits.count { h ->
            HabitMath.statusOnDate(h, snapshot.habitLogsByHabit[h._id].orEmpty(), today).bucket == HabitMath.TodayBucket.DUE_PENDING
        }
    }
    val noteLists = lists.filter { it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
        .distinctBy { it._id }
        .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })

    val syncTick = DesktopApp.syncUiTick.value
    val autoSyncError = DesktopApp.autoSyncError.value
    val autoSyncRunning = DesktopApp.autoSyncRunningUi.value
    val session = remember(version, syncTick) { DesktopApp.syncEngine.currentSession() }
    val syncState = remember(version, syncTick) { DesktopApp.syncEngine.currentState() }
    val lastSyncAt = syncState.lastSyncAt
    // 仅在真正拉到手机端新内容（行变更或媒体下载）时冒气泡，空同步每 5 分钟不再打扰
    val lastContentAt = syncState.lastContentAt
    var mascotBubble by remember { mutableStateOf<String?>(null) }
    var seenContentSyncAt by remember { mutableStateOf(lastContentAt) }
    LaunchedEffect(lastContentAt) {
        if (lastContentAt > seenContentSyncAt && lastContentAt > 0L) {
            mascotBubble = "收到手机端的新内容啦 ✨"
            delay(4200)
            if (mascotBubble?.startsWith("收到") == true) mascotBubble = null
        }
        seenContentSyncAt = lastContentAt
    }

    val sidebarWidth = widthDp.dp
    val syncLabel = when {
        session == null -> "本地模式"
        autoSyncError != null -> "同步失败"
        autoSyncRunning -> "正在同步…"
        lastSyncAt > 0L -> "已同步 ${timeOf(lastSyncAt)}"
        else -> "等待同步"
    }
    val dotColor = when {
        session == null -> MaterialTheme.colorScheme.outline
        autoSyncError != null -> Pal.dangerColor(dark)
        autoSyncRunning -> MaterialTheme.colorScheme.primary
        else -> Pal.successColor(dark)
    }

    // 「项目」子列表展开与拖拽排序状态（仍属于待办域，不新增第五业务域）
    var projectsShowAll by remember { mutableStateOf(false) }
    var draggingProjectId by remember { mutableStateOf<Long?>(null) }
    var projectDragOffsetY by remember { mutableFloatStateOf(0f) }
    val visibleProjects = if (projectsShowAll) activeProjectsSorted else activeProjectsSorted.take(8)
    val latestVisibleProjects = rememberUpdatedState(visibleProjects)
    val latestActiveProjects = rememberUpdatedState(activeProjectsSorted)

    if (collapsed) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(sidebarWidth)
                .fillMaxHeight()
                .background(Pal.sidebarColor(dark))
                .padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            DesktopTooltip("展开侧边栏 (Ctrl+\\)") {
                IconButton(onClick = onToggleCollapsed, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.KeyboardArrowRight, "展开侧边栏", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(6.dp))
            DesktopTooltip("全局搜索 (Ctrl+K)") {
                Box(
                    Modifier.size(36.dp)
                        .clip(RoundedCornerShape(DesignTokens.button))
                        .background(Pal.subtleSurfaceBg(dark))
                        .clickable(onClick = onGlobalSearch),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Search, "全局搜索", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            ) {
                SidebarRailItem("想法", IcIdea, ideaCount, pane == "ideas", DomainKind.IDEA) { onSelect("ideas") }
                HorizontalDivider(Modifier.width(24.dp).padding(vertical = 2.dp), color = Pal.hairlineDivider(MaterialTheme.colorScheme))
                listOf(
                    Triple("today", "今天", IcToday),
                    Triple("week", "未来 7 天", IcWeek7),
                    Triple("plan", "计划", IcPlan),
                    Triple("calendar", "日历", Icons.Filled.DateRange),
                    Triple("done", "已完成", IcDone),
                ).forEach { (key, name, icon) ->
                    SidebarRailItem(
                        label = name,
                        icon = icon,
                        count = if (key == "today" || key == "week") smartCounts[key] else null,
                        active = if (key == "calendar") pane == "calendar" else pane == "tasks" && listKey == key,
                        kind = DomainKind.TASK,
                        onClick = { onSelect(key) },
                    )
                }
                SidebarRailItem(
                    label = "项目",
                    icon = Icons.Filled.Build,
                    count = activeProjectCount,
                    active = pane == "projects",
                    kind = DomainKind.TASK,
                    onClick = { onSelect("projects") },
                )
                HorizontalDivider(Modifier.width(24.dp).padding(vertical = 2.dp), color = Pal.hairlineDivider(MaterialTheme.colorScheme))
                SidebarRailItem("习惯", IcHabit, habitPending, isSidebarHabitsActive(pane), DomainKind.HABIT) { onSelect("habits") }
                HorizontalDivider(Modifier.width(24.dp).padding(vertical = 2.dp), color = Pal.hairlineDivider(MaterialTheme.colorScheme))
                SidebarRailItem("全部记事", IcNote, null, pane == "notes" && listKey == "note:all", DomainKind.NOTE) { onSelect("note:all") }
                noteLists.forEach { l ->
                    SidebarRailItem(
                        label = l.name,
                        icon = listIcon(l.icon),
                        count = null,
                        active = pane == "notes" && listKey == "note:${l._id}",
                        kind = DomainKind.NOTE,
                        iconTintOverride = Pal.paint(Color(l.color.toInt()), dark),
                        onClick = { onSelect("note:${l._id}") },
                    )
                }
                DesktopTooltip("新建记事清单") {
                    IconButton(onClick = onNewList, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.Add, "新建记事清单", Modifier.size(16.dp), tint = Candy.iconTint(DomainKind.NOTE, dark))
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            DesktopTooltip("回收站") {
                val collapsedTrashActive = pane == "trash"
                Box(
                    Modifier.size(34.dp)
                        .clip(RoundedCornerShape(DesignTokens.button))
                        .background(if (collapsedTrashActive) Pal.selectedBgColor(dark) else Color.Transparent)
                        .clickable(onClick = onTrash),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Delete,
                        "回收站",
                        Modifier.size(16.dp),
                        tint = if (collapsedTrashActive) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.outline,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            val collapsedSyncErr = session != null && autoSyncError != null
            DesktopTooltip(if (collapsedSyncErr) "同步失败：$autoSyncError · 点击查看" else "$syncLabel · 设置") {
                Box(
                    Modifier.size(36.dp)
                        .clip(RoundedCornerShape(DesignTokens.button))
                        .background(
                            when {
                                collapsedSyncErr -> Pal.dangerColor(dark).copy(alpha = 0.14f)
                                pane == "settings" -> Pal.selectedBgColor(dark)
                                else -> Pal.subtleSurfaceBg(dark)
                            },
                        )
                        .clickable(onClick = if (collapsedSyncErr) onOpenSyncSettings else onSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Settings,
                        "设置",
                        Modifier.size(16.dp),
                        tint = when {
                            collapsedSyncErr -> Pal.dangerColor(dark)
                            pane == "settings" -> Pal.selectedTextColor(dark)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(5.dp).size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                }
            }
        }
        return
    }

    Column(
        Modifier.width(sidebarWidth)
            .fillMaxHeight()
            .background(Pal.sidebarColor(dark))
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        // 品牌头精简：仅保留 Logo + 意栖 + 收起按钮（标语移至关于页，移除重复小栖）
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            BrandIconTile(size = 28.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                "意栖",
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            DesktopTooltip("收起侧边栏", "Ctrl+\\") {
                IconButton(onClick = onToggleCollapsed, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.KeyboardArrowLeft, "收起侧边栏", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        mascotBubble?.let { text ->
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(DesignTokens.button))
                    .background(Candy.soft(DomainKind.IDEA, dark))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
            ) {
                Text(text, fontSize = 12.sp, color = Candy.ink(DomainKind.IDEA, dark), maxLines = 2)
            }
        }
        Spacer(Modifier.height(10.dp))

        // 轻量全局搜索入口（浅底色无厚边框）
        val searchInteraction = remember { MutableInteractionSource() }
        val searchHovered by searchInteraction.collectIsHoveredAsState()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(DesignTokens.button))
                .background(if (searchHovered) Pal.hoverSurfaceBg(dark) else Pal.subtleSurfaceBg(dark))
                .hoverable(searchInteraction)
                .clickable(onClick = onGlobalSearch)
                .padding(horizontal = 10.dp),
        ) {
            Icon(Icons.Filled.Search, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.width(7.dp))
            Text("搜索", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("Ctrl+K", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        }
        Spacer(Modifier.height(10.dp))

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            // 想法（暖阳黄）
            SidebarItem(
                label = "想法",
                icon = IcIdea,
                count = ideaCount,
                active = pane == "ideas",
                kind = DomainKind.IDEA,
                onClick = { onSelect("ideas") },
            )

            val sectionAnimDuration = if (Pal.dynamicMotion) DesignTokens.MOTION_NORMAL_MS else 0

            SidebarSectionLabel(
                text = "待办",
                kind = DomainKind.TASK,
                dark = dark,
                collapsed = tasksCollapsed,
                summaryCount = smartCounts["today"] ?: 0,
                onToggle = onToggleTasksCollapsed,
            )
            AnimatedVisibility(
                visible = !tasksCollapsed,
                enter = expandVertically(tween(sectionAnimDuration)) + fadeIn(tween(sectionAnimDuration)),
                exit = shrinkVertically(tween(sectionAnimDuration)) + fadeOut(tween(sectionAnimDuration)),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    listOf(
                        Triple("today", "今天", IcToday),
                        Triple("week", "未来 7 天", IcWeek7),
                        Triple("plan", "计划", IcPlan),
                        Triple("calendar", "日历", Icons.Filled.DateRange),
                        Triple("done", "已完成", IcDone),
                    ).forEach { (key, name, icon) ->
                        val isActive = if (key == "calendar") pane == "calendar" else pane == "tasks" && listKey == key
                        SidebarItem(
                            label = name,
                            icon = icon,
                            count = if (key == "done" || key == "calendar" || key == "plan") null else (smartCounts[key] ?: 0),
                            active = isActive,
                            kind = DomainKind.TASK,
                            onClick = { onSelect(key) },
                        )
                    }
                    SavedTaskViews.items.forEach { view ->
                        if (view.resolve(aliveProjects) != null) {
                            var menuOpen by remember(view.name) { mutableStateOf(false) }
                            Box {
                                Box(
                                    Modifier.pointerInput(view.name) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val ev = awaitPointerEvent()
                                                if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                                    menuOpen = true
                                                }
                                            }
                                        }
                                    },
                                ) {
                                    SidebarItem(
                                        label = view.name,
                                        icon = Icons.Filled.Search,
                                        count = null,
                                        active = pane == "tasks" && listKey == view.scope && activeSearchQuery == view.query,
                                        kind = DomainKind.TASK,
                                    ) {
                                        onSavedView(view)
                                    }
                                }
                                DesktopContextMenu(expanded = menuOpen, offset = DpOffset.Zero, onDismissRequest = { menuOpen = false }) {
                                    DesktopMenuItem("移除视图", Icons.Filled.Delete, color = Pal.dangerColor(dark)) {
                                        menuOpen = false
                                        SavedTaskViews.update(SavedTaskViews.items.filterNot { it.name == view.name })
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 合并后的单一「项目」分组：左侧箭头折叠 / 名称进全部项目总览 / 右侧 + 新建项目
            val projOverviewActive = isSidebarProjectsOverviewActive(pane, selectedProjectId)
            val projHeaderInteraction = remember { MutableInteractionSource() }
            val projHeaderHovered by projHeaderInteraction.collectIsHoveredAsState()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .height(32.dp)
                    .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                    .background(
                        when {
                            projOverviewActive -> Candy.soft(DomainKind.TASK, dark)
                            projHeaderHovered -> Pal.hoverSurfaceBg(dark)
                            else -> Color.Transparent
                        },
                    )
                    .hoverable(projHeaderInteraction)
                    .padding(horizontal = 2.dp),
            ) {
                Box(
                    Modifier.size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onToggleProjectsCollapsed() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (projectsCollapsed) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
                        if (projectsCollapsed) "展开项目" else "收起项目",
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.outline,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onSelect("projects") }
                        .padding(horizontal = 4.dp),
                ) {
                    Text(
                        "项目",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (projOverviewActive) Candy.ink(DomainKind.TASK, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (activeProjectCount > 0) {
                        Text(
                            activeProjectCount.toString(),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                DesktopTooltip("新建项目") {
                    IconButton(onClick = onCreateProject, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Filled.Add, "新建项目", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            AnimatedVisibility(
                visible = !projectsCollapsed,
                enter = expandVertically(tween(sectionAnimDuration)) + fadeIn(tween(sectionAnimDuration)),
                exit = shrinkVertically(tween(sectionAnimDuration)) + fadeOut(tween(sectionAnimDuration)),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    val projectRowHeightPx = with(density) { 32.dp.toPx() }
                    visibleProjects.forEach { p ->
                        key(p._id) {
                            val active = isSidebarProjectActive(pane, selectedProjectId, p._id)
                            val pInteraction = remember(p._id) { MutableInteractionSource() }
                            val pHovered by pInteraction.collectIsHoveredAsState()
                            val pDragging = draggingProjectId == p._id
                            var pMenuOpen by remember(p._id) { mutableStateOf(false) }
                            var pIconMenuOpen by remember(p._id) { mutableStateOf(false) }
                            var pMenuOffset by remember(p._id) { mutableStateOf(DpOffset(120.dp, 0.dp)) }
                            Box(Modifier.fillMaxWidth().zIndex(if (pDragging) 1f else 0f)) {
                                if (draggingProjectId != null && !pDragging && projectDragOffsetY != 0f) {
                                    val fromIdx = visibleProjects.indexOfFirst { it._id == draggingProjectId }
                                    val curIdx = visibleProjects.indexOfFirst { it._id == p._id }
                                    if (fromIdx >= 0 && curIdx >= 0 && projectRowHeightPx > 0f) {
                                        val delta = (projectDragOffsetY / projectRowHeightPx).roundToInt()
                                        val pinned = visibleProjects[fromIdx].pin != 0L
                                        val bucket = visibleProjects.indices.filter { (visibleProjects[it].pin != 0L) == pinned }
                                        val targetIdx = (fromIdx + delta).coerceIn(bucket.first(), bucket.last())
                                        if (targetIdx == curIdx && targetIdx != fromIdx) {
                                            Box(
                                                Modifier.fillMaxWidth()
                                                    .height(2.dp)
                                                    .align(if (targetIdx > fromIdx) Alignment.BottomCenter else Alignment.TopCenter)
                                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(1.dp)),
                                            )
                                        }
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .height(32.dp)
                                        .offset { IntOffset(0, if (pDragging) projectDragOffsetY.roundToInt() else 0) }
                                        .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                                        .background(
                                            when {
                                                active -> Pal.selectedBgColor(dark)
                                                pHovered || pDragging -> Pal.hoverSurfaceBg(dark)
                                                else -> Color.Transparent
                                            },
                                        )
                                        .hoverable(pInteraction)
                                        .pointerInput(p._id) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                                        val pos = ev.changes.firstOrNull()?.position
                                                        if (pos != null) pMenuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - 32.dp) }
                                                        pMenuOpen = true
                                                    }
                                                }
                                            }
                                        }
                                        .pointerInput(p._id) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = {
                                                    draggingProjectId = p._id
                                                    projectDragOffsetY = 0f
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    projectDragOffsetY += dragAmount.y
                                                },
                                                onDragEnd = {
                                                    val currentVisible = latestVisibleProjects.value
                                                    val currentActive = latestActiveProjects.value
                                                    val from = currentVisible.indexOfFirst { it._id == p._id }
                                                    if (from >= 0 && projectRowHeightPx > 0f) {
                                                        val delta = (projectDragOffsetY / projectRowHeightPx).roundToInt()
                                                        val pinned = currentVisible[from].pin != 0L
                                                        val bucket = currentVisible.indices.filter { (currentVisible[it].pin != 0L) == pinned }
                                                        val target = (from + delta).coerceIn(bucket.first(), bucket.last())
                                                        if (target != from) {
                                                            val reordered = currentVisible.toMutableList().apply {
                                                                add(target, removeAt(from))
                                                            }
                                                            val remainder = currentActive.filterNot { item ->
                                                                reordered.any { it._id == item._id }
                                                            }
                                                            val fullOrder = reordered + remainder
                                                            ProjectActions.reorderProjects(
                                                                db,
                                                                fullOrder.map { it._id },
                                                                System.currentTimeMillis(),
                                                            )
                                                            DesktopApp.bump()
                                                        }
                                                    }
                                                    draggingProjectId = null
                                                    projectDragOffsetY = 0f
                                                },
                                                onDragCancel = {
                                                    draggingProjectId = null
                                                    projectDragOffsetY = 0f
                                                },
                                            )
                                        }
                                        .clickable { onSelectProject(p._id) }
                                        .padding(start = 24.dp, end = 6.dp),
                                ) {
                                    Box(Modifier.size(7.dp).clip(CircleShape).background(projectTint(p, dark)))
                                    Spacer(Modifier.width(8.dp))
                                    Box(Modifier.weight(1f)) {
                                        DesktopTooltip(p.title) {
                                            Text(
                                                p.title,
                                                fontSize = 13.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (active) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                    if (p.pin != 0L && !pHovered && !pMenuOpen && !pIconMenuOpen) {
                                        Icon(IcPushPin, "置顶", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.outline)
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    val openCnt = openTaskCountByProject[p._id] ?: 0
                                    if (openCnt > 0 && !pHovered && !pMenuOpen && !pIconMenuOpen) {
                                        Text(
                                            openCnt.toString(),
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                    if (pHovered || pMenuOpen || pIconMenuOpen) {
                                        Box {
                                            IconButton(onClick = { pIconMenuOpen = true }, modifier = Modifier.size(20.dp)) {
                                                Icon(Icons.Filled.MoreVert, "项目菜单", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                                            }
                                            DesktopContextMenu(expanded = pIconMenuOpen, offset = DpOffset(0.dp, 0.dp), onDismissRequest = { pIconMenuOpen = false }) {
                                                DesktopMenuItem(
                                                    label = if (p.pin == 0L) "置顶" else "取消置顶",
                                                    icon = IcPushPin,
                                                    onClick = {
                                                        pIconMenuOpen = false
                                                        ProjectActions.setProjectPin(db, p._id, if (p.pin == 0L) 1L else 0L, System.currentTimeMillis())
                                                        DesktopApp.bump()
                                                    },
                                                )
                                                DesktopMenuItem("上移", Icons.Filled.KeyboardArrowUp, onClick = {
                                                    pIconMenuOpen = false
                                                    ProjectActions.moveProject(db, p._id, true, System.currentTimeMillis())
                                                    DesktopApp.bump()
                                                })
                                                DesktopMenuItem("下移", Icons.Filled.KeyboardArrowDown, onClick = {
                                                    pIconMenuOpen = false
                                                    ProjectActions.moveProject(db, p._id, false, System.currentTimeMillis())
                                                    DesktopApp.bump()
                                                })
                                                DesktopMenuItem("编辑项目", Icons.Filled.Edit, onClick = { pIconMenuOpen = false; onEditProject(p) })
                                                DesktopMenuItem("归档项目", IcDone, onClick = { pIconMenuOpen = false; onArchiveProject(p) })
                                                DesktopMenuDivider()
                                                DesktopMenuItem("删除项目", Icons.Filled.Delete, color = Pal.dangerColor(dark), onClick = { pIconMenuOpen = false; onDeleteProject(p) })
                                            }
                                        }
                                    }
                                }
                                DesktopContextMenu(expanded = pMenuOpen, offset = pMenuOffset, onDismissRequest = { pMenuOpen = false }) {
                                    DesktopMenuItem(
                                        label = if (p.pin == 0L) "置顶" else "取消置顶",
                                        icon = IcPushPin,
                                        onClick = {
                                            pMenuOpen = false
                                            ProjectActions.setProjectPin(db, p._id, if (p.pin == 0L) 1L else 0L, System.currentTimeMillis())
                                            DesktopApp.bump()
                                        },
                                    )
                                    DesktopMenuItem("上移", Icons.Filled.KeyboardArrowUp, onClick = {
                                        pMenuOpen = false
                                        ProjectActions.moveProject(db, p._id, true, System.currentTimeMillis())
                                        DesktopApp.bump()
                                    })
                                    DesktopMenuItem("下移", Icons.Filled.KeyboardArrowDown, onClick = {
                                        pMenuOpen = false
                                        ProjectActions.moveProject(db, p._id, false, System.currentTimeMillis())
                                        DesktopApp.bump()
                                    })
                                    DesktopMenuItem("编辑项目", Icons.Filled.Edit, onClick = { pMenuOpen = false; onEditProject(p) })
                                    DesktopMenuItem("归档项目", IcDone, onClick = { pMenuOpen = false; onArchiveProject(p) })
                                    DesktopMenuDivider()
                                    DesktopMenuItem("删除项目", Icons.Filled.Delete, color = Pal.dangerColor(dark), onClick = { pMenuOpen = false; onDeleteProject(p) })
                                }
                            }
                        }
                    }
                    if (activeProjectsSorted.size > 8) {
                        val remaining = activeProjectsSorted.size - 8
                        Text(
                            if (projectsShowAll) "收起" else "展开剩余 ($remaining)",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                                .clickable { projectsShowAll = !projectsShowAll }
                                .padding(start = 24.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 合并为单一「习惯」一级入口（页内切换「今日 / 全部」）
            SidebarItem(
                label = "习惯",
                icon = IcHabit,
                count = habitPending,
                active = isSidebarHabitsActive(pane),
                kind = DomainKind.HABIT,
                onClick = { onSelect("habits") },
            )

            SidebarSectionLabel(
                text = "记事",
                kind = DomainKind.NOTE,
                dark = dark,
                collapsed = notesCollapsed,
                summaryCount = noteLists.size,
                addTooltip = "新建记事清单",
                onToggle = onToggleNotesCollapsed,
                onAdd = onNewList,
            )
            AnimatedVisibility(
                visible = !notesCollapsed,
                enter = expandVertically(tween(sectionAnimDuration)) + fadeIn(tween(sectionAnimDuration)),
                exit = shrinkVertically(tween(sectionAnimDuration)) + fadeOut(tween(sectionAnimDuration)),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    SidebarItem(
                        label = "全部记事",
                        icon = IcNote,
                        count = null,
                        active = pane == "notes" && listKey == "note:all",
                        kind = DomainKind.NOTE,
                        onClick = { onSelect("note:all") },
                    )
                    noteLists.forEachIndexed { idx, l ->
                        val active = pane == "notes" && listKey == "note:${l._id}"
                        val interaction = remember(l._id) { MutableInteractionSource() }
                        val hovered by interaction.collectIsHoveredAsState()
                        var menuOpen by remember(l._id) { mutableStateOf(false) }
                        var menuOffset by remember(l._id) { mutableStateOf(DpOffset(120.dp, 0.dp)) }

                        fun moveList(delta: Int) {
                            // 按 pin 分桶限制移动范围：置顶与未置顶之间绝不跨分界交换
                            val bucketIndices = noteLists.indices.filter { (noteLists[it].pin != 0L) == (l.pin != 0L) }
                            val posInBucket = bucketIndices.indexOf(idx)
                            val targetPos = posInBucket + delta
                            if (posInBucket < 0 || targetPos !in bucketIndices.indices) return
                            val targetIdx = bucketIndices[targetPos]
                            val reordered = noteLists.toMutableList()
                            val item = reordered.removeAt(idx)
                            reordered.add(targetIdx, item)
                            val now = System.currentTimeMillis()
                            // 仅重排同桶内 sort，避免污染另一分桶
                            val bucket = reordered.filter { (it.pin != 0L) == (l.pin != 0L) }
                            bucket.forEachIndexed { i, itemList ->
                                db.yiqi.listsQueries.setListSort(i.toLong(), now, itemList._id)
                            }
                            DesktopApp.bump()
                        }
                        val listBucketIndices = noteLists.indices.filter { (noteLists[it].pin != 0L) == (l.pin != 0L) }
                        val canMoveListUp = idx > (listBucketIndices.firstOrNull() ?: idx)
                        val canMoveListDown = idx < (listBucketIndices.lastOrNull() ?: idx)

                        Box(Modifier.fillMaxWidth()) {
                            var iconMenuOpen by remember(l._id) { mutableStateOf(false) }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .height(32.dp).revealSelection(active)
                                    .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                                    .background(
                                        when {
                                            active -> Candy.soft(DomainKind.NOTE, dark)
                                            hovered -> Pal.hoverSurfaceBg(dark)
                                            else -> Color.Transparent
                                        },
                                    )
                                    .hoverable(interaction)
                                    .pointerInput(l._id) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val ev = awaitPointerEvent()
                                                if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                                    val pos = ev.changes.firstOrNull()?.position
                                                    if (pos != null) {
                                                        menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - 32.dp) }
                                                    }
                                                    menuOpen = true
                                                }
                                            }
                                        }
                                    }
                                    .clickable { onSelect("note:${l._id}") }
                                    .padding(start = 10.dp, end = 4.dp),
                            ) {
                                Icon(
                                    listIcon(l.icon), null,
                                    modifier = Modifier.size(16.dp),
                                    tint = Pal.paint(Color(l.color.toInt()), dark),
                                )
                                Spacer(Modifier.width(9.dp))
                                Box(Modifier.weight(1f)) {
                                    DesktopTooltip(l.name) {
                                        Text(
                                            l.name,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (active) Candy.ink(DomainKind.NOTE, dark) else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                                if (l.pin != 0L && !hovered && !menuOpen && !iconMenuOpen) {
                                    Icon(IcPushPin, "置顶", modifier = Modifier.size(12.dp).padding(end = 2.dp), tint = MaterialTheme.colorScheme.outline)
                                }
                                if (hovered || menuOpen || iconMenuOpen) {
                                    Box {
                                        DesktopTooltip("清单菜单") {
                                            IconButton(
                                                onClick = { iconMenuOpen = true },
                                                modifier = Modifier.size(20.dp),
                                            ) {
                                                Icon(Icons.Filled.MoreVert, "清单菜单", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                                            }
                                        }
                                        DesktopContextMenu(expanded = iconMenuOpen, offset = DpOffset(0.dp, 0.dp), onDismissRequest = { iconMenuOpen = false }) {
                                            DesktopMenuItem(
                                                label = if (l.pin == 0L) "置顶" else "取消置顶",
                                                icon = IcPushPin,
                                                onClick = {
                                                    iconMenuOpen = false
                                                    db.yiqi.listsQueries.setListPin(if (l.pin == 0L) 1L else 0L, System.currentTimeMillis(), l._id)
                                                    DesktopApp.bump()
                                                },
                                            )
                                            if (canMoveListUp) {
                                                DesktopMenuItem(label = "上移", icon = Icons.Filled.KeyboardArrowUp, onClick = { iconMenuOpen = false; moveList(-1) })
                                            }
                                            if (canMoveListDown) {
                                                DesktopMenuItem(label = "下移", icon = Icons.Filled.KeyboardArrowDown, onClick = { iconMenuOpen = false; moveList(1) })
                                            }
                                            DesktopMenuItem(label = "样式（颜色与图标）", icon = listIcon(l.icon), onClick = { iconMenuOpen = false; onStyleList(l) })
                                            DesktopMenuItem(label = "重命名", icon = Icons.Filled.Edit, onClick = { iconMenuOpen = false; onRenameList(l) })
                                            DesktopMenuDivider()
                                            DesktopMenuItem(label = "删除清单", icon = Icons.Filled.Delete, color = Pal.dangerColor(dark), onClick = { iconMenuOpen = false; onDeleteList(l) })
                                        }
                                    }
                                }
                            }
                            DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
                                DesktopMenuItem(
                                    label = if (l.pin == 0L) "置顶" else "取消置顶",
                                    icon = IcPushPin,
                                    onClick = {
                                        menuOpen = false
                                        db.yiqi.listsQueries.setListPin(if (l.pin == 0L) 1L else 0L, System.currentTimeMillis(), l._id)
                                        DesktopApp.bump()
                                    },
                                )
                                if (canMoveListUp) {
                                    DesktopMenuItem(label = "上移", icon = Icons.Filled.KeyboardArrowUp, onClick = { menuOpen = false; moveList(-1) })
                                }
                                if (canMoveListDown) {
                                    DesktopMenuItem(label = "下移", icon = Icons.Filled.KeyboardArrowDown, onClick = { menuOpen = false; moveList(1) })
                                }
                                DesktopMenuItem(label = "样式（颜色与图标）", icon = listIcon(l.icon), onClick = { menuOpen = false; onStyleList(l) })
                                DesktopMenuItem(label = "重命名", icon = Icons.Filled.Edit, onClick = { menuOpen = false; onRenameList(l) })
                                DesktopMenuDivider()
                                DesktopMenuItem(label = "删除清单", icon = Icons.Filled.Delete, color = Pal.dangerColor(dark), onClick = { menuOpen = false; onDeleteList(l) })
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        val trashActive = pane == "trash"
        val trashInteraction = remember { MutableInteractionSource() }
        val trashHovered by trashInteraction.collectIsHoveredAsState()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .height(32.dp)
                .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                .background(
                    when {
                        trashActive -> Pal.selectedBgColor(dark)
                        trashHovered -> Pal.hoverSurfaceBg(dark)
                        else -> Color.Transparent
                    },
                )
                .hoverable(trashInteraction)
                .clickable(onClick = onTrash)
                .padding(horizontal = 8.dp),
        ) {
            Icon(
                Icons.Filled.Delete, null,
                modifier = Modifier.size(15.dp),
                tint = if (trashActive) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.outline,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "回收站",
                fontSize = 13.sp,
                color = if (trashActive) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
            color = Pal.hairlineDivider(MaterialTheme.colorScheme),
        )

        // 单行轻量底栏：同步状态 + 设置按钮（移除厚边框卡片与重复小栖）
        val syncTooltip = when {
            autoSyncError != null -> "同步失败：$autoSyncError\n点击打开账号与同步设置"
            session == null -> "当前为本地离线模式，点击配置账号同步"
            else -> "点击打开账号与同步设置"
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 2.dp),
        ) {
            val syncRowInteraction = remember { MutableInteractionSource() }
            val syncRowHovered by syncRowInteraction.collectIsHoveredAsState()
            DesktopTooltip(syncTooltip) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                        .background(
                            when {
                                autoSyncError != null -> Pal.dangerColor(dark).copy(alpha = if (dark) 0.22f else 0.10f)
                                syncRowHovered -> Pal.hoverSurfaceBg(dark)
                                else -> Color.Transparent
                            },
                        )
                        .hoverable(syncRowInteraction)
                        .clickable(onClick = onOpenSyncSettings)
                        .padding(horizontal = 6.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        syncLabel,
                        fontSize = 12.sp,
                        fontWeight = if (autoSyncError != null) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (autoSyncError != null) Pal.dangerColor(dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            val settingsActive = pane == "settings"
            val settingsInteraction = remember { MutableInteractionSource() }
            val settingsHovered by settingsInteraction.collectIsHoveredAsState()
            Text(
                "设置",
                fontSize = 12.sp,
                fontWeight = if (settingsActive) FontWeight.SemiBold else FontWeight.Medium,
                color = if (settingsActive) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                    .background(
                        when {
                            settingsActive -> Pal.selectedBgColor(dark)
                            settingsHovered -> Pal.hoverSurfaceBg(dark)
                            else -> Color.Transparent
                        },
                    )
                    .hoverable(settingsInteraction)
                    .clickable(onClick = onSettings)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SidebarSectionLabel(
    text: String,
    kind: DomainKind,
    dark: Boolean,
    collapsed: Boolean,
    summaryCount: Int = 0,
    addTooltip: String = "新建",
    onToggle: () -> Unit,
    onAdd: (() -> Unit)? = null,
) {
    val labelInteraction = remember { MutableInteractionSource() }
    val labelHovered by labelInteraction.collectIsHoveredAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(DesignTokens.listRowRadius))
            .background(if (labelHovered) Pal.hoverSurfaceBg(dark) else Color.Transparent)
            .hoverable(labelInteraction)
            .clickable(onClick = onToggle)
            .padding(start = 2.dp, end = 2.dp),
    ) {
        Icon(
            if (collapsed) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
            if (collapsed) "展开$text" else "收起$text",
            modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (collapsed && summaryCount > 0) {
            Text(
                summaryCount.toString(),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
        if (onAdd != null) {
            DesktopTooltip(addTooltip) {
                IconButton(onClick = onAdd, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Filled.Add, addTooltip, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Modifier.revealSelection(active: Boolean): Modifier {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) {
        if (active) requester.bringIntoView()
    }
    return bringIntoViewRequester(requester)
}

@Composable
private fun SidebarRailItem(
    label: String,
    icon: ImageVector,
    count: Int?,
    active: Boolean,
    kind: DomainKind,
    iconTintOverride: Color? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val dark = MaterialTheme.colorScheme.background.luminanceTone() < 0.3f
    val tooltip = if (count != null && count > 0) "$label ($count)" else label
    DesktopTooltip(tooltip) {
        Box(
            modifier = Modifier.width(40.dp).height(34.dp).revealSelection(active)
                .clip(RoundedCornerShape(DesignTokens.button))
                .background(
                    when {
                        active -> Candy.soft(kind, dark)
                        hovered -> Pal.hoverSurfaceBg(dark)
                        else -> Color.Transparent
                    },
                )
                .hoverable(interaction)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                label,
                modifier = Modifier.size(18.dp),
                tint = iconTintOverride ?: if (active) Candy.ink(kind, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (count != null && count > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .padding(1.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Candy.badgeBg(kind, dark))
                        .padding(horizontal = 4.dp, vertical = 0.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (count > 99) "99" else count.toString(),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Candy.badgeInk(kind, dark),
                    )
                }
            }
        }
    }
}

@Composable
private fun SidebarItem(
    label: String,
    icon: ImageVector,
    count: Int?,
    active: Boolean,
    kind: DomainKind,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val dark = MaterialTheme.colorScheme.background.luminanceTone() < 0.3f
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .height(34.dp).revealSelection(active)
            .clip(RoundedCornerShape(DesignTokens.listRowRadius))
            .background(
                when {
                    active -> Candy.soft(kind, dark)
                    hovered -> Pal.hoverSurfaceBg(dark)
                    else -> Color.Transparent
                },
            )
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        Icon(
            icon,
            null,
            modifier = Modifier.size(16.dp),
            tint = if (active) Candy.ink(kind, dark) else Candy.iconTint(kind, dark),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            label,
            fontSize = 13.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) Candy.ink(kind, dark) else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // 数量为 0 时不显示数字；正常计数降为轻量文字避免焦虑
        if (count != null && count > 0) {
            Text(
                count.toString(),
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) Candy.ink(kind, dark) else MaterialTheme.colorScheme.outline,
            )
        }
    }
}

private fun Color.luminanceTone(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
