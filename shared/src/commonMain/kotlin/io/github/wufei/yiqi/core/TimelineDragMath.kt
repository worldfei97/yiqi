package io.github.wufei.yiqi.core

import kotlin.math.roundToInt

/**
 * 日历时间轴（周/日视图）拖拽调时的纯计算逻辑：
 * - 15 分钟步进吸附；
 * - 整体上下平移（保持原时长，钳制在当天 00:00 ~ 23:45 / 24:00）；
 * - 底部边缘拖拽调整时长（保持开始时间不变，最短 15 分钟，最晚 24:00）。
 */
object TimelineDragMath {
    const val DAY_MINUTES = 24 * 60
    const val STEP_MINUTES = 15
    const val MAX_START_MINUTE = DAY_MINUTES - STEP_MINUTES // 23:45 = 1425

    data class RangeMinutes(
        val startMinute: Int,
        val endMinute: Int?,
    )

    /** 将垂直像素偏移换算为按步进对齐的分钟增量。 */
    fun snapDeltaMinutes(deltaPx: Float, pxPerMin: Float, step: Int = STEP_MINUTES): Int {
        if (pxPerMin <= 0f || step <= 0) return 0
        val rawMinutes = deltaPx / pxPerMin
        return (rawMinutes / step).roundToInt() * step
    }

    /** 将给定分钟数按 15 分钟步进就近对齐。 */
    fun snapMinute(minute: Int, step: Int = STEP_MINUTES): Int {
        if (step <= 0) return minute
        return ((minute.toFloat() / step).roundToInt()) * step
    }

    /**
     * 整体平移日程时间段：
     * - 原任务无结束时间（origEndMinute == null）：仅移动开始时间，钳制在 [0, 1425]（00:00 ~ 23:45）；
     * - 原任务有结束时间：保持原时长 duration 不变，并确保结束时间不超过 24:00（1440）。
     */
    fun moveRange(
        origStartMinute: Int,
        origEndMinute: Int?,
        deltaPx: Float,
        pxPerMin: Float,
        step: Int = STEP_MINUTES,
    ): RangeMinutes {
        val delta = snapDeltaMinutes(deltaPx, pxPerMin, step)
        if (origEndMinute == null) {
            val newStart = (origStartMinute + delta).coerceIn(0, MAX_START_MINUTE)
            return RangeMinutes(newStart, null)
        }
        val duration = (origEndMinute - origStartMinute).coerceAtLeast(step)
        val maxStart = (DAY_MINUTES - duration).coerceIn(0, MAX_START_MINUTE)
        val newStart = (origStartMinute + delta).coerceIn(0, maxStart)
        val newEnd = (newStart + duration).coerceAtMost(DAY_MINUTES)
        return RangeMinutes(newStart, newEnd)
    }

    /**
     * 拖拽卡片底边调整结束时间（时长）：
     * - 保持 origStartMinute 不变；
     * - 按 15 分钟步进缩放，最短时长 15 分钟，最晚 24:00（1440）。
     */
    fun resizeEnd(
        origStartMinute: Int,
        origEndMinute: Int?,
        defaultDurationMinutes: Int = 45,
        deltaPx: Float,
        pxPerMin: Float,
        step: Int = STEP_MINUTES,
    ): RangeMinutes {
        val start = origStartMinute.coerceIn(0, MAX_START_MINUTE)
        val baseEnd = (origEndMinute ?: (start + defaultDurationMinutes)).coerceIn(start + step, DAY_MINUTES)
        val delta = snapDeltaMinutes(deltaPx, pxPerMin, step)
        val newEnd = snapMinute(baseEnd + delta, step).coerceIn(start + step, DAY_MINUTES)
        return RangeMinutes(start, newEnd)
    }

    /** 格式化当天分钟数为 HH:mm（1440 显示为 24:00）。 */
    fun formatMinutes(minute: Int): String {
        val clamped = minute.coerceIn(0, DAY_MINUTES)
        val h = clamped / 60
        val m = clamped % 60
        val hh = if (h < 10) "0$h" else "$h"
        val mm = if (m < 10) "0$m" else "$m"
        return "$hh:$mm"
    }
}
