package io.github.wufei.yiqi.android

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

/** 记事页：卡片列表 + 编辑（标题 + 正文），Keep 式。 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(listKey: String, dataVersion: Int, onBump: () -> Unit, onEdit: (Long) -> Unit) {
    val app = LocalContext.current.app
    val listId = listKey.removePrefix("note:").toLongOrNull()
    val notes = remember(dataVersion) {
        app.db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L && (listId == null || it.list_id == listId) }
    }
    val title = listId?.let { id ->
        app.db.yiqi.listsQueries.selectAllLists().executeAsList().firstOrNull { it._id == id }?.name
    } ?: "记事"

    Scaffold(floatingActionButton = {
        FloatingActionButton(onClick = { onEdit(-1L) }) { Icon(Icons.Filled.Add, "新建记事") }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Text(title, fontSize = 20.sp, modifier = Modifier.padding(16.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(notes.size, key = { "note-${notes[it]._id}" }) { i ->
                    val n = notes[i]
                    Card(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                            .combinedClickable(onClick = { onEdit(n._id) }, onLongClick = {
                                app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), n._id)
                                onBump()
                            }),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            if (n.title.isNotBlank()) Text(n.title, fontSize = 16.sp)
                            if (n.body.isNotBlank()) Text(
                                n.body, fontSize = 13.sp, color = MaterialTheme.colorScheme.outline,
                                maxLines = 3, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (notes.isEmpty()) {
                    item { Text("长期保留的信息放在这里", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(24.dp)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteEditorSheet(noteId: Long?, dataVersion: Int, onBump: () -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val existing = remember(noteId, dataVersion) {
        noteId?.let { app.db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var body by remember(existing) { mutableStateOf(existing?.body ?: "") }

    AlertDialog(onDismissRequest = onClose) {
        Column {
            Text(if (existing == null) "新建记事" else "记事", fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("标题") }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(body, { body = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("正文") }, minLines = 4)
            Spacer(Modifier.height(12.dp))
            Row {
                if (existing != null) {
                    TextButton(onClick = {
                        app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), existing._id)
                        onBump(); onClose()
                    }) {
                        Icon(Icons.Filled.Delete, null, tint = Pal.danger)
                        Text("删除", color = Pal.danger)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    if (title.isNotBlank() || body.isNotBlank()) {
                        if (existing == null) {
                            app.db.yiqi.notesQueries.insertNote(null, title.trim(), body, null, now, now, UUID.randomUUID().toString(), now)
                        } else {
                            app.db.yiqi.notesQueries.updateNote(title.trim(), body, now, now, existing._id)
                        }
                    }
                    onBump(); onClose()
                }) { Text("保存") }
            }
        }
    }
}
