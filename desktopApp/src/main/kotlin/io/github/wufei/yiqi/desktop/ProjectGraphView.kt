@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Subs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime

enum class GraphNodeKind { ROOT, PROJECT, SUBTASK, ADD_SUBTASK }

data class GraphNode(
    val id: String,
    val kind: GraphNodeKind,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val projectTaskId: Long? = null,
    val subId: Long? = null,
    val parentSubId: Long? = null,
)

data class GraphEdge(
    val fromId: String,
    val toId: String,
    val x1: Float,
    val y1: Float,
    val cx1: Float,
    val cy1: Float,
    val cx2: Float,
    val cy2: Float,
    val x2: Float,
    val y2: Float,
    val projectTaskId: Long,
    val priority: Long,
    val completed: Boolean,
)

data class GraphLayoutResult(
    val nodes: List<GraphNode>,
    val edges: List<GraphEdge>,
    val canvasWidth: Float,
    val canvasHeight: Float,
)

/**
 * 多级连接图纯布局引擎（单位：dp，无 Compose 运行时依赖，方便 JVM 单测）：
 * - 支持任意深度的多级子任务递归横向展开；
 * - 自底向上计算每个子树高度，保证所有节点互不重叠；
 * - 连线颜色跟随目标节点自身优先级（高/中/低）。
 */
object ProjectGraphLayout {
    const val ROOT_W = 176f
    const val ROOT_H = 74f
    const val PROJECT_W = 264f
    const val PROJECT_H = 86f
    const val SUB_W = 248f
    const val SUB_H = 54f
    const val ADD_W = 180f
    const val ADD_H = 36f
    const val H_GAP = 76f
    const val SUB_V_GAP = 12f
    const val BRANCH_V_GAP = 24f
    const val PAD = 40f

    fun compute(
        items: List<ProjectTaskItem>,
        collapsedNodeIds: Set<String>,
        focusedProjectTaskId: Long?,
        addingUnderNodeId: String? = null,
    ): GraphLayoutResult {
        if (items.isEmpty()) return GraphLayoutResult(emptyList(), emptyList(), 0f, 0f)

        val focusedItem = focusedProjectTaskId?.let { id -> items.firstOrNull { it.task._id == id } }
        val visibleItems = if (focusedItem != null) listOf(focusedItem) else items
        val hasRoot = focusedItem == null

        val nodes = ArrayList<GraphNode>()
        val edges = ArrayList<GraphEdge>()

        val subHeights = HashMap<Long, Float>()

        fun measureSub(node: SubtaskNode): Float {
            val nodeId = "s-${node.sub._id}"
            val collapsed = nodeId in collapsedNodeIds
            val showAdd = addingUnderNodeId == nodeId
            val hasVisibleChildren = (!collapsed && node.children.isNotEmpty()) || showAdd
            if (!hasVisibleChildren) {
                subHeights[node.sub._id] = SUB_H
                return SUB_H
            }
            val childBlocks = ArrayList<Float>()
            if (!collapsed) {
                for (child in node.children) {
                    childBlocks += measureSub(child)
                }
            }
            if (showAdd) {
                childBlocks += ADD_H
            }
            val childrenSpan = childBlocks.sum() + (childBlocks.size - 1).coerceAtLeast(0) * SUB_V_GAP
            val h = max(SUB_H, childrenSpan)
            subHeights[node.sub._id] = h
            return h
        }

        val branchHeights = visibleItems.map { item ->
            val pNodeId = "p-${item.task._id}"
            val expanded = focusedItem != null || pNodeId !in collapsedNodeIds
            if (!expanded) {
                PROJECT_H
            } else {
                val childBlocks = ArrayList<Float>()
                for (rootSub in item.subTree) {
                    childBlocks += measureSub(rootSub)
                }
                childBlocks += ADD_H // 项目末尾固定「+ 添加子任务」操作节点
                val span = childBlocks.sum() + (childBlocks.size - 1).coerceAtLeast(0) * SUB_V_GAP
                max(PROJECT_H, span)
            }
        }

        val totalContentHeight = branchHeights.sum() + (visibleItems.size - 1).coerceAtLeast(0) * BRANCH_V_GAP
        val canvasHeight = max(totalContentHeight + PAD * 2f, if (hasRoot) ROOT_H + PAD * 2f else PROJECT_H + PAD * 2f)

        val rootNode = if (hasRoot) {
            val rootY = PAD + (totalContentHeight - ROOT_H) / 2f
            GraphNode(
                id = "root",
                kind = GraphNodeKind.ROOT,
                x = PAD,
                y = rootY,
                width = ROOT_W,
                height = ROOT_H,
            ).also { nodes += it }
        } else null

        val projectX = if (hasRoot) PAD + ROOT_W + H_GAP else PAD
        val firstSubX = projectX + PROJECT_W + H_GAP
        var maxRight = if (rootNode != null) rootNode.x + rootNode.width else 0f

        fun placeSubtree(
            taskId: Long,
            taskDone: Boolean,
            parentNode: GraphNode,
            sNode: SubtaskNode,
            boxTopY: Float,
            x: Float,
        ) {
            val boxH = subHeights[sNode.sub._id] ?: SUB_H
            val subY = boxTopY + (boxH - SUB_H) / 2f
            val id = "s-${sNode.sub._id}"
            val gNode = GraphNode(
                id = id,
                kind = GraphNodeKind.SUBTASK,
                x = x,
                y = subY,
                width = SUB_W,
                height = SUB_H,
                projectTaskId = taskId,
                subId = sNode.sub._id,
                parentSubId = sNode.sub.parent_id,
            )
            nodes += gNode
            maxRight = max(maxRight, gNode.x + gNode.width)
            edges += makeEdge(
                from = parentNode,
                to = gNode,
                projectTaskId = taskId,
                priority = sNode.sub.priority,
                completed = taskDone || sNode.sub.done != 0L,
            )

            val collapsed = id in collapsedNodeIds
            val showAdd = addingUnderNodeId == id
            val visibleChildren = if (!collapsed) sNode.children else emptyList()
            if (visibleChildren.isNotEmpty() || showAdd) {
                val childHeights = visibleChildren.map { subHeights[it.sub._id] ?: SUB_H } +
                    (if (showAdd) listOf(ADD_H) else emptyList())
                val childrenSpan = childHeights.sum() + (childHeights.size - 1).coerceAtLeast(0) * SUB_V_GAP
                var childTopY = boxTopY + (boxH - childrenSpan) / 2f
                val childX = x + SUB_W + H_GAP
                visibleChildren.forEachIndexed { cIdx, child ->
                    val ch = childHeights[cIdx]
                    placeSubtree(taskId, taskDone, gNode, child, childTopY, childX)
                    childTopY += ch + SUB_V_GAP
                }
                if (showAdd) {
                    val addNode = GraphNode(
                        id = "add-$id",
                        kind = GraphNodeKind.ADD_SUBTASK,
                        x = childX,
                        y = childTopY,
                        width = ADD_W,
                        height = ADD_H,
                        projectTaskId = taskId,
                        parentSubId = sNode.sub._id,
                    )
                    nodes += addNode
                    maxRight = max(maxRight, addNode.x + addNode.width)
                    edges += makeEdge(
                        from = gNode,
                        to = addNode,
                        projectTaskId = taskId,
                        priority = sNode.sub.priority,
                        completed = taskDone || sNode.sub.done != 0L,
                    )
                }
            }
        }

        var cursorY = PAD
        visibleItems.forEachIndexed { idx, item ->
            val branchH = branchHeights[idx]
            val projectY = cursorY + (branchH - PROJECT_H) / 2f
            val pNodeId = "p-${item.task._id}"
            val pNode = GraphNode(
                id = pNodeId,
                kind = GraphNodeKind.PROJECT,
                x = projectX,
                y = projectY,
                width = PROJECT_W,
                height = PROJECT_H,
                projectTaskId = item.task._id,
            )
            nodes += pNode
            maxRight = max(maxRight, pNode.x + pNode.width)

            if (rootNode != null) {
                edges += makeEdge(
                    from = rootNode,
                    to = pNode,
                    projectTaskId = item.task._id,
                    priority = item.task.priority,
                    completed = item.task.done != 0L,
                )
            }

            val expanded = focusedItem != null || pNodeId !in collapsedNodeIds
            if (expanded) {
                val rootChildHeights = item.subTree.map { subHeights[it.sub._id] ?: SUB_H } + listOf(ADD_H)
                val childrenTotalH = rootChildHeights.sum() + (rootChildHeights.size - 1).coerceAtLeast(0) * SUB_V_GAP
                var childTopY = cursorY + (branchH - childrenTotalH) / 2f
                item.subTree.forEachIndexed { sIdx, rootSub ->
                    val sh = rootChildHeights[sIdx]
                    placeSubtree(item.task._id, item.task.done != 0L, pNode, rootSub, childTopY, firstSubX)
                    childTopY += sh + SUB_V_GAP
                }
                val addNode = GraphNode(
                    id = "add-$pNodeId",
                    kind = GraphNodeKind.ADD_SUBTASK,
                    x = firstSubX,
                    y = childTopY,
                    width = ADD_W,
                    height = ADD_H,
                    projectTaskId = item.task._id,
                    parentSubId = null,
                )
                nodes += addNode
                maxRight = max(maxRight, addNode.x + addNode.width)
                edges += makeEdge(
                    from = pNode,
                    to = addNode,
                    projectTaskId = item.task._id,
                    priority = item.task.priority,
                    completed = item.task.done != 0L,
                )
            }
            cursorY += branchH + BRANCH_V_GAP
        }

        val canvasWidth = maxRight + PAD
        return GraphLayoutResult(nodes = nodes, edges = edges, canvasWidth = canvasWidth, canvasHeight = canvasHeight)
    }

    private fun makeEdge(
        from: GraphNode,
        to: GraphNode,
        projectTaskId: Long,
        priority: Long,
        completed: Boolean,
    ): GraphEdge {
        val x1 = from.x + from.width
        val y1 = from.y + from.height / 2f
        val x2 = to.x
        val y2 = to.y + to.height / 2f
        val dx = x2 - x1
        return GraphEdge(
            fromId = from.id,
            toId = to.id,
            x1 = x1,
            y1 = y1,
            cx1 = x1 + dx * 0.48f,
            cy1 = y1,
            cx2 = x1 + dx * 0.52f,
            cy2 = y2,
            x2 = x2,
            y2 = y2,
            projectTaskId = projectTaskId,
            priority = priority,
            completed = completed,
        )
    }
}

@Composable
fun ProjectGraphCanvas(
    dark: Boolean,
    items: List<ProjectTaskItem>,
    collapsedNodeIds: Set<String>,
    focusedTaskId: Long?,
    onFocusTask: (Long?) -> Unit,
    onToggleNodeCollapse: (String) -> Unit,
    onExpandAll: () -> Unit,
    onCollapseAll: () -> Unit,
    onToggleTaskDone: (ProjectTaskItem) -> Unit,
    onEditTask: (Long) -> Unit,
    onChangePriority: (ProjectTaskItem, Long) -> Unit,
    onDeleteTask: (ProjectTaskItem) -> Unit,
    onToggleSubDone: (Subs) -> Unit,
    onChangeSubPriority: (Subs, Long) -> Unit,
    onAddSubtask: (taskId: Long, parentSubId: Long?, title: String) -> Unit,
    onDeleteSubtask: (Subs) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var addingUnderNodeId by remember { mutableStateOf<String?>(null) }
    var addingText by remember { mutableStateOf("") }

    val layout = remember(items, collapsedNodeIds, focusedTaskId, addingUnderNodeId) {
        ProjectGraphLayout.compute(items, collapsedNodeIds, focusedTaskId, addingUnderNodeId)
    }
    val itemById = remember(items) { items.associateBy { it.task._id } }
    val subNodeById = remember(items) {
        val map = HashMap<Long, SubtaskNode>()
        fun collect(nodes: List<SubtaskNode>) {
            for (n in nodes) {
                map[n.sub._id] = n
                collect(n.children)
            }
        }
        items.forEach { collect(it.subTree) }
        map
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var hoveredProjectId by remember { mutableStateOf<Long?>(null) }

    val dotColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.35f else 0.55f)
    val highColor = Pal.priorityHigh
    val midColor = Pal.priorityMid
    val lowColor = if (dark) Pal.priorityLowDark else Pal.priorityLow

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = if (dark) Color(0xFF171410) else Color(0xFFFDFBF7),
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp))) {
            val viewW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val viewH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val cwPx = with(density) { layout.canvasWidth.dp.toPx() }
            val chPx = with(density) { layout.canvasHeight.dp.toPx() }

            fun fitToView() {
                if (cwPx <= 0f || chPx <= 0f) {
                    scale = 1f
                    panX = 0f
                    panY = 0f
                    return
                }
                val fit = minOf((viewW - 48f) / cwPx, (viewH - 48f) / chPx).coerceIn(0.45f, 1.08f)
                scale = fit
                panX = (viewW - cwPx * fit) / 2f
                panY = (viewH - chPx * fit) / 2f
            }

            LaunchedEffect(focusedTaskId, items.isEmpty()) {
                fitToView()
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            panX += dragAmount.x
                            panY += dragAmount.y
                        }
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.type == PointerEventType.Scroll) {
                                    val delta = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                    if (delta != 0f) {
                                        val factor = if (delta < 0f) 1.09f else 0.91f
                                        val nextScale = (scale * factor).coerceIn(0.45f, 1.45f)
                                        val cursor = ev.changes.firstOrNull()?.position ?: Offset(viewW / 2f, viewH / 2f)
                                        val ratio = nextScale / scale
                                        panX = cursor.x - (cursor.x - panX) * ratio
                                        panY = cursor.y - (cursor.y - panY) * ratio
                                        scale = nextScale
                                    }
                                }
                            }
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val step = (24.dp.toPx() * scale).coerceAtLeast(10f)
                    val startX = ((panX % step) + step) % step
                    val startY = ((panY % step) + step) % step
                    var x = startX
                    while (x < size.width) {
                        var y = startY
                        while (y < size.height) {
                            drawCircle(color = dotColor, radius = 1.3f, center = Offset(x, y))
                            y += step
                        }
                        x += step
                    }
                }

                Box(
                    Modifier
                        .size(layout.canvasWidth.dp, layout.canvasHeight.dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = scale
                            scaleY = scale
                            translationX = panX
                            translationY = panY
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        layout.edges.forEach { edge ->
                            val baseColor = when (edge.priority) {
                                3L -> highColor
                                2L -> midColor
                                else -> lowColor
                            }
                            val highlighted = hoveredProjectId == edge.projectTaskId
                            val strokeColor = baseColor.copy(
                                alpha = when {
                                    highlighted -> 0.95f
                                    edge.completed -> 0.35f
                                    else -> 0.65f
                                },
                            )
                            val path = Path().apply {
                                moveTo(edge.x1.dp.toPx(), edge.y1.dp.toPx())
                                cubicTo(
                                    edge.cx1.dp.toPx(), edge.cy1.dp.toPx(),
                                    edge.cx2.dp.toPx(), edge.cy2.dp.toPx(),
                                    edge.x2.dp.toPx(), edge.y2.dp.toPx(),
                                )
                            }
                            val dashed = edge.toId.startsWith("add-")
                            drawPath(
                                path = path,
                                color = strokeColor,
                                style = Stroke(
                                    width = (if (highlighted) 2.8f else 2f).dp.toPx(),
                                    cap = StrokeCap.Round,
                                    pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) else null,
                                ),
                            )
                        }
                    }

                    layout.nodes.forEach { node ->
                        val offsetModifier = Modifier
                            .offset { IntOffset(node.x.dp.roundToPx(), node.y.dp.roundToPx()) }
                            .size(node.width.dp, node.height.dp)
                        when (node.kind) {
                            GraphNodeKind.ROOT -> {
                                val totalSubs = items.sumOf { it.totalSubs }
                                val doneSubs = items.sumOf { it.doneSubs }
                                val activeCount = items.count { it.task.done == 0L }
                                GraphRootCard(
                                    dark = dark,
                                    activeCount = activeCount,
                                    totalCount = items.size,
                                    doneSubs = doneSubs,
                                    totalSubs = totalSubs,
                                    modifier = offsetModifier,
                                )
                            }
                            GraphNodeKind.PROJECT -> {
                                val item = node.projectTaskId?.let { itemById[it] } ?: return@forEach
                                val expanded = focusedTaskId != null || node.id !in collapsedNodeIds
                                GraphProjectCard(
                                    dark = dark,
                                    item = item,
                                    expanded = expanded,
                                    focused = focusedTaskId == item.task._id,
                                    onHoverChange = { inside ->
                                        hoveredProjectId = if (inside) item.task._id else if (hoveredProjectId == item.task._id) null else hoveredProjectId
                                    },
                                    onToggleDone = { onToggleTaskDone(item) },
                                    onEdit = { onEditTask(item.task._id) },
                                    onToggleExpand = { onToggleNodeCollapse(node.id) },
                                    onFocus = { onFocusTask(if (focusedTaskId == item.task._id) null else item.task._id) },
                                    onChangePriority = { p -> onChangePriority(item, p) },
                                    onDelete = { onDeleteTask(item) },
                                    modifier = offsetModifier,
                                )
                            }
                            GraphNodeKind.SUBTASK -> {
                                val sNode = node.subId?.let { subNodeById[it] } ?: return@forEach
                                val sub = sNode.sub
                                GraphSubtaskCard(
                                    dark = dark,
                                    subNode = sNode,
                                    collapsed = node.id in collapsedNodeIds,
                                    onHoverChange = { inside ->
                                        val pid = node.projectTaskId
                                        if (pid != null) {
                                            hoveredProjectId = if (inside) pid else if (hoveredProjectId == pid) null else hoveredProjectId
                                        }
                                    },
                                    onToggle = { onToggleSubDone(sub) },
                                    onToggleCollapse = { onToggleNodeCollapse(node.id) },
                                    onStartAddChild = {
                                        if (node.id in collapsedNodeIds) onToggleNodeCollapse(node.id)
                                        addingUnderNodeId = node.id
                                        addingText = ""
                                    },
                                    onChangePriority = { p -> onChangeSubPriority(sub, p) },
                                    onDelete = { onDeleteSubtask(sub) },
                                    modifier = offsetModifier,
                                )
                            }
                            GraphNodeKind.ADD_SUBTASK -> {
                                val pid = node.projectTaskId ?: return@forEach
                                val parentSubId = node.parentSubId
                                val targetOwnerNodeId = if (parentSubId != null) "s-$parentSubId" else "p-$pid"
                                val isEditing = addingUnderNodeId == targetOwnerNodeId
                                GraphAddSubtaskCard(
                                    editing = isEditing,
                                    text = if (isEditing) addingText else "",
                                    label = if (parentSubId != null) "添加下级" else "添加子任务",
                                    onStart = {
                                        addingUnderNodeId = targetOwnerNodeId
                                        addingText = ""
                                    },
                                    onTextChange = { addingText = it },
                                    onSubmit = {
                                        val clean = addingText.trim()
                                        if (clean.isNotEmpty()) {
                                            onAddSubtask(pid, parentSubId, clean)
                                        }
                                        addingUnderNodeId = null
                                        addingText = ""
                                    },
                                    onCancel = {
                                        addingUnderNodeId = null
                                        addingText = ""
                                    },
                                    modifier = offsetModifier,
                                )
                            }
                        }
                    }
                }

                if (focusedTaskId != null) {
                    Surface(
                        shape = RoundedCornerShape(Pal.radiusCapsule),
                        color = Pal.cardColor(dark).copy(alpha = 0.96f),
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        shadowElevation = 2.dp,
                        modifier = Modifier.align(Alignment.TopStart).padding(14.dp),
                    ) {
                        TextButton(onClick = { onFocusTask(null) }) {
                            Icon(Icons.Filled.KeyboardArrowLeft, null, Modifier.size(16.dp))
                            Text("返回全部项目", fontSize = 12.5.sp)
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(Pal.radiusCapsule),
                    color = Pal.cardColor(dark).copy(alpha = 0.96f),
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    shadowElevation = 2.dp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        TextButton(onClick = { scale = (scale - 0.12f).coerceIn(0.45f, 1.45f) }) { Text("－", fontSize = 14.sp) }
                        TextButton(onClick = { scale = 1f }) { Text("${(scale * 100).roundToInt()}%", fontSize = 12.sp) }
                        TextButton(onClick = { scale = (scale + 0.12f).coerceIn(0.45f, 1.45f) }) { Text("＋", fontSize = 14.sp) }
                        TextButton(onClick = { fitToView() }) { Text("适应画面", fontSize = 12.sp) }
                        TextButton(onClick = onExpandAll) { Text("全部展开", fontSize = 12.sp) }
                        TextButton(onClick = onCollapseAll) { Text("全部收起", fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GraphRootCard(
    dark: Boolean,
    activeCount: Int,
    totalCount: Int,
    doneSubs: Int,
    totalSubs: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = Candy.soft(DomainKind.TASK, dark),
        border = BorderStroke(1.5.dp, Candy.main(DomainKind.TASK).copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
    ) {
        Column(
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text("项目总览", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Candy.ink(DomainKind.TASK, dark))
            Spacer(Modifier.height(4.dp))
            Text(
                "进行中 $activeCount / 共 $totalCount · 子任务 $doneSubs/$totalSubs",
                fontSize = 11.sp,
                color = Candy.ink(DomainKind.TASK, dark).copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GraphProjectCard(
    dark: Boolean,
    item: ProjectTaskItem,
    expanded: Boolean,
    focused: Boolean,
    onHoverChange: (Boolean) -> Unit,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onToggleExpand: () -> Unit,
    onFocus: () -> Unit,
    onChangePriority: (Long) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val task = item.task
    val done = task.done != 0L
    val accent = Pal.priorityRing(task.priority, dark)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current

    LaunchedEffect(hovered) { onHoverChange(hovered) }

    Box(modifier) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .hoverable(interaction)
                .pointerInput(task._id) {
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
            shape = RoundedCornerShape(14.dp),
            color = if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else Pal.cardColor(dark),
            border = BorderStroke(
                width = if (hovered || focused) 1.5.dp else 1.dp,
                color = if (hovered || focused) accent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f),
            ),
            shadowElevation = if (hovered) 4.dp else 1.dp,
        ) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(4.dp).height(86.dp).background(accent.copy(alpha = if (done) 0.4f else 0.9f)))
                Column(
                    verticalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.weight(1f).fillMaxSize().padding(horizontal = 10.dp, vertical = 9.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Box(
                            Modifier.size(18.dp)
                                .background(if (done) Pal.accent else Color.Transparent, CircleShape)
                                .border(2.dp, if (done) Pal.accent else accent, CircleShape)
                                .clickable { onToggleDone() },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (done) Icon(Icons.Filled.Check, null, Modifier.size(12.dp), tint = Color.White)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            task.title,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = if (done) TextDecoration.LineThrough else null,
                            color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable { onEdit() },
                        )
                        if (!focused) {
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.size(20.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = if (dark) 0.25f else 0.14f))
                                    .clickable { onToggleExpand() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (expanded) "－" else "＋",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                )
                            }
                        }
                    }

                    Box(
                        Modifier.fillMaxWidth().height(5.dp)
                            .clip(RoundedCornerShape(Pal.radiusCapsule))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(5.dp)
                                .clip(RoundedCornerShape(Pal.radiusCapsule))
                                .background(accent),
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            Modifier.clip(RoundedCornerShape(5.dp))
                                .background(accent.copy(alpha = if (dark) 0.22f else 0.12f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(Pal.priorityLabel(task.priority), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = accent)
                        }
                        Text(
                            "子任务 ${item.doneSubs}/${item.totalSubs}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                        )
                        Spacer(Modifier.weight(1f))
                        if (item.overdue) {
                            Text("已逾期", fontSize = 10.5.sp, color = Pal.danger, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }

        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; onToggleDone() }
            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { menuOpen = false; onEdit() }
            DesktopMenuItem(if (focused) "返回全部项目" else "聚焦此项目") { menuOpen = false; onFocus() }
            DesktopMenuDivider()
            DesktopMenuItem("高优先级", color = Pal.priorityHigh) { menuOpen = false; onChangePriority(3L) }
            DesktopMenuItem("中优先级", color = Pal.priorityMid) { menuOpen = false; onChangePriority(2L) }
            DesktopMenuItem("低优先级", color = Pal.priorityLow) { menuOpen = false; onChangePriority(0L) }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
        }
    }
}

@Composable
private fun GraphSubtaskCard(
    dark: Boolean,
    subNode: SubtaskNode,
    collapsed: Boolean,
    onHoverChange: (Boolean) -> Unit,
    onToggle: () -> Unit,
    onToggleCollapse: () -> Unit,
    onStartAddChild: () -> Unit,
    onChangePriority: (Long) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sub = subNode.sub
    val done = sub.done != 0L
    val accent = Pal.priorityRing(sub.priority, dark)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current

    LaunchedEffect(hovered) { onHoverChange(hovered) }

    Box(modifier) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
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
            border = BorderStroke(
                1.dp,
                if (hovered) accent.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f),
            ),
        ) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(3.dp).height(54.dp).background(accent.copy(alpha = if (done) 0.35f else 0.85f)))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).fillMaxSize().clickable { onToggle() }.padding(horizontal = 8.dp),
                ) {
                    Box(
                        Modifier.size(16.dp)
                            .background(if (done) accent else Color.Transparent, CircleShape)
                            .border(1.5.dp, if (done) accent else accent.copy(alpha = 0.85f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(10.dp), tint = Color.White)
                    }
                    Spacer(Modifier.width(7.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            sub.title,
                            fontSize = 12.5.sp,
                            textDecoration = if (done) TextDecoration.LineThrough else null,
                            color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(
                                Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(accent.copy(alpha = if (dark) 0.2f else 0.12f))
                                    .padding(horizontal = 4.dp),
                            ) {
                                Text(Pal.priorityLabel(sub.priority), fontSize = 9.5.sp, fontWeight = FontWeight.Medium, color = accent)
                            }
                            if (subNode.descendantCount > 0) {
                                Text(
                                    "${subNode.doneDescendantCount}/${subNode.descendantCount}",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                    }
                    if (hovered) {
                        DesktopTooltip("添加下级子任务") {
                            IconButton(onClick = onStartAddChild, modifier = Modifier.size(20.dp)) {
                                Icon(Icons.Filled.Add, "添加下级", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (subNode.children.isNotEmpty()) {
                        Spacer(Modifier.width(2.dp))
                        Box(
                            Modifier.size(18.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = if (dark) 0.24f else 0.13f))
                                .clickable { onToggleCollapse() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (collapsed) "＋" else "－",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent,
                            )
                        }
                    }
                }
            }
        }

        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; onToggle() }
            DesktopMenuItem("添加下级子任务", Icons.Filled.Add) { menuOpen = false; onStartAddChild() }
            DesktopMenuDivider()
            DesktopMenuItem("高优先级", color = Pal.priorityHigh) { menuOpen = false; onChangePriority(3L) }
            DesktopMenuItem("中优先级", color = Pal.priorityMid) { menuOpen = false; onChangePriority(2L) }
            DesktopMenuItem("低优先级", color = Pal.priorityLow) { menuOpen = false; onChangePriority(0L) }
            DesktopMenuDivider()
            DesktopMenuItem("删除子任务", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
        }
    }
}

@Composable
private fun GraphAddSubtaskCard(
    editing: Boolean,
    text: String,
    label: String,
    onStart: () -> Unit,
    onTextChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(editing) {
        if (editing) runCatching { focus.requestFocus() }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
    ) {
        if (editing) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                            onSubmit(); true
                        } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                            onCancel(); true
                        } else false
                    },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) Text("子任务名称，回车确认", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            inner()
                        }
                    },
                )
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize().clickable { onStart() }.padding(horizontal = 10.dp),
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text(label, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
