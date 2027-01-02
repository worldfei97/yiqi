package io.github.wufei.yiqi.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.PickerDate
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.TaskReschedule
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant

/** 目标截止日 yyyyMMdd → 显示文本。 */
internal fun projectTargetLabel(yyyyMMdd: Long): String {
    val y = (yyyyMMdd / 10000L).toInt()
    val m = ((yyyyMMdd % 10000L) / 100L).toInt()
    val d = (yyyyMMdd % 100L).toInt()
    return "${y}年${m}月${d}日"
}

/** 目标截止日 yyyyMMdd → 该日 UTC 0 点毫秒（DatePicker 预选用）。 */
private fun projectTargetToUtcMillis(yyyyMMdd: Long): Long? = runCatching {
    LocalDate((yyyyMMdd / 10000L).toInt(), ((yyyyMMdd % 10000L) / 100L).toInt(), (yyyyMMdd % 100L).toInt())
        .atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
}.getOrNull()

/** 项目专用色：深色下抬明度。 */
internal fun projectPaint(p: Projects, dark: Boolean): Color = Pal.paint(Color(p.color.toInt()), dark)

// ======================================================================
// 项目总览
// ======================================================================

/** 项目总览：状态筛选胶囊 + 项目卡列表 + ToyFab 新建，是待办域内的一级结构化视图。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProjectsOverviewScreen(
    dark: Boolean,
    dataVersion: Int,
    drawerState: androidx.compose.material3.DrawerState,
    onBump: () -> Unit,
    onOpenProject: (Long) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    var statusFilter by rememberSaveable { mutableIntStateOf(0) } // 0 进行中 1 已完成 2 已归档
    // -1 = 新建；>0 = 编辑对应项目
    var editorFor by remember { mutableStateOf<Long?>(null) }
    var showTemplates by remember { mutableStateOf(false) }
    var showManualImport by remember { mutableStateOf(false) }
    var importPreviewBundle by remember { mutableStateOf<io.github.wufei.yiqi.core.ProjectShare.ProjectShareBundle?>(null) }
    var menuFor by remember { mutableStateOf<Projects?>(null) }
    var deleteFor by remember { mutableStateOf<Projects?>(null) }
    var archiveFor by remember { mutableStateOf<Projects?>(null) }

    val snapshot = remember(dataVersion) { AndroidDataCache.getOrLoad(app.db, dataVersion) }
    val projects = snapshot.aliveProjects
    val tasksByProject = remember(snapshot) {
        snapshot.aliveTasks
            .filter { it.project_id != null }
            .groupBy { it.project_id!! }
    }
    val subsByTask = remember(snapshot) {
        snapshot.aliveSubs.groupBy { it.task }
    }
    val now = remember(dataVersion) { System.currentTimeMillis() }
    val statusCounts = remember(projects) {
        listOf(
            projects.count { it.status == ProjectMath.ProjectStatus.ACTIVE },
            projects.count { it.status == ProjectMath.ProjectStatus.COMPLETED },
            projects.count { it.status == ProjectMath.ProjectStatus.ARCHIVED },
        )
    }
    val items = remember(projects, statusFilter, tasksByProject, subsByTask, now) {
        ProjectMath.sortProjects(projects.filter { it.status == statusFilter.toLong() }).map { p ->
            ProjectMath.summarizeProject(p, tasksByProject[p._id].orEmpty(), subsByTask, Ui.zone, now)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            if (statusFilter == 0) {
                ToyFab(
                    container = Toy.macaronBlue,
                    content = Toy.macaronBlueDeep,
                    description = "新建项目",
                ) { editorFor = -1L }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "打开导航抽屉") }
                },
                title = { Text("项目", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    TextButton(onClick = { showManualImport = true }) { Text("导入") }
                    TextButton(onClick = { showTemplates = true }) { Text("模板") }
                },
            )
            if (projects.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ToyChoicePill(
                        label = "进行中${if (statusCounts[0] > 0) " ${statusCounts[0]}" else ""}",
                        selected = statusFilter == 0,
                        onClick = { statusFilter = 0 },
                        selectedFill = Toy.macaronBlue,
                        selectedText = Toy.macaronBlueDeep,
                    )
                    ToyChoicePill(
                        label = "已完成${if (statusCounts[1] > 0) " ${statusCounts[1]}" else ""}",
                        selected = statusFilter == 1,
                        onClick = { statusFilter = 1 },
                        selectedFill = Toy.macaronMint,
                        selectedText = Toy.macaronMintDeep,
                    )
                    ToyChoicePill(
                        label = "已归档${if (statusCounts[2] > 0) " ${statusCounts[2]}" else ""}",
                        selected = statusFilter == 2,
                        onClick = { statusFilter = 2 },
                        selectedFill = MaterialTheme.colorScheme.surfaceVariant,
                        selectedText = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (items.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                        YiqiMascot(mood = MascotMood.HAPPY, size = 92.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            when (statusFilter) {
                                1 -> "还没有已完成的项目"
                                2 -> "还没有归档的项目"
                                else -> "还没有项目，从一件想做成的事开始"
                            },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when (statusFilter) {
                                0 -> "点右下角 + 新建项目，再往里拆主任务"
                                else -> "在「进行中」里完成或归档项目后，这里会出现记录"
                            },
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(items.size, key = { "proj-${items[it].project._id}" }) { i ->
                        ProjectOverviewCard(
                            dark = dark,
                            s = items[i],
                            onClick = { onOpenProject(items[i].project._id) },
                            onLongClick = { menuFor = items[i].project },
                            onMenu = { menuFor = items[i].project },
                        )
                    }
                }
            }
        }
    }

    menuFor?.let { p ->
        ProjectMenuDialog(
            project = p,
            onDismiss = { menuFor = null },
            onEdit = { menuFor = null; editorFor = p._id },
            onTogglePin = {
                val nowMs = System.currentTimeMillis()
                ProjectActions.setProjectPin(app.db, p._id, if (p.pin == 0L) 1L else 0L, nowMs)
                onBump()
            },
            onComplete = {
                ProjectActions.setProjectStatus(app.db, p._id, ProjectMath.ProjectStatus.COMPLETED, System.currentTimeMillis())
                onBump()
            },
            onArchive = {
                menuFor = null
                val impact = ProjectActions.inspectArchiveProjectImpact(app.db, p._id)
                if (impact.incompleteTaskCount > 0) {
                    archiveFor = p
                } else {
                    ProjectActions.archiveProject(app.db, p._id, false, System.currentTimeMillis())
                    Reminders.rescheduleAll(app)
                    onBump()
                }
            },
            onReopen = {
                ProjectActions.setProjectStatus(app.db, p._id, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis())
                onBump()
            },
            onMoveUp = {
                ProjectActions.moveProject(app.db, p._id, up = true, nowMillis = System.currentTimeMillis())
                onBump()
            },
            onMoveDown = {
                ProjectActions.moveProject(app.db, p._id, up = false, nowMillis = System.currentTimeMillis())
                onBump()
            },
            onDelete = { menuFor = null; deleteFor = p },
        )
    }
    if (showTemplates) {
        ProjectTemplateSheet(
            dark = dark,
            dataVersion = dataVersion,
            onBump = onBump,
            onCreated = { onOpenProject(it) },
            onDismiss = { showTemplates = false },
        )
    }
    if (showManualImport) {
        ProjectManualImportSheet(
            onBundleReady = { importPreviewBundle = it },
            onDismiss = { showManualImport = false },
        )
    }
    importPreviewBundle?.let { bundle ->
        ProjectImportPreviewSheet(
            bundle = bundle,
            dark = dark,
            onImported = { res ->
                importPreviewBundle = null
                onBump()
                onOpenProject(res.projectId)
            },
            onDismiss = { importPreviewBundle = null },
        )
    }
    deleteFor?.let { p ->
        DeleteProjectDialog(project = p, onBump = onBump, onDeleted = {}, onDismiss = { deleteFor = null })
    }
    archiveFor?.let { p ->
        ArchiveProjectDialog(
            project = p,
            onBump = onBump,
            onDismiss = { archiveFor = null },
        )
    }
    editorFor?.let { id ->
        ProjectEditorSheet(
            projectId = id.takeIf { it > 0 },
            dark = dark,
            dataVersion = dataVersion,
            onBump = onBump,
            onClose = { editorFor = null },
            onSaved = { onOpenProject(it) },
        )
    }
}

/** 项目总览卡：图标 + 标题/简介 + 进度条 + 主/子任务统计 + 逾期红点 + 目标日。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectOverviewCard(
    dark: Boolean,
    s: ProjectMath.ProjectSummary,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMenu: () -> Unit,
) {
    val p = s.project
    val tint = projectPaint(p, dark)
    val shape = RoundedCornerShape(20.dp)
    val nowLocal = Ui.local(System.currentTimeMillis())
    val todayYmd = nowLocal.year * 10000L + nowLocal.monthNumber * 100L + nowLocal.dayOfMonth
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
        modifier = Modifier.fillMaxWidth().toyShadow(shape, 2.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                        .background(tint.copy(alpha = if (dark) 0.26f else 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(listIcon(p.icon), null, Modifier.size(20.dp), tint = tint)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            p.title,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (p.pin != 0L) {
                            Icon(IcPushPin, "置顶", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (p.description.isNotBlank()) {
                        Text(
                            p.description,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onMenu, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.MoreVert, "项目菜单", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier.fillMaxWidth(0.52f).height(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(s.progress.coerceIn(0f, 1f)).height(8.dp)
                            .clip(RoundedCornerShape(50))
                            .background(tint),
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "${(s.progress * 100).toInt()}%",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = tint,
                )
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "主任务 ${s.doneTasks}/${s.totalTasks} · 子任务 ${s.doneSubs}/${s.totalSubs}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (s.overdueCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = if (dark) 0.6f else 0.9f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                        Text("逾期 ${s.overdueCount}", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (s.unscheduledCount > 0 && p.status == ProjectMath.ProjectStatus.ACTIVE) {
                    Text(
                        "待排期 ${s.unscheduledCount}",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                if (p.target_date != null) {
                    val past = p.target_date!! < todayYmd
                    val fg = if (past && p.status == ProjectMath.ProjectStatus.ACTIVE) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        (if (past && p.status == ProjectMath.ProjectStatus.ACTIVE) "目标已过 · " else "目标 ") + projectTargetLabel(p.target_date!!),
                        fontSize = 11.5.sp,
                        fontWeight = if (past) FontWeight.SemiBold else FontWeight.Normal,
                        color = fg,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

// ======================================================================
// 项目详情
// ======================================================================

/** 项目详情：进度概览 + 筛选 + 内联快添 + 可折叠主/子任务树。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProjectDetailScreen(
    dark: Boolean,
    projectId: Long,
    dataVersion: Int,
    drawerState: androidx.compose.material3.DrawerState,
    onBump: () -> Unit,
    onOpenList: (String) -> Unit,
    onOpenNote: (Long) -> Unit = {},
    onEdit: (Long, Long?, Long?, Long?) -> Unit,
) {
    val app = LocalContext.current.app
    var filterOrdinal by rememberSaveable { mutableIntStateOf(0) }
    val filter = ProjectMath.TaskFilter.entries[filterOrdinal.coerceIn(0, ProjectMath.TaskFilter.entries.lastIndex)]
    var expandedIds by remember(projectId) { mutableStateOf(setOf<Long>()) }
    var editorOpen by remember(projectId) { mutableStateOf(false) }
    var showLinkedNotes by remember(projectId) { mutableStateOf(false) }
    var showSaveTemplate by remember(projectId) { mutableStateOf(false) }
    var shareTarget by remember(projectId) { mutableStateOf<Tasks?>(null) }
    var showShareProject by remember(projectId) { mutableStateOf(false) }
    var collapsedStatusGroups by remember(projectId) { mutableStateOf(setOf<Long>()) }
    var collapsedPriorityGroups by remember(projectId) { mutableStateOf(setOf<Long>()) }
    var deleteTaskFor by remember(projectId) { mutableStateOf<Tasks?>(null) }
    var deleteProjectFor by remember(projectId) { mutableStateOf<Projects?>(null) }
    var archiveProjectFor by remember(projectId) { mutableStateOf<Projects?>(null) }
    var scheduleFor by remember(projectId) { mutableStateOf<Tasks?>(null) }
    var scheduleDateFor by remember(projectId) { mutableStateOf<Tasks?>(null) }
    var followUpFor by remember(projectId) { mutableStateOf<Tasks?>(null) }
    var quickAddText by remember(projectId) { mutableStateOf("") }

    val snapshot = remember(dataVersion) { AndroidDataCache.getOrLoad(app.db, dataVersion) }
    val project = remember(snapshot, projectId) {
        snapshot.allProjects.firstOrNull { it._id == projectId }
    }
    BackHandler(enabled = project != null) { onOpenList("projects") }

    if (project == null || project.deleted != 0L) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { onOpenList("projects") }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回项目列表")
                    }
                },
                title = { Text("项目已删除", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("该项目已移入回收站，可在 设置 → 回收站 恢复", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    val proj = project
    var viewMode by remember(projectId) {
        val norm = ProjectMath.ProjectView.normalize(proj.default_view)
        mutableStateOf(if (norm in setOf(ProjectMath.ProjectView.LIST, ProjectMath.ProjectView.KANBAN, ProjectMath.ProjectView.PRIORITY)) norm else ProjectMath.ProjectView.LIST)
    }
    val tint = projectPaint(proj, dark)
    val tasks = remember(snapshot, projectId) {
        snapshot.aliveTasks.filter { it.project_id == projectId }
    }
    val subsByTask = remember(snapshot) {
        snapshot.aliveSubs.groupBy { it.task }
    }
    val linkedNoteCount = remember(snapshot, projectId) {
        snapshot.linkedNotesByProject[projectId].orEmpty().size
    }
    val summary = remember(proj, tasks, subsByTask, dataVersion) {
        ProjectMath.summarizeProject(proj, tasks, subsByTask, Ui.zone, System.currentTimeMillis())
    }
    val visibleIds = remember(summary, filter) {
        ProjectMath.filterTasks(tasks, filter).map { it._id }.toSet()
    }
    val visibleSummaries = summary.tasks.filter { it.task._id in visibleIds }
    val allExpanded = visibleSummaries.isNotEmpty() && visibleSummaries.all { it.task._id in expandedIds }
    val completeCandidates = remember(summary) {
        summary.tasks.filter { it.allSubsDone && it.task.done == 0L }
    }

    fun submitQuickTask() {
        val raw = quickAddText.trim()
        if (raw.isEmpty()) return
        val now = System.currentTimeMillis()
        val parsed = QuickAdd.parse(raw, now, Ui.zone)
        val due = parsed.due.takeIf { it > 0L }
        val end = parsed.end.takeIf { it > 0L && due != null }
        val priority = if (parsed.priority > 0) parsed.priority.toLong() else 0L
        val title = parsed.title.ifBlank { raw }
        ProjectActions.addMainTask(app.db, proj._id, title, "", priority, due, end, now)
        Reminders.rescheduleAll(app)
        quickAddText = ""
        onBump()
    }

    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0)) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { onOpenList("projects") }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回项目列表")
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(tint))
                        Text(
                            proj.title,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (proj.pin != 0L) Icon(IcPushPin, "置顶", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    IconButton(onClick = { editorOpen = true }) { Icon(Icons.Filled.Edit, "编辑项目") }
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "更多") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(if (proj.pin == 0L) "置顶" else "取消置顶") },
                                onClick = {
                                    menuOpen = false
                                    ProjectActions.setProjectPin(app.db, proj._id, if (proj.pin == 0L) 1L else 0L, System.currentTimeMillis())
                                    onBump()
                                },
                            )
                            if (proj.status == ProjectMath.ProjectStatus.ACTIVE) {
                                DropdownMenuItem(
                                    text = { Text("完成项目") },
                                    onClick = {
                                        menuOpen = false
                                        ProjectActions.setProjectStatus(app.db, proj._id, ProjectMath.ProjectStatus.COMPLETED, System.currentTimeMillis())
                                        onBump()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("归档项目") },
                                    onClick = {
                                        menuOpen = false
                                        val impact = ProjectActions.inspectArchiveProjectImpact(app.db, proj._id)
                                        if (impact.incompleteTaskCount > 0) {
                                            archiveProjectFor = proj
                                        } else {
                                            ProjectActions.archiveProject(app.db, proj._id, false, System.currentTimeMillis())
                                            Reminders.rescheduleAll(app)
                                            onBump()
                                        }
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("重新进行中") },
                                    onClick = {
                                        menuOpen = false
                                        ProjectActions.setProjectStatus(app.db, proj._id, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis())
                                        onBump()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("分享项目") },
                                onClick = {
                                    menuOpen = false
                                    showShareProject = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("存为模板") },
                                onClick = {
                                    menuOpen = false
                                    showSaveTemplate = true
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("删除项目", color = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; deleteProjectFor = proj },
                            )
                        }
                    }
                },
            )

            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 进度概览卡
                item(key = "overview") {
                    val shape = RoundedCornerShape(20.dp)
                    Surface(
                        shape = shape,
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth().toyShadow(shape, 2.dp),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                            if (proj.description.isNotBlank()) {
                                Text(
                                    proj.description,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(50))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)),
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth(summary.progress.coerceIn(0f, 1f)).height(10.dp)
                                            .clip(RoundedCornerShape(50)).background(tint),
                                    )
                                }
                                Text(
                                    "主任务 ${(summary.progress * 100).toInt()}%",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = tint,
                                )
                            }
                            if (summary.totalSubs > 0) {
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)),
                                    ) {
                                        Box(
                                            Modifier.fillMaxWidth(summary.subtaskProgress.coerceIn(0f, 1f)).height(6.dp)
                                                .clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.72f)),
                                        )
                                    }
                                    Text(
                                        "子任务 ${(summary.subtaskProgress * 100).toInt()}%",
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    "主任务 ${summary.doneTasks}/${summary.totalTasks} · 子任务 ${summary.doneSubs}/${summary.totalSubs}",
                                    fontSize = 12.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (proj.target_date != null) {
                                    val nowLocal = Ui.local(System.currentTimeMillis())
                                    val todayYmd = nowLocal.year * 10000L + nowLocal.monthNumber * 100L + nowLocal.dayOfMonth
                                    val past = proj.target_date!! < todayYmd && proj.status == ProjectMath.ProjectStatus.ACTIVE
                                    Text(
                                        (if (past) "目标已过 · " else "目标 ") + projectTargetLabel(proj.target_date!!),
                                        fontSize = 11.5.sp,
                                        fontWeight = if (past) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (past) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                                if (summary.overdueCount > 0) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = if (dark) 0.6f else 0.9f))
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                                        Text("逾期 ${summary.overdueCount}", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                                if (summary.unscheduledCount > 0) {
                                    Text(
                                        "待排期 ${summary.unscheduledCount}",
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            summary.nextTask?.let { next ->
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f))
                                        .clickable { onEdit(next.task._id, null, null, null) }
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    Text("下一项", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tint)
                                    Text(
                                        next.task.title,
                                        fontSize = 12.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    next.task.due?.let { d ->
                                        Text(Ui.dueTag(d), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (completeCandidates.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                val sky = toyTint(ToyKind.SKY)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                        .background(sky.fill)
                                        .clickable {
                                            val now = System.currentTimeMillis()
                                            completeCandidates.forEach { ms ->
                                                ProjectActions.setMainTaskDone(app.db, ms.task._id, true, now)
                                            }
                                            Reminders.rescheduleAll(app)
                                            onBump()
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = sky.content)
                                    Text(
                                        "${completeCandidates.size} 个主任务的子任务已全勾选",
                                        fontSize = 12.5.sp,
                                        color = sky.content,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        "完成主任务",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = sky.content,
                                    )
                                }
                            }
                        }
                    }
                }

                // 视图切换行（列表 / 状态 / 优先级） + 关联记事
                item(key = "viewbar") {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            ProjectMath.ProjectView.LIST to "列表",
                            ProjectMath.ProjectView.KANBAN to "状态",
                            ProjectMath.ProjectView.PRIORITY to "优先级",
                        ).forEach { (modeKey, label) ->
                            ToyChoicePill(
                                label = label,
                                selected = viewMode == modeKey,
                                onClick = {
                                    viewMode = modeKey
                                    ProjectActions.setProjectDefaultView(app.db, proj._id, modeKey, System.currentTimeMillis())
                                    onBump()
                                },
                                selectedFill = Toy.macaronBlue,
                                selectedText = Toy.macaronBlueDeep,
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        val coralTint = toyTint(ToyKind.CORAL)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.clip(RoundedCornerShape(50))
                                .background(coralTint.fill)
                                .clickable { showLinkedNotes = true }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Icon(IcNote, null, Modifier.size(14.dp), tint = coralTint.content)
                            Text(
                                if (linkedNoteCount > 0) "关联记事 $linkedNoteCount" else "关联记事",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = coralTint.content,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // 筛选胶囊 + 全部展开/收起
                if (viewMode == ProjectMath.ProjectView.LIST) {
                item(key = "filterbar") {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            ProjectMath.TaskFilter.ALL to "全部",
                            ProjectMath.TaskFilter.ACTIVE to "未完成",
                            ProjectMath.TaskFilter.UNSCHEDULED to "待排期",
                            ProjectMath.TaskFilter.SCHEDULED to "已排期",
                            ProjectMath.TaskFilter.DONE to "已完成",
                        ).forEach { (f, label) ->
                            ToyChoicePill(
                                label = label,
                                selected = filter == f,
                                onClick = { filterOrdinal = f.ordinal },
                                selectedFill = Toy.macaronBlue,
                                selectedText = Toy.macaronBlueDeep,
                            )
                        }
                    }
                }
                item(key = "expandbar") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            if (visibleSummaries.isEmpty()) "暂无主任务" else "${visibleSummaries.size} 条主任务",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        if (visibleSummaries.isNotEmpty()) {
                            TextButton(onClick = {
                                expandedIds = if (allExpanded) emptySet() else visibleSummaries.map { it.task._id }.toSet()
                            }) { Text(if (allExpanded) "全部收起" else "全部展开") }
                        }
                    }
                }
                }

                // 内联快添条：纯文本回车 = 待排期主任务；带日期自动排期并挂提醒
                item(key = "quickadd") {
                    val shape = RoundedCornerShape(18.dp)
                    Surface(
                        shape = shape,
                        color = if (dark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Toy.inputFill,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                        ) {
                            Icon(
                                Icons.Filled.Add, null, Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            BasicTextField(
                                value = quickAddText,
                                onValueChange = { quickAddText = it },
                                modifier = Modifier.weight(1f),
                                textStyle = TextStyle(fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submitQuickTask() }),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorationBox = { inner ->
                                    Box(Modifier.padding(vertical = 13.dp)) {
                                        if (quickAddText.isEmpty()) {
                                            Text(
                                                "添加主任务，如「明天9点 跑步」自动排期",
                                                fontSize = 14.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                            IconButton(
                                onClick = ::submitQuickTask,
                                enabled = quickAddText.isNotBlank(),
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "添加主任务", tint = if (quickAddText.isBlank()) MaterialTheme.colorScheme.outline else tint)
                            }
                        }
                    }
                }

                // 主/子任务内容区：列表树 / 状态 4 组 / 优先级 3 组
                if (viewMode == ProjectMath.ProjectView.LIST) {
                    items(visibleSummaries.size, key = { "mt-${visibleSummaries[it].task._id}" }) { i ->
                        val ms = visibleSummaries[i]
                        MainTaskTreeCard(
                            dark = dark,
                            dataVersion = dataVersion,
                            ms = ms,
                            expanded = ms.task._id in expandedIds,
                            onToggleExpand = {
                                expandedIds = if (ms.task._id in expandedIds) expandedIds - ms.task._id else expandedIds + ms.task._id
                            },
                            onToggleDone = {
                                val now = System.currentTimeMillis()
                                ProjectActions.setMainTaskDone(app.db, ms.task._id, ms.task.done == 0L, now)
                                Reminders.rescheduleAll(app)
                                onBump()
                            },
                            onEdit = { onEdit(ms.task._id, null, null, null) },
                            onShare = { shareTarget = ms.task },
                            onMove = { up ->
                                ProjectActions.moveMainTask(app.db, proj._id, ms.task._id, up, System.currentTimeMillis())
                                onBump()
                            },
                            onDelete = { deleteTaskFor = ms.task },
                            onScheduleClick = { scheduleFor = ms.task },
                            onFollowUpClick = { followUpFor = ms.task },
                            onChangeExecStatus = { st ->
                                val now = System.currentTimeMillis()
                                ProjectActions.setTaskExecStatus(app.db, ms.task._id, st, now)
                                if (st == ProjectMath.TaskExecStatus.WAITING && ms.task.follow_up_date == null) {
                                    followUpFor = ms.task
                                }
                                Reminders.rescheduleAll(app)
                                onBump()
                            },
                            onToggleSub = { sub ->
                                val now = System.currentTimeMillis()
                                ProjectActions.toggleSubtaskCascade(app.db, sub._id, sub.done == 0L, now)
                                Reminders.rescheduleAll(app)
                                onBump()
                            },
                            onRenameSub = { sub, text ->
                                ProjectActions.renameSubtask(app.db, sub._id, text, System.currentTimeMillis())
                                onBump()
                            },
                            onMoveSub = { sub, up ->
                                ProjectActions.moveSubtaskSibling(app.db, ms.task._id, sub._id, up, System.currentTimeMillis())
                                onBump()
                            },
                            onDeleteSub = { sub ->
                                ProjectActions.softDeleteSubtaskCascade(app.db, sub._id, System.currentTimeMillis())
                                onBump()
                            },
                            onAddSub = { text, parentId ->
                                ProjectActions.addSubtask(app.db, ms.task._id, text, System.currentTimeMillis(), parentId = parentId)
                                onBump()
                            },
                            onSetSubPriority = { sub, prio ->
                                ProjectActions.setSubtaskPriority(app.db, sub._id, prio, System.currentTimeMillis())
                                onBump()
                            },
                            onPromoteSub = { sub ->
                                val now = System.currentTimeMillis()
                                ProjectActions.promoteSubtaskToTask(app.db, sub._id, due = null, nowMillis = now)
                                Reminders.rescheduleAll(app)
                                onBump()
                            },
                        )
                    }
                } else if (viewMode == ProjectMath.ProjectView.KANBAN) {
                    val statusGroups = listOf(
                        ProjectMath.TaskExecStatus.TODO to "待处理",
                        ProjectMath.TaskExecStatus.IN_PROGRESS to "进行中",
                        ProjectMath.TaskExecStatus.WAITING to "等待反馈",
                        ProjectMath.TaskExecStatus.DONE to "已完成",
                    )
                    statusGroups.forEach { (statusVal, label) ->
                        val groupItems = summary.tasks.filter {
                            ProjectMath.TaskExecStatus.normalize(it.task.exec_status, it.task.done) == statusVal
                        }
                        val collapsed = statusVal in collapsedStatusGroups
                        item(key = "kh-$statusVal") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        collapsedStatusGroups = if (collapsed) collapsedStatusGroups - statusVal else collapsedStatusGroups + statusVal
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            ) {
                                val (_, dotColor) = execStatusTint(statusVal, dark)
                                Box(Modifier.size(8.dp).background(dotColor, CircleShape))
                                Spacer(Modifier.width(8.dp))
                                Text("$label ${groupItems.size}", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Icon(
                                    if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
                                    null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                        if (!collapsed) {
                            items(groupItems.size, key = { "kt-$statusVal-${groupItems[it].task._id}" }) { idx ->
                                val ms = groupItems[idx]
                                MainTaskTreeCard(
                                    dark = dark,
                                    dataVersion = dataVersion,
                                    ms = ms,
                                    expanded = ms.task._id in expandedIds,
                                    onToggleExpand = {
                                        expandedIds = if (ms.task._id in expandedIds) expandedIds - ms.task._id else expandedIds + ms.task._id
                                    },
                                    onToggleDone = {
                                        val now = System.currentTimeMillis()
                                        ProjectActions.setMainTaskDone(app.db, ms.task._id, ms.task.done == 0L, now)
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    },
                                    onEdit = { onEdit(ms.task._id, null, null, null) },
                                    onShare = { shareTarget = ms.task },
                                    onMove = { up ->
                                        ProjectActions.moveMainTask(app.db, proj._id, ms.task._id, up, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onDelete = { deleteTaskFor = ms.task },
                                    onScheduleClick = { scheduleFor = ms.task },
                                    onFollowUpClick = { followUpFor = ms.task },
                                    onChangeExecStatus = { st ->
                                        val now = System.currentTimeMillis()
                                        ProjectActions.setTaskExecStatus(app.db, ms.task._id, st, now)
                                        if (st == ProjectMath.TaskExecStatus.WAITING && ms.task.follow_up_date == null) {
                                            followUpFor = ms.task
                                        }
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    },
                                    onToggleSub = { sub ->
                                        ProjectActions.toggleSubtaskCascade(app.db, sub._id, sub.done == 0L, System.currentTimeMillis())
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    },
                                    onRenameSub = { sub, text ->
                                        ProjectActions.renameSubtask(app.db, sub._id, text, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onMoveSub = { sub, up ->
                                        ProjectActions.moveSubtaskSibling(app.db, ms.task._id, sub._id, up, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onDeleteSub = { sub ->
                                        ProjectActions.softDeleteSubtaskCascade(app.db, sub._id, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onAddSub = { text, parentId ->
                                        ProjectActions.addSubtask(app.db, ms.task._id, text, System.currentTimeMillis(), parentId = parentId)
                                        onBump()
                                    },
                                    onSetSubPriority = { sub, prio ->
                                        ProjectActions.setSubtaskPriority(app.db, sub._id, prio, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onPromoteSub = { sub ->
                                        ProjectActions.promoteSubtaskToTask(app.db, sub._id, due = null, nowMillis = System.currentTimeMillis())
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    },
                                )
                            }
                        }
                    }
                } else {
                    val prioGroups = listOf(3L to "高优先级", 2L to "中优先级", 0L to "低 / 无优先级")
                    prioGroups.forEach { (prioVal, label) ->
                        val groupItems = summary.tasks.filter {
                            val normP = if (it.task.priority == 3L) 3L else if (it.task.priority == 2L) 2L else 0L
                            normP == prioVal
                        }
                        val collapsed = prioVal in collapsedPriorityGroups
                        item(key = "ph-$prioVal") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        collapsedPriorityGroups = if (collapsed) collapsedPriorityGroups - prioVal else collapsedPriorityGroups + prioVal
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            ) {
                                Box(Modifier.size(8.dp).background(Pal.priorityRing(prioVal, dark), CircleShape))
                                Spacer(Modifier.width(8.dp))
                                Text("$label ${groupItems.size}", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Icon(
                                    if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
                                    null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                        if (!collapsed) {
                            items(groupItems.size, key = { "pt-$prioVal-${groupItems[it].task._id}" }) { idx ->
                                val ms = groupItems[idx]
                                MainTaskTreeCard(
                                    dark = dark,
                                    dataVersion = dataVersion,
                                    ms = ms,
                                    expanded = ms.task._id in expandedIds,
                                    onToggleExpand = {
                                        expandedIds = if (ms.task._id in expandedIds) expandedIds - ms.task._id else expandedIds + ms.task._id
                                    },
                                    onToggleDone = {
                                        ProjectActions.setMainTaskDone(app.db, ms.task._id, ms.task.done == 0L, System.currentTimeMillis())
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    },
                                    onEdit = { onEdit(ms.task._id, null, null, null) },
                                    onShare = { shareTarget = ms.task },
                                    onMove = { up ->
                                        ProjectActions.moveMainTask(app.db, proj._id, ms.task._id, up, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onDelete = { deleteTaskFor = ms.task },
                                    onScheduleClick = { scheduleFor = ms.task },
                                    onFollowUpClick = { followUpFor = ms.task },
                                    onChangeExecStatus = { st ->
                                        ProjectActions.setTaskExecStatus(app.db, ms.task._id, st, System.currentTimeMillis())
                                        if (st == ProjectMath.TaskExecStatus.WAITING && ms.task.follow_up_date == null) {
                                            followUpFor = ms.task
                                        }
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    },
                                    onToggleSub = { sub ->
                                        ProjectActions.toggleSubtaskCascade(app.db, sub._id, sub.done == 0L, System.currentTimeMillis())
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    },
                                    onRenameSub = { sub, text ->
                                        ProjectActions.renameSubtask(app.db, sub._id, text, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onMoveSub = { sub, up ->
                                        ProjectActions.moveSubtaskSibling(app.db, ms.task._id, sub._id, up, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onDeleteSub = { sub ->
                                        ProjectActions.softDeleteSubtaskCascade(app.db, sub._id, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onAddSub = { text, parentId ->
                                        ProjectActions.addSubtask(app.db, ms.task._id, text, System.currentTimeMillis(), parentId = parentId)
                                        onBump()
                                    },
                                    onSetSubPriority = { sub, prio ->
                                        ProjectActions.setSubtaskPriority(app.db, sub._id, prio, System.currentTimeMillis())
                                        onBump()
                                    },
                                    onPromoteSub = { sub ->
                                        ProjectActions.promoteSubtaskToTask(app.db, sub._id, due = null, nowMillis = System.currentTimeMillis())
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (editorOpen) {
        ProjectEditorSheet(
            projectId = proj._id,
            dark = dark,
            dataVersion = dataVersion,
            onBump = onBump,
            onClose = { editorOpen = false },
        )
    }
    if (showLinkedNotes) {
        ProjectLinkedNotesSheet(
            projectId = proj._id,
            projectTitle = proj.title,
            dataVersion = dataVersion,
            onBump = onBump,
            onOpenNote = onOpenNote,
            onDismiss = { showLinkedNotes = false },
        )
    }
    if (showSaveTemplate) {
        SaveAsTemplateDialog(
            projectId = proj._id,
            defaultTitle = proj.title,
            onSaved = onBump,
            onDismiss = { showSaveTemplate = false },
        )
    }
    if (showShareProject) {
        ProjectShareExportSheet(
            projectId = proj._id,
            projectTitle = proj.title,
            dark = dark,
            onDismiss = { showShareProject = false },
        )
    }
    shareTarget?.let { t ->
        ProjectShareExportSheet(
            projectId = proj._id,
            projectTitle = proj.title,
            singleTaskId = t._id,
            singleTaskTitle = t.title,
            dark = dark,
            onDismiss = { shareTarget = null },
        )
    }
    followUpFor?.let { t ->
        FollowUpDatePickerDialog(
            currentMillis = t.follow_up_date,
            onSelect = { next ->
                ProjectActions.setTaskFollowUpDate(app.db, t._id, next, System.currentTimeMillis())
                onBump()
            },
            onDismiss = { followUpFor = null },
        )
    }
    deleteProjectFor?.let { p ->
        DeleteProjectDialog(
            project = p,
            onBump = onBump,
            onDeleted = { onOpenList("projects") },
            onDismiss = { deleteProjectFor = null },
        )
    }
    archiveProjectFor?.let { p ->
        ArchiveProjectDialog(
            project = p,
            onBump = onBump,
            onDismiss = { archiveProjectFor = null },
        )
    }
    deleteTaskFor?.let { t ->
        AlertDialog(
            onDismissRequest = { deleteTaskFor = null },
            title = { Text("删除主任务") },
            text = { Text("删掉「${t.title}」及其子任务？移入回收站后可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTaskFor = null
                    val now = System.currentTimeMillis()
                    ProjectActions.softDeleteMainTask(app.db, t._id, now)
                    Reminders.rescheduleAll(app)
                    onBump()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTaskFor = null }) { Text("取消") } },
        )
    }
    scheduleFor?.let { t ->
        AlertDialog(
            onDismissRequest = { scheduleFor = null },
            title = { Text("排期") },
            text = {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                scheduleFor = null
                                val now = System.currentTimeMillis()
                                if (t.due != null) {
                                    TaskReschedule.rescheduleTaskToDate(app.db, t._id, Ui.local(now).date, Ui.zone, now)
                                } else {
                                    ProjectActions.scheduleMainTask(app.db, t._id, defaultTodayDueMillis(), null, now)
                                }
                                Reminders.rescheduleAll(app)
                                onBump()
                            }
                            .padding(horizontal = 4.dp),
                    ) { Text("今天（下一个整点）", fontSize = 15.sp) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                scheduleFor = null
                                val now = System.currentTimeMillis()
                                if (t.due != null) {
                                    TaskReschedule.rescheduleTaskToDate(
                                        app.db,
                                        t._id,
                                        Ui.local(now).date.plus(DatePeriod(days = 1)),
                                        Ui.zone,
                                        now,
                                    )
                                } else {
                                    ProjectActions.scheduleMainTask(app.db, t._id, androidTomorrow9amMillis(), null, now)
                                }
                                Reminders.rescheduleAll(app)
                                onBump()
                            }
                            .padding(horizontal = 4.dp),
                    ) { Text("明天 9:00", fontSize = 15.sp) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                scheduleFor = null
                                scheduleDateFor = t
                            }
                            .padding(horizontal = 4.dp),
                    ) { Text("选择日期…", fontSize = 15.sp) }
                    if (t.due != null) {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    scheduleFor = null
                                    val now = System.currentTimeMillis()
                                    ProjectActions.unscheduleMainTask(app.db, t._id, now)
                                    Reminders.rescheduleAll(app)
                                    onBump()
                                }
                                .padding(horizontal = 4.dp),
                        ) {
                            Text("取消排期（退回待排期）", fontSize = 15.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { scheduleFor = null }) { Text("取消") } },
        )
    }
    scheduleDateFor?.let { t ->
        val state = rememberDatePickerState(
            initialSelectedDateMillis = PickerDate.localMillisToUtcPickerMillis(t.due ?: System.currentTimeMillis()),
        )
        DatePickerDialog(
            onDismissRequest = { scheduleDateFor = null },
            confirmButton = {
                TextButton(onClick = {
                    val picked = state.selectedDateMillis
                    if (picked != null) {
                        val ld = java.time.Instant.ofEpochMilli(picked).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        val date = LocalDate(ld.year, ld.monthValue, ld.dayOfMonth)
                        val now = System.currentTimeMillis()
                        scheduleDateFor = null
                        if (t.due != null) {
                            TaskReschedule.rescheduleTaskToDate(app.db, t._id, date, Ui.zone, now)
                        } else {
                            val due = TaskTime.defaultDateDueMillis(date, Ui.zone)
                            val newEnd = t.end?.takeIf { it > due }
                            ProjectActions.scheduleMainTask(app.db, t._id, due, newEnd, now)
                        }
                        Reminders.rescheduleAll(app)
                        onBump()
                    }
                }) { Text("排期") }
            },
            dismissButton = { TextButton(onClick = { scheduleDateFor = null }) { Text("取消") } },
        ) { DatePicker(state) }
    }
}

/** 主任务树卡：未完成且待排期整行柔灰底色；展开区含子任务行与内联添加。 */
@Composable
private fun MainTaskTreeCard(
    dark: Boolean,
    dataVersion: Int,
    ms: ProjectMath.MainTaskSummary,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit = {},
    onMove: (up: Boolean) -> Unit,
    onDelete: () -> Unit,
    onScheduleClick: () -> Unit,
    onFollowUpClick: () -> Unit = {},
    onChangeExecStatus: (Long) -> Unit = {},
    onToggleSub: (Subs) -> Unit,
    onRenameSub: (Subs, String) -> Unit,
    onMoveSub: (Subs, Boolean) -> Unit,
    onDeleteSub: (Subs) -> Unit,
    onAddSub: (String, Long?) -> Unit,
    onSetSubPriority: (Subs, Long) -> Unit = { _, _ -> },
    onPromoteSub: (Subs) -> Unit = {},
) {
    val t = ms.task
    val done = t.done != 0L
    val unscheduledRow = !done && t.due == null
    val shape = RoundedCornerShape(18.dp)
    // 左滑删除：滑到底弹确认框，软删进回收站（与想法/待办页同构）
    val currentOnDelete by rememberUpdatedState(onDelete)
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false
    })
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            if (LocalDissolveController.current?.isHidden("task-${t._id}") != true) {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error, shape),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 20.dp), tint = MaterialTheme.colorScheme.onError)
                }
            }
        },
    ) {
    Surface(
        shape = shape,
        color = if (unscheduledRow) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (dark) 0.32f else 0.42f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
        modifier = Modifier.fillMaxWidth().toyShadow(shape, 2.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 主任务行
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            ) {
                Box(
                    Modifier.size(40.dp)
                        .semantics { contentDescription = t.title }
                        .toggleable(value = done, role = Role.Checkbox, onValueChange = { onToggleDone() }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(20.dp)
                            .background(if (done) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
                            .border(
                                width = if (t.priority == 3L) 2.6.dp else if (t.priority == 2L) 2.2.dp else 1.8.dp,
                                color = if (done) MaterialTheme.colorScheme.primary else Pal.priorityRing(t.priority, dark),
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onPrimary)
                    }
                }
                Column(Modifier.weight(1f).clickable(onClick = onEdit)) {
                    Text(
                        t.title,
                        fontSize = 15.sp,
                        fontWeight = if (t.priority == 3L && !done) FontWeight.SemiBold else FontWeight.Medium,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        if (!done && t.priority >= 2L) {
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(Pal.priorityTint(t.priority, dark))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    if (t.priority == 3L) "高优先级" else "中优先级",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Pal.priorityInk(t.priority, dark),
                                )
                            }
                        }
                        if (!done) {
                            ExecStatusBadge(
                                execStatus = t.exec_status,
                                done = t.done,
                                followUpDate = t.follow_up_date,
                                dark = dark,
                                onClick = {
                                    if (ProjectMath.TaskExecStatus.normalize(t.exec_status, t.done) == ProjectMath.TaskExecStatus.WAITING) {
                                        onFollowUpClick()
                                    }
                                },
                            )
                        }
                        // 日期芯片：有日期显时间（逾期红字）；无日期显「+ 排期」
                        val due = t.due
                        if (due != null) {
                            val endLabel = t.end?.takeIf { it > 0L }?.let { " – " + Ui.time(it) } ?: ""
                            val label = (if (ms.overdue) "逾期 · " else "") + Ui.dueTag(due) + endLabel
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(
                                        if (ms.overdue) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                    )
                                    .clickable(onClick = onScheduleClick)
                                    .padding(horizontal = 9.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (ms.overdue) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (ms.overdue) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        } else if (!done) {
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                                    .clickable(onClick = onScheduleClick)
                                    .padding(horizontal = 9.dp, vertical = 2.dp),
                            ) {
                                Text("+ 排期", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (ms.totalSubs > 0) {
                            val allDone = ms.allSubsDone
                            val sky = toyTint(ToyKind.SKY)
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(if (allDone) sky.fill else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    "子任务 ${ms.doneSubs}/${ms.totalSubs}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (allDone) sky.content else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(32.dp)) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        if (expanded) "收起子任务" else "展开子任务",
                        Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.outline,
                    )
                }
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.MoreVert, "主任务菜单", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("编辑") }, onClick = { menuOpen = false; onEdit() })
                        DropdownMenuItem(text = { Text("分享任务子树") }, onClick = { menuOpen = false; onShare() })
                        HorizontalDivider()
                        listOf(
                            ProjectMath.TaskExecStatus.TODO to "标为待处理",
                            ProjectMath.TaskExecStatus.IN_PROGRESS to "标为进行中",
                            ProjectMath.TaskExecStatus.WAITING to "标为等待反馈",
                            ProjectMath.TaskExecStatus.DONE to "标为已完成",
                        ).forEach { (st, lbl) ->
                            val cur = ProjectMath.TaskExecStatus.normalize(t.exec_status, t.done)
                            if (cur != st) {
                                DropdownMenuItem(text = { Text(lbl) }, onClick = { menuOpen = false; onChangeExecStatus(st) })
                            }
                        }
                        if (ProjectMath.TaskExecStatus.normalize(t.exec_status, t.done) == ProjectMath.TaskExecStatus.WAITING) {
                            DropdownMenuItem(text = { Text("设置跟进日期…") }, onClick = { menuOpen = false; onFollowUpClick() })
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("上移") }, onClick = { menuOpen = false; onMove(true) })
                        DropdownMenuItem(text = { Text("下移") }, onClick = { menuOpen = false; onMove(false) })
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                            onClick = { menuOpen = false; onDelete() },
                        )
                    }
                }
            }
            if (expanded) {
                HorizontalDivider(
                    Modifier.padding(horizontal = 14.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                )
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                    SubtaskList(
                        dark = dark,
                        taskId = ms.task._id,
                        dataVersion = dataVersion,
                        onToggleSub = onToggleSub,
                        onRenameSub = onRenameSub,
                        onMoveSub = onMoveSub,
                        onDeleteSub = onDeleteSub,
                        onAddSub = onAddSub,
                        onSetSubPriority = onSetSubPriority,
                        onPromoteSub = onPromoteSub,
                    )
                }
            }
        }
    }
    }
}

/** 展开区多级子任务树（迭代防环扁平化 + 缩进引导线 + 行尾菜单支持添加下级/优先级/提升为独立待办/级联删除）。 */
@Composable
private fun SubtaskList(
    dark: Boolean,
    taskId: Long,
    dataVersion: Int,
    onToggleSub: (Subs) -> Unit,
    onRenameSub: (Subs, String) -> Unit,
    onMoveSub: (Subs, Boolean) -> Unit,
    onDeleteSub: (Subs) -> Unit,
    onAddSub: (String, Long?) -> Unit,
    onSetSubPriority: (Subs, Long) -> Unit,
    onPromoteSub: (Subs) -> Unit,
) {
    val app = LocalContext.current.app
    val subs = remember(taskId, dataVersion) {
        app.db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
    }
    val flatNodes = remember(subs) { flattenSubtaskTree(subs) }
    var replyParentId by remember(taskId) { mutableStateOf<Long?>(null) }
    var replyTitle by remember(taskId) { mutableStateOf("") }
    var deleteConfirmSub by remember(taskId) { mutableStateOf<Pair<Subs, Int>?>(null) }

    flatNodes.forEach { node ->
        val sub = node.sub
        SubtaskRow(
            dark = dark,
            node = node,
            onToggle = { onToggleSub(sub) },
            onRename = { text -> onRenameSub(sub, text) },
            onMoveUp = { onMoveSub(sub, true) },
            onMoveDown = { onMoveSub(sub, false) },
            onAddChild = { replyParentId = sub._id; replyTitle = "" },
            onSetPriority = { prio -> onSetSubPriority(sub, prio) },
            onPromote = { onPromoteSub(sub) },
            onDelete = {
                val descendants = ProjectActions.countSubtaskDescendants(app.db, sub._id)
                if (descendants > 0) {
                    deleteConfirmSub = sub to descendants
                } else {
                    onDeleteSub(sub)
                }
            },
        )
        if (replyParentId == sub._id) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .padding(start = ((node.depth + 1).coerceAtMost(4) * 18).dp, top = 2.dp, bottom = 2.dp),
            ) {
                BasicTextField(
                    value = replyTitle,
                    onValueChange = { replyTitle = it },
                    modifier = Modifier.weight(1f),
                    textStyle = TextStyle(fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            val clean = replyTitle.trim()
                            if (clean.isNotEmpty()) {
                                onAddSub(clean, sub._id)
                                replyTitle = ""
                                replyParentId = null
                            }
                        },
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box(Modifier.padding(vertical = 6.dp)) {
                            if (replyTitle.isEmpty()) {
                                Text("添加下级子任务…", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                            }
                            inner()
                        }
                    },
                )
                IconButton(
                    onClick = { replyParentId = null; replyTitle = "" },
                    modifier = Modifier.size(30.dp),
                ) { Icon(Icons.Filled.Close, "取消", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline) }
                IconButton(
                    enabled = replyTitle.isNotBlank(),
                    onClick = {
                        val clean = replyTitle.trim()
                        if (clean.isNotEmpty()) {
                            onAddSub(clean, sub._id)
                            replyTitle = ""
                            replyParentId = null
                        }
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight, "添加", Modifier.size(16.dp),
                        tint = if (replyTitle.isBlank()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
    deleteConfirmSub?.let { (sub, count) ->
        AlertDialog(
            onDismissRequest = { deleteConfirmSub = null },
            title = { Text("删除子任务") },
            text = { Text("将一并删除「${sub.title}」及其 $count 个下级子任务，是否继续？") },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirmSub = null
                    onDeleteSub(sub)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteConfirmSub = null }) { Text("取消") } },
        )
    }
    // 「+ 添加子任务」内联输入：软键盘回车连续添加
    var newTitle by remember(taskId) { mutableStateOf("") }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
    ) {
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.Add, null, Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(4.dp))
        BasicTextField(
            value = newTitle,
            onValueChange = { newTitle = it },
            modifier = Modifier.weight(1f),
            textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    val clean = newTitle.trim()
                    if (clean.isNotEmpty()) {
                        onAddSub(clean, null)
                        newTitle = ""
                    }
                },
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { inner ->
                Box(Modifier.padding(vertical = 8.dp)) {
                    if (newTitle.isEmpty()) {
                        Text(
                            "添加子任务…",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                    inner()
                }
            },
        )
        IconButton(
            onClick = {
                val clean = newTitle.trim()
                if (clean.isNotEmpty()) {
                    onAddSub(clean, null)
                    newTitle = ""
                }
            },
            enabled = newTitle.isNotBlank(),
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, "添加子任务",
                Modifier.size(18.dp),
                tint = if (newTitle.isBlank()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** 单行多级子任务：缩进 + 淡竖线 + 优先级勾选圈 + 行内改名 + 行尾菜单。 */
@Composable
private fun SubtaskRow(
    dark: Boolean,
    node: FlatSubNode,
    onToggle: () -> Unit,
    onRename: (String) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onAddChild: () -> Unit,
    onSetPriority: (Long) -> Unit,
    onPromote: () -> Unit,
    onDelete: () -> Unit,
) {
    val sub = node.sub
    val isFirst = node.siblingIndex <= 0
    val isLast = node.siblingIndex >= node.siblingCount - 1
    val done = sub.done != 0L
    var text by remember(sub._id, sub.title) { mutableStateOf(sub.title) }
    var menuOpen by remember { mutableStateOf(false) }
    fun commit() {
        val clean = text.trim()
        if (clean.isEmpty()) {
            text = sub.title
        } else if (clean != sub.title) {
            onRename(clean)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp)
            .padding(start = (node.depth.coerceAtMost(4) * 18).dp),
    ) {
        if (node.depth > 0) {
            Box(
                Modifier.width(1.5.dp).height(26.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(1.dp)),
            )
            Spacer(Modifier.width(4.dp))
        }
        Box(
            Modifier.size(30.dp)
                .semantics { contentDescription = sub.title }
                .toggleable(value = done, role = Role.Checkbox, onValueChange = { onToggle() }),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(17.dp)
                    .background(if (done) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
                    .border(
                        if (sub.priority >= 2L && !done) 2.2.dp else 1.6.dp,
                        if (done) MaterialTheme.colorScheme.primary else Pal.priorityRing(sub.priority, dark),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (done) Icon(Icons.Filled.Check, null, Modifier.size(11.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
        if (node.depth > 4) {
            Text("L${node.depth + 1}", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(end = 4.dp))
        }
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f)
                .onFocusChanged { if (!it.isFocused && text != sub.title) commit() },
            textStyle = TextStyle(
                fontSize = 14.sp,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            ),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commit() }),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { inner ->
                Box(Modifier.padding(vertical = 8.dp)) {
                    if (text.isEmpty() && !done) {
                        Text("子任务内容", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                    }
                    inner()
                }
            },
        )
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.MoreVert, "子任务菜单", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("添加下级子任务") }, onClick = { menuOpen = false; onAddChild() })
                DropdownMenuItem(text = { Text("提升为独立待办") }, onClick = { menuOpen = false; onPromote() })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("优先级：高") }, onClick = { menuOpen = false; onSetPriority(3L) })
                DropdownMenuItem(text = { Text("优先级：中") }, onClick = { menuOpen = false; onSetPriority(2L) })
                DropdownMenuItem(text = { Text("优先级：无") }, onClick = { menuOpen = false; onSetPriority(0L) })
                if (!isFirst || !isLast) {
                    HorizontalDivider()
                    if (!isFirst) DropdownMenuItem(text = { Text("上移") }, onClick = { menuOpen = false; onMoveUp() })
                    if (!isLast) DropdownMenuItem(text = { Text("下移") }, onClick = { menuOpen = false; onMoveDown() })
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}

// ======================================================================
// 项目编辑器 / 菜单 / 删除弹窗
// ======================================================================

/** 项目编辑器：名称、简介、图标+色板、目标截止日（可选）、置顶开关。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectEditorSheet(
    projectId: Long?,
    dark: Boolean,
    dataVersion: Int,
    onBump: () -> Unit,
    onClose: () -> Unit,
    onSaved: (Long) -> Unit = {},
) {
    val app = LocalContext.current.app
    val existing = remember(projectId, dataVersion) {
        projectId?.let { app.db.yiqi.projectsQueries.selectProjectById(it).executeAsOneOrNull() }
    }
    var name by remember(projectId) { mutableStateOf(existing?.title.orEmpty()) }
    var description by remember(projectId) { mutableStateOf(existing?.description.orEmpty()) }
    var color by remember(projectId) { mutableStateOf(existing?.let { Color(it.color.toInt()) } ?: Pal.listColors.first()) }
    var icon by remember(projectId) { mutableStateOf(existing?.icon ?: 0L) }
    var targetDate by remember(projectId) { mutableStateOf(existing?.target_date) }
    var pinned by remember(projectId) { mutableStateOf(existing?.pin != 0L) }
    var showStyle by remember { mutableStateOf(false) }
    var showDatePick by remember { mutableStateOf(false) }

    if (showStyle) {
        StylePanelDialog(
            initialColor = color,
            initialIcon = icon,
            onConfirm = { selectedColor, selectedIcon ->
                color = selectedColor
                icon = selectedIcon
                showStyle = false
            },
            onDismiss = { showStyle = false },
        )
        return
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 20.dp).imePadding(),
        ) {
            EditorHeading(if (existing == null) "新建项目" else "编辑项目")
            TextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("项目名称，例如：装修新家", fontSize = 14.sp) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            TextField(
                value = description,
                onValueChange = { description = it },
                placeholder = { Text("项目简介（可选）", fontSize = 14.sp) },
                shape = RoundedCornerShape(16.dp),
                minLines = 2,
                maxLines = 4,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            MenuRow(listIcon(icon), "样式", iconTint = Pal.paint(color, dark)) { showStyle = true }
            Spacer(Modifier.height(3.dp))
            MenuRow(
                Icons.Filled.DateRange,
                if (targetDate != null) "目标日期 · ${projectTargetLabel(targetDate!!)}" else "目标日期 · 可选",
                iconTint = Pal.paint(color, dark),
            ) { showDatePick = true }
            Spacer(Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { pinned = !pinned }.padding(vertical = 6.dp),
            ) {
                Icon(
                    Icons.Filled.Star, null, Modifier.size(20.dp),
                    tint = if (pinned) Pal.paint(color, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Text("置顶项目", fontSize = 15.sp, modifier = Modifier.weight(1f))
                ToySwitch(checked = pinned, onCheckedChange = { pinned = it })
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                ToySavePill(
                    enabled = name.isNotBlank(),
                    label = if (existing == null) "创建" else "保存",
                    onClick = {
                        val now = System.currentTimeMillis()
                        val colorLong = color.toArgb().toLong()
                        if (existing == null) {
                            val id = ProjectActions.createProject(
                                db = app.db,
                                title = name,
                                description = description,
                                color = colorLong,
                                icon = icon,
                                targetDate = targetDate,
                                pin = if (pinned) 1L else 0L,
                                nowMillis = now,
                            )
                            if (id != null && id > 0) {
                                onBump()
                                onClose()
                                onSaved(id)
                            }
                        } else {
                            ProjectActions.updateProject(
                                db = app.db,
                                projectId = existing._id,
                                title = name,
                                description = description,
                                color = colorLong,
                                icon = icon,
                                targetDate = targetDate,
                                nowMillis = now,
                            )
                            if (pinned != (existing.pin != 0L)) {
                                ProjectActions.setProjectPin(app.db, existing._id, if (pinned) 1L else 0L, now)
                            }
                            onBump()
                            onClose()
                        }
                    },
                )
            }
        }
    }

    if (showDatePick) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = targetDate?.let { projectTargetToUtcMillis(it) }
                ?: PickerDate.localMillisToUtcPickerMillis(System.currentTimeMillis()),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    val picked = state.selectedDateMillis
                    if (picked != null) {
                        val ld = java.time.Instant.ofEpochMilli(picked).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        targetDate = ld.year * 10000L + ld.monthValue * 100L + ld.dayOfMonth
                    }
                    showDatePick = false
                }) { Text("确定") }
            },
            dismissButton = {
                Row {
                    if (targetDate != null) {
                        TextButton(onClick = { targetDate = null; showDatePick = false }) { Text("清除") }
                    }
                    TextButton(onClick = { showDatePick = false }) { Text("取消") }
                }
            },
        ) { DatePicker(state) }
    }
}

/** 项目长按菜单：编辑 / 置顶 / 完成 / 归档 / 删除（已结束项目显示重新进行中）。 */
@Composable
fun ProjectMenuDialog(
    project: Projects,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onComplete: () -> Unit,
    onArchive: () -> Unit,
    onReopen: () -> Unit,
    onMoveUp: () -> Unit = {},
    onMoveDown: () -> Unit = {},
    canMoveUp: Boolean = true,
    canMoveDown: Boolean = true,
    onDelete: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(project.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                MenuRow(Icons.Filled.Edit, "编辑项目") { onDismiss(); onEdit() }
                MenuRow(IcPushPin, if (project.pin == 0L) "置顶" else "取消置顶") { onDismiss(); onTogglePin() }
                if (canMoveUp) MenuRow(Icons.Filled.KeyboardArrowUp, "上移") { onDismiss(); onMoveUp() }
                if (canMoveDown) MenuRow(Icons.Filled.KeyboardArrowDown, "下移") { onDismiss(); onMoveDown() }
                if (project.status == ProjectMath.ProjectStatus.ACTIVE) {
                    MenuRow(Icons.Filled.Check, "完成项目") { onDismiss(); onComplete() }
                    MenuRow(Icons.AutoMirrored.Filled.List, "归档项目") { onDismiss(); onArchive() }
                } else {
                    MenuRow(Icons.Filled.Refresh, "重新进行中") { onDismiss(); onReopen() }
                }
                MenuRow(Icons.Filled.Delete, "删除项目", danger = true) { onDismiss(); onDelete() }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 删除项目双策略弹窗：默认 A 仅删项目保留任务，B 删除项目及其全部待办。 */
@Composable
fun DeleteProjectDialog(
    project: Projects,
    onBump: () -> Unit,
    onDeleted: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.app
    var deleteTasks by remember(project._id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除项目") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("「${project.title}」将被删除，请选择名下待办的处理方式：")
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .clickable { deleteTasks = false }.padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = !deleteTasks, onClick = { deleteTasks = false })
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text("A.（默认）仅删除项目，保留其待办", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "已排期任务将转为普通待办；待规划未完成任务将退回「想法」以保留入口，不会丢失。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .clickable { deleteTasks = true }.padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = deleteTasks, onClick = { deleteTasks = true })
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text("B. 删除项目及其全部待办", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "项目与名下主任务将同批移入回收站，可在回收站联动恢复。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val now = System.currentTimeMillis()
                ProjectActions.deleteProject(app.db, project._id, deleteTasks, now)
                Reminders.rescheduleAll(app)
                onDismiss()
                onBump()
                onDeleted()
            }) {
                Text(if (deleteTasks) "删除项目及全部待办" else "仅删除项目", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 归档项目弹窗：存在未完成主任务时明确告知并要求选择是否保留提醒（默认保留）。 */
@Composable
fun ArchiveProjectDialog(
    project: Projects,
    onBump: () -> Unit,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.app
    val impact = remember(project._id) {
        ProjectActions.inspectArchiveProjectImpact(app.db, project._id)
    }
    var disableReminders by remember(project._id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("归档项目") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("「${project.title}」还有 ${impact.incompleteTaskCount} 条未完成主任务，其中 ${impact.activeReminderTaskCount} 条带有效提醒，待规划 ${impact.unscheduledTaskCount} 条。请选择归档后如何处理提醒：")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .clickable { disableReminders = false }.padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = !disableReminders, onClick = { disableReminders = false })
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text("仅归档项目，保留未完成任务提醒", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("默认选项：已有提醒与排期保持不变", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (impact.activeReminderTaskCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { disableReminders = true }.padding(vertical = 4.dp),
                    ) {
                        RadioButton(selected = disableReminders, onClick = { disableReminders = true })
                        Spacer(Modifier.width(4.dp))
                        Column {
                            Text("归档并关闭未完成任务提醒", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("将关闭 ${impact.activeReminderTaskCount} 条未完成任务的提醒", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val now = System.currentTimeMillis()
                ProjectActions.archiveProject(
                    db = app.db,
                    projectId = project._id,
                    disableIncompleteTaskReminders = disableReminders && impact.activeReminderTaskCount > 0,
                    nowMillis = now,
                )
                Reminders.rescheduleAll(app)
                onDismiss()
                onBump()
            }) {
                Text(if (disableReminders && impact.activeReminderTaskCount > 0) "归档并关闭提醒" else "归档并保留提醒", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
