package io.github.wufei.yiqi.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.wufei.yiqi.db.Attachments
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** 记事页：卡片列表（含附件元信息）+ 标题即时搜索 + 编辑（标题/正文/媒体附件/清单），Keep 式。 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(
    listKey: String,
    dataVersion: Int,
    drawerState: DrawerState,
    onBump: () -> Unit,
    onEdit: (Long) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val listId = listKey.removePrefix("note:").toLongOrNull()
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // 记事 tab 只呈现已归清单的记事（未归类记事属于想法域，不在这里出现）
    val allNotes = remember(dataVersion) {
        app.db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L && it.list_id != null && (listId == null || it.list_id == listId) }
    }
    val notes = remember(allNotes, query) {
        if (query.isBlank()) allNotes
        else allNotes.filter { it.title.contains(query, true) || it.body.contains(query, true) }
    }
    val atts = remember(dataVersion) {
        app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
    }
    val title = listId?.let { id ->
        app.db.yiqi.listsQueries.selectAllLists().executeAsList().firstOrNull { it._id == id }?.name
    } ?: "全部记事"

    Scaffold(
        // 与待办页同构：外层 Scaffold 已消费系统栏 inset，这里置零避免 FAB 被导航条 inset 抬高
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { onEdit(-1L) },
                shape = RoundedCornerShape(16.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) { Icon(Icons.Filled.Add, "新建记事") }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "抽屉") }
                },
                title = { Text(if (searchOpen) "搜索" else title) },
                actions = {
                    IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) query = "" }) {
                        Icon(if (searchOpen) Icons.Filled.Close else Icons.Filled.Search, "搜索")
                    }
                },
            )
            if (searchOpen) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    placeholder = { Text("输入关键词开始搜索") }, singleLine = true,
                )
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(notes.size, key = { "note-${notes[it]._id}" }) { i ->
                    val n = notes[i]
                    val meta = mediaCounts(atts[n._id].orEmpty())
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
                            if (meta.isNotEmpty()) {
                                Row(
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(top = 5.dp),
                                ) {
                                    meta.forEach { (ic, count) ->
                                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                            Icon(ic, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                                            Spacer(Modifier.width(3.dp))
                                            Text("$count", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Text(noteDate(n.updated), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                }
                            } else {
                                Text(
                                    noteDate(n.updated),
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.align(androidx.compose.ui.Alignment.End).padding(top = 5.dp),
                                )
                            }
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

/** 卡片附件元信息：图标 + 数量（图片 / 视频 / 录音）。 */
private fun mediaCounts(list: List<Attachments>): List<Pair<ImageVector, Int>> = buildList {
    val img = list.count { it.mime.startsWith("image/") }
    val vid = list.count { it.mime.startsWith("video/") }
    val aud = list.count { it.mime.startsWith("audio/") }
    if (img > 0) add(IcImage to img)
    if (vid > 0) add(Icons.Filled.PlayArrow to vid)
    if (aud > 0) add(IcMic to aud)
}

/** 卡片右下角日期：月-日（效果图样式）。 */
private fun noteDate(updated: Long): String {
    val d = Ui.local(updated)
    return "${d.monthNumber}-${d.dayOfMonth}"
}

/** 新建暂存的附件：文件已落盘 mediaDir，待保存时随笔记入库。 */
private data class StagedFile(val name: String, val mime: String, val duration: Long)

/** 编辑器附件动作：图标 + 小字标签，与卡片附件芯片同一套图标语言。 */
@Composable
private fun AttachAction(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Icon(icon, label, Modifier.size(22.dp), tint = if (danger) Pal.danger else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 10.sp, color = if (danger) Pal.danger else MaterialTheme.colorScheme.outline)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NoteEditorSheet(noteId: Long?, dataVersion: Int, onBump: () -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val context = LocalContext.current
    val existing = remember(noteId, dataVersion) {
        noteId?.let { app.db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var body by remember(existing) { mutableStateOf(existing?.body ?: "") }
    // 清单归属：新建默认未分类（记事域入口）；想法转记事时同样落到这里，保存即离开想法域
    var listId: Long by remember(existing) { mutableStateOf(existing?.list_id ?: app.unfiledListId()) }
    var showListPick by remember { mutableStateOf(false) }
    var attachments by remember(existing, dataVersion) {
        mutableStateOf(existing?.let { app.db.yiqi.attachmentsQueries.selectForNote(it._id).executeAsList() } ?: emptyList())
    }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordFile by remember { mutableStateOf<File?>(null) }
    var recordStart by remember { mutableStateOf(0L) }

    // 新建模式下附件先落盘暂存（不入库），保存时随笔记一起提交；取消则清理暂存文件
    var staged by remember(noteId) { mutableStateOf(listOf<StagedFile>()) }
    var newNoteUuid by remember(noteId) { mutableStateOf(UUID.randomUUID().toString()) }

    fun refreshAttachments() {
        attachments = existing?.let { app.db.yiqi.attachmentsQueries.selectForNote(it._id).executeAsList() } ?: emptyList()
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
        val dur = System.currentTimeMillis() - recordStart
        if (f != null) {
            if (existing != null) {
                app.db.yiqi.attachmentsQueries.insertAttachment(existing._id, f.name, "audio/mp4", f.length(), dur, attachments.size.toLong())
            } else {
                staged = staged + StagedFile(f.name, "audio/mp4", dur)
            }
        }
        recorder = null; recordFile = null; recording = false
        refreshAttachments(); onBump()
    }

    fun abandonStaged() {
        staged.forEach { File(app.mediaDir, it.name).delete() }
        staged = emptyList()
    }

    /** 任意外部内容 → 复制进 mediaDir → 已有笔记直接入库，新建则进暂存。 */
    fun importUri(uri: android.net.Uri, mimeHint: String?) {
        val mime = mimeHint ?: context.contentResolver.getType(uri) ?: "application/octet-stream"
        val ext = when {
            mime.startsWith("image/") -> ".jpg"
            mime.startsWith("video/") -> ".mp4"
            mime.startsWith("audio/") -> ".m4a"
            mime == "application/pdf" -> ".pdf"
            mime.startsWith("text/") -> ".txt"
            else -> ".bin"
        }
        val name = UUID.randomUUID().toString() + ext
        val dst = File(app.mediaDir, name)
        context.contentResolver.openInputStream(uri)?.use { ins -> dst.outputStream().use { ins.copyTo(it) } } ?: return
        if (existing != null) {
            app.db.yiqi.attachmentsQueries.insertAttachment(existing._id, name, mime, dst.length(), 0, attachments.size.toLong())
            refreshAttachments(); onBump()
        } else {
            staged = staged + StagedFile(name, mime, 0)
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { importUri(it, null) }
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { importUri(it, null) }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importUri(it, null) }
    }

    // 拍照：先给相机一个 FileProvider 目标 Uri，成功后文件即为成片；取消则删空文件
    var cameraFile by remember(noteId) { mutableStateOf<File?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile
        cameraFile = null
        if (f != null) {
            if (ok && f.length() > 0) {
                if (existing != null) {
                    app.db.yiqi.attachmentsQueries.insertAttachment(existing._id, f.name, "image/jpeg", f.length(), 0, attachments.size.toLong())
                    refreshAttachments(); onBump()
                } else {
                    staged = staged + StagedFile(f.name, "image/jpeg", 0)
                }
            } else {
                f.delete()
            }
        }
    }

    fun takePhoto() {
        val f = File(app.mediaDir, UUID.randomUUID().toString() + ".jpg")
        cameraFile = f
        takePicture.launch(FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", f))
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

    ModalBottomSheet(onDismissRequest = { abandonStaged(); onClose() }) {
        val sheetScroll = rememberScrollState()
        // 附件增减后自动滚到底部，让新行和保存按钮可见（效果放在弹层组合里才能响应 staged 变化）
        LaunchedEffect(staged.size, attachments.size) {
            if (staged.isNotEmpty() || attachments.isNotEmpty()) {
                kotlinx.coroutines.delay(200)
                sheetScroll.animateScrollTo(sheetScroll.maxValue)
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).verticalScroll(sheetScroll)) {
            Text(if (existing == null) "新建记事" else "记事", fontSize = 18.sp)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("标题") }, singleLine = true)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(body, { body = it }, modifier = Modifier.fillMaxWidth(), label = { Text("正文") }, minLines = 4)
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { showListPick = true }.padding(vertical = 10.dp),
            ) {
                Text("清单", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.weight(1f))
                Text(
                    app.db.yiqi.listsQueries.selectAllLists().executeAsList()
                        .firstOrNull { it._id == listId && it.deleted == 0L }?.name ?: "未分类",
                    fontSize = 15.sp,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                AttachAction(IcCamera, "拍照") { takePhoto() }
                AttachAction(IcImage, "图片") {
                    pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                AttachAction(Icons.Filled.PlayArrow, "视频") {
                    pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }
                AttachAction(IcMic, if (recording) "停止录音" else "录音", danger = recording) {
                    if (recording) stopRecording()
                    else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                    else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                }
                AttachAction(IcFile, "文件") { pickFile.launch(arrayOf("*/*")) }
            }
            attachments.forEach { a ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        when {
                            a.mime.startsWith("audio/") -> IcMic
                            a.mime.startsWith("video/") -> Icons.Filled.PlayArrow
                            else -> IcImage
                        },
                        null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(a.path, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { openAttachment(a) }) { Text(if (a.mime.startsWith("audio/")) "播放" else "查看") }
                    TextButton(onClick = {
                        app.db.yiqi.attachmentsQueries.deleteAttachment(a._id)
                        File(app.mediaDir, a.path).delete()
                        refreshAttachments(); onBump()
                    }) { Text("删除", color = Pal.danger) }
                }
            }
            staged.forEach { s ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        when {
                            s.mime.startsWith("audio/") -> IcMic
                            s.mime.startsWith("video/") -> Icons.Filled.PlayArrow
                            else -> IcImage
                        },
                        null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(s.name, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = {
                        File(app.mediaDir, s.name).delete()
                        staged = staged - s
                    }) { Text("删除", color = Pal.danger) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (existing != null) {
                    TextButton(onClick = {
                        if (recording) stopRecording()
                        app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), existing._id)
                        abandonStaged(); onBump(); onClose()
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
                            app.db.yiqi.notesQueries.insertNote(listId, title.trim(), body, null, now, now, newNoteUuid, now)
                            val newId = app.db.yiqi.notesQueries.selectNoteIdByUuid(newNoteUuid).executeAsOne()
                            staged.forEachIndexed { i, s ->
                                app.db.yiqi.attachmentsQueries.insertAttachment(newId, s.name, s.mime, File(app.mediaDir, s.name).length(), s.duration, i.toLong())
                            }
                        } else {
                            app.db.yiqi.notesQueries.updateNote(title.trim(), body, now, now, existing._id)
                            if (listId != existing.list_id) {
                                app.db.yiqi.notesQueries.setNoteList(listId, now, existing._id)
                            }
                        }
                        staged = emptyList()
                        onBump()
                    } else {
                        abandonStaged()
                    }
                    onClose()
                }) { Text("保存", color = Pal.accent) }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showListPick) {
        val noteLists = remember {
            app.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L && it.default_kind == 2L }
        }
        AlertDialog(
            onDismissRequest = { showListPick = false },
            title = { Text("清单") },
            text = {
                Column {
                    noteLists.forEach { l ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { listId = l._id; showListPick = false }
                                .padding(vertical = 10.dp),
                        ) {
                            RadioButton(listId == l._id, onClick = { listId = l._id; showListPick = false })
                            Text(l.name)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }
}