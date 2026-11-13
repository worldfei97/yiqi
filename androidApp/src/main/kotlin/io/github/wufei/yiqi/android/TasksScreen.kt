package io.github.wufei.yiqi.android

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.DrawerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Tasks
import java.util.UUID

/** 待办页：快速添加 + 分组列表（可折叠）+ 长按多选批量操作 + 标题即时搜索。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TasksScreen(
    dark: Boolean,
    listKey: String,
    dataVersion: Int,
    drawerState: DrawerState,
    focusSignal: Int,
    onBump: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenList: (String) -> Unit,
    onEdit: (Long, Long?) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val all = remember(dataVersion) { app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    val lists = remember(dataVersion) { app.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L } }
    val listId = listKey.removePrefix("list:").toLongOrNull()

    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var manualCollapsed by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var showReschedule by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }

    val selecting = selected.isNotEmpty()
    val title = when {
        searchOpen -> "搜索"
        listKey == "inbox" -> "收集箱"
        listKey == "today" -> "今天"
        listKey == "week" -> "最近7天"
        listKey == "plan" -> "计划"
        listKey == "done" -> "已完成"
        else -> lists.firstOrNull { it._id == listId }?.name ?: "意栖"
    }

    fun toggleSelect(id: Long) {
        selected = if (id in selected) selected - id else selected + id
    }

    fun batchDelete() {
        val now = System.currentTimeMillis()
        selected.forEach { app.db.yiqi.tasksQueries.softDeleteTask(now, now, it) }
        Reminders.rescheduleAll(app)
        selected = setOf()
        onBump()
    }

    fun batchComplete() {
        val now = System.currentTimeMillis()
        selected.forEach { app.db.yiqi.tasksQueries.markCompleted(now, now, it) }
        Reminders.rescheduleAll(app)
        selected = setOf()
        onBump()
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = {
                IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "抽屉") }
            },
            title = { Text(title) },
            actions = {
                IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) query = ""; selected = setOf() }) {
                    Icon(if (searchOpen) Icons.Filled.Close else Icons.Filled.Search, "搜索")
                }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "设置") }
            },
        )

        if (searchOpen) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text("输入关键词开始搜索") }, singleLine = true,
            )
        } else if (!selecting) {
            QuickAddRow(listKey, onBump, focusSignal)
        }

        val groups = remember(all, listKey, dataVersion) { TaskGrouper.group(all, listKey, Ui.zone, System.currentTimeMillis()) }
        val searchResults = remember(all, query) {
            if (query.isBlank()) emptyList()
            else all.filter { it.title.contains(query, ignoreCase = true) }
                .sortedWith(compareBy<Tasks> { it.done != 0L }.thenBy { it.due == null }.thenByDescending { it.due ?: 0L })
        }

        LazyColumn(Modifier.weight(1f)) {
            if (searchOpen) {
                item { Text("匹配 ${searchResults.size} 项", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                items(searchResults.size, key = { "s-${searchResults[it]._id}" }) { i ->
                    TaskRow(dark, searchResults[i], selecting, searchResults[i]._id in selected, { toggleSelect(searchResults[i]._id) }, onBump, onEdit)
                }
                if (query.isNotBlank() && searchResults.isEmpty()) item { Text("没有匹配的任务", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(24.dp)) }
            } else {
                groups.forEach { (name, rows) ->
                    val key = "$listKey|$name"
                    val collapsed = manualCollapsed[key] ?: (name == "逾期" && rows.size >= 5)
                    item(key = "head-$name") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { manualCollapsed = manualCollapsed + (key to !collapsed) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(name, fontSize = 13.sp, color = if (name == "逾期") Pal.danger else MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.weight(1f))
                            Text("${rows.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(6.dp))
                            Text(if (collapsed) "▸" else "▾", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                    if (!collapsed) {
                        items(rows.size, key = { "task-${rows[it]._id}" }) { i ->
                            TaskRow(dark, rows[i], selecting, rows[i]._id in selected, { toggleSelect(rows[i]._id) }, onBump, onEdit)
                        }
                    }
                    item(key = "foot-$name") { Spacer(Modifier.height(4.dp)) }
                }
                if (groups.isEmpty()) item { Text("想法有落脚处", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(32.dp)) }
            }
        }

        if (selecting) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { selected = if (searchOpen) searchResults.map { it._id }.toSet() else groups.flatMap { it.second }.map { it._id }.toSet() }) { Text("全选") }
                TextButton(onClick = { showReschedule = true }) { Text("改期") }
                TextButton(onClick = { showMove = true }) { Text("移动") }
                TextButton(onClick = { batchComplete() }) { Text("完成") }
                TextButton(onClick = { batchDelete() }) { Text("删除", color = Pal.danger) }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { selected = setOf() }) { Icon(Icons.Filled.Close, "退出选择") }
            }
        }
    }

    if (showReschedule) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showReschedule = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val date = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date
                        val now = System.currentTimeMillis()
                        selected.forEach { id ->
                            val t = all.firstOrNull { it._id == id } ?: return@forEach
                            val oldDue = t.due ?: return@forEach
                            val od = Ui.local(oldDue)
                            val nd = date.atTime(od.hour, od.minute).toInstant(Ui.zone).toEpochMilliseconds()
                            val ne = t.end?.let { val oe = Ui.local(it); date.atTime(oe.hour, oe.minute).toInstant(Ui.zone).toEpochMilliseconds() }
                            app.db.yiqi.tasksQueries.setTaskDue(nd, ne, now, id)
                        }
                        Reminders.rescheduleAll(app)
                        selected = setOf(); showReschedule = false; onBump()
                    }
                }) { Text("改期") }
            },
            dismissButton = { TextButton(onClick = { showReschedule = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }

    if (showMove) {
        AlertDialog(
            onDismissRequest = { showMove = false },
            title = { Text("移动 ${selected.size} 项到") },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth().clickable { moveSelected(app.db, null, selected); selected = setOf(); showMove = false; onBump() }.padding(vertical = 10.dp)) { Text("收集箱") }
                    lists.filter { it.default_kind == 1L }.forEach { l ->
                        Row(Modifier.fillMaxWidth().clickable { moveSelected(app.db, l._id, selected); selected = setOf(); showMove = false; onBump() }.padding(vertical = 10.dp)) { Text(l.name) }
                    }
                }
            },
            confirmButton = {},
        )
    }
}

private fun moveSelected(db: Db, listId: Long?, ids: Set<Long>) {
    val now = System.currentTimeMillis()
    ids.forEach { db.yiqi.tasksQueries.setTaskList(listId, now, it) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskRow(
    dark: Boolean,
    t: Tasks,
    selecting: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit,
    onBump: () -> Unit,
    onEdit: (Long, Long?) -> Unit,
) {
    val done = t.done != 0L
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .combinedClickable(
                onClick = { if (selecting) onToggle() else onEdit(t._id, null) },
                onLongClick = { onToggle() },
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        if (selecting) {
            Checkbox(isSelected, onCheckedChange = { onToggle() })
            Spacer(Modifier.width(8.dp))
        } else {
            val ring = if (done) Pal.accent else Pal.priority(t.priority)
            Box(
                Modifier.size(22.dp)
                    .background(if (done) Pal.accent else Color.Transparent, CircleShape)
                    .border(if (t.priority == 3L) 3.dp else 2.dp, ring, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (done) Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = Color.White)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                t.title, fontSize = 16.sp,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            )
            if (t.due != null && !done) {
                Text(Ui.time(t.due!!) + if (t.end != null) " – " + Ui.time(t.end!!) else "", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
private fun QuickAddRow(listKey: String, onBump: () -> Unit, focusSignal: Int) {
    val app = LocalContext.current.app
    var input by remember { mutableStateOf("") }
    val parsed = remember(input) { QuickAdd.parse(input.ifBlank { null }, System.currentTimeMillis(), Ui.zone) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        OutlinedTextField(
            value = input, onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            placeholder = { Text("明天下午3点 项目会议 !2") }, singleLine = true,
            trailingIcon = {
                IconButton(onClick = {
                    if (input.isBlank()) return@IconButton
                    val now = System.currentTimeMillis()
                    val kindList = listKey.startsWith("list:")
                    if (!kindList && listKey == "inbox" && parsed.due == 0L && parsed.priority == 0) {
                        app.db.yiqi.notesQueries.insertNote(null, parsed.title, "", null, now, now, UUID.randomUUID().toString(), now)
                    } else {
                        app.db.yiqi.tasksQueries.insertOneOff(
                            parsed.title, "", parsed.priority.toLong(), 0, now,
                            parsed.due.takeIf { it > 0 }, parsed.end.takeIf { it > 0 },
                            listKey.removePrefix("list:").toLongOrNull(),
                            UUID.randomUUID().toString(), now,
                        )
                        Reminders.rescheduleAll(app)
                    }
                    input = ""
                    onBump()
                }) { Icon(Icons.Filled.Check, "添加") }
            },
        )
        if (input.isNotBlank()) {
            Text(parsed.summary.ifBlank { parsed.title }, fontSize = 12.sp, color = Pal.accent, modifier = Modifier.padding(top = 4.dp, start = 8.dp))
        }
    }
}