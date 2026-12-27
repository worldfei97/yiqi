package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.PickerDate
import io.github.wufei.yiqi.core.ProjectMath
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant

/** 执行状态与跟进日期 UI 工具：与桌面端 `ProjectKanbanBoard` 口径 100% 一致（follow_up_date 为本地 09:00 毫秒时间戳）。 */
internal fun execStatusLabel(status: Long): String = when (status) {
    ProjectMath.TaskExecStatus.IN_PROGRESS -> "进行中"
    ProjectMath.TaskExecStatus.WAITING -> "等待反馈"
    ProjectMath.TaskExecStatus.DONE -> "已完成"
    else -> "待处理"
}

internal fun followUpMillisAt(date: LocalDate): Long =
    date.atTime(9, 0).toInstant(Ui.zone).toEpochMilliseconds()

internal fun followUpDateText(millis: Long?): String {
    if (millis == null) return ""
    val d = Ui.local(millis).date
    return "${d.month.number}月${d.day}日"
}

@Composable
internal fun execStatusTint(status: Long, dark: Boolean): Pair<Color, Color> = when (status) {
    ProjectMath.TaskExecStatus.IN_PROGRESS -> {
        val base = if (dark) Color(0xFF7BA1F7) else Color(0xFF4778EB)
        base.copy(alpha = if (dark) 0.22f else 0.14f) to (if (dark) Color(0xFFAAC4FF) else Color(0xFF2851B8))
    }
    ProjectMath.TaskExecStatus.WAITING -> {
        val base = if (dark) Color(0xFFFFB021) else Color(0xFFF08C00)
        base.copy(alpha = if (dark) 0.22f else 0.15f) to (if (dark) Color(0xFFFFCC6B) else Color(0xFF8A5300))
    }
    ProjectMath.TaskExecStatus.DONE -> {
        val mint = toyTint(ToyKind.MINT)
        mint.fill to mint.content
    }
    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) to MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun ExecStatusBadge(
    execStatus: Long,
    done: Long,
    followUpDate: Long?,
    dark: Boolean,
    onClick: (() -> Unit)? = null,
) {
    val norm = ProjectMath.TaskExecStatus.normalize(execStatus, done)
    if (norm != ProjectMath.TaskExecStatus.IN_PROGRESS && norm != ProjectMath.TaskExecStatus.WAITING) return
    val (bg, fg) = execStatusTint(norm, dark)
    val label = if (norm == ProjectMath.TaskExecStatus.WAITING && followUpDate != null) {
        "等待反馈 · 跟进 ${followUpDateText(followUpDate)}"
    } else {
        execStatusLabel(norm)
    }
    val mod = Modifier
        .clip(RoundedCornerShape(50))
        .background(bg)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 9.dp, vertical = 3.dp)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = mod) {
        Box(Modifier.size(6.dp).background(fg, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

@Composable
internal fun ExecStatusPickerDialog(
    current: Long,
    dark: Boolean,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val choices = listOf(
        ProjectMath.TaskExecStatus.TODO to "待处理",
        ProjectMath.TaskExecStatus.IN_PROGRESS to "进行中",
        ProjectMath.TaskExecStatus.WAITING to "等待反馈",
        ProjectMath.TaskExecStatus.DONE to "已完成",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("执行状态") },
        text = {
            Column {
                choices.forEach { (value, label) ->
                    val (_, fg) = execStatusTint(value, dark)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(value); onDismiss() }
                            .padding(horizontal = 4.dp),
                    ) {
                        RadioButton(selected = current == value, onClick = { onSelect(value); onDismiss() })
                        Box(Modifier.size(8.dp).background(fg, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(label, fontSize = 15.sp, fontWeight = if (current == value) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowUpDatePickerDialog(
    currentMillis: Long?,
    onSelect: (Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    var showDatePick by remember { mutableStateOf(false) }
    val today = remember { Ui.local(System.currentTimeMillis()).date }
    val daysToNextMonday = ((DayOfWeek.MONDAY.ordinal - today.dayOfWeek.ordinal) + 7).let { if (it == 0) 7 else it }
    val quickOptions = listOf(
        "明天" to today.plus(DatePeriod(days = 1)),
        "3 天后" to today.plus(DatePeriod(days = 3)),
        "下周一" to today.plus(DatePeriod(days = daysToNextMonday)),
    )

    if (showDatePick) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = PickerDate.localMillisToUtcPickerMillis(
                currentMillis ?: followUpMillisAt(today.plus(DatePeriod(days = 1))),
            ),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePick = false; onDismiss() },
            confirmButton = {
                TextButton(onClick = {
                    val picked = state.selectedDateMillis
                    if (picked != null) {
                        val ld = java.time.Instant.ofEpochMilli(picked).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        onSelect(followUpMillisAt(LocalDate(ld.year, ld.monthValue, ld.dayOfMonth)))
                    }
                    showDatePick = false
                    onDismiss()
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showDatePick = false; onDismiss() }) { Text("取消") } },
        ) { DatePicker(state) }
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("跟进日期") },
        text = {
            Column {
                quickOptions.forEach { (label, date) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(followUpMillisAt(date)); onDismiss() }
                            .padding(horizontal = 8.dp),
                    ) {
                        Text(label, fontSize = 15.sp)
                        Text("${date.month.number}月${date.day}日", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showDatePick = true }
                        .padding(horizontal = 8.dp),
                ) { Text("选择日期…", fontSize = 15.sp) }
                if (currentMillis != null) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(null); onDismiss() }
                            .padding(horizontal = 8.dp),
                    ) { Text("清除跟进日期", fontSize = 15.sp, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
