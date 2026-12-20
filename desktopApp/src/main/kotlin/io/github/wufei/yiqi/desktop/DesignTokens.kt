package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.pow

/** 待办列表密度：舒适（52–60dp，完整辅助信息）/ 紧凑（38–44dp，适合大量待办）。 */
enum class TaskListDensity(val prefKey: String, val label: String) {
    COMFORTABLE("comfortable", "舒适"),
    COMPACT("compact", "紧凑"),
    ;

    companion object {
        fun fromPref(raw: String?): TaskListDensity =
            entries.firstOrNull { it.prefKey == raw } ?: COMFORTABLE
    }
}

/**
 * Phase 3.6 / 3.7 统一设计变量：颜色语义之外的字体、圆角、间距、列表密度与三栏布局边界。
 * 业务层只引用这里的比例/尺寸，不在各页面重复写魔法数字。
 */
object DesignTokens {
    // —— 字号体系（关键信息 >= 12sp）——
    val pageTitle = 22.sp
    val sectionTitle = 16.sp
    val taskTitle = 14.5.sp
    val body = 13.5.sp
    val caption = 12.sp

    // —— 圆角体系（按钮/普通卡片 8–12dp，大面板 12–16dp）——
    val button = 10.dp
    val card = 12.dp
    val panel = 14.dp
    val chip = 8.dp
    val pill = 999.dp

    // —— 间距与密度尺寸 ——
    val pagePaddingH = 20.dp
    val pagePaddingV = 16.dp
    val sectionGap = 12.dp
    val itemGap = 8.dp
    val compactItemGap = 4.dp
    val controlGap = 6.dp
    val blockGap = 14.dp
    val drawerPadding = 20.dp
    val comfortableRowMinHeight = 54.dp
    val compactRowMinHeight = 40.dp

    // —— 轻量扩展令牌（桌面端 UI 精简与降噪）——
    val groupTitle = 13.5.sp
    val listRowRadius = 8.dp
    const val MOTION_FAST_MS = 140
    const val MOTION_NORMAL_MS = 160

    // —— 三栏布局默认与边界（dp）——
    const val SIDEBAR_DEFAULT_WIDE_DP = 220f
    const val SIDEBAR_DEFAULT_MEDIUM_DP = 200f
    const val SIDEBAR_COMPACT_DP = 64f
    const val SIDEBAR_MIN_DP = 180f
    const val SIDEBAR_MAX_DP = 320f
    const val DRAWER_DEFAULT_WIDE_DP = 420f
    const val DRAWER_DEFAULT_MEDIUM_DP = 360f
    const val DRAWER_MIN_DP = 320f
    const val DRAWER_MAX_DP = 540f
    const val MAIN_CONTENT_MIN_DOCKED_DP = 520f
}

/**
 * WCAG 2.1 对比度纯数学引擎（不依赖 Swing / AWT / Compose UI 运行环境）。
 *
 * - 相对亮度严格按 IEC 61966-2-1 / WCAG 2.1 分段线性化：
 *   通道 c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055)^2.4
 *   加权 0.2126 R + 0.7152 G + 0.0722 B。
 * - 对比度 = (L_max + 0.05) / (L_min + 0.05)。
 * - 前景带透明度时先按 sRGB 通道 alpha 合成到底色上。
 */
object WcagContrast {
    private val DARK_TARGET = Color(0xFF10100E)
    private val LIGHT_TARGET = Color.White

    /** 若 [fg] 带透明度，按标准 sRGB alpha 合成叠在 [bg] 之上，返回不透明色。 */
    fun compositeOver(fg: Color, bg: Color): Color {
        val a = fg.alpha.coerceIn(0f, 1f)
        if (a >= 1f) return if (fg.alpha == 1f) fg else fg.copy(alpha = 1f)
        if (a <= 0f) return if (bg.alpha == 1f) bg else bg.copy(alpha = 1f)
        return Color(
            red = fg.red * a + bg.red * (1f - a),
            green = fg.green * a + bg.green * (1f - a),
            blue = fg.blue * a + bg.blue * (1f - a),
            alpha = 1f,
        )
    }

    private fun linearize(channel: Float): Double {
        val c = channel.toDouble().coerceIn(0.0, 1.0)
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    /** WCAG 2.1 相对亮度（0.0 黑 ~ 1.0 白）。 */
    fun relativeLuminance(color: Color): Double {
        val opaque = compositeOver(color, color)
        return 0.2126 * linearize(opaque.red) +
            0.7152 * linearize(opaque.green) +
            0.0722 * linearize(opaque.blue)
    }

    /** 前景 [fg] 叠在底色 [bg] 上的 WCAG 2.1 对比度（1.0 ~ 21.0）。 */
    fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(compositeOver(fg, bg))
        val l2 = relativeLuminance(bg)
        val max = maxOf(l1, l2)
        val min = minOf(l1, l2)
        return (max + 0.05) / (min + 0.05)
    }

    private fun mixToward(from: Color, to: Color, t: Float): Color {
        val k = t.coerceIn(0f, 1f)
        return Color(
            red = from.red * (1f - k) + to.red * k,
            green = from.green * (1f - k) + to.green * k,
            blue = from.blue * (1f - k) + to.blue * k,
            alpha = 1f,
        )
    }

    /**
     * 将 [fg] 向深墨色 `#10100E`（[preferDarken] = true）或纯白（false）二分混色，
     * 返回满足 `contrastRatio(result, bg) >= minRatio` 的最近色。
     */
    fun ensureContrast(fg: Color, bg: Color, minRatio: Double, preferDarken: Boolean): Color {
        val base = compositeOver(fg, bg)
        if (contrastRatio(base, bg) >= minRatio) return base
        val target = compositeOver(if (preferDarken) DARK_TARGET else LIGHT_TARGET, bg)
        if (contrastRatio(target, bg) < minRatio) return target
        var low = 0.0
        var high = 1.0
        repeat(28) {
            val mid = (low + high) / 2.0
            val candidate = mixToward(base, target, mid.toFloat())
            if (contrastRatio(candidate, bg) >= minRatio) high = mid else low = mid
        }
        return mixToward(base, target, high.toFloat())
    }

    /** 比较 [lightCandidate] 与 [darkCandidate] 对 [bg] 的 WCAG 对比度并返回更高者。 */
    fun bestOnColor(
        bg: Color,
        lightCandidate: Color = Color.White,
        darkCandidate: Color = Color(0xFF10100E),
    ): Color {
        val light = contrastRatio(lightCandidate, bg)
        val dark = contrastRatio(darkCandidate, bg)
        return if (light >= dark) lightCandidate else darkCandidate
    }
}
