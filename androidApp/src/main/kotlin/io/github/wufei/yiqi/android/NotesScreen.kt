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
import kotlinx.datetime.number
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
    val dissolve = LocalDissolveController.current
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
                shape = androidx.compose.foundation.shape.CircleShape,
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
                    shape = RoundedCornerShape(24.dp),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    ),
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
                        YiqiMascot(mood = MascotMood.IDLE, size = 88.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("长期保留的信息放在这里", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text("支持图文、录音和视频附件", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            val commit = {
                                app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), n._id)
                                onBump()
                            }
                            if (dissolve != null) dissolve.trigger("note-${n._id}", DissolvePreset.SHATTER, commit) else commit()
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

internal fun orderedMediaAttachments(attachments: List<Attachments>, mimePrefix: String): List<Attachments> =
    attachments.filter { it.mime.startsWith(mimePrefix) }
        .sortedWith(compareBy<Attachments> { it.sort }.thenBy { it._id })

internal fun App.deleteNoteAttachment(attachment: Attachments) {
    db.yiqi.attachmentsQueries.deleteAttachment(attachment._id)
    File(mediaDir, attachment.path).delete()
}

/** 滑动删除记事：确认后软删进回收站。 */
@Composable
private fun DeleteNoteDialog(n: Notes, onBump: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val dissolve = LocalDissolveController.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除记事") },
        text = { Text("删掉这条记事？可在回收站恢复。") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val commit = {
                    app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), n._id)
                    onBump()
                }
                if (dissolve != null) dissolve.trigger("note-${n._id}", DissolvePreset.SHATTER, commit) else commit()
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
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false // 不真正滑走：确认删除后由数据刷新移除，取消则弹回
    })
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp),
        backgroundContent = {
            if (LocalDissolveController.current?.isHidden("note-${n._id}") != true) {
                Box(
                    Modifier.fillMaxSize().background(Pal.danger, RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 24.dp), tint = Color.White)
                }
            }
        },
    ) {
        Card(
            modifier = Modifier.fillMaxWidth()
                .dissolvable("note-${n._id}")
                .clip(RoundedCornerShape(20.dp))
                .combinedClickable(onClick = onOpen, onLongClick = onLongDelete),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (n.title.isNotBlank()) Text(
                    n.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                )
                if (n.title.isNotBlank() && n.body.isNotBlank()) Spacer(Modifier.height(4.dp))
                if (n.body.isNotBlank()) Text(
                    if (n.body_format == io.github.wufei.yiqi.notes.Markdown.FORMAT) io.github.wufei.yiqi.notes.Markdown.plainText(n.body) else n.body, style = MaterialTheme.typography.bodyMedium,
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
    return "${d.month.number}-${d.day}"
}

/** 新建暂存的附件：文件已落盘 mediaDir，待保存时随笔记入库。 */
internal data class StagedFile(val name: String, val mime: String, val duration: Long)

/** 编辑器附件动作：图标 + 小字标签，与卡片附件芯片同一套图标语言。 */
@Composable
internal fun AttachAction(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
