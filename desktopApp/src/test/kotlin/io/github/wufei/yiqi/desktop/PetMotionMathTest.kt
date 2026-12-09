package io.github.wufei.yiqi.desktop

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PetMotionMathTest {

    private val bounds = PetMotionMath.Bounds(left = 0, top = 0, right = 1000, bottom = 1000)
    private val win = 100 to 100

    @Test
    fun `重力让静止的桌宠开始下落`() {
        val r = PetMotionMath.step(
            PetMotionState(100.0, 100.0, 0.0, 0.0),
            win.first, win.second, bounds, 0.016,
        )
        assertTrue(r.state.y > 100.0)
        assertTrue(r.state.vy > 0.0)
        assertEquals(38.4, r.state.vy, 1e-6)
        assertFalse(r.settled)
    }

    @Test
    fun `高速触地会反弹并按系数衰减`() {
        val r = PetMotionMath.step(
            PetMotionState(0.0, 890.0, 0.0, 1000.0),
            win.first, win.second, bounds, 0.016,
        )
        assertTrue(r.bouncedFloor)
        assertEquals(900.0, r.state.y, 1e-6)
        assertTrue(r.state.vy < 0.0)
        assertEquals(-1038.4 * PetMotionMath.FLOOR_RESTITUTION, r.state.vy, 1e-6)
        assertTrue(r.impactSpeed > 1000.0)
    }

    @Test
    fun `低速触地直接吸附并判定停稳`() {
        val r = PetMotionMath.step(
            PetMotionState(0.0, 900.0, 0.0, 10.0),
            win.first, win.second, bounds, 0.016,
        )
        assertFalse(r.bouncedFloor)
        assertEquals(0.0, r.state.vy, 1e-6)
        assertEquals(900.0, r.state.y, 1e-6)
        assertTrue(r.settled)
    }

    @Test
    fun `撞到左墙会被夹回并反向`() {
        val r = PetMotionMath.step(
            PetMotionState(-5.0, 500.0, -400.0, 0.0),
            win.first, win.second, bounds, 0.016,
        )
        assertTrue(r.bouncedWall)
        assertEquals(0.0, r.state.x, 1e-6)
        assertTrue(r.state.vx > 0.0)
    }

    @Test
    fun `速度被上限钳制`() {
        val r = PetMotionMath.step(
            PetMotionState(500.0, 500.0, 99_999.0, -99_999.0),
            win.first, win.second, bounds, 0.016,
        )
        assertTrue(abs(r.state.vx) <= PetMotionMath.MAX_SPEED)
        assertTrue(abs(r.state.vy) <= PetMotionMath.MAX_SPEED)
    }

    @Test
    fun `时间片为零时位置不动`() {
        val r = PetMotionMath.step(
            PetMotionState(300.0, 300.0, 100.0, 200.0),
            win.first, win.second, bounds, 0.0,
        )
        assertEquals(300.0, r.state.x, 1e-9)
        assertEquals(300.0, r.state.y, 1e-9)
    }

    @Test
    fun `贴地滑行会在有限步内停稳`() {
        var state = PetMotionState(0.0, 900.0, 600.0, 0.0)
        var settled = false
        var steps = 0
        while (!settled && steps < 600) {
            val r = PetMotionMath.step(state, win.first, win.second, bounds, 1.0 / 60.0)
            state = r.state
            settled = r.settled
            steps++
        }
        assertTrue(settled, "应在 600 步内停稳")
        assertTrue(steps < 300, "实际用了 $steps 步")
        assertTrue(abs(state.vx) < PetMotionMath.STOP_SPEED)
    }

    @Test
    fun `斜向抛掷会在有限步内停稳且不出界`() {
        var state = PetMotionState(200.0, 300.0, 1400.0, -900.0)
        var settled = false
        var steps = 0
        while (!settled && steps < 2000) {
            val r = PetMotionMath.step(state, win.first, win.second, bounds, 1.0 / 60.0)
            state = r.state
            settled = r.settled
            steps++
            assertTrue(state.x >= -1e-6 && state.x <= 900.0 + 1e-6, "x 越界: ${state.x}")
            assertTrue(state.y >= -1e-6 && state.y <= 900.0 + 1e-6, "y 越界: ${state.y}")
        }
        assertTrue(settled, "斜抛应在 2000 步内停稳，实际 $steps 步仍未停")
    }

    // --- 速度采样 ---

    @Test
    fun `匀速拖动得到成正比的速度`() {
        val sampler = PetVelocitySampler()
        sampler.record(0L, 0, 0)
        sampler.record(50_000_000L, 100, 50)
        val (vx, vy) = sampler.velocity()
        assertEquals(2000.0, vx, 1e-6)
        assertEquals(1000.0, vy, 1e-6)
    }

    @Test
    fun `拖动停顿后再松手速度归零`() {
        val sampler = PetVelocitySampler()
        sampler.record(0L, 0, 0)
        sampler.record(200_000_000L, 500, 500)
        val (vx, vy) = sampler.velocity()
        assertEquals(0.0, vx)
        assertEquals(0.0, vy)
    }

    @Test
    fun `单个采样点速度为零`() {
        val sampler = PetVelocitySampler()
        sampler.record(0L, 42, 42)
        assertEquals(0.0 to 0.0, sampler.velocity())
    }

    @Test
    fun `窗口内多点采样按首尾位移计算`() {
        val sampler = PetVelocitySampler()
        sampler.record(0L, 0, 0)
        sampler.record(40_000_000L, 40, 0)
        sampler.record(80_000_000L, 80, 0)
        val (vx, _) = sampler.velocity()
        assertEquals(1000.0, vx, 1e-6)
    }
}
