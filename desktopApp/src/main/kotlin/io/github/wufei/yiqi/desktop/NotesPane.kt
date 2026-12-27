package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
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
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.notes.Markdown
import io.github.wufei.yiqi.notes.MarkdownBody
import io.github.wufei.yiqi.notes.MarkdownEditorLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import java.util.UUID
import kotlin.math.hypot

internal enum class NoteViewMode { EDIT, SPLIT, READ }

/** 常驻编辑器面板控制器：用于切记事/新建/切清单前检查未保存变更并统一保存或放弃。 */
class NoteEditorController {
    @Volatile var hasChanges: Boolean = false
    @Volatile var canSave: Boolean = false
    var commitSave: ((closeAfter: Boolean) -> Unit)? = null
    var discardStaged: (() -> Unit)? = null
    var requestClose: (() -> Unit)? = null
    var openFindReplace: ((replace: Boolean) -> Unit)? = null
    var closeFindBar: (() -> Boolean)? = null
}

internal fun noteCardTime(updated: Long, now: Long): String {
    val date = local(updated).date
    return when (date.daysUntil(local(now).date)) {
        0 -> "今天 ${timeOf(updated)}"
        1 -> "昨天"
        else -> "${date.month.number}月${date.day}日"
    }
}

internal fun buildMarkdownExportContent(title: String, body: String): String = buildString {
    if (title.isNotBlank()) {
        append("# ").append(title.trim())
        if (body.isNotBlank()) append("\n\n")
    }
    append(body)
}

internal fun sanitizeExportFileName(title: String): String {
    val clean = title.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60)
    return (clean.ifBlank { "记事" }) + ".md"
}

/**
 * 记事页：
 * - 宽屏（工作区 >= 820dp，整窗 >= 1060dp）自动采用「左侧记事列表 + 右侧常驻 Markdown 编辑器/阅读器」三栏布局，切记事前带未保存防丢稿确认；
 * - 窄屏（< 820dp）保持单列卡片流 + 弹窗编辑模式。
 */
@Composable
fun NotesPane(
    dark: Boolean,
    listKey: String,
    version: Long,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchFocus: FocusRequester,
    focusMode: Boolean = false,
    onToggleFocusMode: () -> Unit = {},
    onEdit: (Long) -> Unit,
    onEditorBodyFocusChange: (Boolean) -> Unit = {},
    editorController: NoteEditorController? = null,
    onModalStateChange: (Boolean) -> Unit = {},
    onOpenProject: (Long) -> Unit = {},
    openNoteId: Long? = null,
    onConsumedOpenNote: () -> Unit = {},
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val dissolve = LocalDissolveController.current
    val unfiledId = remember(version) { DesktopApp.unfiledListId() }
    val listId = listKey.removePrefix("note:").toLongOrNull()?.takeIf { it != unfiledId }
    var sortMode by remember { mutableStateOf(DesktopApp.prefNoteSort()) }
    var sortAsc by remember { mutableStateOf(DesktopApp.prefNoteSortAsc()) }
    var noteFilter by remember { mutableIntStateOf(0) } // 0 全部 / 1 已置顶 / 2 含附件
    var showSortMenu by remember { mutableStateOf(false) }
    var exportNotice by remember { mutableStateOf("") }
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }
    val listById = remember(lists) { lists.associateBy { it._id } }
    val notes = remember(version, listId, sortMode, sortAsc) {
        val raw = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { n ->
                n.deleted == 0L && n.list_id != null && (listId == null || n.list_id == listId)
            }
        val secondaryComparator = when (sortMode) {
            "created" -> if (sortAsc) compareBy<Notes> { it.created }.thenBy { it._id } else compareByDescending<Notes> { it.created }.thenByDescending { it._id }
            "title" -> if (sortAsc) compareBy<Notes> { it.title.lowercase() }.thenByDescending { it.updated } else compareByDescending<Notes> { it.title.lowercase() }.thenByDescending { it.updated }
            else -> if (sortAsc) compareBy<Notes> { it.updated }.thenBy { it._id } else compareByDescending<Notes> { it.updated }.thenByDescending { it._id }
        }
        raw.sortedWith(compareByDescending<Notes> { it.pin }.then(secondaryComparator))
    }
    val attsByNote = remember(version) {
        db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            .filter { it.deleted == 0L && it.note != null }
            .groupBy { it.note!! }
    }
    val filtered = remember(notes, searchQuery, noteFilter, attsByNote) {
        val byFilter = when (noteFilter) {
            1 -> notes.filter { it.pin != 0L }
            2 -> notes.filter { attsByNote[it._id].orEmpty().isNotEmpty() }
            else -> notes
        }
        val q = searchQuery.trim()
        if (q.isEmpty()) byFilter
        else byFilter.filter { n ->
            val cleanBody = if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
            n.title.contains(q, ignoreCase = true) || cleanBody.contains(q, ignoreCase = true)
        }
    }
    val title = listId?.let { listById[it]?.name } ?: "全部记事"
    var deletingNote by remember { mutableStateOf<Notes?>(null) }
    val listState = rememberLazyListState()

    // 宽屏常驻右侧面板状态：null = 空态，-1L = 新建记事，>0 = 选中记事 ID
    var selectedNoteId by remember { mutableStateOf<Long?>(null) }
    var editorInitialNoteId by remember { mutableStateOf<Long?>(null) }
    var editorNonce by remember { mutableIntStateOf(0) }
    // 新建记事原地 Ctrl+S 保存后，仅更新 selectedNoteId 高亮列表，不改变 editorInitialNoteId 与 editorSessionKey，防止重挂载退回阅读态
    var editorSessionKey by remember { mutableIntStateOf(0) }
    // 记录当前编辑会话刚保存的记事 ID：带筛选/搜索下自动保存后若新状态暂不匹配筛选，也不把编辑器强行踢走
    var editingSessionSavedNoteId by remember(listKey) { mutableStateOf<Long?>(null) }
    val controller = editorController ?: remember { NoteEditorController() }
    var pendingSwitchAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun openInEditor(targetId: Long?) {
        selectedNoteId = targetId
        editorInitialNoteId = targetId
        editingSessionSavedNoteId = null
        editorNonce += 1
        editorSessionKey += 1
    }

    LaunchedEffect(noteFilter, searchQuery) {
        editingSessionSavedNoteId = null
    }

    LaunchedEffect(openNoteId) {
        val target = openNoteId ?: return@LaunchedEffect
        openInEditor(target)
        onConsumedOpenNote()
    }

    fun requestEditorSwitch(action: () -> Unit) {
        if (controller.hasChanges) {
            pendingSwitchAction = action
        } else {
            action()
        }
    }

    val localModalOpen = pendingSwitchAction != null || deletingNote != null
    LaunchedEffect(localModalOpen) { onModalStateChange(localModalOpen) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    fun exportNoteMarkdown(n: Notes) {
        scope.launch(Dispatchers.Swing) {
            val target = WindowsMedia.pickSaveFile(
                title = "导出为 Markdown 文件 (.md)",
                defaultFileName = sanitizeExportFileName(n.title),
                extension = "md",
            )
            if (target != null) {
                runCatching {
                    withContext(Dispatchers.IO) {
                        target.writeText(buildMarkdownExportContent(n.title, n.body), Charsets.UTF_8)
                    }
                    exportNotice = "已导出：${target.name}"
                }.onFailure {
                    exportNotice = "导出失败：${it.message}"
                }
            }
        }
    }

    fun deleteNoteAttachmentSafely(n: Notes, att: Attachments) {
        val now = System.currentTimeMillis()
        db.yiqi.transaction {
            db.yiqi.attachmentsQueries.softDeleteAttachment(now, now, att._id)
            if (n.body_format == Markdown.FORMAT && att.mime.startsWith("image/")) {
                val cleaned = Markdown.removeAttachmentReferences(n.body, att.path)
                if (cleaned != n.body) {
                    db.yiqi.notesQueries.updateNote(n.title, cleaned, now, now, n._id)
                }
            }
        }
        WindowsMedia.deleteUnusedMediaFiles(db, listOf(att.path))
        DesktopApp.bump()
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showListAlongside = maxWidth >= 820.dp && !focusMode
        // 窗口缩窄时只收起列表，保留编辑器及其草稿、录音和暂存附件。
        val keepEditor = showListAlongside || focusMode || selectedNoteId != null

        // 宽屏模式自动维持有效选中项（列表非空且不在新建态时默认选中第一条）
        LaunchedEffect(keepEditor, listKey, filtered) {
            if (!keepEditor) {
                onEditorBodyFocusChange(false)
                return@LaunchedEffect
            }
            if (selectedNoteId == -1L) return@LaunchedEffect
            val validIds = filtered.mapTo(HashSet()) { it._id }
            val currentId = selectedNoteId
            if (currentId != null && currentId !in validIds && !controller.hasChanges && currentId == editingSessionSavedNoteId) {
                val alive = db.yiqi.notesQueries.selectAllNotes().executeAsList().any { it._id == currentId && it.deleted == 0L }
                if (alive) return@LaunchedEffect
            }
            if (currentId == null || (currentId !in validIds && !controller.hasChanges)) {
                openInEditor(filtered.firstOrNull()?._id)
            }
        }

        if (keepEditor) {
            // ---------------- 宽屏三栏（专注模式隐藏左侧列表栏，保留右侧编辑器避免丢失草稿与滚动位置） ----------------
            Row(Modifier.fillMaxSize()) {
                if (showListAlongside) {
                // 左侧列表栏
                Column(
                    Modifier.width(340.dp)
                        .fillMaxHeight()
                        .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            title,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (notes.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            Text("${notes.size}", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        Spacer(Modifier.width(6.dp))
                        Box {
                            val sortShort = when (sortMode) {
                                "created" -> "创建"
                                "title" -> "标题"
                                else -> "更新"
                            }
                            TextButton(
                                onClick = { showSortMenu = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text("排序:$sortShort${if (sortAsc) "↑" else "↓"}", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                listOf("updated" to "按更新时间", "created" to "按创建时间", "title" to "按标题").forEach { (k, label) ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (sortMode == k) "✓ $label" else label,
                                                fontWeight = if (sortMode == k) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        },
                                        onClick = {
                                            sortMode = k
                                            DesktopApp.setPref("note_sort", k)
                                            showSortMenu = false
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (sortAsc) "切换为降序 (↓)" else "切换为升序 (↑)") },
                                    onClick = {
                                        sortAsc = !sortAsc
                                        DesktopApp.setPref("note_sort_asc", sortAsc.toString())
                                        showSortMenu = false
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        Button(
                            onClick = {
                                requestEditorSwitch {
                                    openInEditor(-1L)
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("新建", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                    }
                    if (exportNotice.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(exportNotice, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(10.dp))
                    DesktopSearchBox(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        placeholder = "搜索记事 (Ctrl+F)",
                        focusRequester = searchFocus,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        val chipDark = Pal.isDark(MaterialTheme.colorScheme)
                        listOf(0 to "全部", 1 to "已置顶", 2 to "含附件").forEach { (fIdx, fLabel) ->
                            QuickDatePill(
                                label = fLabel,
                                selected = noteFilter == fIdx,
                                dark = chipDark,
                                onClick = { noteFilter = fIdx },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))

                    if (filtered.isEmpty()) {
                        EmptyMascotState(
                            text = if (searchQuery.isNotBlank()) "没有匹配的记事" else "长期保留的信息放在这里",
                            kind = DomainKind.NOTE,
                        )
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(filtered.size, key = { "n-${filtered[it]._id}" }) { i ->
                                    val n = filtered[i]
                                    DesktopNoteCard(
                                        modifier = Modifier.fillMaxWidth(),
                                        dark = dark,
                                        note = n,
                                        attachments = attsByNote[n._id].orEmpty(),
                                        selected = selectedNoteId == n._id,
                                        compactCard = true,
                                        showListBadge = listId == null,
                                        belongList = n.list_id?.let { listById[it] },
                                        allNoteLists = lists,
                                        onEdit = {
                                            if (selectedNoteId != n._id) {
                                                requestEditorSwitch {
                                                    openInEditor(n._id)
                                                }
                                            }
                                        },
                                        onTogglePin = {
                                            val nextPin = if (n.pin == 0L) 1L else 0L
                                            db.yiqi.notesQueries.setNotePin(nextPin, System.currentTimeMillis(), n._id)
                                            DesktopApp.bump()
                                        },
                                        onExportMd = { exportNoteMarkdown(n) },
                                        onMoveToList = { targetId ->
                                            db.yiqi.notesQueries.setNoteList(targetId, System.currentTimeMillis(), n._id)
                                            DesktopApp.bump()
                                        },
                                        onDelete = {
                                            if (selectedNoteId == n._id && controller.hasChanges) {
                                                requestEditorSwitch { deletingNote = n }
                                            } else {
                                                deletingNote = n
                                            }
                                        },
                                        onDeleteAttachment = { att -> deleteNoteAttachmentSafely(n, att) },
                                    )
                                }
                            }
                            DesktopVerticalScrollbar(listState)
                        }
                    }
                }

                // 中间竖向分隔线
                Box(Modifier.width(1.dp).fillMaxHeight().background(Pal.hairlineDivider(MaterialTheme.colorScheme)))
                }

                // 右侧常驻编辑器/阅读器面板
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(if (focusMode) 20.dp else 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (!showListAlongside && !focusMode) {
                        DesktopSubtleButton(
                            label = "‹ 返回记事列表",
                            dark = dark,
                            modifier = Modifier.align(Alignment.Start),
                            onClick = { requestEditorSwitch { selectedNoteId = null } },
                        )
                    }
                    val activeId = selectedNoteId
                    if (activeId == null) {
                        Surface(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    EmptyMascotState("点击左上角「新建记事」，或选择一条记事开始记录")
                                    Button(
                                        onClick = {
                                            openInEditor(-1L)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("新建记事", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    } else {
                        key(editorSessionKey) {
                            NoteEditorPanel(
                                noteId = editorInitialNoteId?.takeIf { it > 0L },
                                defaultListId = listId,
                                embedded = true,
                                controller = controller,
                                focusMode = focusMode,
                                onToggleFocusMode = onToggleFocusMode,
                                onBodyFocusChange = onEditorBodyFocusChange,
                                onSavedNoteId = { newId ->
                                    selectedNoteId = newId
                                    editingSessionSavedNoteId = newId
                                },
                                onDeleted = { deletedId ->
                                    if (selectedNoteId == deletedId) {
                                        openInEditor(filtered.firstOrNull { it._id != deletedId }?._id)
                                    }
                                },
                                onOpenProject = onOpenProject,
                                onClose = {
                                    if (activeId < 0L) {
                                        openInEditor(filtered.firstOrNull()?._id)
                                    }
                                },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        } else {
            // ---------------- 窄屏模式：单列记事列表 + 弹窗编辑 ----------------
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 920.dp).fillMaxSize().padding(16.dp)) {
                    // 第一行：标题 + 计数 + 新建记事按钮（确保窄窗下始终完整可见）
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                title,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (notes.isNotEmpty()) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "${notes.size}",
                                    fontSize = 13.5.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        Button(
                            onClick = { onEdit(-1L) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("新建记事", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                    }
                    if (exportNotice.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(exportNotice, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(10.dp))
                    // 第二行：自适应搜索框 + 排序按钮
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        DesktopSearchBox(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            placeholder = "搜索记事 (Ctrl+F)",
                            focusRequester = searchFocus,
                            modifier = Modifier.weight(1f),
                        )
                        Box {
                            val sortShort = when (sortMode) {
                                "created" -> "创建"
                                "title" -> "标题"
                                else -> "更新"
                            }
                            TextButton(
                                onClick = { showSortMenu = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) { Text("排序:$sortShort", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                            DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                listOf("updated" to "按更新时间", "created" to "按创建时间", "title" to "按标题").forEach { (k, label) ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (sortMode == k) "✓ $label" else label,
                                                fontWeight = if (sortMode == k) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        },
                                        onClick = {
                                            sortMode = k
                                            DesktopApp.setPref("note_sort", k)
                                            showSortMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    // 窄屏同样保留筛选胶囊与升降序切换，避免缩窄窗口后无法取消筛选
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val chipDark = Pal.isDark(MaterialTheme.colorScheme)
                        listOf(0 to "全部", 1 to "已置顶", 2 to "含附件").forEach { (fIdx, fLabel) ->
                            QuickDatePill(
                                label = fLabel,
                                selected = noteFilter == fIdx,
                                dark = chipDark,
                                onClick = { noteFilter = fIdx },
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                sortAsc = !sortAsc
                                DesktopApp.setPref("note_sort_asc", sortAsc.toString())
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) { Text(if (sortAsc) "升序 ↑" else "降序 ↓", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                    }
                    Spacer(Modifier.height(12.dp))

                    if (filtered.isEmpty()) {
                        EmptyMascotState(
                            text = if (searchQuery.isNotBlank()) "没有匹配的记事" else "长期保留的信息放在这里",
                            kind = DomainKind.NOTE,
                        )
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(filtered.size, key = { "n-${filtered[it]._id}" }) { i ->
                                    val n = filtered[i]
                                    DesktopNoteCard(
                                        modifier = Modifier.fillMaxWidth(),
                                        dark = dark,
                                        note = n,
                                        attachments = attsByNote[n._id].orEmpty(),
                                        selected = false,
                                        compactCard = false,
                                        showListBadge = listId == null,
                                        belongList = n.list_id?.let { listById[it] },
                                        allNoteLists = lists,
                                        onEdit = { onEdit(n._id) },
                                        onTogglePin = {
                                            val nextPin = if (n.pin == 0L) 1L else 0L
                                            db.yiqi.notesQueries.setNotePin(nextPin, System.currentTimeMillis(), n._id)
                                            DesktopApp.bump()
                                        },
                                        onExportMd = { exportNoteMarkdown(n) },
                                        onMoveToList = { targetId ->
                                            db.yiqi.notesQueries.setNoteList(targetId, System.currentTimeMillis(), n._id)
                                            DesktopApp.bump()
                                        },
                                        onDelete = {
                                            if (selectedNoteId == n._id && controller.hasChanges) {
                                                requestEditorSwitch { deletingNote = n }
                                            } else {
                                                deletingNote = n
                                            }
                                        },
                                        onDeleteAttachment = { att -> deleteNoteAttachmentSafely(n, att) },
                                    )
                                }
                            }
                            DesktopVerticalScrollbar(listState)
                        }
                    }
                }
            }
        }
    }

    // 宽屏常驻面板切记事/新建时的未保存防丢稿确认框
    pendingSwitchAction?.let { nextAction ->
        AlertDialog(
            onDismissRequest = { pendingSwitchAction = null },
            title = { Text("有未保存的修改") },
            text = { Text("当前记事有未保存的改动，切换前是否保存？放弃将撤销本次新增或删除的附件。") },
            confirmButton = {
                TextButton(
                    enabled = controller.canSave,
                    onClick = {
                        pendingSwitchAction = null
                        controller.commitSave?.invoke(false)
                        nextAction()
                    },
                ) { Text("保存", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { pendingSwitchAction = null }) { Text("继续编辑", maxLines = 1, softWrap = false) }
                    TextButton(
                        onClick = {
                            pendingSwitchAction = null
                            controller.discardStaged?.invoke()
                            nextAction()
                        },
                    ) { Text("放弃", color = Pal.dangerColor(dark), maxLines = 1, softWrap = false) }
                }
            },
        )
    }

    deletingNote?.let { n ->
        val dKey = "note-${n._id}"
        AlertDialog(
            onDismissRequest = { deletingNote = null },
            title = { Text("删除记事") },
            text = { Text("将这条记事移入回收站？") },
            confirmButton = {
                TextButton(onClick = {
                    deletingNote = null
                    val commit = {
                        DesktopAudioPlayer.stop()
                        val now = System.currentTimeMillis()
                        db.yiqi.notesQueries.softDeleteNote(now, now, n._id)
                        if (selectedNoteId == n._id) {
                            openInEditor(filtered.firstOrNull { it._id != n._id }?._id)
                        }
                        DesktopApp.bump()
                    }
                    if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                }) { Text("删除", color = Pal.dangerColor(dark), maxLines = 1, softWrap = false) }
            },
            dismissButton = { TextButton(onClick = { deletingNote = null }) { Text("取消", maxLines = 1, softWrap = false) } },
        )
    }
}

@Composable
private fun DesktopNoteCard(
    modifier: Modifier,
    dark: Boolean,
    note: Notes,
    attachments: List<Attachments>,
    selected: Boolean,
    compactCard: Boolean,
    showListBadge: Boolean,
    belongList: Lists?,
    allNoteLists: List<Lists>,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onExportMd: () -> Unit,
    onMoveToList: (Long) -> Unit,
    onDelete: () -> Unit,
    onDeleteAttachment: (Attachments) -> Unit,
) {
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val mediaMeta = remember(attachments) { mediaSummaryLabel(attachments) }
    val dKey = "note-${note._id}"
    var menuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val isPinned = note.pin != 0L

    Box(modifier.dissolveTarget(dKey)) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .hoverLift(hovered, RoundedCornerShape(if (compactCard) 14.dp else 18.dp))
                .hoverable(interaction)
                .pointerInput(note._id) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val pos = ev.changes.firstOrNull()?.position
                                if (pos != null) {
                                    menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                                }
                                menuOpen = true
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(if (compactCard) DesignTokens.card else 14.dp),
            color = when {
                selected -> Candy.soft(DomainKind.NOTE, dark).copy(alpha = if (dark) 1f else 0.6f)
                hovered -> Pal.hoverSurfaceBg(dark)
                else -> MaterialTheme.colorScheme.surface
            },
            border = when {
                selected -> BorderStroke(1.2.dp, Candy.main(DomainKind.NOTE).copy(alpha = 0.5f))
                else -> Pal.subtleCardBorder(MaterialTheme.colorScheme)
            },
        ) {
            Column(
                Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(if (compactCard) 12.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (compactCard) 6.dp else 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (isPinned) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        ) {
                            Icon(IcPushPin, "已置顶", modifier = Modifier.size(10.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(2.dp))
                            Text("置顶", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.width(5.dp))
                    }
                    Box(Modifier.weight(1f).padding(end = 6.dp)) {
                        if (showListBadge && belongList != null) {
                            DesktopTooltip(belongList.name) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clip(RoundedCornerShape(7.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Icon(
                                        listIcon(belongList.icon), null,
                                        modifier = Modifier.size(11.dp),
                                        tint = Pal.paint(Color(belongList.color.toInt()), dark),
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        belongList.name,
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    DesktopTooltip("${dateHead(note.updated)} ${timeOf(note.updated)}") {
                        Text(
                            noteCardTime(note.updated, System.currentTimeMillis()),
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                        )
                    }
                    if (!compactCard || hovered || selected) {
                        Spacer(Modifier.width(2.dp))
                        DesktopTooltip(if (isPinned) "取消置顶" else "置顶记事") {
                            IconButton(onClick = onTogglePin, modifier = Modifier.size(24.dp)) {
                                Icon(
                                    IcPushPin,
                                    if (isPinned) "取消置顶" else "置顶",
                                    modifier = Modifier.size(13.dp),
                                    tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                )
                            }
                        }
                        DesktopTooltip("删除记事") {
                            IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Filled.Delete, "删除", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                            }
                        }
                    }
                }

                if (note.title.isNotBlank()) {
                    Text(
                        note.title,
                        fontSize = if (compactCard) 14.5.sp else 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (compactCard) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (note.body.isNotBlank()) {
                    val plainPreview = remember(note._id, note.updated, note.body_format) {
                        if (note.body_format == Markdown.FORMAT) Markdown.plainText(note.body) else note.body
                    }
                    Text(
                        plainPreview,
                        fontSize = if (compactCard) 12.5.sp else 13.5.sp,
                        lineHeight = if (compactCard) 18.sp else 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (compactCard) 2 else 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (note.body_format == Markdown.FORMAT) {
                        val (checkDone, checkTotal) = remember(note.body) { Markdown.checklistStats(note.body) }
                        if (checkTotal > 0) {
                            val allDone = checkDone == checkTotal
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (allDone) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                                    )
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    "清单 $checkDone/$checkTotal",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (allDone) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (mediaMeta.isNotEmpty()) {
                    Text(
                        mediaMeta,
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (!compactCard && attachments.isNotEmpty()) {
                    NoteMediaBlock(
                        attachments = attachments,
                        compact = true,
                        onDeleteInViewer = onDeleteAttachment,
                    )
                }
            }
        }

        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem("打开记事", Icons.Filled.Edit) { menuOpen = false; onEdit() }
            DesktopMenuItem(if (isPinned) "取消置顶" else "置顶记事", IcPushPin) { menuOpen = false; onTogglePin() }
            DesktopMenuItem("导出为 .md 文件", Icons.Filled.Share) { menuOpen = false; onExportMd() }
            val moveTargets = allNoteLists.filter { it._id != note.list_id }
            if (moveTargets.isNotEmpty()) {
                DesktopMenuDivider()
                moveTargets.forEach { target ->
                    DesktopMenuItem("移至「${target.name}」", listIcon(target.icon)) {
                        menuOpen = false
                        onMoveToList(target._id)
                    }
                }
            }
            DesktopMenuDivider()
            DesktopMenuItem("删除记事", Icons.Filled.Delete, color = Pal.dangerColor(dark)) { menuOpen = false; onDelete() }
        }
    }
}

