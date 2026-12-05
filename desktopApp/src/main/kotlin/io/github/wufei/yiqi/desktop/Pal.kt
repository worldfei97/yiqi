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
import androidx.compose.ui.graphics.luminance as relativeLuminance
import androidx.compose.ui.unit.dp

/**
 * 桌面端语义色表：与 Android v1.0 共用「奶油暖白 + 四域糖果分色」视觉基因。
 *
 * 底色层次（暖调纸感分层）：
 * - 侧边导航：[sidebar] 暖米白
 * - 主内容画布：[canvas] 奶油暖白
 * - 卡片 / 输入框 / 浮层：纯白 + 1.5dp 暖灰描边 + 柔和投影
 */
object Pal {
    val priorityLow = Color(0xFF64748B)
    val priorityLowDark = Color(0xFF8FA0B5)
    val priorityNone = priorityLow
    val priorityMid = Color(0xFFF08C00)
    val priorityHigh = Color(0xFFE03131)
    val danger = Color(0xFFE5484D)

    // —— 暖纸底层次 ——
    val sidebar = Color(0xFFF5F3EE)
    val canvas = Color(0xFFFAF9F5)
    val card = Color(0xFFFFFFFF)
    val line = Color(0xFFEAE6DF)

    val sidebarDark = Color(0xFF17140F)
    val canvasDark = Color(0xFF14120E)
    val cardDark = Color(0xFF1E1A15)
    val lineDark = Color(0xFF322B23)

    var themeMode by mutableIntStateOf(0) // 0 跟随系统 1 浅色 2 深色
    var accentIndex by mutableIntStateOf(0)
    var accent by mutableStateOf(Color(0xFF38BDF8))

    /** 界面动效开关：true 为动态（小栖呼吸 + 删除粒子消散），false 为静态（零循环动画）。 */
    var dynamicMotion by mutableStateOf(true)

    /** 卡片统一大圆角；按钮与搜索框用 [radiusCapsule] 胶囊。 */
    val radiusCard = 20.dp
    val radiusCardSmall = 16.dp
    val radiusChip = 14.dp
    val radiusCapsule = 999.dp

    fun softCardBorder(colors: ColorScheme): BorderStroke =
        BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.9f))

    fun sidebarColor(dark: Boolean): Color = if (dark) sidebarDark else sidebar
    fun canvasColor(dark: Boolean): Color = if (dark) canvasDark else canvas
    fun cardColor(dark: Boolean): Color = if (dark) cardDark else card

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

    fun priority(p: Long): Color = when (p) {
        2L -> priorityMid
        3L -> priorityHigh
        else -> priorityLow
    }

    fun priorityRing(p: Long, dark: Boolean): Color = when (p) {
        2L -> priorityMid
        3L -> priorityHigh
        else -> if (dark) priorityLowDark else priorityLow
    }

    fun colorScheme(dark: Boolean): ColorScheme = if (dark) {
        val bg = canvasDark
        val surf = cardDark
        val container = blend(accent, surf, 0.24f)
        val onContainer = blend(accent, Color.White, 0.84f)
        darkColorScheme(
            primary = accent,
            onPrimary = Color(0xFF10100E),
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = accent,
            onSecondary = Color(0xFF10100E),
            secondaryContainer = container,
            onSecondaryContainer = onContainer,
            background = bg,
            onBackground = Color(0xFFEDE7DC),
            surface = surf,
            onSurface = Color(0xFFEDE7DC),
            surfaceVariant = Color(0xFF241F19),
            onSurfaceVariant = Color(0xFFA79D8E),
            surfaceContainer = Color(0xFF201C17),
            surfaceContainerLow = Color(0xFF191511),
            surfaceContainerHigh = Color(0xFF26211B),
            surfaceContainerHighest = Color(0xFF2E2820),
            outline = Color(0xFF8C8273),
            outlineVariant = lineDark,
            error = Color(0xFFFF7A7A),
        )
    } else {
        val bg = canvas
        val surf = card
        val ink = Color(0xFF2E2A24)
        val container = blend(accent, surf, 0.16f)
        val onContainer = blend(accent, ink, 0.5f)
        var primary = accent
        while (primary.relativeLuminance() > 0.22f) {
            primary = blend(ink, primary, 0.07f)
        }
        lightColorScheme(
            primary = primary,
            onPrimary = Color.White,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = primary,
            onSecondary = Color.White,
            secondaryContainer = container,
            onSecondaryContainer = onContainer,
            background = bg,
            onBackground = ink,
            surface = surf,
            onSurface = ink,
            surfaceVariant = Color(0xFFF2EEE6),
            onSurfaceVariant = Color(0xFF6B6459),
            surfaceContainer = Color(0xFFF4F1EA),
            surfaceContainerLow = Color(0xFFFFFDF8),
            surfaceContainerHigh = Color(0xFFEFEBE3),
            surfaceContainerHighest = Color(0xFFE8E3D9),
            outline = Color(0xFF9A9184),
            outlineVariant = line,
            error = danger,
        )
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

    fun paint(color: Color, dark: Boolean): Color =
        if (dark && color.luminance() < 0.15f) Color(0xFFB9C4D6) else color

    private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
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

    /** 糖果浅底上的深色文字 / 图标。 */
    fun ink(kind: DomainKind, dark: Boolean): Color = if (dark) {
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
}

/** 卡片悬停：上浮 2dp + 柔和暖色阴影加深，离开时回落。 */
@Composable
fun Modifier.hoverLift(hovered: Boolean, shape: Shape = RoundedCornerShape(Pal.radiusCard)): Modifier {
    val lift by animateDpAsState(if (hovered) 2.dp else 0.dp, label = "hover-lift")
    val elevation by animateDpAsState(if (hovered) 10.dp else 1.dp, label = "hover-shadow")
    val warmShadow = if (MaterialTheme.colorScheme.background.luminanceValue() < 0.3f) {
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

private fun Color.luminanceValue(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
