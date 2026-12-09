package io.github.wufei.yiqi.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PetSeatMathTest {

    // 276x354 的桌宠窗口，底部留白 28：脚底在 y + 326
    private val winW = 276
    private val winH = 354
    private val feetOffset = 28

    private fun candidate(
        hwnd: Long = 1L,
        left: Int = 0,
        top: Int = 530,
        right: Int = 1920,
        bottom: Int = 1080,
    ) = SeatCandidate(hwnd, left, top, right, bottom)

    @Test
    fun `脚底贴近窗口上沿时落座`() {
        val seat = PetSeatMath.findSeat(
            petX = 100, petY = 200,
            winW = winW, winH = winH,
            feetOffsetFromBottom = feetOffset,
            candidates = listOf(candidate()),
        )
        assertNotNull(seat)
        assertEquals(1L, seat.hwnd)
        assertEquals(100, seat.x)
        // 脚底刚好落在窗口上沿
        assertEquals(530, seat.y + winH - feetOffset)
        assertEquals(204, seat.y)
        assertEquals(100, seat.dx)
        assertEquals(204 - 530, seat.dy)
    }

    @Test
    fun `垂直距离超出容差就不落座`() {
        val seat = PetSeatMath.findSeat(
            petX = 100, petY = 100, // 脚底 100+326=426，离 530 差 104
            winW = winW, winH = winH,
            feetOffsetFromBottom = feetOffset,
            candidates = listOf(candidate()),
        )
        assertNull(seat)
    }

    @Test
    fun `水平方向不在窗口跨度内就不落座`() {
        // 脚底 x = 100+138 = 238，窗口从 300 开始
        val seat = PetSeatMath.findSeat(
            petX = 100, petY = 200,
            winW = winW, winH = winH,
            feetOffsetFromBottom = feetOffset,
            candidates = listOf(candidate(left = 300)),
        )
        assertNull(seat)
    }

    @Test
    fun `窗口太窄不落座`() {
        val seat = PetSeatMath.findSeat(
            petX = 100, petY = 200,
            winW = winW, winH = winH,
            feetOffsetFromBottom = feetOffset,
            candidates = listOf(candidate(left = 0, right = 100)),
        )
        assertNull(seat)
    }

    @Test
    fun `贴近屏幕顶部的窗口不落座`() {
        // 最大化窗口顶边在 0，坐上去角色会整个出屏
        val seat = PetSeatMath.findSeat(
            petX = 100, petY = 0,
            winW = winW, winH = winH,
            feetOffsetFromBottom = feetOffset,
            minSeatTop = 40,
            candidates = listOf(candidate(top = 0, bottom = 1080)),
        )
        assertNull(seat)
    }

    @Test
    fun `多个候选时优先最上层的窗口`() {
        val front = candidate(hwnd = 11L, top = 528)
        val behind = candidate(hwnd = 22L, top = 532)
        val seat = PetSeatMath.findSeat(
            petX = 100, petY = 200,
            winW = winW, winH = winH,
            feetOffsetFromBottom = feetOffset,
            verticalTolerance = 40,
            candidates = listOf(front, behind),
        )
        assertEquals(11L, seat?.hwnd)
    }

    @Test
    fun `缩放后的窗口也能正确对齐脚底`() {
        // 1.25 倍：276x354 -> 345x408，底部留白 35，脚底在 y + 373
        val seat = PetSeatMath.findSeat(
            petX = 40, petY = 0,
            winW = 345, winH = 408,
            feetOffsetFromBottom = 35,
            candidates = listOf(candidate(top = 380, bottom = 1200)),
        )
        assertNotNull(seat)
        assertEquals(380, seat.y + 408 - 35)
        assertEquals(7, seat.y)
    }

    @Test
    fun `没有候选窗口时返回 null`() {
        assertNull(
            PetSeatMath.findSeat(
                petX = 0, petY = 0,
                winW = winW, winH = winH,
                feetOffsetFromBottom = feetOffset,
                candidates = emptyList(),
            ),
        )
    }
}
