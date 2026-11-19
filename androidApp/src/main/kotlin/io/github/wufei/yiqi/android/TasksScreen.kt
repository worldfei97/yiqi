package io.github.wufei.yiqi.android

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Tasks

/** 待办页：列表⇄日历双态。FAB 新建（与记事页一致）+ 分组列表 + 批量操作 + 搜索。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TasksScreen(
    dark: Boolean,
    listKey: String,
    dataVersion: Int,
    drawerState: DrawerState,
    onBump: () -> Unit,
    onOpenList: (String) -> Unit,
    onEdit: (Long, Long?, Long?) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val all = remember(dataVersion) { app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }

    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var manualCollapsed by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var showReschedule by remember { mutableStateOf(false) }
    var calendarMode by remember { mutableStateOf(false) }
    // 左滑删除的确认对象；与想法页同构：滑到底弹确认框，软删进回收站
    var deleteFor by remember { mutableStateOf<Tasks?>(null) }
    // 从抽屉切换视图时退出日历态回列表
    LaunchedEffect(listKey) { calendarMode = false }

    val selecting = selected.isNotEmpty()
    val title = when {
        searchOpen -> "搜索"
        listKey == "today" -> "今天"
        listKey == "week" -> "最近7天"
        listKey == "plan" -> "计划"
        listKey == "nodate" -> "无日期"
        listKey == "done" -> "已完成"
        else -> "待办"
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

    // 点行首圆圈：直接切换完成态，不进编辑器
    fun toggleDone(t: Tasks) {
        val now = System.currentTimeMillis()
        if (t.done == 0L) app.db.yiqi.tasksQueries.markCompleted(now, now, t._id)
        else app.db.yiqi.tasksQueries.unmarkTask(now, t._id)
        Reminders.rescheduleAll(app)
        onBump()
    }

    Scaffold(
        // 外层 Scaffold 已消费系统栏 inset，这里关掉避免双重状态栏留白
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            if (!selecting) {
                FloatingActionButton(
                    onClick = { onEdit(-1L, null, null) },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) { Icon(Icons.Filled.Add, "新建待办") }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "打开导航抽屉") }
                },
                title = { Text(if (calendarMode) "日历" else title, fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) query = ""; selected = setOf() }) {
                        Icon(if (searchOpen) Icons.Filled.Close else Icons.Filled.Search, "搜索")
                    }
                    IconButton(onClick = { calendarMode = !calendarMode; selected = setOf() }) {
                        Icon(if (calendarMode) Icons.AutoMirrored.Filled.List else Icons.Filled.DateRange, if (calendarMode) "列表视图" else "日历视图")
                    }
                },
            )

            if (calendarMode) {
                // 日历是待办的时间维度视图：看与点选，捕获仍走列表态的快速添加
                CalendarScreen(dataVersion, onBump = onBump, onEdit = { id, prefill -> onEdit(id, prefill, null) })
            } else {
            if (searchOpen) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    ),
                    placeholder = { Text("输入关键词开始搜索") }, singleLine = true,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "清空搜索") }
                        }
                    },
                )
            }

            val groups = remember(all, listKey, dataVersion) { TaskGrouper.group(all, listKey, Ui.zone, System.currentTimeMillis()) }
            val searchResults = remember(all, query) {
                if (query.isBlank()) emptyList()
                else all.filter { it.title.contains(query, ignoreCase = true) }
                    .sortedWith(compareBy<Tasks> { it.done != 0L }.thenBy { it.due == null }.thenByDescending { it.due ?: 0L })
            }

            if (!searchOpen && groups.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        YiqiMascot(mood = MascotMood.HAPPY, size = 88.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("暂无待办", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text("轻点右下角 + 添加新计划", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 84.dp)) {
                if (searchOpen) {
                    item { Text("匹配 ${searchResults.size} 项", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                    items(searchResults.size, key = { "s-${searchResults[it]._id}" }) { i ->
                        TaskRow(dark, searchResults[i], selecting, searchResults[i]._id in selected, { toggleSelect(searchResults[i]._id) }, { toggleDone(searchResults[i]) }, { deleteFor = searchResults[i] }, onBump, onEdit)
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
                                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                            ) {
                                // 数量紧跟分组名（逾期 3 / 今天 5），行尾只留折叠箭头
                                Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (name == "逾期") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(6.dp))
                                Text("${rows.size}", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (name == "逾期") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.weight(1f))
                                Text(if (collapsed) "▸" else "▾", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        if (!collapsed) {
                            items(rows.size, key = { "task-${rows[it]._id}" }) { i ->
                                TaskRow(dark, rows[i], selecting, rows[i]._id in selected, { toggleSelect(rows[i]._id) }, { toggleDone(rows[i]) }, { deleteFor = rows[i] }, onBump, onEdit)
                            }
                        }
                        item(key = "foot-$name") { Spacer(Modifier.height(4.dp)) }
                    }
                }
            }
            }

            if (selecting) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { selected = if (searchOpen) searchResults.map { it._id }.toSet() else groups.flatMap { it.second }.map { it._id }.toSet() }) { Text("全选") }
                    TextButton(onClick = { showReschedule = true }) { Text("改期") }
                    TextButton(onClick = { batchComplete() }) { Text("完成") }
                    TextButton(onClick = { batchDelete() }) { Text("删除", color = Pal.danger) }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { selected = setOf() }) { Icon(Icons.Filled.Close, "退出选择") }
                }
            }
            } // calendarMode 列表态
        }
    }

    if (showReschedule) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showReschedule = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val ld = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        val date = LocalDate(ld.year, ld.monthValue, ld.dayOfMonth)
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

    deleteFor?.let { DeleteTaskDialog(it, onBump = onBump, onDismiss = { deleteFor = null }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskRow(
    dark: Boolean,
    t: Tasks,
    selecting: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit,
    onToggleDone: () -> Unit,
    onDelete: () -> Unit,
    onBump: () -> Unit,
    onEdit: (Long, Long?, Long?) -> Unit,
) {
    val done = t.done != 0L
    // SwipeToDismissBox 的 confirmValueChange 只在创建时捕获一次，读最新回调防数据刷新后拿到陈旧条目
    val currentOnDelete by rememberUpdatedState(onDelete)
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false // 不真正滑走：确认删除后由数据刷新移除，取消则弹回
    })
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        // 多选态禁滑：长按进选择后滑动会跟 Checkbox 冲突
        enableDismissFromEndToStart = !selecting,
        backgroundContent = {
            if (LocalDissolveController.current?.isHidden("task-${t._id}") != true) {
                Box(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp)
                        .background(Pal.danger, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 20.dp), tint = Color.White)
                }
            }
        },
    ) {
        androidx.compose.material3.Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).dissolvable("task-${t._id}"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .combinedClickable(
                        onClick = { if (selecting) onToggle() else onEdit(t._id, null, null) },
                        onLongClick = { onToggle() },
                    )
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (selecting) {
                    Checkbox(isSelected, onCheckedChange = { onToggle() })
                    Spacer(Modifier.width(8.dp))
                } else {
                    val ring = if (done) MaterialTheme.colorScheme.primary else Pal.priorityRing(t.priority, dark)
                    Box(
                        Modifier.size(22.dp)
                            .background(if (done) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
                            .border(if (t.priority == 3L && !done) 2.5.dp else 1.8.dp, ring, CircleShape)
                            .clickable { onToggleDone() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary)
                    }
                    Spacer(Modifier.width(14.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        t.title, style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (done) FontWeight.Normal else FontWeight.Medium,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    if (t.due != null && !done) {
                        val overdue = t.due!! < System.currentTimeMillis()
                        val pillBg = if (overdue) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                        else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        val pillFg = if (overdue) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onPrimaryContainer
                        Box(
                            modifier = Modifier.padding(top = 6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(pillBg)
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(
                                Ui.dueTag(t.due!!) + if (t.end != null) " – " + Ui.time(t.end!!) else "",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = pillFg,
                            )
                        }
                    }
                }
                if (t.priority > 0L && !done) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(8.dp).background(Pal.priority(t.priority), CircleShape))
                }
            }
        }
    }
}

/** 滑动删除待办：确认后软删进回收站，并重排提醒。 */
@Composable
private fun DeleteTaskDialog(t: Tasks, onBump: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val dissolve = LocalDissolveController.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除待办") },
        text = { Text("删掉这条待办？可在回收站恢复。") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val commit = {
                    val now = System.currentTimeMillis()
                    app.db.yiqi.tasksQueries.softDeleteTask(now, now, t._id)
                    Reminders.rescheduleAll(app)
                    onBump()
                }
                if (dissolve != null) dissolve.trigger("task-${t._id}", DissolvePreset.SHATTER, commit) else commit()
            }) { Text("删除", color = Pal.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
