package io.github.wufei.yiqi.desktop

/** 项目详情在不同可用高度下的紧凑策略（纯逻辑，供界面与单测共用）。 */
data class ProjectDetailLayoutSpec(
    val compactHeight: Boolean,
    val showProgressBars: Boolean,
    val showNextTask: Boolean,
    val linkedNotesExpandedMaxHeightDp: Float,
    val minTaskAreaDp: Float,
)

data class ProjectDetailViewportSpec(
    val compactHeader: Boolean,
    val allowOverviewExpanded: Boolean,
    val overviewMaxHeightDp: Float,
    val minTaskAreaDp: Float,
    val showQuickAddPlaceholderShort: Boolean,
)

object ProjectDetailLayoutPolicy {

    /** 840×580 等最低窗口下调到紧凑摘要；1024×768/1280×800 保留完整摘要。 */
    fun forHeight(heightDp: Float): ProjectDetailLayoutSpec = when {
        heightDp < 640f -> ProjectDetailLayoutSpec(
            compactHeight = true,
            showProgressBars = false,
            showNextTask = false,
            linkedNotesExpandedMaxHeightDp = 56f,
            minTaskAreaDp = 200f,
        )
        heightDp < 760f -> ProjectDetailLayoutSpec(
            compactHeight = false,
            showProgressBars = true,
            showNextTask = false,
            linkedNotesExpandedMaxHeightDp = 96f,
            minTaskAreaDp = 180f,
        )
        else -> ProjectDetailLayoutSpec(
            compactHeight = false,
            showProgressBars = true,
            showNextTask = true,
            linkedNotesExpandedMaxHeightDp = 132f,
            minTaskAreaDp = 160f,
        )
    }

    /** 结合实际可用高度、宽度、视图类型、概览展开态与资料抽屉状态，保证工作区占足够空间。 */
    fun forViewport(
        heightDp: Float,
        widthDp: Float,
        viewMode: ProjectViewMode,
        overviewExpanded: Boolean,
        notesDrawerOpen: Boolean = false,
    ): ProjectDetailViewportSpec {
        val compactHeader = heightDp < 640f || widthDp < 700f || notesDrawerOpen && widthDp < 820f
        val baseHeaderAndQuickAdd = if (viewMode == ProjectViewMode.LIST) 172f else 128f
        val targetMinTaskArea = maxOf(
            if (heightDp < 640f) 200f else 240f,
            heightDp * 0.65f - if (overviewExpanded) 60f else 0f,
        )
        // 概览内部独立滚动。扣除摘要、快添和间距，低窗口仍保留可操作的概览入口。
        val available = (heightDp - baseHeaderAndQuickAdd).coerceAtLeast(0f)
        val gap = 6f
        val minOverview = 64f
        val overviewReserve = if (overviewExpanded) minOverview + gap else 0f
        val minTaskArea = minOf(targetMinTaskArea, (available - overviewReserve).coerceAtLeast(0f))
        val maxOverview = (available - minTaskArea - gap)
            .coerceIn(minOverview, if (heightDp < 640f) 120f else 220f)
        return ProjectDetailViewportSpec(
            compactHeader = compactHeader,
            allowOverviewExpanded = available >= minOverview + gap,
            overviewMaxHeightDp = maxOverview,
            minTaskAreaDp = minTaskArea,
            showQuickAddPlaceholderShort = widthDp < 680f,
        )
    }
}

object ProjectBoardLayoutPolicy {
    /** 看板自身可用高度较低时隐藏优先级筛选行，把空间留给状态页签与任务卡。 */
    fun hideFilterRow(boardHeightDp: Float): Boolean = boardHeightDp < 340f
}

/**
 * 项目连接图视口：底部工具条覆盖在画布上，适应/居中时必须扣除工具条区域，
 * 保证任何节点（尤其最底行）不被工具栏遮挡。
 */
object GraphViewportPolicy {

    /** 底部工具条含外层 padding 的保留高度（dp）。 */
    const val TOOLBAR_RESERVED_DP = 78f
    const val SIDE_MARGIN_DP = 24f
    const val EDGE_MARGIN_DP = 16f

    data class Fit(
        val scale: Float,
        val panX: Float,
        val panY: Float,
        val usableHeightPx: Float,
    )

    fun usableHeight(viewHeightPx: Float, density: Float): Float =
        (viewHeightPx - TOOLBAR_RESERVED_DP * density).coerceAtLeast(1f)

    fun fit(
        canvasWidthPx: Float,
        canvasHeightPx: Float,
        viewWidthPx: Float,
        viewHeightPx: Float,
        density: Float,
        minScale: Float,
        maxScale: Float,
        readableClamp: Boolean,
    ): Fit {
        val usableH = usableHeight(viewHeightPx, density)
        if (canvasWidthPx <= 0f || canvasHeightPx <= 0f) {
            return Fit(1f, 0f, 0f, usableH)
        }
        val marginPx = 48f * density
        val availW = (viewWidthPx - marginPx).coerceAtLeast(1f)
        val availH = (usableH - 32f * density).coerceAtLeast(1f)
        val rawFit = minOf(availW / canvasWidthPx, availH / canvasHeightPx)
        // 小图完整显示，兼顾窄窗口的最右列。超大图初始保留可读字号，可手动适应全图。
        val lower = if (readableClamp && rawFit >= 0.4f) minOf(minScale, rawFit) else minScale
        val fit = rawFit.coerceIn(lower, maxScale)
        val scaledW = canvasWidthPx * fit
        val scaledH = canvasHeightPx * fit
        val side = SIDE_MARGIN_DP * density
        val panX = if (scaledW > viewWidthPx - marginPx) side else (viewWidthPx - scaledW) / 2f
        val panY = if (scaledH > usableH - 32f * density) EDGE_MARGIN_DP * density else (usableH - scaledH) / 2f
        return Fit(fit, panX, panY, usableH)
    }

    /** 聚焦节点时把节点中心放在工具条上方的可用区域中心。 */
    fun focusPan(
        viewWidthPx: Float,
        viewHeightPx: Float,
        density: Float,
        centerXScaled: Float,
        centerYScaled: Float,
    ): Pair<Float, Float> {
        val usableH = usableHeight(viewHeightPx, density)
        return (viewWidthPx / 2f - centerXScaled) to (usableH / 2f - centerYScaled)
    }
}
