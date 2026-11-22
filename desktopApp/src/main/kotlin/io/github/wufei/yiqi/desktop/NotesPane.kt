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
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.hypot

internal enum class NoteViewMode { EDIT, SPLIT, READ }

/** 常驻编辑器面板控制器：用于切记事/新建/切清单前检查未保存变更并统一保存或放弃。 */
class NoteEditorController {
    var hasChanges: Boolean = false
    var canSave: Boolean = false
    var commitSave: ((closeAfter: Boolean) -> Unit)? = null
    var discardStaged: (() -> Unit)? = null
    var requestClose: (() -> Unit)? = null
}

private fun buildMarkdownExportContent(title: String, body: String): String = buildString {
    if (title.isNotBlank()) {
        append("# ").append(title.trim())
        if (body.isNotBlank()) append("\n\n")
    }
    append(body)
}

private fun sanitizeExportFileName(title: String): String {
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
    onEdit: (Long) -> Unit,
    onEditorBodyFocusChange: (Boolean) -> Unit = {},
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val dissolve = LocalDissolveController.current
    val listId = listKey.removePrefix("note:").toLongOrNull()
    var sortMode by remember { mutableStateOf(DesktopApp.prefNoteSort()) }
    var showSortMenu by remember { mutableStateOf(false) }
    var exportNotice by remember { mutableStateOf("") }
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }
    val listById = remember(lists) { lists.associateBy { it._id } }
    val notes = remember(version, listId, sortMode) {
        val raw = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { n ->
                n.deleted == 0L && n.list_id != null && (listId == null || n.list_id == listId)
            }
        val comparator = when (sortMode) {
            "created" -> compareByDescending<Notes> { it.pin }.thenByDescending { it.created }.thenByDescending { it._id }
            "title" -> compareByDescending<Notes> { it.pin }.thenBy { it.title.lowercase() }.thenByDescending { it.updated }
            else -> compareByDescending<Notes> { it.pin }.thenByDescending { it.updated }.thenByDescending { it._id }
        }
        raw.sortedWith(comparator)
    }
    val filtered = remember(notes, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) notes
        else notes.filter { n ->
            val cleanBody = if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
            n.title.contains(q, ignoreCase = true) || cleanBody.contains(q, ignoreCase = true)
        }
    }
    val attsByNote = remember(version) {
        db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
    }
    val title = listId?.let { listById[it]?.name } ?: "全部记事"
    var deletingNote by remember { mutableStateOf<Notes?>(null) }
    val listState = rememberLazyListState()

    // 宽屏常驻右侧面板状态：null = 空态，-1L = 新建记事，>0 = 选中记事 ID
    var selectedNoteId by remember { mutableStateOf<Long?>(null) }
    var editorNonce by remember { mutableIntStateOf(0) }
    val editorController = remember { NoteEditorController() }
    var pendingSwitchAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun requestEditorSwitch(action: () -> Unit) {
        if (editorController.hasChanges) {
            pendingSwitchAction = action
        } else {
            action()
        }
    }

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
            db.yiqi.attachmentsQueries.deleteAttachment(att._id)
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
        val isMasterDetail = maxWidth >= 820.dp

        // 宽屏模式自动维持有效选中项（列表非空且不在新建态时默认选中第一条）
        LaunchedEffect(isMasterDetail, listKey, filtered) {
            if (!isMasterDetail) {
                onEditorBodyFocusChange(false)
                return@LaunchedEffect
            }
            if (selectedNoteId == -1L) return@LaunchedEffect
            val validIds = filtered.mapTo(HashSet()) { it._id }
            if (selectedNoteId == null || (selectedNoteId!! !in validIds && !editorController.hasChanges)) {
                selectedNoteId = filtered.firstOrNull()?._id
            }
        }

        if (isMasterDetail) {
            // ---------------- 宽屏三栏：左侧记事列表 + 右侧常驻编辑器/阅读器 ----------------
            Row(Modifier.fillMaxSize()) {
                // 左侧列表栏
                Column(
                    Modifier.width(356.dp)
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
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("${notes.size}", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.weight(1f))
                        Box {
                            val sortShort = when (sortMode) {
                                "created" -> "创建"
                                "title" -> "标题"
                                else -> "更新"
                            }
                            TextButton(
                                onClick = { showSortMenu = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text("排序:$sortShort", fontSize = 12.sp, maxLines = 1, softWrap = false) }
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
                        Spacer(Modifier.width(4.dp))
                        Button(
                            onClick = {
                                requestEditorSwitch {
                                    selectedNoteId = -1L
                                    editorNonce += 1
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
                    Spacer(Modifier.height(10.dp))

                    if (filtered.isEmpty()) {
                        EmptyMascotState(
                            text = if (searchQuery.isNotBlank()) "没有匹配的记事" else "长期保留的信息放在这里",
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
                                                    selectedNoteId = n._id
                                                    editorNonce += 1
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
                                        onDelete = { deletingNote = n },
                                        onDeleteAttachment = { att -> deleteNoteAttachmentSafely(n, att) },
                                    )
                                }
                            }
                            DesktopVerticalScrollbar(listState)
                        }
                    }
                }

                // 中间竖向分隔线
                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)))

                // 右侧常驻编辑器/阅读器面板
                Box(Modifier.weight(1f).fillMaxHeight().padding(16.dp)) {
                    val activeId = selectedNoteId
                    if (activeId == null) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    EmptyMascotState("点击左上角「新建记事」，或选择一条记事开始记录")
                                    Button(
                                        onClick = {
                                            selectedNoteId = -1L
                                            editorNonce += 1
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
                        key(activeId, editorNonce) {
                            NoteEditorPanel(
                                noteId = activeId.takeIf { it > 0L },
                                defaultListId = listId,
                                embedded = true,
                                controller = editorController,
                                onBodyFocusChange = onEditorBodyFocusChange,
                                onSavedNoteId = { newId ->
                                    selectedNoteId = newId
                                },
                                onDeleted = { deletedId ->
                                    if (selectedNoteId == deletedId) {
                                        selectedNoteId = filtered.firstOrNull { it._id != deletedId }?._id
                                        editorNonce += 1
                                    }
                                },
                                onClose = {
                                    if (activeId < 0L) {
                                        selectedNoteId = filtered.firstOrNull()?._id
                                        editorNonce += 1
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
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
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "${notes.size}",
                                fontSize = 13.5.sp,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                softWrap = false,
                            )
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
                    Spacer(Modifier.height(12.dp))

                    if (filtered.isEmpty()) {
                        EmptyMascotState(
                            text = if (searchQuery.isNotBlank()) "没有匹配的记事" else "长期保留的信息放在这里",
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
                                        onDelete = { deletingNote = n },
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
                    enabled = editorController.canSave,
                    onClick = {
                        pendingSwitchAction = null
                        editorController.commitSave?.invoke(false)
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
                            editorController.discardStaged?.invoke()
                            nextAction()
                        },
                    ) { Text("放弃", color = Pal.danger, maxLines = 1, softWrap = false) }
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
                        val now = System.currentTimeMillis()
                        db.yiqi.notesQueries.softDeleteNote(now, now, n._id)
                        if (selectedNoteId == n._id) {
                            selectedNoteId = filtered.firstOrNull { it._id != n._id }?._id
                            editorNonce += 1
                        }
                        DesktopApp.bump()
                    }
                    if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                }) { Text("删除", color = Pal.danger, maxLines = 1, softWrap = false) }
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
            shape = RoundedCornerShape(if (compactCard) 14.dp else 18.dp),
            color = when {
                selected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f)
                hovered -> MaterialTheme.colorScheme.surfaceContainerLow
                else -> MaterialTheme.colorScheme.surface
            },
            border = when {
                selected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.72f))
                hovered -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                isPinned -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                else -> Pal.softCardBorder(MaterialTheme.colorScheme)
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
                    if (showListBadge && belongList != null) {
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
                        Spacer(Modifier.width(6.dp))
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
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${dateHead(note.updated)} ${timeOf(note.updated)}",
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                    if (!compactCard || hovered || selected) {
                        Spacer(Modifier.width(2.dp))
                        IconButton(onClick = onTogglePin, modifier = Modifier.size(24.dp)) {
                            Icon(
                                IcPushPin,
                                if (isPinned) "取消置顶" else "置顶",
                                modifier = Modifier.size(13.dp),
                                tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                            )
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.Delete, "删除", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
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
                    Text(
                        if (note.body_format == Markdown.FORMAT) Markdown.plainText(note.body) else note.body,
                        fontSize = if (compactCard) 12.5.sp else 13.5.sp,
                        lineHeight = if (compactCard) 18.sp else 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (compactCard) 2 else 4,
                        overflow = TextOverflow.Ellipsis,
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
            DesktopMenuItem("删除记事", Icons.Filled.Delete, color = Pal.danger) { menuOpen = false; onDelete() }
        }
    }
}

/** 弹窗形态记事编辑器（用于窄屏 < 820dp 或从 Ctrl+K 全局搜索跨页直达），自动受主窗可用宽高钳制绝不裁切。 */
@Composable
fun NoteEditorDialog(noteId: Long?, defaultListId: Long? = null, onClose: () -> Unit) {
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
    onViewModeChange: (NoteViewMode) -> Unit = {},
    onBodyFocusChange: (Boolean) -> Unit = {},
    onSavedNoteId: (Long) -> Unit = {},
    onDeleted: (Long) -> Unit = {},
    onClose: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val version = DesktopApp.dataVersion.value

    var currentNoteId by remember(noteId) { mutableStateOf(noteId) }
    val initialNote = remember(noteId) {
        noteId?.let { db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    val noteLists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }
    val livePin = remember(version, currentNoteId) {
        currentNoteId?.let { id ->
            db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { it._id == id }?.pin ?: 0L
        } ?: 0L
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
    var stagedAddedMedia by remember(noteId) { mutableStateOf<List<Triple<String, String, Long>>>(emptyList()) }
    var stagedDeletedIds by remember(noteId) { mutableStateOf<Set<Long>>(emptySet()) }

    LaunchedEffect(viewMode) { onViewModeChange(viewMode) }

    // 切换模式时保留光标与滚动位置
    val editScrollState = rememberScrollState()
    val previewScrollState = rememberScrollState()
    val titleFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }
    var bodyFocused by remember { mutableStateOf(false) }

    LaunchedEffect(noteId) {
        if (noteId == null) {
            delay(50)
            runCatching { titleFocus.requestFocus() }
        }
    }

    var showListMenu by remember { mutableStateOf(false) }
    var showInlineNewList by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var statusHint by remember { mutableStateOf("") }
    var isDragHovering by remember { mutableStateOf(false) }
    var lightboxIndex by remember(noteId) { mutableStateOf<Int?>(null) }

    val hasChanges = title != savedTitle ||
        body != savedBody ||
        bodyFormat != savedFormat ||
        selectedListId != savedListId ||
        stagedAddedMedia.isNotEmpty() ||
        stagedDeletedIds.isNotEmpty()

    val canSave = title.isNotBlank() || body.isNotBlank() ||
        persistedAttachments.any { it._id !in stagedDeletedIds } ||
        stagedAddedMedia.isNotEmpty()

    fun discardStagedAddedFiles() {
        stagedAddedMedia.forEach { (path, _, _) ->
            runCatching { DesktopApp.mediaDir.resolve(path).delete() }
            WindowsMedia.evictMediaCache(path)
        }
        stagedAddedMedia = emptyList()
    }

    DisposableEffect(noteId) {
        onDispose {
            discardStagedAddedFiles()
            onBodyFocusChange(false)
            controller.hasChanges = false
            controller.canSave = false
        }
    }

    fun applyEditResult(res: MarkdownEditorLogic.EditResult) {
        bodyValue = TextFieldValue(res.text, TextRange(res.selectionStart, res.selectionEnd))
        runCatching { bodyFocus.requestFocus() }
    }

    fun appendImportedMedia(items: List<Triple<String, String, Long>>, sourceHint: String = "") {
        if (items.isEmpty()) return
        if (bodyFormat == Markdown.FORMAT) {
            val imageRefs = items.filter { it.second.startsWith("image/") }
                .joinToString("\n") { "![](${Markdown.attachment(it.first)})" }
            if (imageRefs.isNotEmpty()) {
                val res = MarkdownEditorLogic.insertAtCursor(
                    bodyValue.text,
                    bodyValue.selection.min,
                    bodyValue.selection.max,
                    imageRefs,
                )
                bodyValue = TextFieldValue(res.text, TextRange(res.selectionStart, res.selectionEnd))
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
                bodyValue = TextFieldValue(cleaned, TextRange(nextCursor))
            }
        }
        if (att._id > 0L) {
            stagedDeletedIds = stagedDeletedIds + att._id
        } else {
            runCatching { DesktopApp.mediaDir.resolve(att.path).delete() }
            WindowsMedia.evictMediaCache(att.path)
            stagedAddedMedia = stagedAddedMedia.filterNot { it.first == att.path }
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
                val imported = withContext(Dispatchers.IO) {
                    selectedFiles.filter { it.isFile }.map { f ->
                        val (name, mime) = DesktopApp.importMediaFile(f)
                        Triple(name, mime, f.length())
                    }
                }
                appendImportedMedia(imported, "已导入 ${imported.size} 个附件（保存后生效）")
            }
        }
    }

    fun pasteMediaFromClipboard() {
        scope.launch(Dispatchers.Swing) {
            val imported = withContext(Dispatchers.IO) { WindowsMedia.importClipboardMedia() }
            if (imported.isNotEmpty()) {
                appendImportedMedia(imported, "已粘贴 ${imported.size} 个附件到光标处")
            }
        }
    }

    fun importDroppedFiles(files: List<File>) {
        val valid = files.filter { it.isFile }
        if (valid.isEmpty()) return
        scope.launch(Dispatchers.Swing) {
            val imported = withContext(Dispatchers.IO) {
                valid.map { f ->
                    val (name, mime) = DesktopApp.importMediaFile(f)
                    Triple(name, mime, f.length())
                }
            }
            appendImportedMedia(imported, "已拖入 ${imported.size} 个附件")
        }
    }

    fun commitSave(closeAfter: Boolean) {
        if (!canSave) {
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
                toInsert.forEachIndexed { idx, (path, mime, len) ->
                    val size = if (len > 0L) len else DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L
                    db.yiqi.attachmentsQueries.insertAttachment(createdId, path, mime, size, 0L, idx.toLong())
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
                    db.yiqi.attachmentsQueries.deleteAttachment(delId)
                }
                val baseSort = (persistedAttachments.maxOfOrNull { it.sort } ?: -1L) + 1L
                toInsert.forEachIndexed { idx, (path, mime, len) ->
                    val size = if (len > 0L) len else DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L
                    db.yiqi.attachmentsQueries.insertAttachment(targetId, path, mime, size, 0L, baseSort + idx)
                }
            }
            targetId
        }

        if (deletedPaths.isNotEmpty()) {
            WindowsMedia.deleteUnusedMediaFiles(db, deletedPaths)
        }

        currentNoteId = savedId
        title = cleanTitle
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
            statusHint = "已保存 ($stamp)"
        }
    }

    fun handleChecklistToggle(lineIndex: Int) {
        val nextBody = Markdown.toggleChecklistLine(bodyValue.text, lineIndex)
        if (nextBody == bodyValue.text) return
        val nextSelStart = bodyValue.selection.start.coerceAtMost(nextBody.length)
        val nextSelEnd = bodyValue.selection.end.coerceAtMost(nextBody.length)
        bodyValue = TextFieldValue(nextBody, TextRange(nextSelStart, nextSelEnd))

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

    val activePersisted = remember(persistedAttachments, stagedDeletedIds) {
        persistedAttachments.filterNot { it._id in stagedDeletedIds }
    }
    val stagedAsAttachments = remember(stagedAddedMedia) {
        stagedAddedMedia.mapIndexed { idx, (path, mime, len) ->
            Attachments(
                _id = -(idx + 1L),
                note = -1L,
                path = path,
                mime = mime,
                size = if (len > 0L) len else DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L,
                duration = 0L,
                sort = idx.toLong(),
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
                if (!embedded && ev.key == Key.Escape) {
                    requestClose()
                    return@onPreviewKeyEvent true
                }
                if (ev.isCtrlPressed) {
                    when {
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
                        viewMode != NoteViewMode.READ && ev.key == Key.V && WindowsMedia.hasClipboardMedia() -> {
                            pasteMediaFromClipboard()
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(if (embedded) 18.dp else 20.dp)) {
                // 顶部栏：FlowRow 自适应，所有文本单行不折字
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                currentNoteId == null -> "新建记事"
                                viewMode == NoteViewMode.READ -> "阅读记事"
                                viewMode == NoteViewMode.SPLIT -> "分栏编辑"
                                else -> "编辑记事"
                            },
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                        if (hasChanges) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "未保存",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    SingleChoiceSegmentedButtonRow(Modifier.width(204.dp)) {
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
                    TextButton(
                        onClick = {
                            bodyFormat = if (bodyFormat == Markdown.FORMAT) Markdown.PLAIN_FORMAT else Markdown.FORMAT
                            statusHint = if (bodyFormat == Markdown.FORMAT) "已切换为 Markdown 格式" else "已切换为纯文本格式"
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            if (bodyFormat == Markdown.FORMAT) "Markdown · 切纯文本" else "纯文本 · 转 Markdown",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (currentNoteId != null) {
                        TextButton(
                            onClick = {
                                val nextPin = if (livePin == 0L) 1L else 0L
                                db.yiqi.notesQueries.setNotePin(nextPin, System.currentTimeMillis(), currentNoteId!!)
                                DesktopApp.bump()
                                statusHint = if (nextPin != 0L) "已置顶" else "已取消置顶"
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                IcPushPin,
                                null,
                                modifier = Modifier.size(13.dp),
                                tint = if (livePin != 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                if (livePin != 0L) "已置顶" else "置顶",
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    TextButton(
                        onClick = {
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
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text("导出 .md", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    Box {
                        val listName = noteLists.firstOrNull { it._id == selectedListId }?.name ?: "未分类"
                        TextButton(
                            onClick = { showListMenu = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "清单：$listName",
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 180.dp),
                            )
                        }
                        DropdownMenu(expanded = showListMenu, onDismissRequest = { showListMenu = false }) {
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
                        modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
                        placeholder = { Text("标题", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
                        singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                }

                // Markdown 工具栏
                if (viewMode != NoteViewMode.READ && bodyFormat == Markdown.FORMAT) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        ToolbarChip("H2") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.HEADING_2)) }
                        ToolbarChip("粗体") { applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "**")) }
                        ToolbarChip("斜体") { applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "*")) }
                        ToolbarChip("删除线") { applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "~~")) }
                        ToolbarChip("行内码") { applyEditResult(MarkdownEditorLogic.toggleInline(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, "`")) }
                        ToolbarChip("列表") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.BULLET)) }
                        ToolbarChip("有序") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.ORDERED)) }
                        ToolbarChip("清单") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.TASK)) }
                        ToolbarChip("引用") { applyEditResult(MarkdownEditorLogic.toggleLinePrefix(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max, MarkdownEditorLogic.LinePrefixKind.QUOTE)) }
                        ToolbarChip("链接") { applyEditResult(MarkdownEditorLogic.insertLink(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max)) }
                        ToolbarChip("代码块") { applyEditResult(MarkdownEditorLogic.insertCodeBlock(bodyValue.text, bodyValue.selection.min, bodyValue.selection.max)) }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // 主内容区（编辑 / 左右分栏实时预览 / 阅读）
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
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
                                    onValueChange = { bodyValue = it },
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
                                                ev.key == Key.Tab && !ev.isCtrlPressed && !ev.isAltPressed -> {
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
                                                ev.key == Key.Enter && !ev.isCtrlPressed && !ev.isShiftPressed && !ev.isAltPressed && bodyFormat == Markdown.FORMAT -> {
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
                                        },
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
                                        onRemove = { att -> removeAttachmentInEditor(att) },
                                        onDeleteInViewer = { att -> removeAttachmentInEditor(att) },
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
                                )
                                .then(
                                    if (isReadOnly) {
                                        Modifier.pointerInput(Unit) {
                                            var lastClickMs = 0L
                                            var lastX = 0f
                                            var lastY = 0f
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    if (ev.type == PointerEventType.Press && ev.buttons.isPrimaryPressed) {
                                                        val pos = ev.changes.firstOrNull()?.position
                                                        val now = System.currentTimeMillis()
                                                        if (pos != null) {
                                                            val dist = hypot((pos.x - lastX).toDouble(), (pos.y - lastY).toDouble())
                                                            if (now - lastClickMs in 1..320 && dist < 14.0) {
                                                                lastClickMs = 0L
                                                                viewMode = NoteViewMode.EDIT
                                                            } else {
                                                                lastClickMs = now
                                                                lastX = pos.x
                                                                lastY = pos.y
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else Modifier
                                ),
                        ) {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(previewScrollState).padding(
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
                                } else {
                                    Text(
                                        "双击正文可快速进入编辑 · 清单复选框可直接点击勾选",
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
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

                                if (isReadOnly && galleryAttachments.isNotEmpty()) {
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

                // 附件导入操作条
                if (viewMode != NoteViewMode.READ) {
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
                            Icon(Icons.Filled.Add, null, Modifier.size(15.dp))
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
                            onClick = { pickFiles("选择文件（可多选）", null) },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Filled.Add, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("文件", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            statusHint.ifBlank { "支持拖拽文件到此窗口、Ctrl+V 贴图、Ctrl+S 保存" },
                            fontSize = 11.5.sp,
                            color = if (statusHint.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                } else if (statusHint.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(statusHint, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                }

                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (currentNoteId != null) {
                        TextButton(
                            onClick = {
                                val delId = currentNoteId!!
                                val now = System.currentTimeMillis()
                                db.yiqi.notesQueries.softDeleteNote(now, now, delId)
                                discardStagedAddedFiles()
                                DesktopApp.bump()
                                onDeleted(delId)
                                if (!embedded) onClose()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Filled.Delete, null, tint = Pal.danger, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("删除", color = Pal.danger, maxLines = 1, softWrap = false)
                        }
                    }
                    Spacer(Modifier.weight(1f))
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
                            Text(if (viewMode == NoteViewMode.READ && !hasChanges) "关闭" else "取消", maxLines = 1, softWrap = false)
                        }
                        if (viewMode != NoteViewMode.READ || hasChanges) {
                            OutlinedButton(
                                enabled = canSave,
                                onClick = { commitSave(closeAfter = false) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text("暂存 (Ctrl+S)", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                            }
                            Button(
                                enabled = canSave,
                                onClick = { commitSave(closeAfter = true) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text("保存", maxLines = 1, softWrap = false)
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
                removeAttachmentInEditor(att)
                if (allImages.size <= 1) lightboxIndex = null
                else lightboxIndex = lbIdx.coerceAtMost(allImages.size - 2)
            },
            onClose = { lightboxIndex = null },
        )
    }

    // 未保存退出/还原确认弹窗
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
                    }) { Text("放弃", color = Pal.danger, maxLines = 1, softWrap = false) }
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
