@file:OptIn(ExperimentalTime::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Ideas
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.NoteUtils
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
import java.io.File
import java.net.URI
import java.util.UUID
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private data class PendingTaskConversion(
    val idea: Ideas,
    val dueMillis: Long,
    val label: String?,
    val openEditor: Boolean,
)

/**
 * 想法页（Stage E/F 独立 `ideas` 表 + `attachments.idea`）：
 * 承载纯文字灵感、Ctrl+V 贴图/文件与原生麦克风语音速记，支持一键三向转化：
 * - 转待办（今天 / 明天 / 选日期 / 完整编辑器，含附件丢弃确认）
 * - 转习惯（预填内容打开习惯编辑器）
 * - 归入记事（保留全部图片/视频/录音附件并转为 Markdown 记事）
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
    openIdeaId: Long? = null,
    onConsumedOpenIdea: () -> Unit = {},
    onConvertToTask: (idea: Ideas, dueMillis: Long, allowDropAttachments: Boolean) -> Unit,
    onConvertToHabit: (Ideas) -> Unit,
    onOpenNote: (Long) -> Unit,
    onModalStateChange: (Boolean) -> Unit = {},
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val dissolve = LocalDissolveController.current

    val attsByIdea = remember(version) {
        db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            .filter { it.deleted == 0L && it.idea != null }
            .groupBy { it.idea!! }
    }
    val ideas = remember(version) {
        db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
    }
    val filtered = remember(ideas, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) ideas
        else ideas.filter { it.content.contains(q, ignoreCase = true) }
    }
    val noteLists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }

    var input by remember { mutableStateOf(TextFieldValue("")) }
    var pendingAttachments by remember { mutableStateOf<List<StagedDesktopMedia>>(emptyList()) }
    var pasteHint by remember { mutableStateOf("") }
    var statusNotice by remember { mutableStateOf("") }
    var lastArchivedNoteId by remember { mutableStateOf<Long?>(null) }
    var editingIdea by remember { mutableStateOf<Ideas?>(null) }
    var deletingIdea by remember { mutableStateOf<Ideas?>(null) }
    var pickingDateIdea by remember { mutableStateOf<Ideas?>(null) }
    var confirmDropConversion by remember { mutableStateOf<PendingTaskConversion?>(null) }
    var confirmDropHabitConversion by remember { mutableStateOf<Ideas?>(null) }
    var attachmentDeleteTarget by remember { mutableStateOf<Pair<Ideas, Attachments>?>(null) }
    var isDragHovering by remember { mutableStateOf(false) }
    val audioRecorder = remember { WindowsAudioRecorder() }
    val ideaSubmitThrottle = remember { SubmitThrottle() }
    val listState = rememberLazyStaggeredGridState()

    var selecting by remember { mutableStateOf(false) }
    var selected by remember(searchQuery) { mutableStateOf(emptySet<Long>()) }
    var archiveTarget by remember { mutableStateOf<Pair<Long, String>?>(null) }
    LaunchedEffect(filtered) { selected = selected.intersect(filtered.map { it._id }.toSet()) }
    val localModalOpen = archiveTarget != null || editingIdea != null || deletingIdea != null || pickingDateIdea != null ||
        confirmDropConversion != null || confirmDropHabitConversion != null || attachmentDeleteTarget != null
    LaunchedEffect(localModalOpen) { onModalStateChange(localModalOpen) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    LaunchedEffect(openIdeaId) {
        val id = openIdeaId ?: return@LaunchedEffect
        val target = ideas.firstOrNull { it._id == id }
        if (target != null) editingIdea = target
        onConsumedOpenIdea()
    }

    LaunchedEffect(statusNotice) {
        if (statusNotice.isNotBlank()) {
            delay(3200)
            statusNotice = ""
            lastArchivedNoteId = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            audioRecorder.cancel()
            pendingAttachments.forEach { m ->
                runCatching { DesktopApp.mediaDir.resolve(m.path).delete() }
                WindowsMedia.evictMediaCache(m.path)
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
            val imported = withContext(Dispatchers.IO) { WindowsMedia.importClipboardMediaWithMeta() }
            if (imported.isNotEmpty()) {
                pendingAttachments = pendingAttachments + imported
                pasteHint = "已粘贴 ${imported.size} 个附件，按 Enter 一并记录"
            }
        }
    }

    fun finishRecordingToPending() {
        val take = audioRecorder.stop(save = true)
        if (take != null) {
            pendingAttachments = pendingAttachments + StagedDesktopMedia(
                path = take.relPath,
                mime = "audio/wav",
                size = take.size,
                duration = take.durationMs,
                sha256 = take.sha256,
            )
            pasteHint = "已录制语音 ${WindowsAudio.formatAudioTime(take.durationMs)}，按 Enter 或点击 ✓ 记录"
        } else if (audioRecorder.errorHint.isNotBlank()) {
            pasteHint = audioRecorder.errorHint
        }
    }

    fun insertInputNewline() {
        val text = input.text
        val start = input.selection.min.coerceIn(0, text.length)
        val end = input.selection.max.coerceIn(0, text.length)
        input = TextFieldValue(
            text = text.replaceRange(start, end, "\n"),
            selection = TextRange(start + 1),
        )
    }

    val submitIdea = {
        if (audioRecorder.recording) {
            finishRecordingToPending()
        }
        val text = input.text.trim()
        if (text.isNotEmpty() || pendingAttachments.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val toSave = pendingAttachments.map { m ->
                val file = DesktopApp.mediaDir.resolve(m.path)
                val size = if (m.size > 0L) m.size else file.takeIf { it.isFile }?.length() ?: 0L
                val hash = m.sha256.ifBlank { runCatching { NoteUtils.sha256(file) }.getOrDefault("") }
                IdeaActions.IdeaAttachmentInput(
                    path = m.path,
                    mime = m.mime,
                    size = size,
                    duration = m.duration,
                    sha256 = hash,
                )
            }
            IdeaActions.createIdea(db, text, toSave, now)
            pendingAttachments = emptyList()
            pasteHint = ""
            input = TextFieldValue("")
            DesktopApp.bump()
        }
    }

    fun todayQuickDueMillis(): Long = TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone)

    fun tomorrowQuickDueMillis(): Long {
        val now = System.currentTimeMillis()
        return TaskTime.defaultDateDueMillis(local(now).date.plus(DatePeriod(days = 1)), desktopZone)
    }

    fun executeQuickTaskConversion(idea: Ideas, dueMillis: Long, label: String, allowDrop: Boolean) {
        val now = System.currentTimeMillis()
        val atts = attsByIdea[idea._id].orEmpty()
        val taskId = IdeaActions.convertIdeaToTask(
            db = db,
            ideaId = idea._id,
            dueMillis = dueMillis,
            allowDropAttachments = allowDrop,
            nowMillis = now,
        )
        if (taskId != null) {
            if (allowDrop && atts.isNotEmpty()) {
                atts.forEach { DesktopAudioPlayer.stopIfMatches(DesktopApp.mediaDir.resolve(it.path)) }
                WindowsMedia.deleteUnusedMediaFiles(db, atts.map { it.path })
            }
            statusNotice = "已排期到$label，移入待办日程"
            lastArchivedNoteId = null
            DesktopApp.bump()
        }
    }

    fun requestTaskConversion(idea: Ideas, dueMillis: Long, label: String?, openEditor: Boolean) {
        if (IdeaActions.canConvertIdeaToTask(db, idea._id)) {
            if (openEditor) {
                onConvertToTask(idea, dueMillis, false)
            } else {
                executeQuickTaskConversion(idea, dueMillis, label ?: dateHead(dueMillis), allowDrop = false)
            }
        } else {
            confirmDropConversion = PendingTaskConversion(idea, dueMillis, label, openEditor)
        }
    }

    fun requestHabitConversion(idea: Ideas) {
        val hasAtts = attsByIdea[idea._id].orEmpty().isNotEmpty()
        if (hasAtts) {
            confirmDropHabitConversion = idea
        } else {
            onConvertToHabit(idea)
        }
    }

    fun archiveIdeaToNotes(idea: Ideas, targetListId: Long, targetName: String) {
        val now = System.currentTimeMillis()
        val noteId = IdeaActions.archiveIdeaToNote(db, idea._id, targetListId, now)
        if (noteId != null) {
            lastArchivedNoteId = noteId
            statusNotice = "已转为 Markdown 记事并归入「$targetName」"
            DesktopApp.bump()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val gridColumns = when {
            maxWidth < 720.dp -> 1
            maxWidth < 1160.dp -> 2
            else -> 3
        }

        // 与记事编辑面板一致的拖拽导入：桌面图片/文件直接拖入想法页即可作为附件暂存
        val dropTarget = remember {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) {
                    isDragHovering = true
                }

                override fun onExited(event: DragAndDropEvent) {
                    isDragHovering = false
                }

                override fun onEnded(event: DragAndDropEvent) {
                    isDragHovering = false
                }

                override fun onDrop(event: DragAndDropEvent): Boolean {
                    isDragHovering = false
                    val data = event.dragData()
                    if (data is DragData.FilesList) {
                        val files = data.readFiles().mapNotNull { raw ->
                            runCatching {
                                if (raw.startsWith("file:", ignoreCase = true)) File(URI(raw)) else File(raw)
                            }.getOrNull()
                        }
                        if (files.isNotEmpty()) {
                            scope.launch(Dispatchers.Swing) {
                                val imported = withContext(Dispatchers.IO) {
                                    files.mapNotNull { f -> runCatching { WindowsMedia.importMediaWithMeta(f) }.getOrNull() }
                                }
                                if (imported.isNotEmpty()) {
                                    pendingAttachments = pendingAttachments + imported
                                    pasteHint = "已拖入 ${imported.size} 个附件，按 Enter 一并记录"
                                }
                            }
                            return true
                        }
                    }
                    return false
                }
            }
        }

        Column(
            Modifier
                .widthIn(max = 1320.dp)
                .fillMaxSize()
                .padding(20.dp)
                .dragAndDropTarget(
                    shouldStartDragAndDrop = { true },
                    target = dropTarget,
                ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("想法", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                if (ideas.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text("${ideas.size}", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
                }
                if (ideas.isNotEmpty()) {
                    TextButton(onClick = { selecting = !selecting; selected = emptySet() }) {
                        Text(if (selecting) "取消多选" else "多选", fontSize = 13.sp)
                    }
                }
                if (statusNotice.isNotBlank()) {
                    Spacer(Modifier.width(12.dp))
                    Text(statusNotice, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    lastArchivedNoteId?.let { noteId ->
                        TextButton(
                            onClick = { onOpenNote(noteId) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp),
                        ) { Text("查看记事", fontSize = 12.sp) }
                    }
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
                        if (ev.key == Key.Enter && input.composition != null) {
                            false
                        } else when {
                            ev.key == Key.Enter && ev.isShiftPressed -> {
                                insertInputNewline()
                                true
                            }
                            ev.key == Key.Enter && ev.isCtrlPressed -> {
                                insertInputNewline()
                                true
                            }
                            ev.shouldCommitOnEnter(input.composition) -> {
                                if (ideaSubmitThrottle.tryAcquire(input.text, System.currentTimeMillis())) {
                                    submitIdea()
                                }
                                true
                            }
                            ev.isCtrlPressed && ev.key == Key.V &&
                                (WindowsMedia.hasClipboardMedia() || (ev.isShiftPressed && WindowsMedia.hasClipboardText())) -> {
                                fun replaceSelection(snippet: String) {
                                    val cur = input.text
                                    val start = input.selection.min.coerceIn(0, cur.length)
                                    val end = input.selection.max.coerceIn(start, cur.length)
                                    val next = cur.substring(0, start) + snippet + cur.substring(end)
                                    input = input.copy(text = next, selection = TextRange(start + snippet.length))
                                }
                                if (ev.isShiftPressed) {
                                    val text = WindowsMedia.readClipboardText()
                                    if (!text.isNullOrEmpty()) {
                                        replaceSelection(text)
                                        true
                                    } else false
                                } else if (WindowsMedia.preferClipboardText()) {
                                    WindowsMedia.readClipboardText()?.let(::replaceSelection)
                                    true
                                } else {
                                    pasteIdeaMedia()
                                    true
                                }
                            }
                            else -> false
                        }
                    } else false
                }.trackTextFocus(),
                placeholder = {
                    Text(
                        if (isDragHovering) "松开鼠标，把文件加入这条想法…"
                        else "记个想法…（回车秒记，支持 Ctrl+V 贴图、语音录音，Shift+Enter 换行）",
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 4.dp)) {
                        DesktopTooltip(if (audioRecorder.recording) "停止录音" else "语音记录") {
                            IconButton(
                                onClick = {
                                    if (audioRecorder.recording) {
                                        finishRecordingToPending()
                                    } else {
                                        DesktopAudioPlayer.stop()
                                        if (!audioRecorder.start() && audioRecorder.errorHint.isNotBlank()) {
                                            pasteHint = audioRecorder.errorHint
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    IcMic,
                                    if (audioRecorder.recording) "停止录音" else "语音记录",
                                    tint = if (audioRecorder.recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        DesktopTooltip("记录想法", "Enter") {
                            IconButton(onClick = {
                                if (ideaSubmitThrottle.tryAcquire(input.text, System.currentTimeMillis())) {
                                    submitIdea()
                                }
                            }) {
                                Icon(Icons.Filled.Check, "记录")
                            }
                        }
                    }
                },
            )
            if (audioRecorder.recording) {
                Spacer(Modifier.height(8.dp))
                NoteRecordingBanner(
                    recorder = audioRecorder,
                    onStopAndAttach = { finishRecordingToPending() },
                    onCancel = { audioRecorder.cancel() },
                )
            }
            if (pendingAttachments.isNotEmpty() || pasteHint.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    pendingAttachments.forEach { m ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                        ) {
                            Text(
                                m.path,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 180.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            DesktopTooltip("移除附件") {
                                IconButton(
                                    onClick = {
                                        runCatching { DesktopApp.mediaDir.resolve(m.path).delete() }
                                        WindowsMedia.evictMediaCache(m.path)
                                        pendingAttachments = pendingAttachments.filterNot { it.path == m.path }
                                        if (pendingAttachments.isEmpty()) pasteHint = ""
                                    },
                                    modifier = Modifier.size(18.dp),
                                ) {
                                    Icon(Icons.Filled.Close, "移除附件", modifier = Modifier.size(12.dp))
                                }
                            }
                        }
                    }
                    if (pasteHint.isNotBlank()) {
                        Text(
                            pasteHint,
                            fontSize = 11.sp,
                            color = if (audioRecorder.errorHint.isNotBlank() && pasteHint == audioRecorder.errorHint) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (selecting) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已选 ${selected.size} 条")
                    TextButton(onClick = { selected = filtered.map { it._id }.toSet() }) { Text("全选当前结果") }
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        TextButton(enabled = selected.isNotEmpty(), onClick = { menu = true }) { Text("归入记事 ▾") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("全部记事") }, onClick = {
                                menu = false
                                archiveTarget = DesktopApp.unfiledListId() to "全部记事"
                            })
                            noteLists.forEach { list ->
                                DropdownMenuItem(text = { Text(list.name) }, onClick = {
                                    menu = false
                                    archiveTarget = list._id to list.name
                                })
                            }
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(gridColumns),
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 8.dp),
                    verticalItemSpacing = 12.dp,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(filtered, key = { "idea-${it._id}" }) { idea ->
                        val atts = attsByIdea[idea._id].orEmpty()
                        val dKey = "idea-${idea._id}"
                        if (selecting) {
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (idea._id in selected) Pal.selectedBgColor(dark) else MaterialTheme.colorScheme.surface)
                                .clickable {
                                    selected = if (idea._id in selected) selected - idea._id else selected + idea._id
                                }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.Checkbox(checked = idea._id in selected, onCheckedChange = null)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(idea.content.ifBlank { "附件想法" }, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    if (atts.isNotEmpty()) Text("${atts.size} 个附件", fontSize = 12.sp)
                                    Text("${dateHead(idea.created)} ${timeOf(idea.created)}", fontSize = 12.sp)
                                }
                            }
                        } else IdeaCard(
                            modifier = Modifier.dissolveTarget(dKey),
                            dark = dark,
                            idea = idea,
                            attachments = atts,
                            noteLists = noteLists,
                            onScheduleToday = { requestTaskConversion(idea, todayQuickDueMillis(), "今天", openEditor = false) },
                            onScheduleTomorrow = { requestTaskConversion(idea, tomorrowQuickDueMillis(), "明天", openEditor = false) },
                            onPickDate = { pickingDateIdea = idea },
                            onOpenTaskEditor = { requestTaskConversion(idea, todayQuickDueMillis(), null, openEditor = true) },
                            onConvertToHabit = { requestHabitConversion(idea) },
                            onArchiveToAllNotes = { archiveIdeaToNotes(idea, DesktopApp.unfiledListId(), "全部记事") },
                            onArchiveToList = { targetList -> archiveIdeaToNotes(idea, targetList._id, targetList.name) },
                            onOpenEdit = { editingIdea = idea },
                            onDelete = { deletingIdea = idea },
                            onRemoveAttachment = { att -> attachmentDeleteTarget = idea to att },
                        )
                    }
                    if (filtered.isEmpty()) {
                        item(span = StaggeredGridItemSpan.FullLine) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            ) {
                                EmptyMascotState(
                                    text = if (searchQuery.isNotBlank()) "没有匹配「${searchQuery.trim()}」的想法" else "灵光一闪，先记在这里",
                                    kind = DomainKind.IDEA,
                                    hint = if (searchQuery.isNotBlank()) null else "支持文字、语音和贴图，随时转为待办、习惯或归入记事",
                                )
                                if (searchQuery.isNotBlank()) {
                                    TextButton(onClick = { onSearchChange("") }) { Text("清空搜索") }
                                }
                            }
                        }
                    }
                }
                DesktopVerticalScrollbar(listState, gridColumns)
            }
        }
    }

    archiveTarget?.let { (id, title) ->
        AlertDialog(
            onDismissRequest = { archiveTarget = null },
            title = { Text("归入「$title」") },
            text = { Text("将 ${selected.size} 条想法分别转为 Markdown 记事，保留原有附件，原想法移入回收站。") },
            confirmButton = {
                TextButton(enabled = selected.isNotEmpty(), onClick = {
                    val count = IdeaActions.archiveIdeas(db, selected, id, System.currentTimeMillis())
                    statusNotice = if (count > 0) "已归档 $count 条想法" else "清单或想法已失效"
                    lastArchivedNoteId = null
                    archiveTarget = null
                    selected = emptySet()
                    selecting = false
                    DesktopApp.bump()
                }) { Text("确认归档") }
            },
            dismissButton = { TextButton(onClick = { archiveTarget = null }) { Text("取消") } },
        )
    }

    // 选日期转待办弹窗
    pickingDateIdea?.let { target ->
        val dateState = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { pickingDateIdea = null },
            confirmButton = {
                TextButton(onClick = {
                    dateState.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        val due = TaskTime.defaultDateDueMillis(d, desktopZone)
                        requestTaskConversion(target, due, dateHead(due), openEditor = false)
                    }
                    pickingDateIdea = null
                }) { Text("确定", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                TextButton(onClick = { pickingDateIdea = null }) { Text("取消", maxLines = 1, softWrap = false) }
            },
        ) { DatePicker(dateState) }
    }

    // 带附件想法转待办确认弹窗
    confirmDropConversion?.let { pending ->
        val attCount = attsByIdea[pending.idea._id].orEmpty().size
        AlertDialog(
            onDismissRequest = { confirmDropConversion = null },
            title = { Text("转为待办将移除附件") },
            text = { Text("该想法带有 $attCount 个图片/音频/视频附件，待办不支持附件。转为待办将丢弃这些附件；如需保留附件，请使用「归入记事」。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDropConversion = null
                    if (pending.openEditor) {
                        onConvertToTask(pending.idea, pending.dueMillis, true)
                    } else {
                        executeQuickTaskConversion(
                            pending.idea,
                            pending.dueMillis,
                            pending.label ?: dateHead(pending.dueMillis),
                            allowDrop = true,
                        )
                    }
                }) { Text("确认丢弃附件并转待办", color = Pal.dangerColor(dark)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDropConversion = null }) { Text("取消") }
            },
        )
    }

    // 带附件想法转习惯确认弹窗
    confirmDropHabitConversion?.let { targetIdea ->
        val attCount = attsByIdea[targetIdea._id].orEmpty().size
        AlertDialog(
            onDismissRequest = { confirmDropHabitConversion = null },
            title = { Text("转为习惯将移除附件") },
            text = { Text("该想法带有 $attCount 个图片/音频/视频附件，习惯不支持附件。转为习惯将丢弃这些附件；如需保留附件，请使用「归入记事」。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDropHabitConversion = null
                    onConvertToHabit(targetIdea)
                }) { Text("确认丢弃附件并转习惯", color = Pal.dangerColor(dark)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDropHabitConversion = null }) { Text("取消") }
            },
        )
    }

    // 删除确认弹窗
    deletingIdea?.let { target ->
        val preview = target.content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().ifBlank { "（附件想法）" }
        val dKey = "idea-${target._id}"
        AlertDialog(
            onDismissRequest = { deletingIdea = null },
            title = { Text("删除想法") },
            text = { Text("将「$preview」移入回收站？") },
            confirmButton = {
                TextButton(onClick = {
                    deletingIdea = null
                    attsByIdea[target._id].orEmpty().forEach {
                        DesktopAudioPlayer.stopIfMatches(DesktopApp.mediaDir.resolve(it.path))
                    }
                    val commit = {
                        val now = System.currentTimeMillis()
                        IdeaActions.softDeleteIdea(db, target._id, now)
                        DesktopApp.bump()
                    }
                    if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.DUST, commit) else commit()
                }) { Text("删除", color = Pal.dangerColor(dark), maxLines = 1, softWrap = false) }
            },
            dismissButton = { TextButton(onClick = { deletingIdea = null }) { Text("取消", maxLines = 1, softWrap = false) } },
        )
    }

    // 附件删除确认：避免卡片上的 × 误触直接清掉磁盘文件
    attachmentDeleteTarget?.let { (idea, att) ->
        AlertDialog(
            onDismissRequest = { attachmentDeleteTarget = null },
            title = { Text("删除附件") },
            text = { Text("从这条想法中移除「${att.path.substringAfterLast('/')}」？如果其他记事/想法仍引用该文件，磁盘文件会保留。") },
            confirmButton = {
                TextButton(onClick = {
                    attachmentDeleteTarget = null
                    val now = System.currentTimeMillis()
                    db.yiqi.attachmentsQueries.softDeleteDetachedAttachment(now, now, att._id)
                    WindowsMedia.deleteUnusedMediaFiles(db, listOf(att.path))
                    DesktopApp.bump()
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { attachmentDeleteTarget = null }) { Text("取消") } },
        )
    }

    // 编辑想法弹窗（支持保存正文、增删附件或直接三向转化）
    editingIdea?.let { idea ->
        var text by remember(idea._id) { mutableStateOf(idea.content) }
        val existingAttachments = remember(idea._id) {
            db.yiqi.attachmentsQueries.selectForIdea(idea._id).executeAsList()
        }
        var removedIds by remember(idea._id) { mutableStateOf<Set<Long>>(emptySet()) }
        var staged by remember(idea._id) { mutableStateOf<List<StagedDesktopMedia>>(emptyList()) }
        var editError by remember(idea._id) { mutableStateOf("") }
        var confirmDiscardEdit by remember(idea._id) { mutableStateOf(false) }
        val editScroll = rememberScrollState()
        val stagedCleanupRef = remember(idea._id) {
            java.util.concurrent.atomic.AtomicReference<List<StagedDesktopMedia>>(emptyList())
        }
        fun updateStaged(next: List<StagedDesktopMedia>) {
            staged = next
            stagedCleanupRef.set(next)
        }
        DisposableEffect(idea._id) {
            onDispose {
                stagedCleanupRef.get().forEach { m ->
                    runCatching { DesktopApp.mediaDir.resolve(m.path).delete() }
                    WindowsMedia.evictMediaCache(m.path)
                }
            }
        }
        val visibleExisting = existingAttachments.filterNot { it._id in removedIds }
        val stagedAttachments = staged.mapIndexed { idx, m ->
            Attachments(
                _id = -(idx + 1L),
                note = -1L,
                idea = idea._id,
                path = m.path,
                mime = m.mime,
                size = m.size,
                duration = m.duration,
                sort = idx.toLong(),
                sha256 = m.sha256,
                deleted = 0L,
                uuid = null,
                updated_at = 0L,
            )
        }
        val allAttachments = visibleExisting + stagedAttachments
        val editDirty = text != idea.content || removedIds.isNotEmpty() || staged.isNotEmpty()
        val canSaveEdit = text.trim().isNotEmpty() || allAttachments.isNotEmpty()

        fun commitEdits() {
            val trimmed = text.trim()
            if (trimmed.isEmpty() && allAttachments.isEmpty()) return
            val now = System.currentTimeMillis()
            val removedPaths = existingAttachments.filter { it._id in removedIds }.map { it.path }
            db.yiqi.transaction {
                if (trimmed != idea.content.trim()) {
                    IdeaActions.updateIdea(db, idea._id, trimmed, now)
                }
                removedIds.forEach { id ->
                    db.yiqi.attachmentsQueries.softDeleteDetachedAttachment(now, now, id)
                }
                val baseSort = (existingAttachments.maxOfOrNull { it.sort } ?: -1L) + 1L
                staged.forEachIndexed { idx, m ->
                    val file = DesktopApp.mediaDir.resolve(m.path)
                    val size = if (m.size > 0L) m.size else file.takeIf { it.isFile }?.length() ?: 0L
                    val hash = m.sha256.ifBlank { runCatching { NoteUtils.sha256(file) }.getOrDefault("") }
                    db.yiqi.attachmentsQueries.insertIdeaAttachment(
                        idea._id,
                        m.path,
                        m.mime,
                        size,
                        m.duration,
                        baseSort + idx,
                        hash,
                        UUID.randomUUID().toString(),
                        now,
                    )
                }
            }
            removedPaths.takeIf { it.isNotEmpty() }?.let { WindowsMedia.deleteUnusedMediaFiles(db, it) }
            updateStaged(emptyList())
            removedIds = emptySet()
            DesktopApp.bump()
        }

        val save = {
            if (canSaveEdit) {
                commitEdits()
                editingIdea = null
            }
        }
        val requestCloseEdit = {
            if (editDirty) confirmDiscardEdit = true else editingIdea = null
        }
        AlertDialog(
            onDismissRequest = requestCloseEdit,
            title = { Text("编辑想法") },
            text = {
                Box(Modifier.heightIn(max = 430.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(editScroll).padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed && ev.key == Key.Enter) {
                                save()
                                true
                            } else false
                        }.trackTextFocus(),
                        minLines = 4,
                        placeholder = { Text("想法内容（Ctrl+Enter 保存）") },
                    )
                    if (editError.isNotBlank()) {
                        Text(editError, fontSize = 12.sp, color = Pal.dangerColor(dark))
                    }
                    if (allAttachments.isNotEmpty()) {
                        NoteMediaBlock(
                            attachments = allAttachments,
                            compact = false,
                            onRemove = { att ->
                                if (att._id > 0L) {
                                    removedIds = removedIds + att._id
                                } else {
                                    runCatching { DesktopApp.mediaDir.resolve(att.path).delete() }
                                    WindowsMedia.evictMediaCache(att.path)
                                    updateStaged(staged.filterNot { it.path == att.path })
                                }
                            },
                        )
                    }
                    TextButton(
                        onClick = {
                            scope.launch(Dispatchers.Swing) {
                                val files = WindowsMedia.pickOpenFiles("选择附件", null)
                                if (files.isNotEmpty()) {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            files.filter { it.isFile }.map { WindowsMedia.importMediaWithMeta(it) }
                                        }
                                    }
                                    result.onSuccess {
                                        updateStaged(staged + it)
                                        editError = ""
                                    }.onFailure {
                                        editError = "添加附件失败：${it.message ?: "无法读取文件"}"
                                    }
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    ) { Text("添加附件…", fontSize = 12.sp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                val updated = text.trim()
                                commitEdits()
                                editingIdea = null
                                requestTaskConversion(idea.copy(content = updated.ifEmpty { idea.content }), todayQuickDueMillis(), null, openEditor = true)
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("转待办并编辑…", fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = {
                                val updated = text.trim()
                                val hadAtts = allAttachments.isNotEmpty()
                                commitEdits()
                                editingIdea = null
                                val nextIdea = idea.copy(content = updated.ifEmpty { idea.content })
                                if (hadAtts) confirmDropHabitConversion = nextIdea else onConvertToHabit(nextIdea)
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("转为习惯…", fontSize = 12.sp)
                        }
                    }
                }
                DesktopVerticalScrollbar(editScroll)
                }
            },
            confirmButton = { TextButton(enabled = canSaveEdit, onClick = save) { Text("保存", maxLines = 1, softWrap = false) } },
            dismissButton = { TextButton(onClick = requestCloseEdit) { Text("取消", maxLines = 1, softWrap = false) } },
        )
        if (confirmDiscardEdit) {
            AlertDialog(
                onDismissRequest = { confirmDiscardEdit = false },
                title = { Text("有未保存的修改") },
                text = { Text("放弃本次对想法的改动吗？") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDiscardEdit = false
                        editingIdea = null
                    }) { Text("放弃修改", color = Pal.dangerColor(dark)) }
                },
                dismissButton = { TextButton(onClick = { confirmDiscardEdit = false }) { Text("继续编辑") } },
            )
        }
    }
}

/**
 * 大屏瀑布流想法卡片：标题 + 摘要 + 附件 + 底部糖果色流转胶囊。
 * 与 Android 端一致：想法身份色为暖阳黄，转待办/转习惯/归入记事各用自己的域色。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdeaCard(
    modifier: Modifier,
    dark: Boolean,
    idea: Ideas,
    attachments: List<Attachments>,
    noteLists: List<Lists>,
    onScheduleToday: () -> Unit,
    onScheduleTomorrow: () -> Unit,
    onPickDate: () -> Unit,
    onOpenTaskEditor: () -> Unit,
    onConvertToHabit: () -> Unit,
    onArchiveToAllNotes: () -> Unit,
    onArchiveToList: (Lists) -> Unit,
    onOpenEdit: () -> Unit,
    onDelete: () -> Unit,
    onRemoveAttachment: (Attachments) -> Unit,
) {
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    var showTaskMenu by remember { mutableStateOf(false) }
    var showArchiveMenu by remember { mutableStateOf(false) }
    var contextMenuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }

    val lines = remember(idea.content) {
        idea.content.replace("\r\n", "\n").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }
    val displayTitle = lines.firstOrNull() ?: "（图片 / 录音想法）"
    val displaySubtitle = lines.drop(1).joinToString(" ").take(160)
    val shape = RoundedCornerShape(Pal.radiusCard)

    Box(modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .hoverLift(hovered, shape)
                .hoverable(interaction)
                .focusable(interactionSource = interaction)
                .pointerInput(idea._id) {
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
            shape = shape,
            color = if (hovered) Pal.hoverSurfaceBg(dark) else MaterialTheme.colorScheme.surface,
            border = if (hovered || focused) {
                BorderStroke(1.2.dp, Candy.main(DomainKind.IDEA).copy(alpha = 0.45f))
            } else {
                Pal.subtleCardBorder(MaterialTheme.colorScheme)
            },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .clickable(interactionSource = interaction, indication = null, onClick = onOpenEdit)
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.size(30.dp).clip(RoundedCornerShape(10.dp))
                            .background(Candy.soft(DomainKind.IDEA, dark)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(IcIdea, null, Modifier.size(17.dp), tint = Candy.ink(DomainKind.IDEA, dark))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            displayTitle,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (displaySubtitle.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                displaySubtitle,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            buildString {
                                append(dateHead(idea.created))
                                append(" ")
                                append(timeOf(idea.created))
                                if (attachments.isNotEmpty()) {
                                    append(" · ")
                                    append(mediaSummaryLabel(attachments))
                                }
                            },
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                        )
                    }
                    if (hovered || focused || contextMenuOpen) {
                        DesktopTooltip("删除想法") {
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

                if (attachments.isNotEmpty()) {
                    Spacer(Modifier.height(9.dp))
                    NoteMediaBlock(
                        attachments,
                        compact = true,
                        onDeleteInViewer = onRemoveAttachment,
                        onRemove = onRemoveAttachment,
                    )
                }

                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box {
                        IdeaActionChip("转待办", DomainKind.TASK, dark) { showTaskMenu = true }
                        DesktopContextMenu(
                            expanded = showTaskMenu,
                            offset = DpOffset.Zero,
                            onDismissRequest = { showTaskMenu = false },
                        ) {
                            DesktopMenuItem("今天", Icons.Filled.DateRange) { showTaskMenu = false; onScheduleToday() }
                            DesktopMenuItem("明天 09:00", Icons.Filled.DateRange) { showTaskMenu = false; onScheduleTomorrow() }
                            DesktopMenuItem("选择日期…", Icons.Filled.DateRange) { showTaskMenu = false; onPickDate() }
                            DesktopMenuDivider()
                            DesktopMenuItem("编辑并转待办…", Icons.Filled.Edit) { showTaskMenu = false; onOpenTaskEditor() }
                        }
                    }
                    IdeaActionChip("转习惯", DomainKind.HABIT, dark, onConvertToHabit)
                    Box {
                        IdeaActionChip("归入记事", DomainKind.NOTE, dark) {
                            if (noteLists.isEmpty()) onArchiveToAllNotes() else showArchiveMenu = true
                        }
                        DesktopContextMenu(
                            expanded = showArchiveMenu,
                            offset = DpOffset.Zero,
                            onDismissRequest = { showArchiveMenu = false },
                        ) {
                            DesktopMenuItem("全部记事（不指定清单）", icon = IcNote) {
                                showArchiveMenu = false
                                onArchiveToAllNotes()
                            }
                            if (noteLists.isNotEmpty()) {
                                DesktopMenuDivider()
                            }
                            noteLists.forEach { l ->
                                DesktopMenuItem(l.name, icon = listIcon(l.icon)) {
                                    showArchiveMenu = false
                                    onArchiveToList(l)
                                }
                            }
                        }
                    }
                }
            }
        }

        DesktopContextMenu(
            expanded = contextMenuOpen,
            offset = menuOffset,
            onDismissRequest = { contextMenuOpen = false },
        ) {
            DesktopMenuItem("转为待办 · 今天", Icons.Filled.DateRange) { contextMenuOpen = false; onScheduleToday() }
            DesktopMenuItem("转为待办 · 明天 09:00", Icons.Filled.DateRange) { contextMenuOpen = false; onScheduleTomorrow() }
            DesktopMenuItem("转为待办 · 选日期…", Icons.Filled.DateRange) { contextMenuOpen = false; onPickDate() }
            DesktopMenuItem("编辑并转为待办…", Icons.Filled.Edit) { contextMenuOpen = false; onOpenTaskEditor() }
            DesktopMenuDivider()
            DesktopMenuItem("转为习惯…", IcHabit) { contextMenuOpen = false; onConvertToHabit() }
            DesktopMenuDivider()
            DesktopMenuItem("归入「全部记事」", icon = IcNote) {
                contextMenuOpen = false
                onArchiveToAllNotes()
            }
            if (noteLists.isNotEmpty()) {
                noteLists.forEach { l ->
                    DesktopMenuItem("归入记事「${l.name}」", icon = listIcon(l.icon)) {
                        contextMenuOpen = false
                        onArchiveToList(l)
                    }
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("编辑想法", Icons.Filled.Edit) { contextMenuOpen = false; onOpenEdit() }
            DesktopMenuItem("删除", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { contextMenuOpen = false; onDelete() }
        }
    }
}

@Composable
private fun IdeaActionChip(
    label: String,
    kind: DomainKind = DomainKind.TASK,
    dark: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(DesignTokens.chip))
            .background(Candy.soft(kind, dark).copy(alpha = if (hovered) 1f else 0.72f))
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            fontSize = 11.5.sp,
            fontWeight = if (hovered) FontWeight.SemiBold else FontWeight.Medium,
            color = Candy.ink(kind, dark),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 通用空态占位：小栖 + 温柔文案。 */
@Composable
fun EmptyMascotState(
    text: String,
    mood: MascotMood = MascotMood.IDLE,
    kind: DomainKind? = null,
    hint: String? = null,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.3f
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            YiqiMascot(mood = mood, size = 80.dp)
            if (kind != null) {
                val icon = when (kind) {
                    DomainKind.IDEA -> IcIdea
                    DomainKind.TASK -> IcToday
                    DomainKind.HABIT -> IcHabit
                    DomainKind.NOTE -> IcNote
                }
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(x = (-2).dp, y = (-2).dp)
                        .size(28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Candy.soft(kind, dark))
                        .border(1.5.dp, Candy.main(kind).copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, null, Modifier.size(16.dp), tint = Candy.main(kind))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
        if (!hint.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.8f))
        }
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
