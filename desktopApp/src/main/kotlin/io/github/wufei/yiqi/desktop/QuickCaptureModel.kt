@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Db
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import java.util.UUID
import kotlin.time.Instant

enum class QuickCaptureMode {
    IDEA,
    TASK,
}

internal data class QuickCaptureTaskPreview(
    val title: String,
    val dueMillis: Long,
    val endMillis: Long?,
    val priority: Long,
    val hasExplicitDateOrTime: Boolean,
    val summaryLabel: String,
)

internal fun parseQuickCaptureTask(
    raw: String,
    nowMillis: Long,
    zone: TimeZone = desktopZone,
): QuickCaptureTaskPreview? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val parsed = QuickAdd.parse(trimmed, nowMillis, zone)
    val hasExplicit = parsed.due > 0L
    // 四域正交模型：普通待办必带日期；未显式输入日期时默认安排到今天。
    val dueMillis = if (hasExplicit) parsed.due else TaskTime.defaultTodayDueMillis(nowMillis, zone)
    val endMillis = parsed.end.takeIf { hasExplicit && it > dueMillis }
    val priority = parsed.priority.toLong().coerceIn(0L, 3L)
    val title = parsed.title.trim().ifBlank { trimmed }

    val today = TaskTime.localDateOf(nowMillis, zone)
    val tomorrow = today.plus(DatePeriod(days = 1))
    val dueDate = TaskTime.localDateOf(dueMillis, zone)
    val dateLabel = when (dueDate) {
        today -> "今天"
        tomorrow -> "明天"
        else -> "${dueDate.month.number}月${dueDate.day}日"
    }
    fun formatClock(ms: Long): String {
        val dt = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone)
        return "%02d:%02d".format(dt.hour, dt.minute)
    }
    val startTime = formatClock(dueMillis)
    val timeLabel = if (endMillis != null) {
        "$startTime–${formatClock(endMillis)}"
    } else {
        startTime
    }
    val parts = buildList {
        add("$dateLabel $timeLabel")
        if (priority > 0L) add(Pal.priorityFullLabel(priority))
        add("准点提醒")
    }
    return QuickCaptureTaskPreview(
        title = title,
        dueMillis = dueMillis,
        endMillis = endMillis,
        priority = priority,
        hasExplicitDateOrTime = hasExplicit,
        summaryLabel = parts.joinToString(" · "),
    )
}

internal fun saveQuickCaptureTask(
    db: Db,
    preview: QuickCaptureTaskPreview,
    nowMillis: Long,
): Long {
    val uuid = UUID.randomUUID().toString()
    var insertedId = -1L
    db.yiqi.transaction {
        db.yiqi.tasksQueries.insertOneOff(
            title = preview.title,
            note = "",
            priority = preview.priority,
            private_ = 0L,
            created = nowMillis,
            due = preview.dueMillis,
            end = preview.endMillis,
            list_id = null,
            uuid = uuid,
            updated_at = nowMillis,
        )
        insertedId = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
        Reminds.replace(db, insertedId, listOf(0))
    }
    return insertedId
}
