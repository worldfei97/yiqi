package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.notes.Markdown
import io.github.wufei.yiqi.notes.MarkdownBody
import io.github.wufei.yiqi.notes.MarkdownEditorLogic
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.hypot


/** 弹窗形态记事编辑器（用于窄屏 < 820dp 或从 Ctrl+K 全局搜索跨页直达），自动受主窗可用宽高钳制绝不裁切。 */
@Composable
fun NoteEditorDialog(noteId: Long?, defaultListId: Long? = null, onOpenProject: (Long) -> Unit = {}, onClose: () -> Unit) {
    var viewMode by remember(noteId) { mutableStateOf(if (noteId != null) NoteViewMode.READ else NoteViewMode.EDIT) }
    val controller = remember(noteId) { NoteEditorController() }
    val backdropInteraction = remember { MutableInteractionSource() }
    val surfaceInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = { controller.requestClose?.invoke() ?: onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = backdropInteraction, indication = null) {
                    controller.requestClose?.invoke() ?: onClose()
                },
            contentAlignment = Alignment.Center,
        ) {
            val desiredWidth = if (viewMode == NoteViewMode.SPLIT) 1080.dp else 780.dp
            val availableWidth = (maxWidth - 40.dp).coerceAtLeast(240.dp)
            val availableHeight = (maxHeight - 36.dp).coerceAtLeast(240.dp)
            val clampedWidth = minOf(desiredWidth, availableWidth)
            val clampedHeight = minOf(820.dp, availableHeight)

            Box(
                modifier = Modifier
                    .width(clampedWidth)
                    .height(clampedHeight)
                    .clickable(interactionSource = surfaceInteraction, indication = null) {},
            ) {
                NoteEditorPanel(
                    noteId = noteId,
                    defaultListId = defaultListId,
                    embedded = false,
                    controller = controller,
                    onViewModeChange = { viewMode = it },
                    onOpenProject = onOpenProject,
                    onClose = onClose,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/**
 * 可复用记事编辑器/阅读器核心面板：
 * 既可作为右侧常驻面板（embedded = true），也可包裹在 NoteEditorDialog 中作为弹窗（embedded = false）。
 */
@Composable
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
internal fun NoteEditorPanel(
    noteId: Long?,
    defaultListId: Long? = null,
    embedded: Boolean = false,
    controller: NoteEditorController = remember { NoteEditorController() },
    focusMode: Boolean = false,
    onToggleFocusMode: () -> Unit = {},
    onViewModeChange: (NoteViewMode) -> Unit = {},
    onBodyFocusChange: (Boolean) -> Unit = {},
    onSavedNoteId: (Long) -> Unit = {},
    onDeleted: (Long) -> Unit = {},
    onOpenProject: (Long) -> Unit = {},
    onClose: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val version = DesktopApp.dataVersion.value
    val darkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    var currentNoteId by remember(noteId) { mutableStateOf(noteId) }
    val initialNote = remember(noteId) {
        noteId?.let { db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    val noteLists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }
    val livePin = remember(version, currentNoteId) {
        currentNoteId?.let { id ->
            db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { it._id == id }?.pin ?: 0L
        } ?: 0L
    }
    val linkedProjects = remember(version, currentNoteId) {
        currentNoteId?.let { id -> ProjectActions.selectLinkedProjectsForNote(db, id) } ?: emptyList()
    }
    val allAliveProjects = remember(version) {
        ProjectMath.sortProjects(db.yiqi.projectsQueries.selectAliveProjects().executeAsList())
    }

    // 基准已保存快照
    var savedTitle by remember(noteId) { mutableStateOf(initialNote?.title ?: "") }
    var savedBody by remember(noteId) { mutableStateOf(initialNote?.body ?: "") }
    var savedFormat by remember(noteId) { mutableStateOf(initialNote?.body_format ?: Markdown.FORMAT) }
    var savedListId by remember(noteId, defaultListId) {
        mutableStateOf(initialNote?.list_id ?: defaultListId ?: DesktopApp.unfiledListId())
    }
    var persistedAttachments by remember(noteId) {
        mutableStateOf(initialNote?.let { db.yiqi.attachmentsQueries.selectForNote(it._id).executeAsList() } ?: emptyList())
    }

    // 编辑态草稿与内存暂存附件增删
    var title by remember(noteId) { mutableStateOf(savedTitle) }
    var bodyValue by remember(noteId) { mutableStateOf(TextFieldValue(savedBody)) }
    val body = bodyValue.text
    var bodyFormat by remember(noteId) { mutableStateOf(savedFormat) }
    var selectedListId by remember(noteId, defaultListId) { mutableStateOf(savedListId) }
    var viewMode by remember(noteId) {
        mutableStateOf(if (initialNote != null) NoteViewMode.READ else NoteViewMode.EDIT)
    }
    var stagedAddedMedia by remember(noteId) { mutableStateOf<List<StagedDesktopMedia>>(emptyList()) }
    var stagedDeletedIds by remember(noteId) { mutableStateOf<Set<Long>>(emptySet()) }
    val audioRecorder = remember(noteId) { WindowsAudioRecorder() }

    LaunchedEffect(viewMode) { onViewModeChange(viewMode) }

    // 切换模式时保留光标与滚动位置
    val editScrollState = rememberScrollState()
    val previewScrollState = rememberScrollState()
    var syncingScrollFromEdit by remember { mutableStateOf(false) }
    var showOutline by remember { mutableStateOf(false) }
    val bodyUndoStack = remember(noteId) { ArrayDeque<TextFieldValue>() }
    val bodyRedoStack = remember(noteId) { ArrayDeque<TextFieldValue>() }
    var lastHistoryPushAt by remember(noteId) { mutableStateOf(0L) }
    fun recordBodyHistory(prev: TextFieldValue, next: TextFieldValue, force: Boolean = false) {
        if (prev.text == next.text) return
        if (!force && next.composition != null) return
        val now = System.currentTimeMillis()
        if (force || bodyUndoStack.isEmpty() || now - lastHistoryPushAt > 500L) {
            bodyUndoStack.addLast(prev)
            while (bodyUndoStack.size > 60) bodyUndoStack.removeFirst()
            lastHistoryPushAt = now
        }
        bodyRedoStack.clear()
    }
    fun updateBodyValue(next: TextFieldValue, forceHistory: Boolean = false) {
        recordBodyHistory(bodyValue, next, forceHistory)
        bodyValue = next
    }
    fun undoBody(): Boolean {
        val prev = bodyUndoStack.removeLastOrNull() ?: return false
        bodyRedoStack.addLast(bodyValue)
        bodyValue = prev
        return true
    }
    fun redoBody(): Boolean {
        val next = bodyRedoStack.removeLastOrNull() ?: return false
        bodyUndoStack.addLast(bodyValue)
        bodyValue = next
        return true
    }
    val headings = remember(body, bodyFormat) {
        if (bodyFormat != Markdown.FORMAT) emptyList()
        else body.lines().mapIndexedNotNull { idx, line ->
            val match = Regex("^(#{1,4})\\s+(.+)$").find(line.trimStart()) ?: return@mapIndexedNotNull null
            Triple(idx, match.groupValues[1].length, match.groupValues[2].trim())
        }
    }
    val charCount = remember(body) { body.count { !it.isWhitespace() } }
    val readingMinutes = remember(charCount) { ((charCount + 299) / 300).coerceAtLeast(if (charCount > 0) 1 else 0) }
    val titleFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }
    var bodyFocused by remember { mutableStateOf(false) }

    // 正文内查找与替换状态（切换记事时复位）
    var findBarOpen by remember(noteId) { mutableStateOf(false) }
    var replaceRowOpen by remember(noteId) { mutableStateOf(false) }
    var findQuery by remember(noteId) { mutableStateOf("") }
    var replaceQuery by remember(noteId) { mutableStateOf("") }
    var findMatchCase by remember(noteId) { mutableStateOf(false) }
    var activeMatchIndex by remember(noteId) { mutableIntStateOf(-1) }
    var findNotice by remember(noteId) { mutableStateOf("") }
    val findInputFocus = remember { FocusRequester() }
    var pendingFindFocus by remember(noteId) { mutableStateOf(false) }
    val findMatches = remember(body, findQuery, findMatchCase) {
        findNoteMatches(body, findQuery, findMatchCase)
    }
    LaunchedEffect(findMatches) {
        activeMatchIndex = when {
            findMatches.isEmpty() -> -1
            activeMatchIndex !in findMatches.indices -> 0
            else -> activeMatchIndex
        }
    }
    LaunchedEffect(pendingFindFocus, findBarOpen) {
        if (pendingFindFocus && findBarOpen) {
            delay(40)
            runCatching { findInputFocus.requestFocus() }
            pendingFindFocus = false
        }
    }
    fun jumpToFindMatch(index: Int) {
        val match = findMatches.getOrNull(index) ?: return
        activeMatchIndex = index
        findNotice = ""
        val frac = estimateScrollFractionForOffset(body, match.start)
        scope.launch {
            if (viewMode == NoteViewMode.EDIT || viewMode == NoteViewMode.SPLIT) {
                editScrollState.animateScrollTo((frac * editScrollState.maxValue).toInt())
            }
            if (viewMode == NoteViewMode.READ || viewMode == NoteViewMode.SPLIT) {
                previewScrollState.animateScrollTo((frac * previewScrollState.maxValue).toInt())
            }
        }
        if (viewMode != NoteViewMode.READ) {
            bodyValue = bodyValue.copy(selection = TextRange(match.start, match.endExclusive))
        }
    }
    fun openFindBar(withReplace: Boolean) {
        if (findQuery.isEmpty()) {
            val selMin = bodyValue.selection.min.coerceIn(0, body.length)
            val selMax = bodyValue.selection.max.coerceIn(selMin, body.length)
            if (selMax > selMin) {
                val selected = body.substring(selMin, selMax)
                if ('\n' !in selected && selected.length <= 80) {
                    findQuery = selected
                }
            }
        }
        if (withReplace && viewMode == NoteViewMode.READ) {
            viewMode = NoteViewMode.EDIT
        }
        findBarOpen = true
        if (withReplace) replaceRowOpen = true
        findNotice = ""
        pendingFindFocus = true
    }
    fun replaceCurrentMatch() {
        if (viewMode == NoteViewMode.READ || findMatches.isEmpty()) return
        val idx = activeMatchIndex.takeIf { it in findMatches.indices } ?: 0
        val target = findMatches[idx]
        val (nextText, replacedRange) = replaceMatchAt(body, target, replaceQuery)
        val selEnd = replacedRange.last + 1
        updateBodyValue(
            TextFieldValue(nextText, TextRange(replacedRange.first, selEnd.coerceAtLeast(replacedRange.first))),
            forceHistory = true,
        )
        val remaining = findNoteMatches(nextText, findQuery, findMatchCase)
        activeMatchIndex = nextMatchIndexAfterReplace(remaining, replacedRange)
        findNotice = "已替换 1 处"
    }
    fun replaceAllNoteMatches() {
        if (viewMode == NoteViewMode.READ || findMatches.isEmpty()) return
        val (nextText, count) = replaceAllMatches(body, findQuery, replaceQuery, findMatchCase)
        if (count > 0) {
            updateBodyValue(TextFieldValue(nextText, TextRange(0)), forceHistory = true)
            activeMatchIndex = -1
            findNotice = "已替换 $count 处"
        }
    }

    LaunchedEffect(viewMode, editScrollState.value, editScrollState.maxValue, previewScrollState.maxValue) {
        if (viewMode == NoteViewMode.SPLIT && editScrollState.isScrollInProgress && editScrollState.maxValue > 0 && previewScrollState.maxValue > 0) {
            syncingScrollFromEdit = true
            try {
                val ratio = editScrollState.value.toFloat() / editScrollState.maxValue.toFloat()
                previewScrollState.scrollTo((ratio * previewScrollState.maxValue).toInt())
            } finally {
                syncingScrollFromEdit = false
            }
        }
    }
    LaunchedEffect(viewMode, previewScrollState.value, editScrollState.maxValue, previewScrollState.maxValue) {
        if (viewMode == NoteViewMode.SPLIT && !syncingScrollFromEdit && previewScrollState.isScrollInProgress && previewScrollState.maxValue > 0 && editScrollState.maxValue > 0) {
            val ratio = previewScrollState.value.toFloat() / previewScrollState.maxValue.toFloat()
            editScrollState.scrollTo((ratio * editScrollState.maxValue).toInt())
        }
    }

    LaunchedEffect(noteId) {
        if (noteId == null) {
            delay(50)
            runCatching { titleFocus.requestFocus() }
        }
    }

    var showListMenu by remember { mutableStateOf(false) }
    var showLinkProjectMenu by remember { mutableStateOf(false) }
    var showInlineNewList by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var confirmDelete by remember(noteId) { mutableStateOf(false) }
    var pendingAttachmentDelete by remember(noteId) { mutableStateOf<Attachments?>(null) }
    var statusHint by remember { mutableStateOf("") }
    var isDragHovering by remember { mutableStateOf(false) }
    var lightboxIndex by remember(noteId) { mutableStateOf<Int?>(null) }

    val hasChanges = title.trim() != savedTitle ||
        body != savedBody ||
        bodyFormat != savedFormat ||
        selectedListId != savedListId ||
        stagedAddedMedia.isNotEmpty() ||
        stagedDeletedIds.isNotEmpty() ||
        audioRecorder.recording

    // 远端同步落库后自动刷新常驻阅读态：仅在阅读模式且无未保存草稿时回读，绝不覆盖正在编辑的内容
    LaunchedEffect(version, currentNoteId) {
        val id = currentNoteId ?: return@LaunchedEffect
        if (viewMode != NoteViewMode.READ || audioRecorder.recording) return@LaunchedEffect
        if (hasChanges || stagedAddedMedia.isNotEmpty() || stagedDeletedIds.isNotEmpty()) return@LaunchedEffect
        val fresh = db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == id }
            ?: return@LaunchedEffect
        val freshAtts = db.yiqi.attachmentsQueries.selectForNote(id).executeAsList()
        if (fresh.title == savedTitle && fresh.body == savedBody &&
            fresh.body_format == savedFormat && fresh.list_id == savedListId &&
            freshAtts.map { it._id } == persistedAttachments.map { it._id }
        ) {
            return@LaunchedEffect
        }
        savedTitle = fresh.title
        savedBody = fresh.body
        savedFormat = fresh.body_format
        val freshListId = fresh.list_id ?: savedListId
        savedListId = freshListId
        title = fresh.title
        bodyValue = TextFieldValue(fresh.body)
        bodyFormat = fresh.body_format
        selectedListId = freshListId
        persistedAttachments = freshAtts
    }

    val canSave = title.isNotBlank() || body.isNotBlank() ||
        persistedAttachments.any { it._id !in stagedDeletedIds } ||
        stagedAddedMedia.isNotEmpty() ||
        audioRecorder.recording

    fun discardStagedAddedFiles() {
        audioRecorder.cancel()
        stagedAddedMedia.forEach { m ->
            runCatching { DesktopApp.mediaDir.resolve(m.path).delete() }
            WindowsMedia.evictMediaCache(m.path)
        }
        stagedAddedMedia = emptyList()
    }

    DisposableEffect(noteId, controller) {
        NoteDraftRegistry.register(controller)
        onDispose {
            DesktopAudioPlayer.stop()
            discardStagedAddedFiles()
            onBodyFocusChange(false)
            controller.hasChanges = false
            controller.canSave = false
            controller.openFindReplace = null
            controller.closeFindBar = null
            NoteDraftRegistry.unregister(controller)
        }
    }

    fun applyEditResult(res: MarkdownEditorLogic.EditResult) {
        updateBodyValue(TextFieldValue(res.text, TextRange(res.selectionStart, res.selectionEnd)), forceHistory = true)
        runCatching { bodyFocus.requestFocus() }
    }

    fun appendImportedMedia(items: List<StagedDesktopMedia>, sourceHint: String = "") {
        if (items.isEmpty()) return
        if (bodyFormat == Markdown.FORMAT) {
            val imageRefs = items.filter { it.mime.startsWith("image/") }
                .joinToString("\n") { "![](${Markdown.attachment(it.path)})" }
            if (imageRefs.isNotEmpty()) {
                val res = MarkdownEditorLogic.insertAtCursor(
                    bodyValue.text,
                    bodyValue.selection.min,
                    bodyValue.selection.max,
                    imageRefs,
                )
                updateBodyValue(TextFieldValue(res.text, TextRange(res.selectionStart, res.selectionEnd)), forceHistory = true)
            }
        }
        stagedAddedMedia = stagedAddedMedia + items
        if (sourceHint.isNotBlank()) statusHint = sourceHint
        if (viewMode == NoteViewMode.READ) viewMode = NoteViewMode.EDIT
    }

    fun removeAttachmentInEditor(att: Attachments) {
        if (bodyFormat == Markdown.FORMAT && att.mime.startsWith("image/")) {
            val cleaned = Markdown.removeAttachmentReferences(bodyValue.text, att.path)
            if (cleaned != bodyValue.text) {
                val nextCursor = bodyValue.selection.start.coerceAtMost(cleaned.length)
                updateBodyValue(TextFieldValue(cleaned, TextRange(nextCursor)), forceHistory = true)
            }
        }
        if (att._id > 0L) {
            stagedDeletedIds = stagedDeletedIds + att._id
        } else {
            runCatching { DesktopApp.mediaDir.resolve(att.path).delete() }
            WindowsMedia.evictMediaCache(att.path)
            stagedAddedMedia = stagedAddedMedia.filterNot { it.path == att.path }
        }
    }

    fun pickFiles(dialogTitle: String, extensions: List<String>?) {
        scope.launch(Dispatchers.Swing) {
            val selectedFiles = WindowsMedia.pickOpenFiles(
                title = dialogTitle,
                extensions = extensions,
                multiSelect = true,
            )
            if (selectedFiles.isNotEmpty()) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        selectedFiles.filter { it.isFile }.map { f -> WindowsMedia.importMediaWithMeta(f) }
                    }
                }
                result.onSuccess { imported ->
                    appendImportedMedia(imported, "已导入 ${imported.size} 个附件（保存后生效）")
                }.onFailure { err ->
                    statusHint = "导入附件失败：${err.message ?: "无法读取文件"}"
                }
            }
        }
    }

    fun pasteMediaFromClipboard() {
        scope.launch(Dispatchers.Swing) {
            val imported = withContext(Dispatchers.IO) { WindowsMedia.importClipboardMediaWithMeta() }
            if (imported.isNotEmpty()) {
                appendImportedMedia(imported, "已粘贴 ${imported.size} 个附件到光标处")
            }
        }
    }

    fun pasteTextAtCursor(text: String) {
        if (text.isEmpty()) return
        val cur = bodyValue.text
        val start = bodyValue.selection.min.coerceIn(0, cur.length)
        val end = bodyValue.selection.max.coerceIn(start, cur.length)
        val next = cur.substring(0, start) + text + cur.substring(end)
        val cursor = start + text.length
        updateBodyValue(TextFieldValue(next, TextRange(cursor)), forceHistory = true)
        runCatching { bodyFocus.requestFocus() }
        statusHint = "已粘贴文本"
    }

    fun importDroppedFiles(files: List<File>) {
        val valid = files.filter { it.isFile }
        if (valid.isEmpty()) return
        scope.launch(Dispatchers.Swing) {
            val result = withContext(Dispatchers.IO) {
                runCatching { valid.map { f -> WindowsMedia.importMediaWithMeta(f) } }
            }
            result.onSuccess { imported ->
                appendImportedMedia(imported, "已拖入 ${imported.size} 个附件")
            }.onFailure { err ->
                statusHint = "拖入附件失败：${err.message ?: "无法读取文件"}"
            }
        }
    }

    fun finishRecordingToStaged() {
        val take = audioRecorder.stop(save = true)
        if (take != null) {
            appendImportedMedia(
                listOf(StagedDesktopMedia(take.relPath, "audio/wav", take.size, take.durationMs, take.sha256)),
                "已录制语音 ${WindowsAudio.formatAudioTime(take.durationMs)}（保存后生效）",
            )
        } else if (audioRecorder.errorHint.isNotBlank()) {
            statusHint = audioRecorder.errorHint
        }
    }

    fun commitSave(closeAfter: Boolean, automatic: Boolean = false) {
        if (audioRecorder.recording) {
            finishRecordingToStaged()
        }
        val canSaveNow = title.isNotBlank() || body.isNotBlank() ||
            persistedAttachments.any { it._id !in stagedDeletedIds } ||
            stagedAddedMedia.isNotEmpty()
        if (!canSaveNow) {
            if (closeAfter && !embedded) onClose()
            return
        }
        val now = System.currentTimeMillis()
        val deletedPaths = persistedAttachments.filter { it._id in stagedDeletedIds }.map { it.path }
        val toInsert = stagedAddedMedia
        val toDeleteIds = stagedDeletedIds
        val targetId = currentNoteId
        val cleanTitle = title.trim()

        val savedId = if (targetId == null) {
            val noteUuid = UUID.randomUUID().toString()
            var createdId = -1L
            db.yiqi.transaction {
                db.yiqi.notesQueries.insertNote(selectedListId, cleanTitle, body, null, now, now, noteUuid, now)
                createdId = db.yiqi.notesQueries.selectNoteIdByUuid(noteUuid).executeAsOne()
                db.yiqi.notesQueries.setNoteFormat(bodyFormat, now, createdId)
                toInsert.forEachIndexed { idx, m ->
                    val file = DesktopApp.mediaDir.resolve(m.path)
                    val size = if (m.size > 0L) m.size else file.takeIf { it.isFile }?.length() ?: 0L
                    val hash = m.sha256.ifBlank { runCatching { NoteUtils.sha256(file) }.getOrDefault("") }
                    db.yiqi.attachmentsQueries.insertNoteAttachment(
                        createdId, m.path, m.mime, size, m.duration, idx.toLong(), hash, UUID.randomUUID().toString(), now,
                    )
                }
            }
            createdId
        } else {
            db.yiqi.transaction {
                db.yiqi.notesQueries.updateNote(cleanTitle, body, now, now, targetId)
                db.yiqi.notesQueries.setNoteFormat(bodyFormat, now, targetId)
                if (savedListId != selectedListId) {
                    db.yiqi.notesQueries.setNoteList(selectedListId, now, targetId)
                }
                toDeleteIds.forEach { delId ->
                    db.yiqi.attachmentsQueries.softDeleteAttachment(now, now, delId)
                }
                val baseSort = (persistedAttachments.maxOfOrNull { it.sort } ?: -1L) + 1L
                toInsert.forEachIndexed { idx, m ->
                    val file = DesktopApp.mediaDir.resolve(m.path)
                    val size = if (m.size > 0L) m.size else file.takeIf { it.isFile }?.length() ?: 0L
                    val hash = m.sha256.ifBlank { runCatching { NoteUtils.sha256(file) }.getOrDefault("") }
                    db.yiqi.attachmentsQueries.insertNoteAttachment(
                        targetId, m.path, m.mime, size, m.duration, baseSort + idx, hash, UUID.randomUUID().toString(), now,
                    )
                }
            }
            targetId
        }

        if (deletedPaths.isNotEmpty()) {
            WindowsMedia.deleteUnusedMediaFiles(db, deletedPaths)
        }

        currentNoteId = savedId
        if (!automatic) title = cleanTitle
        savedTitle = cleanTitle
        savedBody = body
        savedFormat = bodyFormat
        savedListId = selectedListId
        stagedAddedMedia = emptyList()
        stagedDeletedIds = emptySet()
        persistedAttachments = db.yiqi.attachmentsQueries.selectForNote(savedId).executeAsList()
        DesktopApp.bump()
        onSavedNoteId(savedId)

        if (closeAfter && !embedded) {
            onClose()
        } else {
            val stamp = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            statusHint = if (automatic) "已自动保存 $stamp" else "已保存 $stamp"
        }
    }

    fun handleChecklistToggle(lineIndex: Int) {
        val nextBody = Markdown.toggleChecklistLine(bodyValue.text, lineIndex)
        if (nextBody == bodyValue.text) return
        val nextSelStart = bodyValue.selection.start.coerceAtMost(nextBody.length)
        val nextSelEnd = bodyValue.selection.end.coerceAtMost(nextBody.length)
        updateBodyValue(TextFieldValue(nextBody, TextRange(nextSelStart, nextSelEnd)), forceHistory = true)

        val id = currentNoteId
        if (id != null && viewMode == NoteViewMode.READ && !hasChanges) {
            val now = System.currentTimeMillis()
            db.yiqi.notesQueries.updateNote(savedTitle, nextBody, now, now, id)
            savedBody = nextBody
            DesktopApp.bump()
            statusHint = "清单状态已保存"
        }
    }

    fun cycleViewMode() {
        viewMode = when (viewMode) {
            NoteViewMode.EDIT -> NoteViewMode.SPLIT
            NoteViewMode.SPLIT -> NoteViewMode.READ
            NoteViewMode.READ -> NoteViewMode.EDIT
        }
    }

    val requestClose = {
        if (hasChanges) confirmExit = true
        else {
            discardStagedAddedFiles()
            onClose()
        }
    }

    // 同步状态与动作句柄给外部控制器（供宽屏切记事/弹窗遮罩点击调用）
    controller.hasChanges = hasChanges
    controller.canSave = canSave
    controller.commitSave = { closeAfter -> commitSave(closeAfter) }
    controller.discardStaged = {
        discardStagedAddedFiles()
        stagedDeletedIds = emptySet()
        title = savedTitle
        bodyValue = TextFieldValue(savedBody)
        bodyFormat = savedFormat
        selectedListId = savedListId
    }
    controller.requestClose = requestClose
    controller.openFindReplace = { withReplace -> openFindBar(withReplace) }
    controller.closeFindBar = {
        if (findBarOpen) {
            findBarOpen = false
            findNotice = ""
            true
        } else false
    }

    // 1.8s 防抖自动保存（录音中、空白新建或无改动时跳过；Ctrl+S 仍立即保存）
    LaunchedEffect(title, body, selectedListId, bodyFormat, stagedAddedMedia, stagedDeletedIds, audioRecorder.recording) {
        if (audioRecorder.recording || !hasChanges) return@LaunchedEffect
        val hasContent = title.isNotBlank() || body.isNotBlank() ||
            persistedAttachments.any { it._id !in stagedDeletedIds } ||
            stagedAddedMedia.isNotEmpty()
        if (!hasContent) return@LaunchedEffect
        delay(1800)
        if (!audioRecorder.recording && hasChanges) {
            commitSave(closeAfter = false, automatic = true)
        }
    }

    val activePersisted = remember(persistedAttachments, stagedDeletedIds) {
        persistedAttachments.filterNot { it._id in stagedDeletedIds }
    }
    val stagedAsAttachments = remember(stagedAddedMedia) {
        stagedAddedMedia.mapIndexed { idx, m ->
            Attachments(
                _id = -(idx + 1L),
                note = -1L,
                idea = null,
                path = m.path,
                mime = m.mime,
                size = if (m.size > 0L) m.size else DesktopApp.mediaDir.resolve(m.path).takeIf { it.isFile }?.length() ?: 0L,
                duration = m.duration,
                sort = idx.toLong(),
                sha256 = m.sha256,
                deleted = 0L,
                uuid = null,
                updated_at = 0L,
            )
        }
    }
    val allDisplayed = activePersisted + stagedAsAttachments
    val allImages = remember(allDisplayed) { allDisplayed.filter { it.mime.startsWith("image/") } }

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
                        importDroppedFiles(files)
                        return true
                    }
                }
                return false
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(if (embedded) 18.dp else 20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (isDragHovering) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else Pal.softCardBorder(MaterialTheme.colorScheme),
        tonalElevation = if (embedded) 0.dp else 6.dp,
        modifier = modifier
            .dragAndDropTarget(
                shouldStartDragAndDrop = { true },
                target = dropTarget,
            )
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (ev.key == Key.Escape && findBarOpen) {
                    findBarOpen = false
                    findNotice = ""
                    return@onPreviewKeyEvent true
                }
                if (!embedded && ev.key == Key.Escape) {
                    requestClose()
                    return@onPreviewKeyEvent true
                }
                if (ev.isCtrlPressed && !ev.isAltPressed) {
                    when {
                        !ev.isShiftPressed && ev.key == Key.F -> {
                            openFindBar(withReplace = false)
                            return@onPreviewKeyEvent true
                        }
                        !ev.isShiftPressed && ev.key == Key.H -> {
                            openFindBar(withReplace = true)
                            return@onPreviewKeyEvent true
                        }
                        ev.key == Key.S -> {
                            commitSave(closeAfter = false)
                            return@onPreviewKeyEvent true
                        }
                        ev.key == Key.Enter -> {
                            commitSave(closeAfter = !embedded)
                            return@onPreviewKeyEvent true
                        }
                        ev.isShiftPressed && ev.key == Key.P -> {
                            cycleViewMode()
                            return@onPreviewKeyEvent true
                        }
                        viewMode != NoteViewMode.READ && ev.isShiftPressed && ev.key == Key.C && bodyFocused && bodyFormat == Markdown.FORMAT -> {
                            applyEditResult(MarkdownEditorLogic.insertCodeBlock(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max))
                            return@onPreviewKeyEvent true
                        }
                        viewMode != NoteViewMode.READ && ev.key == Key.B && bodyFocused && bodyFormat == Markdown.FORMAT -> {
                            applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "**"))
                            return@onPreviewKeyEvent true
                        }
                        viewMode != NoteViewMode.READ && ev.key == Key.I && bodyFocused && bodyFormat == Markdown.FORMAT -> {
                            applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "*"))
                            return@onPreviewKeyEvent true
                        }
                        viewMode != NoteViewMode.READ && ev.key == Key.K && bodyFocused && bodyFormat == Markdown.FORMAT -> {
                            applyEditResult(MarkdownEditorLogic.insertLink(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max))
                            return@onPreviewKeyEvent true
                        }
                        viewMode != NoteViewMode.READ && ev.key == Key.One && bodyFocused && bodyFormat == Markdown.FORMAT -> {
                            applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.HEADING_1))
                            return@onPreviewKeyEvent true
                        }
                        viewMode != NoteViewMode.READ && ev.key == Key.Two && bodyFocused && bodyFormat == Markdown.FORMAT -> {
                            applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.HEADING_2))
                            return@onPreviewKeyEvent true
                        }
                        viewMode != NoteViewMode.READ && ev.key == Key.Three && bodyFocused && bodyFormat == Markdown.FORMAT -> {
                            applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.HEADING_3))
                            return@onPreviewKeyEvent true
                        }
                        viewMode != NoteViewMode.READ && ev.key == Key.V &&
                            (WindowsMedia.hasClipboardMedia() || (ev.isShiftPressed && bodyFocused && WindowsMedia.hasClipboardText())) -> {
                            if (ev.isShiftPressed) {
                                if (!bodyFocused) return@onPreviewKeyEvent false
                                val text = WindowsMedia.readClipboardText()
                                if (!text.isNullOrEmpty()) {
                                    pasteTextAtCursor(text)
                                    return@onPreviewKeyEvent true
                                }
                            }
                            if (WindowsMedia.preferClipboardText()) {
                                // 焦点在标题栏等非正文输入框时交还系统原生粘贴
                                if (!bodyFocused) return@onPreviewKeyEvent false
                                WindowsMedia.readClipboardText()?.let { pasteTextAtCursor(it) }
                            } else {
                                pasteMediaFromClipboard()
                            }
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(if (embedded) 16.dp else 18.dp)) {
                var headerMoreOpen by remember { mutableStateOf(false) }
                var toolbarExpanded by remember { mutableStateOf(true) }
                var moreMdMenuOpen by remember { mutableStateOf(false) }

                // 单行精简顶栏：清单 + 格式简标 + 编辑/分栏/阅读 + 保存状态 + 专注模式 + 更多菜单
                Row(
                    modifier = Modifier.fillMaxWidth().height(38.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 先为保存状态、视图和操作按钮留出宽度，清单名称使用剩余空间。
                    Box(Modifier.weight(1f)) {
                        val listName = noteLists.firstOrNull { it._id == selectedListId }?.name ?: "无清单"
                        DesktopTooltip(listName) {
                            DesktopSubtleButton(
                                label = listName,
                                dark = darkSurface,
                                onClick = { showListMenu = true },
                            )
                        }
                        DropdownMenu(expanded = showListMenu, onDismissRequest = { showListMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("无清单（仅全部记事）") },
                                onClick = {
                                    selectedListId = DesktopApp.unfiledListId()
                                    showListMenu = false
                                },
                            )
                            if (noteLists.isNotEmpty()) {
                                HorizontalDivider()
                            }
                            noteLists.forEach { l ->
                                DropdownMenuItem(
                                    text = { Text(l.name) },
                                    onClick = {
                                        selectedListId = l._id
                                        showListMenu = false
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("+ 新建记事清单…", color = MaterialTheme.colorScheme.primary) },
                                onClick = {
                                    showListMenu = false
                                    showInlineNewList = true
                                },
                            )
                        }
                    }
                    if (livePin != 0L) {
                        DesktopTooltip("已置顶") {
                            Icon(IcPushPin, "已置顶", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    DesktopTooltip(if (bodyFormat == Markdown.FORMAT) "Markdown 格式" else "纯文本格式") {
                        Text(
                            if (bodyFormat == Markdown.FORMAT) "MD" else "TXT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Pal.subtleSurfaceBg(darkSurface))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                    if (hasChanges) {
                        Text(
                            "未保存",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    DesktopTooltip("双击阅读正文可进入编辑 · Ctrl+Shift+P 循环切换") {
                        SingleChoiceSegmentedButtonRow(Modifier.width(156.dp).height(32.dp)) {
                            listOf(
                                NoteViewMode.EDIT to "编辑",
                                NoteViewMode.SPLIT to "分栏",
                                NoteViewMode.READ to "阅读",
                            ).forEachIndexed { idx, (mode, label) ->
                                SegmentedButton(
                                    selected = viewMode == mode,
                                    onClick = { viewMode = mode },
                                    icon = {},
                                    shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                ) { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                    if (embedded) {
                        DesktopSubtleButton(
                            label = if (focusMode) "退出专注" else "专注",
                            active = focusMode,
                            dark = darkSurface,
                            onClick = onToggleFocusMode,
                        )
                    }
                    Box {
                        DesktopToolbarIconButton(
                            tooltip = "更多操作",
                            icon = Icons.Filled.MoreVert,
                            dark = darkSurface,
                            onClick = { headerMoreOpen = true },
                        )
                        DesktopContextMenu(
                            expanded = headerMoreOpen,
                            offset = DpOffset((-150).dp, 4.dp),
                            onDismissRequest = { headerMoreOpen = false },
                        ) {
                            DesktopMenuItem(
                                label = if (bodyFormat == Markdown.FORMAT) "切换为纯文本" else "转换为 Markdown",
                                icon = Icons.Filled.Edit,
                            ) {
                                headerMoreOpen = false
                                bodyFormat = if (bodyFormat == Markdown.FORMAT) Markdown.PLAIN_FORMAT else Markdown.FORMAT
                                statusHint = if (bodyFormat == Markdown.FORMAT) "已切换为 Markdown 格式" else "已切换为纯文本格式"
                            }
                            if (currentNoteId != null) {
                                DesktopMenuItem(
                                    label = if (livePin != 0L) "取消置顶" else "置顶记事",
                                    icon = IcPushPin,
                                ) {
                                    headerMoreOpen = false
                                    val nextPin = if (livePin == 0L) 1L else 0L
                                    db.yiqi.notesQueries.setNotePin(nextPin, System.currentTimeMillis(), currentNoteId!!)
                                    DesktopApp.bump()
                                    statusHint = if (nextPin != 0L) "已置顶" else "已取消置顶"
                                }
                            }
                            DesktopMenuItem(
                                label = "导出为 .md",
                                icon = Icons.Filled.Share,
                            ) {
                                headerMoreOpen = false
                                scope.launch(Dispatchers.Swing) {
                                    val target = WindowsMedia.pickSaveFile(
                                        title = "导出记事为 Markdown (.md)",
                                        defaultFileName = sanitizeExportFileName(title),
                                        extension = "md",
                                    )
                                    if (target != null) {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                target.writeText(buildMarkdownExportContent(title, body), Charsets.UTF_8)
                                            }
                                            statusHint = "已导出：${target.name}"
                                        }.onFailure {
                                            statusHint = "导出失败：${it.message}"
                                        }
                                    }
                                }
                            }
                            if (currentNoteId != null) {
                                DesktopMenuItem(
                                    label = "关联到项目…",
                                    icon = Icons.Filled.Add,
                                ) {
                                    headerMoreOpen = false
                                    showLinkProjectMenu = true
                                }
                            }
                            if (viewMode != NoteViewMode.READ && bodyFormat == Markdown.FORMAT) {
                                DesktopMenuItem(
                                    label = if (toolbarExpanded) "隐藏格式工具栏" else "显示格式工具栏",
                                ) {
                                    headerMoreOpen = false
                                    toolbarExpanded = !toolbarExpanded
                                }
                            }
                            DesktopMenuItem(
                                label = if (viewMode == NoteViewMode.READ) "查找 (Ctrl+F)" else "查找与替换 (Ctrl+F / H)",
                                icon = Icons.Filled.Search,
                            ) {
                                headerMoreOpen = false
                                openFindBar(withReplace = viewMode != NoteViewMode.READ)
                            }
                            if (currentNoteId != null) {
                                DesktopMenuDivider()
                                DesktopMenuItem(
                                    label = "删除记事",
                                    icon = Icons.Filled.Delete,
                                    color = Pal.dangerColor(darkSurface),
                                ) {
                                    headerMoreOpen = false
                                    confirmDelete = true
                                }
                            }
                        }
                    }
                    if (!embedded) {
                        DesktopToolbarIconButton(
                            tooltip = "关闭",
                            shortcut = "Esc",
                            icon = Icons.Filled.Close,
                            dark = darkSurface,
                            onClick = requestClose,
                        )
                    }
                }

                // 关联项目轻量胶囊行（仅在有关联项目或打开关联菜单时显示，避免空白常驻占高）
                if (currentNoteId != null && (linkedProjects.isNotEmpty() || showLinkProjectMenu)) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    ) {
                        linkedProjects.forEach { p ->
                            val tint = Pal.paint(Color(p.color.toInt()), darkSurface)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                    .background(tint.copy(alpha = 0.14f))
                                    .padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                            ) {
                                Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(tint))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    p.title,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Pal.projectTextTint(Color(p.color.toInt()), darkSurface),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 140.dp).clickable {
                                        if (hasChanges && canSave) commitSave(closeAfter = false)
                                        onOpenProject(p._id)
                                    },
                                )
                                Box(
                                    Modifier.size(18.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable {
                                        val noteId = currentNoteId ?: return@clickable
                                        ProjectActions.unlinkNoteFromProject(db, p._id, noteId, System.currentTimeMillis())
                                        statusHint = "已解除与项目「${p.title}」的关联；原记事与附件完好保留"
                                        DesktopApp.bump()
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("×", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        Box {
                            if (linkedProjects.isNotEmpty()) {
                                TextButton(
                                    onClick = { showLinkProjectMenu = true },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) { Text("+ 关联", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            }
                            DropdownMenu(expanded = showLinkProjectMenu, onDismissRequest = { showLinkProjectMenu = false }) {
                                val linkedIds = linkedProjects.mapTo(HashSet()) { it._id }
                                val candidates = allAliveProjects.filter { it._id !in linkedIds }
                                if (candidates.isEmpty()) {
                                    DropdownMenuItem(text = { Text("没有可关联的项目") }, onClick = { showLinkProjectMenu = false })
                                } else {
                                    candidates.forEach { p ->
                                        DropdownMenuItem(
                                            text = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Pal.paint(Color(p.color.toInt()), darkSurface)))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            },
                                            onClick = {
                                                showLinkProjectMenu = false
                                                val noteId = currentNoteId ?: return@DropdownMenuItem
                                                ProjectActions.linkNoteToProject(db, p._id, noteId, System.currentTimeMillis())
                                                statusHint = "已关联到项目「${p.title}」"
                                                DesktopApp.bump()
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                val referencedImages = remember(body, bodyFormat, viewMode) {
                    if (viewMode != NoteViewMode.EDIT && bodyFormat == Markdown.FORMAT) {
                        Markdown.blocks(body).filter { it.kind == "image" }
                            .mapNotNull { Markdown.attachmentPath(it.text) }.toSet()
                    } else emptySet()
                }
                val galleryAttachments = remember(allDisplayed, referencedImages, viewMode) {
                    if (viewMode == NoteViewMode.READ) {
                        allDisplayed.filterNot { it.mime.startsWith("image/") && it.path in referencedImages }
                    } else {
                        allDisplayed
                    }
                }

                // 标题输入/展示
                if (viewMode == NoteViewMode.READ) {
                    if (title.isNotBlank()) {
                        Text(
                            title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        textStyle = LocalTextStyle.current.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().focusRequester(titleFocus).trackTextFocus(),
                        placeholder = { Text("标题", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
                        singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                }

                // 单行可折叠 Markdown 工具栏（高频按钮外露，低频格式收入更多菜单）
                if (viewMode != NoteViewMode.READ && bodyFormat == Markdown.FORMAT && toolbarExpanded) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(DesignTokens.button))
                            .background(Pal.subtleSurfaceBg(darkSurface))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        ) {
                            ToolbarChip("H2") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.HEADING_2)) }
                            ToolbarChip("粗体") { applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "**")) }
                            ToolbarChip("斜体") { applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "*")) }
                            ToolbarChip("列表") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.BULLET)) }
                            ToolbarChip("清单") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.TASK)) }
                            ToolbarChip("引用") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.QUOTE)) }
                            ToolbarChip("链接") { applyEditResult(MarkdownEditorLogic.insertLink(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max)) }
                        }
                        if (bodyFormat == Markdown.FORMAT && headings.isNotEmpty()) {
                            ToolbarChip(if (showOutline) "大纲 ▾" else "大纲 (${headings.size})") { showOutline = !showOutline }
                        }
                        Box {
                            ToolbarChip("更多 ▾") { moreMdMenuOpen = true }
                            DropdownMenu(expanded = moreMdMenuOpen, onDismissRequest = { moreMdMenuOpen = false }) {
                                DropdownMenuItem(text = { Text("删除线") }, onClick = {
                                    moreMdMenuOpen = false
                                    applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "~~"))
                                })
                                DropdownMenuItem(text = { Text("行内代码") }, onClick = {
                                    moreMdMenuOpen = false
                                    applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "`"))
                                })
                                DropdownMenuItem(text = { Text("有序列表") }, onClick = {
                                    moreMdMenuOpen = false
                                    applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.ORDERED))
                                })
                                DropdownMenuItem(text = { Text("代码块") }, onClick = {
                                    moreMdMenuOpen = false
                                    applyEditResult(MarkdownEditorLogic.insertCodeBlock(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max))
                                })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("收起工具栏") }, onClick = {
                                    moreMdMenuOpen = false
                                    toolbarExpanded = false
                                })
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                if (showOutline && headings.isNotEmpty() && viewMode != NoteViewMode.READ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 6.dp),
                    ) {
                        val totalLines = body.lines().size.coerceAtLeast(1)
                        headings.forEach { (lineIdx, level, text) ->
                            val prefix = "#".repeat(level)
                            QuickDatePill(
                                label = "$prefix $text",
                                selected = false,
                                dark = darkSurface,
                                onClick = {
                                    val frac = (lineIdx.toFloat() / totalLines.toFloat()).coerceIn(0f, 1f)
                                    scope.launch {
                                        editScrollState.animateScrollTo((frac * editScrollState.maxValue).toInt())
                                    }
                                },
                            )
                        }
                    }
                }

                if (findBarOpen) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Pal.subtleSurfaceBg(darkSurface),
                        border = Pal.subtleCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    Icons.Filled.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp),
                                )
                                Box(
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (findQuery.isEmpty()) {
                                        Text("查找正文…", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                                    }
                                    BasicTextField(
                                        value = findQuery,
                                        onValueChange = {
                                            findQuery = it
                                            findNotice = ""
                                        },
                                        singleLine = true,
                                        textStyle = LocalTextStyle.current.copy(
                                            fontSize = 12.5.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.fillMaxWidth()
                                            .focusRequester(findInputFocus)
                                            .onPreviewKeyEvent { ev ->
                                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                                if (ev.imeComposing(null)) return@onPreviewKeyEvent false
                                                when {
                                                    ev.key == Key.Enter && ev.isShiftPressed -> {
                                                        jumpToFindMatch(stepMatchIndex(activeMatchIndex, findMatches.size, -1))
                                                        true
                                                    }
                                                    ev.key == Key.Enter -> {
                                                        jumpToFindMatch(stepMatchIndex(activeMatchIndex, findMatches.size, 1))
                                                        true
                                                    }
                                                    ev.key == Key.Escape -> {
                                                        findBarOpen = false
                                                        findNotice = ""
                                                        true
                                                    }
                                                    else -> false
                                                }
                                            }.trackTextFocus(),
                                    )
                                }
                                Text(
                                    when {
                                        findQuery.isEmpty() -> ""
                                        findMatches.isEmpty() -> "无匹配"
                                        else -> "${(activeMatchIndex.coerceAtLeast(0)) + 1}/${findMatches.size}"
                                    },
                                    fontSize = 11.5.sp,
                                    color = if (findQuery.isNotEmpty() && findMatches.isEmpty()) Pal.dangerColor(darkSurface) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                DesktopTooltip("区分大小写") {
                                    Box(
                                        Modifier.clip(RoundedCornerShape(6.dp))
                                            .background(if (findMatchCase) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                            .clickable { findMatchCase = !findMatchCase }
                                            .padding(horizontal = 6.dp, vertical = 3.dp),
                                    ) {
                                        Text(
                                            "Aa",
                                            fontSize = 12.sp,
                                            fontWeight = if (findMatchCase) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (findMatchCase) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                ToolbarChip("↑") {
                                    jumpToFindMatch(stepMatchIndex(activeMatchIndex, findMatches.size, -1))
                                }
                                ToolbarChip("↓") {
                                    jumpToFindMatch(stepMatchIndex(activeMatchIndex, findMatches.size, 1))
                                }
                                ToolbarChip(
                                    when {
                                        viewMode == NoteViewMode.READ -> "编辑替换"
                                        replaceRowOpen -> "收起替换"
                                        else -> "替换"
                                    },
                                ) {
                                    if (viewMode == NoteViewMode.READ) {
                                        viewMode = NoteViewMode.EDIT
                                        replaceRowOpen = true
                                    } else {
                                        replaceRowOpen = !replaceRowOpen
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        findBarOpen = false
                                        findNotice = ""
                                    },
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = "关闭查找", modifier = Modifier.size(15.dp))
                                }
                            }
                            if (viewMode != NoteViewMode.READ && replaceRowOpen) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Spacer(Modifier.width(21.dp))
                                    Box(
                                        Modifier.weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        if (replaceQuery.isEmpty()) {
                                            Text("替换为…", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        BasicTextField(
                                            value = replaceQuery,
                                            onValueChange = {
                                                replaceQuery = it
                                                findNotice = ""
                                            },
                                            singleLine = true,
                                            textStyle = LocalTextStyle.current.copy(
                                                fontSize = 12.5.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { ev ->
                                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                                if (ev.imeComposing(null)) return@onPreviewKeyEvent false
                                                when (ev.key) {
                                                    Key.Enter -> {
                                                        replaceCurrentMatch()
                                                        true
                                                    }
                                                    Key.Escape -> {
                                                        findBarOpen = false
                                                        findNotice = ""
                                                        true
                                                    }
                                                    else -> false
                                                }
                                            }.trackTextFocus(),
                                        )
                                    }
                                    if (findNotice.isNotEmpty()) {
                                        Text(findNotice, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, softWrap = false)
                                    }
                                    TextButton(
                                        onClick = { replaceCurrentMatch() },
                                        enabled = findMatches.isNotEmpty(),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(26.dp),
                                    ) { Text("替换", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                    TextButton(
                                        onClick = { replaceAllNoteMatches() },
                                        enabled = findMatches.isNotEmpty(),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(26.dp),
                                    ) { Text("全部替换", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                }
                            }
                        }
                    }
                }

                // 主内容区（编辑 / 左右分栏实时预览 / 阅读；专注模式单栏居中限制舒适阅读宽度）
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Row(
                    modifier = (if (focusMode && viewMode != NoteViewMode.SPLIT) Modifier.widthIn(max = 860.dp) else Modifier).fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (viewMode == NoteViewMode.EDIT || viewMode == NoteViewMode.SPLIT) {
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(editScrollState).padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedTextField(
                                    value = bodyValue,
                                    onValueChange = { updateBodyValue(it) },
                                    textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, lineHeight = 22.sp),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(bodyFocus)
                                        .onFocusChanged {
                                            bodyFocused = it.isFocused
                                            onBodyFocusChange(it.isFocused)
                                        }
                                        .onPreviewKeyEvent { ev ->
                                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            when {
                                                ev.isCtrlPressed && ev.isShiftPressed && !ev.isAltPressed && ev.key == Key.Z -> redoBody()
                                                ev.isCtrlPressed && !ev.isShiftPressed && !ev.isAltPressed && ev.key == Key.Y -> redoBody()
                                                ev.isCtrlPressed && !ev.isShiftPressed && !ev.isAltPressed && ev.key == Key.Z -> undoBody()
                                                ev.key == Key.Tab && !ev.isCtrlPressed && !ev.isAltPressed && !ev.imeComposing(bodyValue.composition) -> {
                                                    applyEditResult(
                                                        MarkdownEditorLogic.handleTab(
                                                            bodyValue.text,
                                                            bodyValue.selection.min,
                                                            bodyValue.selection.max,
                                                            shift = ev.isShiftPressed,
                                                        )
                                                    )
                                                    true
                                                }
                                                ev.key == Key.Enter && !ev.isCtrlPressed && !ev.isShiftPressed && !ev.isAltPressed && bodyFormat == Markdown.FORMAT && !ev.imeComposing(bodyValue.composition) -> {
                                                    val res = MarkdownEditorLogic.handleEnter(
                                                        bodyValue.text,
                                                        bodyValue.selection.min,
                                                        bodyValue.selection.max,
                                                    )
                                                    if (res != null) {
                                                        applyEditResult(res)
                                                        true
                                                    } else false
                                                }
                                                else -> false
                                            }
                                        }.trackTextFocus(),
                                    placeholder = {
                                        Text(
                                            if (bodyFormat == Markdown.FORMAT)
                                                "正文…支持 Markdown、Enter 续行、Tab 缩进、Ctrl+V 贴图、拖拽文件导入"
                                            else "正文…支持 Ctrl+V 粘贴附件或拖拽文件导入",
                                        )
                                    },
                                    minLines = 12,
                                )

                                if (galleryAttachments.isNotEmpty()) {
                                    Text(
                                        "附件（${mediaSummaryLabel(galleryAttachments)} · 点图放大，点 × 删除并清理正文引用）",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                    NoteMediaBlock(
                                        attachments = galleryAttachments,
                                        compact = false,
                                        onRemove = { att -> pendingAttachmentDelete = att },
                                        onDeleteInViewer = { att -> pendingAttachmentDelete = att },
                                        onImageClick = { att ->
                                            val idx = allImages.indexOfFirst { it.path == att.path }
                                            if (idx >= 0) lightboxIndex = idx
                                        },
                                    )
                                }
                            }
                            DesktopVerticalScrollbar(editScrollState)
                        }
                    }

                    if (viewMode == NoteViewMode.SPLIT) {
                        Box(
                            Modifier.width(1.dp).fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        )
                    }

                    if (viewMode == NoteViewMode.READ || viewMode == NoteViewMode.SPLIT) {
                        val isReadOnly = viewMode == NoteViewMode.READ
                        Box(
                            Modifier.weight(1f).fillMaxHeight()
                                .then(
                                    if (viewMode == NoteViewMode.SPLIT) {
                                        Modifier.clip(RoundedCornerShape(14.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.45f))
                                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                    } else Modifier
                                ),
                        ) {
                            Column(
                                Modifier.fillMaxSize()
                                    .then(
                                        if (isReadOnly) {
                                            Modifier.pointerInput(isReadOnly) {
                                                detectTapGestures(onDoubleTap = { viewMode = NoteViewMode.EDIT })
                                            }
                                        } else Modifier,
                                    )
                                    .verticalScroll(previewScrollState).padding(
                                    start = if (viewMode == NoteViewMode.SPLIT) 14.dp else 2.dp,
                                    end = 14.dp,
                                    top = if (viewMode == NoteViewMode.SPLIT) 12.dp else 4.dp,
                                    bottom = 12.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (viewMode == NoteViewMode.SPLIT) {
                                    Text(
                                        "实时预览",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                    if (title.isNotBlank()) {
                                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                if (body.isBlank()) {
                                    Text("（暂无正文内容）", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                                } else if (bodyFormat == Markdown.FORMAT) {
                                    MarkdownBody(
                                        source = body,
                                        onToggleChecklist = { lineIdx -> handleChecklistToggle(lineIdx) },
                                    ) { path ->
                                        val att = allDisplayed.firstOrNull { it.path == path }
                                        if (att != null) {
                                            NoteMediaBlock(
                                                attachments = listOf(att),
                                                compact = false,
                                                onImageClick = { clicked ->
                                                    val idx = allImages.indexOfFirst { it.path == clicked.path }
                                                    if (idx >= 0) lightboxIndex = idx
                                                },
                                            )
                                        } else {
                                            Text("附件不可用 · $path", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                } else {
                                    SelectionContainer {
                                        Text(body, style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp))
                                    }
                                }

                                if ((isReadOnly || viewMode == NoteViewMode.SPLIT) && galleryAttachments.isNotEmpty()) {
                                    Text(
                                        "附件（${mediaSummaryLabel(galleryAttachments)}）",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                    NoteMediaBlock(
                                        attachments = galleryAttachments,
                                        compact = false,
                                        onImageClick = { clicked ->
                                            val idx = allImages.indexOfFirst { it.path == clicked.path }
                                            if (idx >= 0) lightboxIndex = idx
                                        },
                                    )
                                }
                            }
                            DesktopVerticalScrollbar(previewScrollState)
                        }
                    }
                }
                }

                // 附件导入操作条（聚焦 图片 / 视频 / 录音 三大媒体）
                if (viewMode != NoteViewMode.READ) {
                    if (audioRecorder.recording) {
                        Spacer(Modifier.height(8.dp))
                        NoteRecordingBanner(
                            recorder = audioRecorder,
                            onStopAndAttach = { finishRecordingToStaged() },
                            onCancel = { audioRecorder.cancel() },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = {
                                pickFiles("选择图片（可多选）", listOf("png", "jpg", "jpeg", "webp", "gif", "bmp"))
                            },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(IcImage, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("图片", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                pickFiles("选择视频（可多选）", listOf("mp4", "mkv", "mov", "avi", "wmv", "webm"))
                            },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("视频", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                if (audioRecorder.recording) {
                                    finishRecordingToStaged()
                                } else {
                                    DesktopAudioPlayer.stop()
                                    if (!audioRecorder.start() && audioRecorder.errorHint.isNotBlank()) {
                                        statusHint = audioRecorder.errorHint
                                    }
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(
                                IcMic,
                                null,
                                Modifier.size(15.dp),
                                tint = if (audioRecorder.recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (audioRecorder.recording) "停止录音" else "录音",
                                fontSize = 12.5.sp,
                                color = if (audioRecorder.recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Text(
                            statusHint.takeUnless { hasChanges && it.startsWith("已") && it.contains("保存") }.orEmpty().ifBlank {
                                if (charCount > 0) "$charCount 字 · 约 $readingMinutes 分钟阅读 · 1.8s 自动保存"
                                else "支持拖拽文件到此窗口、Ctrl+V 贴图、Ctrl+S 保存"
                            },
                            fontSize = 12.sp,
                            color = if (audioRecorder.errorHint.isNotBlank() && statusHint == audioRecorder.errorHint) {
                                MaterialTheme.colorScheme.error
                            } else if (statusHint.isNotBlank()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                } else if (statusHint.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(statusHint, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                }

                if (!embedded || viewMode != NoteViewMode.READ || hasChanges) {
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (embedded) {
                            if (hasChanges || currentNoteId == null) {
                                TextButton(
                                    onClick = requestClose,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(if (currentNoteId == null) "取消新建" else "还原修改", maxLines = 1, softWrap = false)
                                }
                            }
                            if (viewMode != NoteViewMode.READ || hasChanges) {
                                Button(
                                    enabled = canSave,
                                    onClick = { commitSave(closeAfter = false) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text("保存 (Ctrl+S)", maxLines = 1, softWrap = false)
                                }
                            }
                        } else {
                            TextButton(
                                onClick = requestClose,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(if (currentNoteId == null) "取消新建" else "关闭", maxLines = 1, softWrap = false)
                            }
                            if (viewMode != NoteViewMode.READ || hasChanges) {
                                OutlinedButton(
                                    enabled = canSave,
                                    onClick = { commitSave(closeAfter = false) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Text("保存 (Ctrl+S)", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                                }
                                Button(
                                    enabled = canSave,
                                    onClick = { commitSave(closeAfter = true) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text("保存并关闭", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }

            // 拖拽文件悬停提示浮层
            if (isDragHovering) {
                Box(
                    Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.09f))
                        .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(if (embedded) 18.dp else 20.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        shadowElevation = 8.dp,
                    ) {
                        Text(
                            "松开鼠标即可导入图片或文件到光标处",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
    }

    // 记事内联多图连看灯箱
    val lbIdx = lightboxIndex
    if (lbIdx != null && allImages.isNotEmpty()) {
        MultiImageLightbox(
            images = allImages,
            currentIndex = lbIdx.coerceIn(0, allImages.lastIndex),
            onIndexChange = { lightboxIndex = it },
            onDelete = if (viewMode == NoteViewMode.READ) null else { att ->
                pendingAttachmentDelete = att
            },
            onClose = { lightboxIndex = null },
        )
    }

    // 附件删除确认：避免自动保存后静默落库无法反悔
    pendingAttachmentDelete?.let { att ->
        AlertDialog(
            onDismissRequest = { pendingAttachmentDelete = null },
            title = { Text("删除附件") },
            text = { Text("移除附件「${att.path.substringAfterLast('/')}」？相关正文引用会一并清理，保存后无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingAttachmentDelete = null
                    removeAttachmentInEditor(att)
                    if (lightboxIndex != null) {
                        if (allImages.size <= 1) lightboxIndex = null
                        else lightboxIndex = lightboxIndex!!.coerceAtMost((allImages.size - 2).coerceAtLeast(0))
                    }
                }) { Text("移除", color = Pal.dangerColor(darkSurface)) }
            },
            dismissButton = { TextButton(onClick = { pendingAttachmentDelete = null }) { Text("取消") } },
        )
    }

    // 未保存退出/还原确认弹窗
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除记事？") },
            text = { Text(if (hasChanges) "未保存的修改将丢失，原记事将移入回收站。" else "记事将移入回收站，可从中恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val id = currentNoteId ?: return@TextButton
                    val now = System.currentTimeMillis()
                    db.yiqi.notesQueries.softDeleteNote(now, now, id)
                    discardStagedAddedFiles()
                    DesktopApp.bump()
                    onDeleted(id)
                    if (!embedded) onClose()
                }) { Text("删除", color = Pal.dangerColor(darkSurface)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("有未保存的修改") },
            text = { Text("是否保存当前记事的改动？放弃将撤销本次新增或删除的附件。") },
            confirmButton = {
                TextButton(enabled = canSave, onClick = { confirmExit = false; commitSave(closeAfter = !embedded) }) {
                    Text("保存", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { confirmExit = false }) { Text("继续编辑", maxLines = 1, softWrap = false) }
                    TextButton(onClick = {
                        confirmExit = false
                        controller.discardStaged?.invoke()
                        onClose()
                    }) { Text("放弃", color = Pal.dangerColor(darkSurface), maxLines = 1, softWrap = false) }
                }
            },
        )
    }

    if (showInlineNewList) {
        NewListDialog(
            onCreated = { newListId -> selectedListId = newListId },
            onDone = { showInlineNewList = false },
        )
    }
}

@Composable
private fun ToolbarChip(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        modifier = Modifier.height(30.dp),
    ) {
        Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false)
    }
}
