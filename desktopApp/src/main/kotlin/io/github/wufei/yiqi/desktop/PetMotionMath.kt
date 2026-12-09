package io.github.wufei.yiqi.desktop

import kotlin.math.abs

/** 桌宠抛掷后的运动状态，坐标单位为 AWT 用户空间（= Compose dp）。 */
data class PetMotionState(
    val x: Double,
    val y: Double,
    val vx: Double,
    val vy: Double,
)

/**
 * 拖拽松手后的惯性 / 重力 / 回弹物理，以及释放速度采样。
 *
 * 全部是纯函数与纯数据，无协程、无窗口、无 Compose 依赖，便于 JVM 单测。
 */
object PetMotionMath {

    /** 重力加速度 px/s²。桌面桌宠用不上真实 9.8，手感偏轻快更讨喜。 */
    const val GRAVITY = 2400.0

    /** 触地反射系数：0.34 大概弹两下就停，既有弹性又不吵。 */
    const val FLOOR_RESTITUTION = 0.34

    /** 左右撞墙反射系数，比地面更弹，甩到边上会明显回弹。 */
    const val WALL_RESTITUTION = 0.55

    /** 贴地滑动摩擦（每步衰减），避免落地后一路滑到屏幕另一头。 */
    const val FLOOR_FRICTION = 0.86

    /** 空气阻力，每步衰减。 */
    const val AIR_DRAG = 0.999

    /** 速度上限，防止甩出多屏边界时瞬移。 */
    const val MAX_SPEED = 3200.0

    /** 水平速度低于这个值且已贴地，视为停稳。 */
    const val STOP_SPEED = 25.0

    /** 低于这个落地速度不反弹，直接吸附地面。 */
    const val LANDING_SPEED = 120.0

    /** 单步最大时间片，防止卡顿后一次穿过地面。 */
    const val MAX_DT = 0.032

    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    data class StepResult(
        val state: PetMotionState,
        val bouncedFloor: Boolean = false,
        val bouncedWall: Boolean = false,
        val impactSpeed: Double = 0.0,
        val settled: Boolean = false,
    )

    /**
     * 推进一帧。
     *
     * @param winW / @param winH 窗口尺寸（用户空间），用于把「窗口右下角」对齐工作区边界。
     */
    fun step(
        state: PetMotionState,
        winW: Int,
        winH: Int,
        bounds: Bounds,
        dtSeconds: Double,
    ): StepResult {
        val dt = dtSeconds.coerceIn(0.0, MAX_DT)
        val maxX = (bounds.right - winW).toDouble().coerceAtLeast(bounds.left.toDouble())
        val maxY = (bounds.bottom - winH).toDouble().coerceAtLeast(bounds.top.toDouble())

        var vx = (state.vx * AIR_DRAG).coerceIn(-MAX_SPEED, MAX_SPEED)
        var vy = (state.vy + GRAVITY * dt).coerceIn(-MAX_SPEED, MAX_SPEED)
        var x = state.x + vx * dt
        var y = state.y + vy * dt

        var bouncedWall = false
        var bouncedFloor = false
        var impactSpeed = 0.0

        when {
            x < bounds.left -> {
                x = bounds.left.toDouble()
                vx = -vx * WALL_RESTITUTION
                bouncedWall = true
            }
            x > maxX -> {
                x = maxX
                vx = -vx * WALL_RESTITUTION
                bouncedWall = true
            }
        }

        when {
            y > maxY -> {
                y = maxY
                impactSpeed = abs(vy)
                if (impactSpeed >= LANDING_SPEED) {
                    vy = -vy * FLOOR_RESTITUTION
                    bouncedFloor = true
                } else {
                    vy = 0.0
                }
                vx *= FLOOR_FRICTION
            }
            y < bounds.top -> {
                y = bounds.top.toDouble()
                vy = -vy * WALL_RESTITUTION
            }
        }

        val grounded = y >= maxY - 1e-6
        val settled = grounded && vy == 0.0 && abs(vx) < STOP_SPEED

        return StepResult(
            state = PetMotionState(x, y, vx, vy),
            bouncedFloor = bouncedFloor,
            bouncedWall = bouncedWall,
            impactSpeed = impactSpeed,
            settled = settled,
        )
    }
}

/**
 * 释放速度采样器：只保留最近 [windowNanos] 内的拖动样本。
 *
 * 这样「拖到位置后停顿再松手」不会因为整段位移被算成速度而误触发抛掷。
 */
class PetVelocitySampler(
    private val windowNanos: Long = 100_000_000L,
) {
    private data class Sample(val timeNanos: Long, val x: Int, val y: Int)

    private val samples = ArrayDeque<Sample>()

    fun reset() {
        samples.clear()
    }

    fun record(timeNanos: Long, x: Int, y: Int) {
        samples.addLast(Sample(timeNanos, x, y))
        while (samples.isNotEmpty() && timeNanos - samples.first().timeNanos > windowNanos) {
            samples.removeFirst()
        }
        while (samples.size > 64) {
            samples.removeFirst()
        }
    }

    /** @return 用户空间 px/s；样本不足时返回 0。 */
    fun velocity(): Pair<Double, Double> {
        if (samples.size < 2) return 0.0 to 0.0
        val first = samples.first()
        val last = samples.last()
        val dt = (last.timeNanos - first.timeNanos) / 1_000_000_000.0
        if (dt <= 1e-6) return 0.0 to 0.0
        val vx = (last.x - first.x) / dt
        val vy = (last.y - first.y) / dt
        return vx.coerceIn(-PetMotionMath.MAX_SPEED, PetMotionMath.MAX_SPEED) to
            vy.coerceIn(-PetMotionMath.MAX_SPEED, PetMotionMath.MAX_SPEED)
    }
}
