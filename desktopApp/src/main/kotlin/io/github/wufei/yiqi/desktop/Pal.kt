package io.github.wufei.yiqi.desktop

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

import java.util.concurrent.ConcurrentHashMap

/**
 * 桌面端语义色表：与 Android v1.0 共用「奶油暖白 + 四域糖果分色」视觉基因。
 *
 * 底色层次（暖调纸感分层）：
 * - 侧边导航：[sidebar] 暖米白
 * - 主内容画布：[canvas] 奶油暖白
 * - 卡片 / 输入框 / 浮层：纯白 + 1.5dp 暖灰描边 + 柔和投影
 *
 * Phase 3.6：所有浅色/深色语义色均通过 WCAG 2.1 对比度校验（普通文字 >= 4.5:1），
 * 八档强调色主色经 [WcagContrast] 自动压暗/提亮并自动计算前景色，主题切换不再出现不可读文字。
 */
object Pal {
    // —— 浅色语义色（docs/20261214.md 3.6）——
    val priorityLow = Color(0xFF5C6672)
    val priorityLowDark = Color(0xFF9AA8B8)
    val priorityNone = priorityLow
    val priorityMid = Color(0xFF3E5C76)
    val priorityMidDark = Color(0xFF8AB4E8)
    val priorityHigh = Color(0xFF995000)
    val priorityHighDark = Color(0xFFF5B041)
    val danger = Color(0xFFB42318)
    val dangerDark = Color(0xFFFF8080)
    val success = Color(0xFF087555)
    val successDark = Color(0xFF52D1A0)

    // —— 暖纸底层次 ——
    val sidebar = Color(0xFFF5F3EE)
    val canvas = Color(0xFFFAF9F5)
    val card = Color(0xFFFFFFFF)
    val line = Color(0xFFEAE6DF)

    val sidebarDark = Color(0xFF17140F)
    val canvasDark = Color(0xFF14120E)
    val cardDark = Color(0xFF1E1A15)
    val lineDark = Color(0xFF322B23)

    // —— 浅色文字与状态语义 ——
    val textPrimaryLight = Color(0xFF2E2A24)
    val textSecondaryLight = Color(0xFF6B6459)
    val outlineLight = Color(0xFF6B6459)
    val actionPrimaryLight = Color(0xFF0B658D)
    val selectedBgLight = Color(0xFFE0F2FE)
    val selectedTextLight = Color(0xFF075985)
    val todayTimeLight = Color(0xFF075985)

    // —— 独立深色语义色配置 ——
    val textPrimaryDark = Color(0xFFEDE7DC)
    val textSecondaryDark = Color(0xFFB5AA9B)
    val outlineDark = Color(0xFF9F9485)
    val selectedBgDark = Color(0xFF1A3446)
    val selectedTextDark = Color(0xFF8ED3FA)
    val todayTimeDark = Color(0xFF7DD3FC)

    var themeMode by mutableIntStateOf(0) // 0 跟随系统 1 浅色 2 深色
    var accentIndex by mutableIntStateOf(0)
    var accent by mutableStateOf(Color(0xFF38BDF8))

    /** 界面动效开关：true 为动态（小栖呼吸 + 删除粒子消散），false 为静态（零循环动画）。 */
    var dynamicMotion by mutableStateOf(true)

    /** 统一圆角变量（对齐 DesignTokens）。 */
    val radiusCard = DesignTokens.panel
    val radiusCardSmall = DesignTokens.card
    val radiusChip = DesignTokens.chip
    val radiusCapsule = DesignTokens.pill

    fun softCardBorder(colors: ColorScheme): BorderStroke =
        BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.9f))

    /** 轻量卡片/浮层边界：弱化线框存在感，保留必要层次。 */
    fun subtleCardBorder(colors: ColorScheme): BorderStroke =
        BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f))

    /** 极细列表分隔线。 */
    fun hairlineDivider(colors: ColorScheme): Color =
        colors.outlineVariant.copy(alpha = 0.55f)

    /** 轻量无边框容器底色（搜索条、筛选按钮、属性触发器默认态）。 */
    fun subtleSurfaceBg(dark: Boolean): Color = if (dark) Color(0xFF231E18) else Color(0xFFF3F0E9)

    /** 悬停态浅底色（用于无框列表行与轻量按钮）。 */
    fun hoverSurfaceBg(dark: Boolean): Color = if (dark) Color(0xFF2B251E) else Color(0xFFECE7DD)

    /** 按下态底色。 */
    fun pressedSurfaceBg(dark: Boolean): Color = if (dark) Color(0xFF332C24) else Color(0xFFE8E2D8)

    fun sidebarColor(dark: Boolean): Color = if (dark) sidebarDark else sidebar
    fun canvasColor(dark: Boolean): Color = if (dark) canvasDark else canvas
    fun cardColor(dark: Boolean): Color = if (dark) cardDark else card

    fun dangerColor(dark: Boolean): Color = if (dark) dangerDark else danger
    fun successColor(dark: Boolean): Color = if (dark) successDark else success
    fun todayTimeColor(dark: Boolean): Color = if (dark) todayTimeDark else todayTimeLight
    fun selectedBgColor(dark: Boolean): Color = if (dark) selectedBgDark else selectedBgLight
    fun selectedTextColor(dark: Boolean): Color = if (dark) selectedTextDark else selectedTextLight

    val accentPresets = listOf(
        Color(0xFF38BDF8), Color(0xFF3FAE7A), Color(0xFF9B51E0), Color(0xFF2D9CDB),
        Color(0xFFE8752A), Color(0xFFD64C8B), Color(0xFF5E6AD2), Color(0xFF5F6B7A),
    )
    val accentPresetsDark = listOf(
        Color(0xFF7DD3FC), Color(0xFF6FCF97), Color(0xFFBB86FC), Color(0xFF56CCF2),
        Color(0xFFF5A15C), Color(0xFFE88BC0), Color(0xFF8E97E8), Color(0xFF9AA5B1),
    )
    val accentNames = listOf("蓝色", "绿色", "紫色", "青色", "橙色", "玫红", "靛蓝", "石墨")

    fun applyAccent(index: Int, dark: Boolean) {
        accentIndex = index.coerceIn(0, accentPresets.lastIndex)
        accent = (if (dark) accentPresetsDark else accentPresets)[accentIndex]
    }

    fun normalizePriority(p: Long): Long = when (p) {
        3L -> 3L
        2L -> 2L
        else -> 0L
    }

    fun priorityLabel(p: Long): String = when (p) {
        3L -> "高"
        2L -> "中"
        else -> "低"
    }

    fun priorityFullLabel(p: Long): String = "${priorityLabel(p)}优先级"

    /** 浅色达标语义优先级色（保持旧签名向后兼容）。 */
    fun priority(p: Long): Color = when (p) {
        2L -> priorityMid
        3L -> priorityHigh
        else -> priorityLow
    }

    /** 主动适配深浅模式的优先级语义色。 */
    fun priorityColor(p: Long, dark: Boolean): Color = when (p) {
        2L -> if (dark) priorityMidDark else priorityMid
        3L -> if (dark) priorityHighDark else priorityHigh
        else -> if (dark) priorityLowDark else priorityLow
    }

    fun priorityRing(p: Long, dark: Boolean): Color = priorityColor(p, dark)

    /** 统一的深色模式判定：基于背景相对亮度，消除各页面混用 red/luminance 的不一致。 */
    fun isDark(colors: ColorScheme): Boolean =
        WcagContrast.relativeLuminance(colors.background) < 0.18

    private val prioritySoftBgCache = ConcurrentHashMap<Long, Color>()
    private val safeAccentTextCache = ConcurrentHashMap<String, Color>()
    private val projectTextTintCache = ConcurrentHashMap<String, Color>()
    private val paintCache = ConcurrentHashMap<Long, Color>()
    private val colorSchemeCache = ConcurrentHashMap<String, ColorScheme>()

    fun clearColorCaches() {
        prioritySoftBgCache.clear()
        safeAccentTextCache.clear()
        projectTextTintCache.clear()
        paintCache.clear()
        colorSchemeCache.clear()
        Candy.clearCaches()
    }

    /** 优先级柔和底色：在保持 4.6:1 文字对比度前提下向卡片底色混入少量语义色。 */
    fun prioritySoftBg(p: Long, dark: Boolean): Color {
        val key = (p shl 1) or (if (dark) 1L else 0L)
        return prioritySoftBgCache.getOrPut(key) {
            val fg = priorityColor(p, dark)
            val surface = cardColor(dark)
            if (WcagContrast.contrastRatio(fg, surface) < 4.62) return@getOrPut surface
            var low = 0f
            var high = 0.18f
            repeat(18) {
                val mid = (low + high) / 2f
                val candidate = blend(fg, surface, mid)
                if (WcagContrast.contrastRatio(fg, candidate) >= 4.62) low = mid else high = mid
            }
            blend(fg, surface, low)
        }
    }

    /**
     * 安全强调文字色：避免直接把低对比度原始 [accent] 当文字色。
     * 浅色向深墨色压暗、深色向纯白提亮，保证对 [surface] >= 4.6:1。
     */
    fun safeAccentText(dark: Boolean, surface: Color = if (dark) cardDark else sidebar): Color {
        val seed = accent
        val key = "$dark:${seed.value}:${surface.value}"
        return safeAccentTextCache.getOrPut(key) {
            if (WcagContrast.contrastRatio(seed, surface) >= 4.6) seed
            else WcagContrast.ensureContrast(seed, surface, 4.7, preferDarken = !dark)
        }
    }

    /** 自动选择白色或深墨色前景，保证与 [bg] 的 WCAG 对比度 >= 4.5:1（针对调色板）。 */
    fun onAccent(bg: Color): Color = WcagContrast.bestOnColor(bg)

    /** 连接图画布底色统一走语义画布 token，不再在业务组件硬编码。 */
    fun graphCanvasColor(dark: Boolean): Color = canvasColor(dark)

    /**
     * 项目标签文字色：基于项目色深色提亮/浅色压暗，保证在卡片与（可选的）柔彩底上均 >= 4.6:1。
     */
    fun projectTextTint(color: Color, dark: Boolean, softBg: Color? = null): Color {
        val key = "$dark:${color.value}:${softBg?.value}"
        return projectTextTintCache.getOrPut(key) {
            val base = paint(color, dark)
            val surfaces = buildList {
                add(cardColor(dark))
                add(canvasColor(dark))
                add(sidebarColor(dark))
                if (softBg != null) add(softBg)
            }
            val hardest = surfaces.minByOrNull { WcagContrast.contrastRatio(base, it) } ?: return@getOrPut base
            if (WcagContrast.contrastRatio(base, hardest) >= 4.6) base
            else WcagContrast.ensureContrast(base, hardest, 4.6, preferDarken = !dark)
        }
    }

    fun colorScheme(dark: Boolean): ColorScheme = colorScheme(dark, accent)

    fun colorScheme(dark: Boolean, seedColor: Color): ColorScheme {
        val key = "$dark:${seedColor.value}"
        return colorSchemeCache.getOrPut(key) {
            if (dark) {
                val bg = canvasDark
                val surf = cardDark
                val primary = if (WcagContrast.contrastRatio(seedColor, surf) >= 4.6) seedColor
                else WcagContrast.ensureContrast(seedColor, surf, 4.7, preferDarken = false)
                val onPrimary = WcagContrast.bestOnColor(primary)
                val container = blend(primary, surf, 0.24f)
                val onContainer = run {
                    val base = blend(primary, Color.White, 0.84f)
                    if (WcagContrast.contrastRatio(base, container) >= 4.8) base
                    else WcagContrast.ensureContrast(base, container, 4.9, preferDarken = false)
                }
                val errContainer = Color(0xFF4A1D1B)
                val onErrContainer = WcagContrast.ensureContrast(Color(0xFFFFB4AB), errContainer, 4.8, preferDarken = false)
                val onErr = WcagContrast.bestOnColor(dangerDark)
                darkColorScheme(
                    primary = primary,
                    onPrimary = onPrimary,
                    primaryContainer = container,
                    onPrimaryContainer = onContainer,
                    secondary = primary,
                    onSecondary = onPrimary,
                    secondaryContainer = container,
                    onSecondaryContainer = onContainer,
                    background = bg,
                    onBackground = textPrimaryDark,
                    surface = surf,
                    onSurface = textPrimaryDark,
                    surfaceVariant = Color(0xFF241F19),
                    onSurfaceVariant = textSecondaryDark,
                    surfaceContainer = Color(0xFF201C17),
                    surfaceContainerLow = Color(0xFF191511),
                    surfaceContainerHigh = Color(0xFF26211B),
                    surfaceContainerHighest = Color(0xFF2E2820),
                    outline = outlineDark,
                    outlineVariant = lineDark,
                    error = dangerDark,
                    onError = onErr,
                    errorContainer = errContainer,
                    onErrorContainer = onErrContainer,
                )
            } else {
                val bg = canvas
                val surf = card
                val ink = textPrimaryLight
                var primary = if (WcagContrast.contrastRatio(seedColor, sidebar) >= 4.6) seedColor
                else WcagContrast.ensureContrast(seedColor, sidebar, 4.7, preferDarken = true)
                // 优先压暗到白字 onPrimary = White 也满足 >= 4.6，同时保留各档色相
                if (WcagContrast.contrastRatio(Color.White, primary) < 4.6) {
                    primary = WcagContrast.ensureContrast(primary, Color.White, 4.7, preferDarken = true)
                }
                if (WcagContrast.contrastRatio(primary, sidebar) < 4.6) {
                    primary = WcagContrast.ensureContrast(primary, sidebar, 4.7, preferDarken = true)
                }
                val onPrimary = Color.White
                val container = blend(primary, surf, 0.14f)
                val onContainer = run {
                    val base = primary
                    if (WcagContrast.contrastRatio(base, container) >= 4.8) base
                    else WcagContrast.ensureContrast(base, container, 4.9, preferDarken = true)
                }
                val errContainer = Color(0xFFFDECEB)
                val onErrContainer = WcagContrast.ensureContrast(danger, errContainer, 4.8, preferDarken = true)
                lightColorScheme(
                    primary = primary,
                    onPrimary = onPrimary,
                    primaryContainer = container,
                    onPrimaryContainer = onContainer,
                    secondary = primary,
                    onSecondary = onPrimary,
                    secondaryContainer = container,
                    onSecondaryContainer = onContainer,
                    background = bg,
                    onBackground = ink,
                    surface = surf,
                    onSurface = ink,
                    surfaceVariant = Color(0xFFF2EEE6),
                    onSurfaceVariant = textSecondaryLight,
                    surfaceContainer = Color(0xFFF4F1EA),
                    surfaceContainerLow = Color(0xFFFFFDF8),
                    surfaceContainerHigh = Color(0xFFEFEBE3),
                    surfaceContainerHighest = Color(0xFFE8E3D9),
                    outline = outlineLight,
                    outlineVariant = line,
                    error = danger,
                    onError = Color.White,
                    errorContainer = errContainer,
                    onErrorContainer = onErrContainer,
                )
            }
        }
    }

    private fun blend(fg: Color, bg: Color, alpha: Float): Color = Color(
        red = fg.red * alpha + bg.red * (1f - alpha),
        green = fg.green * alpha + bg.green * (1f - alpha),
        blue = fg.blue * alpha + bg.blue * (1f - alpha),
        alpha = 1f,
    )

    val listColors = listOf(
        Color(0xFF4778E8), Color(0xFF3FAE7A), Color(0xFFF2994A), Color(0xFFEB5757),
        Color(0xFF9B51E0), Color(0xFF2D9CDB), Color(0xFFF2C94C), Color(0xFF4F4F4F),
    )

    /** 深色模式按 WCAG 相对亮度/对比度提亮项目色，替代简化 sRGB 线性估算。 */
    fun paint(color: Color, dark: Boolean): Color {
        if (!dark) return color
        val key = color.value.toLong()
        return paintCache.getOrPut(key) {
            val lum = WcagContrast.relativeLuminance(color)
            if (lum >= 0.18 && WcagContrast.contrastRatio(color, cardDark) >= 4.5) color
            else WcagContrast.ensureContrast(color, cardDark, 4.5, preferDarken = false)
        }
    }
}

/** 四域身份糖果色（双端完全一致）：想法暖阳黄 / 待办天空蓝 / 习惯薄荷绿 / 记事珊瑚粉。 */
enum class DomainKind { IDEA, TASK, HABIT, NOTE }

object Candy {
    val idea = Color(0xFFF59E0B)
    val ideaSoft = Color(0xFFFEF3C7)
    val task = Color(0xFF38BDF8)
    val taskSoft = Color(0xFFE0F2FE)
    val habit = Color(0xFF10B981)
    val habitSoft = Color(0xFFD1FAE5)
    val note = Color(0xFFF43F5E)
    val noteSoft = Color(0xFFFFE4E6)

    fun main(kind: DomainKind): Color = when (kind) {
        DomainKind.IDEA -> idea
        DomainKind.TASK -> task
        DomainKind.HABIT -> habit
        DomainKind.NOTE -> note
    }

    /** 未选中图标底色 / 选中高亮胶囊底色（深色下压暗保持纸感）。 */
    fun soft(kind: DomainKind, dark: Boolean): Color {
        val base = when (kind) {
            DomainKind.IDEA -> ideaSoft
            DomainKind.TASK -> taskSoft
            DomainKind.HABIT -> habitSoft
            DomainKind.NOTE -> noteSoft
        }
        return if (dark) {
            Color(
                red = main(kind).red * 0.20f + Pal.cardDark.red * 0.80f,
                green = main(kind).green * 0.20f + Pal.cardDark.green * 0.80f,
                blue = main(kind).blue * 0.20f + Pal.cardDark.blue * 0.80f,
                alpha = 1f,
            )
        } else base
    }

    private val inkCache = ConcurrentHashMap<Int, Color>()
    private val iconTintCache = ConcurrentHashMap<Int, Color>()

    fun clearCaches() {
        inkCache.clear()
        iconTintCache.clear()
    }

    /** 糖果浅底/卡片/画布/侧栏上的文字色，保证 WCAG 2.1 >= 4.5:1。 */
    fun ink(kind: DomainKind, dark: Boolean): Color {
        val key = (kind.ordinal shl 1) or (if (dark) 1 else 0)
        return inkCache.getOrPut(key) {
            val base = if (dark) {
                Color(
                    red = main(kind).red * 0.55f + Color.White.red * 0.45f,
                    green = main(kind).green * 0.55f + Color.White.green * 0.45f,
                    blue = main(kind).blue * 0.55f + Color.White.blue * 0.45f,
                    alpha = 1f,
                )
            } else when (kind) {
                DomainKind.IDEA -> Color(0xFF92500A)
                DomainKind.TASK -> Color(0xFF075985)
                DomainKind.HABIT -> Color(0xFF065F46)
                DomainKind.NOTE -> Color(0xFF9F1239)
            }
            val surfaces = listOf(
                soft(kind, dark),
                Pal.cardColor(dark),
                Pal.canvasColor(dark),
                Pal.sidebarColor(dark),
            )
            val hardest = surfaces.minByOrNull { WcagContrast.contrastRatio(base, it) } ?: return@getOrPut base
            if (WcagContrast.contrastRatio(base, hardest) >= 4.6) base
            else WcagContrast.ensureContrast(base, hardest, 4.6, preferDarken = !dark)
        }
    }

    /** 大号图标 / 主圆点用色，对卡片/画布/侧栏 >= 3.15:1（关键非文本控件标准 3:1）。 */
    fun iconTint(kind: DomainKind, dark: Boolean): Color {
        val key = (kind.ordinal shl 1) or (if (dark) 1 else 0)
        return iconTintCache.getOrPut(key) {
            val base = if (dark) when (kind) {
                DomainKind.IDEA -> Color(0xFFFBBF24)
                DomainKind.TASK -> Color(0xFF38BDF8)
                DomainKind.HABIT -> Color(0xFF34D399)
                DomainKind.NOTE -> Color(0xFFFB7185)
            } else when (kind) {
                DomainKind.IDEA -> Color(0xFFD97706)
                DomainKind.TASK -> Color(0xFF0284C7)
                DomainKind.HABIT -> Color(0xFF059669)
                DomainKind.NOTE -> Color(0xFFE11D48)
            }
            val surfaces = listOf(Pal.cardColor(dark), Pal.canvasColor(dark), Pal.sidebarColor(dark))
            val hardest = surfaces.minByOrNull { WcagContrast.contrastRatio(base, it) } ?: return@getOrPut base
            if (WcagContrast.contrastRatio(base, hardest) >= 3.2) base
            else WcagContrast.ensureContrast(base, hardest, 3.2, preferDarken = !dark)
        }
    }

    /** 计数徽章底色：浅色用深糖果色、深色用提亮后的图标色。 */
    fun badgeBg(kind: DomainKind, dark: Boolean): Color =
        if (dark) iconTint(kind, true) else ink(kind, false)

    /** 计数徽章字色：自动选择白色/深墨色，保证与 [badgeBg] >= 4.5:1。 */
    fun badgeInk(kind: DomainKind, dark: Boolean): Color = WcagContrast.bestOnColor(badgeBg(kind, dark))
}

/** 卡片悬停：上浮 2dp + 柔和暖色阴影加深，离开时回落。 */
@Composable
fun Modifier.hoverLift(hovered: Boolean, shape: Shape = RoundedCornerShape(Pal.radiusCard)): Modifier {
    val lift by animateDpAsState(if (hovered) 2.dp else 0.dp, label = "hover-lift")
    val elevation by animateDpAsState(if (hovered) 10.dp else 1.dp, label = "hover-shadow")
    val warmShadow = if (WcagContrast.relativeLuminance(MaterialTheme.colorScheme.background) < 0.18) {
        Color(0xFF000000)
    } else {
        Color(0xFF8A7355)
    }
    return this
        .offset(y = -lift)
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = warmShadow.copy(alpha = 0.35f),
            spotColor = warmShadow.copy(alpha = 0.45f),
        )
}
