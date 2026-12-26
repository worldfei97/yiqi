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
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.luminance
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
import io.github.wufei.yiqi.notes.NoteUtils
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
    onOpenGlobalSearch: () -> Unit,
    onOpenProject: (Long) -> Unit = {},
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
    var sortMode by remember { mutableStateOf(app.prefs.getString("note_sort", NoteUtils.SORT_UPDATED) ?: NoteUtils.SORT_UPDATED) }
    var gridMode by remember { mutableStateOf(app.prefs.getBoolean("note_grid_mode", false)) }
    var showSortMenu by remember { mutableStateOf(false) }
    val snapshot = remember(dataVersion) { AndroidDataCache.getOrLoad(app.db, dataVersion) }
    val linkedProjectsByNote = snapshot.linkedProjectsByNote
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    // 记事 tab 只呈现已归清单的记事，按置顶优先 + 所选排序规则排列
    val notes = remember(snapshot, listId, sortMode) {
        val raw = snapshot.aliveNotes
            .filter { it.list_id != null && (listId == null || it.list_id == listId) }
        NoteUtils.sortNotes(raw, sortMode)
    }
    val atts = remember(dataVersion) {
        app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            .filter { it.deleted == 0L && it.note != null }
            .groupBy { it.note!! }
    }
    var deleteFor by remember { mutableStateOf<Notes?>(null) }
    var menuFor by remember { mutableStateOf<Notes?>(null) }
    var exportFor by remember { mutableStateOf<Notes?>(null) }
    var imagePreview by remember(listId) { mutableStateOf<Pair<Long, Int>?>(null) }
    var videoPreview by remember(listId) { mutableStateOf<Pair<Long, File>?>(null) }
    Scaffold(
        // 与待办页同构：外层 Scaffold 已消费系统栏 inset，这里置零避免 FAB 被导航条 inset 抬高
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            ToyFab(
                container = Toy.macaronCoral,
                content = Toy.macaronCoralDeep,
                description = "新建记事",
            ) { openNote(-1L) }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "打开导航抽屉") }
                },
                title = { Text(listName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    Box {
                        val sortShort = when (sortMode) {
                            NoteUtils.SORT_CREATED -> "创建"
                            NoteUtils.SORT_TITLE -> "标题"
                            else -> "更新"
                        }
                        if (notes.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                    .clickable { showSortMenu = true }
                                    .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            ) {
                                Text(
                                    "排序·$sortShort",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Icon(
                                    Icons.Filled.KeyboardArrowDown,
                                    null,
                                    Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                            listOf(
                                NoteUtils.SORT_UPDATED to "按更新时间",
                                NoteUtils.SORT_CREATED to "按创建时间",
                                NoteUtils.SORT_TITLE to "按标题",
                            ).forEach { (k, label) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (sortMode == k) "✓ $label" else label,
                                            fontWeight = if (sortMode == k) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        sortMode = k
                                        app.prefs.edit().putString("note_sort", k).apply()
                                        showSortMenu = false
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = {
                        gridMode = !gridMode
                        app.prefs.edit().putBoolean("note_grid_mode", gridMode).apply()
                    }) {
                        Icon(
                            if (gridMode) Icons.AutoMirrored.Filled.List else IcGrid,
                            if (gridMode) "单列视图" else "双列视图",
                        )
                    }
                    IconButton(onClick = onOpenGlobalSearch) {
                        Icon(Icons.Filled.Search, "全局搜索")
                    }
                },
            )
            if (notes.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                        NoteMascot(size = 104.dp)
                        Spacer(Modifier.height(12.dp))
                        Text("长期保留的信息放在这里", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text("支持图文、录音和视频附件", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        Text("点右下角 + 新建第一篇记事", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else if (gridMode) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 84.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalItemSpacing = 8.dp,
                ) {
                    items(notes.size, key = { "note-g-${notes[it]._id}" }) { i ->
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
                            linkedProjects = linkedProjectsByNote[n._id].orEmpty(),
                            dark = dark,
                            compact = true,
                            onOpenProject = onOpenProject,
                            onOpenVideo = {
                                playback.stop()
                                videoPreview = n._id to it
                            },
                            onOpenImage = { imagePreview = n._id to it },
                            onOpen = { openNote(n._id) },
                            onDelete = { deleteFor = n },
                            onLongMenu = { menuFor = n },
                        )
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
                        linkedProjects = linkedProjectsByNote[n._id].orEmpty(),
                        dark = dark,
                        compact = false,
                        onOpenProject = onOpenProject,
                        onOpenVideo = {
                            playback.stop()
                            videoPreview = n._id to it
                        },
                        onOpenImage = { imagePreview = n._id to it },
                        onOpen = { openNote(n._id) },
                        onDelete = { deleteFor = n },
                        onLongMenu = { menuFor = n },
                    )
                }
            }
            }
        }
    }

    menuFor?.let { n ->
        val pinned = n.pin != 0L
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(n.title.ifBlank { "记事操作" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable {
                                menuFor = null
                                val nextPin = if (pinned) 0L else 1L
                                app.db.yiqi.notesQueries.setNotePin(nextPin, System.currentTimeMillis(), n._id)
                                onBump()
                            }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    ) {
                        Icon(IcPushPin, null, Modifier.size(20.dp), tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text(if (pinned) "取消置顶" else "置顶记事", fontSize = 15.sp)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable {
                                menuFor = null
                                exportFor = n
                            }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    ) {
                        Icon(Icons.Filled.Share, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text("导出为 .md 文件", fontSize = 15.sp)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable {
                                menuFor = null
                                deleteFor = n
                            }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    ) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(12.dp))
                        Text("删除记事", fontSize = 15.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { menuFor = null }) { Text("取消") } },
        )
    }
    exportFor?.let { n ->
        NoteExportDialog(title = n.title, body = n.body, onDismiss = { exportFor = null })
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
    val now = System.currentTimeMillis()
    db.yiqi.attachmentsQueries.softDeleteAttachment(now, now, attachment._id)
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
            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 记事卡片：标题/正文摘要 + 附件元信息；卡片左滑露出删除区（滑到底弹确认框），点卡片进编辑，长按快捷删除。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteCard(
    n: Notes,
    meta: List<Pair<ImageVector, Int>>,
    images: List<File>,
    recordings: List<Attachments>,
    playback: AudioPlayback,
    videos: List<Attachments>,
    linkedProjects: List<io.github.wufei.yiqi.db.Projects> = emptyList(),
    dark: Boolean = false,
    compact: Boolean = false,
    onOpenProject: (Long) -> Unit = {},
    onOpenVideo: (File) -> Unit,
    onOpenImage: (Int) -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onLongMenu: () -> Unit,
) {
    val isPinned = n.pin != 0L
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
        enableDismissFromEndToStart = !compact,
        modifier = if (compact) Modifier else Modifier.padding(horizontal = 16.dp, vertical = 5.dp),
        backgroundContent = {
            if (LocalDissolveController.current?.isHidden("note-${n._id}") != true) {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error, RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 24.dp), tint = MaterialTheme.colorScheme.onError)
                }
            }
        },
    ) {
        Card(
            modifier = Modifier.fillMaxWidth()
                .dissolvable("note-${n._id}")
                .toyShadow(RoundedCornerShape(20.dp), 2.dp)
                .clip(RoundedCornerShape(20.dp))
                .combinedClickable(onClick = onOpen, onLongClick = onLongMenu),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = if (isPinned) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (isPinned) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Icon(IcPushPin, "已置顶", modifier = Modifier.size(11.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(3.dp))
                        Text("置顶", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (n.title.isNotBlank()) Text(
                    n.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                )
                if (n.title.isNotBlank() && n.body.isNotBlank()) Spacer(Modifier.height(4.dp))
                if (n.body.isNotBlank()) Text(
                    if (n.body_format == io.github.wufei.yiqi.notes.Markdown.FORMAT) io.github.wufei.yiqi.notes.Markdown.plainText(n.body) else n.body, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
                NoteChecklistBadge(body = n.body, bodyFormat = n.body_format)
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
                if (linkedProjects.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 6.dp),
                    ) {
                        linkedProjects.forEach { p ->
                            val pc = Pal.paint(Color(p.color.toInt()), dark)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(pc.copy(alpha = if (dark) 0.24f else 0.14f))
                                    .clickable { onOpenProject(p._id) }
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Box(Modifier.size(6.dp).background(pc, CircleShape))
                                Spacer(Modifier.width(4.dp))
                                Text(p.title, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = pc, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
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

/** 编辑器附件动作：糖果色底托 + 图标与小字标签，与四个域的空状态色板呼应。 */
@Composable
internal fun AttachAction(
    icon: ImageVector,
    label: String,
    fill: Color,
    ink: Color,
    danger: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val shape = RoundedCornerShape(16.dp)
    val bg = when {
        danger -> MaterialTheme.colorScheme.errorContainer.copy(alpha = if (dark) 0.32f else 0.85f)
        dark -> fill.copy(alpha = 0.20f)
        else -> fill.copy(alpha = 0.7f)
    }
    val fg = when {
        danger -> MaterialTheme.colorScheme.error
        dark -> fill
        else -> ink
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.heightIn(min = 56.dp).clip(shape)
            .background(bg)
            .then(
                if (dark && !danger) Modifier.border(1.dp, fill.copy(alpha = 0.45f), shape)
                else Modifier,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Icon(
            icon,
            null,
            Modifier.size(22.dp),
            tint = fg,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
