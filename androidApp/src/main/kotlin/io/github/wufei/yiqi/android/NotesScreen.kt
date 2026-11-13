package io.github.wufei.yiqi.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.wufei.yiqi.db.Attachments
import java.io.File
import java.util.UUID

/** 记事页：卡片列表（含附件元信息）+ 编辑（标题/正文/媒体附件），Keep 式。 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(listKey: String, dataVersion: Int, onBump: () -> Unit, onEdit: (Long) -> Unit) {
    val app = LocalContext.current.app
    val listId = listKey.removePrefix("note:").toLongOrNull()
    val notes = remember(dataVersion) {
        app.db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L && (listId == null || it.list_id == listId) }
    }
    val atts = remember(dataVersion) {
        app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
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
                    val meta = attMeta(atts[n._id].orEmpty())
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
                            if (meta.isNotBlank()) Text(meta, fontSize = 12.sp, color = Pal.accent, modifier = Modifier.padding(top = 4.dp))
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

private fun attMeta(list: List<Attachments>): String {
    val img = list.count { it.mime.startsWith("image/") }
    val vid = list.count { it.mime.startsWith("video/") }
    val aud = list.count { it.mime.startsWith("audio/") }
    return listOfNotNull(
        if (img > 0) "$img 张图片" else null,
        if (vid > 0) "$vid 段视频" else null,
        if (aud > 0) "$aud 段录音" else null,
    ).joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteEditorSheet(noteId: Long?, dataVersion: Int, onBump: () -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val context = LocalContext.current
    val existing = remember(noteId, dataVersion) {
        noteId?.let { app.db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var body by remember(existing) { mutableStateOf(existing?.body ?: "") }
    var attachments by remember(existing, dataVersion) {
        mutableStateOf(existing?.let { app.db.yiqi.attachmentsQueries.selectForNote(it._id).executeAsList() } ?: emptyList())
    }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordFile by remember { mutableStateOf<File?>(null) }
    var recordStart by remember { mutableStateOf(0L) }

    fun refreshAttachments() {
        attachments = existing?.let { app.db.yiqi.attachmentsQueries.selectForNote(it._id).executeAsList() } ?: emptyList()
    }

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && existing != null) {
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val ext = when {
                mime.startsWith("image/") -> ".jpg"
                mime.startsWith("video/") -> ".mp4"
                else -> ".bin"
            }
            val name = UUID.randomUUID().toString() + ext
            val dst = File(app.mediaDir, name)
            context.contentResolver.openInputStream(uri)?.use { ins -> dst.outputStream().use { ins.copyTo(it) } }
            app.db.yiqi.attachmentsQueries.insertAttachment(existing._id, name, mime, dst.length(), 0, attachments.size.toLong())
            refreshAttachments(); onBump()
        }
    }

    fun startRecording() {
        val f = File(app.mediaDir, UUID.randomUUID().toString() + ".m4a")
        val r = MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setOutputFile(f.absolutePath)
        r.prepare(); r.start()
        recorder = r; recordFile = f; recordStart = System.currentTimeMillis(); recording = true
    }

    fun stopRecording() {
        recorder?.let { runCatching { it.stop() }; it.release() }
        val f = recordFile
        if (f != null && existing != null) {
            val dur = System.currentTimeMillis() - recordStart
            app.db.yiqi.attachmentsQueries.insertAttachment(existing._id, f.name, "audio/mp4", f.length(), dur, attachments.size.toLong())
        }
        recorder = null; recordFile = null; recording = false
        refreshAttachments(); onBump()
    }

    val recordPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording()
    }

    fun openAttachment(a: Attachments) {
        val f = File(app.mediaDir, a.path)
        if (!f.isFile) return
        if (a.mime.startsWith("audio/")) {
            MediaPlayer().apply {
                setDataSource(f.absolutePath)
                setOnCompletionListener { it.release() }
                prepare(); start()
            }
        } else {
            val uri = FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", f)
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, a.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }
    }

    AlertDialog(onDismissRequest = onClose) {
        Column {
            Text(if (existing == null) "新建记事" else "记事", fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("标题") }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(body, { body = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("正文") }, minLines = 4)
            Spacer(Modifier.height(8.dp))
            if (existing != null) {
                Row {
                    TextButton(onClick = { pickMedia.launch(arrayOf("image/*", "video/*")) }) { Text("图片/视频") }
                    TextButton(onClick = {
                        if (recording) stopRecording()
                        else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                        else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }) { Text(if (recording) "停止录音" else "录音", color = if (recording) Pal.danger else Pal.accent) }
                }
                attachments.forEach { a ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(a.path.substringAfterLast('.'), fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { openAttachment(a) }) { Text(if (a.mime.startsWith("audio/")) "播放" else "查看") }
                        TextButton(onClick = {
                            app.db.yiqi.attachmentsQueries.deleteAttachment(a._id)
                            File(app.mediaDir, a.path).delete()
                            refreshAttachments(); onBump()
                        }) { Text("删除", color = Pal.danger) }
                    }
                }
            } else {
                Text("保存后可添加附件", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
            Spacer(Modifier.height(12.dp))
            Row {
                if (existing != null) {
                    TextButton(onClick = {
                        if (recording) stopRecording()
                        app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), existing._id)
                        onBump(); onClose()
                    }) {
                        Icon(Icons.Filled.Delete, null, tint = Pal.danger)
                        Text("删除", color = Pal.danger)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    if (recording) stopRecording()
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