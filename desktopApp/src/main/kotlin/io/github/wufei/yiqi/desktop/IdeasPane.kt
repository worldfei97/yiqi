@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private sealed class UnifiedIdeaItem {
    abstract val created: Long
    abstract val stableKey: String
    abstract val displayTitle: String
    abstract val displaySubtitle: String
    /** 仅无附件想法与无日期待办允许转成/操作待办（完成/排期/优先级）；带附件记事须避免转待办导致附件变孤儿。 */
    abstract val canConvertToTask: Boolean

    data class TaskItem(
        val task: Tasks,
        val subProgress: Pair<Int, Int>?,
    ) : UnifiedIdeaItem() {
        override val created: Long get() = task.created
        override val stableKey: String get() = "idea-task-${task._id}"
        override val displayTitle: String get() = task.title
        override val displaySubtitle: String get() = task.note.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        override val canConvertToTask: Boolean get() = true
    }

    data class NoteItem(
        val note: Notes,
        val attachments: List<Attachments>,
    ) : UnifiedIdeaItem() {
        override val created: Long get() = note.created
        override val stableKey: String get() = "idea-note-${note._id}"
        override val displayTitle: String
            get() {
                val combined = listOf(note.title, note.body).filter { it.isNotBlank() }.joinToString("\n")
                return combined.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().ifBlank { "（图片/附件想法）" }
            }
        override val displaySubtitle: String
            get() {
                val combined = listOf(note.title, note.body).filter { it.isNotBlank() }.joinToString("\n")
                return combined.lineSequence().drop(1).firstOrNull { it.isNotBlank() }.orEmpty()
            }
        override val canConvertToTask: Boolean get() = attachments.isEmpty()
    }
}

/**
 * 想法页（方案 A：想法 = 无日期待办）：
 * 统一承载未完成的无日期待办 `tasks(due=null, done=0)` 与未归类/带附件的想法 `notes(list_id=null)`。
 * 支持顶部 Enter 秒记 + Ctrl+V 贴图、左侧圆圈勾选直达「已完成」、一键排期（今天/明天/选日期）、点击编辑详情及一键转为 Markdown 记事。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun IdeasPane(
    dark: Boolean,
    version: Long,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchFocus: FocusRequester,
    quickAddFocus: FocusRequester,
    focusSignal: Long,
    onOpenTask: (Long) -> Unit,
    onConvertToTask: (Notes) -> Unit,
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val dissolve = LocalDissolveController.current

    val subCountsByTask = remember(version) {
        db.yiqi.subsQueries.selectAllSubs().executeAsList()
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
    }
    val attsByNote = remember(version) {
        db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
    }
    val unifiedItems = remember(version) {
        val noDateTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .filter { it.deleted == 0L && it.done == 0L && it.due == null }
            .map { t -> UnifiedIdeaItem.TaskItem(t, subCountsByTask[t._id]) }
        val legacyIdeas = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L && it.list_id == null }
            .map { n -> UnifiedIdeaItem.NoteItem(n, attsByNote[n._id].orEmpty()) }
        (noDateTasks + legacyIdeas).sortedByDescending { it.created }
    }
    val filtered = remember(unifiedItems, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) unifiedItems
        else unifiedItems.filter { item ->
            when (item) {
                is UnifiedIdeaItem.TaskItem ->
                    item.task.title.contains(q, ignoreCase = true) || item.task.note.contains(q, ignoreCase = true)
                is UnifiedIdeaItem.NoteItem ->
                    item.note.title.contains(q, ignoreCase = true) || item.note.body.contains(q, ignoreCase = true)
            }
        }
    }
    val noteLists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }

    var input by remember { mutableStateOf("") }
    var pendingAttachments by remember { mutableStateOf<List<Triple<String, String, Long>>>(emptyList()) }
    var pasteHint by remember { mutableStateOf("") }
    var statusNotice by remember { mutableStateOf("") }
    var editingIdeaNote by remember { mutableStateOf<Notes?>(null) }
    var deletingItem by remember { mutableStateOf<UnifiedIdeaItem?>(null) }
    var schedulingItem by remember { mutableStateOf<UnifiedIdeaItem?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(statusNotice) {
        if (statusNotice.isNotBlank()) {
            delay(2600)
            statusNotice = ""
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingAttachments.forEach { (path, _, _) ->
                runCatching { DesktopApp.mediaDir.resolve(path).delete() }
            }
        }
    }

    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            delay(60)
            runCatching { quickAddFocus.requestFocus() }
        }
    }

    fun pasteIdeaMedia() {
        scope.launch(Dispatchers.Swing) {
            val imported = withContext(Dispatchers.IO) { WindowsMedia.importClipboardMedia() }
            if (imported.isNotEmpty()) {
                pendingAttachments = pendingAttachments + imported
                pasteHint = "已粘贴 ${imported.size} 个附件，按 Enter 一并记录"
            }
        }
    }

    val submitIdea = {
        val text = input.trim()
        if (text.isNotEmpty() || pendingAttachments.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val toSave = pendingAttachments.map { (path, mime, len) ->
                val size = if (len > 0L) len else DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L
                Triple(path, mime, size)
            }
            IdeaActions.createQuickIdea(db, text, toSave, now)
            pendingAttachments = emptyList()
            pasteHint = ""
            input = ""
            DesktopApp.bump()
        }
    }

    fun todayQuickDueMillis(): Long {
        val now = System.currentTimeMillis()
        val nowLocal = local(now)
        val (h, m) = if (nowLocal.hour < 22) (nowLocal.hour + 1) to 0 else 23 to 30
        return nowLocal.date.atTime(h, m).toInstant(desktopZone).toEpochMilliseconds()
    }

    fun tomorrowQuickDueMillis(): Long {
        val now = System.currentTimeMillis()
        return local(now).date.plus(DatePeriod(days = 1)).atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
    }

    fun completeItem(item: UnifiedIdeaItem) {
        if (!item.canConvertToTask) return
        val now = System.currentTimeMillis()
        when (item) {
            is UnifiedIdeaItem.TaskItem -> IdeaActions.completeNoDateTask(db, item.task._id, now)
            is UnifiedIdeaItem.NoteItem -> IdeaActions.completeIdeaNoteAsTask(db, item.note, now) ?: return
        }
        statusNotice = "已完成，已移入「待办 → 已完成」"
        DesktopApp.bump()
    }

    fun scheduleItem(item: UnifiedIdeaItem, dueMillis: Long, label: String) {
        if (!item.canConvertToTask) return
        val now = System.currentTimeMillis()
        when (item) {
            is UnifiedIdeaItem.TaskItem -> IdeaActions.scheduleNoDateTask(db, item.task._id, dueMillis, now)
            is UnifiedIdeaItem.NoteItem -> IdeaActions.scheduleIdeaNoteToTask(db, item.note, dueMillis, now) ?: return
        }
        statusNotice = "已排期到$label，移入待办日程"
        DesktopApp.bump()
    }

    fun setItemPriority(item: UnifiedIdeaItem, priority: Long) {
        if (!item.canConvertToTask) return
        val now = System.currentTimeMillis()
        when (item) {
            is UnifiedIdeaItem.TaskItem -> {
                val t = item.task
                db.yiqi.tasksQueries.updateOneOff(t.title, t.note, priority, t.due, t.end, t.list_id, now, t._id)
            }
            is UnifiedIdeaItem.NoteItem -> {
                IdeaActions.promoteIdeaNotePriority(db, item.note, priority, now) ?: return
            }
        }
        DesktopApp.bump()
    }

    fun archiveItemToNotes(item: UnifiedIdeaItem, targetList: Lists) {
        val now = System.currentTimeMillis()
        when (item) {
            is UnifiedIdeaItem.TaskItem -> IdeaActions.archiveTaskToNote(db, item.task, targetList._id, now)
            is UnifiedIdeaItem.NoteItem -> IdeaActions.archiveIdeaNoteToNote(db, item.note, targetList._id, now)
        }
        statusNotice = "已转为 Markdown 记事并归入「${targetList.name}」"
        DesktopApp.bump()
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 960.dp).fillMaxSize().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("想法", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("${unifiedItems.size}", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
                if (statusNotice.isNotBlank()) {
                    Spacer(Modifier.width(12.dp))
                    Text(statusNotice, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.weight(1f))
                DesktopSearchBox(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = "搜索想法 (Ctrl+F)",
                    focusRequester = searchFocus,
                    modifier = Modifier.width(240.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                shape = RoundedCornerShape(16.dp),
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().focusRequester(quickAddFocus).onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown) {
                        when {
                            ev.key == Key.Enter && !ev.isShiftPressed && !ev.isCtrlPressed && !ev.isAltPressed -> {
                                submitIdea()
                                true
                            }
                            ev.isCtrlPressed && ev.key == Key.V && WindowsMedia.hasClipboardMedia() -> {
                                pasteIdeaMedia()
                                true
                            }
                            else -> false
                        }
                    } else false
                },
                placeholder = { Text("记个想法…（回车秒记，支持 Ctrl+V 贴图，Shift+Enter 换行）") },
                trailingIcon = {
                    IconButton(onClick = submitIdea) { Icon(Icons.Filled.Check, "记录") }
                },
            )
            if (pendingAttachments.isNotEmpty() || pasteHint.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    pendingAttachments.forEach { item ->
                        val (path, _, _) = item
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                        ) {
                            Text(
                                path,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 180.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            IconButton(
                                onClick = {
                                    runCatching { DesktopApp.mediaDir.resolve(path).delete() }
                                    pendingAttachments = pendingAttachments.filterNot { it.first == path }
                                    if (pendingAttachments.isEmpty()) pasteHint = ""
                                },
                                modifier = Modifier.size(18.dp),
                            ) {
                                Icon(Icons.Filled.Close, "移除附件", modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                    if (pasteHint.isNotBlank()) {
                        Text(
                            pasteHint,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (unifiedItems.isNotEmpty() && searchQuery.isBlank()) {
                        item(key = "ideas-welcome-banner") {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "想法有落脚处",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            "共有 ${unifiedItems.size} 条未排期想法：直接勾选完成、一键排期到日程，或归入记事长期保存",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                                        )
                                    }
                                    YiqiMascot(mood = MascotMood.HAPPY, size = 48.dp)
                                }
                            }
                        }
                    }
                    items(filtered.size, key = { filtered[it].stableKey }) { i ->
                        val item = filtered[i]
                        UnifiedIdeaRow(
                            modifier = Modifier.dissolveTarget(item.stableKey),
                            dark = dark,
                            item = item,
                            noteLists = noteLists,
                            onComplete = { completeItem(item) },
                            onScheduleToday = { scheduleItem(item, todayQuickDueMillis(), "今天") },
                            onScheduleTomorrow = { scheduleItem(item, tomorrowQuickDueMillis(), "明天") },
                            onPickDate = { schedulingItem = item },
                            onSetPriority = { p -> setItemPriority(item, p) },
                            onArchiveToList = { targetList -> archiveItemToNotes(item, targetList) },
                            onOpenEdit = {
                                when (item) {
                                    is UnifiedIdeaItem.TaskItem -> onOpenTask(item.task._id)
                                    is UnifiedIdeaItem.NoteItem -> editingIdeaNote = item.note
                                }
                            },
                            onDelete = { deletingItem = item },
                            onRemoveAttachment = { att ->
                                db.yiqi.attachmentsQueries.deleteAttachment(att._id)
                                WindowsMedia.deleteUnusedMediaFiles(db, listOf(att.path))
                                DesktopApp.bump()
                            },
                        )
                    }
                    if (filtered.isEmpty()) {
                        item {
                            EmptyMascotState(
                                text = if (searchQuery.isNotBlank()) "没有匹配的想法" else "想法有落脚处，未定日期的事先记在这里",
                            )
                        }
                    }
                }
                DesktopVerticalScrollbar(listState)
            }
        }
    }

    // 选日期一键排期弹窗
    schedulingItem?.let { target ->
        val dateState = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { schedulingItem = null },
            confirmButton = {
                TextButton(onClick = {
                    dateState.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        val due = d.atTime(9, 0).toInstant(desktopZone).toEpochMilliseconds()
                        scheduleItem(target, due, dateHead(due))
                    }
                    schedulingItem = null
                }) { Text("确定", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                TextButton(onClick = { schedulingItem = null }) { Text("取消", maxLines = 1, softWrap = false) }
            },
        ) { DatePicker(dateState) }
    }

    // 删除确认弹窗
    deletingItem?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingItem = null },
            title = { Text("删除想法") },
            text = { Text("将「${target.displayTitle}」移入回收站？") },
            confirmButton = {
                TextButton(onClick = {
                    deletingItem = null
                    val commit = {
                        val now = System.currentTimeMillis()
                        when (target) {
                            is UnifiedIdeaItem.TaskItem -> db.yiqi.tasksQueries.softDeleteTask(now, now, target.task._id)
                            is UnifiedIdeaItem.NoteItem -> db.yiqi.notesQueries.softDeleteNote(now, now, target.note._id)
                        }
                        DesktopApp.bump()
                    }
                    if (dissolve != null) dissolve.trigger(target.stableKey, DissolvePreset.DUST, commit) else commit()
                }) { Text("删除", color = Pal.danger, maxLines = 1, softWrap = false) }
            },
            dismissButton = { TextButton(onClick = { deletingItem = null }) { Text("取消", maxLines = 1, softWrap = false) } },
        )
    }

    // 带附件/遗留想法弹窗编辑（支持直接保存正文，或转为待办详情编辑）
    editingIdeaNote?.let { idea ->
        var text by remember(idea) {
            mutableStateOf(
                listOf(idea.title, idea.body).filter { it.isNotBlank() }.joinToString("\n")
            )
        }
        val save = {
            val trimmed = text.trim()
            if (trimmed.isNotEmpty()) {
                val now = System.currentTimeMillis()
                db.yiqi.notesQueries.updateNote(trimmed, "", now, now, idea._id)
                DesktopApp.bump()
            }
            editingIdeaNote = null
        }
        AlertDialog(
            onDismissRequest = { editingIdeaNote = null },
            title = { Text("编辑想法") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed && ev.key == Key.Enter) {
                                save()
                                true
                            } else false
                        },
                        minLines = 4,
                        placeholder = { Text("想法内容（Ctrl+Enter 保存）") },
                    )
                    if (attsByNote[idea._id].isNullOrEmpty()) {
                        TextButton(
                            onClick = {
                                editingIdeaNote = null
                                onConvertToTask(idea)
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Text("在完整待办编辑器中打开（可设重复/子任务/时间）", fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = save) { Text("保存", maxLines = 1, softWrap = false) } },
            dismissButton = { TextButton(onClick = { editingIdeaNote = null }) { Text("取消", maxLines = 1, softWrap = false) } },
        )
    }
}

@Composable
private fun UnifiedIdeaRow(
    modifier: Modifier,
    dark: Boolean,
    item: UnifiedIdeaItem,
    noteLists: List<Lists>,
    onComplete: () -> Unit,
    onScheduleToday: () -> Unit,
    onScheduleTomorrow: () -> Unit,
    onPickDate: () -> Unit,
    onSetPriority: (Long) -> Unit,
    onArchiveToList: (Lists) -> Unit,
    onOpenEdit: () -> Unit,
    onDelete: () -> Unit,
    onRemoveAttachment: (Attachments) -> Unit,
) {
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    var showArchiveMenu by remember { mutableStateOf(false) }
    var contextMenuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }

    val allowTaskActions = item.canConvertToTask
    val priority = (item as? UnifiedIdeaItem.TaskItem)?.task?.priority ?: 0L
    val subProgress = (item as? UnifiedIdeaItem.TaskItem)?.subProgress
    val attachments = (item as? UnifiedIdeaItem.NoteItem)?.attachments.orEmpty()

    Box(modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .hoverable(interaction)
                .focusable(interactionSource = interaction)
                .pointerInput(item.stableKey) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                }
                                contextMenuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(14.dp),
            color = if (hovered) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            border = if (hovered || focused) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
            } else {
                Pal.softCardBorder(MaterialTheme.colorScheme)
            },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .clickable(interactionSource = interaction, indication = null, onClick = onOpenEdit)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // 1. 左侧：可转待办条目展示完成圆圈勾选框；带附件记事隐藏勾选框改为只读灵感图标
                    Box(Modifier.padding(top = 2.dp).size(19.dp), contentAlignment = Alignment.Center) {
                        if (allowTaskActions) {
                            Box(
                                Modifier.size(19.dp)
                                    .background(Color.Transparent, CircleShape)
                                    .border(
                                        if (priority == 3L) 2.5.dp else 2.dp,
                                        Pal.priorityRing(priority, dark),
                                        CircleShape,
                                    )
                                    .clickable(onClick = onComplete),
                            )
                        } else {
                            Icon(
                                IcIdea,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))

                    // 2. 中间标题与次要元信息
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                item.displayTitle,
                                fontSize = 14.5.sp,
                                lineHeight = 21.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (priority >= 2L) {
                                val pColor = Pal.priorityRing(priority, dark)
                                Box(
                                    Modifier.clip(RoundedCornerShape(6.dp))
                                        .background(pColor.copy(alpha = if (dark) 0.2f else 0.12f))
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                ) {
                                    Text(
                                        if (priority == 3L) "高" else "中",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = pColor,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        val hasMeta = item.displaySubtitle.isNotBlank() || (subProgress != null && subProgress.second > 0) || attachments.isNotEmpty()
                        if (hasMeta) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 2.dp),
                            ) {
                                if (subProgress != null && subProgress.second > 0) {
                                    Text(
                                        "子任务 ${subProgress.first}/${subProgress.second}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                if (attachments.isNotEmpty()) {
                                    Text(
                                        mediaSummaryLabel(attachments),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                if (item.displaySubtitle.isNotBlank()) {
                                    Text(
                                        item.displaySubtitle,
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    // 3. 右侧一键排期与归入记事操作区（带附件记事隐藏排期入口，保留归入记事与删除）
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (allowTaskActions) {
                            IdeaActionChip("今天", onClick = onScheduleToday)
                            IdeaActionChip("明天", onClick = onScheduleTomorrow)
                            IdeaActionChip("选日期", onClick = onPickDate)
                        }
                        Box {
                            IdeaActionChip("归入记事", onClick = { showArchiveMenu = true })
                            DesktopContextMenu(
                                expanded = showArchiveMenu,
                                offset = DpOffset.Zero,
                                onDismissRequest = { showArchiveMenu = false },
                            ) {
                                noteLists.forEach { l ->
                                    DesktopMenuItem(l.name, icon = listIcon(l.icon)) {
                                        showArchiveMenu = false
                                        onArchiveToList(l)
                                    }
                                }
                            }
                        }
                        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                            if (hovered || focused || contextMenuOpen) {
                                IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        "删除",
                                        modifier = Modifier.size(15.dp),
                                        tint = MaterialTheme.colorScheme.outline,
                                    )
                                }
                            }
                        }
                    }
                }

                if (attachments.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.padding(start = 29.dp)) {
                        NoteMediaBlock(attachments, compact = true, onDeleteInViewer = onRemoveAttachment)
                    }
                }
            }
        }

        // 4. 右键菜单：带附件记事隐藏完成/排期/优先级转待办入口，仅保留归入记事清单/编辑/删除
        DesktopContextMenu(
            expanded = contextMenuOpen,
            offset = menuOffset,
            onDismissRequest = { contextMenuOpen = false },
        ) {
            if (allowTaskActions) {
                DesktopMenuItem("标记为已完成", Icons.Filled.Check) { contextMenuOpen = false; onComplete() }
                DesktopMenuDivider()
                DesktopMenuItem("排期到今天", Icons.Filled.DateRange) { contextMenuOpen = false; onScheduleToday() }
                DesktopMenuItem("排期到明天 09:00", Icons.Filled.DateRange) { contextMenuOpen = false; onScheduleTomorrow() }
                DesktopMenuItem("选择日期…", Icons.Filled.DateRange) { contextMenuOpen = false; onPickDate() }
                DesktopMenuDivider()
                DesktopMenuItem("高优先级", color = Pal.priorityHigh) { contextMenuOpen = false; onSetPriority(3L) }
                DesktopMenuItem("中优先级", color = Pal.priorityMid) { contextMenuOpen = false; onSetPriority(2L) }
                DesktopMenuItem("无优先级") { contextMenuOpen = false; onSetPriority(0L) }
            }
            if (noteLists.isNotEmpty()) {
                if (allowTaskActions) DesktopMenuDivider()
                noteLists.forEach { l ->
                    DesktopMenuItem("归入记事「${l.name}」", icon = listIcon(l.icon)) {
                        contextMenuOpen = false
                        onArchiveToList(l)
                    }
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("编辑", Icons.Filled.Edit) { contextMenuOpen = false; onOpenEdit() }
            DesktopMenuItem("删除", Icons.Filled.Delete, color = Pal.danger) { contextMenuOpen = false; onDelete() }
        }
    }
}

@Composable
private fun IdeaActionChip(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (hovered) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .border(
                1.dp,
                if (hovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                RoundedCornerShape(8.dp),
            )
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            fontSize = 11.5.sp,
            color = if (hovered) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 通用空态占位：小栖 + 温柔文案。 */
@Composable
fun EmptyMascotState(text: String, mood: MascotMood = MascotMood.IDLE) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
    ) {
        YiqiMascot(mood = mood, size = 80.dp)
        Spacer(Modifier.height(12.dp))
        Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
    }
}

/** 媒体计数徽标（与 Android mediaCounts 口径一致）。 */
fun mediaSummaryLabel(attachments: List<Attachments>): String {
    val imgs = attachments.count { it.mime.startsWith("image/") }
    val vids = attachments.count { it.mime.startsWith("video/") }
    val auds = attachments.count { it.mime.startsWith("audio/") }
    val files = attachments.size - imgs - vids - auds
    return buildList {
        if (imgs > 0) add("$imgs 图")
        if (vids > 0) add("$vids 视频")
        if (auds > 0) add("$auds 录音")
        if (files > 0) add("$files 文件")
    }.joinToString(" · ")
}
