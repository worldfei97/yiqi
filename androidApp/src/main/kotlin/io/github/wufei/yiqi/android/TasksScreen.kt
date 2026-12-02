package io.github.wufei.yiqi.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Tasks

/** 待办页：列表⇄日历双态。FAB 新建（与记事页一致）+ 分组列表 + 批量操作 + 搜索。项目视图路由到 ProjectsScreen。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TasksScreen(
    dark: Boolean,
    listKey: String,
    dataVersion: Int,
    drawerState: DrawerState,
    editorOpen: Boolean = false,
    onBump: () -> Unit,
    onOpenList: (String) -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onEdit: (Long, Long?, Long?, Long?) -> Unit,
) {
    // 「项目」是待办域内的一级结构化视图：总览与详情独立成屏，不复用分组列表
    if (listKey == "projects") {
        ProjectsOverviewScreen(
            dark = dark,
            dataVersion = dataVersion,
            drawerState = drawerState,
            onBump = onBump,
            onOpenProject = { onOpenList("project:$it") },
        )
        return
    }
    val routedProjectId = if (listKey.startsWith("project:")) listKey.removePrefix("project:").toLongOrNull() else null
    if (routedProjectId != null) {
        ProjectDetailScreen(
            dark = dark,
            projectId = routedProjectId,
            dataVersion = dataVersion,
            drawerState = drawerState,
            onBump = onBump,
            onOpenList = onOpenList,
            onEdit = onEdit,
        )
        return
    }
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val all = remember(dataVersion) { app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    // 项目胶囊：project_id != null 的任务卡显示所属项目（点按回跳项目详情）
    val projectsById = remember(dataVersion) {
        app.db.yiqi.projectsQueries.selectAliveProjects().executeAsList().associateBy { it._id }
    }
    val subCountsByTask = remember(dataVersion) {
        app.db.yiqi.subsQueries.selectAllSubs().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
    }

    var selected by remember { mutableStateOf(setOf<Long>()) }
    var manualCollapsed by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var showReschedule by remember { mutableStateOf(false) }
    var calendarMode by remember { mutableStateOf(false) }
    var planQuadrantMode by remember { mutableStateOf(true) }
    var focusedQuadrant by remember { mutableStateOf<TaskGrouper.PlanQuadrant?>(null) }
    // 日历选中日期提升到页面层：FAB 新建时按它预填开始日期
    var calendarSelected by remember { mutableStateOf(Ui.local(System.currentTimeMillis()).date) }
    // 左滑删除的确认对象；与想法页同构：滑到底弹确认框，软删进回收站
    var deleteFor by remember { mutableStateOf<Tasks?>(null) }
    // 从抽屉切换视图时退出日历态回列表
    LaunchedEffect(listKey) {
        calendarMode = false
        focusedQuadrant = null
    }

    val selecting = selected.isNotEmpty()
    BackHandler(enabled = selecting) { selected = setOf() }
    val title = when (listKey) {
        "today" -> "今天"
        "week" -> "最近7天"
        "plan" -> "计划"
        "done" -> "已完成"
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
                ToyFab(
                    container = Toy.macaronBlue,
                    content = Toy.macaronBlueDeep,
                    description = "新建待办",
                ) {
                    if (calendarMode) {
                        val today = Ui.local(System.currentTimeMillis()).date
                        val prefill = if (calendarSelected == today) {
                            defaultTodayDueMillis()
                        } else {
                            calendarSelected.atTime(9, 0).toInstant(Ui.zone).toEpochMilliseconds()
                        }
                        onEdit(-1L, prefill, null, null)
                    } else if (listKey == "plan") {
                        onEdit(-1L, androidTomorrow9amMillis(), focusedQuadrant?.priorityValue, null)
                    } else {
                        onEdit(-1L, null, null, null)
                    }
                }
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
                    if (listKey == "plan" && !calendarMode) {
                        TextButton(onClick = { planQuadrantMode = !planQuadrantMode; selected = setOf() }) {
                            Text(if (planQuadrantMode) "列表" else "三象限")
                        }
                    }
                    IconButton(onClick = { calendarMode = !calendarMode; selected = setOf() }) {
                        Icon(if (calendarMode) Icons.AutoMirrored.Filled.List else Icons.Filled.DateRange, if (calendarMode) "列表视图" else "日历视图")
                    }
                    IconButton(onClick = { selected = setOf(); onOpenGlobalSearch() }) {
                        Icon(Icons.Filled.Search, "全局搜索")
                    }
                },
            )

            if (calendarMode) {
                // 日历是待办的时间维度视图：看、点选与日时间轴拖拽改时
                CalendarScreen(
                    dataVersion = dataVersion,
                    selectedDate = calendarSelected,
                    onSelectedDateChange = { calendarSelected = it },
                    onBump = onBump,
                    onEdit = { id, prefill -> onEdit(id, prefill, null, null) },
                )
            } else if (listKey == "plan" && planQuadrantMode) {
                val buckets = remember(all, dataVersion) {
                    TaskGrouper.planQuadrants(all, Ui.zone, System.currentTimeMillis())
                }
                PlanQuadrantsSection(
                    dark = dark,
                    buckets = buckets,
                    subCountsByTask = subCountsByTask,
                    projectsById = projectsById,
                    focusedQuadrant = focusedQuadrant,
                    onFocusQuadrant = { focusedQuadrant = it },
                    onCreateInQuadrant = { due, prio -> onEdit(-1L, due, prio, null) },
                    onEditTask = { id -> onEdit(id, null, null, null) },
                    onToggleDone = ::toggleDone,
                    onMoveQuadrant = { task, target ->
                        val now = System.currentTimeMillis()
                        app.db.yiqi.tasksQueries.updateOneOff(
                            task.title,
                            task.note,
                            target.priorityValue,
                            task.due,
                            task.end?.takeIf { it > 0L },
                            task.list_id,
                            now,
                            task._id,
                        )
                        onBump()
                    },
                    onDeleteTask = { deleteFor = it },
                    onOpenProject = { onOpenList("project:$it") },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
            val groups = remember(all, listKey, dataVersion) { TaskGrouper.group(all, listKey, Ui.zone, System.currentTimeMillis()) }

            if (groups.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    // 新建/编辑弹窗打开时隐藏，避免小云朵从弹窗上方“半遮半露”地穿帮
                    if (!editorOpen) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                            TaskMascot(size = 104.dp, dark = dark)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                if (listKey == "today") "今天没任务，小云朵也放假啦～" else "暂无待办",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (listKey == "today") "点右下角 + 给今天安排件小事" else "轻点右下角 + 添加新计划",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 84.dp)) {
                groups.forEach { (name, rows) ->
                    val key = "$listKey|$name"
                    val collapsed = manualCollapsed[key] ?: (name == "逾期" && rows.size >= 5)
                    item(key = "head-$name") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { manualCollapsed = manualCollapsed + (key to !collapsed) }
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                        ) {
                            if (name == "逾期") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = if (dark) 0.6f else 0.9f))
                                        .padding(horizontal = 10.dp, vertical = 3.dp),
                                ) {
                                    Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                                    Text("逾期", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                                    Text("${rows.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                                }
                            } else {
                                Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(6.dp))
                                Text("${rows.size}", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.weight(1f))
                            Icon(
                                if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
                                if (collapsed) "展开分组" else "收起分组",
                                Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                    if (!collapsed) {
                        items(rows.size, key = { "task-${rows[it]._id}" }) { i ->
                            TaskRow(
                                dark = dark,
                                t = rows[i],
                                subProgress = subCountsByTask[rows[i]._id],
                                project = rows[i].project_id?.let { projectsById[it] },
                                selecting = selecting,
                                isSelected = rows[i]._id in selected,
                                onToggle = { toggleSelect(rows[i]._id) },
                                onToggleDone = { toggleDone(rows[i]) },
                                onDelete = { deleteFor = rows[i] },
                                onBump = onBump,
                                onEdit = onEdit,
                                onOpenProject = { id -> onOpenList("project:$id") },
                            )
                        }
                    }
                    item(key = "foot-$name") { Spacer(Modifier.height(4.dp)) }
                }
            }
            }

            if (selecting) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { selected = groups.flatMap { it.second }.map { it._id }.toSet() }) { Text("全选", maxLines = 1, softWrap = false) }
                        TextButton(onClick = { showReschedule = true }) { Text("改期", maxLines = 1, softWrap = false) }
                        TextButton(onClick = { batchComplete() }) { Text("完成", maxLines = 1, softWrap = false) }
                        TextButton(onClick = { batchDelete() }) { Text("删除", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false) }
                    }
                    IconButton(onClick = { selected = setOf() }) { Icon(Icons.Filled.Close, "退出选择") }
                }
            }
            } // calendarMode 列表态
        }
    }

    if (showReschedule) {
        val defaultDateMillis = remember(showReschedule) {
            Ui.local(System.currentTimeMillis()).date
                .atStartOfDayIn(TimeZone.UTC)
                .toEpochMilliseconds()
        }
        val state = rememberDatePickerState(initialSelectedDateMillis = defaultDateMillis)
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
                            val od = t.due?.let { Ui.local(it) }
                            val nd = date.atTime(od?.hour ?: 9, od?.minute ?: 0).toInstant(Ui.zone).toEpochMilliseconds()
                            val ne = t.end?.takeIf { it > 0L }?.let { val oe = Ui.local(it); date.atTime(oe.hour, oe.minute).toInstant(Ui.zone).toEpochMilliseconds() }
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

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TaskRow(
    dark: Boolean,
    t: Tasks,
    subProgress: Pair<Int, Int>?,
    project: io.github.wufei.yiqi.db.Projects?,
    selecting: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit,
    onToggleDone: () -> Unit,
    onDelete: () -> Unit,
    onBump: () -> Unit,
    onEdit: (Long, Long?, Long?, Long?) -> Unit,
    onOpenProject: (Long) -> Unit,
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
                        .background(MaterialTheme.colorScheme.error, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 20.dp), tint = MaterialTheme.colorScheme.onError)
                }
            }
        },
    ) {
        val taskCardShape = RoundedCornerShape(18.dp)
        val cardSurface = MaterialTheme.colorScheme.surface
        val highPriority = !done && t.priority == 3L
        val midPriority = !done && t.priority == 2L
        // 高优先级：整张卡加一层极淡红底 + 红色描边，远看就能从一列白卡里分辨出来。
        val cardColor = if (highPriority) {
            Pal.priorityHigh.copy(alpha = if (dark) 0.08f else 0.05f).compositeOver(cardSurface)
        } else {
            cardSurface
        }
        val cardBorder = when {
            highPriority -> BorderStroke(1.2.dp, Pal.priorityHigh.copy(alpha = if (dark) 0.6f else 0.45f))
            midPriority -> BorderStroke(1.dp, Pal.priorityMid.copy(alpha = if (dark) 0.5f else 0.35f))
            else -> Pal.softCardBorder(MaterialTheme.colorScheme)
        }
        androidx.compose.material3.Surface(
            shape = taskCardShape,
            color = cardColor,
            border = cardBorder,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                .toyShadow(taskCardShape, 2.dp)
                .dissolvable("task-${t._id}"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .combinedClickable(
                        onClick = { if (selecting) onToggle() else onEdit(t._id, null, null, null) },
                        onLongClick = { onToggle() },
                    )
                    // start 收紧到 8dp：保留 48dp 触摸热区，圆环与分组标题视觉对齐更利落
                    .heightIn(min = 56.dp)
                    .padding(start = 8.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            ) {
                if (selecting) {
                    Checkbox(isSelected, onCheckedChange = { onToggle() })
                    Spacer(Modifier.width(8.dp))
                } else {
                    val ring = if (done) MaterialTheme.colorScheme.primary else Pal.priorityRing(t.priority, dark)
                    Box(
                        Modifier.size(48.dp)
                            .semantics { contentDescription = t.title }
                            .toggleable(value = done, role = Role.Checkbox, onValueChange = { onToggleDone() }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(22.dp)
                                .background(if (done) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
                                .border(
                                    width = when {
                                        done -> 1.8.dp
                                        t.priority == 3L -> 3.dp
                                        t.priority == 2L -> 2.3.dp
                                        else -> 1.8.dp
                                    },
                                    color = ring,
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (done) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        t.title, style = MaterialTheme.typography.bodyLarge,
                        fontWeight = when {
                            done -> FontWeight.Normal
                            t.priority == 3L -> FontWeight.SemiBold
                            else -> FontWeight.Medium
                        },
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    val hasDuePill = t.due != null && !done
                    val hasPriorityTag = !done && t.priority >= 2L
                    val hasSubPill = subProgress != null && subProgress.second > 0
                    val hasProjectPill = project != null
                    if (hasDuePill || hasPriorityTag || hasSubPill || hasProjectPill) {
                        FlowRow(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            if (hasPriorityTag) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Pal.priorityTint(t.priority, dark))
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        if (t.priority == 3L) "高优先级" else "中优先级",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Pal.priorityInk(t.priority, dark),
                                    )
                                }
                            }
                            // 彩色项目胶囊：项目色圆点 + 项目名，点按跳回项目详情
                            if (project != null) {
                                val pc = Pal.paint(Color(project.color.toInt()), dark)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(pc.copy(alpha = if (dark) 0.24f else 0.15f))
                                        .clickable { onOpenProject(project._id) }
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                ) {
                                    Box(Modifier.size(7.dp).background(pc, CircleShape))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        project.title,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = pc,
                                        maxLines = 1,
                                    )
                                }
                            }
                            if (hasDuePill) {
                                val due = t.due!!
                                val now = System.currentTimeMillis()
                                // 逾期看截止时间：有结束时间就按 end，和 TaskGrouper 同一口径。
                                val deadline = t.end?.takeIf { it > 0L } ?: due
                                val missed = deadline < now
                                val missedBeforeToday = missed &&
                                    deadline < Ui.local(now).date.atStartOfDayIn(Ui.zone).toEpochMilliseconds()
                                val label = when {
                                    missedBeforeToday -> "逾期 · "
                                    missed -> "已过 · "
                                    else -> ""
                                } + Ui.dueTag(due) + (t.end?.takeIf { it > 0L }?.let { " – " + Ui.time(it) } ?: "")
                                val pillBg = if (missed) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                val pillFg = if (missed) MaterialTheme.colorScheme.onError
                                else MaterialTheme.colorScheme.onPrimaryContainer
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(pillBg)
                                        .padding(horizontal = 10.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        label,
                                        fontSize = 12.sp,
                                        fontWeight = if (missed) FontWeight.SemiBold else FontWeight.Medium,
                                        color = pillFg,
                                    )
                                }
                            }
                            if (subProgress != null && subProgress.second > 0) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        "子任务 ${subProgress.first}/${subProgress.second}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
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
            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
