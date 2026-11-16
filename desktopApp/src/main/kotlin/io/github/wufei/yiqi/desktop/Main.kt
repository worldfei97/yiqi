@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Notes
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.awt.Frame
import java.awt.Window as AwtWindow
import kotlin.system.exitProcess
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

val desktopZone = TimeZone.currentSystemDefault()

fun loadWindowIcon(): ImageBitmap? = runCatching {
    DesktopApp::class.java.classLoader.getResourceAsStream("icon/icon-64.png")
        ?.use { it.readBytes() }
        ?.decodeToImageBitmap()
}.getOrNull()

private class BitmapIconPainter(private val bitmap: ImageBitmap) : Painter() {
    override val intrinsicSize = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    override fun DrawScope.onDraw() {
        drawImage(bitmap, dstSize = IntSize(bitmap.width, bitmap.height))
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
    return "${d.monthNumber}月${d.dayOfMonth}日 $week"
}

private fun bringToFront(w: AwtWindow) {
    val frame = w as? Frame
    if (frame != null && (frame.extendedState and Frame.ICONIFIED) != 0) {
        frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
    }
    w.isVisible = true
    w.toFront()
    w.requestFocus()
}

fun main() {
    if (!DesktopApp.acquireSingleInstance()) exitProcess(0)
    application {
        remember { DesktopApp.init() }
        var visible by remember { mutableStateOf(true) }
        val windowIcon = remember { loadWindowIcon() }
        val searchFocus = remember { FocusRequester() }

        Window(
            visible = visible,
            onCloseRequest = { visible = false },
            title = "意栖",
            icon = windowIcon?.let { BitmapIconPainter(it) },
            state = rememberWindowState(width = 1080.dp, height = 720.dp),
            onPreviewKeyEvent = { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed && ev.key == Key.F) {
                    runCatching { searchFocus.requestFocus() }
                    true
                } else false
            },
        ) {
            DesktopApp.showWindow = {
                visible = true
                bringToFront(window)
            }
            DesktopApp.onHotkey = {
                visible = true
                bringToFront(window)
                DesktopApp.quickAddSignal.value = DesktopApp.quickAddSignal.value + 1
            }
            MainRoot(windowIcon, searchFocus)
        }
    }
}

@Composable
fun MainRoot(brandIcon: ImageBitmap?, searchFocus: FocusRequester) {
    val version = DesktopApp.dataVersion.value
    val dark = when (Pal.themeMode) {
        1 -> false
        2 -> true
        else -> DesktopApp.isSystemDark()
    }
    Pal.applyAccent(Pal.accentIndex, dark)

    MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
        var pane by remember { mutableStateOf("tasks") } // ideas / tasks / notes / calendar
        var listKey by remember { mutableStateOf("today") }
        var searchQuery by remember { mutableStateOf("") }
        var editing by remember { mutableStateOf<Long?>(null) }
        var prefillDue by remember { mutableStateOf<Long?>(null) }
        var convertingIdea by remember { mutableStateOf<Notes?>(null) }
        var noteEditing by remember { mutableStateOf<Long?>(null) } // -1 = 新建
        var showSettings by remember { mutableStateOf(false) }
        var showTrash by remember { mutableStateOf(false) }
        var showNewList by remember { mutableStateOf(false) }
        var showManageLists by remember { mutableStateOf(false) }

        val quickAddFocus = remember { FocusRequester() }
        val focusSignal = DesktopApp.quickAddSignal.value
        LaunchedEffect(focusSignal) {
            if (focusSignal > 0) {
                pane = "tasks"
                listKey = "today"
                searchQuery = ""
            }
        }

        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Row(Modifier.fillMaxSize()) {
                Sidebar(
                    dark = dark,
                    brandIcon = brandIcon,
                    pane = pane,
                    listKey = listKey,
                    version = version,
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
                    onManageLists = { showManageLists = true },
                    onTrash = { showTrash = true },
                    onSettings = { showSettings = true },
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (pane) {
                        "ideas" -> IdeasPane(
                            version = version,
                            searchQuery = searchQuery,
                            onSearchChange = { searchQuery = it },
                            searchFocus = searchFocus,
                            quickAddFocus = quickAddFocus,
                            focusSignal = focusSignal,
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
                        )
                        "calendar" -> CalendarPane(dark, version) { id, pre ->
                            editing = id
                            prefillDue = pre
                        }
                        else -> TasksPane(
                            dark = dark,
                            listKey = listKey,
                            version = version,
                            searchQuery = searchQuery,
                            onSearchChange = { searchQuery = it },
                            searchFocus = searchFocus,
                            quickAddFocus = quickAddFocus,
                            focusSignal = focusSignal,
                            onEdit = { id, pre ->
                                editing = id
                                prefillDue = pre
                            },
                        )
                    }
                }
            }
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
                        val now = System.currentTimeMillis()
                        DesktopApp.db.yiqi.notesQueries.softDeleteNote(now, now, idea._id)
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
        if (showSettings) SettingsDialog(onOpenTrash = { showTrash = true }, onClose = { showSettings = false })
        if (showTrash) TrashDialog(onClose = { showTrash = false })
        if (showNewList) NewListDialog(onDone = { showNewList = false })
        if (showManageLists) ManageListsDialog(onClose = { showManageLists = false })
    }
}

@Composable
private fun Sidebar(
    dark: Boolean,
    brandIcon: ImageBitmap?,
    pane: String,
    listKey: String,
    version: Long,
    onSelect: (String) -> Unit,
    onNewList: () -> Unit,
    onManageLists: () -> Unit,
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
        db.yiqi.notesQueries.selectAllNotes().executeAsList().count { it.deleted == 0L && it.list_id == null }
    }
    val unfiledId = remember(version) { DesktopApp.unfiledListId() }
    val noteLists = lists.filter { it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
        .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort })

    Column(
        Modifier.width(232.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(12.dp),
    ) {
        // 品牌头
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            if (brandIcon != null) {
                Image(bitmap = brandIcon, contentDescription = null, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(10.dp))
            }
            Column {
                Text("意栖", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("想法有落脚处", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
        Spacer(Modifier.height(12.dp))

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            // 想法域
            SidebarItem(
                label = "想法",
                count = ideaCount,
                active = pane == "ideas",
                onClick = { onSelect("ideas") },
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            // 待办域
            Text("待办", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
            listOf("today" to "今天", "week" to "最近7天", "plan" to "计划", "nodate" to "无日期", "done" to "已完成").forEach { (key, name) ->
                SidebarItem(
                    label = name,
                    count = if (key == "done") null else (smartCounts[key] ?: 0),
                    active = pane == "tasks" && listKey == key,
                    onClick = { onSelect(key) },
                )
            }
            SidebarItem(
                label = "日历",
                count = null,
                active = pane == "calendar",
                onClick = { onSelect("calendar") },
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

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
                count = null,
                active = pane == "notes" && listKey == "note:all",
                onClick = { onSelect("note:all") },
            )
            SidebarItem(
                label = "未分类",
                count = null,
                active = pane == "notes" && listKey == "note:$unfiledId",
                onClick = { onSelect("note:$unfiledId") },
            )
            noteLists.forEach { l ->
                val active = pane == "notes" && listKey == "note:${l._id}"
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable { onSelect("note:${l._id}") }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Box(Modifier.size(9.dp).background(Pal.paint(Color(l.color.toInt()), dark), CircleShape))
                    Spacer(Modifier.width(9.dp))
                    Text(
                        l.name,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (l.pin != 0L) {
                        Text("置顶", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SidebarAction("回收站", Icons.Filled.Delete, onTrash)
        SidebarAction("管理清单", Icons.Filled.Edit, onManageLists)
        SidebarAction("设置", Icons.Filled.Settings, onSettings)
    }
}

@Composable
private fun SidebarItem(label: String, count: Int?, active: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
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
                color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun ColumnScope.SidebarAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Icon(icon, null, modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}
