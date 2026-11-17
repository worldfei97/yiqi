package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import java.util.UUID

/**
 * 共用任务详情：新增、修改、日期时间、结束时间、优先级、提醒、重复。
 * 待办不再有清单维度（想法/待办/记事三域模型）。
 * 单实例的修改不动整组规则；「停止重复」移除整组未完成实例并墓碑化规则（旧版语义）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditorSheet(
    dark: Boolean,
    taskId: Long?,
    prefillDue: Long?,
    dataVersion: Int,
    onBump: () -> Unit,
    onClose: () -> Unit,
) {
    val app = LocalContext.current.app
    val existing = remember(taskId, dataVersion) {
        taskId?.let { app.db.yiqi.tasksQueries.selectTaskById(it).executeAsOneOrNull() }
    }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var due by remember(existing) { mutableStateOf(existing?.due ?: prefillDue) }
    var end by remember(existing) { mutableStateOf(existing?.end) }
    var priority by remember(existing) { mutableStateOf(existing?.priority ?: 0L) }
    var listId by remember(existing) { mutableStateOf(existing?.list_id) } // 遗留字段：仅原样保留，不再提供选择
    var reminders by remember(existing) {
        mutableStateOf(existing?.let { Reminds.load(app.db, it._id) } ?: emptyList())
    }
    var repeatFreq by remember { mutableIntStateOf(0) } // 0 无 1 天 2 周 3 月（间隔固定 1，与旧版 v11 一致）
    val isInstance = existing?.series != null

    var showDatePick by remember { mutableStateOf(false) }
    var showTimePick by remember { mutableStateOf(false) }
    var showEndPick by remember { mutableStateOf(false) }
    var showPriority by remember { mutableStateOf(false) }
    var showRepeat by remember { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(taskId) {
        if (taskId == null) {
            kotlinx.coroutines.delay(150)
            titleFocus.requestFocus()
        }
    }

    fun reschedule() = Reminders.rescheduleAll(app)

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            EditorHeading(if (existing == null) "新建待办" else "编辑待办")
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = title, onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(titleFocus), shape = RoundedCornerShape(16.dp),
                    label = { Text("待办标题") }, singleLine = true,
                )
                val parsed = remember(title, existing) {
                    if (existing == null && title.isNotBlank()) QuickAdd.parse(title, System.currentTimeMillis(), Ui.zone) else null
                }
                if (parsed != null && (parsed.due > 0L || parsed.priority > 0) && parsed.title.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                            .clickable {
                                title = parsed.title
                                if (parsed.due > 0L) due = parsed.due
                                if (parsed.end > 0L) end = parsed.end else if (parsed.due > 0L) end = null
                                if (parsed.priority > 0) priority = parsed.priority.toLong()
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "识别：${parsed.summary}",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "应用",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                fun applyQuickDay(daysOffset: Int) {
                    val now = Ui.local(System.currentTimeMillis())
                    val target = now.date.plus(DatePeriod(days = daysOffset))
                    val existingTime = due?.let { Ui.local(it) }
                    val hour = existingTime?.hour ?: if (daysOffset == 0 && now.hour >= 9) (now.hour + 1).coerceAtMost(23) else 9
                    val minute = existingTime?.minute ?: 0
                    due = target.atTime(hour, minute).toInstant(Ui.zone).toEpochMilliseconds()
                    if (end != null && end!! <= due!!) end = null
                }
                val today = Ui.local(System.currentTimeMillis()).date
                val dueDate = due?.let { Ui.local(it).date }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    FilterChip(selected = dueDate == today, onClick = { applyQuickDay(0) }, label = { Text("今天") })
                    FilterChip(selected = dueDate == today.plus(DatePeriod(days = 1)), onClick = { applyQuickDay(1) }, label = { Text("明天") })
                    FilterChip(selected = dueDate == today.plus(DatePeriod(days = 7)), onClick = { applyQuickDay(7) }, label = { Text("下周") })
                    if (due != null) {
                        FilterChip(selected = false, onClick = { due = null; end = null }, label = { Text("清除时间") })
                    }
                }
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                        val rowDiv = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        EditorRow("开始时间", due?.let { Ui.dateHead(it) + " " + Ui.time(it) } ?: "未设置") {
                            if (due == null) showDatePick = true else showTimePick = true
                        }
                        HorizontalDivider(color = rowDiv)
                        EditorRow("结束时间", end?.let { Ui.time(it) } ?: "可选", enabled = due != null) { showEndPick = true }
                        HorizontalDivider(color = rowDiv)
                        EditorRow("优先级", when (priority) { 2L -> "中"; 3L -> "高"; else -> "无" }) { showPriority = true }
                        HorizontalDivider(color = rowDiv)
                        if (!isInstance) {
                            EditorRow("重复", listOf("无", "每天", "每周", "每月")[repeatFreq]) { showRepeat = true }
                        } else {
                            EditorRow("停止重复", "移除整组未完成实例") {
                                val seriesId = existing.series ?: return@EditorRow
                                val now = System.currentTimeMillis()
                                app.db.yiqi.tasksQueries.softDeleteFutureInstances(now, now, seriesId)
                                app.db.yiqi.seriesQueries.tombstoneSeries(now, now, seriesId)
                                reschedule()
                                onBump()
                                onClose()
                            }
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (existing != null) {
                    TextButton(onClick = {
                        val now = System.currentTimeMillis()
                        app.db.yiqi.tasksQueries.softDeleteTask(now, now, existing._id)
                        reschedule()
                        onBump()
                        onClose()
                    }) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(50),
                    onClick = {
                        val effectiveReminders = if (due != null) reminders.ifEmpty { listOf(0) } else emptyList()
                        saveTask(app, existing, title.trim(), priority, due, end, listId, effectiveReminders, repeatFreq)
                        reschedule()
                        onBump()
                        onClose()
                    },
                ) { Text("保存") }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showDatePick) {
        val state = rememberDatePickerState(initialSelectedDateMillis = due)
        DatePickerDialog(
            onDismissRequest = { showDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    val picked = state.selectedDateMillis
                    if (picked != null) {
                        // DatePicker 给的是 UTC 零点，保留已有时分或默认 09:00
                        val ld = java.time.Instant.ofEpochMilli(picked).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        val d = LocalDate(ld.year, ld.monthValue, ld.dayOfMonth)
                        val base = due?.let { Ui.local(it) }
                        due = d.atTime(base?.hour ?: 9, base?.minute ?: 0).toInstant(Ui.zone).toEpochMilliseconds()
                        if (end != null && end!! <= due!!) end = null
                    }
                    showDatePick = false
                    showTimePick = true
                }) { Text("下一步") }
            },
            dismissButton = {
                Row {
                    if (due != null) {
                        TextButton(onClick = { due = null; end = null; showDatePick = false }) { Text("清除") }
                    }
                    TextButton(onClick = { showDatePick = false }) { Text("取消") }
                }
            },
        ) { DatePicker(state) }
    }
    if (showTimePick) {
        val base = due?.let { Ui.local(it) }
        val state = rememberTimePickerState(initialHour = base?.hour ?: 9, initialMinute = base?.minute ?: 0, is24Hour = true)
        var useDial by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showTimePick = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("开始时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = { if (useDial) TimePicker(state) else TimeInput(state) },
            confirmButton = {
                TextButton(onClick = {
                    val d = due?.let { Ui.local(it).date } ?: Ui.local(System.currentTimeMillis()).date
                    due = d.atTime(state.hour, state.minute).toInstant(Ui.zone).toEpochMilliseconds()
                    if (end != null && end!! <= due!!) end = null
                    showTimePick = false
                }) { Text("确定") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showTimePick = false; showDatePick = true }) { Text("改日期") }
                    TextButton(onClick = { showTimePick = false }) { Text("取消") }
                }
            },
        )
    }
    if (showEndPick) {
        val base = end?.let { Ui.local(it) } ?: due?.let { Ui.local(it) }
        val state = rememberTimePickerState(initialHour = (base?.hour ?: 10), initialMinute = base?.minute ?: 0, is24Hour = true)
        var useDial by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showEndPick = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("结束时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = { if (useDial) TimePicker(state) else TimeInput(state) },
            confirmButton = {
                TextButton(onClick = {
                    val day = due?.let { Ui.local(it).date } ?: Ui.local(System.currentTimeMillis()).date
                    val picked = day.atTime(state.hour, state.minute).toInstant(Ui.zone).toEpochMilliseconds()
                    if (picked > (due ?: 0L)) end = picked
                    showEndPick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { end = null; showEndPick = false }) { Text("清除") } },
        )
    }
    if (showPriority) {
        AlertDialog(
            onDismissRequest = { showPriority = false },
            title = { Text("优先级") },
            text = {
                Column {
                    listOf(0L to "无", 2L to "中", 3L to "高").forEach { (v, name) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { priority = v; showPriority = false }
                                .padding(vertical = 10.dp),
                        ) {
                            RadioButton(v == priority, onClick = { priority = v; showPriority = false })
                            Box(Modifier.size(12.dp).background(Pal.priority(v), androidx.compose.foundation.shape.CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(name)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }
    if (showRepeat) {
        AlertDialog(
            onDismissRequest = { showRepeat = false },
            title = { Text("重复") },
            text = {
                Column {
                    listOf(0 to "无", 1 to "每天", 2 to "每周", 3 to "每月").forEach { (v, name) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { repeatFreq = v; showRepeat = false }
                                .padding(vertical = 10.dp),
                        ) {
                            RadioButton(repeatFreq == v, onClick = { repeatFreq = v; showRepeat = false }); Text(name)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }
}

private fun saveTask(
    app: App,
    existing: io.github.wufei.yiqi.db.Tasks?,
    title: String,
    priority: Long,
    due: Long?,
    end: Long?,
    listId: Long?,
    reminders: List<Int>,
    repeatFreq: Int,
) {
    val now = System.currentTimeMillis()
    val zone = Ui.zone
    when {
        // 单实例 / 一次性：就地更新（实例的修改不动整组规则）
        existing != null && (existing.series != null || repeatFreq == 0) -> {
            app.db.yiqi.tasksQueries.updateOneOff(title, existing.note, priority, due, end, listId, now, existing._id)
            if (existing.series == null) Reminds.replace(app.db, existing._id, reminders)
        }
        // 已有一件任务转成规则：旧版走物理替换，这里软删原件再展开（原件进回收站）
        existing != null && repeatFreq > 0 -> {
            app.db.yiqi.tasksQueries.softDeleteTask(now, now, existing._id)
            insertSeriesAndExpand(app, title, priority, due, listId, reminders, repeatFreq)
        }
        existing == null && repeatFreq == 0 -> {
            app.db.yiqi.tasksQueries.insertOneOff(title, "", priority, 0, now, due, end, listId, UUID.randomUUID().toString(), now)
            val id = app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().last()._id
            if (reminders.isNotEmpty()) Reminds.replace(app.db, id, reminders)
        }
        else -> insertSeriesAndExpand(app, title, priority, due, listId, reminders, repeatFreq)
    }
}

private fun insertSeriesAndExpand(
    app: App,
    title: String,
    priority: Long,
    due: Long?,
    listId: Long?,
    reminders: List<Int>,
    repeatFreq: Int,
) {
    val now = System.currentTimeMillis()
    val zone = Ui.zone
    val start = due ?: LocalDate(2026, 1, 1).atStartOfDayIn(zone).toEpochMilliseconds()
    app.db.yiqi.seriesQueries.insertSeries(
        title, "", priority, 0, start, repeatFreq.toLong(), 1, null, zone.id, 0, 0, listId, Reminds.join(reminders),
    )
    io.github.wufei.yiqi.core.Recurrence.expand(app.db, now)
}

@Composable
internal fun EditorHeading(title: String) {
    Text(
        title,
        modifier = Modifier.padding(bottom = 12.dp),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun EditorRow(label: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val labelColor = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.55f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = labelColor)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) colors.onSurface else labelColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = labelColor)
    }
}
