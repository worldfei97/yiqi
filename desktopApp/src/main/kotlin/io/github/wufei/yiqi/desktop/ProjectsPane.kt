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
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.QuickAdd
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

/**
 * 项目视图（待办域内的一级结构化视图，不新增顶层域）：
 * - [listKey] = "projects"：项目总览（进行中 / 已完成 / 已归档 双列自适应卡片）；
 * - [listKey] = "project:<id>"：单项目三层树形大纲（项目卡 → 过滤条 → 快添条 → 主任务折叠子任务树）。
 * 待排期主任务（due = NULL）只出现在这里；已排期主任务同时出现在「今天 / 最近 7 天 / 计划 / 日历」并触发强提醒。
 */
@Composable
fun ProjectsPane(
    dark: Boolean,
    listKey: String,
    version: Long,
    onOpenOverview: () -> Unit,
    onOpenProject: (Long) -> Unit,
    onEditTask: (Long, Long?, Long?) -> Unit,
    onModalStateChange: (Boolean) -> Unit = {},
) {
    val projectId = listKey.removePrefix("project:").toLongOrNull()
    if (listKey.startsWith("project:") && projectId != null) {
        ProjectDetailPane(dark, projectId, version, onOpenOverview, onEditTask, onModalStateChange)
    } else {
        ProjectsOverviewPane(dark, version, onOpenProject, onModalStateChange)
    }
}

// ---------------------------------------------------------------------------
// 项目总览
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectsOverviewPane(
    dark: Boolean,
    version: Long,
    onOpenProject: (Long) -> Unit,
    onModalStateChange: (Boolean) -> Unit,
) {
    val db = DesktopApp.db
    val projects = remember(version) {
        db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
    }
    val tasksByProject = remember(version) {
        db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .filter { it.deleted == 0L && it.project_id != null }
            .groupBy { it.project_id!! }
    }
    val subsByTask = remember(version) {
        db.yiqi.subsQueries.selectAllSubs().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy { it.task }
    }

    var statusFilter by remember { mutableIntStateOf(0) } // 0 进行中 1 已完成 2 已归档
    var editingProject by remember { mutableStateOf<Projects?>(null) }
    var creatingProject by remember { mutableStateOf(false) }
    var deletingProject by remember { mutableStateOf<Projects?>(null) }
    val listState = rememberLazyListState()

    val localModalOpen = editingProject != null || creatingProject || deletingProject != null
    LaunchedEffect(localModalOpen) { onModalStateChange(localModalOpen) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    val byStatus = listOf(
        ProjectMath.ProjectStatus.ACTIVE,
        ProjectMath.ProjectStatus.COMPLETED,
        ProjectMath.ProjectStatus.ARCHIVED,
    )
    val visibleSummaries = remember(projects, tasksByProject, subsByTask, statusFilter, version) {
        ProjectMath.sortProjects(projects.filter { it.status == byStatus[statusFilter] }).map { p ->
            ProjectMath.summarizeProject(
                p,
                tasksByProject[p._id].orEmpty(),
                subsByTask,
                desktopZone,
                System.currentTimeMillis(),
            )
        }
    }
    val statusCounts = remember(projects) {
        listOf(
            projects.count { it.status == ProjectMath.ProjectStatus.ACTIVE },
            projects.count { it.status == ProjectMath.ProjectStatus.COMPLETED },
            projects.count { it.status == ProjectMath.ProjectStatus.ARCHIVED },
        )
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 1180.dp).fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("项目", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(16.dp))
                SingleChoiceSegmentedButtonRow(Modifier.width(300.dp)) {
                    listOf("进行中", "已完成", "已归档").forEachIndexed { idx, label ->
                        SegmentedButton(
                            selected = statusFilter == idx,
                            onClick = { statusFilter = idx },
                            icon = {},
                            shape = SegmentedButtonDefaults.itemShape(idx, 3),
                        ) {
                            Text(
                                if (statusCounts[idx] > 0) "$label ${statusCounts[idx]}" else label,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { creatingProject = true },
                    shape = RoundedCornerShape(Pal.radiusCapsule),
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建项目")
                }
            }

            Spacer(Modifier.height(14.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (visibleSummaries.isEmpty()) {
                    EmptyMascotState(
                        text = when (statusFilter) {
                            0 -> "还没有进行中的项目"
                            1 -> "还没有已完成的项目"
                            else -> "还没有归档的项目"
                        },
                        kind = DomainKind.TASK,
                        hint = "项目用来承载大目标：主任务定日期，子任务做拆解",
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(visibleSummaries.size, key = { "pj-${visibleSummaries[it].project._id}" }) { i ->
                            ProjectCard(
                                dark = dark,
                                summary = visibleSummaries[i],
                                onClick = { onOpenProject(visibleSummaries[i].project._id) },
                                onEdit = { editingProject = visibleSummaries[i].project },
                                onDelete = { deletingProject = visibleSummaries[i].project },
                            )
                        }
                    }
                    DesktopVerticalScrollbar(listState)
                }
            }
        }
    }

    if (creatingProject || editingProject != null) {
        ProjectEditorDialog(
            initial = editingProject,
            onDismiss = {
                creatingProject = false
                editingProject = null
            },
            onConfirm = { title, description, color, icon, targetDate, pin ->
                val now = System.currentTimeMillis()
                val project = editingProject
                if (project == null) {
                    ProjectActions.createProject(
                        db = db,
                        title = title,
                        description = description,
                        color = color,
                        icon = icon,
                        targetDate = targetDate,
                        pin = pin,
                        nowMillis = now,
                    )
                } else {
                    ProjectActions.updateProject(db, project._id, title, description, color, icon, targetDate, now)
                    if ((pin != 0L) != (project.pin != 0L)) {
                        ProjectActions.setProjectPin(db, project._id, pin, now)
                    }
                }
                DesktopApp.bump()
                creatingProject = false
                editingProject = null
            },
        )
    }

    deletingProject?.let { project ->
        DeleteProjectDialog(
            project = project,
            onDismiss = { deletingProject = null },
            onConfirm = { deleteTasks ->
                ProjectActions.deleteProject(db, project._id, deleteTasks, System.currentTimeMillis())
                DesktopApp.bump()
                deletingProject = null
            },
        )
    }
}

@Composable
private fun ProjectCard(
    dark: Boolean,
    summary: ProjectMath.ProjectSummary,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val db = DesktopApp.db
    val project = summary.project
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current
    val color = Pal.paint(Color(project.color.toInt()), dark)

    Box(Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .hoverable(interaction)
                .pointerInput(project._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - 200.dp) }
                                }
                                menuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(Pal.radiusCard),
            color = if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            border = if (hovered) {
                BorderStroke(1.dp, color.copy(alpha = 0.55f))
            } else {
                Pal.softCardBorder(MaterialTheme.colorScheme)
            },
        ) {
            Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(color.copy(alpha = if (dark) 0.28f else 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(listIcon(project.icon), null, Modifier.size(18.dp), tint = color)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                project.title,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (project.pin != 0L) {
                                Spacer(Modifier.width(6.dp))
                                Icon(IcPushPin, "置顶", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                        if (project.description.isNotBlank()) {
                            Text(
                                project.description,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    if (hovered || menuOpen) {
                        IconButton(
                            onClick = { menuOffset = DpOffset(180.dp, 0.dp); menuOpen = true },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(Icons.Filled.MoreVert, "项目菜单", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                // 进度条（ProjectMath 加权口径）
                Box(
                    Modifier.fillMaxWidth().height(8.dp)
                        .clip(RoundedCornerShape(Pal.radiusCapsule))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Box(
                        Modifier.fillMaxWidth(summary.progress.coerceIn(0f, 1f)).fillMaxHeight()
                            .clip(RoundedCornerShape(Pal.radiusCapsule))
                            .background(color),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "主任务 ${summary.doneTasks}/${summary.totalTasks}",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "子任务 ${summary.doneSubs}/${summary.totalSubs}",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    if (summary.overdueCount > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(Pal.danger))
                            Spacer(Modifier.width(3.dp))
                            Text("逾期 ${summary.overdueCount}", fontSize = 11.5.sp, color = Pal.danger)
                        }
                    }
                    if (summary.unscheduledCount > 0) {
                        Text("待排期 ${summary.unscheduledCount}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Spacer(Modifier.weight(1f))
                    project.target_date?.let { ymd ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.DateRange, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(3.dp))
                            Text("目标 ${ymdLabel(ymd)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem("编辑项目", Icons.Filled.Edit) { menuOpen = false; onEdit() }
            DesktopMenuItem(
                if (project.pin == 0L) "置顶" else "取消置顶",
                IcPushPin,
            ) {
                menuOpen = false
                ProjectActions.setProjectPin(db, project._id, if (project.pin == 0L) 1L else 0L, System.currentTimeMillis())
                DesktopApp.bump()
            }
            when (project.status) {
                ProjectMath.ProjectStatus.ACTIVE -> {
                    DesktopMenuItem("标记完成", Icons.Filled.Check) {
                        menuOpen = false
                        ProjectActions.setProjectStatus(db, project._id, ProjectMath.ProjectStatus.COMPLETED, System.currentTimeMillis())
                        DesktopApp.bump()
                    }
                    DesktopMenuItem("归档", Icons.Filled.DateRange) {
                        menuOpen = false
                        ProjectActions.setProjectStatus(db, project._id, ProjectMath.ProjectStatus.ARCHIVED, System.currentTimeMillis())
                        DesktopApp.bump()
                    }
                }
                ProjectMath.ProjectStatus.COMPLETED -> DesktopMenuItem("重新打开", Icons.Filled.Refresh) {
                    menuOpen = false
                    ProjectActions.setProjectStatus(db, project._id, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis())
                    DesktopApp.bump()
                }
                else -> DesktopMenuItem("恢复进行中", Icons.Filled.Refresh) {
                    menuOpen = false
                    ProjectActions.setProjectStatus(db, project._id, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis())
                    DesktopApp.bump()
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("删除项目", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
        }
    }
}

// ---------------------------------------------------------------------------
// 单项目树形大纲
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectDetailPane(
    dark: Boolean,
    projectId: Long,
    version: Long,
    onOpenOverview: () -> Unit,
    onEditTask: (Long, Long?, Long?) -> Unit,
    onModalStateChange: (Boolean) -> Unit,
) {
    val db = DesktopApp.db
    val project = remember(version, projectId) {
        db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
    }
    val tasks = remember(version, projectId) {
        db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
    }
    val subsByTask = remember(version, projectId) {
        db.yiqi.subsQueries.selectAllSubs().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy { it.task }
    }
    val summary = remember(project, tasks, subsByTask, version) {
        project?.let {
            ProjectMath.summarizeProject(it, tasks, subsByTask, desktopZone, System.currentTimeMillis())
        }
    }

    var taskFilter by remember { mutableStateOf(ProjectMath.TaskFilter.ACTIVE) }
    var expandedIds by remember { mutableStateOf(setOf<Long>()) }
    var quickText by remember { mutableStateOf("") }
    var editingProject by remember { mutableStateOf(false) }
    var deletingProject by remember { mutableStateOf(false) }
    var deletingTask by remember { mutableStateOf<Tasks?>(null) }
    val listState = rememberLazyListState()

    val localModalOpen = editingProject || deletingProject || deletingTask != null
    LaunchedEffect(localModalOpen) { onModalStateChange(localModalOpen) }
    LaunchedEffect(projectId) { expandedIds = emptySet() }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    if (project == null || summary == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.padding(24.dp)) {
                TextButton(onClick = onOpenOverview) { Text("← 返回项目总览") }
                Spacer(Modifier.height(12.dp))
                EmptyMascotState("项目不存在或已被删除", kind = DomainKind.TASK)
            }
        }
        return
    }

    val color = Pal.paint(Color(project.color.toInt()), dark)
    val visibleTasks = summary.tasks.filter { s ->
        when (taskFilter) {
            ProjectMath.TaskFilter.ALL -> true
            ProjectMath.TaskFilter.ACTIVE -> s.task.done == 0L
            ProjectMath.TaskFilter.UNSCHEDULED -> s.task.done == 0L && !s.scheduled
            ProjectMath.TaskFilter.SCHEDULED -> s.scheduled
            ProjectMath.TaskFilter.DONE -> s.task.done != 0L
        }
    }

    fun submitQuickTask() {
        val raw = quickText.trim()
        if (raw.isEmpty()) return
        val now = System.currentTimeMillis()
        val parsed = QuickAdd.parse(raw, now, desktopZone)
        val title = parsed.title.trim().ifBlank { raw }
        val due = parsed.due.takeIf { it > 0L }
        val end = if (due != null) parsed.end.takeIf { it > due } else null
        ProjectActions.addMainTask(
            db = db,
            projectId = projectId,
            title = title,
            note = "",
            priority = parsed.priority.toLong(),
            due = due,
            end = end,
            nowMillis = now,
        )
        quickText = ""
        DesktopApp.bump()
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 1080.dp).fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp)) {
            // 顶部项目卡：返回总览 + 标题区 + 编辑 / 状态 / 删除
            Surface(
                shape = RoundedCornerShape(Pal.radiusCard),
                color = MaterialTheme.colorScheme.surface,
                border = Pal.softCardBorder(MaterialTheme.colorScheme),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    TextButton(onClick = onOpenOverview) {
                        Icon(Icons.Filled.KeyboardArrowLeft, null, Modifier.size(16.dp))
                        Text("总览")
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = if (dark) 0.28f else 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(listIcon(project.icon), null, Modifier.size(20.dp), tint = color)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(project.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (project.pin != 0L) {
                                Spacer(Modifier.width(6.dp))
                                Icon(IcPushPin, "置顶", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                            Spacer(Modifier.width(8.dp))
                            when (project.status) {
                                ProjectMath.ProjectStatus.COMPLETED -> Text("已完成", fontSize = 11.sp, color = Candy.main(DomainKind.HABIT))
                                ProjectMath.ProjectStatus.ARCHIVED -> Text("已归档", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                else -> {}
                            }
                        }
                        val statusLine = buildList {
                            if (project.description.isNotBlank()) add(project.description)
                            project.target_date?.let { add("目标 ${ymdLabel(it)}") }
                        }.joinToString(" · ")
                        if (statusLine.isNotBlank()) {
                            Text(statusLine, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    DesktopTooltip("编辑项目") {
                        IconButton(onClick = { editingProject = true }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Filled.Edit, "编辑项目", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                    var statusMenu by remember { mutableStateOf(false) }
                    Box {
                        DesktopTooltip("项目状态") {
                            IconButton(onClick = { statusMenu = true }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Filled.MoreVert, "项目状态", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                        DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(if (project.status == ProjectMath.ProjectStatus.ACTIVE) "标记完成" else "恢复进行中") },
                                onClick = {
                                    statusMenu = false
                                    val next = if (project.status == ProjectMath.ProjectStatus.ACTIVE) ProjectMath.ProjectStatus.COMPLETED else ProjectMath.ProjectStatus.ACTIVE
                                    ProjectActions.setProjectStatus(db, projectId, next, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (project.status == ProjectMath.ProjectStatus.ARCHIVED) "取消归档" else "归档") },
                                onClick = {
                                    statusMenu = false
                                    if (project.status == ProjectMath.ProjectStatus.ARCHIVED) {
                                        ProjectActions.setProjectStatus(db, projectId, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis())
                                    } else {
                                        ProjectActions.setProjectStatus(db, projectId, ProjectMath.ProjectStatus.ARCHIVED, System.currentTimeMillis())
                                    }
                                    DesktopApp.bump()
                                },
                            )
                        }
                    }
                    DesktopTooltip("删除项目") {
                        IconButton(onClick = { deletingProject = true }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Filled.Delete, "删除项目", Modifier.size(16.dp), tint = Pal.danger)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            // 实时进度概览
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(color.copy(alpha = if (dark) 0.14f else 0.08f))
                    .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Box(
                    Modifier.weight(1f).height(10.dp)
                        .clip(RoundedCornerShape(Pal.radiusCapsule))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Box(
                        Modifier.fillMaxWidth(summary.progress.coerceIn(0f, 1f)).fillMaxHeight()
                            .clip(RoundedCornerShape(Pal.radiusCapsule))
                            .background(color),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    "主任务 ${summary.doneTasks}/${summary.totalTasks} · 子任务 ${summary.doneSubs}/${summary.totalSubs}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (summary.overdueCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text("逾期 ${summary.overdueCount}", fontSize = 12.sp, color = Pal.danger, fontWeight = FontWeight.Medium)
                }
                if (summary.unscheduledCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text("待排期 ${summary.unscheduledCount}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            }

            Spacer(Modifier.height(12.dp))
            // 过滤条 + 全部展开/收起 + 主任务快添条
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                listOf(
                    ProjectMath.TaskFilter.ALL to "全部",
                    ProjectMath.TaskFilter.ACTIVE to "未完成",
                    ProjectMath.TaskFilter.UNSCHEDULED to "待排期",
                    ProjectMath.TaskFilter.SCHEDULED to "已排期",
                    ProjectMath.TaskFilter.DONE to "已完成",
                ).forEach { (filter, label) ->
                    FilterPill(
                        label = label,
                        selected = taskFilter == filter,
                        accent = color,
                        dark = dark,
                        onClick = { taskFilter = filter },
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    expandedIds = if (expandedIds.isEmpty()) {
                        summary.tasks.filter { it.task.done == 0L }.map { it.task._id }.toSet()
                    } else {
                        emptySet()
                    }
                }) { Text(if (expandedIds.isEmpty()) "全部展开" else "全部收起") }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(Pal.radiusCapsule))
                    .background(Pal.cardColor(dark))
                    .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f), RoundedCornerShape(Pal.radiusCapsule))
                    .padding(start = 12.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(16.dp), tint = color)
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = quickText,
                    onValueChange = { quickText = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(color),
                    modifier = Modifier.weight(1f).height(36.dp).onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                            submitQuickTask()
                            true
                        } else false
                    },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (quickText.isEmpty()) {
                                Text(
                                    "添加主任务：回车待排期；带日期（如「周五 3 点」）自动排期",
                                    fontSize = 12.5.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(color)
                        .clickable { submitQuickTask() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Check, "添加主任务", Modifier.size(17.dp), tint = Color.White)
                }
            }

            Spacer(Modifier.height(12.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (visibleTasks.isEmpty()) {
                    EmptyMascotState(
                        text = when (taskFilter) {
                            ProjectMath.TaskFilter.UNSCHEDULED -> "没有待排期的主任务"
                            ProjectMath.TaskFilter.SCHEDULED -> "还没有排期的主任务"
                            ProjectMath.TaskFilter.DONE -> "还没有已完成的主任务"
                            else -> "这个项目还没有主任务"
                        },
                        kind = DomainKind.TASK,
                        hint = "在上面输入框敲下第一个主任务吧",
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(visibleTasks.size, key = { "mt-${visibleTasks[it].task._id}" }) { i ->
                            val s = visibleTasks[i]
                            MainTaskCard(
                                dark = dark,
                                summary = s,
                                projectColor = color,
                                expanded = s.task._id in expandedIds,
                                subs = subsByTask[s.task._id].orEmpty(),
                                onToggleExpand = {
                                    expandedIds = if (s.task._id in expandedIds) expandedIds - s.task._id else expandedIds + s.task._id
                                },
                                onEdit = { onEditTask(s.task._id, null, null) },
                                onDelete = { deletingTask = s.task },
                                onMove = { up ->
                                    ProjectActions.moveMainTask(db, projectId, s.task._id, up, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onSchedule = { due ->
                                    ProjectActions.scheduleMainTask(db, s.task._id, due, null, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onUnschedule = {
                                    ProjectActions.unscheduleMainTask(db, s.task._id, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onToggleDone = { done ->
                                    ProjectActions.setMainTaskDone(db, s.task._id, done, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                            )
                        }
                    }
                    DesktopVerticalScrollbar(listState)
                }
            }
        }
    }

    if (editingProject || deletingProject) {
        if (editingProject) {
            ProjectEditorDialog(
                initial = project,
                onDismiss = { editingProject = false },
                onConfirm = { title, description, c, icon, targetDate, pin ->
                    val now = System.currentTimeMillis()
                    ProjectActions.updateProject(db, projectId, title, description, c, icon, targetDate, now)
                    if ((pin != 0L) != (project.pin != 0L)) {
                        ProjectActions.setProjectPin(db, projectId, pin, now)
                    }
                    DesktopApp.bump()
                    editingProject = false
                },
            )
        }
        if (deletingProject) {
            DeleteProjectDialog(
                project = project,
                onDismiss = { deletingProject = false },
                onConfirm = { deleteTasks ->
                    ProjectActions.deleteProject(db, projectId, deleteTasks, System.currentTimeMillis())
                    DesktopApp.bump()
                    deletingProject = false
                    onOpenOverview()
                },
            )
        }
    }

    deletingTask?.let { task ->
        AlertDialog(
            onDismissRequest = { deletingTask = null },
            title = { Text("删除主任务") },
            text = { Text("将「${task.title}」移入回收站？其子任务一并保留在回收站中。") },
            confirmButton = {
                TextButton(onClick = {
                    ProjectActions.softDeleteMainTask(db, task._id, System.currentTimeMillis())
                    DesktopApp.bump()
                    deletingTask = null
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { deletingTask = null }) { Text("取消") } },
        )
    }
}

/** 主任务卡：完成圆圈 + 标题 + 优先级 + 日期芯片 + 子任务计数 + 展开箭头 + 菜单；展开区为子任务树。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainTaskCard(
    dark: Boolean,
    summary: ProjectMath.MainTaskSummary,
    projectColor: Color,
    expanded: Boolean,
    subs: List<Subs>,
    onToggleExpand: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMove: (Boolean) -> Unit,
    onSchedule: (Long) -> Unit,
    onUnschedule: () -> Unit,
    onToggleDone: (Boolean) -> Unit,
) {
    val db = DesktopApp.db
    val t = summary.task
    val done = t.done != 0L
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    var scheduleMenu by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var subInput by remember { mutableStateOf("") }
    var editingSubId by remember { mutableStateOf<Long?>(null) }
    var editingSubText by remember { mutableStateOf("") }
    val density = LocalDensity.current
    val nowMs = System.currentTimeMillis()
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
    val isOverdue = summary.overdue
    val isToday = t.due != null && local(t.due!!).date == todayDate
    val isTomorrow = t.due != null && local(t.due!!).date == todayDate.plus(DatePeriod(days = 1))

    fun scheduleAt(due: Long) {
        onSchedule(due)
        scheduleMenu = false
    }

    Surface(
        shape = RoundedCornerShape(Pal.radiusCardSmall),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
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
                                    if (pos != null) {
                                        menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - 160.dp) }
                                    }
                                    menuOpen = true
                                }
                            }
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Box(
                    Modifier.size(19.dp)
                        .background(if (done) Pal.accent else Color.Transparent, CircleShape)
                        .border(
                            if (t.priority == 3L) 2.5.dp else 2.dp,
                            if (done) Pal.accent else Pal.priorityRing(t.priority, dark),
                            CircleShape,
                        )
                        .clickable { onToggleDone(!done) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) Icon(Icons.Filled.Check, null, Modifier.size(13.dp), tint = Color.White)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable(onClick = onEdit)) {
                    Text(
                        t.title,
                        fontSize = 14.5.sp,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        if (!done && t.priority >= 2L) {
                            val pColor = Pal.priorityRing(t.priority, dark)
                            Box(
                                Modifier.clip(RoundedCornerShape(6.dp))
                                    .background(pColor.copy(alpha = if (dark) 0.2f else 0.12f))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            ) {
                                Text(if (t.priority == 3L) "高" else "中", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = pColor)
                            }
                        }
                        if (summary.totalSubs > 0) {
                            Text(
                                "子任务 ${summary.doneSubs}/${summary.totalSubs}",
                                fontSize = 11.sp,
                                color = if (summary.allSubsDone && !done) projectColor else MaterialTheme.colorScheme.outline,
                                fontWeight = if (summary.allSubsDone && !done) FontWeight.Medium else FontWeight.Normal,
                            )
                        }
                        // 子任务全勾选不强制完成主任务，仅高亮提示 + 一键完成
                        if (summary.allSubsDone && !done) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Pal.radiusCapsule))
                                    .background(projectColor.copy(alpha = if (dark) 0.25f else 0.14f))
                                    .clickable { onToggleDone(true) }
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                Text("子任务已全完成 · 点击完成主任务", fontSize = 10.5.sp, color = projectColor, maxLines = 1)
                            }
                        }
                        if (t.note.isNotBlank()) {
                            Text(
                                t.note.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                // 日期芯片：已排期显时间/逾期色；待排期显「+ 排期」
                Box {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(Pal.radiusCapsule))
                            .background(
                                when {
                                    t.due == null -> MaterialTheme.colorScheme.surfaceContainerLow
                                    isOverdue -> Pal.danger.copy(alpha = if (dark) 0.22f else 0.12f)
                                    isToday -> projectColor.copy(alpha = if (dark) 0.25f else 0.14f)
                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                }
                            )
                            .border(
                                1.dp,
                                when {
                                    t.due == null -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                                    isOverdue -> Pal.danger.copy(alpha = 0.5f)
                                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                },
                                RoundedCornerShape(Pal.radiusCapsule),
                            )
                            .clickable { scheduleMenu = true }
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        if (t.due == null) {
                            Text("+ 排期", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            val dueLabel = remember(t.due, todayDate) {
                                val dayPrefix = when {
                                    isToday -> "今天"
                                    isTomorrow -> "明天"
                                    else -> "${local(t.due!!).month.number}月${local(t.due!!).day}日"
                                }
                                "$dayPrefix ${timeOf(t.due!!)}"
                            }
                            Text(
                                if (isOverdue) "$dueLabel · 已逾期" else dueLabel,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = when {
                                    isOverdue -> Pal.danger
                                    isToday -> projectColor
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    DropdownMenu(expanded = scheduleMenu, onDismissRequest = { scheduleMenu = false }) {
                        val today = local(System.currentTimeMillis()).date
                        DropdownMenuItem(
                            text = { Text("今天 09:00") },
                            onClick = {
                                scheduleAt(today.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds())
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("明天 09:00") },
                            onClick = {
                                scheduleAt(today.plus(DatePeriod(days = 1)).atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds())
                            },
                        )
                        DropdownMenuItem(text = { Text("选择日期…") }, onClick = { scheduleMenu = false; pickDate = true })
                        if (t.due != null) {
                            DropdownMenuItem(
                                text = { Text("取消排期（待排期）") },
                                onClick = { scheduleMenu = false; onUnschedule() },
                            )
                        }
                    }
                }
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(26.dp)) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                        if (expanded) "收起子任务" else "展开子任务",
                        Modifier.size(18.dp),
                        tint = if (expanded) projectColor else MaterialTheme.colorScheme.outline,
                    )
                }
                if (hovered || menuOpen) {
                    DesktopTooltip("主任务菜单") {
                        IconButton(
                            onClick = { menuOffset = DpOffset(150.dp, 0.dp); menuOpen = true },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(Icons.Filled.MoreVert, "主任务菜单", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }

            if (expanded) {
                HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                // 展开区：左侧项目色引导竖线 + 子任务树 + 底部快添
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp)) {
                    Box(Modifier.width(3.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(2.dp)).background(projectColor.copy(alpha = 0.55f)))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        subs.forEach { sub ->
                            SubRow(
                                dark = dark,
                                sub = sub,
                                projectColor = projectColor,
                                editing = editingSubId == sub._id,
                                editingText = editingSubText,
                                onEditingTextChange = { editingSubText = it },
                                onStartEdit = { editingSubId = sub._id; editingSubText = sub.title },
                                onCommitEdit = {
                                    if (editingSubText.trim().isNotEmpty()) {
                                        ProjectActions.renameSubtask(db, sub._id, editingSubText, System.currentTimeMillis())
                                    }
                                    editingSubId = null
                                    DesktopApp.bump()
                                },
                                onCancelEdit = { editingSubId = null },
                                onToggle = {
                                    ProjectActions.toggleSubtask(db, sub._id, sub.done == 0L, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onMove = { up ->
                                    ProjectActions.moveSubtask(db, t._id, sub._id, up, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                                onDelete = {
                                    ProjectActions.softDeleteSubtask(db, sub._id, System.currentTimeMillis())
                                    DesktopApp.bump()
                                },
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Icon(Icons.Filled.Add, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(7.dp))
                            BasicTextField(
                                value = subInput,
                                onValueChange = { subInput = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(projectColor),
                                modifier = Modifier.weight(1f).height(30.dp).onPreviewKeyEvent { ev ->
                                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                        val clean = subInput.trim()
                                        if (clean.isNotEmpty()) {
                                            ProjectActions.addSubtask(db, t._id, clean, System.currentTimeMillis())
                                            DesktopApp.bump()
                                            subInput = ""
                                        }
                                        true
                                    } else false
                                },
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (subInput.isEmpty()) {
                                            Text("添加子任务，回车连续添加", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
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
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; onToggleDone(!done) }
            DesktopMenuItem("编辑主任务", Icons.Filled.Edit) { menuOpen = false; onEdit() }
            DesktopMenuItem("上移", Icons.Filled.KeyboardArrowUp) { menuOpen = false; onMove(true) }
            DesktopMenuItem("下移", Icons.Filled.KeyboardArrowDown) { menuOpen = false; onMove(false) }
            DesktopMenuDivider()
            DesktopMenuItem("删除主任务", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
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
                        scheduleAt(d.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds())
                    }
                    pickDate = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
}

/** 子任务行：轻量检查项（勾选、行内编辑、hover 上移/下移/删除）。 */
@Composable
private fun SubRow(
    dark: Boolean,
    sub: Subs,
    projectColor: Color,
    editing: Boolean,
    editingText: String,
    onEditingTextChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCommitEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onToggle: () -> Unit,
    onMove: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val done = sub.done != 0L
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
            .hoverable(interaction)
            .padding(horizontal = 4.dp, vertical = 3.dp),
    ) {
        Box(
            Modifier.size(16.dp)
                .background(if (done) projectColor else Color.Transparent, CircleShape)
                .border(1.5.dp, if (done) projectColor else MaterialTheme.colorScheme.outlineVariant, CircleShape)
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
                cursorBrush = SolidColor(projectColor),
                modifier = Modifier.weight(1f).onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                        onCommitEdit()
                        true
                    } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                        onCancelEdit()
                        true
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
        if (hovered) {
            DesktopTooltip("上移") {
                IconButton(onClick = { onMove(true) }, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Filled.KeyboardArrowUp, "上移", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
            DesktopTooltip("下移") {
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

// ---------------------------------------------------------------------------
// 编辑 / 删除弹窗
// ---------------------------------------------------------------------------

/** 项目编辑弹窗：名称、简介、8 档常用色、20 图标、可选目标截止日、置顶开关；Ctrl+Enter 保存。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectEditorDialog(
    initial: Projects?,
    onDismiss: () -> Unit,
    onConfirm: (title: String, description: String, color: Long, icon: Long, targetDate: Long?, pin: Long) -> Unit,
) {
    var title by remember(initial) { mutableStateOf(initial?.title ?: "") }
    var description by remember(initial) { mutableStateOf(initial?.description ?: "") }
    var colorIndex by remember(initial) {
        mutableStateOf(
            Pal.listColors.indexOfFirst { (it.toArgb().toLong() and 0xFFFFFFFFL) == (initial?.color ?: 0L) }
                .let { if (it < 0) 0 else it },
        )
    }
    var iconIndex by remember(initial) { mutableStateOf(initial?.icon?.toInt() ?: 0) }
    var targetDate by remember(initial) { mutableStateOf(initial?.target_date) }
    var pinned by remember(initial) { mutableStateOf(initial?.pin != 0L) }
    var pickDate by remember { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(50)
        runCatching { titleFocus.requestFocus() }
    }

    val doSave = {
        if (title.isNotBlank()) {
            onConfirm(
                title.trim(),
                description.trimEnd(),
                Pal.listColors[colorIndex].toArgb().toLong() and 0xFFFFFFFFL,
                iconIndex.toLong(),
                targetDate,
                if (pinned) 1L else 0L,
            )
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed && ev.key == Key.Enter) {
                    doSave()
                    true
                } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                    onDismiss()
                    true
                } else false
            },
        ) {
            Column(
                Modifier.width(460.dp).heightIn(max = 640.dp).padding(20.dp).verticalScroll(rememberScrollState()),
            ) {
                Text(if (initial == null) "新建项目" else "编辑项目", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
                    placeholder = { Text("项目名称") },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("项目简介（可选）") },
                    minLines = 2,
                    maxLines = 4,
                )
                Spacer(Modifier.height(12.dp))
                Text("颜色", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pal.listColors.forEachIndexed { idx, c ->
                        Box(
                            Modifier.size(if (colorIndex == idx) 30.dp else 24.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(
                                    if (colorIndex == idx) 3.dp else 1.dp,
                                    if (colorIndex == idx) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                    CircleShape,
                                )
                                .clickable { colorIndex = idx },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("图标", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(6.dp))
                val icons = listIcons
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    icons.forEachIndexed { idx, ic ->
                        val selected = iconIndex == idx
                        Box(
                            Modifier.size(if (selected) 34.dp else 30.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Pal.listColors[colorIndex].copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(
                                    if (selected) 1.5.dp else 1.dp,
                                    if (selected) Pal.listColors[colorIndex] else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable { iconIndex = idx },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(ic, null, Modifier.size(16.dp), tint = if (selected) Pal.listColors[colorIndex] else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .clickable { pickDate = true }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.DateRange, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.width(8.dp))
                    Text("目标截止日", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.weight(1f))
                    Text(
                        targetDate?.let { ymdLabel(it) } ?: "（可选）",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (targetDate != null) {
                        TextButton(onClick = { targetDate = null }) { Text("清除", fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(IcPushPin, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.width(8.dp))
                    Text("在侧边栏置顶", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = pinned, onCheckedChange = { pinned = it })
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(enabled = title.isNotBlank(), onClick = doSave) { Text("保存") }
                }
            }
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
                        targetDate = ymdOf(d)
                    }
                    pickDate = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
}

/** 删除项目确认窗：双选项（连同主任务移入回收站 / 仅删项目保留任务）。 */
@Composable
fun DeleteProjectDialog(
    project: Projects,
    onDismiss: () -> Unit,
    onConfirm: (deleteTasks: Boolean) -> Unit,
) {
    var deleteTasks by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除项目「${project.title}」") },
        text = {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (deleteTasks) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f) else Color.Transparent)
                        .clickable { deleteTasks = true }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    RadioButton(selected = deleteTasks, onClick = { deleteTasks = true })
                    Column {
                        Text("连同主任务移入回收站", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text("项目与名下主任务一起软删，可在回收站一键联动恢复", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (!deleteTasks) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f) else Color.Transparent)
                        .clickable { deleteTasks = false }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    RadioButton(selected = !deleteTasks, onClick = { deleteTasks = false })
                    Column {
                        Text("仅删除项目，保留任务", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text("已排期主任务转为普通待办；待排期未完成主任务将退回「想法」", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(deleteTasks) }) { Text("删除", color = Pal.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ---------------------------------------------------------------------------
// 小组件
// ---------------------------------------------------------------------------

@Composable
private fun FilterPill(label: String, selected: Boolean, accent: Color, dark: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Pal.radiusCapsule))
            .background(
                when {
                    selected -> accent.copy(alpha = if (dark) 0.26f else 0.15f)
                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                }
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

/** yyyyMMdd ↔ LocalDate 转换与展示。 */
internal fun ymdOf(date: LocalDate): Long = date.year * 10_000L + date.month.number * 100L + date.day.toLong()

internal fun ymdToDate(ymd: Long): LocalDate? {
    if (ymd <= 0L) return null
    val y = (ymd / 10_000L).toInt()
    val m = ((ymd % 10_000L) / 100L).toInt()
    val d = (ymd % 100L).toInt()
    if (y < 1900 || m !in 1..12 || d !in 1..31) return null
    return runCatching { LocalDate(y, m, d) }.getOrNull()
}

internal fun ymdLabel(ymd: Long): String {
    val date = ymdToDate(ymd) ?: return ymd.toString()
    return "${date.year}年${date.month.number}月${date.day}日"
}
