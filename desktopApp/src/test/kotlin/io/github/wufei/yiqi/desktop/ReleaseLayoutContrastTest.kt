package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReleaseLayoutContrastTest {
    @Test
    fun compactGraphInitialFit() {
        val fit = GraphViewportPolicy.fit(1224f, 330f, 728f, 249f, 1f, 0.72f, 1.08f, true)
        assertTrue(fit.panY + 330f * fit.scale <= fit.usableHeightPx)
        assertTrue(fit.panX + 1224f * fit.scale <= 728f)
        val medium = GraphViewportPolicy.fit(1400f, 330f, 910f, 360f, 1f, 0.72f, 1.08f, true)
        assertTrue(medium.panX + 1400f * medium.scale <= 910f)
        val huge = GraphViewportPolicy.fit(5000f, 4000f, 910f, 360f, 1f, 0.72f, 1.08f, true)
        assertEquals(0.72f, huge.scale)
    }


    @Test
    fun `项目详情低高度压缩摘要并收紧关联记事高度`() {
        val small = ProjectDetailLayoutPolicy.forHeight(500f)
        assertTrue(small.compactHeight)
        assertFalse(small.showProgressBars)
        assertFalse(small.showNextTask)
        assertTrue(small.linkedNotesExpandedMaxHeightDp <= 56f)

        val medium = ProjectDetailLayoutPolicy.forHeight(700f)
        assertTrue(medium.showProgressBars)
        assertFalse(medium.showNextTask)
        assertTrue(medium.linkedNotesExpandedMaxHeightDp <= 96f)

        val large = ProjectDetailLayoutPolicy.forHeight(900f)
        assertTrue(large.showProgressBars)
        assertTrue(large.showNextTask)
        assertEquals(132f, large.linkedNotesExpandedMaxHeightDp)
    }

    @Test
    fun `低高度看板隐藏优先级筛选行且保留状态页签空间`() {
        assertTrue(ProjectBoardLayoutPolicy.hideFilterRow(220f))
        assertTrue(ProjectBoardLayoutPolicy.hideFilterRow(300f))
        assertFalse(ProjectBoardLayoutPolicy.hideFilterRow(420f))
        assertFalse(ProjectBoardLayoutPolicy.hideFilterRow(580f))
    }

    @Test
    fun `连接图适应全图时扣除底部工具条区域`() {
        val fit = GraphViewportPolicy.fit(
            canvasWidthPx = 1200f,
            canvasHeightPx = 800f,
            viewWidthPx = 900f,
            viewHeightPx = 600f,
            density = 1f,
            minScale = 0.25f,
            maxScale = 1.08f,
            readableClamp = true,
        )
        val usableH = GraphViewportPolicy.usableHeight(600f, 1f)
        assertEquals(522f, usableH, 0.01f)
        val bottom = fit.panY + 800f * fit.scale
        assertTrue(bottom <= usableH + 0.01f, "图底部 $bottom 不得落入工具条区域（$usableH 以下）")

        // 小窗口也能完整容纳并位于工具条上方
        val small = GraphViewportPolicy.fit(
            canvasWidthPx = 1200f,
            canvasHeightPx = 800f,
            viewWidthPx = 600f,
            viewHeightPx = 360f,
            density = 1f,
            minScale = 0.25f,
            maxScale = 1.08f,
            readableClamp = false,
        )
        val usableSmall = GraphViewportPolicy.usableHeight(360f, 1f)
        assertTrue(small.panY + 800f * small.scale <= usableSmall + 0.01f)

        val (_, fy) = GraphViewportPolicy.focusPan(900f, 600f, 1f, 450f, 300f)
        assertEquals(usableH / 2f - 300f, fy, 0.01f)
    }

    @Test
    fun `深色日历项目文字在实际合成卡片背景上达到四点五比一`() {
        // 评审实测样本：项目色 #2081B9、中优先级、深色周历 12sp
        val projectColors = listOf(
            0xFF2081B9L, 0xFFCC7931L, 0xFF208851L, 0xFF4778E8L, 0xFF8E44ADL, 0xFFD35400L,
        )
        for (dark in listOf(false, true)) {
            val scheme = Pal.colorScheme(dark)
            for (p in listOf(3L, 2L, 0L)) {
                for (done in listOf(false, true)) {
                    for (dragging in listOf(false, true)) {
                        for (singleDay in listOf(false, true)) {
                            val alpha = when {
                                dragging -> 0.42f
                                done -> 0.14f
                                singleDay -> 0.25f
                                else -> 0.34f
                            }
                            val fill = Pal.priorityColor(p, dark).copy(alpha = alpha).compositeOver(scheme.surface)
                            for (c in projectColors) {
                                val text = Pal.projectTextTint(Color(c.toInt()), dark, softBg = fill)
                                val ratio = WcagContrast.contrastRatio(text, fill)
                                val mode = if (dark) "dark" else "light"
                                assertTrue(
                                    ratio >= 4.5,
                                    "$mode p=$p done=$done drag=$dragging single=$singleDay color=${c.toString(16)} ratio=$ratio fill=$fill text=$text",
                                )
                            }
                            // 普通标题文字在合成背景上同样达标
                            assertTrue(
                                WcagContrast.contrastRatio(scheme.onSurface, fill) >= 4.5,
                                "title on composited fill dark=$dark p=$p ratio=${WcagContrast.contrastRatio(scheme.onSurface, fill)}",
                            )
                        }
                    }
                }
            }
            // 非时间轴项目行（surfaceContainerLow 背景）
            for (c in projectColors) {
                val text = Pal.projectTextTint(Color(c.toInt()), dark, softBg = scheme.surfaceContainerLow)
                assertTrue(
                    WcagContrast.contrastRatio(text, scheme.surfaceContainerLow) >= 4.5,
                    "row project text color=${c.toString(16)} dark=$dark",
                )
            }
        }
    }
}
