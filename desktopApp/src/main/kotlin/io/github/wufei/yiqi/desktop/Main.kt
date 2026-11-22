@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import java.awt.Frame
import java.awt.Window as AwtWindow
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

val desktopZone = TimeZone.currentSystemDefault()

fun loadWindowIcon(): ImageBitmap? = runCatching {
    DesktopApp::class.java.classLoader.getResourceAsStream("icon/icon-64.png")
        ?.use { it.readBytes() }
        ?.decodeToImageBitmap()
}.getOrNull()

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

fun main() {
    if (!DesktopApp.acquireSingleInstance()) exitProcess(0)
    application {
        remember { DesktopApp.init() }
        var visible by remember { mutableStateOf(true) }
        var showRequestSeq by remember { mutableStateOf(0L) }
        var showGlobalSearch by remember { mutableStateOf(false) }
        var hasActiveModal by remember { mutableStateOf(false) }
        var noteBodyFocused by remember { mutableStateOf(false) }
        val windowIcon = remember { loadWindowIcon() }
        val searchFocus = remember { FocusRequester() }
        val saved = remember { DesktopApp.prefWindowBounds() }
        val windowState = rememberWindowState(
            placement = if (saved.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = if (saved.x != null && saved.y != null) WindowPosition(saved.x.dp, saved.y.dp) else WindowPosition.Aligned(Alignment.Center),
            size = DpSize(saved.width.dp, saved.height.dp),
        )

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
        Pal.applyAccent(Pal.accentIndex, dark)

        Window(
            visible = visible,
            onCloseRequest = { visible = false },
            title = "意栖",
            icon = windowIcon?.let { BitmapPainter(it) },
            state = windowState,
            onPreviewKeyEvent = { ev ->
                if (!hasActiveModal && ev.type == KeyEventType.KeyDown && ev.isCtrlPressed) {
                    when (ev.key) {
                        Key.K -> {
                            if (noteBodyFocused) false
                            else {
                                showGlobalSearch = !showGlobalSearch
                                true
                            }
                        }
                        Key.F -> {
                            runCatching { searchFocus.requestFocus() }
                            true
                        }
                        else -> false
                    }
                } else false
            },
        ) {
            fun reopenWindow() {
                Snapshot.withMutableSnapshot {
                    windowState.isMinimized = false
                    visible = true
                    showRequestSeq += 1
                }
                bringToFront(window)
            }
            DesktopApp.showWindow = ::reopenWindow
            DesktopApp.onHotkey = {
                DesktopApp.openQuickCapture()
            }
            LaunchedEffect(showRequestSeq) {
                if (showRequestSeq > 0L) {
                    bringToFront(window)
                }
            }
            MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
                DissolveOverlayHost {
                    MainRoot(
                        dark = dark,
                        searchFocus = searchFocus,
                        showGlobalSearch = showGlobalSearch,
                        onOpenGlobalSearch = { showGlobalSearch = true },
                        onCloseGlobalSearch = { showGlobalSearch = false },
                        onModalStateChange = { hasActiveModal = it },
                        onNoteBodyFocusChange = { noteBodyFocused = it },
                    )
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
                icon = windowIcon?.let { BitmapPainter(it) },
                alwaysOnTop = true,
                resizable = false,
                state = rememberWindowState(
                    width = 400.dp,
                    height = 310.dp,
                    position = WindowPosition.Aligned(Alignment.Center),
                ),
            ) {
                MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
                    ReminderAlertContent(alert)
                }
            }
        }

        // 右下角柔彩 Toast 浮窗（关闭强提醒时显示，自绘跟随主题，替代丑陋的 dorkbox Notify）
        DesktopApp.activeToast.value?.let { toast ->
            DesktopToastWindow(toast, dark)
        }

        // 托盘右键自绘菜单（Windows 11 圆角风格，仅「退出」）
        DesktopApp.trayMenuAnchor.value?.let { anchor ->
            DesktopTrayMenuWindow(anchor, dark)
        }
    }
}

@Composable
fun MainRoot(
    dark: Boolean,
    searchFocus: FocusRequester,
    showGlobalSearch: Boolean,
    onOpenGlobalSearch: () -> Unit,
    onCloseGlobalSearch: () -> Unit,
    onModalStateChange: (Boolean) -> Unit = {},
    onNoteBodyFocusChange: (Boolean) -> Unit = {},
) {
    val version = DesktopApp.dataVersion.value
    var pane by remember { mutableStateOf("tasks") } // ideas / tasks / notes / calendar / settings / trash
    var listKey by remember { mutableStateOf("today") }
    var searchQuery by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Long?>(null) }
    var prefillDue by remember { mutableStateOf<Long?>(null) }
    var convertingIdea by remember { mutableStateOf<Notes?>(null) }
    var noteEditing by remember { mutableStateOf<Long?>(null) } // -1 = 新建
    var showNewList by remember { mutableStateOf(false) }
    var styleList by remember { mutableStateOf<Lists?>(null) }
    var renameList by remember { mutableStateOf<Lists?>(null) }
    var deleteList by remember { mutableStateOf<Lists?>(null) }

    val modalOpen = editing != null || noteEditing != null || showNewList || styleList != null || renameList != null || deleteList != null
    LaunchedEffect(modalOpen) { onModalStateChange(modalOpen) }
    LaunchedEffect(pane) {
        if (pane != "notes") onNoteBodyFocusChange(false)
    }

    val quickAddFocus = remember { FocusRequester() }
    val focusSignal = DesktopApp.quickAddSignal.value
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            pane = "ideas"
            searchQuery = ""
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Row(Modifier.fillMaxSize()) {
            Sidebar(
                dark = dark,
                pane = pane,
                listKey = listKey,
                version = version,
                onGlobalSearch = onOpenGlobalSearch,
                onSelect = { key ->
                    searchQuery = ""
                    when {
                        key == "ideas" -> pane = "ideas"
                        key == "calendar" -> pane = "calendar"
                        key.startsWith("note:") -> {
                            pane = "notes"
                            listKey = key
                        }
                        else -> {
                            pane = "tasks"
                            listKey = key
                        }
                    }
                },
                onNewList = { showNewList = true },
                onStyleList = { styleList = it },
                onRenameList = { renameList = it },
                onDeleteList = { deleteList = it },
                onTrash = { pane = "trash" },
                onSettings = { pane = "settings" },
            )
            Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (pane) {
                    "ideas" -> IdeasPane(
                        dark = dark,
                        version = version,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        searchFocus = searchFocus,
                        quickAddFocus = quickAddFocus,
                        focusSignal = focusSignal,
                        onOpenTask = { id ->
                            convertingIdea = null
                            editing = id
                            prefillDue = null
                        },
                        onConvertToTask = { idea ->
                            convertingIdea = idea
                            editing = -1L
                            prefillDue = null
                        },
                    )
                    "notes" -> NotesPane(
                        dark = dark,
                        listKey = listKey,
                        version = version,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        searchFocus = searchFocus,
                        onEdit = { noteEditing = it },
                        onEditorBodyFocusChange = onNoteBodyFocusChange,
                    )
                    "calendar" -> CalendarPane(dark, version) { id, pre ->
                        editing = id
                        prefillDue = pre
                    }
                    "settings" -> SettingsPane()
                    "trash" -> TrashPane(version)
                    else -> TasksPane(
                        dark = dark,
                        listKey = listKey,
                        version = version,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        searchFocus = searchFocus,
                        onEdit = { id, pre ->
                            editing = id
                            prefillDue = pre
                        },
                    )
                }
            }
        }
    }

    if (showGlobalSearch) {
        GlobalSearchDialog(
            onOpenTask = { id ->
                pane = "tasks"
                editing = id
                prefillDue = null
            },
            onOpenIdeaTask = { id ->
                pane = "ideas"
                editing = id
                prefillDue = null
            },
            onOpenNote = { id ->
                pane = "notes"
                listKey = "note:all"
                noteEditing = id
            },
            onJumpIdea = { pane = "ideas" },
            onClose = onCloseGlobalSearch,
        )
    }
    if (editing != null) {
        val ideaTitle = convertingIdea?.let {
            if (it.title.isNotBlank()) "${it.title} ${it.body}".trim() else it.body.trim()
        }
        EditorDialog(
            taskId = editing!!.takeIf { it > 0 },
            prefillDue = prefillDue,
            prefillTitle = ideaTitle,
            onSaved = {
                convertingIdea?.let { idea ->
                    if (IdeaActions.canConvertNoteToTask(DesktopApp.db, idea._id)) {
                        val now = System.currentTimeMillis()
                        DesktopApp.db.yiqi.notesQueries.softDeleteNote(now, now, idea._id)
                    }
                }
            },
            onClose = {
                editing = null
                prefillDue = null
                convertingIdea = null
            },
        )
    }
    if (noteEditing != null) {
        val defaultListId = if (pane == "notes") listKey.removePrefix("note:").toLongOrNull() else null
        NoteEditorDialog(noteEditing!!.takeIf { it > 0 }, defaultListId) {
            DesktopApp.bump()
            noteEditing = null
        }
    }
    if (showNewList) NewListDialog(onDone = { showNewList = false })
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
}

@Composable
private fun Sidebar(
    dark: Boolean,
    pane: String,
    listKey: String,
    version: Long,
    onGlobalSearch: () -> Unit,
    onSelect: (String) -> Unit,
    onNewList: () -> Unit,
    onStyleList: (Lists) -> Unit,
    onRenameList: (Lists) -> Unit,
    onDeleteList: (Lists) -> Unit,
    onTrash: () -> Unit,
    onSettings: () -> Unit,
) {
    val db = DesktopApp.db
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    val smartCounts = remember(version) {
        TaskGrouper.counts(
            db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L },
            desktopZone,
            System.currentTimeMillis(),
        )
    }
    val ideaCount = remember(version) {
        IdeaActions.countUnifiedIdeas(db)
    }
    val unfiledId = remember(version) { DesktopApp.unfiledListId() }
    val noteLists = lists.filter { it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
        .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })

    Column(
        Modifier.width(240.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(12.dp),
    ) {
        // 品牌头（随强调色实时联动的矢量图标）
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(BrandTileBrush),
                contentAlignment = Alignment.Center,
            ) {
                Image(painter = rememberVectorPainter(IcBrandMark), contentDescription = null, modifier = Modifier.size(34.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("意栖", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("想法有落脚处", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
        Spacer(Modifier.height(10.dp))

        // 全局搜索触发条
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable(onClick = onGlobalSearch)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Icon(Icons.Filled.Search, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.width(8.dp))
            Text("全局搜索", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f))
            Text("Ctrl+K", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
        }
        Spacer(Modifier.height(10.dp))

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            // 想法域
            SidebarItem(
                label = "想法",
                icon = IcIdea,
                count = ideaCount,
                active = pane == "ideas",
                onClick = { onSelect("ideas") },
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // 待办域（无日期待办已合并入顶层「想法」）
            Text("待办", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
            listOf(
                Triple("today", "今天", IcToday),
                Triple("week", "最近7天", IcWeek7),
                Triple("plan", "计划", IcPlan),
                Triple("done", "已完成", IcDone),
            ).forEach { (key, name, icon) ->
                SidebarItem(
                    label = name,
                    icon = icon,
                    count = if (key == "done") null else (smartCounts[key] ?: 0),
                    active = pane == "tasks" && listKey == key,
                    onClick = { onSelect(key) },
                )
            }
            SidebarItem(
                label = "日历",
                icon = Icons.Filled.DateRange,
                count = null,
                active = pane == "calendar",
                onClick = { onSelect("calendar") },
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // 记事域
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            ) {
                Text("记事清单", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onNewList, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Filled.Add, "新建记事清单", modifier = Modifier.size(16.dp))
                }
            }
            SidebarItem(
                label = "全部记事",
                icon = IcNote,
                count = null,
                active = pane == "notes" && listKey == "note:all",
                onClick = { onSelect("note:all") },
            )
            SidebarItem(
                label = "未分类",
                icon = listIcon(0),
                count = null,
                active = pane == "notes" && listKey == "note:$unfiledId",
                onClick = { onSelect("note:$unfiledId") },
            )
            val density = LocalDensity.current
            noteLists.forEachIndexed { idx, l ->
                val active = pane == "notes" && listKey == "note:${l._id}"
                val interaction = remember(l._id) { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                var menuOpen by remember(l._id) { mutableStateOf(false) }
                var menuOffset by remember(l._id) { mutableStateOf(DpOffset(120.dp, 0.dp)) }

                fun moveList(delta: Int) {
                    val target = idx + delta
                    if (target !in noteLists.indices) return
                    val reordered = noteLists.toMutableList()
                    val item = reordered.removeAt(idx)
                    reordered.add(target, item)
                    val now = System.currentTimeMillis()
                    reordered.forEachIndexed { i, itemList ->
                        db.yiqi.listsQueries.setListSort(i.toLong(), now, itemList._id)
                    }
                    DesktopApp.bump()
                }

                Box(Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                when {
                                    active -> MaterialTheme.colorScheme.secondaryContainer
                                    hovered -> MaterialTheme.colorScheme.surfaceContainerHigh
                                    else -> Color.Transparent
                                }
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
                            .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                    ) {
                        Icon(
                            listIcon(l.icon), null,
                            modifier = Modifier.size(17.dp),
                            tint = Pal.paint(Color(l.color.toInt()), dark),
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            l.name,
                            fontSize = 14.sp,
                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (l.pin != 0L && !hovered && !menuOpen) {
                            Icon(IcPushPin, "置顶", modifier = Modifier.size(13.dp).padding(end = 4.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                        if (hovered || menuOpen) {
                            IconButton(
                                onClick = {
                                    menuOffset = DpOffset(170.dp, 0.dp)
                                    menuOpen = true
                                },
                                modifier = Modifier.size(22.dp),
                            ) {
                                Icon(Icons.Filled.MoreVert, "清单菜单", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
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
                        if (idx > 0) {
                            DesktopMenuItem(label = "上移", icon = Icons.Filled.KeyboardArrowUp, onClick = { menuOpen = false; moveList(-1) })
                        }
                        if (idx < noteLists.lastIndex) {
                            DesktopMenuItem(label = "下移", icon = Icons.Filled.KeyboardArrowDown, onClick = { menuOpen = false; moveList(1) })
                        }
                        DesktopMenuItem(label = "样式（颜色与图标）", icon = listIcon(l.icon), onClick = { menuOpen = false; onStyleList(l) })
                        DesktopMenuItem(label = "重命名", icon = Icons.Filled.Edit, onClick = { menuOpen = false; onRenameList(l) })
                        DesktopMenuDivider()
                        DesktopMenuItem(label = "删除清单", icon = Icons.Filled.Delete, color = Pal.danger, onClick = { menuOpen = false; onDeleteList(l) })
                    }
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        SidebarAction("回收站", Icons.Filled.Delete, active = pane == "trash", onClick = onTrash)
        SidebarAction("设置", Icons.Filled.Settings, active = pane == "settings", onClick = onSettings)
    }
}

@Composable
private fun SidebarItem(label: String, icon: ImageVector, count: Int?, active: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    active -> MaterialTheme.colorScheme.secondaryContainer
                    hovered -> MaterialTheme.colorScheme.surfaceContainerHigh
                    else -> Color.Transparent
                }
            )
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Icon(
            icon, null,
            modifier = Modifier.size(17.dp),
            tint = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(9.dp))
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                count.toString(),
                fontSize = 12.sp,
                fontWeight = if (count > 0) FontWeight.Medium else FontWeight.Normal,
                color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun ColumnScope.SidebarAction(label: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    active -> MaterialTheme.colorScheme.secondaryContainer
                    hovered -> MaterialTheme.colorScheme.surfaceContainerHigh
                    else -> Color.Transparent
                }
            )
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Icon(
            icon, null,
            modifier = Modifier.size(17.dp),
            tint = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}
