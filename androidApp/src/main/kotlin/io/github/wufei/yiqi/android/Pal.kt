package io.github.wufei.yiqi.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance as relativeLuminance
import androidx.compose.ui.unit.dp

/** 优先级三档与清单常用色，日历/待办/抽屉共用同一份色表（Pal 的职责）。 */
object Pal {
    val priorityNone = Color(0xFFC3CAD8)
    val priorityMid = Color(0xFFF08C00)
    val priorityHigh = Color(0xFFE03131)
    val danger = Color(0xFFE03131)
    var accent by mutableStateOf(Color(0xFF4778EB))

    /** 主题模式（0 跟随系统 1 浅色 2 深色），全局响应式——设置后即时生效，不等重组链。 */
    var themeMode by mutableStateOf(0)

    /** 界面动效开关：true 为动态（呼吸/弹性过渡，默认），false 为静态（零循环动画）。 */
    var dynamicMotion by mutableStateOf(true)

    /** 手账贴纸描边：比原来的 0.75dp 淡线更清楚一点，配纸面底色有铅笔勾边的感觉。 */
    fun softCardBorder(colors: ColorScheme): BorderStroke =
        BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.85f))

    /** 强调色八档（蓝/绿/紫/青/橙/玫红/靛蓝/石墨）；优先级三色不随皮肤变（一个颜色一个含义）。 */
    val accentPresets = listOf(
        Color(0xFF4778EB), Color(0xFF3FAE7A), Color(0xFF9B51E0), Color(0xFF2D9CDB),
        Color(0xFFE8752A), Color(0xFFD64C8B), Color(0xFF5E6AD2), Color(0xFF5F6B7A),
    )
    val accentPresetsDark = listOf(
        Color(0xFF7BA1F7), Color(0xFF6FCF97), Color(0xFFBB86FC), Color(0xFF56CCF2),
        Color(0xFFF5A15C), Color(0xFFE88BC0), Color(0xFF8E97E8), Color(0xFF9AA5B1),
    )
    val accentNames = listOf("蓝色", "绿色", "紫色", "青色", "橙色", "玫红", "靛蓝", "石墨")
    fun applyAccent(index: Int, dark: Boolean) {
        accent = (if (dark) accentPresetsDark else accentPresets)[index.coerceIn(0, accentPresets.lastIndex)]
    }

    fun priority(p: Long): Color = when (p) {
        2L -> priorityMid
        3L -> priorityHigh
        else -> priorityNone
    }

    /** 优先级标签文字色：浅色下用同色系深墨，深色下提亮，保证小字号也能读清。 */
    fun priorityInk(p: Long, dark: Boolean): Color = when (p) {
        2L -> if (dark) Color(0xFFFFB021) else Color(0xFF8A5300)
        3L -> if (dark) Color(0xFFFF8585) else Color(0xFFB0241E)
        else -> if (dark) Color(0xFFA7AEBA) else Color(0xFF6B6152)
    }

    /** 优先级标签底：同色低透明度，作为「色相 + 文字」双通道里的色相通道。 */
    fun priorityTint(p: Long, dark: Boolean): Color = when (p) {
        2L -> (if (dark) Color(0xFFFFB021) else priorityMid).copy(alpha = if (dark) 0.22f else 0.15f)
        3L -> (if (dark) Color(0xFFFF6B6B) else priorityHigh).copy(alpha = if (dark) 0.26f else 0.14f)
        else -> Color.Transparent
    }

    /** 任务勾选圆环色：深色下无优先级用柔和灰，避免过亮刺眼。 */
    fun priorityRing(p: Long, dark: Boolean): Color = when (p) {
        2L -> priorityMid
        3L -> priorityHigh
        else -> if (dark) Color(0xFF5A6270) else priorityNone
    }

    /** 构造随强调色同步的中性灰+强调色容器色表，消除 Material3 默认紫调底色。 */
    fun colorScheme(dark: Boolean): ColorScheme = if (dark) {
        val bg = Color(0xFF111317)
        val surf = Color(0xFF181B21)
        val container = blend(accent, surf, 0.22f)
        val onContainer = blend(accent, Color.White, 0.82f)
        darkColorScheme(
            primary = accent,
            onPrimary = Color(0xFF0E131B),
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = accent,
            onSecondary = Color(0xFF0E131B),
            secondaryContainer = container,
            onSecondaryContainer = onContainer,
            background = bg,
            onBackground = Color(0xFFE8EAEE),
            surface = surf,
            onSurface = Color(0xFFE8EAEE),
            surfaceVariant = Color(0xFF232730),
            onSurfaceVariant = Color(0xFFA0A7B4),
            surfaceContainer = Color(0xFF1B1E25),
            surfaceContainerLow = Color(0xFF15181D),
            surfaceContainerHigh = Color(0xFF22262F),
            surfaceContainerHighest = Color(0xFF2A2F3A),
            outline = Color(0xFF88909E),
            outlineVariant = Color(0xFF2C313C),
            error = Color(0xFFFF6B6B),
            onError = Color(0xFF2B0A0A),
            errorContainer = Color(0xFF4A1D1C),
            onErrorContainer = Color(0xFFFFD9D5),
        )
    } else {
        // 奶油暖白纸面：替换原先偏冷的系统灰底，配暖灰墨色与铅笔描边。
        // 底色保持 #FAF9F5 原值，不掺强调色，避免偏回冷灰。
        val bg = Toy.cream
        val surf = Toy.paper
        val ink = Toy.ink
        val container = blend(accent, surf, 0.14f)
        val onContainer = blend(accent, ink, 0.42f)
        // Material 按钮和聚焦标签共用主色，浅色主题下保留白字的可读性。
        var primary = accent
        while (primary.relativeLuminance() > 0.175f) {
            primary = blend(ink, primary, 0.06f)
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
            surfaceVariant = Color(0xFFF4EFE5),
            onSurfaceVariant = Toy.pencil,
            surfaceContainer = Color(0xFFF7F2E9),
            surfaceContainerLow = Color(0xFFFBF8F1),
            surfaceContainerHigh = Color(0xFFF0EADF),
            surfaceContainerHighest = Color(0xFFE8E1D4),
            outline = Color(0xFF8B8172),
            outlineVariant = Toy.line,
            error = danger,
            onError = Color.White,
            errorContainer = Color(0xFFFFDAD5),
            onErrorContainer = Color(0xFF7A1A12),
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

    /** 深色下抬明度保可读（旧版 Lists.paint 的简化版）。 */
    fun paint(color: Color, dark: Boolean): Color =
        if (dark && color.luminance() < 0.15f) Color(0xFFB9C4D6) else color

    private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
}
