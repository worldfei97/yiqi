package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.currentTimeMillis
import io.github.wufei.yiqi.db.randomUuid

/** 提醒 = 任务时刻前多少分钟，可选一次性贪睡（snooze）。旧版 Reminds.java 的 Kotlin 平移。 */
object Reminds {
    val PRESETS = intArrayOf(5, 30, 60, 1440, 10080)
    val PRESET_NAMES = arrayOf("提前 5 分钟", "提前 30 分钟", "提前 1 小时", "提前 1 天", "提前 1 周")

    fun load(db: Db, task: Long): List<Int> =
        db.yiqi.remindersQueries.selectMinutesForTask(task).executeAsList().map { it.toInt() }

    /** 整组替换提醒偏移（编辑器保存路径）：软删旧行保留墓碑，新行补齐 UUID 与时间戳。 */
    fun replace(
        db: Db,
        task: Long,
        minutes: List<Int>,
        nowMillis: Long = currentTimeMillis(),
    ) {
        val yiqi = db.yiqi
        yiqi.transaction {
            yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, task)
            minutes.forEach {
                yiqi.remindersQueries.insertReminderFull(
                    task = task,
                    minutes = it.toLong(),
                    snooze = null,
                    deleted = 0L,
                    uuid = randomUuid(),
                    updated_at = nowMillis,
                )
            }
        }
    }

    /** 规则的偏移表以逗号分隔存放。 */
    fun parse(text: String?): List<Int> {
        val minutes = ArrayList<Int>()
        if (text == null || text.isEmpty()) return minutes
        for (part in text.split(",")) {
            val n = part.trim().toIntOrNull() ?: continue
            minutes.add(n)
        }
        return minutes
    }

    fun join(minutes: List<Int>): String = minutes.joinToString(",")

    fun label(minutes: List<Int>): String =
        if (minutes.isEmpty()) "无" else minutes.joinToString(" · ") { name(it) }

    fun name(minutes: Int): String {
        // 0 不再进选择器，但旧任务还带着它
        if (minutes == 0) return "准时"
        for (i in PRESETS.indices) if (PRESETS[i] == minutes) return PRESET_NAMES[i]
        if (minutes % 1440 == 0) return "提前 " + minutes / 1440 + " 天"
        if (minutes % 60 == 0) return "提前 " + minutes / 60 + " 小时"
        return "提前 $minutes 分钟"
    }
}
