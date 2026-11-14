package io.github.wufei.yiqi.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** 优先级三档与清单常用色，日历/待办/抽屉共用同一份色表（Pal 的职责）。 */
object Pal {
    val priorityNone = Color(0xFFC3CAD8)
    val priorityMid = Color(0xFFF08C00)
    val priorityHigh = Color(0xFFE03131)
    val danger = Color(0xFFE03131)
    var accent by mutableStateOf(Color(0xFF4778EB))

    /** 主题模式（0 跟随系统 1 浅色 2 深色），全局响应式——设置后即时生效，不等重组链。 */
    var themeMode by mutableStateOf(0)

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

    val listColors = listOf(
        Color(0xFF4778E8), Color(0xFF3FAE7A), Color(0xFFF2994A), Color(0xFFEB5757),
        Color(0xFF9B51E0), Color(0xFF2D9CDB), Color(0xFFF2C94C), Color(0xFF4F4F4F),
    )

    /** 深色下抬明度保可读（旧版 Lists.paint 的简化版）。 */
    fun paint(color: Color, dark: Boolean): Color =
        if (dark && color.luminance() < 0.15f) Color(0xFFB9C4D6) else color

    private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
}
