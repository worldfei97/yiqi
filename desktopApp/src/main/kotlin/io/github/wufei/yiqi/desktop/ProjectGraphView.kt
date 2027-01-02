@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime

enum class GraphNodeKind { ROOT, PROJECT, SUBTASK, ADD_SUBTASK, PROJECT_GROUP, TASK }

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
    val projectId: Long? = null,
    val taskId: Long? = null,
    val accentColor: Long? = null,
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
 * 判断 dp 坐标矩形（经 pan/scale 变换到屏幕像素后）是否与视口相交（含 180dp 缓冲带）。
 * 纯函数，便于单测验证视口裁剪；大项目只 compose 视口附近节点，避免全量渲染冻结。
 */
fun isRectVisibleInViewport(
    xDp: Float,
    yDp: Float,
    wDp: Float,
    hDp: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    panX: Float,
    panY: Float,
    scale: Float,
    densityPxPerDp: Float,
    marginDp: Float = 180f,
): Boolean {
    if (wDp <= 0f || hDp <= 0f) return false
    val left = panX + xDp * densityPxPerDp * scale
    val top = panY + yDp * densityPxPerDp * scale
    val right = left + wDp * densityPxPerDp * scale
    val bottom = top + hDp * densityPxPerDp * scale
    val marginPx = marginDp * densityPxPerDp
    return right >= -marginPx && left <= viewportWidthPx + marginPx &&
        bottom >= -marginPx && top <= viewportHeightPx + marginPx
}

internal fun isEdgeVisibleInViewport(
    edge: GraphEdge,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    panX: Float,
    panY: Float,
    scale: Float,
    densityPxPerDp: Float,
    marginDp: Float = 180f,
): Boolean {
    val minX = minOf(edge.x1, edge.cx1, edge.cx2, edge.x2)
    val maxX = maxOf(edge.x1, edge.cx1, edge.cx2, edge.x2)
    val minY = minOf(edge.y1, edge.cy1, edge.cy2, edge.y2)
    val maxY = maxOf(edge.y1, edge.cy1, edge.cy2, edge.y2)
    return isRectVisibleInViewport(
        minX, minY, (maxX - minX).coerceAtLeast(1f), (maxY - minY).coerceAtLeast(1f),
        viewportWidthPx, viewportHeightPx, panX, panY, scale, densityPxPerDp, marginDp,
    )
}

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
    const val TASK_H = 64f
    const val ADD_W = 180f
    const val ADD_H = 36f
    const val H_GAP = 76f
    const val SUB_V_GAP = 12f
    const val BRANCH_V_GAP = 24f
    const val PAD = 40f

    private class SubMeasureFrame(
        val node: SubtaskNode,
        val showAdd: Boolean,
        val visibleChildren: List<SubtaskNode>,
        val hasVisibleChildren: Boolean,
        var nextIndex: Int = 0,
        val childBlocks: ArrayList<Float> = ArrayList(),
    )

    private sealed interface PlaceItem {
        class Sub(
            val taskId: Long,
            val taskDone: Boolean,
            val parentNode: GraphNode,
            val sNode: SubtaskNode,
            val boxTopY: Float,
            val x: Float,
        ) : PlaceItem

        class Add(
            val parentNode: GraphNode,
            val projectTaskId: Long,
            val parentSubId: Long,
            val priority: Long,
            val completed: Boolean,
            val x: Float,
            val y: Float,
        ) : PlaceItem
    }

    private class HierarchyConvertFrame(
        val node: SubtaskNode,
        val hNode: HierarchyNode,
        val children: List<SubtaskNode>,
        val pendingAdd: Boolean,
        var nextChildIndex: Int = 0,
    )

    private class HierarchyMeasureFrame(
        val node: HierarchyNode,
        var nextChildIndex: Int = 0,
        val childHeights: ArrayList<Float> = ArrayList(),
    )

    private class HierarchyPlaceFrame(
        val node: HierarchyNode,
        val parent: GraphNode?,
        val depth: Int,
        val boxTop: Float,
    )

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

        fun measureSub(root: SubtaskNode): Float {
            fun newFrame(node: SubtaskNode): SubMeasureFrame {
                val nodeId = "s-${node.sub._id}"
                val collapsed = nodeId in collapsedNodeIds
                val showAdd = addingUnderNodeId == nodeId
                val hasVisibleChildren = (!collapsed && node.children.isNotEmpty()) || showAdd
                val visibleChildren = if (!collapsed && node.children.isNotEmpty()) node.children else emptyList()
                return SubMeasureFrame(node, showAdd, visibleChildren, hasVisibleChildren)
            }
            // 严格迭代式后序测量
            val stack = ArrayDeque<SubMeasureFrame>()
            stack.addLast(newFrame(root))
            while (stack.isNotEmpty()) {
                val top = stack.last()
                if (!top.hasVisibleChildren) {
                    subHeights[top.node.sub._id] = SUB_H
                    stack.removeLast()
                    if (stack.isNotEmpty()) stack.last().childBlocks += SUB_H
                    continue
                }
                if (top.nextIndex < top.visibleChildren.size) {
                    val child = top.visibleChildren[top.nextIndex++]
                    stack.addLast(newFrame(child))
                } else {
                    if (top.showAdd) top.childBlocks += ADD_H
                    val childrenSpan = top.childBlocks.sum() + (top.childBlocks.size - 1).coerceAtLeast(0) * SUB_V_GAP
                    val h = max(SUB_H, childrenSpan)
                    subHeights[top.node.sub._id] = h
                    stack.removeLast()
                    if (stack.isNotEmpty()) stack.last().childBlocks += h
                }
            }
            return subHeights[root.sub._id] ?: SUB_H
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
            // 严格迭代式前序放置（显式 ArrayDeque 栈）
            val stack = ArrayDeque<PlaceItem>()
            stack.addLast(PlaceItem.Sub(taskId, taskDone, parentNode, sNode, boxTopY, x))
            while (stack.isNotEmpty()) {
                when (val item = stack.removeLast()) {
                    is PlaceItem.Sub -> {
                        val s = item.sNode
                        val boxH = subHeights[s.sub._id] ?: SUB_H
                        val subY = item.boxTopY + (boxH - SUB_H) / 2f
                        val id = "s-${s.sub._id}"
                        val gNode = GraphNode(
                            id = id,
                            kind = GraphNodeKind.SUBTASK,
                            x = item.x,
                            y = subY,
                            width = SUB_W,
                            height = SUB_H,
                            projectTaskId = item.taskId,
                            subId = s.sub._id,
                            parentSubId = s.sub.parent_id,
                        )
                        nodes += gNode
                        maxRight = max(maxRight, gNode.x + gNode.width)
                        edges += makeEdge(
                            from = item.parentNode,
                            to = gNode,
                            projectTaskId = item.taskId,
                            priority = s.sub.priority,
                            completed = item.taskDone || s.sub.done != 0L,
                        )

                        val collapsed = id in collapsedNodeIds
                        val showAdd = addingUnderNodeId == id
                        val visibleChildren = if (!collapsed) s.children else emptyList()
                        if (visibleChildren.isNotEmpty() || showAdd) {
                            val childHeights = visibleChildren.map { subHeights[it.sub._id] ?: SUB_H } +
                                (if (showAdd) listOf(ADD_H) else emptyList())
                            val childrenSpan = childHeights.sum() +
                                (childHeights.size - 1).coerceAtLeast(0) * SUB_V_GAP
                            var childTopY = item.boxTopY + (boxH - childrenSpan) / 2f
                            val childX = item.x + SUB_W + H_GAP
                            val childItems = ArrayList<PlaceItem.Sub>(visibleChildren.size)
                            visibleChildren.forEachIndexed { cIdx, child ->
                                val ch = childHeights[cIdx]
                                childItems += PlaceItem.Sub(item.taskId, item.taskDone, gNode, child, childTopY, childX)
                                childTopY += ch + SUB_V_GAP
                            }
                            if (showAdd) {
                                stack.addLast(
                                    PlaceItem.Add(
                                        parentNode = gNode,
                                        projectTaskId = item.taskId,
                                        parentSubId = s.sub._id,
                                        priority = s.sub.priority,
                                        completed = item.taskDone || s.sub.done != 0L,
                                        x = childX,
                                        y = childTopY,
                                    ),
                                )
                            }
                            for (i in childItems.indices.reversed()) stack.addLast(childItems[i])
                        }
                    }
                    is PlaceItem.Add -> {
                        val addNode = GraphNode(
                            id = "add-${item.parentNode.id}",
                            kind = GraphNodeKind.ADD_SUBTASK,
                            x = item.x,
                            y = item.y,
                            width = ADD_W,
                            height = ADD_H,
                            projectTaskId = item.projectTaskId,
                            parentSubId = item.parentSubId,
                        )
                        nodes += addNode
                        maxRight = max(maxRight, addNode.x + addNode.width)
                        edges += makeEdge(
                            from = item.parentNode,
                            to = addNode,
                            projectTaskId = item.projectTaskId,
                            priority = item.priority,
                            completed = item.completed,
                        )
                    }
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

    private data class HierarchyNode(
        val id: String,
        val kind: GraphNodeKind,
        val width: Float,
        val height: Float,
        val projectTaskId: Long? = null,
        val subId: Long? = null,
        val parentSubId: Long? = null,
        val projectId: Long? = null,
        val taskId: Long? = null,
        val accentColor: Long? = null,
        val priority: Long = 0L,
        val completed: Boolean = false,
        val children: MutableList<HierarchyNode> = ArrayList(),
    )

    /**
     * 显式多项目真实 4 层连接图布局：`项目(PROJECT_GROUP) → 待办(TASK) → 子任务(SUBTASK) → 下级子任务`。
     * - [focusedProjectId] != null：单项目详情，以该项目为起点卡片展开名下全部主任务（已排期 + 待排期）；
     * - [focusedProjectId] == null：总览，`ROOT(全部项目) → PROJECT_GROUP → TASK → SUBTASK`；
     * - 保证所有坐标非负、节点零重叠、连线精确贴合父节点右边中点与子节点左边中点。
     */
    fun computeForProjects(
        projects: List<DesktopProjectSummary>,
        collapsedNodeIds: Set<String>,
        focusedProjectId: Long?,
        addingUnderNodeId: String? = null,
    ): GraphLayoutResult {
        if (projects.isEmpty()) return GraphLayoutResult(emptyList(), emptyList(), 0f, 0f)
        val focused = focusedProjectId?.let { id -> projects.firstOrNull { it.summary.project._id == id } }
        if (focusedProjectId != null && focused == null) {
            return GraphLayoutResult(emptyList(), emptyList(), 0f, 0f)
        }
        val visibleProjects = if (focused != null) listOf(focused) else projects
        val roots = ArrayList<HierarchyNode>()

        val rootNode = if (focused == null) {
            HierarchyNode(id = "root", kind = GraphNodeKind.ROOT, width = ROOT_W, height = ROOT_H)
        } else null

        fun buildSubNodes(taskId: Long, subs: List<Subs>): List<HierarchyNode> {
            fun makeHNode(node: SubtaskNode): HierarchyNode {
                val subId = node.sub._id
                return HierarchyNode(
                    id = "s-$subId",
                    kind = GraphNodeKind.SUBTASK,
                    width = SUB_W,
                    height = SUB_H,
                    projectTaskId = taskId,
                    subId = subId,
                    parentSubId = node.sub.parent_id,
                    taskId = taskId,
                    accentColor = null,
                    priority = node.sub.priority,
                    completed = node.sub.done != 0L,
                )
            }
            val roots = ProjectTaskModel.buildSubTree(subs)
            val out = ArrayList<HierarchyNode>(roots.size)
            for (root in roots) {
                val rootH = makeHNode(root)
                out += rootH
                fun frameFor(node: SubtaskNode, hNode: HierarchyNode): HierarchyConvertFrame {
                    val id = "s-${node.sub._id}"
                    val expanded = id !in collapsedNodeIds
                    return HierarchyConvertFrame(
                        node = node,
                        hNode = hNode,
                        children = if (expanded) node.children else emptyList(),
                        pendingAdd = expanded && addingUnderNodeId == id,
                    )
                }
                // 严格迭代式转换（显式栈），保持原有子节点与「+ 添加子任务」顺序
                val stack = ArrayDeque<HierarchyConvertFrame>()
                stack.addLast(frameFor(root, rootH))
                while (stack.isNotEmpty()) {
                    val top = stack.last()
                    if (top.nextChildIndex < top.children.size) {
                        val child = top.children[top.nextChildIndex++]
                        val childH = makeHNode(child)
                        top.hNode.children += childH
                        stack.addLast(frameFor(child, childH))
                    } else {
                        if (top.pendingAdd) {
                            val subId = top.node.sub._id
                            val id = "s-$subId"
                            top.hNode.children += HierarchyNode(
                                id = "add-$id",
                                kind = GraphNodeKind.ADD_SUBTASK,
                                width = ADD_W,
                                height = ADD_H,
                                projectTaskId = taskId,
                                parentSubId = subId,
                                taskId = taskId,
                                priority = top.node.sub.priority,
                                completed = top.node.sub.done != 0L,
                            )
                        }
                        stack.removeLast()
                    }
                }
            }
            return out
        }

        visibleProjects.forEach { p ->
            val project = p.summary.project
            val pNodeId = "proj-${project._id}"
            val projectNode = HierarchyNode(
                id = pNodeId,
                kind = GraphNodeKind.PROJECT_GROUP,
                width = PROJECT_W,
                height = PROJECT_H,
                projectId = project._id,
                accentColor = project.color,
                priority = 0L,
                completed = project.status == 1L,
            )
            val projectExpanded = focused != null || pNodeId !in collapsedNodeIds
            if (projectExpanded) {
                p.allTasks.forEach { ms ->
                    val t = ms.task
                    val taskId = t._id
                    val taskNodeId = "task-$taskId"
                    val taskNode = HierarchyNode(
                        id = taskNodeId,
                        kind = GraphNodeKind.TASK,
                        width = SUB_W,
                        height = TASK_H,
                        projectTaskId = taskId,
                        projectId = project._id,
                        taskId = taskId,
                        accentColor = project.color,
                        priority = t.priority,
                        completed = t.done != 0L,
                    )
                    if (taskNodeId !in collapsedNodeIds) {
                        taskNode.children += buildSubNodes(taskId, p.subsByTask[taskId].orEmpty())
                        if (addingUnderNodeId == taskNodeId) {
                            taskNode.children += HierarchyNode(
                                id = "add-$taskNodeId",
                                kind = GraphNodeKind.ADD_SUBTASK,
                                width = ADD_W,
                                height = ADD_H,
                                projectTaskId = taskId,
                                parentSubId = null,
                                projectId = project._id,
                                taskId = taskId,
                                priority = t.priority,
                                completed = t.done != 0L,
                            )
                        }
                    }
                    projectNode.children += taskNode
                }
            }
            if (rootNode != null) rootNode.children += projectNode else roots += projectNode
        }
        if (rootNode != null) roots += rootNode

        val maxWidthByDepth = HashMap<Int, Float>()
        // 严格迭代式按深度收集最大列宽
        val widthStack = ArrayDeque<Pair<HierarchyNode, Int>>()
        for (i in roots.indices.reversed()) widthStack.addLast(roots[i] to 0)
        while (widthStack.isNotEmpty()) {
            val (node, depth) = widthStack.removeLast()
            maxWidthByDepth[depth] = max(maxWidthByDepth[depth] ?: 0f, node.width)
            for (i in node.children.indices.reversed()) widthStack.addLast(node.children[i] to (depth + 1))
        }
        val maxDepth = maxWidthByDepth.keys.maxOrNull() ?: 0
        val columnX = FloatArray(maxDepth + 1)
        columnX[0] = PAD
        for (d in 1..maxDepth) {
            columnX[d] = columnX[d - 1] + (maxWidthByDepth[d - 1] ?: 0f) + H_GAP
        }

        val subtreeHeights = HashMap<String, Float>()
        fun measure(root: HierarchyNode): Float {
            // 严格迭代式后序测量
            val stack = ArrayDeque<HierarchyMeasureFrame>()
            stack.addLast(HierarchyMeasureFrame(root))
            while (stack.isNotEmpty()) {
                val top = stack.last()
                if (top.nextChildIndex < top.node.children.size) {
                    val child = top.node.children[top.nextChildIndex++]
                    stack.addLast(HierarchyMeasureFrame(child))
                } else {
                    val childHeights = top.childHeights
                    val childrenSpan = if (childHeights.isEmpty()) 0f else {
                        childHeights.sum() + (childHeights.size - 1) * SUB_V_GAP
                    }
                    val h = max(top.node.height, childrenSpan)
                    subtreeHeights[top.node.id] = h
                    stack.removeLast()
                    if (stack.isNotEmpty()) stack.last().childHeights += h
                }
            }
            return subtreeHeights[root.id] ?: root.height
        }
        val forestHeights = roots.map { measure(it) }
        val totalH = if (forestHeights.isEmpty()) 0f else {
            forestHeights.sum() + (forestHeights.size - 1) * BRANCH_V_GAP
        }

        val nodes = ArrayList<GraphNode>()
        val edges = ArrayList<GraphEdge>()
        var maxRight = 0f

        fun place(root: HierarchyNode, rootParent: GraphNode?, rootDepth: Int, rootBoxTop: Float) {
            // 严格迭代式前序放置
            val stack = ArrayDeque<HierarchyPlaceFrame>()
            stack.addLast(HierarchyPlaceFrame(root, rootParent, rootDepth, rootBoxTop))
            while (stack.isNotEmpty()) {
                val item = stack.removeLast()
                val node = item.node
                val boxH = subtreeHeights[node.id] ?: node.height
                val x = columnX[item.depth]
                val y = item.boxTop + (boxH - node.height) / 2f
                val gNode = GraphNode(
                    id = node.id,
                    kind = node.kind,
                    x = x,
                    y = y,
                    width = node.width,
                    height = node.height,
                    projectTaskId = node.projectTaskId,
                    subId = node.subId,
                    parentSubId = node.parentSubId,
                    projectId = node.projectId,
                    taskId = node.taskId,
                    accentColor = node.accentColor,
                )
                nodes += gNode
                maxRight = max(maxRight, gNode.x + gNode.width)
                if (item.parent != null) {
                    edges += makeEdge(
                        from = item.parent,
                        to = gNode,
                        projectTaskId = node.projectTaskId ?: 0L,
                        priority = node.priority,
                        completed = node.completed,
                    )
                }
                if (node.children.isNotEmpty()) {
                    val childHeights = node.children.map { subtreeHeights[it.id] ?: it.height }
                    val childrenSpan = childHeights.sum() + (childHeights.size - 1) * SUB_V_GAP
                    var childTop = item.boxTop + (boxH - childrenSpan) / 2f
                    val childFrames = ArrayList<HierarchyPlaceFrame>(node.children.size)
                    node.children.forEachIndexed { idx, child ->
                        val ch = childHeights[idx]
                        childFrames += HierarchyPlaceFrame(child, gNode, item.depth + 1, childTop)
                        childTop += ch + SUB_V_GAP
                    }
                    for (i in childFrames.indices.reversed()) stack.addLast(childFrames[i])
                }
            }
        }

        var cursorY = PAD
        roots.forEachIndexed { idx, root ->
            val h = forestHeights[idx]
            place(root, null, 0, cursorY)
            cursorY += h + BRANCH_V_GAP
        }
        val canvasHeight = max(totalH + PAD * 2f, (nodes.maxOfOrNull { it.y + it.height } ?: 0f) + PAD)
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
        val queue = ArrayDeque<SubtaskNode>()
        items.forEach { item -> item.subTree.forEach { queue.addLast(it) } }
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            map[n.sub._id] = n
            n.children.forEach { queue.addLast(it) }
        }
        map
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var hoveredProjectId by remember { mutableStateOf<Long?>(null) }

    val dotColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.35f else 0.55f)
    val highColor = Pal.priorityColor(3L, dark)
    val midColor = Pal.priorityColor(2L, dark)
    val lowColor = Pal.priorityColor(0L, dark)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(DesignTokens.panel),
        color = Pal.graphCanvasColor(dark),
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(DesignTokens.panel))) {
            val viewW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val viewH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val cwPx = with(density) { layout.canvasWidth.dp.toPx() }
            val chPx = with(density) { layout.canvasHeight.dp.toPx() }

            fun fitReadable() {
                val fit = GraphViewportPolicy.fit(
                    cwPx, chPx, viewW, viewH, density.density,
                    minScale = 0.72f, maxScale = 1.08f, readableClamp = true,
                )
                scale = fit.scale
                panX = fit.panX
                panY = fit.panY
            }

            fun fitEntireGraph() {
                val fit = GraphViewportPolicy.fit(
                    cwPx, chPx, viewW, viewH, density.density,
                    minScale = 0.25f, maxScale = 1.08f, readableClamp = false,
                )
                scale = fit.scale
                panX = fit.panX
                panY = fit.panY
            }

            LaunchedEffect(focusedTaskId, items.isEmpty()) {
                fitReadable()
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
                                        val nextScale = (scale * factor).coerceIn(0.25f, 1.45f)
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
                    val step = (24.dp.toPx() * scale).coerceAtLeast(18f)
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
                            if (!isEdgeVisibleInViewport(edge, viewW, viewH, panX, panY, scale, density.density)) return@forEach
                            val baseColor = when (edge.priority) {
                                3L -> highColor
                                2L -> midColor
                                else -> lowColor
                            }
                            val highlighted = hoveredProjectId == edge.projectTaskId
                            val strokeColor = if (edge.completed) {
                                Pal.successColor(dark).copy(alpha = if (highlighted) 0.95f else 0.55f)
                            } else {
                                baseColor.copy(
                                    alpha = when {
                                        highlighted -> 0.95f
                                        else -> 0.65f
                                    },
                                )
                            }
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
                        if (!isRectVisibleInViewport(node.x, node.y, node.width, node.height, viewW, viewH, panX, panY, scale, density.density)) return@forEach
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
                            else -> Unit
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
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).horizontalScroll(rememberScrollState()),
                    ) {
                        TextButton(
                            enabled = focusedTaskId != null,
                            onClick = {
                                val targetNode = layout.nodes.firstOrNull { it.projectTaskId == focusedTaskId && it.kind == GraphNodeKind.PROJECT }
                                if (targetNode != null) {
                                    val nextScale = scale.coerceAtLeast(0.9f).coerceIn(0.25f, 1.45f)
                                    scale = nextScale
                                    val cxPx = with(density) { (targetNode.x + targetNode.width / 2f).dp.toPx() } * nextScale
                                    val cyPx = with(density) { (targetNode.y + targetNode.height / 2f).dp.toPx() } * nextScale
                                    val fp = GraphViewportPolicy.focusPan(viewW, viewH, density.density, cxPx, cyPx)
                                    panX = fp.first
                                    panY = fp.second
                                }
                            },
                        ) { Text("聚焦选中", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                        TextButton(onClick = {
                            val nextScale = (scale - 0.12f).coerceIn(0.25f, 1.45f)
                            val ratio = nextScale / scale
                            val cx = viewW / 2f
                            val cy = viewH / 2f
                            panX = cx - (cx - panX) * ratio
                            panY = cy - (cy - panY) * ratio
                            scale = nextScale
                        }) { Text("−", fontSize = 14.sp) }
                        TextButton(onClick = {
                            val ratio = 1f / scale
                            val cx = viewW / 2f
                            val cy = viewH / 2f
                            panX = cx - (cx - panX) * ratio
                            panY = cy - (cy - panY) * ratio
                            scale = 1f
                        }) { Text("${(scale * 100).roundToInt()}%", fontSize = 12.sp) }
                        TextButton(onClick = {
                            val nextScale = (scale + 0.12f).coerceIn(0.25f, 1.45f)
                            val ratio = nextScale / scale
                            val cx = viewW / 2f
                            val cy = viewH / 2f
                            panX = cx - (cx - panX) * ratio
                            panY = cy - (cy - panY) * ratio
                            scale = nextScale
                        }) { Text("+", fontSize = 14.sp) }
                        TextButton(onClick = { fitEntireGraph() }) { Text("适应全图", fontSize = 12.sp) }
                        TextButton(onClick = onExpandAll) { Text("全部展开", fontSize = 12.sp) }
                        TextButton(onClick = onCollapseAll) { Text("全部折叠", fontSize = 12.sp) }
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
                fontSize = 12.sp,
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
            shape = RoundedCornerShape(DesignTokens.panel),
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
                                .background(if (done) Pal.successColor(dark) else Color.Transparent, CircleShape)
                                .border(2.dp, if (done) Pal.successColor(dark) else accent, CircleShape)
                                .clickable { onToggleDone() },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (done) Icon(Icons.Filled.Check, null, Modifier.size(12.dp), tint = Pal.onAccent(Pal.successColor(dark)))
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
                            GraphExpandToggleButton(
                                expanded = expanded,
                                size = 20.dp,
                                backgroundColor = accent.copy(alpha = if (dark) 0.25f else 0.14f),
                                symbolColor = accent,
                                onClick = onToggleExpand,
                            )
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
                            Text(Pal.priorityLabel(task.priority), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = accent)
                        }
                        Text(
                            "子任务 ${item.doneSubs}/${item.totalSubs}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                        )
                        Spacer(Modifier.weight(1f))
                        if (item.overdue) {
                            Text("已逾期", fontSize = 12.sp, color = Pal.dangerColor(dark), fontWeight = FontWeight.Medium)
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
            DesktopMenuItem("高优先级", color = Pal.priorityColor(3L, dark)) { menuOpen = false; onChangePriority(3L) }
            DesktopMenuItem("中优先级", color = Pal.priorityColor(2L, dark)) { menuOpen = false; onChangePriority(2L) }
            DesktopMenuItem("低优先级", color = Pal.priorityColor(0L, dark)) { menuOpen = false; onChangePriority(0L) }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
        }
    }
}

@Composable
private fun GraphSubtaskCard(
    dark: Boolean,
    subNode: SubtaskNode,
    collapsed: Boolean,
    highlighted: Boolean = false,
    onHoverChange: (Boolean) -> Unit,
    onToggle: () -> Unit,
    onToggleCollapse: () -> Unit,
    onStartAddChild: () -> Unit,
    onChangePriority: (Long) -> Unit,
    onDelete: () -> Unit,
    onPromote: (() -> Unit)? = null,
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
            shape = RoundedCornerShape(DesignTokens.card),
            color = if (highlighted) accent.copy(alpha = if (dark) 0.18f else 0.1f) else if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            border = if (highlighted) BorderStroke(2.dp, accent) else BorderStroke(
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
                            .background(if (done) Pal.successColor(dark) else Color.Transparent, CircleShape)
                            .border(1.5.dp, if (done) Pal.successColor(dark) else accent.copy(alpha = 0.85f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Icon(Icons.Filled.Check, null, Modifier.size(10.dp), tint = Pal.onAccent(Pal.successColor(dark)))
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
                                Text(Pal.priorityLabel(sub.priority), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = accent)
                            }
                            if (subNode.descendantCount > 0) {
                                Text(
                                    "${subNode.doneDescendantCount}/${subNode.descendantCount}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                    }
                    if (subNode.children.isNotEmpty()) {
                        Spacer(Modifier.width(2.dp))
                        GraphExpandToggleButton(
                            expanded = !collapsed,
                            size = 18.dp,
                            backgroundColor = accent.copy(alpha = if (dark) 0.24f else 0.13f),
                            symbolColor = accent,
                            onClick = onToggleCollapse,
                        )
                    }
                }
            }
        }

        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; onToggle() }
            DesktopMenuItem("添加下级子任务", Icons.Filled.Add) { menuOpen = false; onStartAddChild() }
            if (onPromote != null) {
                DesktopMenuItem("提升为独立待办", Icons.Filled.Share) { menuOpen = false; onPromote() }
            }
            DesktopMenuDivider()
            DesktopMenuItem("高优先级", color = Pal.priorityColor(3L, dark)) { menuOpen = false; onChangePriority(3L) }
            DesktopMenuItem("中优先级", color = Pal.priorityColor(2L, dark)) { menuOpen = false; onChangePriority(2L) }
            DesktopMenuItem("低优先级", color = Pal.priorityColor(0L, dark)) { menuOpen = false; onChangePriority(0L) }
            DesktopMenuDivider()
            DesktopMenuItem("删除子任务", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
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
    val submitThrottle = remember { SubmitThrottle(260L) }
    var tfv by remember(editing) { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    LaunchedEffect(text) {
        if (tfv.text != text) tfv = TextFieldValue(text, TextRange(text.length))
    }
    LaunchedEffect(editing) {
        if (editing) runCatching { focus.requestFocus() }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(DesignTokens.button),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
    ) {
        if (editing) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            ) {
                BasicTextField(
                    value = tfv,
                    onValueChange = {
                        tfv = it
                        onTextChange(it.text)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.shouldCommitOnEnter(tfv.composition)) {
                            if (submitThrottle.tryAcquire(tfv.text, System.currentTimeMillis())) onSubmit()
                            true
                        } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape && !ev.imeComposing(tfv.composition)) {
                            onCancel(); true
                        } else false
                    }.trackTextFocus(),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (tfv.text.isEmpty()) Text("子任务名称，回车确认", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            inner()
                        }
                    },
                )
                IconButton(onClick = onCancel, modifier = Modifier.size(20.dp)) {
                    Icon(Icons.Filled.Close, "取消", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize().clickable { onStart() }.padding(horizontal = 10.dp),
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun ProjectHierarchyGraphCanvas(
    dark: Boolean,
    projects: List<DesktopProjectSummary>,
    collapsedNodeIds: Set<String>,
    focusedProjectId: Long?,
    onSelectProject: (Long?) -> Unit,
    onToggleNodeCollapse: (String) -> Unit,
    onExpandAll: () -> Unit,
    onCollapseAll: () -> Unit,
    onToggleTaskDone: (Tasks) -> Unit,
    onEditTask: (Long) -> Unit,
    onChangeTaskPriority: (Tasks, Long) -> Unit,
    onDeleteTask: (Tasks) -> Unit,
    onToggleSubDone: (Subs) -> Unit,
    onChangeSubPriority: (Subs, Long) -> Unit,
    onAddSubtask: (taskId: Long, parentSubId: Long?, title: String) -> Unit,
    onDeleteSubtask: (Subs) -> Unit,
    onPromoteSubtask: (Subs, Tasks) -> Unit = { _, _ -> },
    onAddMainTask: (Long) -> Unit = {},
    onShareTask: (Tasks) -> Unit = {},
    selectedTaskId: Long? = null,
    focusedTaskId: Long? = null,
    onFocusTask: (Long?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var addingUnderNodeId by remember { mutableStateOf<String?>(null) }
    var addingText by remember { mutableStateOf("") }
    val layout = remember(projects, collapsedNodeIds, focusedProjectId, addingUnderNodeId) {
        ProjectGraphLayout.computeForProjects(projects, collapsedNodeIds, focusedProjectId, addingUnderNodeId)
    }
    val taskById = remember(projects) {
        val map = HashMap<Long, Tasks>()
        projects.forEach { p -> p.allTasks.forEach { map[it.task._id] = it.task } }
        map
    }
    val subNodeById = remember(projects) {
        val map = HashMap<Long, SubtaskNode>()
        val queue = ArrayDeque<SubtaskNode>()
        projects.forEach { p ->
            p.allTasks.forEach { ms ->
                ProjectTaskModel.buildSubTree(p.subsByTask[ms.task._id].orEmpty())
                    .forEach { queue.addLast(it) }
            }
        }
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            map[n.sub._id] = n
            n.children.forEach { queue.addLast(it) }
        }
        map
    }
    val projectById = remember(projects) { projects.associateBy { it.summary.project._id } }
    val taskHasSubs = remember(projects) {
        buildSet {
            projects.forEach { p ->
                p.subsByTask.forEach { (tid, list) ->
                    if (list.isNotEmpty()) add(tid)
                }
            }
        }
    }

    LaunchedEffect(focusedProjectId) {
        addingUnderNodeId = null
        addingText = ""
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var hoveredTaskId by remember { mutableStateOf<Long?>(null) }

    val dotColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.35f else 0.55f)
    val highColor = Pal.priorityColor(3L, dark)
    val midColor = Pal.priorityColor(2L, dark)
    val lowColor = Pal.priorityColor(0L, dark)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(DesignTokens.panel),
        color = Pal.graphCanvasColor(dark),
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(DesignTokens.panel))) {
            val viewW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val viewH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val cwPx = with(density) { layout.canvasWidth.dp.toPx() }
            val chPx = with(density) { layout.canvasHeight.dp.toPx() }

            fun fitReadable() {
                val fit = GraphViewportPolicy.fit(
                    cwPx, chPx, viewW, viewH, density.density,
                    minScale = 0.72f, maxScale = 1.08f, readableClamp = true,
                )
                scale = fit.scale
                panX = fit.panX
                panY = fit.panY
            }
            fun fitEntireGraph() {
                val fit = GraphViewportPolicy.fit(
                    cwPx, chPx, viewW, viewH, density.density,
                    minScale = 0.25f, maxScale = 1.08f, readableClamp = false,
                )
                scale = fit.scale
                panX = fit.panX
                panY = fit.panY
            }
            var initialFitDone by remember(focusedProjectId, projects.isEmpty()) { mutableStateOf(false) }
            LaunchedEffect(focusedProjectId, projects.isEmpty(), viewW, viewH) {
                if (!initialFitDone && viewW > 1f && viewH > 1f) {
                    fitReadable()
                    initialFitDone = true
                }
            }
            LaunchedEffect(focusedTaskId, initialFitDone, layout.nodes) {
                val fid = focusedTaskId ?: return@LaunchedEffect
                if (!initialFitDone || viewW <= 1f || viewH <= 1f) return@LaunchedEffect
                val node = layout.nodes.firstOrNull { it.id == "task-$fid" } ?: return@LaunchedEffect
                val cx = with(density) { (node.x + node.width / 2f).dp.toPx() }
                val cy = with(density) { (node.y + node.height / 2f).dp.toPx() }
                panX = viewW / 2f - cx * scale
                panY = viewH / 2f - cy * scale
            }

            Box(
                Modifier.fillMaxSize()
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
                                        val nextScale = (scale * factor).coerceIn(0.25f, 1.45f)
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
                    val step = (24.dp.toPx() * scale).coerceAtLeast(18f)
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
                    val reusableEdgePath = remember { Path() }
                    Canvas(Modifier.fillMaxSize()) {
                        layout.edges.forEach { edge ->
                            if (!isEdgeVisibleInViewport(edge, viewW, viewH, panX, panY, scale, density.density)) return@forEach
                            val baseColor = when (edge.priority) {
                                3L -> highColor
                                2L -> midColor
                                else -> lowColor
                            }
                            val highlighted = hoveredTaskId != null && hoveredTaskId == edge.projectTaskId
                            val strokeColor = if (edge.completed) {
                                Pal.successColor(dark).copy(alpha = if (highlighted) 0.95f else 0.55f)
                            } else {
                                baseColor.copy(
                                    alpha = when {
                                        highlighted -> 0.95f
                                        else -> 0.65f
                                    },
                                )
                            }
                            reusableEdgePath.reset()
                            reusableEdgePath.moveTo(edge.x1.dp.toPx(), edge.y1.dp.toPx())
                            reusableEdgePath.cubicTo(
                                edge.cx1.dp.toPx(), edge.cy1.dp.toPx(),
                                edge.cx2.dp.toPx(), edge.cy2.dp.toPx(),
                                edge.x2.dp.toPx(), edge.y2.dp.toPx(),
                            )
                            val dashed = edge.toId.startsWith("add-")
                            drawPath(
                                path = reusableEdgePath,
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
                        if (!isRectVisibleInViewport(node.x, node.y, node.width, node.height, viewW, viewH, panX, panY, scale, density.density)) return@forEach
                        androidx.compose.runtime.key(node.id) {
                        val offsetModifier = Modifier
                            .offset { IntOffset(node.x.dp.roundToPx(), node.y.dp.roundToPx()) }
                            .size(node.width.dp, node.height.dp)
                        when (node.kind) {
                            GraphNodeKind.ROOT -> {
                                val totalSubs = projects.sumOf { it.summary.totalSubs }
                                val doneSubs = projects.sumOf { it.summary.doneSubs }
                                val activeCount = projects.count { it.summary.project.status == 0L }
                                GraphRootCard(
                                    dark = dark,
                                    activeCount = activeCount,
                                    totalCount = projects.size,
                                    doneSubs = doneSubs,
                                    totalSubs = totalSubs,
                                    modifier = offsetModifier,
                                )
                            }
                            GraphNodeKind.PROJECT_GROUP -> {
                                val p = node.projectId?.let { projectById[it] } ?: return@forEach
                                val expanded = focusedProjectId != null || node.id !in collapsedNodeIds
                                HierarchyProjectCard(
                                    dark = dark,
                                    isFocused = focusedProjectId == p.summary.project._id,
                                    project = p,
                                    expanded = expanded,
                                    onHoverChange = { inside -> hoveredTaskId = if (inside) null else hoveredTaskId },
                                    onToggleExpand = { onToggleNodeCollapse(node.id) },
                                    onOpenProject = {
                                        if (focusedProjectId == null) onSelectProject(p.summary.project._id)
                                    },
                                    onAddMainTask = { onAddMainTask(p.summary.project._id) },
                                    modifier = offsetModifier,
                                )
                            }
                            GraphNodeKind.TASK -> {
                                val task = node.taskId?.let { taskById[it] } ?: return@forEach
                                val expanded = node.id !in collapsedNodeIds
                                HierarchyTaskCard(
                                    dark = dark,
                                    task = task,
                                    expanded = expanded,
                                    hasSubtasks = task._id in taskHasSubs,
                                    selected = selectedTaskId == task._id || focusedTaskId == task._id,
                                    accentColorLong = node.accentColor,
                                    onHoverChange = { inside ->
                                        hoveredTaskId = if (inside) task._id else if (hoveredTaskId == task._id) null else hoveredTaskId
                                    },
                                    onToggleDone = { onToggleTaskDone(task) },
                                    onEdit = { onEditTask(task._id) },
                                    onToggleExpand = {
                                        if (addingUnderNodeId == node.id) {
                                            addingUnderNodeId = null
                                            addingText = ""
                                        }
                                        onToggleNodeCollapse(node.id)
                                    },
                                    onStartAddSubtask = {
                                        if (node.id in collapsedNodeIds) onToggleNodeCollapse(node.id)
                                        addingUnderNodeId = node.id
                                        addingText = ""
                                    },
                                    onChangePriority = { p -> onChangeTaskPriority(task, p) },
                                    onShare = { onShareTask(task) },
                                    onDelete = { onDeleteTask(task) },
                                    modifier = offsetModifier,
                                )
                            }
                            GraphNodeKind.SUBTASK -> {
                                val sNode = node.subId?.let { subNodeById[it] } ?: return@forEach
                                val sub = sNode.sub
                                val ownerTask = node.taskId?.let { taskById[it] }
                                GraphSubtaskCard(
                                    dark = dark,
                                    subNode = sNode,
                                    collapsed = node.id in collapsedNodeIds,
                                    highlighted = node.projectTaskId != null &&
                                        (node.projectTaskId == selectedTaskId || node.projectTaskId == focusedTaskId),
                                    onHoverChange = { inside ->
                                        val tid = node.projectTaskId
                                        if (tid != null) {
                                            hoveredTaskId = if (inside) tid else if (hoveredTaskId == tid) null else hoveredTaskId
                                        }
                                    },
                                    onToggle = { onToggleSubDone(sub) },
                                    onToggleCollapse = {
                                        if (addingUnderNodeId == node.id) {
                                            addingUnderNodeId = null
                                            addingText = ""
                                        }
                                        onToggleNodeCollapse(node.id)
                                    },
                                    onStartAddChild = {
                                        if (node.id in collapsedNodeIds) onToggleNodeCollapse(node.id)
                                        addingUnderNodeId = node.id
                                        addingText = ""
                                    },
                                    onChangePriority = { p -> onChangeSubPriority(sub, p) },
                                    onDelete = { onDeleteSubtask(sub) },
                                    onPromote = ownerTask?.let { t -> { onPromoteSubtask(sub, t) } },
                                    modifier = offsetModifier,
                                )
                            }
                            GraphNodeKind.ADD_SUBTASK -> {
                                val pid = node.taskId ?: node.projectTaskId ?: return@forEach
                                val parentSubId = node.parentSubId
                                val targetOwnerNodeId = if (parentSubId != null) "s-$parentSubId" else "task-$pid"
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
                                        if (clean.isNotEmpty()) onAddSubtask(pid, parentSubId, clean)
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
                            else -> Unit
                        }
                        }
                    }
                }

                if (focusedProjectId != null) {
                    Surface(
                        shape = RoundedCornerShape(Pal.radiusCapsule),
                        color = Pal.cardColor(dark).copy(alpha = 0.96f),
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        shadowElevation = 2.dp,
                        modifier = Modifier.align(Alignment.TopStart).padding(14.dp),
                    ) {
                        TextButton(onClick = { onSelectProject(null) }) {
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
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).horizontalScroll(rememberScrollState()),
                    ) {
                        val focusTargetId = selectedTaskId ?: focusedTaskId
                        TextButton(
                            enabled = focusTargetId != null,
                            onClick = {
                                val targetNode = layout.nodes.firstOrNull {
                                    it.taskId == focusTargetId || (it.kind == GraphNodeKind.TASK && it.projectTaskId == focusTargetId)
                                }
                                if (targetNode != null) {
                                    val nextScale = scale.coerceAtLeast(0.9f).coerceIn(0.25f, 1.45f)
                                    scale = nextScale
                                    val cxPx = with(density) { (targetNode.x + targetNode.width / 2f).dp.toPx() } * nextScale
                                    val cyPx = with(density) { (targetNode.y + targetNode.height / 2f).dp.toPx() } * nextScale
                                    val fp = GraphViewportPolicy.focusPan(viewW, viewH, density.density, cxPx, cyPx)
                                    panX = fp.first
                                    panY = fp.second
                                }
                                onFocusTask(focusTargetId)
                            },
                        ) { Text("聚焦选中", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                        TextButton(onClick = {
                            val nextScale = (scale - 0.12f).coerceIn(0.25f, 1.45f)
                            val ratio = nextScale / scale
                            val cx = viewW / 2f
                            val cy = viewH / 2f
                            panX = cx - (cx - panX) * ratio
                            panY = cy - (cy - panY) * ratio
                            scale = nextScale
                        }) { Text("−", fontSize = 14.sp) }
                        TextButton(onClick = {
                            val ratio = 1f / scale
                            val cx = viewW / 2f
                            val cy = viewH / 2f
                            panX = cx - (cx - panX) * ratio
                            panY = cy - (cy - panY) * ratio
                            scale = 1f
                        }) { Text("${(scale * 100).roundToInt()}%", fontSize = 12.sp) }
                        TextButton(onClick = {
                            val nextScale = (scale + 0.12f).coerceIn(0.25f, 1.45f)
                            val ratio = nextScale / scale
                            val cx = viewW / 2f
                            val cy = viewH / 2f
                            panX = cx - (cx - panX) * ratio
                            panY = cy - (cy - panY) * ratio
                            scale = nextScale
                        }) { Text("+", fontSize = 14.sp) }
                        TextButton(onClick = { fitEntireGraph() }) { Text("适应全图", fontSize = 12.sp) }
                        TextButton(onClick = onExpandAll) { Text("全部展开", fontSize = 12.sp) }
                        TextButton(onClick = onCollapseAll) { Text("全部折叠", fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HierarchyProjectCard(
    dark: Boolean,
    isFocused: Boolean,
    project: DesktopProjectSummary,
    expanded: Boolean,
    onHoverChange: (Boolean) -> Unit,
    onToggleExpand: () -> Unit,
    onOpenProject: () -> Unit,
    onAddMainTask: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = project.summary.project
    val tint = Pal.paint(Color(p.color.toInt()), dark)
    val textTint = Pal.projectTextTint(Color(p.color.toInt()), dark)
    val interaction = remember(p._id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current
    LaunchedEffect(hovered) { onHoverChange(hovered) }
    Box(modifier) {
        Surface(
            modifier = Modifier.fillMaxSize().hoverable(interaction)
                .pointerInput(p._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                menuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(DesignTokens.panel),
            color = if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else Pal.cardColor(dark),
            border = BorderStroke(if (hovered) 1.5.dp else 1.dp, if (hovered) tint else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f)),
            shadowElevation = if (hovered) 4.dp else 1.dp,
        ) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(4.dp).height(86.dp).background(tint))
                Column(Modifier.weight(1f).fillMaxSize().padding(horizontal = 10.dp, vertical = 9.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Box(Modifier.size(18.dp).clip(RoundedCornerShape(6.dp)).background(tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                            Icon(listIcon(p.icon), null, Modifier.size(13.dp), tint = tint)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            p.title,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable { onOpenProject() },
                        )
                        if (p.pin != 0L) Icon(IcPushPin, "置顶", Modifier.size(13.dp), tint = tint)
                        if (!isFocused) {
                            Spacer(Modifier.width(4.dp))
                            GraphExpandToggleButton(
                                expanded = expanded,
                                size = 20.dp,
                                backgroundColor = tint.copy(alpha = if (dark) 0.25f else 0.14f),
                                symbolColor = textTint,
                                onClick = onToggleExpand,
                            )
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Box(Modifier.fillMaxWidth(project.summary.progress.coerceIn(0f, 1f)).height(5.dp).clip(RoundedCornerShape(Pal.radiusCapsule)).background(tint))
                    }
                    Text(
                        "主任务 ${project.summary.doneTasks}/${project.summary.totalTasks} · 待排期 ${project.summary.unscheduledCount}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                }
            }
        }
        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem("打开项目详情", Icons.Filled.Edit) { menuOpen = false; onOpenProject() }
            DesktopMenuItem("添加待办", Icons.Filled.Add) { menuOpen = false; onAddMainTask() }
        }
    }
}

@Composable
private fun HierarchyTaskCard(
    dark: Boolean,
    task: Tasks,
    expanded: Boolean,
    hasSubtasks: Boolean,
    selected: Boolean = false,
    accentColorLong: Long?,
    onHoverChange: (Boolean) -> Unit,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onToggleExpand: () -> Unit,
    onStartAddSubtask: () -> Unit,
    onChangePriority: (Long) -> Unit,
    onShare: () -> Unit = {},
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val done = task.done != 0L
    val accent = Pal.priorityRing(task.priority, dark)
    val tint = accentColorLong?.let { Pal.paint(Color(it.toInt()), dark) } ?: accent
    val taskTextTint = accentColorLong?.let { Pal.projectTextTint(Color(it.toInt()), dark) } ?: accent
    val interaction = remember(task._id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current
    LaunchedEffect(hovered) { onHoverChange(hovered) }
    val nowMs = System.currentTimeMillis()
    val todayDate = remember(nowMs / 60_000L) { local(nowMs).date }
    val timeStatus = TaskTime.classify(done, task.due, task.end, desktopZone, nowMs)
    val badge = formatTaskTimeBadge(timeStatus, task.due, task.end, todayDate, desktopZone)
    Box(modifier) {
        Surface(
            modifier = Modifier.fillMaxSize().hoverable(interaction)
                .pointerInput(task._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                menuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(DesignTokens.card),
            color = if (selected) tint.copy(alpha = if (dark) 0.2f else 0.12f) else if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            border = if (selected) BorderStroke(2.dp, tint) else BorderStroke(1.dp, if (hovered) tint.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
        ) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(3.dp).height(64.dp).background(tint.copy(alpha = if (done) 0.35f else 0.85f)))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Box(
                                Modifier.size(17.dp).background(if (done) Pal.successColor(dark) else Color.Transparent, CircleShape)
                                    .border(1.8.dp, if (done) Pal.successColor(dark) else accent, CircleShape).clickable { onToggleDone() },
                                contentAlignment = Alignment.Center,
                            ) { if (done) Icon(Icons.Filled.Check, null, Modifier.size(11.dp), tint = Pal.onAccent(Pal.successColor(dark))) }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                task.title,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                textDecoration = if (done) TextDecoration.LineThrough else null,
                                color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).clickable { onEdit() },
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.clip(RoundedCornerShape(4.dp)).background(accent.copy(alpha = if (dark) 0.2f else 0.12f)).padding(horizontal = 4.dp)) {
                                Text(Pal.priorityLabel(task.priority), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = accent)
                            }
                            Text(
                                if (task.due == null) "待排期" else badge.text,
                                fontSize = 12.sp,
                                color = when {
                                    task.due == null -> MaterialTheme.colorScheme.outline
                                    badge.tone == TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                    badge.tone == TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                    badge.tone == TaskTimeBadgeTone.ACCENT -> Pal.successColor(dark)
                                    else -> MaterialTheme.colorScheme.outline
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (hasSubtasks) {
                        Spacer(Modifier.width(6.dp))
                        GraphExpandToggleButton(
                            expanded = expanded,
                            size = 19.dp,
                            backgroundColor = tint.copy(alpha = if (dark) 0.25f else 0.14f),
                            symbolColor = taskTextTint,
                            onClick = onToggleExpand,
                        )
                    }
                }
            }
        }
        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem(if (done) "标记为未完成" else "标记为已完成", Icons.Filled.Check) { menuOpen = false; onToggleDone() }
            DesktopMenuItem("编辑待办", Icons.Filled.Edit) { menuOpen = false; onEdit() }
            DesktopMenuItem("添加子任务", Icons.Filled.Add) { menuOpen = false; onStartAddSubtask() }
            DesktopMenuItem("分享此任务子树…", Icons.Filled.Share) { menuOpen = false; onShare() }
            DesktopMenuDivider()
            DesktopMenuItem("高优先级", color = Pal.priorityColor(3L, dark)) { menuOpen = false; onChangePriority(3L) }
            DesktopMenuItem("中优先级", color = Pal.priorityColor(2L, dark)) { menuOpen = false; onChangePriority(2L) }
            DesktopMenuItem("低优先级", color = Pal.priorityColor(0L, dark)) { menuOpen = false; onChangePriority(0L) }
            DesktopMenuDivider()
            DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
        }
    }
}

@Composable
private fun GraphExpandToggleButton(
    expanded: Boolean,
    size: Dp,
    backgroundColor: Color,
    symbolColor: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(backgroundColor)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val half = this.size.minDimension * 0.24f
            val strokeWidth = 1.6.dp.toPx()
            drawLine(
                color = symbolColor,
                start = Offset(cx - half, cy),
                end = Offset(cx + half, cy),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            if (!expanded) {
                drawLine(
                    color = symbolColor,
                    start = Offset(cx, cy - half),
                    end = Offset(cx, cy + half),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
