package io.github.wufei.yiqi.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant

internal fun androidTomorrow9amMillis(): Long {
    val today = Ui.local(System.currentTimeMillis()).date
    return today.plus(DatePeriod(days = 1)).atTime(9, 0).toInstant(Ui.zone).toEpochMilliseconds()
}

private data class AndroidQuadrantStyle(
    val accent: Color,
    val headerBg: Color,
    val border: Color,
)

@Composable
private fun androidQuadrantStyle(quadrant: TaskGrouper.PlanQuadrant, dark: Boolean): AndroidQuadrantStyle =
    when (quadrant) {
        TaskGrouper.PlanQuadrant.HIGH -> AndroidQuadrantStyle(
            accent = Pal.priorityHigh,
            headerBg = Pal.priorityHigh.copy(alpha = if (dark) 0.18f else 0.09f),
            border = Pal.priorityHigh.copy(alpha = if (dark) 0.45f else 0.30f),
        )
        TaskGrouper.PlanQuadrant.MEDIUM -> AndroidQuadrantStyle(
            accent = Pal.priorityMid,
            headerBg = Pal.priorityMid.copy(alpha = if (dark) 0.18f else 0.09f),
            border = Pal.priorityMid.copy(alpha = if (dark) 0.45f else 0.30f),
        )
        TaskGrouper.PlanQuadrant.LOW -> AndroidQuadrantStyle(
            accent = if (dark) Color(0xFF7BA1F7) else Color(0xFF4778EB),
            headerBg = (if (dark) Color(0xFF7BA1F7) else Color(0xFF4778EB)).copy(alpha = if (dark) 0.16f else 0.08f),
            border = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f),
        )
    }

/**
 * Android 「计划」高 / 中 / 低三象限独立窗口视图：
 * 顶部支持「全部三窗 / 高 / 中 / 低」快速聚焦，每张象限卡片独立折叠、快捷新建与跨象限一键调整。
 */
@Composable
fun PlanQuadrantsSection(
    dark: Boolean,
    buckets: List<TaskGrouper.PlanQuadrantBucket>,
    subCountsByTask: Map<Long, Pair<Int, Int>>,
    projectsById: Map<Long, Projects> = emptyMap(),
    focusedQuadrant: TaskGrouper.PlanQuadrant?,
    onFocusQuadrant: (TaskGrouper.PlanQuadrant?) -> Unit,
    onCreateInQuadrant: (prefillDue: Long, prefillPriority: Long) -> Unit,
    onEditTask: (Long) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onMoveQuadrant: (Tasks, TaskGrouper.PlanQuadrant) -> Unit,
    onDeleteTask: (Tasks) -> Unit,
    onOpenProject: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var collapsedMap by remember { mutableStateOf(mapOf<TaskGrouper.PlanQuadrant, Boolean>()) }
    val visibleBuckets = remember(buckets, focusedQuadrant) {
        if (focusedQuadrant == null) buckets else buckets.filter { it.quadrant == focusedQuadrant }
    }

    Column(modifier) {
        // 顶部快速聚焦胶囊条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlanFocusPill(
                label = "全部三窗",
                selected = focusedQuadrant == null,
                accent = MaterialTheme.colorScheme.primary,
                dark = dark,
                onClick = { onFocusQuadrant(null) },
            )
            buckets.forEach { bucket ->
                val q = bucket.quadrant
                val style = androidQuadrantStyle(q, dark)
                PlanFocusPill(
                    label = "${q.shortTitle.removeSuffix("计划")} (${bucket.tasks.size})",
                    selected = focusedQuadrant == q,
                    accent = style.accent,
                    dark = dark,
                    onClick = { onFocusQuadrant(if (focusedQuadrant == q) null else q) },
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            visibleBuckets.forEach { bucket ->
                val q = bucket.quadrant
                val collapsed = focusedQuadrant == null && (collapsedMap[q] == true)
                item(key = "plan-win-${q.name}") {
                    PlanQuadrantWindowCard(
                        dark = dark,
                        bucket = bucket,
                        collapsed = collapsed,
                        subCountsByTask = subCountsByTask,
                        projectsById = projectsById,
                        onToggleCollapse = {
                            collapsedMap = collapsedMap + (q to !collapsed)
                        },
                        onCreate = {
                            onCreateInQuadrant(androidTomorrow9amMillis(), q.priorityValue)
                        },
                        onEditTask = onEditTask,
                        onToggleDone = onToggleDone,
                        onMoveQuadrant = onMoveQuadrant,
                        onDeleteTask = onDeleteTask,
                        onOpenProject = onOpenProject,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanFocusPill(
    label: String,
    selected: Boolean,
    accent: Color,
    dark: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) accent.copy(alpha = if (dark) 0.24f else 0.14f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .border(
                1.dp,
                if (selected) accent.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                RoundedCornerShape(50),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun PlanQuadrantWindowCard(
    dark: Boolean,
    bucket: TaskGrouper.PlanQuadrantBucket,
    collapsed: Boolean,
    subCountsByTask: Map<Long, Pair<Int, Int>>,
    projectsById: Map<Long, Projects>,
    onToggleCollapse: () -> Unit,
    onCreate: () -> Unit,
    onEditTask: (Long) -> Unit,
    onToggleDone: (Tasks) -> Unit,
    onMoveQuadrant: (Tasks, TaskGrouper.PlanQuadrant) -> Unit,
    onDeleteTask: (Tasks) -> Unit,
    onOpenProject: (Long) -> Unit,
) {
    val q = bucket.quadrant
    val style = androidQuadrantStyle(q, dark)
    val shape = RoundedCornerShape(20.dp)

    Surface(
        modifier = Modifier.fillMaxWidth().toyShadow(shape, 2.dp),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, style.border),
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 象限窗口抬头
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(style.headerBg)
                    .clickable(onClick = onToggleCollapse)
                    .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(style.accent))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            q.title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(style.accent.copy(alpha = if (dark) 0.25f else 0.16f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                bucket.tasks.size.toString(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (dark) style.accent else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Text(
                        q.subtitle,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = onCreate, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Add, "新建${q.shortTitle}", tint = style.accent)
                }
                Icon(
                    if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
                    if (collapsed) "展开" else "收起",
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(end = 6.dp).size(20.dp),
                )
            }

            if (!collapsed) {
                if (bucket.tasks.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "暂无${q.title}，点右上角 + 添加",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                } else {
                    bucket.tasks.forEachIndexed { idx, task ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                        }
                        PlanQuadrantTaskRow(
                            dark = dark,
                            task = task,
                            quadrant = q,
                            subProgress = subCountsByTask[task._id],
                            project = task.project_id?.let { projectsById[it] },
                            onEdit = { onEditTask(task._id) },
                            onToggleDone = { onToggleDone(task) },
                            onMoveQuadrant = { target -> onMoveQuadrant(task, target) },
                            onDelete = { onDeleteTask(task) },
                            onOpenProject = onOpenProject,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanQuadrantTaskRow(
    dark: Boolean,
    task: Tasks,
    quadrant: TaskGrouper.PlanQuadrant,
    subProgress: Pair<Int, Int>?,
    project: Projects?,
    onEdit: () -> Unit,
    onToggleDone: () -> Unit,
    onMoveQuadrant: (TaskGrouper.PlanQuadrant) -> Unit,
    onDelete: () -> Unit,
    onOpenProject: (Long) -> Unit,
) {
    val currentOnDelete by rememberUpdatedState(onDelete)
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false
    })
    var menuOpen by remember { mutableStateOf(false) }
    val otherQuadrants = remember(quadrant) {
        TaskGrouper.PlanQuadrant.entries.filter { it != quadrant }
    }
    val dueLabel = remember(task.due, task.end) {
        task.due?.let { d ->
            Ui.dueTag(d) + (task.end?.takeIf { it > 0L }?.let { " – " + Ui.time(it) } ?: "")
        }.orEmpty()
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            if (LocalDissolveController.current?.isHidden("task-${task._id}") != true) {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 20.dp), tint = MaterialTheme.colorScheme.onError)
                }
            }
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .dissolvable("task-${task._id}")
                .clickable(onClick = onEdit)
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = task.title }
                    .toggleable(value = task.done != 0L, role = Role.Checkbox, onValueChange = { onToggleDone() }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .border(
                            width = if (task.priority == 3L) 2.4.dp else 2.dp,
                            color = Pal.priorityRing(task.priority, dark),
                            shape = CircleShape,
                        ),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    task.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (project != null) {
                        val pc = Pal.paint(Color(project.color.toInt()), dark)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(pc.copy(alpha = if (dark) 0.24f else 0.15f))
                                .clickable { onOpenProject(project._id) }
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Box(Modifier.size(6.dp).background(pc, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                project.title,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = pc,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (dueLabel.isNotEmpty()) {
                        Text(
                            dueLabel,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (subProgress != null && subProgress.second > 0) {
                        Text(
                            "子任务 ${subProgress.first}/${subProgress.second}",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.MoreVert, "调整象限", tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    otherQuadrants.forEach { target ->
                        DropdownMenuItem(
                            text = { Text("移至${target.shortTitle}") },
                            onClick = {
                                menuOpen = false
                                onMoveQuadrant(target)
                            },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("删除待办", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}
