package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.hoverable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.awt.Window as AwtWindow
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener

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

/** Windows 风格紧凑搜索栏（38dp 高度，与标题与按钮齐平，避免 56dp 移动端大框显得笨重）。 */
@Composable
fun DesktopSearchBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.height(38.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        ) {
            Icon(Icons.Filled.Search, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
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
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
            }
            if (value.isNotEmpty()) {
                IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Filled.Close, "清空", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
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
        shape = RoundedCornerShape(12.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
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
            .clip(RoundedCornerShape(8.dp))
            .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, modifier = Modifier.size(15.dp), tint = color.copy(alpha = 0.85f))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, fontSize = 13.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun DesktopMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 4.dp, horizontal = 6.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    )
}

/**
 * 自绘 Windows 11 风格右下角柔彩 Toast 浮窗（彻底替代丑陋的 dorkbox Notify）：
 * 无边框透明圆角 + 小栖图标 + 跟随主题与强调色 + 支持直接「完成 / 5分钟后 / 关闭」，不抢焦点。
 */
@Composable
fun DesktopToastWindow(
    alert: ReminderAlert,
    dark: Boolean,
) {
    // 18 秒后自动收起（避免长期挡住屏幕角落）
    LaunchedEffect(alert) {
        delay(18_000)
        DesktopApp.dismissActiveToast()
    }
    val toastWidth = 372
    val toastHeight = 132
    val pos = remember {
        runCatching {
            val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            WindowPosition((bounds.x + bounds.width - toastWidth - 18).dp, (bounds.y + bounds.height - toastHeight - 18).dp)
        }.getOrDefault(WindowPosition.Aligned(Alignment.BottomEnd))
    }
    Window(
        onCloseRequest = { DesktopApp.dismissActiveToast() },
        title = "意栖提醒",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = false,
        state = rememberWindowState(
            width = toastWidth.dp,
            height = toastHeight.dp,
            position = pos,
        ),
    ) {
        MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(6.dp),
                shape = RoundedCornerShape(18.dp),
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
                                if (alert.isTest) "意栖 · 提醒测试" else "意栖 · 待办提醒",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { DesktopApp.dismissActiveToast() }, modifier = Modifier.size(22.dp)) {
                                Icon(Icons.Filled.Close, "关闭", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                        Text(
                            alert.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!alert.isTest) {
                                TextButton(onClick = { DesktopApp.completeActiveToast() }) {
                                    Text("完成", fontSize = 12.sp)
                                }
                                TextButton(onClick = { DesktopApp.snoozeActiveToast(5) }) {
                                    Text("5分钟后", fontSize = 12.sp)
                                }
                            } else {
                                Text("点击右上角或 18 秒后自动收起", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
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
    val barWidth = 568
    val barHeight = 224
    val pos = remember {
        runCatching {
            val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            val x = bounds.x + (bounds.width - barWidth) / 2
            val y = bounds.y + ((bounds.height - barHeight) * 0.26).toInt().coerceAtLeast(36)
            WindowPosition(x.dp, y.dp)
        }.getOrDefault(WindowPosition.Aligned(Alignment.TopCenter))
    }

    var input by remember { mutableStateOf("") }
    var pendingAttachments by remember { mutableStateOf<List<Triple<String, String, Long>>>(emptyList()) }
    var pasteHint by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    fun cleanupStaged() {
        pendingAttachments.forEach { (path, _, _) ->
            runCatching { DesktopApp.mediaDir.resolve(path).delete() }
            WindowsMedia.evictMediaCache(path)
        }
        pendingAttachments = emptyList()
        pasteHint = ""
    }

    fun closeWithCleanup() {
        cleanupStaged()
        input = ""
        onClose()
    }

    fun pasteMedia() {
        scope.launch(Dispatchers.Swing) {
            val imported = withContext(Dispatchers.IO) { WindowsMedia.importClipboardMedia() }
            if (imported.isNotEmpty()) {
                pendingAttachments = pendingAttachments + imported
                pasteHint = "已粘贴 ${pendingAttachments.size} 个附件"
            }
        }
    }

    fun submitAndClose() {
        val text = input.trim()
        if (text.isEmpty() && pendingAttachments.isEmpty()) return
        val now = System.currentTimeMillis()
        val toSave = pendingAttachments.map { (path, mime, len) ->
            val size = if (len > 0L) len else DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L
            Triple(path, mime, size)
        }
        IdeaActions.createQuickIdea(DesktopApp.db, text, toSave, now)
        pendingAttachments = emptyList()
        pasteHint = ""
        input = ""
        DesktopApp.bump()
        onClose()
    }

    DisposableEffect(Unit) {
        onDispose { cleanupStaged() }
    }

    Window(
        onCloseRequest = ::closeWithCleanup,
        title = "意栖 · 快速记想法",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        state = rememberWindowState(
            width = barWidth.dp,
            height = barHeight.dp,
            position = pos,
        ),
        onPreviewKeyEvent = { ev ->
            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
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
                shape = RoundedCornerShape(18.dp),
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
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(BrandTileBrush),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(painter = rememberVectorPainter(IcBrandMark), contentDescription = null, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "意栖 · 快速记想法",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                cleanupStaged()
                                onOpenMainWindow()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text("打开主窗", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                        IconButton(onClick = ::closeWithCleanup, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Filled.Close, "关闭", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }

                    // 多行速记输入框
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        shape = RoundedCornerShape(12.dp),
                        placeholder = { Text("闪念、待办、截图随手记下来…", fontSize = 13.5.sp) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown) {
                                    when {
                                        ev.key == Key.Enter && !ev.isShiftPressed && !ev.isCtrlPressed && !ev.isAltPressed -> {
                                            submitAndClose()
                                            true
                                        }
                                        ev.isCtrlPressed && ev.key == Key.V && WindowsMedia.hasClipboardMedia() -> {
                                            pasteMedia()
                                            true
                                        }
                                        ev.key == Key.Escape -> {
                                            closeWithCleanup()
                                            true
                                        }
                                        else -> false
                                    }
                                } else false
                            },
                        maxLines = 3,
                    )

                    // 粘贴附件胶囊行（有附件时展示）
                    if (pendingAttachments.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                pasteHint.ifBlank { "已粘贴 ${pendingAttachments.size} 个附件" },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                            pendingAttachments.forEach { (path, _, _) ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clip(RoundedCornerShape(7.dp))
                                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f))
                                        .padding(start = 7.dp, end = 3.dp, top = 2.dp, bottom = 2.dp),
                                ) {
                                    Text(
                                        path,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 140.dp),
                                    )
                                    IconButton(
                                        onClick = {
                                            runCatching { DesktopApp.mediaDir.resolve(path).delete() }
                                            WindowsMedia.evictMediaCache(path)
                                            pendingAttachments = pendingAttachments.filterNot { it.first == path }
                                            pasteHint = if (pendingAttachments.isEmpty()) "" else "已粘贴 ${pendingAttachments.size} 个附件"
                                        },
                                        modifier = Modifier.size(16.dp),
                                    ) {
                                        Icon(Icons.Filled.Close, "移除附件", modifier = Modifier.size(11.dp))
                                    }
                                }
                            }
                        }
                    }

                    // 底部快捷键提示 + 记录按钮
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Enter 记录 · Shift+Enter 换行 · Ctrl+V 贴图 · Esc 关闭",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = input.isNotBlank() || pendingAttachments.isNotEmpty(),
                            onClick = ::submitAndClose,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text("记录", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 自绘 Windows 11 风格托盘右键浮层菜单（替代简陋的 AWT PopupMenu）：
 * 无任务栏图标、圆角描边 + 轻阴影 + 跟随深浅色，仅保留「退出」，点击外部或按 Esc 即收起。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopTrayMenuWindow(
    anchor: TrayMenuAnchor,
    dark: Boolean,
) {
    val menuW = 136
    val menuH = 54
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
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
                    shadowElevation = 8.dp,
                ) {
                    Box(Modifier.padding(4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                                .height(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (hovered) Pal.danger.copy(alpha = if (dark) 0.18f else 0.10f) else Color.Transparent)
                                .hoverable(interaction)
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
                                tint = if (hovered) Pal.danger else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "退出",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (hovered) Pal.danger else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}
