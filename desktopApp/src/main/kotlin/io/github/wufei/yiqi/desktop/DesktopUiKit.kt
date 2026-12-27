@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocal
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.awt.SwingDialog
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener

/**
 * 当前主窗口是否可见（未缩进托盘）：
 * 供小栖等常驻无限动画在窗口隐藏时自动暂停，降低后台空转 CPU 与笔记本耗电。
 */
val LocalWindowVisible: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { true }

/**
 * 统一 Enter 提交守卫：
 * - 仅 KeyDown 且 exactly Enter；
 * - 中文输入法组合态（composition != null）绝不提交，把按键交还给 IME 确认候选；
 * - Ctrl / Alt / Shift / Meta 修饰键与按键自动重复均不提交。
 */
fun shouldCommitOnEnter(
    key: Key,
    type: KeyEventType,
    isCtrl: Boolean,
    isAlt: Boolean,
    isShift: Boolean,
    isMeta: Boolean,
    hasComposition: Boolean,
    isRepeat: Boolean = false,
    allowShiftNewline: Boolean = false,
): Boolean {
    if (type != KeyEventType.KeyDown || key != Key.Enter) return false
    if (isCtrl || isAlt || isMeta || isShift) return false
    if (hasComposition || isRepeat) return false
    return true
}

/** 组合输入态或 AWT 输入法未定义动作键时，把 Enter 留给 IME。 */
fun KeyEvent.imeComposing(composition: TextRange?): Boolean {
    if (composition != null) return true
    val awt = nativeKeyEvent
    if (awt is java.awt.event.KeyEvent) {
        return awt.isActionKey && awt.keyCode == java.awt.event.KeyEvent.VK_UNDEFINED
    }
    return false
}

fun KeyEvent.shouldCommitOnEnter(
    composition: TextRange?,
    isRepeat: Boolean = false,
    allowShiftNewline: Boolean = false,
): Boolean = shouldCommitOnEnter(
    key = key,
    type = type,
    isCtrl = isCtrlPressed,
    isAlt = isAltPressed,
    isShift = isShiftPressed,
    isMeta = isMetaPressed,
    hasComposition = imeComposing(composition),
    isRepeat = isRepeat,
    allowShiftNewline = allowShiftNewline,
)

/** 快速提交节流锁：同一时间窗口内的重复 Enter / 双击只放行一次。 */
class SubmitThrottle(private val minIntervalMs: Long = 250L) {
    private var lastSubmitAt: Long? = null
    var lastText: String? = null
        private set

    /** 返回 true 表示本次提交被放行并记录时间戳；窗口内的重复提交返回 false。 */
    fun tryAcquire(text: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val last = lastSubmitAt
        if (last != null && nowMillis >= last && nowMillis - last < minIntervalMs) return false
        lastSubmitAt = nowMillis
        lastText = text
        return true
    }

    fun trySubmit(text: String, nowMillis: Long = System.currentTimeMillis()): Boolean =
        tryAcquire(text, nowMillis)

    fun reset() {
        lastSubmitAt = null
        lastText = null
    }
}

/** 桌面端可见垂直滚动条（适配 ScrollState）。 */
@Composable
fun BoxScope.DesktopVerticalScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    val style = defaultScrollbarStyle().copy(
        unhoverColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f),
        hoverColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.58f),
        thickness = 6.dp,
    )
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        style = style,
        modifier = modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
    )
}

/** 桌面端可见垂直滚动条（适配 LazyListState）。 */
@Composable
fun BoxScope.DesktopVerticalScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val style = defaultScrollbarStyle().copy(
        unhoverColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f),
        hoverColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.58f),
        thickness = 6.dp,
    )
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(listState),
        style = style,
        modifier = modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
    )
}

/**
 * 瀑布流（LazyVerticalStaggeredGrid）没有官方 scrollbar 适配器；
 * 这里按可见卡片的平均高度估算内容高度，保证可拖拽定位。
 */
@Composable
fun BoxScope.DesktopVerticalScrollbar(
    gridState: LazyStaggeredGridState,
    lanes: Int,
    modifier: Modifier = Modifier,
) {
    val safeLanes = lanes.coerceAtLeast(1)
    val style = defaultScrollbarStyle().copy(
        unhoverColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f),
        hoverColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.58f),
        thickness = 6.dp,
    )
    val adapter = remember(gridState, safeLanes) {
        object : androidx.compose.foundation.v2.ScrollbarAdapter {
            private fun averageItemHeight(): Double {
                val info = gridState.layoutInfo
                val visible = info.visibleItemsInfo
                if (visible.isEmpty()) return 1.0
                return visible.sumOf { it.size.height + info.mainAxisItemSpacing }.toDouble() /
                    visible.size.toDouble()
            }

            private fun contentHeight(): Double {
                val info = gridState.layoutInfo
                val rows = ((info.totalItemsCount + safeLanes - 1) / safeLanes).coerceAtLeast(1)
                return rows * averageItemHeight() + info.beforeContentPadding + info.afterContentPadding
            }

            override val scrollOffset: Double
                get() = (gridState.firstVisibleItemIndex / safeLanes) * averageItemHeight() +
                    gridState.firstVisibleItemScrollOffset

            override val contentSize: Double
                get() = contentHeight()

            override val viewportSize: Double
                get() {
                    val info = gridState.layoutInfo
                    return (info.viewportEndOffset - info.viewportStartOffset).toDouble().coerceAtLeast(1.0)
                }

            override suspend fun scrollTo(scrollOffset: Double) {
                val info = gridState.layoutInfo
                if (info.totalItemsCount <= 0) return
                val avg = averageItemHeight().coerceAtLeast(1.0)
                val target = scrollOffset.coerceIn(0.0, (contentSize - viewportSize).coerceAtLeast(0.0))
                val row = (target / avg).toInt()
                val index = (row * safeLanes).coerceIn(0, info.totalItemsCount - 1)
                gridState.scrollToItem(index, (target - row * avg).toInt())
            }
        }
    }
    VerticalScrollbar(
        adapter = adapter,
        style = style,
        modifier = modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
    )
}

/** 桌面端悬停提示：IconButton 的 contentDescription 不会自动显示为 Tooltip。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DesktopTooltip(
    text: String,
    shortcut: String? = null,
    content: @Composable () -> Unit,
) {
    var dismissed by remember { mutableStateOf(false) }
    TooltipArea(
        modifier = Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    when (awaitPointerEvent(PointerEventPass.Initial).type) {
                        PointerEventType.Press -> dismissed = true
                        PointerEventType.Move -> if (dismissed) dismissed = false
                    }
                }
            }
        },
        tooltip = {
            if (!dismissed) Surface(
                shape = RoundedCornerShape(DesignTokens.chip),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
            ) {
                Text(
                    if (shortcut.isNullOrBlank()) text else "$text  ·  $shortcut",
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
        },
        delayMillis = 500,
        content = content,
    )
}

/** Windows 风格轻量搜索栏（36dp 高度，默认浅底色无重边框，仅聚焦时展示清晰焦点边框）。 */
@Composable
fun DesktopSearchBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val dark = MaterialTheme.colorScheme.background.red < 0.3f
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = modifier.height(36.dp).hoverable(interaction),
        shape = RoundedCornerShape(DesignTokens.button),
        color = when {
            focused -> MaterialTheme.colorScheme.surface
            hovered -> Pal.hoverSurfaceBg(dark)
            else -> Pal.subtleSurfaceBg(dark)
        },
        border = if (focused) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        ) {
            Icon(
                Icons.Filled.Search,
                null,
                Modifier.size(16.dp),
                tint = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(placeholder, fontSize = 13.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { focused = it.hasFocus }.trackTextFocus(),
                )
            }
            if (value.isNotEmpty()) {
                DesktopTooltip("清空搜索") {
                    IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Filled.Close, "清空", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

/** Windows 11 风格紧凑右键菜单：在鼠标点击坐标弹出，圆角描边 + 悬停高亮。 */
@Composable
fun DesktopContextMenu(
    expanded: Boolean,
    offset: DpOffset,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        shape = RoundedCornerShape(DesignTokens.card),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier.widthIn(min = 152.dp).padding(vertical = 2.dp, horizontal = 4.dp),
            content = content,
        )
    }
}

@Composable
fun DesktopMenuItem(
    label: String,
    icon: ImageVector? = null,
    color: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(DesignTokens.chip))
            .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, modifier = Modifier.size(15.dp), tint = color)
            Spacer(Modifier.width(8.dp))
        }
        Text(label, fontSize = 13.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun DesktopMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 4.dp, horizontal = 6.dp),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
    )
}

/** 返回鼠标所在显示器的有效工作区（扣除任务栏），多显示器下弹窗/浮条不跑回主屏。 */
internal fun activeMonitorWorkBounds(): Rectangle = runCatching {
    val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val pt = MouseInfo.getPointerInfo()?.location
    if (pt != null) {
        val dev = ge.screenDevices.firstOrNull { it.defaultConfiguration.bounds.contains(pt) }
        if (dev != null) {
            val gc = dev.defaultConfiguration
            val b = gc.bounds
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
            return Rectangle(
                b.x + insets.left,
                b.y + insets.top,
                (b.width - insets.left - insets.right).coerceAtLeast(320),
                (b.height - insets.top - insets.bottom).coerceAtLeast(240),
            )
        }
    }
    ge.maximumWindowBounds
}.getOrDefault(Rectangle(0, 0, 1280, 720))

/**
 * 自绘 Windows 11 风格右下角柔彩 Toast 浮窗（彻底替代丑陋的 dorkbox Notify）：
 * 无边框透明圆角 + 小栖图标 + 跟随主题与强调色 + 支持直接「完成 / 5分钟后 / 关闭」，不抢焦点。
 */
@Composable
fun DesktopToastWindow(
    alert: ReminderAlert,
    dark: Boolean,
    seedColor: Color = Pal.accent,
) {
    // 18 秒后自动收起（避免长期挡住屏幕角落）
    LaunchedEffect(alert) {
        delay(18_000)
        DesktopApp.dismissActiveToast()
    }
    val toastWidth = 384
    val toastHeight = if (alert.isSummary) 172 else 160
    val pos = remember(alert) {
        runCatching {
            val bounds = activeMonitorWorkBounds()
            WindowPosition((bounds.x + bounds.width - toastWidth - 18).dp, (bounds.y + bounds.height - toastHeight - 18).dp)
        }.getOrDefault(WindowPosition.Aligned(Alignment.BottomEnd))
    }
    SwingDialog(
        onCloseRequest = { DesktopApp.dismissActiveToast() },
        state = rememberDialogState(
            width = toastWidth.dp,
            height = toastHeight.dp,
            position = pos,
        ),
        title = "意栖提醒",
        decoration = WindowDecoration.Undecorated(),
        transparent = true,
        resizable = false,
        focusable = false,
        init = {
            it.type = AwtWindow.Type.UTILITY
            it.isAlwaysOnTop = true
        },
    ) {
        MaterialTheme(colorScheme = Pal.colorScheme(dark, seedColor)) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(6.dp),
                shape = RoundedCornerShape(DesignTokens.panel),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                shadowElevation = 10.dp,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
                ) {
                    YiqiMascot(mood = MascotMood.ALARM, size = 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when {
                                    alert.isSummary -> "意栖 · 错过提醒"
                                    alert.isTest -> "意栖 · 提醒测试"
                                    alert.isHabit -> "意栖 · 习惯提醒"
                                    else -> "意栖 · 待办提醒"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            DesktopTooltip("关闭提醒") {
                                IconButton(onClick = { DesktopApp.dismissActiveToast() }, modifier = Modifier.size(22.dp)) {
                                    Icon(Icons.Filled.Close, "关闭", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                        Text(
                            alert.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = if (alert.isSummary) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            when {
                                alert.isSummary -> {
                                    TextButton(onClick = { DesktopApp.dismissActiveToast() }) {
                                        Text("知道了", fontSize = 12.sp)
                                    }
                                }
                                alert.isTest -> {
                                    Text("点击右上角或 18 秒后自动收起", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                }
                                alert.isHabit -> {
                                    TextButton(onClick = { DesktopApp.checkInActiveHabitToast() }) {
                                        Text("打卡 +1", fontSize = 12.sp)
                                    }
                                    TextButton(onClick = { DesktopApp.dismissActiveToast() }) {
                                        Text("知道了", fontSize = 12.sp)
                                    }
                                }
                                else -> {
                                    TextButton(onClick = { DesktopApp.completeActiveToast() }) {
                                        Text("完成", fontSize = 12.sp)
                                    }
                                    TextButton(onClick = { DesktopApp.snoozeActiveToast(5) }) {
                                        Text("5分钟后", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 全局热键（默认 Ctrl+Alt+Y）唤起的独立置顶轻量速记浮条：
 * 无边框透明圆角，居中偏上浮现，不拉起整个大主窗；
 * 支持 Enter 秒记到「想法（无日期待办）」自动收起、Shift+Enter 换行、Ctrl+V 粘贴截图/文件、Esc 取消并清理暂存附件。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopQuickCaptureWindow(
    seq: Long,
    dark: Boolean,
    onOpenMainWindow: () -> Unit,
    onClose: () -> Unit,
) {
    var input by remember { mutableStateOf(TextFieldValue("")) }
    var captureMode by remember { mutableStateOf(QuickCaptureMode.IDEA) }
    var pendingAttachments by remember { mutableStateOf<List<StagedDesktopMedia>>(emptyList()) }
    var pasteHint by remember { mutableStateOf("") }
    var confirmOpenMainDiscard by remember { mutableStateOf(false) }
    val audioRecorder = remember { WindowsAudioRecorder() }
    val focusRequester = remember { FocusRequester() }
    val submitThrottle = remember { SubmitThrottle(260L) }
    val scope = rememberCoroutineScope()
    val attachScroll = rememberScrollState()

    val isTaskMode = captureMode == QuickCaptureMode.TASK
    val taskPreview = remember(input.text, seq, captureMode) {
        if (isTaskMode) parseQuickCaptureTask(input.text, System.currentTimeMillis(), desktopZone) else null
    }
    val hasExtraRow = if (isTaskMode) {
        taskPreview != null || pendingAttachments.isNotEmpty() || audioRecorder.recording
    } else {
        pendingAttachments.isNotEmpty() || pasteHint.isNotBlank() || audioRecorder.recording
    }
    val barWidth = 568
    val barHeight = when {
        isTaskMode && taskPreview != null && pendingAttachments.isNotEmpty() -> 352
        hasExtraRow -> 332
        else -> 260
    }
    val pos = remember(seq) {
        runCatching {
            val bounds = activeMonitorWorkBounds()
            val x = bounds.x + (bounds.width - barWidth) / 2
            val y = bounds.y + ((bounds.height - 332) * 0.24).toInt().coerceAtLeast(36)
            WindowPosition(x.dp, y.dp)
        }.getOrDefault(WindowPosition.Aligned(Alignment.TopCenter))
    }
    val windowState = rememberWindowState(
        width = barWidth.dp,
        height = barHeight.dp,
        position = pos,
    )
    LaunchedEffect(barHeight) {
        windowState.size = androidx.compose.ui.unit.DpSize(barWidth.dp, barHeight.dp)
    }

    fun cleanupStaged() {
        audioRecorder.cancel()
        pendingAttachments.forEach { m ->
            runCatching { DesktopApp.mediaDir.resolve(m.path).delete() }
            WindowsMedia.evictMediaCache(m.path)
        }
        pendingAttachments = emptyList()
        pasteHint = ""
    }

    fun closeWithCleanup() {
        confirmOpenMainDiscard = false
        cleanupStaged()
        input = TextFieldValue("")
        onClose()
    }

    fun insertClipboardText(text: String) {
        val cur = input.text
        val start = input.selection.min.coerceIn(0, cur.length)
        val end = input.selection.max.coerceIn(start, cur.length)
        val next = cur.substring(0, start) + text + cur.substring(end)
        val cursor = start + text.length
        input = TextFieldValue(next, TextRange(cursor))
    }

    fun pasteMedia() {
        scope.launch(Dispatchers.Swing) {
            val imported = withContext(Dispatchers.IO) { WindowsMedia.importClipboardMediaWithMeta() }
            if (imported.isNotEmpty()) {
                pendingAttachments = pendingAttachments + imported
                pasteHint = "已粘贴 ${pendingAttachments.size} 个附件"
            }
        }
    }

    fun stopRecordingToPending() {
        val take = audioRecorder.stop(save = true)
        if (take != null) {
            pendingAttachments = pendingAttachments + StagedDesktopMedia(
                path = take.relPath,
                mime = "audio/wav",
                size = take.size,
                duration = take.durationMs,
                sha256 = take.sha256,
            )
            pasteHint = "已录制语音 ${WindowsAudio.formatAudioTime(take.durationMs)}"
        } else if (audioRecorder.errorHint.isNotBlank()) {
            pasteHint = audioRecorder.errorHint
        }
    }

    fun submitAndClose() {
        val now = System.currentTimeMillis()
        if (isTaskMode) {
            val preview = parseQuickCaptureTask(input.text, now, desktopZone) ?: return
            if (!submitThrottle.tryAcquire(input.text.trim(), now)) return
            input = TextFieldValue("")
            scope.launch(Dispatchers.Swing) {
                withContext(Dispatchers.IO) {
                    saveQuickCaptureTask(DesktopApp.db, preview, now)
                }
                DesktopApp.bump()
                DesktopPetController.showBubble("已创建待办：${preview.title}", 2400L)
                DesktopApp.postQuickCaptureNotice("已创建待办「${preview.title}」· ${preview.summaryLabel}")
                onClose()
            }
            return
        }
        if (audioRecorder.recording) {
            stopRecordingToPending()
        }
        val text = input.text.trim()
        if (text.isEmpty() && pendingAttachments.isEmpty()) return
        if (!submitThrottle.tryAcquire(text, now)) return
        val stagedSnapshot = pendingAttachments.toList()
        pendingAttachments = emptyList()
        pasteHint = ""
        input = TextFieldValue("")
        scope.launch(Dispatchers.Swing) {
            withContext(Dispatchers.IO) {
                val toSave = stagedSnapshot.map { m ->
                    val file = DesktopApp.mediaDir.resolve(m.path)
                    val size = if (m.size > 0L) m.size else file.takeIf { it.isFile }?.length() ?: 0L
                    val hash = m.sha256.ifBlank { runCatching { NoteUtils.sha256(file) }.getOrDefault("") }
                    IdeaActions.IdeaAttachmentInput(
                        path = m.path,
                        mime = m.mime,
                        size = size,
                        duration = m.duration,
                        sha256 = hash,
                    )
                }
                IdeaActions.createIdea(DesktopApp.db, text, toSave, now)
            }
            DesktopApp.bump()
            DesktopApp.postQuickCaptureNotice("已记录想法")
            onClose()
        }
    }

    DisposableEffect(Unit) {
        onDispose { cleanupStaged() }
    }

    Window(
        onCloseRequest = ::closeWithCleanup,
        title = if (isTaskMode) "意栖 · 快速建待办" else "意栖 · 快速记想法",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        state = windowState,
        onPreviewKeyEvent = { ev ->
            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape && !ev.imeComposing(input.composition)) {
                closeWithCleanup()
                true
            } else false
        },
    ) {
        LaunchedEffect(seq, window) {
            bringToFront(window)
            delay(40)
            runCatching { focusRequester.requestFocus() }
        }
        MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
            Surface(
                modifier = Modifier.fillMaxSize().padding(8.dp),
                shape = RoundedCornerShape(DesignTokens.panel),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                shadowElevation = 12.dp,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // 顶部紧凑状态栏
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        BrandIconTile(size = 22.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (isTaskMode) "意栖 · 快速建待办" else "意栖 · 快速记想法",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.width(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf(
                                QuickCaptureMode.IDEA to "想法",
                                QuickCaptureMode.TASK to "待办",
                            ).forEach { (mode, label) ->
                                val active = captureMode == mode
                                val kind = if (mode == QuickCaptureMode.IDEA) DomainKind.IDEA else DomainKind.TASK
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (active) Candy.soft(kind, dark) else Pal.subtleSurfaceBg(dark),
                                    border = if (active) BorderStroke(1.dp, Candy.ink(kind, dark).copy(alpha = 0.35f)) else null,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable {
                                            captureMode = mode
                                            runCatching { focusRequester.requestFocus() }
                                        },
                                ) {
                                    Text(
                                        label,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (active) Candy.ink(kind, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                if (input.text.isNotBlank() || pendingAttachments.isNotEmpty() || audioRecorder.recording) {
                                    confirmOpenMainDiscard = true
                                } else {
                                    cleanupStaged()
                                    onOpenMainWindow()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text("打开主窗", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                        DesktopTooltip("关闭速记", "Esc") {
                            IconButton(onClick = ::closeWithCleanup, modifier = Modifier.size(26.dp)) {
                                Icon(Icons.Filled.Close, "关闭", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }

                    // 多行速记输入框
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        shape = RoundedCornerShape(DesignTokens.card),
                        placeholder = {
                            Text(
                                if (isTaskMode) "例：明天 15:00 开会 !高（不写日期默认今天）"
                                else "闪念、灵感、截图随手记下来…",
                                fontSize = 13.5.sp,
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .heightIn(min = 72.dp)
                            .focusRequester(focusRequester)
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown) {
                                    when {
                                        ev.key == Key.Tab && !ev.isCtrlPressed && !ev.isAltPressed && !ev.isShiftPressed && !ev.imeComposing(input.composition) -> {
                                            captureMode = if (isTaskMode) QuickCaptureMode.IDEA else QuickCaptureMode.TASK
                                            true
                                        }
                                        ev.shouldCommitOnEnter(input.composition) -> {
                                            submitAndClose()
                                            true
                                        }
                                        !isTaskMode && ev.isCtrlPressed && ev.key == Key.V &&
                                            (WindowsMedia.hasClipboardMedia() || (ev.isShiftPressed && WindowsMedia.hasClipboardText())) -> {
                                            if (ev.isShiftPressed) {
                                                val text = WindowsMedia.readClipboardText()
                                                if (!text.isNullOrEmpty()) {
                                                    insertClipboardText(text)
                                                    true
                                                } else false
                                            } else if (WindowsMedia.preferClipboardText()) {
                                                WindowsMedia.readClipboardText()?.let(::insertClipboardText)
                                                true
                                            } else {
                                                pasteMedia()
                                                true
                                            }
                                        }
                                        ev.key == Key.Escape && !ev.imeComposing(input.composition) -> {
                                            closeWithCleanup()
                                            true
                                        }
                                        else -> false
                                    }
                                } else false
                            }.trackTextFocus(),
                        maxLines = 4,
                    )

                    // 待办模式：自然语言实时解析预览条
                    if (isTaskMode && taskPreview != null) {
                        val taskSoft = Candy.soft(DomainKind.TASK, dark)
                        val taskInk = Candy.ink(DomainKind.TASK, dark)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = taskSoft,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Filled.DateRange, null, tint = taskInk, modifier = Modifier.size(14.dp))
                                Text(
                                    taskPreview.summaryLabel,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = taskInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (taskPreview.title != input.text.trim()) {
                                    Text(
                                        "· 标题：${taskPreview.title}",
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                    if (isTaskMode && (pendingAttachments.isNotEmpty() || audioRecorder.recording)) {
                        Text(
                            "已有暂存附件（仅想法模式保存，切回想法可继续使用）",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // 粘贴附件胶囊行（仅想法模式展示）
                    if (!isTaskMode && (pendingAttachments.isNotEmpty() || pasteHint.isNotBlank())) {
                        Box(Modifier.fillMaxWidth().heightIn(max = 88.dp)) {
                        Column(Modifier.fillMaxSize().verticalScroll(attachScroll)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (pasteHint.isNotBlank() || pendingAttachments.isNotEmpty()) {
                                Text(
                                    pasteHint.ifBlank { "已附加 ${pendingAttachments.size} 个附件" },
                                    fontSize = 12.sp,
                                    color = if (audioRecorder.errorHint.isNotBlank() && pasteHint == audioRecorder.errorHint) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                )
                            }
                            pendingAttachments.forEach { m ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clip(RoundedCornerShape(7.dp))
                                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f))
                                        .padding(start = 7.dp, end = 3.dp, top = 2.dp, bottom = 2.dp),
                                ) {
                                    Text(
                                        m.path,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 140.dp),
                                    )
                                    DesktopTooltip("移除附件") {
                                        IconButton(
                                            onClick = {
                                                runCatching { DesktopApp.mediaDir.resolve(m.path).delete() }
                                                WindowsMedia.evictMediaCache(m.path)
                                                pendingAttachments = pendingAttachments.filterNot { it.path == m.path }
                                                pasteHint = if (pendingAttachments.isEmpty()) "" else "已附加 ${pendingAttachments.size} 个附件"
                                            },
                                            modifier = Modifier.size(16.dp),
                                        ) {
                                            Icon(Icons.Filled.Close, "移除附件", modifier = Modifier.size(11.dp))
                                        }
                                    }
                                }
                            }
                        }
                        }
                        DesktopVerticalScrollbar(attachScroll)
                        }
                    }

                    // 底部快捷键提示 + 语音按钮 + 记录按钮
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            when {
                                isTaskMode -> "Enter 创建待办 · Tab 切想法 · Esc 关闭"
                                audioRecorder.recording -> "正在录音 ${WindowsAudio.formatAudioTime(audioRecorder.elapsedMs)} · 点击麦克风完成"
                                else -> "Enter 记录 · Tab 切待办 · Shift+Enter 换行 · Ctrl+V 贴图"
                            },
                            fontSize = 12.sp,
                            color = if (!isTaskMode && audioRecorder.recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!isTaskMode) {
                            Spacer(Modifier.width(6.dp))
                            DesktopTooltip(if (audioRecorder.recording) "停止录音" else "开始语音记录") {
                                IconButton(
                                    onClick = {
                                        if (audioRecorder.recording) {
                                            stopRecordingToPending()
                                        } else {
                                            DesktopAudioPlayer.stop()
                                            if (!audioRecorder.start() && audioRecorder.errorHint.isNotBlank()) {
                                                pasteHint = audioRecorder.errorHint
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        IcMic,
                                        if (audioRecorder.recording) "停止录音" else "语音录音",
                                        modifier = Modifier.size(18.dp),
                                        tint = if (audioRecorder.recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            enabled = if (isTaskMode) input.text.isNotBlank() else (input.text.isNotBlank() || pendingAttachments.isNotEmpty() || audioRecorder.recording),
                            onClick = ::submitAndClose,
                            shape = RoundedCornerShape(DesignTokens.button),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text(if (isTaskMode) "创建待办" else "记录", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            if (confirmOpenMainDiscard) {
                AlertDialog(
                    onDismissRequest = { confirmOpenMainDiscard = false },
                    title = { Text("有未保存的速记") },
                    text = { Text("打开主窗口将丢弃当前输入的文字、附件或录音，是否继续？") },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmOpenMainDiscard = false
                            cleanupStaged()
                            input = TextFieldValue("")
                            onOpenMainWindow()
                        }) { Text("丢弃并打开", color = Pal.dangerColor(dark)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmOpenMainDiscard = false }) { Text("继续编辑") }
                    },
                )
            }
        }
    }
}

/**
 * 自绘 Windows 11 风格托盘右键浮层菜单（替代简陋的 AWT PopupMenu）：
 * 无任务栏图标、圆角描边 + 轻阴影 + 跟随深浅色，含「打开主窗口 / 快速记想法 / 立即同步 / 退出」，
 * 点击外部或按 Esc 即收起。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopTrayMenuWindow(
    anchor: TrayMenuAnchor,
    dark: Boolean,
) {
    val hotkeyLabel = DesktopApp.hotkeyStatus.value.spec.label()
    val session = remember(anchor) { DesktopApp.syncEngine.currentSession() }
    val petEnabled = DesktopPetController.enabled.value
    val menuW = 240
    val itemCount = if (session != null) 6 else 5
    // 行高 32 + 分隔线 9 + 行间距 2×N + 内外边距 16，另留少量余量防裁切
    val menuH = 16 + itemCount * 32 + 9 + itemCount * 2 + 6
    val pos = remember(anchor) {
        runCatching {
            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val screen = ge.screenDevices
                .map { it.defaultConfiguration.bounds }
                .firstOrNull { it.contains(anchor.x, anchor.y) }
                ?: ge.maximumWindowBounds
            val minX = screen.x + 8
            val maxX = (screen.x + screen.width - menuW - 8).coerceAtLeast(minX)
            val x = (anchor.x - menuW / 2).coerceIn(minX, maxX)
            val aboveY = anchor.y - menuH - 10
            val belowY = anchor.y + 10
            val minY = screen.y + 8
            val maxY = (screen.y + screen.height - menuH - 8).coerceAtLeast(minY)
            val y = (if (aboveY >= minY) aboveY else belowY).coerceIn(minY, maxY)
            WindowPosition(x.dp, y.dp)
        }.getOrDefault(WindowPosition((anchor.x - menuW / 2).dp, (anchor.y - menuH - 10).dp))
    }

    key(anchor.seq) {
        SwingDialog(
            onCloseRequest = { DesktopApp.dismissTrayMenu() },
            state = rememberDialogState(
                width = menuW.dp,
                height = menuH.dp,
                position = pos,
            ),
            title = "意栖托盘菜单",
            decoration = WindowDecoration.Undecorated(),
            transparent = true,
            resizable = false,
            focusable = true,
            init = {
                it.type = AwtWindow.Type.POPUP
                it.isAlwaysOnTop = true
            },
            onPreviewKeyEvent = { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                    DesktopApp.dismissTrayMenu()
                    true
                } else false
            },
        ) {
            val openedAt = remember { System.currentTimeMillis() }
            DisposableEffect(window) {
                var hadFocus = false
                val listener = object : WindowFocusListener {
                    override fun windowGainedFocus(e: WindowEvent?) {
                        hadFocus = true
                    }

                    override fun windowLostFocus(e: WindowEvent?) {
                        if (hadFocus || System.currentTimeMillis() - openedAt > 180L) {
                            DesktopApp.dismissTrayMenu()
                        }
                    }
                }
                window.addWindowFocusListener(listener)
                onDispose { window.removeWindowFocusListener(listener) }
            }
            LaunchedEffect(window) {
                delay(20)
                runCatching {
                    window.isAlwaysOnTop = true
                    window.toFront()
                    window.requestFocus()
                    if (window.isDisplayable) {
                        Native.getComponentPointer(window)?.let { ptr ->
                            User32.INSTANCE.SetForegroundWindow(WinDef.HWND(ptr))
                        }
                    }
                }
            }
            MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    shape = RoundedCornerShape(DesignTokens.card),
                    color = if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    shadowElevation = 8.dp,
                ) {
                    Column(Modifier.padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        TrayMenuItemRow(
                            label = "打开主窗口",
                            icon = IcNote,
                            dark = dark,
                            onClick = {
                                DesktopApp.dismissTrayMenu()
                                DesktopApp.showWindow()
                            },
                        )
                        TrayMenuItemRow(
                            label = "查看今日待办",
                            icon = IcToday,
                            dark = dark,
                            onClick = {
                                DesktopApp.dismissTrayMenu()
                                DesktopApp.openTodayTasks()
                            },
                        )
                        TrayMenuItemRow(
                            label = "快速记想法（$hotkeyLabel）",
                            icon = IcIdea,
                            dark = dark,
                            onClick = {
                                DesktopApp.dismissTrayMenu()
                                DesktopApp.openQuickCapture()
                            },
                        )
                        if (session != null) {
                            TrayMenuItemRow(
                                label = "立即同步",
                                icon = Icons.Filled.Refresh,
                                dark = dark,
                                onClick = {
                                    DesktopApp.dismissTrayMenu()
                                    DesktopApp.syncNowAsync()
                                },
                            )
                        }
                        TrayMenuItemRow(
                            label = if (petEnabled) "隐藏桌宠" else "显示桌宠",
                            icon = IcHabit,
                            dark = dark,
                            onClick = {
                                DesktopApp.dismissTrayMenu()
                                DesktopPetController.setEnabled(!petEnabled)
                            },
                        )
                        DesktopMenuDivider()
                        val exitInteraction = remember { MutableInteractionSource() }
                        val exitHovered by exitInteraction.collectIsHoveredAsState()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                                .height(32.dp)
                                .clip(RoundedCornerShape(DesignTokens.chip))
                                .background(if (exitHovered) Pal.dangerColor(dark).copy(alpha = if (dark) 0.18f else 0.10f) else Color.Transparent)
                                .hoverable(exitInteraction)
                                .clickable {
                                    DesktopApp.dismissTrayMenu()
                                    DesktopApp.exitApp()
                                }
                                .padding(horizontal = 12.dp),
                        ) {
                            Icon(
                                IcPower,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = if (exitHovered) Pal.dangerColor(dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "退出",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (exitHovered) Pal.dangerColor(dark) else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 托盘菜单普通条目（悬停高亮，跟随主题）。 */
@Composable
private fun TrayMenuItemRow(
    label: String,
    icon: ImageVector?,
    dark: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(DesignTokens.chip))
            .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            label,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
