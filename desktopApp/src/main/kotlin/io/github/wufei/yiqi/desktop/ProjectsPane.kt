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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskReschedule
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Projects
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

private fun toProjectTaskItem(
    ms: ProjectMath.MainTaskSummary,
    subsByTask: Map<Long, List<Subs>>,
    zone: TimeZone,
    nowMillis: Long,
): ProjectTaskItem {
    val t = ms.task
    val subs = subsByTask[t._id].orEmpty()
    val tree = ProjectTaskModel.buildSubTree(subs)
    val total = subs.size
    val done = subs.count { it.done != 0L }
    val progress = if (t.done != 0L) 1f else if (total > 0) done.toFloat() / total else 0f
    val timeStatus = TaskTime.classify(t.done != 0L, t.due, t.end, zone, nowMillis)
    val overdue = TaskTime.isCrossDayOverdue(t.done != 0L, t.due, t.end, zone, nowMillis)
    return ProjectTaskItem(
        task = t,
        subs = subs,
        subTree = tree,
        doneSubs = done,
        totalSubs = total,
        progress = progress,
        overdue = overdue,
        timeStatus = timeStatus,
        allSubsDone = total > 0 && done == total,
        quadrant = TaskGrouper.quadrantOf(t.priority),
    )
}

/**
 * 正式多项目待办视图（Phase 2）：
 * - 项目列表来自正式 `projects` 表，支持状态筛选、搜索、旧版待办转项目（手动预览转换）；
 * - 单项目详情支持待规划隔离、排期、多级子任务、提升子任务、连接图与三象图；
 * - 项目归属待办域，不新增第五业务域。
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
    selectedProjectId: Long? = null,
    onSelectProject: (Long?) -> Unit = {},
    onCreateProjectTask: (projectId: Long, prefillDue: Long?, prefillPriority: Long?, focusSubtask: Boolean) -> Unit = { pid, due, prio, focus ->
        onEditTask(-1L, due, prio, focus)
    },
    onCreateProjectTaskDetailed: ((projectId: Long, prefillDue: Long?, prefillPriority: Long?, prefillTitle: String?, prefillEnd: Long?, onSaved: () -> Unit, onCancel: () -> Unit) -> Unit)? = null,
    onOpenNote: (Long) -> Unit = {},
) {
    val db = DesktopApp.db
    val snapshot = remember(version) { DesktopDataCache.getOrLoad(db, version) }
    val allProjects = snapshot.allProjects
    val aliveProjects = snapshot.aliveProjects
    val aliveProjectIds = snapshot.aliveProjectIds
    val allTasks = snapshot.aliveTasks
    val allSubs = snapshot.aliveSubs
    val nowMs = System.currentTimeMillis()
    val summaries = remember(snapshot, version) {
        ExplicitProjectModel.summarizeProjects(allProjects, allTasks, allSubs, desktopZone, nowMs)
    }
    val statusCounts = remember(summaries) {
        Triple(
            summaries.count { it.summary.project.status == ProjectMath.ProjectStatus.ACTIVE },
            summaries.count { it.summary.project.status == ProjectMath.ProjectStatus.COMPLETED },
            summaries.count { it.summary.project.status == ProjectMath.ProjectStatus.ARCHIVED },
        )
    }
    var statusFilter by remember { mutableStateOf(ProjectListStatusFilter.ACTIVE) }
    val visibleProjects = remember(summaries, statusFilter, searchQuery) {
        ExplicitProjectModel.filterProjects(summaries, statusFilter, searchQuery)
    }
    val legacyCandidates = remember(allTasks, allSubs, aliveProjectIds) {
        ExplicitProjectModel.findLegacySubtaskTasks(allTasks, allSubs, aliveProjectIds)
    }

    var viewMode by remember { mutableStateOf(ProjectViewMode.LIST) }
    var viewModeProjectId by remember { mutableStateOf<Long?>(null) }
    var expandedTaskIds by remember { mutableStateOf(setOf<Long>()) }
    var collapsedSubIds by remember { mutableStateOf(setOf<Long>()) }
    var doneCollapsed by remember { mutableStateOf(true) }
    var graphCollapsedIds by remember { mutableStateOf<Set<String>?>(null) }
    var showNewProject by remember { mutableStateOf(false) }
    var editingProjectId by remember { mutableStateOf<Long?>(null) }
    var deletingProject by remember { mutableStateOf<Projects?>(null) }
    var archivingProject by remember { mutableStateOf<Pair<Projects, ProjectActions.ArchiveProjectImpact>?>(null) }
    var moveTaskIds by remember { mutableStateOf<List<Long>?>(null) }
    var promotingSub by remember { mutableStateOf<Pair<Subs, Tasks>?>(null) }
    var legacyConvertIds by remember { mutableStateOf<List<Long>?>(null) }
    var deletingTask by remember { mutableStateOf<Tasks?>(null) }
    var deletingSub by remember { mutableStateOf<Pair<Subs, Int>?>(null) }
    var undoBanner by remember { mutableStateOf<DesktopUndoBanner?>(null) }
    var boardModal by remember { mutableStateOf(false) }
    var allDonePromptDismissedIds by remember { mutableStateOf(setOf<Long>()) }
    var showTemplatePicker by remember { mutableStateOf(false) }
    var saveTemplateProject by remember { mutableStateOf<Projects?>(null) }
    var linkNoteDialogProjectId by remember { mutableStateOf<Long?>(null) }

    val anyModal = showNewProject || editingProjectId != null || deletingProject != null ||
        archivingProject != null || moveTaskIds != null || promotingSub != null ||
        legacyConvertIds != null || deletingTask != null || deletingSub != null ||
        boardModal || showTemplatePicker || saveTemplateProject != null || linkNoteDialogProjectId != null
    LaunchedEffect(anyModal) { onModalStateChange(anyModal) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    // 聚焦任务定位：若该任务属于存活项目，自动进入该项目详情并高亮展开
    LaunchedEffect(focusedTaskId, aliveProjectIds) {
        val fid = focusedTaskId ?: return@LaunchedEffect
        val target = allTasks.firstOrNull { it._id == fid } ?: return@LaunchedEffect
        val pid = target.project_id?.takeIf { it in aliveProjectIds } ?: return@LaunchedEffect
        if (pid != selectedProjectId) onSelectProject(pid)
        expandedTaskIds = expandedTaskIds + fid
    }

    fun bump() = DesktopApp.bump()

    fun toggleDone(task: Tasks) {
        val now = System.currentTimeMillis()
        val markDone = task.done == 0L
        ProjectActions.setMainTaskDone(db, task._id, markDone, now)
        if (markDone) DesktopPetController.onYiqiGoalCompleted(task.title)
        bump()
    }

    fun updatePriority(task: Tasks, priority: Long) {
        val normalized = Pal.normalizePriority(priority)
        val (updated, undo) = TaskActions.setTasksPriority(db, listOf(task._id), normalized, System.currentTimeMillis())
        if (updated > 0) {
            undoBanner = DesktopUndoBanner(
                message = "已将「${task.title}」移至${Pal.priorityFullLabel(normalized)}",
                onUndo = {
                    TaskActions.undoBatchAction(db, undo, System.currentTimeMillis())
                    bump()
                },
            )
        }
        bump()
    }

    fun setProjectView(projectId: Long, mode: ProjectViewMode) {
        viewMode = mode
        viewModeProjectId = projectId
        ProjectActions.setProjectDefaultView(db, projectId, mode.key, System.currentTimeMillis())
        bump()
    }

    fun toggleDoneWithPet(task: Tasks) {
        val now = System.currentTimeMillis()
        val markDone = task.done == 0L
        ProjectActions.setMainTaskDone(db, task._id, markDone, now)
        if (markDone) DesktopPetController.onYiqiGoalCompleted(task.title)
        bump()
    }

    fun requestDeleteSub(sub: Subs) {
        val descCount = ProjectActions.countSubtaskDescendants(db, sub._id)
        if (descCount > 0) deletingSub = sub to descCount else {
            ProjectActions.softDeleteSubtaskCascade(db, sub._id, System.currentTimeMillis())
            bump()
        }
    }

    fun openArchive(project: Projects) {
        val impact = ProjectActions.inspectArchiveProjectImpact(db, project._id)
        if (impact.incompleteTaskCount > 0) {
            archivingProject = project to impact
        } else {
            ProjectActions.archiveProject(db, project._id, false, System.currentTimeMillis())
            bump()
        }
    }

    fun applyMove(ids: List<Long>, targetName: String?, snapshot: ProjectActions.TaskProjectMoveSnapshot) {
        val movedCount = snapshot.entries.size
        val skipped = snapshot.skippedUnscheduledTaskIds
        val message = when {
            movedCount > 0 && targetName != null -> "已将 $movedCount 条待办移至项目「$targetName」"
            movedCount > 0 -> "已将 $movedCount 条待办移出项目，转为普通待办"
            else -> "未移动任何待办"
        }
        val warning = if (skipped.isNotEmpty()) {
            "有 ${skipped.size} 条待规划待办尚未设置日期，已跳过移出；请先设日期后再移出项目"
        } else null
        undoBanner = DesktopUndoBanner(
            message = message,
            warning = warning,
            onUndo = if (snapshot.entries.isNotEmpty()) {
                {
                    ProjectActions.undoMoveTasksToProject(db, snapshot, System.currentTimeMillis())
                    bump()
                }
            } else null,
        )
    }

    fun onSubtaskPromoted(snapshot: ProjectActions.PromotedSubtaskSnapshot, title: String) {
        undoBanner = DesktopUndoBanner(
            message = "已将子任务「$title」提升为独立待办",
            onUndo = {
                ProjectActions.undoPromoteSubtask(db, snapshot, System.currentTimeMillis())
                bump()
            },
        )
    }

    val selectedSummary = selectedProjectId?.let { id -> summaries.firstOrNull { it.summary.project._id == id } }
    if (selectedProjectId != null && selectedSummary == null) {
        LaunchedEffect(selectedProjectId) { onSelectProject(null) }
    }
    // 切换项目时按 ProjectMath.ProjectView.normalize(proj.default_view) 恢复该项目上次视图
    LaunchedEffect(selectedProjectId, selectedSummary?.summary?.project?.default_view) {
        val pid = selectedProjectId
        val proj = selectedSummary?.summary?.project
        if (pid == null || proj == null) {
            viewModeProjectId = null
            viewMode = ProjectViewMode.LIST
        } else if (viewModeProjectId != pid) {
            viewModeProjectId = pid
            viewMode = ProjectViewMode.fromKey(proj.default_view)
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (selectedSummary == null) {
            // ---------------- 项目列表视图 ----------------
            BoxWithConstraints(
                Modifier.widthIn(max = 1180.dp).fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                val compactBar = maxWidth < 720.dp
                val narrowTemplateMenu = maxWidth < 640.dp
                var compactSearchExpanded by remember { mutableStateOf(false) }
                var listMoreMenuOpen by remember { mutableStateOf(false) }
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("项目", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        Spacer(Modifier.weight(1f))
                        val showSearchBox = !compactBar || compactSearchExpanded || searchQuery.isNotBlank()
                        if (showSearchBox) {
                            DesktopSearchBox(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                placeholder = if (compactBar) "搜索项目与任务" else "搜索项目与任务 (Ctrl+F)",
                                focusRequester = searchFocus,
                                modifier = Modifier.widthIn(min = 140.dp, max = if (compactBar) 170.dp else 230.dp)
                                    .width(if (compactBar) 164.dp else 230.dp),
                            )
                            if (compactBar) {
                                DesktopTooltip("收起搜索") {
                                    IconButton(
                                        onClick = {
                                            if (searchQuery.isNotEmpty()) onSearchChange("")
                                            compactSearchExpanded = false
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) { Icon(Icons.Filled.Close, "收起搜索", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline) }
                                }
                            }
                            Spacer(Modifier.width(if (compactBar) 2.dp else 8.dp))
                        } else {
                            DesktopTooltip("搜索项目、待办与子任务 (Ctrl+F)") {
                                IconButton(
                                    onClick = { compactSearchExpanded = true },
                                    modifier = Modifier.size(36.dp).focusRequester(searchFocus)
                                        .onFocusChanged { if (it.isFocused) compactSearchExpanded = true },
                                ) { Icon(Icons.Filled.Search, "搜索项目", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        if (narrowTemplateMenu) {
                            Box {
                                IconButton(onClick = { listMoreMenuOpen = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Filled.MoreVert, "更多", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                DropdownMenu(expanded = listMoreMenuOpen, onDismissRequest = { listMoreMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("从模板新建…", maxLines = 1, softWrap = false) },
                                        onClick = { listMoreMenuOpen = false; showTemplatePicker = true },
                                    )
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                        } else {
                            TextButton(onClick = { showTemplatePicker = true }) {
                                Text("从模板新建", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        Button(onClick = { showNewProject = true }, shape = RoundedCornerShape(Pal.radiusCapsule)) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("新建项目", maxLines = 1, softWrap = false)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    ) {
                        val (activeCount, completedCount, archivedCount) = statusCounts
                        listOf(
                            ProjectListStatusFilter.ACTIVE to "进行中 $activeCount",
                            ProjectListStatusFilter.COMPLETED to "已完成 $completedCount",
                            ProjectListStatusFilter.ARCHIVED to "已归档 $archivedCount",
                            ProjectListStatusFilter.ALL to "全部 ${summaries.size}",
                        ).forEach { (filter, label) ->
                            FilterPill(
                                label = label,
                                selected = statusFilter == filter,
                                dark = dark,
                                onClick = { statusFilter = filter },
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        if (legacyCandidates.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            FilterPill(
                                label = "旧版待办转项目 (${legacyCandidates.size})",
                                selected = false,
                                dark = dark,
                                onClick = { legacyConvertIds = legacyCandidates.map { it._id } },
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    undoBanner?.let { b ->
                        UndoNoticeBanner(banner = b, dark = dark, onDismiss = { undoBanner = null })
                        Spacer(Modifier.height(8.dp))
                    }
                    if (visibleProjects.isEmpty()) {
                        EmptyMascotState(
                            text = when {
                                searchQuery.isNotBlank() -> "没有匹配的项目"
                                statusFilter == ProjectListStatusFilter.ARCHIVED -> "还没有已归档的项目"
                                statusFilter == ProjectListStatusFilter.COMPLETED -> "还没有已完成的项目"
                                else -> "还没有项目"
                            },
                            kind = DomainKind.TASK,
                            hint = if (legacyCandidates.isNotEmpty()) "也可以点击上方「旧版待办转项目」手动选择转换带子任务的旧版待办" else "点击右上角「新建项目」开始组织多条待办",
                        )
                    } else {
                        val listState = rememberLazyListState()
                        Box(Modifier.fillMaxSize()) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(visibleProjects.size, key = { "proj-${visibleProjects[it].summary.project._id}" }) { idx ->
                                    val p = visibleProjects[idx]
                                    val project = p.summary.project
                                    ProjectListCard(
                                        dark = dark,
                                        item = p,
                                        onOpen = { onSelectProject(project._id) },
                                        onEdit = { editingProjectId = project._id },
                                        onTogglePin = {
                                            ProjectActions.setProjectPin(db, project._id, if (project.pin == 0L) 1L else 0L, System.currentTimeMillis())
                                            bump()
                                        },
                                        onMove = { up -> ProjectActions.moveProject(db, project._id, up, System.currentTimeMillis()); bump() },
                                        onComplete = { ProjectActions.setProjectStatus(db, project._id, ProjectMath.ProjectStatus.COMPLETED, System.currentTimeMillis()); bump() },
                                        onArchive = { openArchive(project) },
                                        onReopen = { ProjectActions.setProjectStatus(db, project._id, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis()); bump() },
                                        onDelete = { deletingProject = project },
                                        onSaveTemplate = { saveTemplateProject = project },
                                    )
                                }
                            }
                            DesktopVerticalScrollbar(listState)
                        }
                    }
                }
            }
        } else {
            // ---------------- 单项目详情视图 ----------------
            val proj = selectedSummary.summary.project
            val tint = projectTint(proj, dark)
            val linkedNotes = remember(version, proj._id, selectedSummary) {
                ProjectActions.selectLinkedNotesForProject(db, proj._id)
            }
            var linkedNotesExpanded by remember(proj._id) { mutableStateOf(false) }
            BoxWithConstraints(
                Modifier.widthIn(max = if (viewMode == ProjectViewMode.LIST) 1180.dp else 1560.dp)
                    .fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp),
            ) {
                val compactDetail = maxWidth < 760.dp
                val detailLayout = ProjectDetailLayoutPolicy.forHeight(maxHeight.value)
                Column(Modifier.fillMaxSize()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { onSelectProject(null); onFocusTaskChange(null) }) {
                            Text("‹ 全部项目", fontSize = 13.sp, maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                            Icon(listIcon(proj.icon), null, Modifier.size(16.dp), tint = tint)
                        }
                        Spacer(Modifier.width(7.dp))
                        Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
                        Spacer(Modifier.width(6.dp))
                        Text(proj.title, fontSize = if (compactDetail) 17.sp else 20.sp, fontWeight = FontWeight.SemiBold, color = Pal.projectTextTint(Color(proj.color.toInt()), dark), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (proj.pin != 0L) {
                            Spacer(Modifier.width(3.dp))
                            Icon(IcPushPin, "置顶", Modifier.size(14.dp), tint = tint)
                        }
                        if (proj.status != ProjectMath.ProjectStatus.ACTIVE) {
                            Spacer(Modifier.width(8.dp))
                            val statusLabel = if (proj.status == ProjectMath.ProjectStatus.ARCHIVED) "已归档" else "已完成"
                            Box(Modifier.clip(RoundedCornerShape(Pal.radiusCapsule)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 8.dp, vertical = 2.dp)) {
                                Text(statusLabel, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(4.dp))
                            TextButton(onClick = { ProjectActions.setProjectStatus(db, proj._id, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis()); bump() }) {
                                Text("恢复进行中", fontSize = 12.sp, maxLines = 1, softWrap = false)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        var detailMenuOpen by remember(proj._id) { mutableStateOf(false) }
                        Box {
                            DesktopTooltip("项目更多操作") {
                                IconButton(onClick = { detailMenuOpen = true }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Filled.MoreVert, "项目更多操作", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                                }
                            }
                            DesktopContextMenu(expanded = detailMenuOpen, offset = DpOffset((-140).dp, 4.dp), onDismissRequest = { detailMenuOpen = false }) {
                                DesktopMenuItem("编辑项目", Icons.Filled.Edit) { detailMenuOpen = false; editingProjectId = proj._id }
                                DesktopMenuItem("保存为模板", Icons.Filled.Share) { detailMenuOpen = false; saveTemplateProject = proj }
                                DesktopMenuItem(if (proj.pin == 0L) "置顶项目" else "取消置顶", IcPushPin) {
                                    detailMenuOpen = false
                                    ProjectActions.setProjectPin(db, proj._id, if (proj.pin == 0L) 1L else 0L, System.currentTimeMillis()); bump()
                                }
                                if (proj.status == ProjectMath.ProjectStatus.ACTIVE) {
                                    DesktopMenuItem("完成项目", Icons.Filled.Check) {
                                        detailMenuOpen = false
                                        ProjectActions.setProjectStatus(db, proj._id, ProjectMath.ProjectStatus.COMPLETED, System.currentTimeMillis()); bump()
                                    }
                                    DesktopMenuItem("归档项目", IcDone) { detailMenuOpen = false; openArchive(proj) }
                                } else {
                                    DesktopMenuItem("恢复进行中", Icons.Filled.Check) {
                                        detailMenuOpen = false
                                        ProjectActions.setProjectStatus(db, proj._id, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis()); bump()
                                    }
                                }
                                DesktopMenuDivider()
                                DesktopMenuItem("删除项目", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { detailMenuOpen = false; deletingProject = proj }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val tight = maxWidth < 720.dp
                        val summary = selectedSummary.summary
                        val progressText = projectProgressText(summary.totalTasks, summary.progress)
                        val subtaskText = if (summary.totalSubs == 0) "暂无子任务" else {
                            "${summary.doneSubs}/${summary.totalSubs} (${(summary.subtaskProgress.coerceIn(0f, 1f) * 100).toInt()}%)"
                        }
                        val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                if (proj.target_date != null) {
                                    Text("目标 ${projectTargetText(proj.target_date)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                if (proj.description.isNotBlank()) {
                                    Text(
                                        proj.description,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = if (tight) 2 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                            if (detailLayout.showProgressBars) {
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("主任务进度", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                        Spacer(Modifier.weight(1f))
                                        Text(progressText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
                                    }
                                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                                        if (summary.totalTasks > 0) {
                                            Box(Modifier.fillMaxWidth(summary.progress.coerceIn(0f, 1f)).height(6.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(tint))
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("已完成 ${summary.doneTasks}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                        Text("未完成 ${summary.openTasks}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                        if (summary.overdueCount > 0) {
                                            Box(
                                                Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                                    .background(Pal.dangerColor(dark).copy(alpha = if (dark) 0.22f else 0.12f))
                                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                            ) {
                                                Text("逾期 ${summary.overdueCount}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Pal.dangerColor(dark), maxLines = 1)
                                            }
                                        }
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("子任务进度", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                        Spacer(Modifier.weight(1f))
                                        Text(subtaskText, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                                        if (summary.totalSubs > 0) {
                                            Box(Modifier.fillMaxWidth(summary.subtaskProgress.coerceIn(0f, 1f)).height(6.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)))
                                        }
                                    }
                                    Text("待规划 ${summary.unscheduledCount} · 已排期 ${summary.scheduledCount}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                                }
                            }
                            } else {
                                // 低高度：压缩为单行摘要，把可用高度留给看板/任务列表
                                Text(
                                    "主任务 $progressText · 已完成 ${summary.doneTasks} · 未完成 ${summary.openTasks} · 待规划 ${summary.unscheduledCount} · 已排期 ${summary.scheduledCount}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (detailLayout.showNextTask) summary.nextTask?.let { next ->
                                val nt = next.task
                                val nextBadge = formatTaskTimeBadge(
                                    TaskTime.classify(nt.done != 0L, nt.due, nt.end, desktopZone, nowMs),
                                    nt.due, nt.end, todayDate, desktopZone,
                                )
                                Surface(
                                    shape = RoundedCornerShape(DesignTokens.card),
                                    color = tint.copy(alpha = if (dark) 0.16f else 0.09f),
                                    border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth().clickable { onEditTask(nt._id, null, null, false) },
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                                        Box(
                                            Modifier.clip(RoundedCornerShape(Pal.radiusCapsule)).background(tint.copy(alpha = 0.2f)).padding(horizontal = 6.dp, vertical = 1.dp),
                                        ) { Text("下一项待办", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1) }
                                        Spacer(Modifier.width(8.dp))
                                        Box(
                                            Modifier.size(16.dp).clip(CircleShape).border(2.dp, tint, CircleShape).clickable { toggleDone(nt) },
                                        )
                                        Spacer(Modifier.width(7.dp))
                                        Text(
                                            nt.title,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (nt.due == null) {
                                            Text("待规划", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                                        } else if (nextBadge.text.isNotEmpty()) {
                                            Text(
                                                nextBadge.text,
                                                fontSize = 12.sp,
                                                color = when (nextBadge.tone) {
                                                    TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                                    TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                                    TaskTimeBadgeTone.ACCENT -> Candy.ink(DomainKind.TASK, dark)
                                                    TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                ) {
                                    ProjectViewMode.entries.forEach { mode ->
                                        FilterPill(
                                            label = mode.label,
                                            selected = viewMode == mode,
                                            dark = dark,
                                            onClick = { setProjectView(proj._id, mode) },
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = { onCreateProjectTask(proj._id, null, null, false) },
                                    shape = RoundedCornerShape(Pal.radiusCapsule),
                                ) {
                                    Icon(Icons.Filled.Add, null, Modifier.size(17.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("新建待办", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    undoBanner?.let { b ->
                        UndoNoticeBanner(banner = b, dark = dark, onDismiss = { undoBanner = null })
                        Spacer(Modifier.height(8.dp))
                    }
                    // 5.3 全部主任务完成提示：仅提示用户确认，绝不强制或自动归档
                    if (proj.status == ProjectMath.ProjectStatus.ACTIVE &&
                        selectedSummary.summary.allMainTasksDone &&
                        proj._id !in allDonePromptDismissedIds
                    ) {
                        Surface(
                            shape = RoundedCornerShape(DesignTokens.card),
                            color = Candy.soft(DomainKind.TASK, dark),
                            border = BorderStroke(1.dp, Candy.main(DomainKind.TASK).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    "所有主任务已完成，是否标记项目为已完成？",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Candy.ink(DomainKind.TASK, dark),
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = {
                                        ProjectActions.setProjectStatus(db, proj._id, ProjectMath.ProjectStatus.COMPLETED, System.currentTimeMillis())
                                        bump()
                                    },
                                ) { Text("标记项目完成", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                TextButton(
                                    onClick = { allDonePromptDismissedIds = allDonePromptDismissedIds + proj._id },
                                ) { Text("暂不", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            }
                        }
                        Spacer(Modifier.height(7.dp))
                    }
                    // 5.5 项目关联记事（可折叠资料区）
                    Surface(
                        shape = RoundedCornerShape(DesignTokens.card),
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.weight(1f).clickable { linkedNotesExpanded = !linkedNotesExpanded },
                                ) {
                                    Text(if (linkedNotesExpanded) "▾" else "▸", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                    Text("关联记事 (${linkedNotes.size})", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                                    if (!linkedNotesExpanded && linkedNotes.isNotEmpty()) {
                                        linkedNotes.take(2).forEach { note ->
                                            Box(
                                                Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(Pal.radiusCapsule))
                                                    .clickable { onOpenNote(note._id) }
                                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    note.title.ifBlank { "无标题记事" },
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.widthIn(max = 120.dp),
                                                )
                                            }
                                        }
                                        if (linkedNotes.size > 2) {
                                            Text("+${linkedNotes.size - 2}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                                TextButton(
                                    onClick = { linkNoteDialogProjectId = proj._id },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) { Text("+ 关联已有记事", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                TextButton(
                                    onClick = {
                                        val newId = ProjectActions.createNoteForProject(
                                            db = db,
                                            projectId = proj._id,
                                            title = "未命名记事",
                                            body = "",
                                            nowMillis = System.currentTimeMillis(),
                                        )
                                        if (newId != null) {
                                            bump()
                                            onOpenNote(newId)
                                        }
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) { Text("+ 新建记事", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            }
                            if (linkedNotesExpanded) {
                                if (linkedNotes.isEmpty()) {
                                    Text("暂无关联记事，可将已有记事关联到此项目，或在项目下新建记事。", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = 16.dp, top = 2.dp, bottom = 4.dp))
                                } else {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.fillMaxWidth().heightIn(max = detailLayout.linkedNotesExpandedMaxHeightDp.dp).padding(start = 16.dp, top = 2.dp, bottom = 4.dp).verticalScroll(rememberScrollState()),
                                    ) {
                                        linkedNotes.forEach { note ->
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                                Column(
                                                    Modifier.weight(1f).clickable { onOpenNote(note._id) }.padding(vertical = 3.dp),
                                                ) {
                                                    Text(note.title.ifBlank { "无标题记事" }, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text("更新于 ${dateHead(note.updated)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                                                }
                                                TextButton(
                                                    onClick = {
                                                        val now = System.currentTimeMillis()
                                                        ProjectActions.unlinkNoteFromProject(db, proj._id, note._id, now)
                                                        undoBanner = DesktopUndoBanner(
                                                            message = "已解除与「${note.title.ifBlank { "无标题记事" }}」的关联；原记事与附件完好保留",
                                                            undoLabel = "重新关联",
                                                            onUndo = {
                                                                ProjectActions.linkNoteToProject(db, proj._id, note._id, System.currentTimeMillis())
                                                                bump()
                                                            },
                                                        )
                                                        bump()
                                                    },
                                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                                ) { Text("解除关联", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, softWrap = false) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    if (viewMode == ProjectViewMode.LIST) {
                        // Phase 4.4 项目内快速添加：接入 QuickAdd.parseRich 实时预览与 #项目 补全；
                        // 未输入明确 #其他项目 时默认继承当前项目 proj._id。
                        var quickText by remember(proj._id) { mutableStateOf(TextFieldValue("")) }
                        var quickMode by remember(proj._id) { mutableIntStateOf(0) } // 0 待规划 1 今天 2 明天 3 选日期
                        var quickExplicitProjectId by remember(proj._id) { mutableStateOf<Long?>(null) }
                        var quickFocused by remember(proj._id) { mutableStateOf(false) }
                        var quickSuppressed by remember(proj._id) { mutableStateOf(false) }
                        var quickAutocompleteIndex by remember(proj._id) { mutableIntStateOf(0) }
                        var quickNotice by remember(proj._id) { mutableStateOf("") }
                        val quickThrottle = remember(proj._id) { SubmitThrottle() }
                        val projectOptions = remember(aliveProjects) {
                            aliveProjects.map { QuickAdd.ProjectOption(it._id, it.title) }
                        }
                        val quickNow = System.currentTimeMillis()
                        val quickParsed = QuickAdd.parseRich(
                            quickText.text,
                            quickNow,
                            desktopZone,
                            projectOptions,
                            quickExplicitProjectId,
                        )
                        val quickAutoCtx = if (quickFocused && !quickSuppressed && quickText.text.isNotBlank()) {
                            QuickAdd.findProjectAutocomplete(quickText.text, quickText.selection.end, projectOptions)
                        } else null
                        fun openQuickEditor() {
                            val raw = quickText.text.trim()
                            val rich = QuickAdd.parseRich(raw, System.currentTimeMillis(), desktopZone, projectOptions, quickExplicitProjectId)
                            val draft = QuickAddDraft(
                                rawText = raw,
                                title = rich.title.ifBlank { raw },
                                due = rich.due.takeIf { it > 0L },
                                end = rich.end.takeIf { it > 0L && rich.due > 0L && it > rich.due },
                                priority = rich.priority,
                                projectId = rich.projectMention.matchedProjectId ?: quickExplicitProjectId ?: proj._id,
                            )
                            val clear = {
                                quickText = TextFieldValue("")
                                quickMode = 0
                                quickExplicitProjectId = null
                                quickNotice = ""
                            }
                            val cancel = {
                                quickMode = 0
                            }
                            if (onCreateProjectTaskDetailed != null) {
                                onCreateProjectTaskDetailed(
                                    proj._id,
                                    draft.due,
                                    draft.priority.toLong().takeIf { it > 0L },
                                    draft.title.ifBlank { null },
                                    draft.end,
                                    clear,
                                    cancel,
                                )
                            } else {
                                onCreateProjectTask(proj._id, draft.due, draft.priority.toLong().takeIf { it > 0L }, false)
                                quickMode = 0
                                clear()
                            }
                        }
                        fun submitQuick() {
                            val raw = quickText.text.trim()
                            if (raw.isEmpty()) return
                            if (quickMode == 3) { openQuickEditor(); return }
                            val now = System.currentTimeMillis()
                            if (!quickThrottle.tryAcquire(raw, now)) return
                            val rich = QuickAdd.parseRich(raw, now, desktopZone, projectOptions, quickExplicitProjectId)
                            if (rich.projectMention.state == QuickAdd.ProjectMatchState.AMBIGUOUS) {
                                quickNotice = "有重名项目，请选择："
                                return
                            }
                            val title = rich.title.trim().ifBlank { raw }
                            val today = local(now).date
                            val presetDue = when (quickMode) {
                                1 -> TaskTime.defaultTodayDueMillis(now, desktopZone)
                                2 -> TaskTime.defaultDateDueMillis(today.plus(DatePeriod(days = 1)), desktopZone)
                                else -> null
                            }
                            val due = if (rich.due > 0L) rich.due else presetDue
                            val end = if (due != null && rich.end > due) rich.end else null
                            val targetProjectId = rich.projectMention.matchedProjectId?.takeIf { it in aliveProjectIds } ?: proj._id
                            ProjectActions.addMainTask(
                                db = db,
                                projectId = targetProjectId,
                                title = title,
                                note = "",
                                priority = rich.priority.toLong(),
                                due = due,
                                end = end,
                                nowMillis = now,
                            )
                            quickText = TextFieldValue("")
                            quickExplicitProjectId = null
                            quickNotice = ""
                            bump()
                        }
                        val quickAnchorProject = quickParsed.projectMention.matchedProjectId?.let { id -> aliveProjects.firstOrNull { it._id == id } }
                            ?: quickExplicitProjectId?.let { id -> aliveProjects.firstOrNull { it._id == id } }
                            ?: proj
                        Box(Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(Pal.radiusCapsule))
                                        .background(Pal.cardColor(dark))
                                        .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f), RoundedCornerShape(Pal.radiusCapsule))
                                        .padding(start = 12.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
                                ) {
                                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp), tint = tint)
                                    Spacer(Modifier.width(8.dp))
                                    BasicTextField(
                                        value = quickText,
                                        onValueChange = {
                                            quickText = it
                                            quickSuppressed = false
                                            quickNotice = ""
                                            quickAutocompleteIndex = 0
                                        },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                                        cursorBrush = SolidColor(tint),
                                        modifier = Modifier.weight(1f).widthIn(min = 140.dp).height(34.dp)
                                            .onFocusChanged { quickFocused = it.isFocused }
                                            .onPreviewKeyEvent { ev ->
                                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                                if (quickAutoCtx != null && quickAutoCtx.suggestions.isNotEmpty()) {
                                                    when (ev.key) {
                                                        Key.Tab -> {
                                                            val chosen = quickAutoCtx.suggestions[quickAutocompleteIndex.coerceIn(0, quickAutoCtx.suggestions.lastIndex)]
                                                            val (updated, cursor) = QuickAdd.applyProjectAutocomplete(quickText.text, quickAutoCtx, chosen)
                                                            quickText = TextFieldValue(updated, TextRange(cursor))
                                                            quickExplicitProjectId = chosen.id
                                                            quickSuppressed = true
                                                            true
                                                        }
                                                        Key.DirectionDown -> {
                                                            quickAutocompleteIndex = (quickAutocompleteIndex + 1) % quickAutoCtx.suggestions.size
                                                            true
                                                        }
                                                        Key.DirectionUp -> {
                                                            quickAutocompleteIndex = (quickAutocompleteIndex - 1 + quickAutoCtx.suggestions.size) % quickAutoCtx.suggestions.size
                                                            true
                                                        }
                                                        Key.Escape -> { quickSuppressed = true; true }
                                                        else -> if (ev.shouldCommitOnEnter(quickText.composition)) { submitQuick(); true } else false
                                                    }
                                                } else if (ev.shouldCommitOnEnter(quickText.composition)) { submitQuick(); true }
                                                else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape && quickText.text.isNotEmpty()) {
                                                    quickText = TextFieldValue("")
                                                    quickExplicitProjectId = null
                                                    quickSuppressed = true
                                                    true
                                                } else false
                                            },
                                        decorationBox = { inner ->
                                            Box(contentAlignment = Alignment.CenterStart) {
                                                if (quickText.text.isEmpty()) {
                                                    Text("快速添加待办（默认进入待规划，可输入明天 15:00 #项目 !高）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                                inner()
                                            }
                                        },
                                    )
                                    if (compactDetail) {
                                        var quickPresetMenuOpen by remember(proj._id) { mutableStateOf(false) }
                                        Box {
                                            ProjectQuickPill(
                                                label = when (quickMode) {
                                                    1 -> "今天"
                                                    2 -> "明天"
                                                    3 -> "选日期…"
                                                    else -> "待规划"
                                                },
                                                selected = true,
                                                dark = dark,
                                                onClick = { quickPresetMenuOpen = true },
                                            )
                                            DropdownMenu(expanded = quickPresetMenuOpen, onDismissRequest = { quickPresetMenuOpen = false }) {
                                                listOf(
                                                    0 to "待规划",
                                                    1 to "今天",
                                                    2 to "明天",
                                                    3 to "选日期…",
                                                ).forEach { (mode, label) ->
                                                    DropdownMenuItem(
                                                        text = { Text(label, maxLines = 1, softWrap = false) },
                                                        onClick = {
                                                            quickPresetMenuOpen = false
                                                            if (mode == 3) {
                                                                quickMode = 3
                                                                openQuickEditor()
                                                            } else {
                                                                quickMode = mode
                                                            }
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.width(4.dp))
                                    } else {
                                        listOf(
                                            0 to "待规划",
                                            1 to "今天",
                                            2 to "明天",
                                        ).forEach { (mode, label) ->
                                            ProjectQuickPill(label = label, selected = quickMode == mode, dark = dark, onClick = { quickMode = mode })
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        ProjectQuickPill(label = "选日期…", selected = quickMode == 3, dark = dark, onClick = { quickMode = 3; openQuickEditor() })
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    Box(
                                        Modifier.size(30.dp).clip(CircleShape).background(tint).clickable { submitQuick() },
                                        contentAlignment = Alignment.Center,
                                    ) { Icon(Icons.Filled.Check, "添加待办", Modifier.size(16.dp), tint = Pal.onAccent(tint)) }
                                }
                                if (quickAutoCtx != null && quickAutoCtx.suggestions.isNotEmpty()) {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                                        shape = RoundedCornerShape(DesignTokens.card),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        shadowElevation = 3.dp,
                                    ) {
                                        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                            quickAutoCtx.suggestions.forEachIndexed { idx, option ->
                                                val highlighted = idx == quickAutocompleteIndex.coerceIn(0, quickAutoCtx.suggestions.lastIndex)
                                                DesktopMenuItem(
                                                    label = (if (highlighted) "▸ #" else "   #") + option.title,
                                                    color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                    onClick = {
                                                        val (updated, cursor) = QuickAdd.applyProjectAutocomplete(quickText.text, quickAutoCtx, option)
                                                        quickText = TextFieldValue(updated, TextRange(cursor))
                                                        quickExplicitProjectId = option.id
                                                        quickSuppressed = true
                                                    },
                                                )
                                            }
                                            Text(
                                                "↑↓ 选择 · Tab 补全 · Esc 关闭 · Enter 创建",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.outline,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                }
                                if (quickText.text.isNotBlank()) {
                                    val mention = quickParsed.projectMention
                                    Column(
                                        Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text("标题：${quickParsed.title.ifBlank { "（无标题）" }}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                            if (quickParsed.due > 0L) {
                                                val ldt = local(quickParsed.due)
                                                val dateText = "${ldt.month.number}月${ldt.day}日 ${"%02d:%02d".format(ldt.hour, ldt.minute)}" +
                                                    if (quickParsed.end > quickParsed.due) "–${"%02d:%02d".format(local(quickParsed.end).hour, local(quickParsed.end).minute)}" else ""
                                                Text(dateText, fontSize = 12.sp, color = tint, maxLines = 1, softWrap = false)
                                            } else {
                                                Text(if (quickMode == 2) "明天 09:00（默认）" else if (quickMode == 1) "今天（默认）" else "待规划（默认）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, softWrap = false)
                                            }
                                            Box(Modifier.size(8.dp).clip(CircleShape).background(projectTint(quickAnchorProject, dark)))
                                            Text(quickAnchorProject.title, fontSize = 12.sp, color = Pal.projectTextTint(Color(quickAnchorProject.color.toInt()), dark), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (quickParsed.hasExplicitPriority) {
                                                Box(Modifier.clip(RoundedCornerShape(DesignTokens.chip)).background(Pal.prioritySoftBg(quickParsed.priority.toLong(), dark)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                                                    Text(Pal.priorityFullLabel(quickParsed.priority.toLong()), fontSize = 12.sp, color = Pal.priorityColor(quickParsed.priority.toLong(), dark), maxLines = 1)
                                                }
                                            }
                                        }
                                        when (mention.state) {
                                            QuickAdd.ProjectMatchState.AMBIGUOUS -> {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(quickNotice.ifBlank { "有重名项目，请选择：" }, fontSize = 12.sp, color = Pal.dangerColor(dark), maxLines = 1)
                                                    mention.candidates.forEach { c ->
                                                        Box(
                                                            Modifier.clip(RoundedCornerShape(Pal.radiusCapsule)).background(Candy.soft(DomainKind.TASK, dark)).clickable { quickExplicitProjectId = c.id }.padding(horizontal = 8.dp, vertical = 2.dp),
                                                        ) { Text(c.title, fontSize = 12.sp, color = Candy.ink(DomainKind.TASK, dark)) }
                                                    }
                                                }
                                            }
                                            QuickAdd.ProjectMatchState.UNMATCHED -> {
                                                Text("未匹配 #${mention.rawQuery}，将保留原文本", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                                            }
                                            else -> Unit
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val nowDetail = System.currentTimeMillis()
                        val subsByTask = selectedSummary.subsByTask
                        val unscheduledItems = remember(selectedSummary, allSubs, version) {
                            selectedSummary.unscheduledTasks.map { toProjectTaskItem(it, subsByTask, desktopZone, nowDetail) }
                        }
                        val scheduledItems = remember(selectedSummary, allSubs, version) {
                            selectedSummary.scheduledTasks.map { toProjectTaskItem(it, subsByTask, desktopZone, nowDetail) }
                        }
                        val doneItems = remember(selectedSummary, allSubs, version) {
                            selectedSummary.doneTasks.map { toProjectTaskItem(it, subsByTask, desktopZone, nowDetail) }
                        }
                        val detailListState = rememberLazyListState()
                        Box(Modifier.fillMaxSize()) {
                            LazyColumn(
                                state = detailListState,
                                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                item("sec-unscheduled") {
                                    Text(
                                        "待规划 (${unscheduledItems.size}) · 不计入今天、逾期和提醒",
                                        fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                                    )
                                }
                                items(unscheduledItems.size, key = { "pt-${unscheduledItems[it].task._id}" }) { idx ->
                                    val item = unscheduledItems[idx]
                                    val t = item.task
                                    ProjectMainTaskCard(
                                        dark = dark,
                                        item = item,
                                        projectId = proj._id,
                                        expanded = t._id in expandedTaskIds || focusedTaskId == t._id,
                                        focused = focusedTaskId == t._id,
                                        collapsedSubIds = collapsedSubIds,
                                        onToggleExpand = { expandedTaskIds = if (t._id in expandedTaskIds) expandedTaskIds - t._id else expandedTaskIds + t._id },
                                        onToggleSubCollapse = { subId -> collapsedSubIds = if (subId in collapsedSubIds) collapsedSubIds - subId else collapsedSubIds + subId },
                                        onToggleDone = { toggleDone(t) },
                                        onEdit = { onEditTask(t._id, null, null, false) },
                                        onChangePriority = { p -> updatePriority(t, p) },
                                        onSchedule = { date ->
                                            val now = System.currentTimeMillis()
                                            val dueMillis = if (date == local(now).date) {
                                                TaskTime.defaultTodayDueMillis(now, desktopZone)
                                            } else {
                                                TaskTime.defaultDateDueMillis(date, desktopZone)
                                            }
                                            ProjectActions.scheduleMainTask(db, t._id, dueMillis, null, now)
                                            bump()
                                        },
                                        onUnschedule = null,
                                        onMoveUp = { ProjectActions.moveMainTask(db, proj._id, t._id, true, System.currentTimeMillis()); bump() },
                                        onMoveDown = { ProjectActions.moveMainTask(db, proj._id, t._id, false, System.currentTimeMillis()); bump() },
                                        onMoveToProject = { moveTaskIds = listOf(t._id) },
                                        onDelete = { deletingTask = t },
                                        onRequestDeleteSub = ::requestDeleteSub,
                                        onPromoteSub = { sub -> promotingSub = sub to t },
                                        onAddSubtask = { parentId, title ->
                                            ProjectActions.addSubtask(db, t._id, title, System.currentTimeMillis(), parentId = parentId)
                                            bump()
                                        },
                                    )
                                }
                                item("sec-scheduled") {
                                    Text(
                                        "已排期 (${scheduledItems.size})",
                                        fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                                    )
                                }
                                items(scheduledItems.size, key = { "pt-${scheduledItems[it].task._id}" }) { idx ->
                                    val item = scheduledItems[idx]
                                    val t = item.task
                                    ProjectMainTaskCard(
                                        dark = dark,
                                        item = item,
                                        projectId = proj._id,
                                        expanded = t._id in expandedTaskIds || focusedTaskId == t._id,
                                        focused = focusedTaskId == t._id,
                                        collapsedSubIds = collapsedSubIds,
                                        onToggleExpand = { expandedTaskIds = if (t._id in expandedTaskIds) expandedTaskIds - t._id else expandedTaskIds + t._id },
                                        onToggleSubCollapse = { subId -> collapsedSubIds = if (subId in collapsedSubIds) collapsedSubIds - subId else collapsedSubIds + subId },
                                        onToggleDone = { toggleDone(t) },
                                        onEdit = { onEditTask(t._id, null, null, false) },
                                        onChangePriority = { p -> updatePriority(t, p) },
                                        onSchedule = { date ->
                                            if (t.due == null) {
                                                val now = System.currentTimeMillis()
                                                val dueMillis = if (date == local(now).date) {
                                                    TaskTime.defaultTodayDueMillis(now, desktopZone)
                                                } else {
                                                    TaskTime.defaultDateDueMillis(date, desktopZone)
                                                }
                                                ProjectActions.scheduleMainTask(db, t._id, dueMillis, null, now)
                                            } else {
                                                TaskReschedule.rescheduleTaskToDate(db, t._id, date, desktopZone, System.currentTimeMillis())
                                            }
                                            bump()
                                        },
                                        onUnschedule = { ProjectActions.unscheduleMainTask(db, t._id, System.currentTimeMillis()); bump() },
                                        onMoveUp = { ProjectActions.moveMainTask(db, proj._id, t._id, true, System.currentTimeMillis()); bump() },
                                        onMoveDown = { ProjectActions.moveMainTask(db, proj._id, t._id, false, System.currentTimeMillis()); bump() },
                                        onMoveToProject = { moveTaskIds = listOf(t._id) },
                                        onDelete = { deletingTask = t },
                                        onRequestDeleteSub = ::requestDeleteSub,
                                        onPromoteSub = { sub -> promotingSub = sub to t },
                                        onAddSubtask = { parentId, title ->
                                            ProjectActions.addSubtask(db, t._id, title, System.currentTimeMillis(), parentId = parentId)
                                            bump()
                                        },
                                    )
                                }
                                item("sec-done") {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().clickable { doneCollapsed = !doneCollapsed }.padding(top = 8.dp, bottom = 2.dp),
                                    ) {
                                        Text(if (doneCollapsed) "▸" else "▾", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                        Spacer(Modifier.width(5.dp))
                                        Text("已完成 (${doneItems.size})", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                                if (!doneCollapsed) {
                                    items(doneItems.size, key = { "pt-${doneItems[it].task._id}" }) { idx ->
                                        val item = doneItems[idx]
                                        val t = item.task
                                        ProjectMainTaskCard(
                                            dark = dark,
                                            item = item,
                                            projectId = proj._id,
                                            expanded = t._id in expandedTaskIds,
                                            focused = focusedTaskId == t._id,
                                            collapsedSubIds = collapsedSubIds,
                                            onToggleExpand = { expandedTaskIds = if (t._id in expandedTaskIds) expandedTaskIds - t._id else expandedTaskIds + t._id },
                                            onToggleSubCollapse = { subId -> collapsedSubIds = if (subId in collapsedSubIds) collapsedSubIds - subId else collapsedSubIds + subId },
                                            onToggleDone = { toggleDone(t) },
                                            onEdit = { onEditTask(t._id, null, null, false) },
                                            onChangePriority = { p -> updatePriority(t, p) },
                                            onSchedule = { date -> TaskReschedule.rescheduleTaskToDate(db, t._id, date, desktopZone, System.currentTimeMillis()); bump() },
                                            onUnschedule = { ProjectActions.unscheduleMainTask(db, t._id, System.currentTimeMillis()); bump() },
                                            onMoveUp = { ProjectActions.moveMainTask(db, proj._id, t._id, true, System.currentTimeMillis()); bump() },
                                            onMoveDown = { ProjectActions.moveMainTask(db, proj._id, t._id, false, System.currentTimeMillis()); bump() },
                                            onMoveToProject = { moveTaskIds = listOf(t._id) },
                                            onDelete = { deletingTask = t },
                                            onRequestDeleteSub = ::requestDeleteSub,
                                            onPromoteSub = { sub -> promotingSub = sub to t },
                                            onAddSubtask = { parentId, title ->
                                                ProjectActions.addSubtask(db, t._id, title, System.currentTimeMillis(), parentId = parentId)
                                                bump()
                                            },
                                        )
                                    }
                                }
                            }
                            DesktopVerticalScrollbar(detailListState)
                        }
                    } else if (viewMode == ProjectViewMode.KANBAN) {
                        ProjectKanbanBoard(
                            dark = dark,
                            projectId = proj._id,
                            projectSummary = selectedSummary,
                            onEditTask = { id -> onEditTask(id, null, null, false) },
                            onToggleDone = { task -> toggleDone(task) },
                            onSetFollowUpDate = { task, followUp ->
                                ProjectActions.setTaskFollowUpDate(db, task._id, followUp, System.currentTimeMillis())
                                bump()
                            },
                            onRescheduleDate = { task, date ->
                                val now = System.currentTimeMillis()
                                if (task.due == null) {
                                    val due = if (date == local(now).date) TaskTime.defaultTodayDueMillis(now, desktopZone)
                                    else TaskTime.defaultDateDueMillis(date, desktopZone)
                                    ProjectActions.scheduleMainTask(db, task._id, due, null, now)
                                } else {
                                    TaskReschedule.rescheduleTaskToDate(db, task._id, date, desktopZone, now)
                                }
                                bump()
                            },
                            onMoveTask = { taskId, targetStatus, orderedColumnIds ->
                                val target = allTasks.firstOrNull { it._id == taskId }
                                val now = System.currentTimeMillis()
                                val ok = ProjectActions.moveTaskInKanban(
                                    db = db,
                                    projectId = proj._id,
                                    taskId = taskId,
                                    targetExecStatus = targetStatus,
                                    orderedTargetColumnTaskIds = orderedColumnIds,
                                    nowMillis = now,
                                )
                                if (ok) {
                                    if (targetStatus == ProjectMath.TaskExecStatus.DONE && target != null && target.done == 0L) {
                                        DesktopPetController.onYiqiGoalCompleted(target.title)
                                    }
                                    bump()
                                }
                                ok
                            },
                            onMoveInColumn = { task, up ->
                                val status = ProjectMath.TaskExecStatus.normalize(task.exec_status, task.done)
                                val columnIds = selectedSummary.tasksInExecStatus(status).map { it.task._id }.toMutableList()
                                val idx = columnIds.indexOf(task._id)
                                val swapIdx = if (up) idx - 1 else idx + 1
                                if (idx >= 0 && swapIdx in columnIds.indices) {
                                    val tmp = columnIds[idx]
                                    columnIds[idx] = columnIds[swapIdx]
                                    columnIds[swapIdx] = tmp
                                    ProjectActions.moveTaskInKanban(
                                        db = db,
                                        projectId = proj._id,
                                        taskId = task._id,
                                        targetExecStatus = status,
                                        orderedTargetColumnTaskIds = columnIds,
                                        nowMillis = System.currentTimeMillis(),
                                    )
                                    bump()
                                }
                            },
                            onCreateTask = { status, title ->
                                val now = System.currentTimeMillis()
                                val id = ProjectActions.addMainTask(
                                    db = db,
                                    projectId = proj._id,
                                    title = title,
                                    priority = 0L,
                                    due = null,
                                    nowMillis = now,
                                )
                                if (id != null && status != ProjectMath.TaskExecStatus.TODO) {
                                    ProjectActions.setTaskExecStatus(db, id, status, now)
                                }
                                bump()
                            },
                            onDeleteTask = { deletingTask = it },
                            onModalStateChange = { boardModal = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (viewMode == ProjectViewMode.CALENDAR) {
                        ProjectCalendarView(
                            dark = dark,
                            projectId = proj._id,
                            projectSummary = selectedSummary,
                            onEditTask = { id -> onEditTask(id, null, null, false) },
                            onToggleDone = { task -> toggleDone(task) },
                            onCreateOnDate = { date ->
                                val now = System.currentTimeMillis()
                                val due = if (date == local(now).date) TaskTime.defaultTodayDueMillis(now, desktopZone)
                                else TaskTime.defaultDateDueMillis(date, desktopZone)
                                onCreateProjectTask(proj._id, due, null, false)
                            },
                            onScheduleUnscheduledToDate = { task, date ->
                                val now = System.currentTimeMillis()
                                val due = TaskTime.defaultDateDueMillis(date, desktopZone)
                                ProjectActions.scheduleMainTask(db, task._id, due, null, now)
                                bump()
                            },
                            onUnscheduleTask = { task ->
                                ProjectActions.unscheduleMainTask(db, task._id, System.currentTimeMillis())
                                bump()
                            },
                            onDeleteTask = { deletingTask = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (viewMode == ProjectViewMode.PRIORITY) {
                        ProjectPriorityBoard(
                            dark = dark,
                            projectId = proj._id,
                            projectSummary = selectedSummary,
                            onEditTask = { id -> onEditTask(id, null, null, false) },
                            onToggleDone = { task -> toggleDone(task) },
                            onChangePriority = { task, target -> updatePriority(task, target) },
                            onQuickAdd = { prio, title ->
                                ProjectActions.addMainTask(
                                    db = db,
                                    projectId = proj._id,
                                    title = title,
                                    priority = prio,
                                    due = null,
                                    nowMillis = System.currentTimeMillis(),
                                )
                                bump()
                            },
                            onDeleteTask = { deletingTask = it },
                            onFocusInGraph = { id ->
                                setProjectView(proj._id, ProjectViewMode.GRAPH)
                                onFocusTaskChange(id)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        val effectiveCollapsed = graphCollapsedIds ?: emptySet()
                        ProjectHierarchyGraphCanvas(
                            dark = dark,
                            projects = listOf(selectedSummary),
                            collapsedNodeIds = effectiveCollapsed,
                            focusedProjectId = proj._id,
                            onSelectProject = { if (it == null) onSelectProject(null) },
                            onToggleNodeCollapse = { nodeId ->
                                graphCollapsedIds = if (nodeId in effectiveCollapsed) effectiveCollapsed - nodeId else effectiveCollapsed + nodeId
                            },
                            onExpandAll = { graphCollapsedIds = emptySet() },
                            onCollapseAll = {
                                graphCollapsedIds = selectedSummary.allTasks.flatMap { ms ->
                                    listOf("task-${ms.task._id}")
                                }.toSet()
                            },
                            onToggleTaskDone = { toggleDone(it) },
                            onEditTask = { id -> onEditTask(id, null, null, false) },
                            onChangeTaskPriority = { task, p -> updatePriority(task, p) },
                            onDeleteTask = { deletingTask = it },
                            onToggleSubDone = { sub -> ProjectActions.toggleSubtaskCascade(db, sub._id, sub.done == 0L, System.currentTimeMillis()); bump() },
                            onChangeSubPriority = { sub, p -> ProjectActions.setSubtaskPriority(db, sub._id, p, System.currentTimeMillis()); bump() },
                            onAddSubtask = { taskId, parentSubId, title ->
                                ProjectActions.addSubtask(db, taskId, title, System.currentTimeMillis(), parentId = parentSubId); bump()
                            },
                            onDeleteSubtask = ::requestDeleteSub,
                            onPromoteSubtask = { sub, task -> promotingSub = sub to task },
                            onAddMainTask = { onCreateProjectTask(proj._id, null, null, false) },
                            selectedTaskId = focusedTaskId,
                            focusedTaskId = focusedTaskId,
                            onFocusTask = { onFocusTaskChange(it) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }

    if (showNewProject) {
        ProjectEditorDialog(projectId = null, dark = dark, onSaved = { id -> onSelectProject(id) }, onClose = { showNewProject = false })
    }
    editingProjectId?.let { id ->
        ProjectEditorDialog(projectId = id, dark = dark, onSaved = { }, onClose = { editingProjectId = null })
    }
    deletingProject?.let { p ->
        DeleteProjectDialog(project = p, onClose = { deletingProject = null }, onDeleted = { id ->
            if (selectedProjectId == id) onSelectProject(null)
        })
    }
    archivingProject?.let { (p, impact) ->
        ArchiveProjectDialog(project = p, impact = impact, onClose = { archivingProject = null })
    }
    moveTaskIds?.let { ids ->
        MoveTasksToProjectDialog(
            taskIds = ids,
            dark = dark,
            onClose = { moveTaskIds = null },
            onApplied = { snapshot ->
                val targetName = snapshot.targetProjectId?.let { pid ->
                    db.yiqi.projectsQueries.selectProjectById(pid).executeAsOneOrNull()?.title
                }
                applyMove(ids, targetName, snapshot)
            },
        )
    }
    promotingSub?.let { (sub, parentTask) ->
        PromoteSubtaskDialog(
            sub = sub,
            parentTask = parentTask,
            onClose = { promotingSub = null },
            onPromoted = { snapshot -> onSubtaskPromoted(snapshot, sub.title) },
        )
    }
    legacyConvertIds?.let { ids ->
        LegacyConvertToProjectDialog(
            candidateTaskIds = ids,
            preselectedIds = ids.toSet(),
            onClose = { legacyConvertIds = null },
        )
    }
    deletingTask?.let { task ->
        AlertDialog(
            onDismissRequest = { deletingTask = null },
            title = { Text("删除待办") },
            text = { Text("将「${task.title}」移入回收站？其子任务保留，可在回收站恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    ProjectActions.softDeleteMainTask(db, task._id, System.currentTimeMillis())
                    if (focusedTaskId == task._id) onFocusTaskChange(null)
                    bump()
                    deletingTask = null
                }) { Text("删除", color = Pal.dangerColor(dark)) }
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
                    bump()
                    deletingSub = null
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { deletingSub = null }) { Text("取消") } },
        )
    }
    if (showTemplatePicker) {
        ProjectTemplatePickerDialog(
            dark = dark,
            onCreated = { newId ->
                bump()
                onSelectProject(newId)
            },
            onClose = { showTemplatePicker = false },
        )
    }
    saveTemplateProject?.let { p ->
        SaveProjectTemplateDialog(
            projectId = p._id,
            defaultTitle = p.title,
            defaultDescription = p.description,
            dark = dark,
            onSaved = { name ->
                undoBanner = DesktopUndoBanner(message = "已保存项目模板「$name」")
                bump()
            },
            onClose = { saveTemplateProject = null },
        )
    }
    linkNoteDialogProjectId?.let { pid ->
        LinkNoteToProjectDialog(
            projectId = pid,
            dark = dark,
            onLinked = { note ->
                undoBanner = DesktopUndoBanner(message = "已关联记事「${note.title.ifBlank { "无标题记事" }}」")
                bump()
            },
            onClose = { linkNoteDialogProjectId = null },
        )
    }
}

@Composable
private fun ProjectListCard(
    dark: Boolean,
    item: DesktopProjectSummary,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onMove: (Boolean) -> Unit,
    onComplete: () -> Unit,
    onArchive: () -> Unit,
    onReopen: () -> Unit,
    onDelete: () -> Unit,
    onSaveTemplate: () -> Unit = {},
) {
    val p = item.summary.project
    val tint = projectTint(p, dark)
    val interaction = remember(p._id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember(p._id) { mutableStateOf(false) }
    var menuOffset by remember(p._id) { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current
    Box(Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth().hoverable(interaction)
                .pointerInput(p._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - 120.dp) }
                                menuOpen = true
                            }
                        }
                    }
                }
                .clickable { onOpen() },
            shape = RoundedCornerShape(Pal.radiusCardSmall),
            color = if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else Pal.cardColor(dark),
            border = if (hovered) BorderStroke(1.2.dp, tint.copy(alpha = 0.55f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = if (dark) 0.24f else 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(listIcon(p.icon), null, Modifier.size(18.dp), tint = tint)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
                        Text(p.title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = Pal.projectTextTint(Color(p.color.toInt()), dark), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (p.pin != 0L) Icon(IcPushPin, "置顶", Modifier.size(13.dp), tint = tint)
                        if (p.status != ProjectMath.ProjectStatus.ACTIVE) {
                            Box(Modifier.clip(RoundedCornerShape(Pal.radiusCapsule)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 6.dp, vertical = 1.dp)) {
                                Text(
                                    if (p.status == ProjectMath.ProjectStatus.ARCHIVED) "已归档" else "已完成",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (p.description.isNotBlank()) {
                        Text(p.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
                    }
                    Spacer(Modifier.height(5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(130.dp).height(6.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            if (item.summary.totalTasks > 0) {
                                Box(Modifier.fillMaxWidth(item.summary.progress.coerceIn(0f, 1f)).height(6.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(tint))
                            }
                        }
                        if (item.summary.totalTasks == 0) {
                            Text("暂无任务", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        } else {
                            Text(projectProgressText(item.summary.totalTasks, item.summary.progress), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Pal.projectTextTint(Color(p.color.toInt()), dark), maxLines = 1)
                            Text(
                                "主任务 ${item.summary.doneTasks}/${item.summary.totalTasks} · 待规划 ${item.summary.unscheduledCount}",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            if (item.summary.totalSubs == 0) "子任务 暂无"
                            else "子任务 ${item.summary.doneSubs}/${item.summary.totalSubs} (${(item.summary.subtaskProgress.coerceIn(0f, 1f) * 100).toInt()}%)",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (p.target_date != null) {
                        Text("目标 ${projectTargetText(p.target_date)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    if (item.summary.overdueCount > 0) {
                        Text("逾期 ${item.summary.overdueCount}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Pal.dangerColor(dark), maxLines = 1)
                    }
                }
                IconButton(onClick = { menuOffset = DpOffset((-210).dp, 0.dp); menuOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.MoreVert, "项目操作", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
        }
        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem("打开项目详情", Icons.Filled.Edit) { menuOpen = false; onOpen() }
            DesktopMenuItem("编辑项目", Icons.Filled.Edit) { menuOpen = false; onEdit() }
            DesktopMenuItem("保存为模板", Icons.Filled.Share) { menuOpen = false; onSaveTemplate() }
            DesktopMenuItem(if (p.pin == 0L) "置顶项目" else "取消置顶", IcPushPin) { menuOpen = false; onTogglePin() }
            DesktopMenuItem("上移", Icons.Filled.KeyboardArrowUp) { menuOpen = false; onMove(true) }
            DesktopMenuItem("下移", Icons.Filled.KeyboardArrowDown) { menuOpen = false; onMove(false) }
            DesktopMenuDivider()
            if (p.status == ProjectMath.ProjectStatus.ACTIVE) {
                DesktopMenuItem("完成项目", Icons.Filled.Check) { menuOpen = false; onComplete() }
                DesktopMenuItem("归档项目", IcDone) { menuOpen = false; onArchive() }
            } else {
                DesktopMenuItem("恢复进行中", Icons.Filled.Check) { menuOpen = false; onReopen() }
            }
            DesktopMenuDivider()
            DesktopMenuItem("删除项目", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectMainTaskCard(
    dark: Boolean,
    item: ProjectTaskItem,
    projectId: Long,
    expanded: Boolean,
    focused: Boolean,
    collapsedSubIds: Set<Long>,
    onToggleExpand: () -> Unit,
    onToggleSubCollapse: (Long) -> Unit,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onChangePriority: (Long) -> Unit,
    onSchedule: (LocalDate) -> Unit,
    onUnschedule: (() -> Unit)?,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMoveToProject: () -> Unit,
    onDelete: () -> Unit,
    onRequestDeleteSub: (Subs) -> Unit,
    onPromoteSub: (Subs) -> Unit,
    onAddSubtask: (Long?, String) -> Unit,
) {
    val db = DesktopApp.db
    val t = item.task
    val done = t.done != 0L
    val accent = Pal.priorityRing(t.priority, dark)
    val interaction = remember(t._id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember(t._id) { mutableStateOf(false) }
    var menuOffset by remember(t._id) { mutableStateOf(DpOffset.Zero) }
    var scheduleMenu by remember(t._id) { mutableStateOf(false) }
    var pickDate by remember(t._id) { mutableStateOf(false) }
    var subInput by remember(t._id) { mutableStateOf(TextFieldValue("")) }
    var addingChildForSubId by remember(t._id) { mutableStateOf<Long?>(null) }
    var childInput by remember(t._id) { mutableStateOf(TextFieldValue("")) }
    var editingSubId by remember(t._id) { mutableStateOf<Long?>(null) }
    var editingSubText by remember(t._id) { mutableStateOf(TextFieldValue("")) }
    val subInputThrottle = remember(t._id) { SubmitThrottle() }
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
        border = if (focused || hovered) BorderStroke(1.2.dp, accent.copy(alpha = if (focused) 0.75f else 0.4f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        modifier = Modifier.fillMaxWidth().hoverable(interaction),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .pointerInput(t._id) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                    val pos = ev.changes.firstOrNull()?.position
                                    if (pos != null) menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - 160.dp) }
                                    menuOpen = true
                                }
                            }
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Box(
                    Modifier.size(19.dp).background(if (done) Pal.successColor(dark) else Color.Transparent, CircleShape)
                        .border(if (t.priority == 3L) 2.5.dp else 2.dp, if (done) Pal.successColor(dark) else accent, CircleShape)
                        .clickable { onToggleDone() },
                    contentAlignment = Alignment.Center,
                ) { if (done) Icon(Icons.Filled.Check, null, Modifier.size(13.dp), tint = Pal.onAccent(Pal.successColor(dark))) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable(onClick = onEdit)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            t.title, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            textDecoration = if (done) TextDecoration.LineThrough else null,
                            color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!done) {
                            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(accent.copy(alpha = if (dark) 0.2f else 0.12f)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                                Text(Pal.priorityLabel(t.priority), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = accent)
                            }
                        }
                        if (item.allSubsDone && !done && item.totalSubs > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clip(RoundedCornerShape(Pal.radiusCapsule)).background(Candy.soft(DomainKind.TASK, dark)).clickable { onToggleDone() }.padding(horizontal = 7.dp, vertical = 2.dp),
                            ) { Text("子任务已全完成 · 点击完成", fontSize = 12.sp, color = Candy.ink(DomainKind.TASK, dark)) }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(110.dp).height(5.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(Pal.radiusCapsule)).background(accent))
                        }
                        Text("子任务 ${item.doneSubs}/${item.totalSubs}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        if (t.due == null) Text("待规划（不计入今天、逾期与提醒）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box {
                    Box(
                        Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                            .background(
                                when {
                                    t.due == null -> MaterialTheme.colorScheme.surfaceContainerLow
                                    item.timeStatus == TaskTime.TaskTimeStatus.OVERDUE_PAST_DAY -> Pal.dangerColor(dark).copy(alpha = if (dark) 0.22f else 0.12f)
                                    item.timeStatus == TaskTime.TaskTimeStatus.TODAY_PAST -> Pal.priorityColor(2L, dark).copy(alpha = if (dark) 0.22f else 0.12f)
                                    item.timeStatus == TaskTime.TaskTimeStatus.IN_PROGRESS -> Candy.soft(DomainKind.TASK, dark)
                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                },
                            )
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(Pal.radiusCapsule))
                            .clickable { scheduleMenu = true }
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(
                            if (t.due == null) "+ 排期" else timeBadge.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = when {
                                t.due == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                timeBadge.tone == TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                timeBadge.tone == TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                timeBadge.tone == TaskTimeBadgeTone.ACCENT -> Candy.ink(DomainKind.TASK, dark)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1, softWrap = false,
                        )
                    }
                    DropdownMenu(expanded = scheduleMenu, onDismissRequest = { scheduleMenu = false }) {
                        val today = local(System.currentTimeMillis()).date
                        DropdownMenuItem(text = { Text("今天") }, onClick = { scheduleMenu = false; onSchedule(today) })
                        DropdownMenuItem(text = { Text("明天") }, onClick = { scheduleMenu = false; onSchedule(today.plus(DatePeriod(days = 1))) })
                        DropdownMenuItem(text = { Text("选择日期…") }, onClick = { scheduleMenu = false; pickDate = true })
                        if (t.due != null && onUnschedule != null) {
                            DropdownMenuItem(text = { Text("取消排期（放回待规划）") }, onClick = { scheduleMenu = false; onUnschedule() })
                        }
                    }
                }
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(26.dp)) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                        if (expanded) "收起子任务" else "展开子任务",
                        Modifier.size(16.dp), tint = if (expanded) accent else MaterialTheme.colorScheme.outline,
                    )
                }
                if (hovered || menuOpen) {
                    DesktopTooltip("更多操作") {
                        IconButton(onClick = { menuOffset = DpOffset(120.dp, 0.dp); menuOpen = true }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.MoreVert, "更多操作", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 9.dp)) {
                    Box(Modifier.width(3.dp).heightIn(min = 34.dp).clip(RoundedCornerShape(2.dp)).background(accent.copy(alpha = 0.55f)))
                    Spacer(Modifier.width(9.dp))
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
                                onToggle = { ProjectActions.toggleSubtaskCascade(db, sub._id, sub.done == 0L, System.currentTimeMillis()); DesktopApp.bump() },
                                onChangePriority = { p -> ProjectActions.setSubtaskPriority(db, sub._id, p, System.currentTimeMillis()); DesktopApp.bump() },
                                onStartAddChild = {
                                    if (sub._id in collapsedSubIds) onToggleSubCollapse(sub._id)
                                    addingChildForSubId = sub._id
                                    childInput = TextFieldValue("")
                                },
                                onMove = { up -> ProjectActions.moveSubtaskSibling(db, t._id, sub._id, up, System.currentTimeMillis()); DesktopApp.bump() },
                                onDelete = { onRequestDeleteSub(sub) },
                                onPromote = { onPromoteSub(sub) },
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
                                        if (clean.isNotEmpty()) onAddSubtask(sub._id, clean)
                                        addingChildForSubId = null
                                        childInput = TextFieldValue("")
                                    },
                                    onCancel = { addingChildForSubId = null; childInput = TextFieldValue("") },
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 3.dp)) {
                            Icon(Icons.Filled.Add, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(7.dp))
                            BasicTextField(
                                value = subInput,
                                onValueChange = { subInput = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(accent),
                                modifier = Modifier.weight(1f).height(26.dp).onPreviewKeyEvent { ev ->
                                    if (ev.shouldCommitOnEnter(subInput.composition)) {
                                        val clean = subInput.text.trim()
                                        if (clean.isNotEmpty() && subInputThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                            onAddSubtask(null, clean)
                                            subInput = TextFieldValue("")
                                        }
                                        true
                                    } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) false else false
                                },
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (subInput.text.isEmpty()) Text("添加一级子任务，回车连续添加", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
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
            val today = local(System.currentTimeMillis()).date
            DesktopMenuItem("改期到今天", Icons.Filled.Edit) { menuOpen = false; onSchedule(today) }
            DesktopMenuItem("改期到明天") { menuOpen = false; onSchedule(today.plus(DatePeriod(days = 1))) }
            if (t.due != null && onUnschedule != null) {
                DesktopMenuItem("取消排期（放回待规划）") { menuOpen = false; onUnschedule() }
            }
            DesktopMenuItem("移至项目…") { menuOpen = false; onMoveToProject() }
            DesktopMenuItem("上移", Icons.Filled.KeyboardArrowUp) { menuOpen = false; onMoveUp() }
            DesktopMenuItem("下移", Icons.Filled.KeyboardArrowDown) { menuOpen = false; onMoveDown() }
            DesktopMenuDivider()
            DesktopMenuItem("高优先级", color = Pal.priorityColor(3L, dark)) { menuOpen = false; onChangePriority(3L) }
            DesktopMenuItem("中优先级", color = Pal.priorityColor(2L, dark)) { menuOpen = false; onChangePriority(2L) }
            DesktopMenuItem("低优先级", color = Pal.priorityColor(0L, dark)) { menuOpen = false; onChangePriority(0L) }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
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


@Composable
private fun ProjectQuickPill(label: String, selected: Boolean, dark: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Pal.radiusCapsule))
            .background(
                if (selected) Candy.soft(DomainKind.TASK, dark)
                else if (hovered) MaterialTheme.colorScheme.surfaceContainerHigh
                else Color.Transparent,
            )
            .border(
                1.dp,
                if (selected) Candy.main(DomainKind.TASK).copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f),
                RoundedCornerShape(Pal.radiusCapsule),
            )
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Candy.ink(DomainKind.TASK, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}// ---------------------------------------------------------------------------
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
        TaskGrouper.PlanQuadrant.HIGH -> "高优先级待办"
        TaskGrouper.PlanQuadrant.MEDIUM -> "中优先级待办"
        TaskGrouper.PlanQuadrant.LOW -> "低优先级待办"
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
                    Text(bucket.items.size.toString(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = accent)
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
                            .background(if (done) Pal.successColor(dark) else Color.Transparent, CircleShape)
                            .border(2.dp, if (done) Pal.successColor(dark) else accent, CircleShape)
                            .clickable { onToggleDone() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(11.dp), tint = Pal.onAccent(Pal.successColor(dark)))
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
                    Text("子任务 ${item.doneSubs}/${item.totalSubs}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    if (quadrantTimeBadge.text.isNotEmpty()) {
                        Text(
                            quadrantTimeBadge.text,
                            fontSize = 12.sp,
                            color = when (quadrantTimeBadge.tone) {
                                TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                TaskTimeBadgeTone.ACCENT -> Pal.successColor(dark)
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
                                if (subDone) Icon(Icons.Filled.Check, null, Modifier.size(9.dp), tint = Pal.onAccent(subAccent))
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
                                Text(Pal.priorityLabel(sub.priority), fontSize = 12.sp, color = subAccent)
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
                                if (subInput.text.isEmpty()) Text("+ 回车新增一级子任务", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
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
                DesktopMenuItem("移至${Pal.priorityFullLabel(target)}", color = Pal.priorityColor(target, dark)) {
                    menuOpen = false
                    onMovePriority(target)
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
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
                    Text(bucket.items.size.toString(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = accent)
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
                    fontSize = 12.sp,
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
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(10.dp), tint = Pal.onAccent(accent))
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
                        fontSize = 12.sp,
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
                DesktopMenuItem("移至${Pal.priorityFullLabel(target)}", color = Pal.priorityColor(target, dark)) {
                    menuOpen = false
                    onMovePriority(target)
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("删除子任务", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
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
    onPromote: () -> Unit = {},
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
            if (done) Icon(Icons.Filled.Check, null, Modifier.size(10.dp), tint = Pal.onAccent(accent))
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
                Text(Pal.priorityLabel(sub.priority), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = accent)
            }
            DropdownMenu(expanded = prioMenu, onDismissRequest = { prioMenu = false }) {
                listOf(3L to "高优先级", 2L to "中优先级", 0L to "低优先级").forEach { (v, label) ->
                    DropdownMenuItem(
                        text = { Text(label, color = Pal.priorityColor(v, dark)) },
                        onClick = { prioMenu = false; onChangePriority(v) },
                    )
                }
            }
        }

        DesktopTooltip("提升为独立待办") {
            IconButton(onClick = onPromote, modifier = Modifier.size(22.dp)) {
                Icon(Icons.Filled.Share, "提升为独立待办", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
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
                    Icon(Icons.Filled.Delete, "删除子任务", Modifier.size(14.dp), tint = Pal.dangerColor(dark))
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
                    if (text.text.isEmpty()) Text("输入下级子任务名称，回车确认（Esc 取消）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    inner()
                }
            },
        )
    }
}

@Composable
private fun FilterPill(
    label: String,
    selected: Boolean,
    dark: Boolean,
    kind: DomainKind = DomainKind.TASK,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Pal.radiusCapsule))
            .background(
                if (selected) Candy.soft(kind, dark)
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .border(
                1.dp,
                if (selected) Candy.iconTint(kind, dark) else MaterialTheme.colorScheme.outline,
                RoundedCornerShape(Pal.radiusCapsule),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Candy.ink(kind, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}
