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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskReschedule
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions

/** 待办页：列表⇄日历双态。FAB 新建（与记事页一致）+ 分组列表 + 批量操作 + 搜索。项目视图路由到 ProjectsScreen。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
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
    onOpenNote: (Long) -> Unit = {},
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
            onOpenNote = onOpenNote,
            onEdit = onEdit,
        )
        return
    }
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val snapshot = remember(dataVersion) { AndroidDataCache.getOrLoad(app.db, dataVersion) }
    val all = snapshot.aliveTasks
    // 项目胶囊：project_id != null 的任务卡显示所属项目（点按回跳项目详情）
    val projectsById = snapshot.projectsById
    val subCountsByTask = snapshot.subCountsByTask

    var selected by remember { mutableStateOf(setOf<Long>()) }
    var manualCollapsed by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var showReschedule by remember { mutableStateOf(false) }
    var calendarMode by remember { mutableStateOf(false) }
    var planQuadrantMode by remember { mutableStateOf(true) }
    var focusedQuadrant by remember { mutableStateOf<TaskGrouper.PlanQuadrant?>(null) }
    var filterSpec by remember { mutableStateOf(TaskGrouper.TaskFilterSpec()) }
    var showFilterSheet by remember { mutableStateOf(false) }
    // 当前今日视图内仍有效且未完成的任务 ID 集合：用于裁剪今日重点中的失效 ID，避免名额泄漏
    val validTodayUndoneIds = remember(all, dataVersion) {
        TaskGrouper.group(all, "today", Ui.zone, System.currentTimeMillis())
            .flatMap { it.second }
            .filter { it.done == 0L }
            .mapTo(HashSet()) { it._id }
    }
    var todayFocusIds by remember(dataVersion) { mutableStateOf(AndroidTodayFocus.load(app, validTodayUndoneIds)) }
    // 日历选中日期提升到页面层：FAB 新建时按它预填开始日期
    var calendarSelected by remember { mutableStateOf(Ui.local(System.currentTimeMillis()).date) }
    // 左滑删除的确认对象；与想法页同构：滑到底弹确认框，软删进回收站
    var deleteFor by remember { mutableStateOf<Tasks?>(null) }
    // 从抽屉切换视图时退出日历态回列表
    LaunchedEffect(listKey) {
        calendarMode = false
        focusedQuadrant = null
        filterSpec = TaskGrouper.TaskFilterSpec()
    }

    fun showUndo(entry: TaskUndoEntry) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = entry.message,
                actionLabel = "撤销",
                duration = SnackbarDuration.Short,
            )
            if (res == SnackbarResult.ActionPerformed) {
                entry.restore(app.db, System.currentTimeMillis())
                Reminders.rescheduleAll(app)
                onBump()
            }
        }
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
        selected.forEach { ProjectActions.softDeleteMainTask(app.db, it, now) }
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

    // 点行首圆圈：直接切换完成态并支持撤销，不进编辑器
    fun toggleDone(t: Tasks) {
        val undo = undoCompleteEntry(t)
        val now = System.currentTimeMillis()
        if (t.done == 0L) app.db.yiqi.tasksQueries.markCompleted(now, now, t._id)
        else app.db.yiqi.tasksQueries.unmarkTask(now, t._id)
        Reminders.rescheduleAll(app)
        onBump()
        showUndo(undo)
    }

    fun quickReschedule(t: Tasks, due: Long, label: String) {
        val undo = undoScheduleEntry(t, label)
        val now = System.currentTimeMillis()
        ProjectActions.scheduleMainTask(app.db, t._id, due, null, now)
        Reminders.rescheduleAll(app)
        onBump()
        showUndo(undo)
    }

    fun quickPriority(t: Tasks, prio: Long) {
        val undo = undoPriorityEntry(t, prio)
        val now = System.currentTimeMillis()
        app.db.yiqi.tasksQueries.updateOneOff(t.title, t.note, prio, t.due, t.end?.takeIf { it > 0L }, t.list_id, now, t._id)
        onBump()
        showUndo(undo)
    }

    fun quickExecStatus(t: Tasks, st: Long) {
        val undo = undoExecStatusEntry(t, st)
        val now = System.currentTimeMillis()
        ProjectActions.setTaskExecStatus(app.db, t._id, st, now)
        Reminders.rescheduleAll(app)
        onBump()
        showUndo(undo)
    }

    val activeFilterCount = listOf(
        filterSpec.projectId != null || filterSpec.onlyNoProject,
        filterSpec.priority != null,
        filterSpec.onlyWithReminders,
        filterSpec.onlyWithSubtasks,
    ).count { it }

    // 已生效筛选统一在列表态与「计划·三象限」共用
    val filteredAll = remember(all, filterSpec, snapshot) {
        if (filterSpec.isDefault) all
        else TaskGrouper.filterTasks(all, filterSpec, snapshot.reminderTaskIds, snapshot.subtaskTaskIds)
    }

    Scaffold(
        // 外层 Scaffold 已消费系统栏 inset，这里关掉避免双重状态栏留白
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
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
                    if (!calendarMode && listKey in setOf("today", "week", "plan")) {
                        TextButton(onClick = { showFilterSheet = true }) {
                            Text(if (activeFilterCount > 0) "筛选 $activeFilterCount" else "筛选", maxLines = 1)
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

            // 已生效筛选可关闭胶囊条（列表态与计划·三象限共用）
            if (!calendarMode && !filterSpec.isDefault && listKey in setOf("today", "week", "plan")) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    if (filterSpec.onlyNoProject) {
                        RemovableFilterChip("无项目") { filterSpec = filterSpec.copy(onlyNoProject = false) }
                    } else filterSpec.projectId?.let { pid ->
                        val pname = projectsById[pid]?.title ?: "项目"
                        RemovableFilterChip("项目·$pname") { filterSpec = filterSpec.copy(projectId = null) }
                    }
                    filterSpec.priority?.let { p ->
                        val pl = when (p) { 3L -> "高"; 2L -> "中"; else -> "低/无" }
                        RemovableFilterChip("优先级·$pl") { filterSpec = filterSpec.copy(priority = null) }
                    }
                    if (filterSpec.onlyWithReminders) {
                        RemovableFilterChip("有提醒") { filterSpec = filterSpec.copy(onlyWithReminders = false) }
                    }
                    if (filterSpec.onlyWithSubtasks) {
                        RemovableFilterChip("有子任务") { filterSpec = filterSpec.copy(onlyWithSubtasks = false) }
                    }
                    TextButton(
                        onClick = { filterSpec = TaskGrouper.TaskFilterSpec() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) { Text("清空", fontSize = 12.sp) }
                }
            }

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
                val buckets = remember(filteredAll, dataVersion) {
                    TaskGrouper.planQuadrants(filteredAll, Ui.zone, System.currentTimeMillis())
                }
                if (buckets.all { it.tasks.isEmpty() } && !filterSpec.isDefault) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                            Text(
                                "当前筛选条件下没有待办",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(4.dp))
                            TextButton(onClick = { filterSpec = TaskGrouper.TaskFilterSpec() }) { Text("清除筛选") }
                        }
                    }
                } else {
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
                        val undo = undoPriorityEntry(task, target.priorityValue)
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
                        showUndo(undo)
                    },
                    onDeleteTask = { deleteFor = it },
                    onOpenProject = { onOpenList("project:$it") },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                }
            } else {
            val groups = remember(filteredAll, listKey, dataVersion) {
                TaskGrouper.group(filteredAll, listKey, Ui.zone, System.currentTimeMillis())
            }
            val focusTasks = remember(groups, todayFocusIds, listKey) {
                if (listKey != "today") emptyList()
                else {
                    val flat = groups.flatMap { it.second }
                    val byId = flat.associateBy { it._id }
                    todayFocusIds.mapNotNull { byId[it] }.filter { it.done == 0L }
                }
            }
            val focusIdSet = remember(focusTasks) { focusTasks.map { it._id }.toSet() }
            val visibleGroups = remember(groups, focusIdSet) {
                if (focusIdSet.isEmpty()) groups
                else groups.mapNotNull { (name, rows) ->
                    val rest = rows.filterNot { it._id in focusIdSet }
                    if (rest.isEmpty()) null else name to rest
                }
            }
            // 今日轻量概览条：显示今日已完成/待办总数，含逾期时可点直达逾期分组
            if (listKey == "today" && !selecting) {
                val anchors = remember(dataVersion) {
                    io.github.wufei.yiqi.core.TaskTime.dayAnchors(Ui.zone, System.currentTimeMillis())
                }
                val todayDoneCount = remember(all, anchors) {
                    all.count { t ->
                        t.done != 0L && (t.completed ?: 0L) in anchors.todayStart until anchors.tomorrowStart
                    }
                }
                val todayPendingCount = remember(groups) {
                    groups.sumOf { it.second.size }
                }
                val overdueCount = remember(groups) {
                    groups.firstOrNull { it.first == "逾期" }?.second?.size ?: 0
                }
                val totalToday = todayDoneCount + todayPendingCount
                if (totalToday > 0) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    "今日进度 $todayDoneCount/$totalToday",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                if (overdueCount > 0) {
                                    Text(
                                        "逾期 $overdueCount",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = if (dark) 0.55f else 0.85f))
                                            .clickable {
                                                manualCollapsed = manualCollapsed + ("$listKey|逾期" to false)
                                                scope.launch { listState.animateScrollToItem(0) }
                                            }
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { todayDoneCount.toFloat() / totalToday.coerceAtLeast(1) },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
                            )
                        }
                    }
                }
            }
            if (groups.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    // 新建/编辑弹窗打开时隐藏，避免小云朵从弹窗上方“半遮半露”地穿帮
                    if (!editorOpen) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                            TaskMascot(size = 104.dp, dark = dark)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                when {
                                    !filterSpec.isDefault -> "当前筛选条件下没有待办"
                                    listKey == "today" -> "今天没任务，小云朵也放假啦～"
                                    else -> "暂无待办"
                                },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(4.dp))
                            if (!filterSpec.isDefault) {
                                TextButton(onClick = { filterSpec = TaskGrouper.TaskFilterSpec() }) { Text("清除筛选") }
                            } else {
                                Text(
                                    if (listKey == "today") "点右下角 + 给今天安排件小事" else "轻点右下角 + 添加新计划",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            } else {
            LazyColumn(state = listState, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 84.dp)) {
                if (focusTasks.isNotEmpty()) {
                    item(key = "head-focus") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
                        ) {
                            Icon(Icons.Filled.Star, null, Modifier.size(15.dp), tint = if (dark) Toy.sunny else Toy.sunnyDeep)
                            Spacer(Modifier.width(5.dp))
                            Text("今日重点 ${focusTasks.size}/${AndroidTodayFocus.MAX_COUNT}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(focusTasks.size, key = { "focus-${focusTasks[it]._id}" }) { i ->
                        val t = focusTasks[i]
                        TaskRow(
                            dark = dark,
                            t = t,
                            subProgress = subCountsByTask[t._id],
                            project = t.project_id?.let { projectsById[it] },
                            isTodayView = true,
                            isFocused = true,
                            selecting = selecting,
                            isSelected = t._id in selected,
                            onToggle = { toggleSelect(t._id) },
                            onToggleDone = { toggleDone(t) },
                            onToggleFocus = {
                                val (_, next) = AndroidTodayFocus.toggle(app, t._id, validTodayUndoneIds)
                                todayFocusIds = next
                            },
                            onQuickReschedule = { due, lbl -> quickReschedule(t, due, lbl) },
                            onQuickPriority = { prio -> quickPriority(t, prio) },
                            onQuickExecStatus = { st -> quickExecStatus(t, st) },
                            onReturnToIdea = {
                                IdeaActions.returnTaskToIdea(app.db, t._id, System.currentTimeMillis())
                                Reminders.rescheduleAll(app)
                                onBump()
                                scope.launch { snackbarHostState.showSnackbar("已退回想法") }
                            },
                            onDelete = { deleteFor = t },
                            onBump = onBump,
                            onEdit = onEdit,
                            onOpenProject = { id -> onOpenList("project:$id") },
                        )
                    }
                }
                visibleGroups.forEach { (name, rows) ->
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
                            val t = rows[i]
                            TaskRow(
                                dark = dark,
                                t = t,
                                subProgress = subCountsByTask[t._id],
                                project = t.project_id?.let { projectsById[it] },
                                isTodayView = listKey == "today",
                                isFocused = t._id in todayFocusIds,
                                selecting = selecting,
                                isSelected = t._id in selected,
                                onToggle = { toggleSelect(t._id) },
                                onToggleDone = { toggleDone(t) },
                                onToggleFocus = {
                                    val (ok, next) = AndroidTodayFocus.toggle(app, t._id, validTodayUndoneIds)
                                    todayFocusIds = next
                                    if (!ok) {
                                        scope.launch { snackbarHostState.showSnackbar("今日重点最多标记 3 项") }
                                    }
                                },
                                onQuickReschedule = { due, lbl -> quickReschedule(t, due, lbl) },
                                onQuickPriority = { prio -> quickPriority(t, prio) },
                                onQuickExecStatus = { st -> quickExecStatus(t, st) },
                                onReturnToIdea = {
                                    IdeaActions.returnTaskToIdea(app.db, t._id, System.currentTimeMillis())
                                    Reminders.rescheduleAll(app)
                                    onBump()
                                    scope.launch { snackbarHostState.showSnackbar("已退回想法") }
                                },
                                onDelete = { deleteFor = t },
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
                        TaskReschedule.rescheduleTasksToDate(app.db, selected, date, Ui.zone, now)
                        Reminders.rescheduleAll(app)
                        selected = setOf(); showReschedule = false; onBump()
                    }
                }) { Text("改期") }
            },
            dismissButton = { TextButton(onClick = { showReschedule = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }

    deleteFor?.let { target ->
        DeleteTaskDialog(
            t = target,
            onBump = {
                onBump()
                showUndo(undoDeleteEntry(target))
            },
            onDismiss = { deleteFor = null },
        )
    }

    if (showFilterSheet) {
        TaskFilterSheet(
            dark = dark,
            spec = filterSpec,
            projects = snapshot.activeProjects,
            onChange = { filterSpec = it },
            onDismiss = { showFilterSheet = false },
        )
    }
}

@Composable
private fun RemovableFilterChip(label: String, onRemove: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
            .clickable(onClick = onRemove)
            .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Icon(Icons.Filled.Close, "移除筛选", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TaskFilterSheet(
    dark: Boolean,
    spec: TaskGrouper.TaskFilterSpec,
    projects: List<io.github.wufei.yiqi.db.Projects>,
    onChange: (TaskGrouper.TaskFilterSpec) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("筛选待办", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (!spec.isDefault) {
                    TextButton(onClick = { onChange(TaskGrouper.TaskFilterSpec()) }) { Text("重置") }
                }
            }
            Text("优先级", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(null to "全部", 3L to "高", 2L to "中", 0L to "低/无").forEach { (p, label) ->
                    ToyChoicePill(
                        label = label,
                        selected = spec.priority == p,
                        onClick = { onChange(spec.copy(priority = p)) },
                        selectedFill = Toy.macaronBlue,
                        selectedText = Toy.macaronBlueDeep,
                    )
                }
            }
            Text("项目归属", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ToyChoicePill(
                    label = "全部",
                    selected = spec.projectId == null && !spec.onlyNoProject,
                    onClick = { onChange(spec.copy(projectId = null, onlyNoProject = false)) },
                    selectedFill = Toy.macaronBlue,
                    selectedText = Toy.macaronBlueDeep,
                )
                ToyChoicePill(
                    label = "无项目",
                    selected = spec.onlyNoProject,
                    onClick = { onChange(spec.copy(projectId = null, onlyNoProject = true)) },
                    selectedFill = Toy.macaronBlue,
                    selectedText = Toy.macaronBlueDeep,
                )
                projects.forEach { proj ->
                    ToyChoicePill(
                        label = proj.title,
                        selected = spec.projectId == proj._id && !spec.onlyNoProject,
                        onClick = { onChange(spec.copy(projectId = proj._id, onlyNoProject = false)) },
                        selectedFill = Toy.macaronBlue,
                        selectedText = Toy.macaronBlueDeep,
                    )
                }
            }
            Text("附加条件", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ToyChoicePill(
                    label = "有提醒",
                    selected = spec.onlyWithReminders,
                    onClick = { onChange(spec.copy(onlyWithReminders = !spec.onlyWithReminders)) },
                    selectedFill = Toy.macaronBlue,
                    selectedText = Toy.macaronBlueDeep,
                )
                ToyChoicePill(
                    label = "有子任务",
                    selected = spec.onlyWithSubtasks,
                    onClick = { onChange(spec.copy(onlyWithSubtasks = !spec.onlyWithSubtasks)) },
                    selectedFill = Toy.macaronBlue,
                    selectedText = Toy.macaronBlueDeep,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ToySavePill(enabled = true, label = "完成", onClick = onDismiss)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TaskRow(
    dark: Boolean,
    t: Tasks,
    subProgress: Pair<Int, Int>?,
    project: io.github.wufei.yiqi.db.Projects?,
    isTodayView: Boolean = false,
    isFocused: Boolean = false,
    selecting: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit,
    onToggleDone: () -> Unit,
    onToggleFocus: () -> Unit = {},
    onQuickReschedule: (Long, String) -> Unit = { _, _ -> },
    onQuickPriority: (Long) -> Unit = {},
    onQuickExecStatus: (Long) -> Unit = {},
    onReturnToIdea: () -> Unit = {},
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
                    val hasExecTag = !done && ProjectMath.TaskExecStatus.normalize(t.exec_status, t.done).let {
                        it == ProjectMath.TaskExecStatus.IN_PROGRESS || it == ProjectMath.TaskExecStatus.WAITING
                    }
                    val hasSubPill = subProgress != null && subProgress.second > 0
                    val hasProjectPill = project != null
                    if (hasDuePill || hasPriorityTag || hasExecTag || hasSubPill || hasProjectPill) {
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
                            if (hasExecTag) {
                                ExecStatusBadge(
                                    execStatus = t.exec_status,
                                    done = t.done,
                                    followUpDate = t.follow_up_date,
                                    dark = dark,
                                )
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
                if (!selecting) {
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.MoreVert, "更多操作", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (isTodayView && !done) {
                                DropdownMenuItem(
                                    text = { Text(if (isFocused) "取消今日重点" else "设为今日重点") },
                                    onClick = { menuOpen = false; onToggleFocus() },
                                )
                                HorizontalDivider()
                            }
                            if (!done) {
                                val now = System.currentTimeMillis()
                                val todayDate = Ui.local(now).date
                                DropdownMenuItem(
                                    text = { Text("改期到今天") },
                                    onClick = { menuOpen = false; onQuickReschedule(defaultTodayDueMillis(now), "今天") },
                                )
                                DropdownMenuItem(
                                    text = { Text("改期到明天 09:00") },
                                    onClick = { menuOpen = false; onQuickReschedule(androidTomorrow9amMillis(), "明天") },
                                )
                                DropdownMenuItem(
                                    text = { Text("延后 1 小时") },
                                    onClick = {
                                        menuOpen = false
                                        val base = maxOf(t.due ?: now, now)
                                        onQuickReschedule(base + 3_600_000L, "1 小时后")
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("改期到下周") },
                                    onClick = {
                                        menuOpen = false
                                        val nextWeek = todayDate.plus(DatePeriod(days = 7)).atTime(9, 0).toInstant(Ui.zone).toEpochMilliseconds()
                                        onQuickReschedule(nextWeek, "下周")
                                    },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("优先级：高") }, onClick = { menuOpen = false; onQuickPriority(3L) })
                                DropdownMenuItem(text = { Text("优先级：中") }, onClick = { menuOpen = false; onQuickPriority(2L) })
                                DropdownMenuItem(text = { Text("优先级：无") }, onClick = { menuOpen = false; onQuickPriority(0L) })
                                HorizontalDivider()
                                val curStatus = ProjectMath.TaskExecStatus.normalize(t.exec_status, t.done)
                                if (curStatus != ProjectMath.TaskExecStatus.IN_PROGRESS) {
                                    DropdownMenuItem(text = { Text("标为进行中") }, onClick = { menuOpen = false; onQuickExecStatus(ProjectMath.TaskExecStatus.IN_PROGRESS) })
                                }
                                if (curStatus != ProjectMath.TaskExecStatus.WAITING) {
                                    DropdownMenuItem(text = { Text("标为等待反馈") }, onClick = { menuOpen = false; onQuickExecStatus(ProjectMath.TaskExecStatus.WAITING) })
                                }
                                DropdownMenuItem(text = { Text("退回想法") }, onClick = { menuOpen = false; onReturnToIdea() })
                                HorizontalDivider()
                            }
                            DropdownMenuItem(
                                text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; onDelete() },
                            )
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
                    ProjectActions.softDeleteMainTask(app.db, t._id, now)
                    Reminders.rescheduleAll(app)
                    onBump()
                }
                if (dissolve != null) dissolve.trigger("task-${t._id}", DissolvePreset.SHATTER, commit) else commit()
            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
