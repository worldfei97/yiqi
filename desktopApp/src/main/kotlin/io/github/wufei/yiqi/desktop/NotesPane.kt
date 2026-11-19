package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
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
import androidx.compose.ui.window.Dialog
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/** 记事页：宽屏自适应双列卡片 + 右键菜单 + 分层媒体展示 + 编辑器 Ctrl+V 粘贴截图/文件。 */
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
    val dissolve = LocalDissolveController.current
    val listId = listKey.removePrefix("note:").toLongOrNull()
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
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
    var deletingNote by remember { mutableStateOf<Notes?>(null) }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val twoColumns = maxWidth >= 900.dp
        val maxContentWidth = if (twoColumns) 1200.dp else 920.dp

        Column(Modifier.widthIn(max = maxContentWidth).fillMaxSize().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("${notes.size}", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.weight(1f))
                DesktopSearchBox(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = "搜索记事 (Ctrl+F)",
                    focusRequester = searchFocus,
                    modifier = Modifier.width(220.dp),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onEdit(-1L) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建记事")
                }
            }
            Spacer(Modifier.height(14.dp))

            if (filtered.isEmpty()) {
                EmptyMascotState(
                    text = if (searchQuery.isNotBlank()) "没有匹配的记事" else "长期保留的信息放在这里",
                )
            } else if (twoColumns) {
                val rows = remember(filtered) { filtered.chunked(2) }
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(rows.size, key = { "nr-${rows[it].first()._id}" }) { r ->
                        val pair = rows[r]
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            pair.forEach { n ->
                                DesktopNoteCard(
                                    modifier = Modifier.weight(1f),
                                    dark = dark,
                                    note = n,
                                    attachments = attsByNote[n._id].orEmpty(),
                                    showListBadge = listId == null,
                                    belongList = n.list_id?.let { listById[it] },
                                    allNoteLists = lists,
                                    onEdit = { onEdit(n._id) },
                                    onMoveToList = { targetId ->
                                        db.yiqi.notesQueries.setNoteList(targetId, System.currentTimeMillis(), n._id)
                                        DesktopApp.bump()
                                    },
                                    onDelete = { deletingNote = n },
                                    onDeleteAttachment = { att ->
                                        db.yiqi.attachmentsQueries.deleteAttachment(att._id)
                                        runCatching { DesktopApp.mediaDir.resolve(att.path).delete() }
                                        DesktopApp.bump()
                                    },
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(filtered.size, key = { "n-${filtered[it]._id}" }) { i ->
                        val n = filtered[i]
                        DesktopNoteCard(
                            modifier = Modifier.fillMaxWidth(),
                            dark = dark,
                            note = n,
                            attachments = attsByNote[n._id].orEmpty(),
                            showListBadge = listId == null,
                            belongList = n.list_id?.let { listById[it] },
                            allNoteLists = lists,
                            onEdit = { onEdit(n._id) },
                            onMoveToList = { targetId ->
                                db.yiqi.notesQueries.setNoteList(targetId, System.currentTimeMillis(), n._id)
                                DesktopApp.bump()
                            },
                            onDelete = { deletingNote = n },
                            onDeleteAttachment = { att ->
                                db.yiqi.attachmentsQueries.deleteAttachment(att._id)
                                runCatching { DesktopApp.mediaDir.resolve(att.path).delete() }
                                DesktopApp.bump()
                            },
                        )
                    }
                }
            }
        }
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
                        DesktopApp.bump()
                    }
                    if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { deletingNote = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun DesktopNoteCard(
    modifier: Modifier,
    dark: Boolean,
    note: Notes,
    attachments: List<Attachments>,
    showListBadge: Boolean,
    belongList: Lists?,
    allNoteLists: List<Lists>,
    onEdit: () -> Unit,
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
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = if (hovered) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else Pal.softCardBorder(MaterialTheme.colorScheme),
        ) {
            Column(
                Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (showListBadge && belongList != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Icon(
                                listIcon(belongList.icon), null,
                                modifier = Modifier.size(12.dp),
                                tint = Pal.paint(Color(belongList.color.toInt()), dark),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(belongList.name, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    if (mediaMeta.isNotEmpty()) {
                        Text(
                            mediaMeta,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${dateHead(note.updated)} ${timeOf(note.updated)}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Delete, "删除", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                    }
                }

                if (note.title.isNotBlank()) {
                    Text(
                        note.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (note.body.isNotBlank()) {
                    Text(
                        note.body,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (attachments.isNotEmpty()) {
                    NoteMediaBlock(
                        attachments = attachments,
                        compact = true,
                        onDeleteInViewer = onDeleteAttachment,
                    )
                }
            }
        }

        DesktopContextMenu(expanded = menuOpen, offset = menuOffset, onDismissRequest = { menuOpen = false }) {
            DesktopMenuItem("编辑记事", Icons.Filled.Edit) { menuOpen = false; onEdit() }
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

@Composable
fun NoteEditorDialog(noteId: Long?, defaultListId: Long? = null, onClose: () -> Unit) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    val version = DesktopApp.dataVersion.value
    val existing = remember(noteId) {
        noteId?.let { db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { n -> n._id == it } }
    }
    val noteLists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var body by remember(existing) { mutableStateOf(existing?.body ?: "") }
    var selectedListId by remember(existing, defaultListId) {
        mutableStateOf(existing?.list_id ?: defaultListId ?: DesktopApp.unfiledListId())
    }
    var attachments by remember(existing) {
        mutableStateOf(existing?.let { db.yiqi.attachmentsQueries.selectForNote(it._id).executeAsList() } ?: emptyList())
    }
    val pendingMedia = remember(noteId) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var savedFlag by remember(noteId) { mutableStateOf(false) }
    var showListMenu by remember { mutableStateOf(false) }
    var showInlineNewList by remember { mutableStateOf(false) }
    var pasteHint by remember { mutableStateOf("") }

    DisposableEffect(noteId) {
        onDispose {
            if (!savedFlag && existing == null) {
                pendingMedia.value.forEach { (path, _) ->
                    runCatching { DesktopApp.mediaDir.resolve(path).delete() }
                }
            }
        }
    }

    fun appendImportedMedia(items: List<Triple<String, String, Long>>) {
        if (items.isEmpty()) return
        if (existing != null) {
            var sortIdx = attachments.size.toLong()
            items.forEach { (name, mime, len) ->
                db.yiqi.attachmentsQueries.insertAttachment(existing._id, name, mime, len, 0L, sortIdx++)
            }
            attachments = db.yiqi.attachmentsQueries.selectForNote(existing._id).executeAsList()
            DesktopApp.bump()
        } else {
            pendingMedia.value = pendingMedia.value + items.map { it.first to it.second }
        }
    }

    fun pickFiles(dialogTitle: String, filter: FileNameExtensionFilter?) {
        scope.launch(Dispatchers.Swing) {
            val chooser = JFileChooser().apply {
                this.dialogTitle = dialogTitle
                isMultiSelectionEnabled = true
                if (filter != null) fileFilter = filter
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val selectedFiles: List<File> = chooser.selectedFiles.takeIf { it.isNotEmpty() }?.toList()
                    ?: listOfNotNull(chooser.selectedFile)
                val imported = withContext(Dispatchers.IO) {
                    selectedFiles.filter { it.isFile }.map { f ->
                        val (name, mime) = DesktopApp.importMediaFile(f)
                        Triple(name, mime, f.length())
                    }
                }
                appendImportedMedia(imported)
            }
        }
    }

    fun pasteMediaFromClipboard() {
        scope.launch(Dispatchers.Swing) {
            val imported = withContext(Dispatchers.IO) { WindowsMedia.importClipboardMedia() }
            if (imported.isNotEmpty()) {
                appendImportedMedia(imported)
                pasteHint = "已从剪贴板粘贴 ${imported.size} 个附件"
            }
        }
    }

    val doSave = {
        val now = System.currentTimeMillis()
        if (title.isNotBlank() || body.isNotBlank() || pendingMedia.value.isNotEmpty() || attachments.isNotEmpty()) {
            savedFlag = true
            if (existing == null) {
                val noteUuid = UUID.randomUUID().toString()
                db.yiqi.transaction {
                    db.yiqi.notesQueries.insertNote(selectedListId, title.trim(), body, null, now, now, noteUuid, now)
                    if (pendingMedia.value.isNotEmpty()) {
                        val newId = db.yiqi.notesQueries.selectNoteIdByUuid(noteUuid).executeAsOne()
                        pendingMedia.value.forEachIndexed { idx, (path, mime) ->
                            val size = DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L
                            db.yiqi.attachmentsQueries.insertAttachment(newId, path, mime, size, 0L, idx.toLong())
                        }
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
    }

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed) {
                    when (ev.key) {
                        Key.Enter -> {
                            doSave()
                            true
                        }
                        Key.V -> {
                            if (WindowsMedia.hasClipboardMedia()) {
                                pasteMediaFromClipboard()
                                true
                            } else false
                        }
                        else -> false
                    }
                } else false
            },
        ) {
            Column(Modifier.width(640.dp).heightIn(max = 740.dp).padding(22.dp)) {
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

                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        textStyle = LocalTextStyle.current.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("标题", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, lineHeight = 22.sp),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("写下正文内容…（Ctrl+V 可直接粘贴截图/文件，Ctrl+Enter 保存）") },
                        minLines = 7,
                    )

                    val pendingAsAttachments = remember(pendingMedia.value) {
                        pendingMedia.value.mapIndexed { idx, (path, mime) ->
                            Attachments(
                                _id = -(idx + 1L),
                                note = -1L,
                                path = path,
                                mime = mime,
                                size = DesktopApp.mediaDir.resolve(path).takeIf { it.isFile }?.length() ?: 0L,
                                duration = 0L,
                                sort = idx.toLong(),
                                uuid = null,
                                updated_at = 0L,
                            )
                        }
                    }
                    val allDisplayed = attachments + pendingAsAttachments
                    if (allDisplayed.isNotEmpty()) {
                        Text(
                            "附件（${mediaSummaryLabel(allDisplayed)} · 点击图片多图预览，点击视频播放，点 × 删除）",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        NoteMediaBlock(
                            attachments = allDisplayed,
                            compact = false,
                            onRemove = { att ->
                                if (att._id > 0L) {
                                    db.yiqi.attachmentsQueries.deleteAttachment(att._id)
                                    runCatching { DesktopApp.mediaDir.resolve(att.path).delete() }
                                    attachments = attachments.filterNot { it._id == att._id }
                                    DesktopApp.bump()
                                } else {
                                    runCatching { DesktopApp.mediaDir.resolve(att.path).delete() }
                                    pendingMedia.value = pendingMedia.value.filterNot { it.first == att.path }
                                }
                            },
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                pickFiles("选择图片（可多选）", FileNameExtensionFilter("图片文件 (*.png, *.jpg, *.webp, *.gif)", "png", "jpg", "jpeg", "webp", "gif", "bmp"))
                            },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Filled.Add, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("图片", fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                pickFiles("选择视频（可多选）", FileNameExtensionFilter("视频文件 (*.mp4, *.mkv, *.mov, *.avi, *.wmv)", "mp4", "mkv", "mov", "avi", "wmv", "webm"))
                            },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("视频", fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = { pickFiles("选择文件（可多选）", null) },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Filled.Add, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("文件", fontSize = 13.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            pasteHint.ifBlank { "支持 Ctrl+V 粘贴截图/文件" },
                            fontSize = 11.sp,
                            color = if (pasteHint.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 10.dp))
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
                    Button(onClick = doSave) { Text("保存") }
                }
            }
        }
    }

    if (showInlineNewList) {
        NewListDialog(
            onCreated = { newListId -> selectedListId = newListId },
            onDone = { showInlineNewList = false },
        )
    }
}
