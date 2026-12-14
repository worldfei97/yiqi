@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskReschedule
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.coroutines.delay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 项目视图：任何拥有 ≥ 1 条子任务的待办自动成为项目待办（支持任意层级子任务树与子任务高/中/低优先级）。
 * 顶部支持在「列表 / 三象图 / 连接图」三种展示方式间切换。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsPane(
    dark: Boolean,
    version: Long,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchFocus: FocusRequester,
    focusedTaskId: Long?,
    onFocusTaskChange: (Long?) -> Unit,
    onEditTask: (taskId: Long, prefillDue: Long?, prefillPriority: Long?, focusSubtask: Boolean) -> Unit,
    onModalStateChange: (Boolean) -> Unit = {},
) {
    val db = DesktopApp.db
    val allTasks = remember(version) {
        db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
    }
    val allSubs = remember(version) {
        db.yiqi.subsQueries.selectAllSubs().executeAsList().filter { it.deleted == 0L }
    }

    var viewMode by remember { mutableStateOf(ProjectViewMode.LIST) }
    var quadrantMode by remember { mutableStateOf(ProjectQuadrantMode.BY_PROJECT) }
    var statusFilter by remember { mutableStateOf(ProjectStatusFilter.ACTIVE) }
    var expandedIds by remember { mutableStateOf(setOf<Long>()) }
    var collapsedSubIds by remember { mutableStateOf(setOf<Long>()) }
    var graphCollapsedIds by remember { mutableStateOf<Set<String>?>(null) }
    var deletingTask by remember { mutableStateOf<Tasks?>(null) }
    var deletingSub by remember { mutableStateOf<Pair<Subs, Int>?>(null) }

    val nowMs = System.currentTimeMillis()
    val allItems = remember(allTasks, allSubs, version) {
        ProjectTaskModel.collect(allTasks, allSubs, desktopZone, nowMs)
    }
    val visibleItems = remember(allItems, statusFilter, searchQuery, version) {
        ProjectTaskModel.filter(allItems, statusFilter, searchQuery, desktopZone, System.currentTimeMillis())
    }
    val activeCount = remember(allItems) { allItems.count { it.task.done == 0L } }

    // 连接图默认展开前 6 个进行中项目（且子任务节点默认展开）
    val effectiveGraphCollapsed = remember(graphCollapsedIds, visibleItems) {
        graphCollapsedIds ?: run {
            val defaultExpanded = visibleItems.filter { it.task.done == 0L }.take(6).map { it.task._id }.toSet()
            visibleItems.filter { it.task._id !in defaultExpanded }.map { "p-${it.task._id}" }.toSet()
        }
    }

    LaunchedEffect(focusedTaskId) {
        if (focusedTaskId != null) {
            expandedIds = expandedIds + focusedTaskId
            graphCollapsedIds = effectiveGraphCollapsed - "p-$focusedTaskId"
        }
    }

    LaunchedEffect(deletingTask, deletingSub) {
        onModalStateChange(deletingTask != null || deletingSub != null)
    }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    fun toggleTaskDone(item: ProjectTaskItem) {
        val now = System.currentTimeMillis()
        val markDone = item.task.done == 0L
        ProjectActions.setMainTaskDone(db, item.task._id, markDone, now)
        if (markDone) {
            DesktopPetController.onYiqiGoalCompleted(item.task.title)
        }
        DesktopApp.bump()
    }

    fun updateTaskPriority(item: ProjectTaskItem, priority: Long) {
        val t = item.task
        val now = System.currentTimeMillis()
        db.yiqi.tasksQueries.updateOneOff(
            t.title,
            t.note,
            Pal.normalizePriority(priority),
            t.due,
            t.end?.takeIf { it > 0L },
            t.list_id,
            now,
            t._id,
        )
        DesktopApp.bump()
    }

    fun requestDeleteSub(sub: Subs) {
        val descCount = ProjectActions.countSubtaskDescendants(db, sub._id)
        if (descCount > 0) {
            deletingSub = sub to descCount
        } else {
            ProjectActions.softDeleteSubtaskCascade(db, sub._id, System.currentTimeMillis())
            DesktopApp.bump()
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(
            Modifier
                .widthIn(max = if (viewMode == ProjectViewMode.LIST) 1180.dp else 1560.dp)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            val compactBar = maxWidth < 720.dp
            var compactSearchExpanded by remember { mutableStateOf(false) }
            LaunchedEffect(compactBar, searchQuery) {
                if (compactBar && searchQuery.isNotBlank()) compactSearchExpanded = true
            }
            LaunchedEffect(compactSearchExpanded) {
                if (compactBar && compactSearchExpanded) {
                    delay(30)
                    runCatching { searchFocus.requestFocus() }
                }
            }
            Column(Modifier.fillMaxSize()) {
            // 顶部标题栏 + 三视图切换 + 搜索 + 新建项目待办
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("项目", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                if (!compactBar) {
                    Spacer(Modifier.width(14.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.width(234.dp)) {
                        listOf(
                            ProjectViewMode.LIST to "列表",
                            ProjectViewMode.QUADRANTS to "三象图",
                            ProjectViewMode.GRAPH to "连接图",
                        ).forEachIndexed { idx, (mode, label) ->
                            SegmentedButton(
                                selected = viewMode == mode,
                                onClick = { viewMode = mode },
                                icon = {},
                                shape = SegmentedButtonDefaults.itemShape(idx, 3),
                            ) { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                val showSearchBox = !compactBar || compactSearchExpanded || searchQuery.isNotBlank()
                if (showSearchBox) {
                    DesktopSearchBox(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        placeholder = if (compactBar) "搜索项目" else "搜索项目与子任务 (Ctrl+F)",
                        focusRequester = searchFocus,
                        modifier = Modifier.widthIn(min = 140.dp, max = if (compactBar) 174.dp else 230.dp)
                            .width(if (compactBar) 170.dp else 230.dp),
                    )
                    if (compactBar) {
                        Spacer(Modifier.width(2.dp))
                        DesktopTooltip("收起搜索") {
                            IconButton(
                                onClick = {
                                    if (searchQuery.isNotEmpty()) onSearchChange("")
                                    compactSearchExpanded = false
                                },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Filled.Close, "收起搜索", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                    Spacer(Modifier.width(if (compactBar) 2.dp else 8.dp))
                } else {
                    DesktopTooltip("搜索项目与子任务 (Ctrl+F)") {
                        IconButton(
                            onClick = { compactSearchExpanded = true },
                            modifier = Modifier.size(36.dp)
                                .focusRequester(searchFocus)
                                .onFocusChanged { if (it.isFocused) compactSearchExpanded = true },
                        ) {
                            Icon(Icons.Filled.Search, "搜索项目", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Button(
                    onClick = { onEditTask(-1L, null, null, true) },
                    shape = RoundedCornerShape(Pal.radiusCapsule),
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建项目待办", maxLines = 1, softWrap = false)
                }
            }

            if (compactBar) {
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 234.dp).fillMaxWidth()) {
                    listOf(
                        ProjectViewMode.LIST to "列表",
                        ProjectViewMode.QUADRANTS to "三象图",
                        ProjectViewMode.GRAPH to "连接图",
                    ).forEachIndexed { idx, (mode, label) ->
                        SegmentedButton(
                            selected = viewMode == mode,
                            onClick = { viewMode = mode },
                            icon = {},
                            shape = SegmentedButtonDefaults.itemShape(idx, 3),
                        ) { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            // 二级过滤条 + 视图模式副切换：筛选区可横向滚动，右侧「全部展开」始终保留在可视区
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                ) {
                listOf(
                    ProjectStatusFilter.ACTIVE to if (activeCount > 0) "进行中 $activeCount" else "进行中",
                    ProjectStatusFilter.ALL to "全部",
                    ProjectStatusFilter.DONE to "已完成",
                ).forEach { (filter, label) ->
                    FilterPill(
                        label = label,
                        selected = statusFilter == filter,
                        accent = Candy.main(DomainKind.TASK),
                        dark = dark,
                        onClick = { statusFilter = filter },
                    )
                    Spacer(Modifier.width(6.dp))
                }

                if (viewMode == ProjectViewMode.QUADRANTS) {
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.width(1.dp).height(16.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    Spacer(Modifier.width(10.dp))
                    listOf(
                        ProjectQuadrantMode.BY_PROJECT to "按项目优先级",
                        ProjectQuadrantMode.BY_SUBTASK to "按子任务优先级",
                    ).forEach { (mode, label) ->
                        FilterPill(
                            label = label,
                            selected = quadrantMode == mode,
                            accent = MaterialTheme.colorScheme.primary,
                            dark = dark,
                            onClick = { quadrantMode = mode },
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                }

                if (focusedTaskId != null) {
                    val focusedItem = allItems.firstOrNull { it.task._id == focusedTaskId }
                    if (focusedItem != null) {
                        Spacer(Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .widthIn(max = 240.dp)
                                .clip(RoundedCornerShape(Pal.radiusCapsule))
                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                .clickable { onFocusTaskChange(null) }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "已定位：${focusedItem.task.title}  ✕",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                }
                if (viewMode == ProjectViewMode.LIST && visibleItems.isNotEmpty()) {
                    TextButton(onClick = {
                        expandedIds = if (expandedIds.isEmpty()) {
                            visibleItems.map { it.task._id }.toSet()
                        } else {
                            emptySet()
                        }
                    }) { Text(if (expandedIds.isEmpty()) "全部展开" else "全部收起", maxLines = 1, softWrap = false) }
                }
            }

            Spacer(Modifier.height(10.dp))

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (viewMode) {
                    ProjectViewMode.LIST -> {
                        if (visibleItems.isEmpty()) {
                            EmptyMascotState(
                                text = when {
                                    searchQuery.isNotBlank() -> "没有匹配的项目待办"
                                    statusFilter == ProjectStatusFilter.DONE -> "还没有已完成的项目待办"
                                    else -> "还没有项目待办"
                                },
                                kind = DomainKind.TASK,
                                hint = "给任意待办添加子任务后，会自动归入「项目」并支持多级拆解与优先级管理",
                            )
                        } else {
                            val listState = rememberLazyListState()
                            Box(Modifier.fillMaxSize()) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    items(visibleItems.size, key = { "pt-${visibleItems[it].task._id}" }) { idx ->
                                        val item = visibleItems[idx]
                                        ProjectTaskListCard(
                                            dark = dark,
                                            item = item,
                                            expanded = item.task._id in expandedIds,
                                            collapsedSubIds = collapsedSubIds,
                                            highlighted = focusedTaskId == item.task._id,
                                            onToggleExpand = {
                                                val id = item.task._id
                                                expandedIds = if (id in expandedIds) expandedIds - id else expandedIds + id
                                            },
                                            onToggleSubCollapse = { subId ->
                                                collapsedSubIds = if (subId in collapsedSubIds) {
                                                    collapsedSubIds - subId
                                                } else {
                                                    collapsedSubIds + subId
                                                }
                                            },
                                            onToggleDone = { toggleTaskDone(item) },
                                            onEdit = { onEditTask(item.task._id, null, null, false) },
                                            onChangePriority = { p -> updateTaskPriority(item, p) },
                                            onFocusInGraph = {
                                                onFocusTaskChange(item.task._id)
                                                viewMode = ProjectViewMode.GRAPH
                                            },
                                            onSchedule = { date ->
                                                val now = System.currentTimeMillis()
                                                if (item.task.due != null) {
                                                    TaskReschedule.rescheduleTaskToDate(db, item.task._id, date, desktopZone, now)
                                                } else {
                                                    ProjectActions.scheduleMainTask(
                                                        db,
                                                        item.task._id,
                                                        TaskTime.defaultDateDueMillis(date, desktopZone),
                                                        null,
                                                        now,
                                                    )
                                                }
                                                DesktopApp.bump()
                                            },
                                            onDelete = { deletingTask = item.task },
                                            onRequestDeleteSub = ::requestDeleteSub,
                                        )
                                    }
                                }
                                DesktopVerticalScrollbar(listState)
                            }
                        }
                    }

                    ProjectViewMode.QUADRANTS -> {
                        if (quadrantMode == ProjectQuadrantMode.BY_PROJECT) {
                            val buckets = remember(visibleItems) { ProjectTaskModel.bucketByPriority(visibleItems) }
                            ProjectQuadrantsBoard(
                                dark = dark,
                                buckets = buckets,
                                onCreateWithPriority = { prio -> onEditTask(-1L, null, prio, true) },
                                onToggleDone = ::toggleTaskDone,
                                onEdit = { id -> onEditTask(id, null, null, false) },
                                onChangePriority = ::updateTaskPriority,
                                onFocusInGraph = { id ->
                                    onFocusTaskChange(id)
                                    viewMode = ProjectViewMode.GRAPH
                                },
                                onDelete = { item -> deletingTask = item.task },
                                onRequestDeleteSub = ::requestDeleteSub,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            val subBuckets = remember(visibleItems, focusedTaskId) {
                                ProjectTaskModel.bucketSubtasksByPriority(visibleItems, focusedTaskId)
                            }
                            SubtaskQuadrantsBoard(
                                dark = dark,
                                buckets = subBuckets,
                                onToggleSub = { sub ->
                                    ProjectActions.toggleSubtaskCascade(db, sub._id, sub.done == 0L, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onChangeSubPriority = { sub, p ->
                                    ProjectActions.setSubtaskPriority(db, sub._id, p, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onAddChildSub = { taskId, parentSubId, title ->
                                    ProjectActions.addSubtask(db, taskId, title, System.currentTimeMillis(), parentId = parentSubId)
                                    DesktopApp.bump()
                                },
                                onFocusTaskInGraph = { taskId ->
                                    onFocusTaskChange(taskId)
                                    viewMode = ProjectViewMode.GRAPH
                                },
                                onEditTask = { taskId -> onEditTask(taskId, null, null, false) },
                                onDeleteSub = ::requestDeleteSub,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    ProjectViewMode.GRAPH -> {
                        if (visibleItems.isEmpty()) {
                            EmptyMascotState(
                                text = "暂无可绘制连接图的项目待办",
                                kind = DomainKind.TASK,
                                hint = "给任意待办添加子任务后，即可在连接图中查看与交互",
                            )
                        } else {
                            ProjectGraphCanvas(
                                dark = dark,
                                items = visibleItems,
                                collapsedNodeIds = effectiveGraphCollapsed,
                                focusedTaskId = focusedTaskId,
                                onFocusTask = onFocusTaskChange,
                                onToggleNodeCollapse = { nodeId ->
                                    graphCollapsedIds = if (nodeId in effectiveGraphCollapsed) {
                                        effectiveGraphCollapsed - nodeId
                                    } else {
                                        effectiveGraphCollapsed + nodeId
                                    }
                                },
                                onExpandAll = {
                                    graphCollapsedIds = emptySet()
                                },
                                onCollapseAll = {
                                    graphCollapsedIds = visibleItems.map { "p-${it.task._id}" }.toSet()
                                },
                                onToggleTaskDone = ::toggleTaskDone,
                                onEditTask = { id -> onEditTask(id, null, null, false) },
                                onChangePriority = ::updateTaskPriority,
                                onDeleteTask = { item -> deletingTask = item.task },
                                onToggleSubDone = { sub ->
                                    ProjectActions.toggleSubtaskCascade(db, sub._id, sub.done == 0L, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onChangeSubPriority = { sub, p ->
                                    ProjectActions.setSubtaskPriority(db, sub._id, p, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onAddSubtask = { taskId, parentSubId, title ->
                                    ProjectActions.addSubtask(
                                        db = db,
                                        taskId = taskId,
                                        title = title,
                                        nowMillis = System.currentTimeMillis(),
                                        parentId = parentSubId,
                                    )
                                    DesktopApp.bump()
                                },
                                onDeleteSubtask = ::requestDeleteSub,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
            }
        }
    }

    deletingTask?.let { task ->
        AlertDialog(
            onDismissRequest = { deletingTask = null },
            title = { Text("删除项目待办") },
            text = { Text("将「${task.title}」移入回收站？其子任务一并保留，可在回收站恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    db.yiqi.tasksQueries.softDeleteTask(now, now, task._id)
                    if (focusedTaskId == task._id) onFocusTaskChange(null)
                    DesktopApp.bump()
                    deletingTask = null
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { deletingTask = null }) { Text("取消") } },
        )
    }

    deletingSub?.let { (sub, descCount) ->
        AlertDialog(
            onDismissRequest = { deletingSub = null },
            title = { Text("删除子任务") },
            text = { Text("将「${sub.title}」及其 $descCount 条下级子任务一并删除？") },
            confirmButton = {
                TextButton(onClick = {
                    ProjectActions.softDeleteSubtaskCascade(db, sub._id, System.currentTimeMillis())
                    DesktopApp.bump()
                    deletingSub = null
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { deletingSub = null }) { Text("取消") } },
        )
    }
}

// ---------------------------------------------------------------------------
// 视图 1：多级树形列表大纲卡片
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectTaskListCard(
    dark: Boolean,
    item: ProjectTaskItem,
    expanded: Boolean,
    collapsedSubIds: Set<Long>,
    highlighted: Boolean,
    onToggleExpand: () -> Unit,
    onToggleSubCollapse: (Long) -> Unit,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onChangePriority: (Long) -> Unit,
    onFocusInGraph: () -> Unit,
    onSchedule: (LocalDate) -> Unit,
    onDelete: () -> Unit,
    onRequestDeleteSub: (Subs) -> Unit,
) {
    val db = DesktopApp.db
    val t = item.task
    val done = t.done != 0L
    val accent = Pal.priorityRing(t.priority, dark)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    var scheduleMenu by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var subInput by remember { mutableStateOf(TextFieldValue("")) }
    var addingChildForSubId by remember { mutableStateOf<Long?>(null) }
    var childInput by remember { mutableStateOf(TextFieldValue("")) }
    var editingSubId by remember { mutableStateOf<Long?>(null) }
    var editingSubText by remember { mutableStateOf(TextFieldValue("")) }
    val subInputThrottle = remember { SubmitThrottle() }
    val density = LocalDensity.current

    val nowMs = System.currentTimeMillis()
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
    val timeBadge = formatTaskTimeBadge(item.timeStatus, t.due, t.end, todayDate, desktopZone)

    val visibleTreeNodes = remember(item.subTree, collapsedSubIds, expanded) {
        if (expanded) ProjectTaskModel.flattenVisibleSubTree(item.subTree, collapsedSubIds) else emptyList()
    }

    Surface(
        shape = RoundedCornerShape(Pal.radiusCardSmall),
        color = if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
        border = if (highlighted || hovered) {
            BorderStroke(1.2.dp, accent.copy(alpha = if (highlighted) 0.75f else 0.4f))
        } else {
            Pal.softCardBorder(MaterialTheme.colorScheme)
        },
        modifier = Modifier.fillMaxWidth().hoverable(interaction),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(t._id) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                    val pos = ev.changes.firstOrNull()?.position
                                    if (pos != null) {
                                        menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - 160.dp) }
                                    }
                                    menuOpen = true
                                }
                            }
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Box(
                    Modifier.size(19.dp)
                        .background(if (done) Pal.accent else Color.Transparent, CircleShape)
                        .border(if (t.priority == 3L) 2.5.dp else 2.dp, if (done) Pal.accent else accent, CircleShape)
                        .clickable { onToggleDone() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) Icon(Icons.Filled.Check, null, Modifier.size(13.dp), tint = Color.White)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable(onClick = onEdit)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            t.title,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            textDecoration = if (done) TextDecoration.LineThrough else null,
                            color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!done) {
                            Box(
                                Modifier.clip(RoundedCornerShape(6.dp))
                                    .background(accent.copy(alpha = if (dark) 0.2f else 0.12f))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            ) {
                                Text(Pal.priorityLabel(t.priority), fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = accent)
                            }
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier.width(140.dp).height(6.dp)
                                .clip(RoundedCornerShape(Pal.radiusCapsule))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        ) {
                            Box(
                                Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).fillMaxHeight()
                                    .clip(RoundedCornerShape(Pal.radiusCapsule))
                                    .background(accent),
                            )
                        }
                        Text(
                            "子任务 ${item.doneSubs}/${item.totalSubs}",
                            fontSize = 11.5.sp,
                            color = if (item.allSubsDone && !done) Candy.main(DomainKind.TASK) else MaterialTheme.colorScheme.outline,
                            fontWeight = if (item.allSubsDone && !done) FontWeight.Medium else FontWeight.Normal,
                        )
                        if (item.allSubsDone && !done) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Pal.radiusCapsule))
                                    .background(Candy.soft(DomainKind.TASK, dark))
                                    .clickable { onToggleDone() }
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                Text("子任务已全完成 · 点击完成主任务", fontSize = 10.5.sp, color = Candy.ink(DomainKind.TASK, dark))
                            }
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))

                Box {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(Pal.radiusCapsule))
                            .background(
                                when {
                                    t.due == null -> MaterialTheme.colorScheme.surfaceContainerLow
                                    item.timeStatus == TaskTime.TaskTimeStatus.OVERDUE_PAST_DAY ->
                                        Pal.danger.copy(alpha = if (dark) 0.22f else 0.12f)
                                    item.timeStatus == TaskTime.TaskTimeStatus.TODAY_PAST ->
                                        Pal.priorityMid.copy(alpha = if (dark) 0.22f else 0.12f)
                                    item.timeStatus == TaskTime.TaskTimeStatus.IN_PROGRESS -> Candy.soft(DomainKind.TASK, dark)
                                    item.timeStatus == TaskTime.TaskTimeStatus.UPCOMING &&
                                        timeBadge.tone == TaskTimeBadgeTone.ACCENT -> Candy.soft(DomainKind.TASK, dark)
                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                },
                            )
                            .border(
                                1.dp,
                                when (item.timeStatus) {
                                    TaskTime.TaskTimeStatus.OVERDUE_PAST_DAY -> Pal.danger.copy(alpha = 0.5f)
                                    TaskTime.TaskTimeStatus.TODAY_PAST -> Pal.priorityMid.copy(alpha = 0.5f)
                                    TaskTime.TaskTimeStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                },
                                RoundedCornerShape(Pal.radiusCapsule),
                            )
                            .clickable { scheduleMenu = true }
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        if (t.due == null) {
                            Text("+ 排期", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text(
                                timeBadge.text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = when (timeBadge.tone) {
                                    TaskTimeBadgeTone.DANGER -> Pal.danger
                                    TaskTimeBadgeTone.WARNING -> Pal.priorityMid
                                    TaskTimeBadgeTone.ACCENT -> Candy.ink(DomainKind.TASK, dark)
                                    TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    DropdownMenu(expanded = scheduleMenu, onDismissRequest = { scheduleMenu = false }) {
                        val today = local(System.currentTimeMillis()).date
                        DropdownMenuItem(
                            text = { Text("今天") },
                            onClick = {
                                scheduleMenu = false
                                onSchedule(today)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("明天") },
                            onClick = {
                                scheduleMenu = false
                                onSchedule(today.plus(DatePeriod(days = 1)))
                            },
                        )
                        DropdownMenuItem(text = { Text("选择日期…") }, onClick = { scheduleMenu = false; pickDate = true })
                    }
                }

                IconButton(onClick = onToggleExpand, modifier = Modifier.size(28.dp)) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                        if (expanded) "收起子任务" else "展开子任务",
                        Modifier.size(18.dp),
                        tint = if (expanded) accent else MaterialTheme.colorScheme.outline,
                    )
                }
                if (hovered || menuOpen) {
                    DesktopTooltip("更多操作") {
                        IconButton(onClick = { menuOffset = DpOffset(140.dp, 0.dp); menuOpen = true }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.MoreVert, "更多操作", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }

            if (expanded) {
                HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp)) {
                    Box(Modifier.width(3.dp).heightIn(min = 36.dp).clip(RoundedCornerShape(2.dp)).background(accent.copy(alpha = 0.55f)))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        visibleTreeNodes.forEach { node ->
                            val sub = node.sub
                            SubRow(
                                dark = dark,
                                node = node,
                                collapsed = sub._id in collapsedSubIds,
                                editing = editingSubId == sub._id,
                                editingText = editingSubText,
                                onEditingTextChange = { editingSubText = it },
                                onStartEdit = { editingSubId = sub._id; editingSubText = TextFieldValue(sub.title) },
                                onCommitEdit = {
                                    if (editingSubText.text.trim().isNotEmpty()) {
                                        ProjectActions.renameSubtask(db, sub._id, editingSubText.text, System.currentTimeMillis())
                                    }
                                    editingSubId = null
                                    DesktopApp.bump()
                                },
                                onCancelEdit = { editingSubId = null },
                                onToggleCollapse = { onToggleSubCollapse(sub._id) },
                                onToggle = {
                                    ProjectActions.toggleSubtaskCascade(db, sub._id, sub.done == 0L, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onChangePriority = { p ->
                                    ProjectActions.setSubtaskPriority(db, sub._id, p, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onStartAddChild = {
                                    if (sub._id in collapsedSubIds) onToggleSubCollapse(sub._id)
                                    addingChildForSubId = sub._id
                                    childInput = TextFieldValue("")
                                },
                                onMove = { up ->
                                    ProjectActions.moveSubtaskSibling(db, t._id, sub._id, up, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onDelete = { onRequestDeleteSub(sub) },
                            )
                            if (addingChildForSubId == sub._id) {
                                val childIndent = ((node.depth + 1).coerceAtMost(5) * 20).dp
                                InlineChildSubInput(
                                    indent = childIndent,
                                    accent = Pal.priorityRing(sub.priority, dark),
                                    text = childInput,
                                    onTextChange = { childInput = it },
                                    onSubmit = {
                                        val clean = childInput.text.trim()
                                        if (clean.isNotEmpty()) {
                                            ProjectActions.addSubtask(
                                                db = db,
                                                taskId = t._id,
                                                title = clean,
                                                nowMillis = System.currentTimeMillis(),
                                                parentId = sub._id,
                                            )
                                            DesktopApp.bump()
                                        }
                                        addingChildForSubId = null
                                        childInput = TextFieldValue("")
                                    },
                                    onCancel = {
                                        addingChildForSubId = null
                                        childInput = TextFieldValue("")
                                    },
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Icon(Icons.Filled.Add, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(7.dp))
                            BasicTextField(
                                value = subInput,
                                onValueChange = { subInput = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(accent),
                                modifier = Modifier.weight(1f).height(28.dp).onPreviewKeyEvent { ev ->
                                    if (ev.shouldCommitOnEnter(subInput.composition)) {
                                        val clean = subInput.text.trim()
                                        if (clean.isNotEmpty() && subInputThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                            ProjectActions.addSubtask(db, t._id, clean, System.currentTimeMillis())
                                            DesktopApp.bump()
                                            subInput = TextFieldValue("")
                                        }
                                        true
                                    } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                        false
                                    } else false
                                },
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (subInput.text.isEmpty()) {
                                            Text("添加一级子任务，回车连续添加", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                                        }
                                        inner()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; onToggleDone() }
            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { menuOpen = false; onEdit() }
            DesktopMenuItem("在连接图中聚焦") { menuOpen = false; onFocusInGraph() }
            DesktopMenuDivider()
            DesktopMenuItem("高优先级", color = Pal.priorityHigh) { menuOpen = false; onChangePriority(3L) }
            DesktopMenuItem("中优先级", color = Pal.priorityMid) { menuOpen = false; onChangePriority(2L) }
            DesktopMenuItem("低优先级", color = Pal.priorityLow) { menuOpen = false; onChangePriority(0L) }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
        }
    }

    if (pickDate) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        onSchedule(d)
                    }
                    pickDate = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
}

// ---------------------------------------------------------------------------
// 视图 2A：三象图（按项目优先级）
// ---------------------------------------------------------------------------

@Composable
private fun ProjectQuadrantsBoard(
    dark: Boolean,
    buckets: List<ProjectQuadrantBucket>,
    onCreateWithPriority: (Long) -> Unit,
    onToggleDone: (ProjectTaskItem) -> Unit,
    onEdit: (Long) -> Unit,
    onChangePriority: (ProjectTaskItem, Long) -> Unit,
    onFocusInGraph: (Long) -> Unit,
    onDelete: (ProjectTaskItem) -> Unit,
    onRequestDeleteSub: (Subs) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 760.dp
        if (wide) {
            Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                buckets.forEach { bucket ->
                    ProjectQuadrantColumn(
                        dark = dark,
                        bucket = bucket,
                        onCreateWithPriority = onCreateWithPriority,
                        onToggleDone = onToggleDone,
                        onEdit = onEdit,
                        onChangePriority = onChangePriority,
                        onFocusInGraph = onFocusInGraph,
                        onDelete = onDelete,
                        onRequestDeleteSub = onRequestDeleteSub,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        } else {
            val scroll = rememberScrollState()
            Box(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    buckets.forEach { bucket ->
                        ProjectQuadrantColumn(
                            dark = dark,
                            bucket = bucket,
                            onCreateWithPriority = onCreateWithPriority,
                            onToggleDone = onToggleDone,
                            onEdit = onEdit,
                            onChangePriority = onChangePriority,
                            onFocusInGraph = onFocusInGraph,
                            onDelete = onDelete,
                            onRequestDeleteSub = onRequestDeleteSub,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 210.dp, max = 360.dp),
                        )
                    }
                }
                DesktopVerticalScrollbar(scroll)
            }
        }
    }
}

@Composable
private fun ProjectQuadrantColumn(
    dark: Boolean,
    bucket: ProjectQuadrantBucket,
    onCreateWithPriority: (Long) -> Unit,
    onToggleDone: (ProjectTaskItem) -> Unit,
    onEdit: (Long) -> Unit,
    onChangePriority: (ProjectTaskItem, Long) -> Unit,
    onFocusInGraph: (Long) -> Unit,
    onDelete: (ProjectTaskItem) -> Unit,
    onRequestDeleteSub: (Subs) -> Unit,
    modifier: Modifier = Modifier,
) {
    val q = bucket.quadrant
    val accent = Pal.priorityRing(q.priorityValue, dark)
    val headerTint = accent.copy(alpha = if (dark) 0.16f else 0.09f)
    val borderColor = accent.copy(alpha = if (dark) 0.42f else 0.28f)
    val listState = rememberLazyListState()
    val columnTitle = when (q) {
        TaskGrouper.PlanQuadrant.HIGH -> "高优先级项目"
        TaskGrouper.PlanQuadrant.MEDIUM -> "中优先级项目"
        TaskGrouper.PlanQuadrant.LOW -> "低优先级项目"
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Pal.cardColor(dark),
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 1.dp,
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().background(headerTint).padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(8.dp))
                Text(columnTitle, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                        .background(accent.copy(alpha = if (dark) 0.26f else 0.16f))
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                ) {
                    Text(bucket.items.size.toString(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = accent)
                }
                Spacer(Modifier.width(4.dp))
                DesktopTooltip("新建${columnTitle}待办") {
                    IconButton(onClick = { onCreateWithPriority(q.priorityValue) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Add, "新建", Modifier.size(17.dp), tint = accent)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(10.dp)) {
                if (bucket.items.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("暂无$columnTitle", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(bucket.items.size, key = { "pq-${q.name}-${bucket.items[it].task._id}" }) { idx ->
                            val item = bucket.items[idx]
                            ProjectQuadrantCard(
                                dark = dark,
                                item = item,
                                accent = accent,
                                onToggleDone = { onToggleDone(item) },
                                onEdit = { onEdit(item.task._id) },
                                onMovePriority = { target -> onChangePriority(item, target) },
                                onFocusInGraph = { onFocusInGraph(item.task._id) },
                                onDelete = { onDelete(item) },
                                onRequestDeleteSub = onRequestDeleteSub,
                            )
                        }
                    }
                    DesktopVerticalScrollbar(listState)
                }
            }
        }
    }
}

@Composable
private fun ProjectQuadrantCard(
    dark: Boolean,
    item: ProjectTaskItem,
    accent: Color,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onMovePriority: (Long) -> Unit,
    onFocusInGraph: () -> Unit,
    onDelete: () -> Unit,
    onRequestDeleteSub: (Subs) -> Unit,
) {
    val db = DesktopApp.db
    val t = item.task
    val done = t.done != 0L
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var expanded by remember { mutableStateOf(false) }
    var subInput by remember { mutableStateOf(TextFieldValue("")) }
    val subInputThrottle = remember { SubmitThrottle() }
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current

    val flatTree = remember(item.subTree, expanded) {
        if (expanded) ProjectTaskModel.flattenVisibleSubTree(item.subTree, emptySet()) else emptyList()
    }
    val nowMs = System.currentTimeMillis()
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
    val quadrantTimeBadge = formatTaskTimeBadge(item.timeStatus, t.due, t.end, todayDate, desktopZone)

    Box(Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .hoverable(interaction)
                .pointerInput(t._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                }
                                menuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(12.dp),
            color = if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            border = if (hovered) BorderStroke(1.dp, accent.copy(alpha = 0.45f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.padding(top = 2.dp).size(17.dp)
                            .background(if (done) Pal.accent else Color.Transparent, CircleShape)
                            .border(2.dp, if (done) Pal.accent else accent, CircleShape)
                            .clickable { onToggleDone() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(11.dp), tint = Color.White)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        t.title,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable(onClick = onEdit),
                    )
                    IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(22.dp)) {
                        Icon(
                            if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                            "展开子任务",
                            Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                Box(
                    Modifier.fillMaxWidth().height(5.dp)
                        .clip(RoundedCornerShape(Pal.radiusCapsule))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Box(
                        Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).fillMaxHeight()
                            .clip(RoundedCornerShape(Pal.radiusCapsule))
                            .background(accent),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("子任务 ${item.doneSubs}/${item.totalSubs}", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    if (quadrantTimeBadge.text.isNotEmpty()) {
                        Text(
                            quadrantTimeBadge.text,
                            fontSize = 11.sp,
                            color = when (quadrantTimeBadge.tone) {
                                TaskTimeBadgeTone.DANGER -> Pal.danger
                                TaskTimeBadgeTone.WARNING -> Pal.priorityMid
                                TaskTimeBadgeTone.ACCENT -> Pal.accent
                                TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
                            },
                        )
                    }
                }
                if (expanded) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    flatTree.forEach { node ->
                        val sub = node.sub
                        val subDone = sub.done != 0L
                        val subAccent = Pal.priorityRing(sub.priority, dark)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (node.depth.coerceAtMost(4) * 14).dp, top = 2.dp, bottom = 2.dp),
                        ) {
                            Box(
                                Modifier.size(14.dp)
                                    .background(if (subDone) subAccent else Color.Transparent, CircleShape)
                                    .border(1.5.dp, if (subDone) subAccent else subAccent.copy(alpha = 0.85f), CircleShape)
                                    .clickable {
                                        ProjectActions.toggleSubtaskCascade(db, sub._id, !subDone, System.currentTimeMillis())
                                        DesktopApp.bump()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (subDone) Icon(Icons.Filled.Check, null, Modifier.size(9.dp), tint = Color.White)
                            }
                            Spacer(Modifier.width(7.dp))
                            Text(
                                sub.title,
                                fontSize = 12.sp,
                                textDecoration = if (subDone) TextDecoration.LineThrough else null,
                                color = if (subDone) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(subAccent.copy(alpha = if (dark) 0.2f else 0.12f))
                                    .clickable {
                                        val next = when (Pal.normalizePriority(sub.priority)) {
                                            0L -> 2L
                                            2L -> 3L
                                            else -> 0L
                                        }
                                        ProjectActions.setSubtaskPriority(db, sub._id, next, System.currentTimeMillis())
                                        DesktopApp.bump()
                                    }
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(Pal.priorityLabel(sub.priority), fontSize = 9.5.sp, color = subAccent)
                            }
                            IconButton(onClick = { onRequestDeleteSub(sub) }, modifier = Modifier.size(18.dp)) {
                                Icon(Icons.Filled.Delete, "删除子任务", Modifier.size(11.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                    BasicTextField(
                        value = subInput,
                        onValueChange = { subInput = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier.fillMaxWidth().height(24.dp).onPreviewKeyEvent { ev ->
                            if (ev.shouldCommitOnEnter(subInput.composition)) {
                                val clean = subInput.text.trim()
                                if (clean.isNotEmpty() && subInputThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                    ProjectActions.addSubtask(db, t._id, clean, System.currentTimeMillis())
                                    DesktopApp.bump()
                                    subInput = TextFieldValue("")
                                }
                                true
                            } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                false
                            } else false
                        },
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (subInput.text.isEmpty()) Text("+ 回车新增一级子任务", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                inner()
                            }
                        },
                    )
                }
            }
        }

        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; onToggleDone() }
            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { menuOpen = false; onEdit() }
            DesktopMenuItem("在连接图中聚焦") { menuOpen = false; onFocusInGraph() }
            DesktopMenuDivider()
            listOf(3L, 2L, 0L).filter { it != Pal.normalizePriority(t.priority) }.forEach { target ->
                DesktopMenuItem("移至${Pal.priorityFullLabel(target)}", color = Pal.priority(target)) {
                    menuOpen = false
                    onMovePriority(target)
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
        }
    }
}

// ---------------------------------------------------------------------------
// 视图 2B：三象图（按子任务优先级）
// ---------------------------------------------------------------------------

@Composable
private fun SubtaskQuadrantsBoard(
    dark: Boolean,
    buckets: List<SubtaskQuadrantBucket>,
    onToggleSub: (Subs) -> Unit,
    onChangeSubPriority: (Subs, Long) -> Unit,
    onAddChildSub: (taskId: Long, parentSubId: Long, title: String) -> Unit,
    onFocusTaskInGraph: (Long) -> Unit,
    onEditTask: (Long) -> Unit,
    onDeleteSub: (Subs) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 760.dp
        if (wide) {
            Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                buckets.forEach { bucket ->
                    SubtaskQuadrantColumn(
                        dark = dark,
                        bucket = bucket,
                        onToggleSub = onToggleSub,
                        onChangeSubPriority = onChangeSubPriority,
                        onAddChildSub = onAddChildSub,
                        onFocusTaskInGraph = onFocusTaskInGraph,
                        onEditTask = onEditTask,
                        onDeleteSub = onDeleteSub,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        } else {
            val scroll = rememberScrollState()
            Box(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    buckets.forEach { bucket ->
                        SubtaskQuadrantColumn(
                            dark = dark,
                            bucket = bucket,
                            onToggleSub = onToggleSub,
                            onChangeSubPriority = onChangeSubPriority,
                            onAddChildSub = onAddChildSub,
                            onFocusTaskInGraph = onFocusTaskInGraph,
                            onEditTask = onEditTask,
                            onDeleteSub = onDeleteSub,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 210.dp, max = 360.dp),
                        )
                    }
                }
                DesktopVerticalScrollbar(scroll)
            }
        }
    }
}

@Composable
private fun SubtaskQuadrantColumn(
    dark: Boolean,
    bucket: SubtaskQuadrantBucket,
    onToggleSub: (Subs) -> Unit,
    onChangeSubPriority: (Subs, Long) -> Unit,
    onAddChildSub: (taskId: Long, parentSubId: Long, title: String) -> Unit,
    onFocusTaskInGraph: (Long) -> Unit,
    onEditTask: (Long) -> Unit,
    onDeleteSub: (Subs) -> Unit,
    modifier: Modifier = Modifier,
) {
    val q = bucket.quadrant
    val accent = Pal.priorityRing(q.priorityValue, dark)
    val headerTint = accent.copy(alpha = if (dark) 0.16f else 0.09f)
    val borderColor = accent.copy(alpha = if (dark) 0.42f else 0.28f)
    val listState = rememberLazyListState()
    val columnTitle = when (q) {
        TaskGrouper.PlanQuadrant.HIGH -> "高优先级子任务"
        TaskGrouper.PlanQuadrant.MEDIUM -> "中优先级子任务"
        TaskGrouper.PlanQuadrant.LOW -> "低优先级子任务"
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Pal.cardColor(dark),
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 1.dp,
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().background(headerTint).padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(8.dp))
                Text(columnTitle, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                        .background(accent.copy(alpha = if (dark) 0.26f else 0.16f))
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                ) {
                    Text(bucket.items.size.toString(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = accent)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(10.dp)) {
                if (bucket.items.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("暂无$columnTitle", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(bucket.items.size, key = { "sq-${q.name}-${bucket.items[it].sub._id}" }) { idx ->
                            val item = bucket.items[idx]
                            SubtaskQuadrantCard(
                                dark = dark,
                                item = item,
                                accent = accent,
                                onToggle = { onToggleSub(item.sub) },
                                onMovePriority = { target -> onChangeSubPriority(item.sub, target) },
                                onAddChild = { title -> onAddChildSub(item.task._id, item.sub._id, title) },
                                onFocusInGraph = { onFocusTaskInGraph(item.task._id) },
                                onEditTask = { onEditTask(item.task._id) },
                                onDelete = { onDeleteSub(item.sub) },
                            )
                        }
                    }
                    DesktopVerticalScrollbar(listState)
                }
            }
        }
    }
}

@Composable
private fun SubtaskQuadrantCard(
    dark: Boolean,
    item: SubtaskQuadrantItem,
    accent: Color,
    onToggle: () -> Unit,
    onMovePriority: (Long) -> Unit,
    onAddChild: (String) -> Unit,
    onFocusInGraph: () -> Unit,
    onEditTask: () -> Unit,
    onDelete: () -> Unit,
) {
    val sub = item.sub
    val done = sub.done != 0L
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var addingChild by remember { mutableStateOf(false) }
    var childText by remember { mutableStateOf(TextFieldValue("")) }
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current

    Box(Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .hoverable(interaction)
                .pointerInput(sub._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                }
                                menuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(12.dp),
            color = if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            border = if (hovered) BorderStroke(1.dp, accent.copy(alpha = 0.45f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    item.breadcrumb.joinToString(" › "),
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onEditTask() },
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.size(16.dp)
                            .background(if (done) accent else Color.Transparent, CircleShape)
                            .border(1.5.dp, if (done) accent else accent.copy(alpha = 0.85f), CircleShape)
                            .clickable { onToggle() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(10.dp), tint = Color.White)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        sub.title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (hovered || menuOpen) {
                        DesktopTooltip("添加下级子任务") {
                            IconButton(onClick = { addingChild = true; childText = TextFieldValue("") }, modifier = Modifier.size(20.dp)) {
                                Icon(Icons.Filled.Add, "添加下级", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        IconButton(onClick = { menuOffset = DpOffset(100.dp, 0.dp); menuOpen = true }, modifier = Modifier.size(20.dp)) {
                            Icon(Icons.Filled.MoreVert, "更多", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                if (item.descendantCount > 0) {
                    Text(
                        "含 ${item.descendantCount} 条下级子任务",
                        fontSize = 10.5.sp,
                        color = Candy.ink(DomainKind.TASK, dark),
                    )
                }
                if (addingChild) {
                    InlineChildSubInput(
                        indent = 0.dp,
                        accent = accent,
                        text = childText,
                        onTextChange = { childText = it },
                        onSubmit = {
                            val clean = childText.text.trim()
                            if (clean.isNotEmpty()) onAddChild(clean)
                            addingChild = false
                            childText = TextFieldValue("")
                        },
                        onCancel = { addingChild = false; childText = TextFieldValue("") },
                    )
                }
            }
        }

        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; onToggle() }
            DesktopMenuItem("添加下级子任务", Icons.Filled.Add) { menuOpen = false; addingChild = true; childText = TextFieldValue("") }
            DesktopMenuItem("在连接图中聚焦所属项目") { menuOpen = false; onFocusInGraph() }
            DesktopMenuDivider()
            listOf(3L, 2L, 0L).filter { it != Pal.normalizePriority(sub.priority) }.forEach { target ->
                DesktopMenuItem("移至${Pal.priorityFullLabel(target)}", color = Pal.priority(target)) {
                    menuOpen = false
                    onMovePriority(target)
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("删除子任务", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
        }
    }
}

// ---------------------------------------------------------------------------
// 树形子任务行与小组件
// ---------------------------------------------------------------------------

@Composable
private fun SubRow(
    dark: Boolean,
    node: SubtaskNode,
    collapsed: Boolean,
    editing: Boolean,
    editingText: TextFieldValue,
    onEditingTextChange: (TextFieldValue) -> Unit,
    onStartEdit: () -> Unit,
    onCommitEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onToggleCollapse: () -> Unit,
    onToggle: () -> Unit,
    onChangePriority: (Long) -> Unit,
    onStartAddChild: () -> Unit,
    onMove: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val sub = node.sub
    val done = sub.done != 0L
    val accent = Pal.priorityRing(sub.priority, dark)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var prioMenu by remember { mutableStateOf(false) }
    val editThrottle = remember { SubmitThrottle() }
    val indent = (node.depth.coerceAtMost(5) * 20).dp

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indent)
            .clip(RoundedCornerShape(9.dp))
            .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
            .hoverable(interaction)
            .padding(horizontal = 4.dp, vertical = 3.dp),
    ) {
        if (node.depth > 0) {
            Box(
                Modifier
                    .width(2.dp)
                    .height(18.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(accent.copy(alpha = 0.35f)),
            )
            Spacer(Modifier.width(6.dp))
        }
        if (node.children.isNotEmpty()) {
            Text(
                if (collapsed) "▸" else "▾",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onToggleCollapse() }
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
            Spacer(Modifier.width(2.dp))
        } else {
            Spacer(Modifier.width(16.dp))
        }
        Box(
            Modifier.size(16.dp)
                .background(if (done) accent else Color.Transparent, CircleShape)
                .border(1.5.dp, if (done) accent else accent.copy(alpha = 0.85f), CircleShape)
                .clickable { onToggle() },
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(Icons.Filled.Check, null, Modifier.size(10.dp), tint = Color.White)
        }
        Spacer(Modifier.width(8.dp))
        if (editing) {
            BasicTextField(
                value = editingText,
                onValueChange = onEditingTextChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(accent),
                modifier = Modifier.weight(1f).onPreviewKeyEvent { ev ->
                    if (ev.shouldCommitOnEnter(editingText.composition)) {
                        if (editThrottle.tryAcquire(editingText.text.trim(), System.currentTimeMillis())) onCommitEdit()
                        true
                    } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                        false
                    } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                        onCancelEdit(); true
                    } else false
                },
            )
            TextButton(onClick = onCommitEdit) { Text("保存", fontSize = 12.sp) }
        } else {
            Text(
                sub.title,
                fontSize = 13.sp,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clickable(onClick = onStartEdit),
            )
        }

        // 优先级徽章（点击弹出高/中/低选择）
        Box {
            Box(
                Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(accent.copy(alpha = if (dark) 0.2f else 0.12f))
                    .clickable { prioMenu = true }
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text(Pal.priorityLabel(sub.priority), fontSize = 10.sp, fontWeight = FontWeight.Medium, color = accent)
            }
            DropdownMenu(expanded = prioMenu, onDismissRequest = { prioMenu = false }) {
                listOf(3L to "高优先级", 2L to "中优先级", 0L to "低优先级").forEach { (v, label) ->
                    DropdownMenuItem(
                        text = { Text(label, color = Pal.priority(v)) },
                        onClick = { prioMenu = false; onChangePriority(v) },
                    )
                }
            }
        }

        if (hovered) {
            Spacer(Modifier.width(4.dp))
            DesktopTooltip("添加下级子任务") {
                IconButton(onClick = onStartAddChild, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Filled.Add, "添加下级", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
            DesktopTooltip("同级上移") {
                IconButton(onClick = { onMove(true) }, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Filled.KeyboardArrowUp, "上移", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
            DesktopTooltip("同级下移") {
                IconButton(onClick = { onMove(false) }, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Filled.KeyboardArrowDown, "下移", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
            DesktopTooltip("删除子任务") {
                IconButton(onClick = onDelete, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Filled.Delete, "删除子任务", Modifier.size(14.dp), tint = Pal.danger)
                }
            }
        }
    }
}

@Composable
private fun InlineChildSubInput(
    indent: androidx.compose.ui.unit.Dp,
    accent: Color,
    text: TextFieldValue,
    onTextChange: (TextFieldValue) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val throttle = remember { SubmitThrottle() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indent, top = 2.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Icon(Icons.Filled.Add, null, Modifier.size(13.dp), tint = accent)
        Spacer(Modifier.width(6.dp))
        BasicTextField(
            value = text,
            onValueChange = onTextChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(accent),
            modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { ev ->
                if (ev.shouldCommitOnEnter(text.composition)) {
                    if (throttle.tryAcquire(text.text.trim(), System.currentTimeMillis())) onSubmit()
                    true
                } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                    false
                } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                    onCancel(); true
                } else false
            },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.text.isEmpty()) Text("输入下级子任务名称，回车确认（Esc 取消）", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                    inner()
                }
            },
        )
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, accent: Color, dark: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Pal.radiusCapsule))
            .background(
                if (selected) accent.copy(alpha = if (dark) 0.26f else 0.15f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .border(
                1.dp,
                if (selected) accent.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f),
                RoundedCornerShape(Pal.radiusCapsule),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}
