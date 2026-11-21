package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.notes.Markdown
import io.github.wufei.yiqi.notes.MarkdownEditorLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.util.UUID

/** 想法页：柔彩欢迎横幅 + 多行快速录入（支持 Ctrl+V 粘贴截图/附件，Enter 提交 / Shift+Enter 换行）+ 归入记事自动拆 Markdown。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IdeasPane(
    version: Long,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchFocus: FocusRequester,
    quickAddFocus: FocusRequester,
    focusSignal: Long,
    onConvertToTask: (Notes) -> Unit,
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val dissolve = LocalDissolveController.current
    val ideas = remember(version) {
        db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L && it.list_id == null }
            .sortedByDescending { it.created }
    }
    val filtered = remember(ideas, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) ideas
        else ideas.filter { it.title.contains(q, ignoreCase = true) || it.body.contains(q, ignoreCase = true) }
    }
    val attsByNote = remember(version) {
        db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
    }
    val noteLists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L }
            .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }

    var input by remember { mutableStateOf("") }
    var pendingAttachments by remember { mutableStateOf<List<Triple<String, String, Long>>>(emptyList()) }
    var pasteHint by remember { mutableStateOf("") }
    var editingIdea by remember { mutableStateOf<Notes?>(null) }
    var deletingIdea by remember { mutableStateOf<Notes?>(null) }
    val listState = rememberLazyListState()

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
            val uuid = UUID.randomUUID().toString()
            val toSave = pendingAttachments
            db.yiqi.transaction {
                // 与 Android IdeasScreen 统一口径：想法正文写入 notes.title
                db.yiqi.notesQueries.insertNote(null, text, "", null, now, now, uuid, now)
                if (toSave.isNotEmpty()) {
                    val newId = db.yiqi.notesQueries.selectNoteIdByUuid(uuid).executeAsOne()
                    toSave.forEachIndexed { idx, (path, mime, len) ->
                        val size = if (len > 0L) len else DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L
                        db.yiqi.attachmentsQueries.insertAttachment(newId, path, mime, size, 0L, idx.toLong())
                    }
                }
            }
            pendingAttachments = emptyList()
            pasteHint = ""
            input = ""
            DesktopApp.bump()
        }
    }

    fun archiveIdeaToNotes(idea: Notes, targetListId: Long) {
        val now = System.currentTimeMillis()
        val (newTitle, newBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.title, idea.body)
        db.yiqi.transaction {
            db.yiqi.notesQueries.updateNote(newTitle, newBody, now, now, idea._id)
            db.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, now, idea._id)
            db.yiqi.notesQueries.setNoteList(targetListId, now, idea._id)
        }
        DesktopApp.bump()
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 920.dp).fillMaxSize().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("想法", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("${ideas.size}", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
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
                placeholder = { Text("记个想法…（支持 Ctrl+V 粘贴截图/附件，Shift+Enter 换行）") },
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (ideas.isNotEmpty() && searchQuery.isBlank()) {
                        item(key = "ideas-welcome-banner") {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "想法有落脚处",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            "共有 ${ideas.size} 条灵感等待整理，随时可转待办或归入记事清单",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                        )
                                    }
                                    YiqiMascot(mood = MascotMood.HAPPY, size = 54.dp)
                                }
                            }
                        }
                    }
                    items(filtered.size, key = { "idea-${filtered[it]._id}" }) { i ->
                        val idea = filtered[i]
                        val atts = attsByNote[idea._id].orEmpty()
                        val dKey = "idea-${idea._id}"
                        IdeaCard(
                            modifier = Modifier.dissolveTarget(dKey),
                            idea = idea,
                            attachments = atts,
                            noteLists = noteLists,
                            onConvertToTask = { onConvertToTask(idea) },
                            onMoveToList = { listId -> archiveIdeaToNotes(idea, listId) },
                            onEdit = { editingIdea = idea },
                            onDelete = { deletingIdea = idea },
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
                                text = if (searchQuery.isNotBlank()) "没有匹配的想法" else "想法有落脚处，先记下来再慢慢整理",
                            )
                        }
                    }
                }
                DesktopVerticalScrollbar(listState)
            }
        }
    }

    deletingIdea?.let { idea ->
        val dKey = "idea-${idea._id}"
        AlertDialog(
            onDismissRequest = { deletingIdea = null },
            title = { Text("删除想法") },
            text = { Text("将这条想法移入回收站？") },
            confirmButton = {
                TextButton(onClick = {
                    deletingIdea = null
                    val commit = {
                        val now = System.currentTimeMillis()
                        db.yiqi.notesQueries.softDeleteNote(now, now, idea._id)
                        DesktopApp.bump()
                    }
                    if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.DUST, commit) else commit()
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { deletingIdea = null }) { Text("取消") } },
        )
    }

    editingIdea?.let { idea ->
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
            editingIdea = null
        }
        AlertDialog(
            onDismissRequest = { editingIdea = null },
            title = { Text("编辑想法") },
            text = {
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
            },
            confirmButton = { TextButton(onClick = save) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editingIdea = null }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdeaCard(
    modifier: Modifier,
    idea: Notes,
    attachments: List<Attachments>,
    noteLists: List<io.github.wufei.yiqi.db.Lists>,
    onConvertToTask: () -> Unit,
    onMoveToList: (Long) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRemoveAttachment: (Attachments) -> Unit,
) {
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var showMoveMenu by remember { mutableStateOf(false) }
    var contextMenuOpen by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val contentText = listOf(idea.title, idea.body).filter { it.isNotBlank() }.joinToString("\n")
    Box(modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .hoverable(interaction)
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
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = if (hovered) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${dateHead(idea.created)} ${timeOf(idea.created)}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onConvertToTask) { Text("转待办", fontSize = 12.sp) }
                    Box {
                        TextButton(onClick = { showMoveMenu = true }) { Text("归入记事", fontSize = 12.sp) }
                        DesktopContextMenu(expanded = showMoveMenu, offset = DpOffset.Zero, onDismissRequest = { showMoveMenu = false }) {
                            noteLists.forEach { l ->
                                DesktopMenuItem(l.name, icon = listIcon(l.icon)) {
                                    showMoveMenu = false
                                    onMoveToList(l._id)
                                }
                            }
                        }
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Edit, "编辑", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Delete, "删除", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                }
                if (contentText.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(contentText, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                }
                if (attachments.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    NoteMediaBlock(attachments, compact = true, onDeleteInViewer = onRemoveAttachment)
                }
            }
        }
        DesktopContextMenu(expanded = contextMenuOpen, offset = menuOffset, onDismissRequest = { contextMenuOpen = false }) {
            DesktopMenuItem("转为待办", IcDone) { contextMenuOpen = false; onConvertToTask() }
            DesktopMenuItem("归入「未分类」记事", IcNote) { contextMenuOpen = false; onMoveToList(DesktopApp.unfiledListId()) }
            DesktopMenuItem("编辑想法", Icons.Filled.Edit) { contextMenuOpen = false; onEdit() }
            DesktopMenuDivider()
            DesktopMenuItem("删除想法", Icons.Filled.Delete, color = Pal.danger) { contextMenuOpen = false; onDelete() }
        }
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
