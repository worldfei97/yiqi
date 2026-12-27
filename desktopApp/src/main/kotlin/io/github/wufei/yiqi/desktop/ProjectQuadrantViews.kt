@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import io.github.wufei.yiqi.db.Subs
import kotlin.time.ExperimentalTime

// 项目优先级三象限视图、子任务三象限视图与下级子任务输入（从 ProjectsPane.kt 拆出，行为保持不变）。

/// ---------------------------------------------------------------------------
// 视图 2A：三象图（按项目优先级）
// ---------------------------------------------------------------------------

@Composable
internal fun ProjectQuadrantsBoard(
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
                                        ProjectActions.toggleSubtaskCascade(DesktopApp.db, sub._id, !subDone, System.currentTimeMillis())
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
                                        ProjectActions.setSubtaskPriority(DesktopApp.db, sub._id, next, System.currentTimeMillis())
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
                                    ProjectActions.addSubtask(DesktopApp.db, t._id, clean, System.currentTimeMillis())
                                    DesktopApp.bump()
                                    subInput = TextFieldValue("")
                                }
                                true
                            } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                false
                            } else false
                        }.trackTextFocus(),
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

@Composable
internal fun InlineChildSubInput(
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
            }.trackTextFocus(),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.text.isEmpty()) Text("输入下级子任务名称，回车确认（Esc 取消）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    inner()
                }
            },
        )
    }
}
