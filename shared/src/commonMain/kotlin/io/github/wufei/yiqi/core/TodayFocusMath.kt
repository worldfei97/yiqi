package io.github.wufei.yiqi.core

/**
 * 「今日重点」名额计算的纯函数（双端共用）：
 * 仅统计当前今日视图内仍有效且未完成的任务，已完成 / 已删除 / 已改期 / 非今日的旧 ID 自动裁剪，
 * 避免过期 ID 占满 3 个名额导致无法继续星标。
 */
object TodayFocusMath {
    const val MAX_COUNT = 3

    fun prune(
        ids: List<Long>,
        validTodayUndoneIds: Set<Long>? = null,
        maxCount: Int = MAX_COUNT,
    ): List<Long> {
        val base = ids.asSequence().filter { it > 0L }.distinct()
        val filtered = if (validTodayUndoneIds == null) base else base.filter { it in validTodayUndoneIds }
        return filtered.take(maxCount).toList()
    }

    /**
     * 切换重点标记：先按 [validTodayUndoneIds] 裁剪失效项，再判断是否已达上限。
     * 返回 (是否成功接受, 更新后的列表)；已满且为新增时返回 `false to 裁剪后的列表`。
     */
    fun toggle(
        currentIds: List<Long>,
        taskId: Long,
        validTodayUndoneIds: Set<Long>? = null,
        maxCount: Int = MAX_COUNT,
    ): Pair<Boolean, List<Long>> {
        val current = prune(currentIds, validTodayUndoneIds, maxCount)
        return when {
            taskId in current -> true to (current - taskId)
            current.size >= maxCount -> false to current
            else -> true to (current + taskId)
        }
    }
}
