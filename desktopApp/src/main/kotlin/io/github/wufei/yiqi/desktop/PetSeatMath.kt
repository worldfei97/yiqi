package io.github.wufei.yiqi.desktop

import kotlin.math.abs

/** 一个可落座的顶层窗口（用户空间坐标，已按桌宠所在显示器的 DPI 换算）。 */
data class SeatCandidate(
    val hwnd: Long,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/** 命中后的落座结果；dx/dy 是桌宠窗口相对目标窗口左上角的偏移，用于跟随。 */
data class PetSeat(
    val hwnd: Long,
    val x: Int,
    val y: Int,
    val dx: Int,
    val dy: Int,
)

/**
 * 「坐在窗口上沿」的几何判定。
 *
 * 纯函数：候选窗口按 z 序由前到后传入，命中第一个即可，天然优先选最上层的窗口。
 */
object PetSeatMath {

    fun findSeat(
        petX: Int,
        petY: Int,
        winW: Int,
        winH: Int,
        feetOffsetFromBottom: Int,
        minSeatTop: Int = Int.MIN_VALUE,
        horizontalInset: Int = 24,
        verticalTolerance: Int = 28,
        candidates: List<SeatCandidate>,
    ): PetSeat? {
        if (winW <= 0 || winH <= 0 || candidates.isEmpty()) return null

        val feetX = petX + winW / 2
        val feetY = petY + winH - feetOffsetFromBottom

        for (c in candidates) {
            // 太靠近屏幕顶部的窗口（最大化窗口等）坐上去角色会整个出屏
            if (c.top < minSeatTop) continue
            // 窗口太窄，坐着会悬空
            if (c.right - c.left < winW / 2) continue
            if (feetX < c.left + horizontalInset || feetX > c.right - horizontalInset) continue
            if (abs(feetY - c.top) > verticalTolerance) continue

            val y = c.top - (winH - feetOffsetFromBottom)
            return PetSeat(hwnd = c.hwnd, x = petX, y = y, dx = petX - c.left, dy = y - c.top)
        }
        return null
    }
}
