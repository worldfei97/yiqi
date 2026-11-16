package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.wufei.yiqi.db.Attachments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.util.UUID

/** 记事页：全部记事 / 未分类 / 自定义记事清单，支持搜索、附件展示、换清单。 */
@Composable
fun NotesPane(
    dark: Boolean,
    listKey: String,
    version: Long,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchFocus: FocusRequester,
    onEdit: (Long) -> Unit,
) {
    val db = DesktopApp.db
    val listId = listKey.removePrefix("note:").toLongOrNull() // null 表示「全部记事」
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L && it.default_kind == 2L }
    }
    val listById = remember(lists) { lists.associateBy { it._id } }
    val notes = remember(version, listId) {
        db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { n ->
                n.deleted == 0L && n.list_id != null && (listId == null || n.list_id == listId)
            }
            .sortedByDescending { it.updated }
    }
    val filtered = remember(notes, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) notes
        else notes.filter { it.title.contains(q, ignoreCase = true) || it.body.contains(q, ignoreCase = true) }
    }
    val attsByNote = remember(version) {
        db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
    }
    val title = listId?.let { listById[it]?.name } ?: "全部记事"

    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text("${notes.size}", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.weight(1f))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.width(220.dp).focusRequester(searchFocus),
                placeholder = { Text("搜索记事 (Ctrl+F)") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null, Modifier.size(18.dp)) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    { IconButton(onClick = { onSearchChange("") }) { Icon(Icons.Filled.Close, "清空", Modifier.size(16.dp)) } }
                } else null,
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { onEdit(-1L) }) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("新建记事")
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(filtered.size, key = { "n-${filtered[it]._id}" }) { i ->
                val n = filtered[i]
                val atts = attsByNote[n._id].orEmpty()
                val belongList = n.list_id?.let { listById[it] }
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .clickable { onEdit(n._id) }
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (n.title.isNotBlank()) {
                            Text(n.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        if (listId == null && belongList != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Box(Modifier.size(7.dp).background(Pal.paint(Color(belongList.color.toInt()), dark), CircleShape))
                                Spacer(Modifier.width(5.dp))
                                Text(belongList.name, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(dateHead(n.updated), fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    if (n.body.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            n.body,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (atts.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        AttachmentStrip(atts)
                    }
                }
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        if (searchQuery.isNotBlank()) "没有匹配的记事" else "长期保留的信息放在这里",
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun NoteEditorDialog(noteId: Long?, defaultListId: Long? = null, onClose: () -> Unit) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val existing = remember(noteId) {
        noteId?.let { db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    val noteLists = remember {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L }
            .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort })
    }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var body by remember(existing) { mutableStateOf(existing?.body ?: "") }
    var selectedListId by remember(existing, defaultListId) {
        mutableStateOf(existing?.list_id ?: defaultListId ?: DesktopApp.unfiledListId())
    }
    var attachments by remember(existing) {
        mutableStateOf(existing?.let { db.yiqi.attachmentsQueries.selectForNote(it._id).executeAsList() } ?: emptyList())
    }
    val pendingMedia = remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var showListMenu by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.width(520.dp).heightIn(max = 680.dp).padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(if (existing == null) "新建记事" else "编辑记事", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Box {
                        val listName = noteLists.firstOrNull { it._id == selectedListId }?.name ?: "未分类"
                        TextButton(onClick = { showListMenu = true }) { Text("清单：$listName") }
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
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("标题") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("正文") },
                        minLines = 6,
                    )
                    if (attachments.isNotEmpty() || pendingMedia.value.isNotEmpty()) {
                        Text("附件（点击打开）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        if (attachments.isNotEmpty()) {
                            AttachmentStrip(attachments)
                        }
                        if (pendingMedia.value.isNotEmpty()) {
                            Text("待保存附件：${pendingMedia.value.size} 个", fontSize = 12.sp, color = Pal.accent)
                        }
                    }
                    TextButton(onClick = {
                        scope.launch(Dispatchers.Swing) {
                            val chooser = javax.swing.JFileChooser()
                            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                                val file = chooser.selectedFile
                                val imported = withContext(Dispatchers.IO) { DesktopApp.importMediaFile(file) }
                                if (existing != null) {
                                    db.yiqi.attachmentsQueries.insertAttachment(
                                        existing._id, imported.first, imported.second, file.length(), 0L, attachments.size.toLong(),
                                    )
                                    attachments = db.yiqi.attachmentsQueries.selectForNote(existing._id).executeAsList()
                                    DesktopApp.bump()
                                } else {
                                    pendingMedia.value = pendingMedia.value + imported
                                }
                            }
                        }
                    }) {
                        Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("添加图片/文件附件")
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (existing != null) {
                        TextButton(onClick = {
                            val now = System.currentTimeMillis()
                            db.yiqi.notesQueries.softDeleteNote(now, now, existing._id)
                            onClose()
                        }) {
                            Icon(Icons.Filled.Delete, null, tint = Pal.danger, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("删除", color = Pal.danger)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("取消") }
                    Button(onClick = {
                        val now = System.currentTimeMillis()
                        if (title.isNotBlank() || body.isNotBlank() || pendingMedia.value.isNotEmpty()) {
                            if (existing == null) {
                                db.yiqi.notesQueries.insertNote(selectedListId, title.trim(), body, null, now, now, UUID.randomUUID().toString(), now)
                                if (pendingMedia.value.isNotEmpty()) {
                                    val newId = db.yiqi.tasksQueries.lastInsertRowId().executeAsOne()
                                    pendingMedia.value.forEachIndexed { idx, (path, mime) ->
                                        val size = DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L
                                        db.yiqi.attachmentsQueries.insertAttachment(newId, path, mime, size, 0L, idx.toLong())
                                    }
                                }
                            } else {
                                db.yiqi.notesQueries.updateNote(title.trim(), body, now, now, existing._id)
                                if (existing.list_id != selectedListId) {
                                    db.yiqi.notesQueries.setNoteList(selectedListId, now, existing._id)
                                }
                            }
                        }
                        onClose()
                    }) { Text("保存") }
                }
            }
        }
    }
}
