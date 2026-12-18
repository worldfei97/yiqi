package io.github.wufei.yiqi.desktop

import kotlinx.datetime.LocalDate

// 待办列表多选、全选与未来 7 天拖放命中纯函数（从 TasksPane.kt 拆出，行为保持不变）。

/**
 * 批量/多选行点击纯函数：
 * - Shift + 有效锚点：按当前可见顺序闭区间连选，锚点保持在原处；
 * - Ctrl：切换单条并把锚点移到点击项；
 * - 无修饰键（多选态单击）：切换单条；
 * - 点击不在可见集合内的脏 ID 时安全返回原状态。
 */
internal fun updateSelectionOnRowClick(
    visibleIds: List<Long>,
    selectedIds: Set<Long>,
    anchorId: Long?,
    clickedId: Long,
    ctrlPressed: Boolean,
    shiftPressed: Boolean,
): Pair<Set<Long>, Long?> {
    val clickedIndex = visibleIds.indexOf(clickedId)
    if (clickedIndex < 0) return selectedIds to anchorId
    if (shiftPressed) {
        val anchorIndex = anchorId?.let { visibleIds.indexOf(it) } ?: -1
        if (anchorIndex >= 0) {
            val from = minOf(anchorIndex, clickedIndex)
            val to = maxOf(anchorIndex, clickedIndex)
            val range = visibleIds.subList(from, to + 1).toSet()
            return (selectedIds + range) to anchorId
        }
        return (selectedIds + clickedId) to clickedId
    }
    if (ctrlPressed) {
        val next = if (clickedId in selectedIds) selectedIds - clickedId else selectedIds + clickedId
        return next to clickedId
    }
    val next = if (clickedId in selectedIds) selectedIds - clickedId else selectedIds + clickedId
    return next to clickedId
}

/** Ctrl+A：只全选当前筛选后真实可见的待办 ID。 */
internal fun selectAllVisible(visibleIds: List<Long>): Set<Long> = visibleIds.toSet()

/**
 * 未来 7 天拖动改期命中纯函数：
 * - 所有坐标均为根坐标 y；[dayHeaderTopY] 记录每个自然日（含空日分区）分组头的 topY；
 * - 指针位于逾期区（[overdueBottomY] 及其上方）或高于首个日期分区时返回 null，绝不把任务误改到逾期组；
 * - 否则命中满足 topY <= pointerY 的最后一个可见日期分区。
 */
internal fun resolveWeekDropDate(
    dayHeaderTopY: Map<LocalDate, Float>,
    pointerY: Float,
    overdueBottomY: Float? = null,
): LocalDate? {
    if (overdueBottomY != null && pointerY <= overdueBottomY) return null
    val ordered = dayHeaderTopY.entries.sortedBy { it.value }
    if (ordered.isEmpty()) return null
    if (pointerY < ordered.first().value) return null
    return ordered.lastOrNull { pointerY >= it.value }?.key
}
