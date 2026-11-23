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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.Reminds
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import java.util.UUID

private data class SubDraft(
    val uid: String = UUID.randomUUID().toString(),
    val title: String,
    val done: Boolean = false,
)

/**
 * 共用任务详情：新增、修改、备注、子任务、日期时间、结束时间、优先级、提醒、重复。
 * - 「清除时间」清掉 due/end 并同步删除残留提醒，未完成任务回流「想法」域；
 * - 一次性待办转为重复规则时复用 `Recurrence.convertOneOffToSeries` 保留备注与子任务模板（`subs_json`）。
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
    val draft = remember(taskId) { EditorDraft(app, "task:" + (taskId ?: "new")) }
    val restored = draft.restored
    val originalReminders = remember(taskId) {
        existing?.let { Reminds.load(app.db, it._id) } ?: emptyList()
    }
    val originalSubs = remember(taskId) {
        existing?.let {
            app.db.yiqi.subsQueries.selectForTask(it._id).executeAsList()
                .map { sub -> SubDraft(title = sub.title, done = sub.done != 0L) }
        } ?: emptyList()
    }
    var title by remember(taskId) { mutableStateOf(restored?.optString("title") ?: existing?.title.orEmpty()) }
    var note by remember(taskId) { mutableStateOf(restored?.optString("note") ?: existing?.note.orEmpty()) }
    var due by remember(taskId) {
        mutableStateOf(if (restored != null) restored.nullableLong("due") else existing?.due ?: prefillDue)
    }
    var end by remember(taskId) {
        mutableStateOf(if (restored != null) restored.nullableLong("end") else existing?.end)
    }
    var priority by remember(taskId) { mutableStateOf(restored?.optLong("priority") ?: existing?.priority ?: 0L) }
    val listId = existing?.list_id
    var reminders by remember(taskId) {
        mutableStateOf(
            restored?.optJSONArray("reminders")?.let { values ->
                List(values.length()) { values.getInt(it) }
            } ?: originalReminders,
        )
    }
    var subs by remember(taskId) {
        mutableStateOf(
            restored?.optJSONArray("subs")?.let { values ->
                List(values.length()) {
                    val sub = values.getJSONObject(it)
                    SubDraft(title = sub.getString("title"), done = sub.getBoolean("done"))
                }
            } ?: originalSubs,
        )
    }
    var newSubTitle by remember(taskId) { mutableStateOf(restored?.optString("newSubTitle").orEmpty()) }
    var repeatFreq by remember(taskId) { mutableIntStateOf(restored?.optInt("repeatFreq") ?: 0) }
    val isInstance = existing?.series != null
    val hasDraft = title != existing?.title.orEmpty() || note != existing?.note.orEmpty() ||
        due != (existing?.due ?: prefillDue) || end != existing?.end || priority != (existing?.priority ?: 0L) ||
        reminders != originalReminders || repeatFreq != 0 || newSubTitle.isNotEmpty() ||
        subs.map { it.title to it.done } != originalSubs.map { it.title to it.done }
    val payload = JSONObject().put("title", title).put("note", note)
        .put("due", due ?: JSONObject.NULL).put("end", end ?: JSONObject.NULL)
        .put("priority", priority).put("reminders", JSONArray(reminders))
        .put("repeatFreq", repeatFreq).put("newSubTitle", newSubTitle)
        .put("subs", JSONArray().apply { subs.forEach {
            put(JSONObject().put("title", it.title).put("done", it.done))
        } })
    SideEffect { draft.write(if (hasDraft) payload else null) }
    var confirmExit by remember { mutableStateOf(false) }
    val currentHasDraft by rememberUpdatedState(hasDraft)
    var moreExpanded by rememberSaveable(taskId) { mutableStateOf(note.isNotBlank() || repeatFreq != 0) }
    var subsExpanded by rememberSaveable(taskId) { mutableStateOf(subs.isNotEmpty() || newSubTitle.isNotBlank()) }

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

    fun addSubDraft() {
        val clean = newSubTitle.trim()
        if (clean.isNotEmpty()) {
            subs = subs + SubDraft(title = clean, done = false)
            newSubTitle = ""
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (currentHasDraft) confirmExit = true else onClose() },
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = {
                if (it == SheetValue.Hidden && currentHasDraft) {
                    confirmExit = true
                    false
                } else true
            },
        ),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            BackHandler { if (currentHasDraft) confirmExit = true else onClose() }
            EditorHeading(if (existing == null) "新建待办" else "编辑待办")
            if (restored != null) Text(
                "已恢复上次草稿", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = title, onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
                    shape = RoundedCornerShape(16.dp),
                    label = { Text("待办标题") },
                    singleLine = true,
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
                Spacer(Modifier.height(10.dp))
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
                        FilterChip(
                            selected = false,
                            onClick = { due = null; end = null; reminders = emptyList() },
                            label = { Text("清除时间") },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                        EditorRow("开始时间", due?.let { Ui.dateHead(it) + " " + Ui.time(it) } ?: "未设置") {
                            if (due == null) showDatePick = true else showTimePick = true
                        }
                    }
                }

                EditorSection("更多设置 · 优先级、重复与备注", moreExpanded) { moreExpanded = !moreExpanded }
                if (moreExpanded) {
                    val rowDiv = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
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
                            draft.clear()
                            onClose()
                        }
                    }
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        label = { Text("备注") },
                        placeholder = { Text("补充说明或细节…") },
                        minLines = 2,
                        maxLines = 5,
                    )
                }

                EditorSection(
                    if (subs.isEmpty()) "子任务" else "子任务 · ${subs.count { it.done }}/${subs.size}",
                    subsExpanded,
                ) { subsExpanded = !subsExpanded }
                if (subsExpanded) {
                    // 子任务编辑区（增删改、勾选、调整顺序）
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    "子任务",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                if (subs.isNotEmpty()) {
                                    Text(
                                        "${subs.count { it.done }}/${subs.size}",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                            subs.forEachIndexed { idx, sub ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Checkbox(
                                        checked = sub.done,
                                        onCheckedChange = { checked ->
                                            subs = subs.toMutableList().apply { this[idx] = sub.copy(done = checked) }
                                        },
                                    )
                                    OutlinedTextField(
                                        value = sub.title,
                                        onValueChange = { v ->
                                            subs = subs.toMutableList().apply { this[idx] = sub.copy(title = v) }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        singleLine = true,
                                        placeholder = { Text("子任务内容", fontSize = 13.sp) },
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.End,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    if (subs.size > 1) {
                                        Row {
                                            IconButton(
                                                onClick = {
                                                    if (idx > 0) {
                                                        subs = subs.toMutableList().apply {
                                                            val tmp = this[idx - 1]
                                                            this[idx - 1] = this[idx]
                                                            this[idx] = tmp
                                                        }
                                                    }
                                                },
                                                enabled = idx > 0,
                                                modifier = Modifier.size(48.dp),
                                            ) { Icon(Icons.Filled.KeyboardArrowUp, "上移", Modifier.size(16.dp)) }
                                            IconButton(
                                                onClick = {
                                                    if (idx < subs.lastIndex) {
                                                        subs = subs.toMutableList().apply {
                                                            val tmp = this[idx + 1]
                                                            this[idx + 1] = this[idx]
                                                            this[idx] = tmp
                                                        }
                                                    }
                                                },
                                                enabled = idx < subs.lastIndex,
                                                modifier = Modifier.size(48.dp),
                                            ) { Icon(Icons.Filled.KeyboardArrowDown, "下移", Modifier.size(16.dp)) }
                                        }
                                    }
                                    IconButton(
                                        onClick = { subs = subs.toMutableList().apply { removeAt(idx) } },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(Icons.Filled.Close, "删除子任务", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                OutlinedTextField(
                                    value = newSubTitle,
                                    onValueChange = { newSubTitle = it },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    singleLine = true,
                                    placeholder = { Text("添加子任务…", fontSize = 13.sp) },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { addSubDraft() }),
                                )
                                IconButton(onClick = ::addSubDraft, enabled = newSubTitle.isNotBlank()) {
                                    Icon(Icons.Filled.Add, "添加子任务", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (existing != null) {
                    TextButton(onClick = {
                        val now = System.currentTimeMillis()
                        app.db.yiqi.tasksQueries.softDeleteTask(now, now, existing._id)
                        reschedule()
                        onBump()
                        draft.clear()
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
                        // 若输入框里还有未按 + 的子任务，保存时一并纳入
                        val finalSubs = buildList {
                            subs.forEach { s ->
                                val t = s.title.trim()
                                if (t.isNotEmpty()) add(t to s.done)
                            }
                            val pending = newSubTitle.trim()
                            if (pending.isNotEmpty()) add(pending to false)
                        }
                        val effectiveReminders = if (due != null) reminders.ifEmpty { listOf(0) } else emptyList()
                        saveTask(
                            app = app,
                            existing = existing,
                            title = title.trim(),
                            note = note.trim(),
                            priority = priority,
                            due = due,
                            end = end,
                            listId = listId,
                            reminders = effectiveReminders,
                            subs = finalSubs,
                            repeatFreq = repeatFreq,
                        )
                        reschedule()
                        onBump()
                        draft.clear()
                        onClose()
                    },
                ) { Text("保存") }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (confirmExit) DraftExitDialog(
        onKeep = { draft.write(payload); onClose() },
        onDiscard = { draft.clear(); onClose() },
        onContinue = { confirmExit = false },
    )

    if (showDatePick) {
        val state = rememberDatePickerState(initialSelectedDateMillis = due)
        DatePickerDialog(
            onDismissRequest = { showDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    val picked = state.selectedDateMillis
                    if (picked != null) {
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
                        TextButton(onClick = { due = null; end = null; reminders = emptyList(); showDatePick = false }) { Text("清除") }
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
        val day = due?.let { Ui.local(it).date } ?: Ui.local(System.currentTimeMillis()).date
        val picked = day.atTime(state.hour, state.minute).toInstant(Ui.zone).toEpochMilliseconds()
        val validEnd = due != null && picked > due!!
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
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (useDial) TimePicker(state) else TimeInput(state)
                    if (!validEnd) Text(
                        "结束时间须晚于开始时间",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = validEnd, onClick = {
                    end = picked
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
                            Box(Modifier.size(12.dp).background(Pal.priority(v), CircleShape))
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
    note: String,
    priority: Long,
    due: Long?,
    end: Long?,
    listId: Long?,
    reminders: List<Int>,
    subs: List<Pair<String, Boolean>>,
    repeatFreq: Int,
) {
    val now = System.currentTimeMillis()
    val zone = Ui.zone
    val defaultSeriesStart = due ?: Ui.local(now).date.atTime(9, 0).toInstant(zone).toEpochMilliseconds()
    when {
        // 单实例 / 一次性：就地更新备注、子任务与排期（清除时间时同步删提醒）
        existing != null && (existing.series != null || repeatFreq == 0) -> {
            app.db.yiqi.transaction {
                app.db.yiqi.tasksQueries.updateOneOff(title, note, priority, due, end, listId, now, existing._id)
                app.db.yiqi.subsQueries.deleteForTask(existing._id)
                subs.forEachIndexed { idx, (subTitle, done) ->
                    app.db.yiqi.subsQueries.insertSub(existing._id, subTitle, if (done) 1L else 0L, idx.toLong())
                }
                if (due == null) {
                    app.db.yiqi.remindersQueries.deleteForTask(existing._id)
                } else {
                    Reminds.replace(app.db, existing._id, reminders)
                }
            }
        }
        // 一次性待办转为重复规则：保留备注与子任务模板（subs_json），清理旧件提醒
        existing != null && repeatFreq > 0 -> {
            app.db.yiqi.remindersQueries.deleteForTask(existing._id)
            Recurrence.convertOneOffToSeries(
                db = app.db,
                existingTaskId = existing._id,
                title = title,
                note = note,
                priority = priority,
                start = defaultSeriesStart,
                frequency = repeatFreq,
                zone = zone.id,
                listId = listId,
                reminders = reminders,
                subs = subs,
                nowMillis = now,
            )
        }
        // 新建一次性待办
        existing == null && repeatFreq == 0 -> {
            val uuid = UUID.randomUUID().toString()
            app.db.yiqi.transaction {
                app.db.yiqi.tasksQueries.insertOneOff(title, note, priority, 0, now, due, end, listId, uuid, now)
                val id = app.db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
                subs.forEachIndexed { idx, (subTitle, done) ->
                    app.db.yiqi.subsQueries.insertSub(id, subTitle, if (done) 1L else 0L, idx.toLong())
                }
                if (due != null && reminders.isNotEmpty()) Reminds.replace(app.db, id, reminders)
            }
        }
        // 新建重复待办
        else -> {
            Recurrence.createSeriesWithSubs(
                db = app.db,
                title = title,
                note = note,
                priority = priority,
                start = defaultSeriesStart,
                frequency = repeatFreq,
                zone = zone.id,
                listId = listId,
                reminders = reminders,
                subs = subs,
                nowMillis = now,
            )
        }
    }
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
        Text(label, style = MaterialTheme.typography.bodyMedium, color = labelColor, modifier = Modifier.weight(0.35f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) colors.onSurface else labelColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.65f),
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = labelColor)
    }
}
