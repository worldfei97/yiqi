@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.window.Window
import androidx.compose.runtime.LaunchedEffect
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.AppInfo
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import java.io.File
import java.util.UUID
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

val desktopZone = TimeZone.currentSystemDefault()

/** 窗口图标：classpath 资源（design/tools/GenIcon.java 产出，打包在 jar 里），缺失则退回默认。 */
private fun loadWindowIcon(): ImageBitmap? = runCatching {
    DesktopApp::class.java.classLoader.getResourceAsStream("icon/icon-64.png")
        ?.use { it.readBytes() }
        ?.decodeToImageBitmap()
}.getOrNull()

/** 用 ImageBitmap 画窗口图标（固定原尺寸，不随内容缩放）。 */
private class BitmapIconPainter(private val bitmap: ImageBitmap) : Painter() {
    override val intrinsicSize = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    protected override fun DrawScope.onDraw() {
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

/** 桌面端主窗口：常驻托盘，关窗只隐藏；退出走托盘菜单。 */
fun main() = application {
    remember { DesktopApp.init() }
    var visible by remember { mutableStateOf(true) }
    var exitRequested by remember { mutableStateOf(false) }
    DesktopApp.showWindow = { visible = true }
    DesktopApp.onHotkey = {
        visible = true
        DesktopApp.quickAddSignal.value = DesktopApp.quickAddSignal.value + 1
    }
    if (exitRequested) exitApplication()
    val windowIcon = remember { loadWindowIcon() }
    Window(
        visible = visible,
        onCloseRequest = { visible = false }, // 关窗进托盘不退出（roadmap 阶段 D v1 语义）
        title = "意栖",
        icon = windowIcon?.let { BitmapIconPainter(it) },
        state = rememberWindowState(width = 940.dp, height = 660.dp),
    ) {
        MainRoot()
    }
}

@Composable
fun MainRoot() {
    val version = DesktopApp.dataVersion
    MaterialTheme(colorScheme = lightColorScheme()) {
        var pane by remember { mutableStateOf("tasks") } // tasks / notes / calendar
        var listKey by remember { mutableStateOf("inbox") }
        var editing by remember { mutableStateOf<Long?>(null) }
        var prefillDue by remember { mutableStateOf<Long?>(null) }
        var noteEditing by remember { mutableStateOf<Long?>(null) } // -1 = 新建
        var showSettings by remember { mutableStateOf(false) }
        var showNewList by remember { mutableStateOf(false) }
        var showManageLists by remember { mutableStateOf(false) }
        val quickAddFocus = remember { FocusRequester() }
        val focusSignal = DesktopApp.quickAddSignal.value
        LaunchedEffect(focusSignal) {
            if (focusSignal > 0) { pane = "tasks"; listKey = "inbox" }
        }
        Row(Modifier.fillMaxSize()) {
            Sidebar(pane, listKey, version.value, onSelect = { key ->
                when {
                    key == "calendar" -> pane = "calendar"
                    key.startsWith("note:") -> { pane = "notes"; listKey = key }
                    else -> { pane = "tasks"; listKey = key }
                }
            }, onNewList = { showNewList = true }, onManageLists = { showManageLists = true }, onSettings = { showSettings = true })
            Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            when (pane) {
                "notes" -> NotesPane(listKey, version.value, onEdit = { noteEditing = it })
                "calendar" -> CalendarPane(version.value, onEdit = { id, pre ->
                    editing = id
                    prefillDue = pre
                })
                else -> TasksPane(listKey, version.value, quickAddFocus, focusSignal, onEdit = { id, pre ->
                    editing = id
                    prefillDue = pre
                })
            }
        }
        if (editing != null) {
            EditorDialog(editing!!.takeIf { it > 0 }, prefillDue) {
                DesktopApp.bump()
                editing = null
                prefillDue = null
            }
        }
        if (noteEditing != null) {
            NoteEditorDialog(noteEditing!!.takeIf { it > 0 }) {
                DesktopApp.bump()
                noteEditing = null
            }
        }
        if (showSettings) SettingsDialog(onClose = { showSettings = false })
        if (showNewList) NewListDialog(onDone = { DesktopApp.bump(); showNewList = false })
        if (showManageLists) ManageListsDialog(onClose = { showManageLists = false })
    }
}

@Composable
fun Sidebar(pane: String, listKey: String, version: Long, onSelect: (String) -> Unit, onNewList: () -> Unit, onManageLists: () -> Unit, onSettings: () -> Unit) {
    val lists = remember(version) {
        DesktopApp.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    val smartCounts = remember(version) {
        TaskGrouper.counts(
            DesktopApp.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L },
            desktopZone, System.currentTimeMillis(),
        )
    }
    val todoLists = lists.filter { it.default_kind == 1L }
    val noteLists = lists.filter { it.default_kind == 2L }
    Column(Modifier.width(220.dp).fillMaxHeight().padding(12.dp).verticalScroll(rememberScrollState())) {
        Text("意栖", fontSize = 20.sp)
        Text("想法有落脚处", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))
        listOf("inbox" to "收集箱", "today" to "今天", "week" to "最近7天", "plan" to "计划", "done" to "已完成").forEach { (key, name) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { onSelect(key) }
                    .background(if (pane == "tasks" && listKey == key) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(name)
                Spacer(Modifier.weight(1f))
                Text((smartCounts[key] ?: 0).toString(), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        ) {
            Text("待办清单", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onNewList, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Filled.Add, "新建清单", modifier = Modifier.size(18.dp))
            }
        }
        todoLists.forEach { l ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { onSelect("list:${l._id}") }
                    .background(if (pane == "tasks" && listKey == "list:${l._id}") MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Box(Modifier.size(10.dp).background(Color(l.color.toInt()), CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(l.name)
            }
        }
        Text("记事清单", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(vertical = 4.dp))
        noteLists.forEach { l ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { onSelect("note:${l._id}") }
                    .background(if (pane == "notes" && listKey == "note:${l._id}") MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Box(Modifier.size(10.dp).background(Color(l.color.toInt()), CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(l.name)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Box(
            Modifier.fillMaxWidth().clickable { onSelect("calendar") }
                .background(if (pane == "calendar") MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) { Text("日历") }
        Spacer(Modifier.weight(1f))
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        sidebarAction("管理清单", Icons.Filled.Edit, onManageLists)
        sidebarAction("设置", Icons.Filled.Settings, onSettings)
    }
}

/** 侧栏底部固定动作行：图标+文字，样式与清单项一致。 */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.sidebarAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Icon(icon, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.width(10.dp))
        Text(label)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksPane(listKey: String, version: Long, quickAddFocus: FocusRequester, focusSignal: Long, onEdit: (Long, Long?) -> Unit) {
    val all = remember(version) { DesktopApp.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    val lists = remember(version) { DesktopApp.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L } }
    val title = when (listKey) {
        "inbox" -> "收集箱"; "today" -> "今天"; "week" -> "最近7天"; "plan" -> "计划"; "done" -> "已完成"
        else -> lists.firstOrNull { it._id == listKey.removePrefix("list:").toLongOrNull() }?.name ?: "意栖"
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(title, fontSize = 20.sp)
        QuickAddRow(listKey, quickAddFocus, focusSignal)
        val groups = remember(all, listKey, version) {
            TaskGrouper.group(all, listKey, desktopZone, System.currentTimeMillis())
        }
        LazyColumn(Modifier.fillMaxSize()) {
            groups.forEach { (name, rows) ->
                item("h-$name") {
                    Text(name, fontSize = 13.sp, color = if (name == "逾期") Pal.danger else MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                }
                items(rows.size, key = { "t-${rows[it]._id}" }) { i ->
                    TaskRow(rows[i], onEdit)
                }
            }
            if (groups.isEmpty()) {
                item { Text("想法有落脚处", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(24.dp)) }
            }
        }
    }
}

@Composable
private fun TaskRow(t: io.github.wufei.yiqi.db.Tasks, onEdit: (Long, Long?) -> Unit) {
    val done = t.done != 0L
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onEdit(t._id, null) }.padding(vertical = 8.dp),
    ) {
        Box(
            Modifier.size(20.dp)
                .background(if (done) Pal.accent else Color.Transparent, CircleShape)
                .border(if (t.priority == 3L) 3.dp else 2.dp, if (done) Pal.accent else Pal.priority(t.priority), CircleShape)
                .clickable {
                    if (done) DesktopApp.db.yiqi.tasksQueries.unmarkTask(System.currentTimeMillis(), t._id)
                    else DesktopApp.db.yiqi.tasksQueries.markCompleted(System.currentTimeMillis(), System.currentTimeMillis(), t._id)
                    DesktopApp.bump()
                },
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = Color.White)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, fontSize = 15.sp, textDecoration = if (done) TextDecoration.LineThrough else null,
                color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface)
            if (t.due != null && !done) {
                Text(timeOf(t.due!!) + (t.end?.let { " – " + timeOf(it) } ?: ""), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
private fun QuickAddRow(listKey: String, focusRequester: FocusRequester, focusSignal: Long) {
    var input by remember { mutableStateOf("") }
    val parsed = remember(input) { QuickAdd.parse(input.ifBlank { null }, System.currentTimeMillis(), desktopZone) }
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            delay(60)
            runCatching { focusRequester.requestFocus() }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            placeholder = { Text("明天下午3点 项目会议 !2") },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = {
                    if (input.isBlank()) return@IconButton
                    val now = System.currentTimeMillis()
                    DesktopApp.db.yiqi.tasksQueries.insertOneOff(
                        parsed.title, "", parsed.priority.toLong(), 0, now,
                        parsed.due.takeIf { it > 0 }, parsed.end.takeIf { it > 0 },
                        listKey.removePrefix("list:").toLongOrNull(),
                        UUID.randomUUID().toString(), now,
                    )
                    DesktopApp.bump()
                    input = ""
                }) { Icon(Icons.Filled.Check, "添加") }
            },
        )
        if (input.isNotBlank()) {
            Text(parsed.summary.ifBlank { parsed.title }, fontSize = 12.sp, color = Pal.accent, modifier = Modifier.padding(top = 4.dp, start = 8.dp))
        }
    }
}

object Pal {
    val accent = Color(0xFF4778E8)
    val danger = Color(0xFFE03131)
    fun priority(p: Long): Color = when (p) {
        2L -> Color(0xFFF08C00)
        3L -> Color(0xFFE03131)
        else -> Color(0xFFC3CAD8)
    }
    val listColors = listOf(
        Color(0xFF4778E8), Color(0xFF3FAE7A), Color(0xFFF2994A), Color(0xFFEB5757),
        Color(0xFF9B51E0), Color(0xFF2D9CDB), Color(0xFFF2C94C), Color(0xFF4F4F4F),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorDialog(taskId: Long?, prefillDue: Long?, onClose: () -> Unit) {
    val db = DesktopApp.db
    val existing = remember(taskId) { taskId?.let { db.yiqi.tasksQueries.selectTaskById(it).executeAsOneOrNull() } }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var due by remember(existing) { mutableStateOf(existing?.due ?: prefillDue) }
    var end by remember(existing) { mutableStateOf(existing?.end) }
    var priority by remember(existing) { mutableStateOf(existing?.priority ?: 0L) }
    var listId by remember(existing) { mutableStateOf(existing?.list_id) }
    var reminders by remember(existing) { mutableStateOf(existing?.let { Reminds.load(db, it._id) } ?: emptyList()) }
    var repeatFreq by remember { mutableStateOf(0) }
    var datePick by remember { mutableStateOf(false) }
    var timePick by remember { mutableStateOf(false) }
    var endPick by remember { mutableStateOf(false) }
    var showReminders by remember { mutableStateOf(false) }
    var showPriority by remember { mutableStateOf(false) }
    var showListPick by remember { mutableStateOf(false) }
    var showRepeat by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onClose) {
        MaterialTheme(colorScheme = lightColorScheme()) {
            // 固定尺寸：六行全部可见，禁滚动（修复 D-1 的 UI 自动化坐标漂移）
            Column(Modifier.size(440.dp, 600.dp).padding(20.dp)) {
                Text(if (existing == null) "新建任务" else "任务", fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("标题") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                EditorRow("开始时间", due?.let { dateHead(it) + " " + timeOf(it) } ?: "未设置") { if (due == null) datePick = true else timePick = true }
                EditorRow("结束时间", end?.let { timeOf(it) } ?: "（可选）") { if (due != null) endPick = true }
                EditorRow("优先级", when (priority) { 2L -> "中"; 3L -> "高"; else -> "无" }) { showPriority = true }
                EditorRow("提醒", Reminds.label(reminders)) { showReminders = true }
                EditorRow("清单", listId?.let { id -> db.yiqi.listsQueries.selectAllLists().executeAsList().firstOrNull { it._id == id && it.deleted == 0L }?.name } ?: "收集箱") { showListPick = true }
                if (existing?.series == null) EditorRow("重复", listOf("无", "每天", "每周", "每月")[repeatFreq]) { showRepeat = true }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (existing != null) {
                        TextButton(onClick = {
                            val now = System.currentTimeMillis()
                            db.yiqi.tasksQueries.softDeleteTask(now, now, existing._id)
                            DesktopApp.bump()
                            onClose()
                        }) {
                            Icon(Icons.Filled.Delete, null, tint = Pal.danger)
                            Text("删除", color = Pal.danger)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        if (title.isBlank()) return@Button
                        saveTask(existing, title.trim(), priority, due, end, listId, reminders, repeatFreq)
                        DesktopApp.bump()
                        onClose()
                    }) { Text("保存") }
                }
            }
        }
    }

    if (datePick) {
        val state = rememberDatePickerState(initialSelectedDateMillis = due)
        DatePickerDialog(
            onDismissRequest = { datePick = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        due = d.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
                    }
                    datePick = false
                    timePick = true
                }) { Text("下一步") }
            },
            dismissButton = { TextButton(onClick = { datePick = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
    if (timePick) {
        val base = due?.let { local(it) }
        val state = rememberTimePickerState(initialHour = base?.hour ?: 9, initialMinute = base?.minute ?: 0, is24Hour = true)
        AlertDialog(
            onDismissRequest = { timePick = false },
            title = { Text("开始时间") },
            text = { TimePicker(state) },
            confirmButton = { TextButton(onClick = {
                val d = due?.let { local(it).date } ?: local(System.currentTimeMillis()).date
                due = d.atTime(LocalTime(state.hour, state.minute)).toInstant(desktopZone).toEpochMilliseconds()
                timePick = false
            }) { Text("确定") } },
            dismissButton = { TextButton(onClick = { timePick = false }) { Text("取消") } },
        )
    }
    if (endPick) {
        val base = end?.let { local(it) } ?: due?.let { local(it) }
        val state = rememberTimePickerState(initialHour = base?.hour ?: 10, initialMinute = base?.minute ?: 0, is24Hour = true)
        AlertDialog(
            onDismissRequest = { endPick = false },
            title = { Text("结束时间") },
            text = { TimePicker(state) },
            confirmButton = { TextButton(onClick = {
                val day = due?.let { local(it).date } ?: local(System.currentTimeMillis()).date
                val picked = day.atTime(LocalTime(state.hour, state.minute)).toInstant(desktopZone).toEpochMilliseconds()
                if (picked > (due ?: 0L)) end = picked
                endPick = false
            }) { Text("确定") } },
            dismissButton = { TextButton(onClick = { endPick = false }) { Text("清除") } },
        )
    }
    if (showPriority) {
        AlertDialog(onDismissRequest = { showPriority = false }, title = { Text("优先级") }, text = {
            Column {
                listOf(0L to "无", 2L to "中", 3L to "高").forEach { (v, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { priority = v; showPriority = false }) {
                        RadioButton(v == priority, onClick = { priority = v; showPriority = false })
                        Text(name)
                    }
                }
            }
        }, confirmButton = {})
    }
    if (showReminders) {
        ReminderDialog(reminders) {
            reminders = it
            if (existing != null) Reminds.replace(db, existing._id, it)
            showReminders = false
            if (existing != null) DesktopApp.bump()
        }
    }
    if (showListPick) {
        val lists = remember { db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L && it.default_kind == 1L } }
        AlertDialog(onDismissRequest = { showListPick = false }, title = { Text("清单") }, text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { listId = null; showListPick = false }) {
                    RadioButton(listId == null, onClick = { listId = null; showListPick = false }); Text("收集箱")
                }
                lists.forEach { l ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { listId = l._id; showListPick = false }) {
                        RadioButton(listId == l._id, onClick = { listId = l._id; showListPick = false }); Text(l.name)
                    }
                }
            }
        }, confirmButton = {})
    }
    if (showRepeat) {
        AlertDialog(onDismissRequest = { showRepeat = false }, title = { Text("重复") }, text = {
            Column {
                listOf(0 to "无", 1 to "每天", 2 to "每周", 3 to "每月").forEach { (v, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { repeatFreq = v; showRepeat = false }) {
                        RadioButton(repeatFreq == v, onClick = { repeatFreq = v; showRepeat = false }); Text(name)
                    }
                }
            }
        }, confirmButton = {})
    }
}

private fun saveTask(
    existing: io.github.wufei.yiqi.db.Tasks?,
    title: String,
    priority: Long,
    due: Long?,
    end: Long?,
    listId: Long?,
    reminders: List<Int>,
    repeatFreq: Int,
) {
    val db = DesktopApp.db
    val now = System.currentTimeMillis()
    when {
        existing != null && (existing.series != null || repeatFreq == 0) -> {
            db.yiqi.tasksQueries.updateOneOff(title, existing.note, priority, due, end, listId, now, existing._id)
            if (existing.series == null) Reminds.replace(db, existing._id, reminders)
        }
        existing != null && repeatFreq > 0 -> {
            db.yiqi.tasksQueries.softDeleteTask(now, now, existing._id)
            insertSeriesAndExpand(title, priority, due, listId, reminders, repeatFreq)
        }
        existing == null && repeatFreq == 0 -> {
            db.yiqi.tasksQueries.insertOneOff(title, "", priority, 0, now, due, end, listId, UUID.randomUUID().toString(), now)
            val id = db.yiqi.tasksQueries.selectAllTasks().executeAsList().last()._id
            if (reminders.isNotEmpty()) Reminds.replace(db, id, reminders)
        }
        else -> insertSeriesAndExpand(title, priority, due, listId, reminders, repeatFreq)
    }
}

private fun insertSeriesAndExpand(
    title: String, priority: Long, due: Long?, listId: Long?, reminders: List<Int>, repeatFreq: Int,
) {
    val db = DesktopApp.db
    val now = System.currentTimeMillis()
    val start = due ?: local(now).date.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
    db.yiqi.seriesQueries.insertSeries(title, "", priority, 0, start, repeatFreq.toLong(), 1, null, desktopZone.id, 0, 0, listId, Reminds.join(reminders))
    Recurrence.expand(db, now)
}

@Composable
private fun EditorRow(label: String, value: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.weight(1f))
        Text(value, fontSize = 15.sp)
    }
}

@Composable
fun ReminderDialog(current: List<Int>, onDone: (List<Int>) -> Unit) {
    val selected = remember { mutableStateOf(current.toSet()) }
    var custom by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { onDone(current) },
        title = { Text("提醒") },
        text = {
            Column {
                Reminds.PRESETS.forEachIndexed { i, minutes ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                        selected.value = if (minutes in selected.value) selected.value - minutes else selected.value + minutes
                    }) {
                        Checkbox(minutes in selected.value, onCheckedChange = { on ->
                            selected.value = if (on) selected.value + minutes else selected.value - minutes
                        })
                        Text(Reminds.PRESET_NAMES[i])
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(custom, { custom = it.filter { c -> c.isDigit() }.take(6) }, modifier = Modifier.width(120.dp), placeholder = { Text("自定义") }, singleLine = true)
                    Spacer(Modifier.width(8.dp))
                    Text("分钟（1–100800）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val minutes = custom.toIntOrNull()
                val set = selected.value.toMutableSet()
                if (minutes != null && minutes in 1..100800) set.add(minutes)
                onDone(set.toList().sorted())
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = { onDone(current) }) { Text("取消") } },
    )
}

@Composable
fun NewListDialog(onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("新建清单") },
        text = { OutlinedTextField(name, { name = it }, placeholder = { Text("清单名称") }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) {
                    DesktopApp.db.yiqi.listsQueries.insertList(name.trim(), Pal.listColors[0].toArgb().toLong(), 0L, 1L, UUID.randomUUID().toString(), System.currentTimeMillis())
                    onDone()
                }
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("取消") } },
    )
}

/** 清单管理：重命名 / 删除（删除时任务与记事回落收集箱，与 Android 同口径）。 */
@Composable
fun ManageListsDialog(onClose: () -> Unit) {
    val version = DesktopApp.dataVersion.value
    val lists = remember(version) {
        DesktopApp.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    var renaming by remember { mutableStateOf<Long?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<io.github.wufei.yiqi.db.Lists?>(null) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("管理清单") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (lists.isEmpty()) Text("还没有自定义清单", color = MaterialTheme.colorScheme.outline)
                lists.forEach { l ->
                    val kind = if (l.default_kind == 2L) "记事" else "待办"
                    if (renaming == l._id) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(renameText, { renameText = it }, singleLine = true, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                if (renameText.isNotBlank()) {
                                    DesktopApp.db.yiqi.listsQueries.renameList(renameText.trim(), System.currentTimeMillis(), l._id)
                                    DesktopApp.bump()
                                }
                                renaming = null
                            }) { Text("保存") }
                            TextButton(onClick = { renaming = null }) { Text("取消") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Box(Modifier.size(10.dp).background(Color(l.color.toInt()), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(l.name, modifier = Modifier.weight(1f))
                            Text("[$kind]", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            TextButton(onClick = { renaming = l._id; renameText = l.name }) { Text("重命名") }
                            TextButton(onClick = { deleting = l }) { Text("删除", color = Pal.danger) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )

    deleting?.let { l ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除清单") },
            text = { Text("删除「${l.name}」？其中的任务和记事会回落收集箱，不会丢失。") },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    DesktopApp.db.yiqi.listsQueries.unassignTasks(now, l._id)
                    DesktopApp.db.yiqi.notesQueries.unassignNotes(now, l._id)
                    DesktopApp.db.yiqi.listsQueries.tombstoneList(now, now, l._id)
                    DesktopApp.bump()
                    deleting = null
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalTime::class)
@Composable
fun SettingsDialog(onClose: () -> Unit) {
    var showTitle by remember { mutableStateOf(DesktopApp.prefShowTitle()) }
    var message by remember { mutableStateOf("") }
    var autostart by remember { mutableStateOf(DesktopApp.autostartEnabled()) }
    var autostartMsg by remember { mutableStateOf("") }
    var showAbout by remember { mutableStateOf(false) }
    val canAutostart = remember { DesktopApp.launcherPath() != null }
    val scope = rememberCoroutineScope()
    if (showAbout) {
        val version = remember {
            checkNotNull(DesktopApp::class.java.getResource("/yiqi-version.txt")).readText(Charsets.UTF_8).trim()
        }
        val brandIcon = remember { loadWindowIcon() }
        AlertDialog(
            onDismissRequest = { showAbout = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 头部小图标 + 应用名；标语只留在托盘 tooltip，这里不重复
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (brandIcon != null) {
                            Image(bitmap = brandIcon, contentDescription = null, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(AppInfo.appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider()
                    AboutRow("版本", "$version")
                    AboutRow("开发者", AppInfo.developerName)
                    AboutRow("隐私", AppInfo.privacyNote)
                }
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("关闭") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                    DesktopApp.setPref("show_title", (!showTitle).toString())
                    showTitle = !showTitle
                }) {
                    Checkbox(showTitle, onCheckedChange = {
                        DesktopApp.setPref("show_title", (!showTitle).toString())
                        showTitle = !showTitle
                    })
                    Text("通知显示任务标题")
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = canAutostart) {
                    if (DesktopApp.setAutostart(!autostart)) { autostart = !autostart; autostartMsg = "" }
                    else autostartMsg = "写入注册表失败"
                }) {
                    Checkbox(autostart, enabled = canAutostart, onCheckedChange = {
                        if (DesktopApp.setAutostart(!autostart)) { autostart = !autostart; autostartMsg = "" }
                        else autostartMsg = "写入注册表失败"
                    })
                    Text("开机自启")
                }
                if (!canAutostart) Text("开机自启仅安装版可用（当前从 Gradle 运行）", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                if (autostartMsg.isNotBlank()) Text(autostartMsg, fontSize = 11.sp, color = Pal.danger)
                Text("全局快捷键：Ctrl+Alt+Y 唤起窗口并聚焦快速添加", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                TextButton(onClick = {
                    scope.launch(Dispatchers.Swing) {
                        val chooser = javax.swing.JFileChooser()
                        if (chooser.showSaveDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                                                        File(chooser.selectedFile.absolutePath + ".zip").outputStream().use { out ->
                                Backup.exportTo(out, DesktopApp.db) { name -> DesktopApp.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
                            }
                            message = "已导出"
                        }
                    }
                }) { Text("导出备份") }
                TextButton(onClick = {
                    scope.launch(Dispatchers.Swing) {
                        val chooser = javax.swing.JFileChooser()
                        if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                            runCatching {
                                val bytes = chooser.selectedFile.readBytes()
                                val safety = File(DesktopApp.dataDir, "pre-import-" + Backup.fileName(System.currentTimeMillis()))
                                safety.outputStream().use { out ->
                                    Backup.exportTo(out, DesktopApp.db) { name -> DesktopApp.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
                                }
                                val result = Backup.importFrom(bytes, DesktopApp.db, DesktopApp.mediaDir, safety.absolutePath)
                                Recurrence.expand(DesktopApp.db, System.currentTimeMillis())
                                DesktopApp.bump()
                                message = "已导入 ${result.tasks} 条任务\n副本：${result.safety}"
                            }.onFailure { message = "导入失败：${it.message}" }
                        }
                    }
                }) { Text("导入备份") }
                if (message.isNotBlank()) Text(message, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                HorizontalDivider()
                TextButton(onClick = { showAbout = true }) { Text("关于意栖") }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )
}


/** 记事页：卡片列表（标题 + 正文摘要）。 */
@Composable
fun NotesPane(listKey: String, version: Long, onEdit: (Long) -> Unit) {
    val listId = listKey.removePrefix("note:").toLongOrNull()
    val notes = remember(version) {
        DesktopApp.db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L && (listId == null || it.list_id == listId) }
    }
    val title = listId?.let { id ->
        DesktopApp.db.yiqi.listsQueries.selectAllLists().executeAsList().firstOrNull { it._id == id }?.name
    } ?: "记事"
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 20.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { onEdit(-1L) }) { Text("+ 新建记事") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(notes.size, key = { "n-${notes[it]._id}" }) { i ->
                val n = notes[i]
                Column(
                    Modifier.fillMaxWidth().clickable { onEdit(n._id) }
                        .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .padding(12.dp),
                ) {
                    if (n.title.isNotBlank()) Text(n.title, fontSize = 15.sp)
                    if (n.body.isNotBlank()) Text(
                        n.body, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                        maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            if (notes.isEmpty()) {
                item { Text("长期保留的信息放在这里", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(24.dp)) }
            }
        }
    }
}

@Composable
fun NoteEditorDialog(noteId: Long?, onClose: () -> Unit) {
    val db = DesktopApp.db
    val existing = remember(noteId) {
        noteId?.let { db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var body by remember(existing) { mutableStateOf(existing?.body ?: "") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) "新建记事" else "记事") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("标题") }, singleLine = true)
                OutlinedTextField(body, { body = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("正文") }, minLines = 4)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val now = System.currentTimeMillis()
                if (title.isNotBlank() || body.isNotBlank()) {
                    if (existing == null) {
                        db.yiqi.notesQueries.insertNote(null, title.trim(), body, null, now, now, UUID.randomUUID().toString(), now)
                    } else {
                        db.yiqi.notesQueries.updateNote(title.trim(), body, now, now, existing._id)
                    }
                }
                onClose()
            }) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (existing != null) {
                    TextButton(onClick = {
                        db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), existing._id)
                        onClose()
                    }) { Text("删除", color = Pal.danger) }
                }
                TextButton(onClick = onClose) { Text("取消") }
            }
        },
    )
}

/** 日历月视图：日期 + 优先级圆点（≤3 + N）+ 选中日列表；「＋ 新建」预填选中日。 */
@Composable
fun CalendarPane(version: Long, onEdit: (Long, Long?) -> Unit) {
    val today = local(System.currentTimeMillis()).date
    var year by remember { mutableStateOf(today.year) }
    var month by remember { mutableStateOf(today.monthNumber) }
    var selected by remember { mutableStateOf(today) }
    val tasks = remember(version) { DesktopApp.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    val byDay = remember(tasks) {
        tasks.filter { it.done == 0L && it.due != null }.groupBy { local(it.due!!).date }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                month -= 1
                if (month == 0) { month = 12; year -= 1 }
            }) { Text("‹") }
            Text("$year 年 $month 月", modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            TextButton(onClick = {
                month += 1
                if (month == 13) { month = 1; year += 1 }
            }) { Text("›") }
            TextButton(onClick = { year = today.year; month = today.monthNumber; selected = today }) { Text("今天") }
            TextButton(onClick = {
                onEdit(-1L, selected.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds())
            }) { Text("＋ 新建") }
        }
        val first = LocalDate(year, month, 1)
        val gridStart = first.minus(kotlinx.datetime.DatePeriod(days = first.dayOfWeek.ordinal))
        val cells = remember(year, month) { (0 until 42).map { gridStart.plus(kotlinx.datetime.DatePeriod(days = it)) } }
        Row(Modifier.fillMaxWidth()) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                Text(it, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
            }
        }
        Column(Modifier.fillMaxWidth()) {
            for (week in 0 until 6) {
                Row(Modifier.fillMaxWidth().height(44.dp)) {
                    cells.subList(week * 7, week * 7 + 7).forEach { day ->
                        val dayTasks = byDay[day].orEmpty()
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.weight(1f).fillMaxHeight().clickable { selected = day },
                        ) {
                            Text(
                                "${day.dayOfMonth}", fontSize = 12.sp,
                                color = when {
                                    day == today -> Pal.accent
                                    day.monthNumber != month -> MaterialTheme.colorScheme.outline
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                dayTasks.take(3).forEach { t ->
                                    Box(Modifier.size(5.dp).background(Pal.priority(t.priority), CircleShape))
                                }
                                if (dayTasks.size > 3) Text("+${dayTasks.size - 3}", fontSize = 8.sp)
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Text(dateHead(selected.atStartOfDayIn(desktopZone).toEpochMilliseconds()), fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
        val dayList = tasks.filter { it.done == 0L && it.due != null && local(it.due!!).date == selected }
            .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Tasks> { it.priority }.thenBy { it.due!! })
        LazyColumn(Modifier.fillMaxSize()) {
            items(dayList.size, key = { "c-${dayList[it]._id}" }) { i ->
                val t = dayList[i]
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onEdit(t._id, null) }.padding(vertical = 6.dp)) {
                    Box(Modifier.size(9.dp).background(Pal.priority(t.priority), CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Text(t.title, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(timeOf(t.due!!), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            }
            if (dayList.isEmpty()) {
                item { Text("这一天还没有任务", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(16.dp)) }
            }
        }
    }
}

/** 关于对话框的信息行。 */
@Composable
private fun AboutRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(52.dp))
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}
