package io.github.wufei.yiqi.android

import androidx.compose.ui.graphics.Color

/** 优先级三档与清单常用色，日历/待办/抽屉共用同一份色表（Pal 的职责）。 */
object Pal {
    val priorityNone = Color(0xFFC3CAD8)
    val priorityMid = Color(0xFFF08C00)
    val priorityHigh = Color(0xFFE03131)
    val danger = Color(0xFFE03131)
    val accent = Color(0xFF4778EB)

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
