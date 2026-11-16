package io.github.wufei.yiqi.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Notes
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

private const val RECORDINGS_PER_PAGE = 3

/** 记事页：卡片列表（含附件元信息）+ 标题即时搜索 + 编辑（标题/正文/媒体附件/清单），Keep 式。 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(
    listId: Long?,
    listName: String,
    dataVersion: Int,
    drawerState: DrawerState,
    onBump: () -> Unit,
    onEdit: (Long) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val playback = rememberAudioPlayback()
    LaunchedEffect(listId) { playback.stop() }

    fun openNote(id: Long) {
        playback.stop()
        onEdit(id)
    }
    var searchOpen by remember(listId) { mutableStateOf(false) }
    var query by remember(listId) { mutableStateOf("") }
    // 记事 tab 只呈现已归清单的记事（未归类记事属于想法域，不在这里出现）
    val allNotes = remember(dataVersion, listId) {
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
    // 左滑删除的确认对象；与想法页同构：滑到底弹确认框，软删进回收站
    var deleteFor by remember { mutableStateOf<Notes?>(null) }
    var imagePreview by remember(listId) { mutableStateOf<Pair<Long, Int>?>(null) }
    var videoPreview by remember(listId) { mutableStateOf<Pair<Long, File>?>(null) }
    Scaffold(
        // 与待办页同构：外层 Scaffold 已消费系统栏 inset，这里置零避免 FAB 被导航条 inset 抬高
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { openNote(-1L) },
                shape = RoundedCornerShape(16.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) { Icon(Icons.Filled.Add, "新建记事") }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "打开导航抽屉") }
                },
                title = { Text(if (searchOpen) "搜索" else listName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) query = "" }) {
                        Icon(if (searchOpen) Icons.Filled.Close else Icons.Filled.Search, "搜索")
                    }
                },
            )
            if (searchOpen) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp),
                    placeholder = { Text("输入关键词开始搜索") }, singleLine = true,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "清空搜索") }
                        }
                    },
                )
            }
            if (notes.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(IcNote, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        Spacer(Modifier.height(10.dp))
                        Text("长期保留的信息放在这里", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 84.dp)) {
                items(notes.size, key = { "note-${notes[it]._id}" }) { i ->
                    val n = notes[i]
                    val attachments = atts[n._id].orEmpty()
                    val images = remember(attachments) {
                        orderedMediaAttachments(attachments, "image/").map { File(app.mediaDir, it.path) }
                    }
                    val recordings = remember(attachments) { orderedMediaAttachments(attachments, "audio/") }
                    val videos = remember(attachments) { orderedMediaAttachments(attachments, "video/") }
                    NoteCard(
                        n,
                        meta = mediaCounts(attachments),
                        images = images,
                        recordings = recordings,
                        playback = playback,
                        videos = videos,
                        onOpenVideo = {
                            playback.stop()
                            videoPreview = n._id to it
                        },
                        onOpenImage = { imagePreview = n._id to it },
                        onOpen = { openNote(n._id) },
                        onDelete = { deleteFor = n },
                        onLongDelete = {
                            playback.stop()
                            app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), n._id)
                            onBump()
                        },
                    )
                }
            }
            }
        }
    }

    deleteFor?.let { DeleteNoteDialog(it, onBump = { playback.stop(); onBump() }, onDismiss = { deleteFor = null }) }
    videoPreview?.let { (noteId, file) ->
        val videoAttachment = remember(atts, noteId, file) {
            orderedMediaAttachments(atts[noteId].orEmpty(), "video/").firstOrNull { File(app.mediaDir, it.path) == file }
        }
        NoteVideoViewer(
            file = file,
            onDelete = videoAttachment?.let { target ->
                {
                    app.deleteNoteAttachment(target)
                    videoPreview = null
                    onBump()
                }
            },
        ) { videoPreview = null }
    }
    imagePreview?.let { (noteId, index) ->
        val images = remember(atts, noteId) { orderedMediaAttachments(atts[noteId].orEmpty(), "image/") }
        NoteImageViewer(
            files = images.map { File(app.mediaDir, it.path) },
            initialImage = index,
            onDelete = {
                app.deleteNoteAttachment(images[it])
                if (images.size == 1) imagePreview = null
                onBump()
            },
            onClose = { imagePreview = null },
        )
    }
}

private fun orderedMediaAttachments(attachments: List<Attachments>, mimePrefix: String): List<Attachments> =
    attachments.filter { it.mime.startsWith(mimePrefix) }
        .sortedWith(compareBy<Attachments> { it.sort }.thenBy { it._id })

private fun App.deleteNoteAttachment(attachment: Attachments) {
    db.yiqi.attachmentsQueries.deleteAttachment(attachment._id)
    File(mediaDir, attachment.path).delete()
}

/** 滑动删除记事：确认后软删进回收站。 */
@Composable
private fun DeleteNoteDialog(n: Notes, onBump: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除记事") },
        text = { Text("删掉这条记事？可在回收站恢复。") },
        confirmButton = {
            TextButton(onClick = {
                app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), n._id)
                onBump(); onDismiss()
            }) { Text("删除", color = Pal.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 记事卡片：标题/正文摘要 + 附件元信息；卡片左滑露出删除区（滑到底弹确认框），点卡片进编辑，长按快捷删除。 */
@Composable
private fun NoteCard(
    n: Notes,
    meta: List<Pair<ImageVector, Int>>,
    images: List<File>,
    recordings: List<Attachments>,
    playback: AudioPlayback,
    videos: List<Attachments>,
    onOpenVideo: (File) -> Unit,
    onOpenImage: (Int) -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onLongDelete: () -> Unit,
) {
    // SwipeToDismissBox 的 confirmValueChange 只在创建时捕获一次，读最新回调防数据刷新后拿到陈旧条目
    val currentOnDelete by rememberUpdatedState(onDelete)
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false // 不真正滑走：确认删除后由数据刷新移除，取消则弹回
    })
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp),
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(Pal.danger, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 24.dp), tint = Color.White)
            }
        },
    ) {
        Card(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(onClick = onOpen, onLongClick = onLongDelete),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (n.title.isNotBlank()) Text(
                    n.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                )
                if (n.title.isNotBlank() && n.body.isNotBlank()) Spacer(Modifier.height(4.dp))
                if (n.body.isNotBlank()) Text(
                    n.body, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
                if (images.isNotEmpty()) {
                    NoteImageThumbnails(
                        images, onOpenImage,
                        modifier = Modifier.padding(top = if (n.title.isNotBlank() || n.body.isNotBlank()) 8.dp else 0.dp),
                    )
                }
                videos.firstOrNull()?.let { video ->
                    val file = File(LocalContext.current.app.mediaDir, video.path)
                    NoteVideoPoster(
                        file, videos.size,
                        onPlay = { onOpenVideo(file) },
                        modifier = Modifier.padding(top = if (images.isNotEmpty() || n.title.isNotBlank() || n.body.isNotBlank()) 8.dp else 0.dp),
                    )
                }
                if (recordings.isNotEmpty()) {
                    val mediaDir = LocalContext.current.app.mediaDir
                    Column(
                        Modifier.padding(top = if (videos.isNotEmpty() || images.isNotEmpty() || n.title.isNotBlank() || n.body.isNotBlank()) 8.dp else 0.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        recordings.take(RECORDINGS_PER_PAGE).forEach { recording ->
                            AudioPlaybackRow(File(mediaDir, recording.path), recording.duration, playback)
                        }
                        if (recordings.size > RECORDINGS_PER_PAGE) {
                            Text(
                                "还有 ${recordings.size - RECORDINGS_PER_PAGE} 段录音",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp))
                                    .clickable(onClick = onOpen)
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    meta.forEach { (ic, count) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(ic, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(4.dp))
                            Text("$count", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(noteDate(n.updated), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 卡片附件元信息：图片、视频、录音和普通文件的图标与数量。 */
private fun mediaCounts(list: List<Attachments>): List<Pair<ImageVector, Int>> = buildList {
    val img = list.count { it.mime.startsWith("image/") }
    val vid = list.count { it.mime.startsWith("video/") }
    val aud = list.count { it.mime.startsWith("audio/") }
    val files = list.count { !it.mime.startsWith("image/") && !it.mime.startsWith("video/") && !it.mime.startsWith("audio/") }
    if (img > 0) add(IcImage to img)
    if (vid > 0) add(Icons.Filled.PlayArrow to vid)
    if (aud > 0) add(IcMic to aud)
    if (files > 0) add(IcFile to files)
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
        modifier = Modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NoteEditorSheet(
    noteId: Long?,
    prefillListId: Long?,
    dark: Boolean = false,
    dataVersion: Int,
    onBump: () -> Unit,
    onClose: () -> Unit,
) {
    val app = LocalContext.current.app
    val context = LocalContext.current
    val existing = remember(noteId, dataVersion) {
        noteId?.let { app.db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var body by remember(existing) { mutableStateOf(existing?.body ?: "") }
    // 清单归属：新建默认未分类（记事域入口）；想法转记事时同样落到这里，保存即离开想法域
    var listId: Long by remember(existing) { mutableStateOf(existing?.list_id ?: prefillListId ?: app.unfiledListId()) }
    var showListPick by remember { mutableStateOf(false) }
    var showNewList by remember { mutableStateOf(false) }
    var recordHint by remember(noteId) { mutableStateOf("") }
    val titleFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }
    LaunchedEffect(noteId) {
        if (noteId == null) {
            kotlinx.coroutines.delay(150)
            titleFocus.requestFocus()
        }
    }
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
    val playback = rememberAudioPlayback()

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

    fun stopRecording(save: Boolean = true) {
        val activeRecorder = recorder
        val stopped = activeRecorder != null && runCatching { activeRecorder.stop() }.isSuccess
        activeRecorder?.release()
        val f = recordFile
        val dur = System.currentTimeMillis() - recordStart
        recorder = null
        recordFile = null
        recording = false
        if (!save || !stopped || f == null || f.length() == 0L) {
            f?.delete()
            return
        }
        if (existing != null) {
            app.db.yiqi.attachmentsQueries.insertAttachment(existing._id, f.name, "audio/mp4", f.length(), dur, attachments.size.toLong())
            refreshAttachments()
            onBump()
        } else {
            staged = staged + StagedFile(f.name, "audio/mp4", dur)
        }
    }

    fun saveNote() {
        if (recording) stopRecording()
        if (title.isBlank() && body.isBlank() && attachments.isEmpty() && staged.isEmpty()) return
        val now = System.currentTimeMillis()
        app.db.yiqi.transaction {
            if (existing != null) {
                app.db.yiqi.notesQueries.updateNote(title.trim(), body, now, now, existing._id)
                if (listId != existing.list_id) {
                    app.db.yiqi.notesQueries.setNoteList(listId, now, existing._id)
                }
            } else {
                app.db.yiqi.notesQueries.insertNote(listId, title.trim(), body, null, now, now, newNoteUuid, now)
                val newId = app.db.yiqi.notesQueries.selectNoteIdByUuid(newNoteUuid).executeAsOne()
                staged.forEachIndexed { i, attachment ->
                    val file = File(app.mediaDir, attachment.name)
                    app.db.yiqi.attachmentsQueries.insertAttachment(newId, attachment.name, attachment.mime, file.length(), attachment.duration, i.toLong())
                }
            }
        }
        staged = emptyList()
        onBump()
        onClose()
    }

    fun abandonStaged() {
        if (recording) stopRecording(save = false)
        staged.forEach { File(app.mediaDir, it.name).delete() }
        staged = emptyList()
    }
    DisposableEffect(noteId) { onDispose { abandonStaged() } }

    /** 任意外部内容 → 复制进 mediaDir → 已有笔记直接入库，新建则进暂存。 */
    fun importUri(uri: android.net.Uri, mimeHint: String?) {
        val mime = mimeHint ?: context.contentResolver.getType(uri) ?: "application/octet-stream"
        val fallbackExt = when {
            mime.startsWith("image/") -> ".jpg"
            mime.startsWith("video/") -> ".mp4"
            mime.startsWith("audio/") -> ".m4a"
            mime == "application/pdf" -> ".pdf"
            mime.startsWith("text/") -> ".txt"
            else -> ".bin"
        }
        val rawName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.let { File(it).name }?.replace(Regex("[\\\\/:*?\"<>|]"), "_")?.trim()
        val candidate = when {
            rawName.isNullOrBlank() -> UUID.randomUUID().toString() + fallbackExt
            rawName.contains('.') -> rawName
            else -> rawName + fallbackExt
        }
        val name = uniqueMediaName(app.mediaDir, candidate)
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
        if (granted) {
            recordHint = ""
            startRecording()
        } else {
            recordHint = "需要麦克风权限才能录音"
        }
    }

    fun openAttachment(a: Attachments) {
        val f = File(app.mediaDir, a.path)
        if (!f.isFile) return
        val uri = FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", f)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, a.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    val selectedList = remember(listId, dataVersion) {
        app.db.yiqi.listsQueries.selectAllLists().executeAsList()
            .firstOrNull { it._id == listId && it.deleted == 0L }
    }
    val listName = selectedList?.name ?: "未分类"
    val savedImages = remember(attachments) { orderedMediaAttachments(attachments, "image/") }
    val stagedImages = remember(staged) { staged.filter { it.mime.startsWith("image/") } }
    val imageFiles = remember(savedImages, stagedImages) {
        savedImages.map { File(app.mediaDir, it.path) } + stagedImages.map { File(app.mediaDir, it.name) }
    }
    var imagePreview by remember(noteId) { mutableStateOf<Int?>(null) }
    var videoPreview by remember(noteId) { mutableStateOf<File?>(null) }
    val savedVideos = remember(attachments) { orderedMediaAttachments(attachments, "video/") }
    val stagedVideos = remember(staged) { staged.filter { it.mime.startsWith("video/") } }
    val savedRecordings = remember(attachments) { orderedMediaAttachments(attachments, "audio/") }
    val stagedRecordings = remember(staged) { staged.filter { it.mime.startsWith("audio/") } }
    val recordings = remember(savedRecordings, stagedRecordings) {
        savedRecordings.map { File(app.mediaDir, it.path) to it.duration } +
            stagedRecordings.map { File(app.mediaDir, it.name) to it.duration }
    }
    val lastRecordingPage = (recordings.size - 1).coerceAtLeast(0) / RECORDINGS_PER_PAGE
    var recordingPage by remember(noteId) { mutableStateOf(0) }
    val displayedRecordingPage = recordingPage.coerceAtMost(lastRecordingPage)
    var recordingToDelete by remember(noteId) { mutableStateOf<Int?>(null) }
    val canSave = title.isNotBlank() || body.isNotBlank() || attachments.isNotEmpty() || staged.isNotEmpty() || recording
    val hasDraft = title != existing?.title.orEmpty() || body != existing?.body.orEmpty() ||
        (existing != null && listId != existing.list_id) || staged.isNotEmpty() || recording
    val currentHasDraft by rememberUpdatedState(hasDraft)
    var confirmExit by remember(noteId) { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { target ->
        if (target == SheetValue.Hidden && currentHasDraft) {
            confirmExit = true
            false
        } else true
    })
    ModalBottomSheet(
        onDismissRequest = {
            if (hasDraft) confirmExit = true else onClose()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        val sheetScroll = rememberScrollState()
        val consumeSheetScroll = remember {
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                    Offset(0f, available.y)
                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                    Velocity(0f, available.y)
            }
        }
        // 仅在新增附件后滚到底部，打开已有长记事时不主动滚动以免与手势冲突
        var prevAttachmentCount by remember(noteId) { mutableStateOf(staged.size + attachments.size) }
        LaunchedEffect(staged.size, attachments.size) {
            val total = staged.size + attachments.size
            if (total > prevAttachmentCount) {
                kotlinx.coroutines.delay(200)
                sheetScroll.animateScrollTo(sheetScroll.maxValue)
            }
            prevAttachmentCount = total
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            EditorHeading(if (existing == null) "新建记事" else "编辑记事")
            Column(
                Modifier.weight(1f, fill = false)
                    .nestedScroll(consumeSheetScroll)
                    .verticalScroll(sheetScroll),
            ) {
                OutlinedTextField(
                    title, { title = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
                    shape = RoundedCornerShape(12.dp),
                    label = { Text("标题") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { bodyFocus.requestFocus() }),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    body, { body = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(bodyFocus),
                    shape = RoundedCornerShape(12.dp),
                    label = { Text("正文") },
                    minLines = 4,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable { showListPick = true }
                        .padding(vertical = 12.dp, horizontal = 2.dp),
                ) {
                    Text("清单", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Icon(
                        listIcon(selectedList?.icon ?: 0L), null, Modifier.size(16.dp),
                        tint = selectedList?.let { Pal.paint(Color(it.color.toInt()), dark) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(listName, fontSize = 15.sp)
                    Spacer(Modifier.width(4.dp))
                    Text("›", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AttachAction(IcCamera, "拍照") { takePhoto() }
                    AttachAction(IcImage, "图片") {
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    AttachAction(Icons.Filled.PlayArrow, "视频") {
                        pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                    AttachAction(IcMic, if (recording) "停止录音" else "录音", danger = recording) {
                        playback.stop()
                        recordHint = ""
                        if (recording) stopRecording()
                        else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                        else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    AttachAction(IcFile, "文件") { pickFile.launch(arrayOf("*/*")) }
                }
                if (recordHint.isNotBlank() && !recording) {
                    Text(
                        recordHint,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    )
                }
                if (recording) {
                    var elapsedSec by remember { mutableStateOf(0L) }
                    LaunchedEffect(recordStart) {
                        while (recording) {
                            elapsedSec = ((System.currentTimeMillis() - recordStart) / 1000).coerceAtLeast(0L)
                            kotlinx.coroutines.delay(250)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 10.dp).fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.error, androidx.compose.foundation.shape.CircleShape))
                        Text(
                            "正在录音  %d:%02d".format(elapsedSec / 60, elapsedSec % 60),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Text("点击「停止录音」保存", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f))
                    }
                }
                NoteImageThumbnails(imageFiles, onOpen = { imagePreview = it }, modifier = Modifier.padding(top = 8.dp))
                savedVideos.forEach { a ->
                    val file = File(app.mediaDir, a.path)
                    NoteVideoPoster(
                        file, 1,
                        onPlay = {
                            playback.stop()
                            videoPreview = file
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                stagedVideos.forEach { s ->
                    val file = File(app.mediaDir, s.name)
                    NoteVideoPoster(
                        file, 1,
                        onPlay = {
                            playback.stop()
                            videoPreview = file
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (recordings.isNotEmpty()) {
                    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val first = displayedRecordingPage * RECORDINGS_PER_PAGE
                        recordings.drop(first).take(RECORDINGS_PER_PAGE).forEachIndexed { offset, (file, duration) ->
                            AudioPlaybackRow(file, duration, playback) {
                                IconButton(
                                    onClick = { recordingToDelete = first + offset },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Filled.Delete, "删除录音", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (lastRecordingPage > 0) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(onClick = {
                                    playback.stop()
                                    recordingPage = displayedRecordingPage - 1
                                }, enabled = displayedRecordingPage > 0) { Text("上一组") }
                                Text(
                                    "${displayedRecordingPage + 1} / ${lastRecordingPage + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                TextButton(onClick = {
                                    playback.stop()
                                    recordingPage = displayedRecordingPage + 1
                                }, enabled = displayedRecordingPage < lastRecordingPage) { Text("下一组") }
                            }
                        }
                    }
                }
                attachments.filterNot { it.mime.startsWith("image/") || it.mime.startsWith("audio/") || it.mime.startsWith("video/") }.forEach { a ->
                    Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(start = 12.dp, end = 4.dp),
                    ) {
                        Icon(
                            if (a.mime.startsWith("video/")) Icons.Filled.PlayArrow else IcFile,
                            null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(a.path, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        TextButton(onClick = {
                            if (a.mime.startsWith("video/")) {
                                playback.stop()
                                videoPreview = File(app.mediaDir, a.path)
                            } else {
                                openAttachment(a)
                            }
                        }) { Text("查看") }
                        TextButton(onClick = {
                            app.deleteNoteAttachment(a)
                            refreshAttachments(); onBump()
                        }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
                staged.filterNot { it.mime.startsWith("image/") || it.mime.startsWith("audio/") || it.mime.startsWith("video/") }.forEach { s ->
                    Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(start = 12.dp, end = 4.dp),
                    ) {
                        Icon(
                            if (s.mime.startsWith("video/")) Icons.Filled.PlayArrow else IcFile,
                            null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(s.name, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (s.mime.startsWith("video/")) {
                            TextButton(onClick = {
                                playback.stop()
                                videoPreview = File(app.mediaDir, s.name)
                            }) { Text("查看") }
                        }
                        TextButton(onClick = {
                            File(app.mediaDir, s.name).delete()
                            staged = staged - s
                        }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 8.dp))
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (existing != null) {
                    TextButton(onClick = {
                        if (recording) stopRecording()
                        app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), existing._id)
                        abandonStaged(); onBump(); onClose()
                    }) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(enabled = canSave, onClick = ::saveNote) { Text("保存") }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("保存这次编辑？") },
        confirmButton = {
            TextButton(enabled = canSave, onClick = { confirmExit = false; saveNote() }) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmExit = false }) { Text("继续编辑") }
                TextButton(onClick = { abandonStaged(); onClose() }) { Text("放弃", color = MaterialTheme.colorScheme.error) }
            }
        },
    )

    videoPreview?.let { file ->
        val savedTarget = savedVideos.firstOrNull { File(app.mediaDir, it.path) == file }
        val stagedTarget = stagedVideos.firstOrNull { File(app.mediaDir, it.name) == file }
        NoteVideoViewer(
            file = file,
            onDelete = if (savedTarget != null || stagedTarget != null) {
                {
                    if (savedTarget != null) {
                        app.deleteNoteAttachment(savedTarget)
                        refreshAttachments()
                        onBump()
                    } else if (stagedTarget != null) {
                        file.delete()
                        staged = staged - stagedTarget
                    }
                    videoPreview = null
                }
            } else null,
        ) { videoPreview = null }
    }

    recordingToDelete?.let { index ->
        AlertDialog(
            onDismissRequest = { recordingToDelete = null },
            title = { Text("删除这段录音？") },
            confirmButton = {
                TextButton(onClick = {
                    recordingToDelete = null
                    val file = recordings.getOrNull(index)?.first ?: return@TextButton
                    if (playback.file == file) playback.stop()
                    if (index < savedRecordings.size) {
                        app.deleteNoteAttachment(savedRecordings[index])
                        refreshAttachments()
                        onBump()
                    } else {
                        file.delete()
                        staged = staged - stagedRecordings[index - savedRecordings.size]
                    }
                    val remainingLastPage = (recordings.size - 2).coerceAtLeast(0) / RECORDINGS_PER_PAGE
                    recordingPage = displayedRecordingPage.coerceAtMost(remainingLastPage)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { recordingToDelete = null }) { Text("取消") } },
        )
    }

    imagePreview?.let { index ->
        NoteImageViewer(
            files = imageFiles,
            initialImage = index,
            onDelete = {
                if (imageFiles.size == 1) imagePreview = null
                if (it < savedImages.size) {
                    app.deleteNoteAttachment(savedImages[it])
                    refreshAttachments()
                    onBump()
                } else {
                    val image = stagedImages[it - savedImages.size]
                    File(app.mediaDir, image.name).delete()
                    staged = staged - image
                }
            },
            onClose = { imagePreview = null },
        )
    }

    if (showListPick) {
        val noteLists = remember(dataVersion) {
            app.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L && it.default_kind == 2L }
        }
        AlertDialog(
            onDismissRequest = { showListPick = false },
            title = { Text("清单") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    noteLists.forEach { l ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .clickable { listId = l._id; showListPick = false }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                        ) {
                            RadioButton(listId == l._id, onClick = { listId = l._id; showListPick = false })
                            Spacer(Modifier.width(4.dp))
                            Icon(listIcon(l.icon), null, Modifier.size(18.dp), tint = Pal.paint(Color(l.color.toInt()), dark))
                            Spacer(Modifier.width(10.dp))
                            Text(l.name, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showListPick = false; showNewList = true }) { Text("+ 新建清单") }
            },
            dismissButton = {
                TextButton(onClick = { showListPick = false }) { Text("取消") }
            },
        )
    }
    if (showNewList) {
        NewListDialog(
            dark = dark,
            onCreated = { id ->
                listId = id
                onBump()
                showNewList = false
            },
            onDismiss = { showNewList = false },
        )
    }
}

private fun uniqueMediaName(dir: File, name: String): String {
    if (!File(dir, name).exists()) return name
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var i = 1
    while (true) {
        val candidate = "$base ($i)$ext"
        if (!File(dir, candidate).exists()) return candidate
        i++
    }
}
