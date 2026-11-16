package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Notes
import kotlinx.coroutines.delay
import java.util.UUID

/** 想法页：未归类的随手记录（notes.list_id == null），支持快速录入、转为待办、归入记事清单。 */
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
            .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort })
    }

    var input by remember { mutableStateOf("") }
    var editingIdea by remember { mutableStateOf<Notes?>(null) }

    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            delay(60)
            runCatching { quickAddFocus.requestFocus() }
        }
    }

    val submitIdea = {
        val text = input.trim()
        if (text.isNotEmpty()) {
            val now = System.currentTimeMillis()
            db.yiqi.notesQueries.insertNote(null, "", text, null, now, now, UUID.randomUUID().toString(), now)
            DesktopApp.bump()
            input = ""
        }
    }

    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("想法", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text("${ideas.size}", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.weight(1f))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.width(240.dp).focusRequester(searchFocus),
                placeholder = { Text("搜索想法 (Ctrl+F)") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null, Modifier.size(18.dp)) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    { IconButton(onClick = { onSearchChange("") }) { Icon(Icons.Filled.Close, "清空", Modifier.size(16.dp)) } }
                } else null,
            )
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth().focusRequester(quickAddFocus).onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter && !ev.isShiftPressed && !ev.isCtrlPressed && !ev.isAltPressed) {
                    submitIdea()
                    true
                } else false
            },
            placeholder = { Text("记一个闪念…（Enter 记录）") },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = submitIdea) { Icon(Icons.Filled.Check, "记录") }
            },
        )
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(filtered.size, key = { "idea-${filtered[it]._id}" }) { i ->
                val idea = filtered[i]
                val atts = attsByNote[idea._id].orEmpty()
                IdeaCard(
                    idea = idea,
                    attachments = atts,
                    noteLists = noteLists,
                    onConvertToTask = { onConvertToTask(idea) },
                    onMoveToList = { listId ->
                        val now = System.currentTimeMillis()
                        db.yiqi.notesQueries.setNoteList(listId, now, idea._id)
                        DesktopApp.bump()
                    },
                    onEdit = { editingIdea = idea },
                    onDelete = {
                        val now = System.currentTimeMillis()
                        db.yiqi.notesQueries.softDeleteNote(now, now, idea._id)
                        DesktopApp.bump()
                    },
                )
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        if (searchQuery.isNotBlank()) "没有匹配的想法" else "想法有落脚处，先记下来再慢慢整理",
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        }
    }

    editingIdea?.let { idea ->
        var text by remember(idea) { mutableStateOf(if (idea.title.isNotBlank()) "${idea.title}\n${idea.body}".trim() else idea.body) }
        AlertDialog(
            onDismissRequest = { editingIdea = null },
            title = { Text("编辑想法") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    placeholder = { Text("想法内容") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = text.trim()
                    if (trimmed.isNotEmpty()) {
                        val now = System.currentTimeMillis()
                        db.yiqi.notesQueries.updateNote("", trimmed, now, now, idea._id)
                        DesktopApp.bump()
                    }
                    editingIdea = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingIdea = null }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdeaCard(
    idea: Notes,
    attachments: List<Attachments>,
    noteLists: List<io.github.wufei.yiqi.db.Lists>,
    onConvertToTask: () -> Unit,
    onMoveToList: (Long) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMoveMenu by remember { mutableStateOf(false) }
    val contentText = buildString {
        if (idea.title.isNotBlank()) append(idea.title)
        if (idea.title.isNotBlank() && idea.body.isNotBlank()) append("\n")
        if (idea.body.isNotBlank()) append(idea.body)
    }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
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
                DropdownMenu(expanded = showMoveMenu, onDismissRequest = { showMoveMenu = false }) {
                    noteLists.forEach { l ->
                        DropdownMenuItem(
                            text = { Text(l.name) },
                            onClick = {
                                showMoveMenu = false
                                onMoveToList(l._id)
                            },
                        )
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
            AttachmentStrip(attachments)
        }
    }
}

/** 通用附件条：图片显示缩略图，音频/视频/文件显示芯片，点击用系统默认程序打开。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AttachmentStrip(attachments: List<Attachments>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        attachments.forEach { att ->
            val isImage = att.mime.startsWith("image/")
            if (isImage) {
                val bmp: ImageBitmap? = remember(att.path) {
                    runCatching {
                        DesktopApp.mediaDir.resolve(att.path).takeIf { it.isFile }?.readBytes()?.decodeToImageBitmap()
                    }.getOrNull()
                }
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = att.path,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .clickable { DesktopApp.openMediaFile(att.path) },
                    )
                } else {
                    AttachmentChip(att)
                }
            } else {
                AttachmentChip(att)
            }
        }
    }
}

@Composable
private fun AttachmentChip(att: Attachments) {
    val label = when {
        att.mime.startsWith("audio/") -> "录音 (${att.duration / 1000}s)"
        att.mime.startsWith("video/") -> "视频附件"
        att.mime.startsWith("image/") -> "图片附件"
        else -> att.path.substringAfterLast('/')
    }
    Box(
        Modifier.clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { DesktopApp.openMediaFile(att.path) }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
