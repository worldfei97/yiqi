package io.github.wufei.yiqi.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import io.github.wufei.yiqi.core.ProjectActions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import org.json.JSONArray
import org.json.JSONObject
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.notes.Markdown
import io.github.wufei.yiqi.notes.NoteUtils
import io.github.wufei.yiqi.notes.MarkdownBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val RECORDINGS_PER_PAGE = 3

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
    val draft = remember(noteId) { EditorDraft(app, "note:" + (noteId ?: "new")) }
    val restored = draft.restored
    var title by remember(noteId) { mutableStateOf(restored?.optString("title") ?: existing?.title.orEmpty()) }
    var body by remember(noteId) { mutableStateOf(restored?.optString("body") ?: existing?.body.orEmpty()) }
    var bodyFormat by remember(noteId) { mutableStateOf(restored?.optString("bodyFormat") ?: existing?.body_format ?: Markdown.FORMAT) }
    var reading by rememberSaveable(noteId) { mutableStateOf(existing != null && existing.body_format == Markdown.FORMAT) }
    var pinned by remember(noteId) {
        mutableStateOf(restored?.takeIf { it.has("pinned") }?.optBoolean("pinned") ?: ((existing?.pin ?: 0L) != 0L))
    }
    fun aliveListId(id: Long): Long =
        if (app.db.yiqi.listsQueries.selectAllLists().executeAsList().any { it._id == id && it.deleted == 0L }) {
            id
        } else {
            app.unfiledListId()
        }
    var listId: Long by remember(noteId) {
        mutableStateOf(
            aliveListId(restored?.optLong("listId") ?: existing?.list_id ?: prefillListId ?: app.unfiledListId()),
        )
    }
    val originalListId = remember(noteId, dataVersion) {
        aliveListId(existing?.list_id ?: prefillListId ?: app.unfiledListId())
    }
    var toolsExpanded by rememberSaveable(noteId) { mutableStateOf(false) }
    var fullScreen by rememberSaveable(noteId) { mutableStateOf(false) }
    var showFind by rememberSaveable(noteId) { mutableStateOf(false) }
    var findQuery by rememberSaveable(noteId) { mutableStateOf("") }
    var findIndex by remember(noteId) { mutableStateOf(0) }
    var showListPick by remember { mutableStateOf(false) }
    var showProjectPick by remember { mutableStateOf(false) }
    var showNewList by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember(noteId) { mutableStateOf(false) }
    var recordHint by remember(noteId) { mutableStateOf("") }
    val aliveProjects = remember(dataVersion) {
        AndroidDataCache.getOrLoad(app.db, dataVersion).aliveProjects
    }
    val initialLinkedProjectIds = remember(noteId, dataVersion) {
        existing?.let { n ->
            AndroidDataCache.getOrLoad(app.db, dataVersion).linkedProjectsByNote[n._id].orEmpty().map { it._id }.toSet()
        } ?: emptySet()
    }
    var linkedProjectIds by remember(noteId) {
        mutableStateOf(
            restored?.optJSONArray("linkedProjectIds")?.let { values ->
                List(values.length()) { values.getLong(it) }.toSet()
            } ?: initialLinkedProjectIds,
        )
    }
    val titleFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }
    val findFocus = remember { FocusRequester() }
    LaunchedEffect(noteId) {
        if (noteId == null) {
            kotlinx.coroutines.delay(150)
            titleFocus.requestFocus()
        }
    }
    LaunchedEffect(showFind) {
        if (showFind) {
            kotlinx.coroutines.delay(50)
            runCatching { findFocus.requestFocus() }
        }
    }
    val originalAttachments = remember(noteId, dataVersion) {
        existing?.let { app.db.yiqi.attachmentsQueries.selectForNote(it._id).executeAsList() } ?: emptyList()
    }
    var removedIds by remember(noteId) {
        mutableStateOf(restored?.optJSONArray("removedIds")?.let { values ->
            List(values.length()) { values.getLong(it) }.toSet()
        } ?: emptySet())
    }
    val attachments = originalAttachments.filterNot { it._id in removedIds }
    var saveError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    val importScope = rememberCoroutineScope()
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordFile by remember { mutableStateOf<File?>(null) }
    var recordStart by remember { mutableStateOf(0L) }

    // 新建附件随草稿保留，保存时入库，明确放弃时清理暂存文件。
    var staged by remember(noteId) {
        mutableStateOf(
            restored?.optJSONArray("staged")?.let { values ->
                List(values.length()) {
                    val attachment = values.getJSONObject(it)
                    StagedFile(
                        attachment.getString("name"),
                        attachment.getString("mime"),
                        attachment.getLong("duration"),
                    )
                }.filter { File(app.mediaDir, it.name).isFile }
            } ?: emptyList(),
        )
    }
    val newNoteUuid = remember(noteId) { restored?.optString("uuid") ?: UUID.randomUUID().toString() }
    val playback = rememberAudioPlayback()

    fun removeSavedAttachment(attachment: Attachments) {
        if (playback.file == File(app.mediaDir, attachment.path)) playback.stop()
        removedIds = removedIds + attachment._id
        if (bodyFormat == Markdown.FORMAT) body = Markdown.removeAttachmentReferences(body, attachment.path)
    }

    fun removeStagedAttachment(attachment: StagedFile) {
        if (playback.file == File(app.mediaDir, attachment.name)) playback.stop()
        if (bodyFormat == Markdown.FORMAT) body = Markdown.removeAttachmentReferences(body, attachment.name)
        NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, listOf(attachment.name))
        staged = staged - attachment
    }

    fun startRecording() {
        val f = File(app.mediaDir, UUID.randomUUID().toString() + ".m4a")
        val r = if (android.os.Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else @Suppress("DEPRECATION") MediaRecorder()
        val started = runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
        }
        if (started.isFailure) {
            runCatching { r.release() }
            f.delete()
            recordHint = "无法开始录音，请稍后再试"
            return
        }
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
        staged = staged + StagedFile(f.name, "audio/mp4", dur)
    }

    var saving by remember { mutableStateOf(false) }
    fun saveNote() {
        if (saving) return
        if (recording) stopRecording()
        if (existing == null && title.isBlank() && body.isBlank() && staged.isEmpty()) return
        if (staged.any { !File(app.mediaDir, it.name).isFile }) {
            saveError = "部分附件已不可用，请移除后重新添加。"
            return
        }
        saving = true
        // 捕获本次保存快照，IO 线程计算 SHA-256 不阻塞主线程
        val stagedSnapshot = staged
        val removedSnapshot = removedIds
        val linkedSnapshot = linkedProjectIds
        val titleSnapshot = title.trim()
        val bodySnapshot = body
        val formatSnapshot = bodyFormat
        val listSnapshot = listId
        val pinnedSnapshot = pinned
        importScope.launch {
            try {
                val now = System.currentTimeMillis()
                val stagedShaByName = withContext(Dispatchers.IO) {
                    stagedSnapshot.associate { it.name to NoteUtils.sha256(File(app.mediaDir, it.name)) }
                }
                val result = runCatching {
                    val effectiveListId = aliveListId(listSnapshot)
                    app.db.yiqi.transaction {
                        val targetId = existing?._id
                            ?: app.db.yiqi.notesQueries.selectNoteIdByUuid(newNoteUuid).executeAsOneOrNull()
                            ?: run {
                                app.db.yiqi.notesQueries.insertNote(effectiveListId, titleSnapshot, bodySnapshot, null, now, now, newNoteUuid, now)
                                app.db.yiqi.notesQueries.selectNoteIdByUuid(newNoteUuid).executeAsOne()
                            }
                        app.db.yiqi.notesQueries.updateNote(titleSnapshot, bodySnapshot, now, now, targetId)
                        app.db.yiqi.notesQueries.setNoteFormat(formatSnapshot, now, targetId)
                        app.db.yiqi.notesQueries.setNoteList(effectiveListId, now, targetId)
                        app.db.yiqi.notesQueries.setNotePin(if (pinnedSnapshot) 1L else 0L, now, targetId)
                        val saved = app.db.yiqi.attachmentsQueries.selectForNote(targetId).executeAsList()
                        saved.filter { it._id in removedSnapshot }.forEach {
                            app.db.yiqi.attachmentsQueries.softDeleteAttachment(now, now, it._id)
                        }
                        val savedPaths = saved.filterNot { it._id in removedSnapshot }.mapTo(HashSet()) { it.path }
                        val nextSort = (saved.maxOfOrNull { it.sort } ?: -1L) + 1L
                        stagedSnapshot.filter { it.name !in savedPaths }.forEachIndexed { index, attachment ->
                            val file = File(app.mediaDir, attachment.name)
                            app.db.yiqi.attachmentsQueries.insertNoteAttachment(
                                note = targetId,
                                path = attachment.name,
                                mime = attachment.mime,
                                size = file.length(),
                                duration = attachment.duration,
                                sort = nextSort + index,
                                sha256 = stagedShaByName[attachment.name].orEmpty(),
                                uuid = UUID.randomUUID().toString(),
                                updated_at = now,
                            )
                        }
                        val currentLinks = app.db.yiqi.project_notesQueries.selectAliveProjectNotesForNote(targetId)
                            .executeAsList().map { it.project_id }.toSet()
                        (linkedSnapshot - currentLinks).forEach { pid ->
                            ProjectActions.linkNoteToProject(app.db, pid, targetId, now)
                        }
                        (currentLinks - linkedSnapshot).forEach { pid ->
                            ProjectActions.unlinkNoteFromProject(app.db, pid, targetId, now)
                        }
                    }
                }
                if (result.isFailure) {
                    saveError = "保存失败，编辑内容已保留，请重试。"
                    return@launch
                }
                staged = emptyList()
                draft.clear()
                onBump()
                onClose()
            } finally {
                saving = false
            }
        }
    }

    fun abandonStaged() {
        if (recording) stopRecording(save = false)
        NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, staged.map { it.name })
        staged = emptyList()
    }
    fun draftPayload() = JSONObject().put("title", title).put("body", body)
        .put("bodyFormat", bodyFormat).put("listId", listId).put("uuid", newNoteUuid)
        .put("pinned", pinned).put("removedIds", JSONArray(removedIds.toList()))
        .put("linkedProjectIds", JSONArray(linkedProjectIds.toList()))
        .put("staged", JSONArray().apply { staged.forEach {
            put(JSONObject().put("name", it.name).put("mime", it.mime).put("duration", it.duration))
        } })
    // 旋转或离开 Activity 时保留暂存附件，并将正在录制的片段收尾。
    val retainDraftOnDispose by rememberUpdatedState {
        if (recording) {
            stopRecording()
            draft.write(draftPayload())
        }
    }
    DisposableEffect(noteId) { onDispose { retainDraftOnDispose() } }

    // 切到后台时立即收尾录音并落草稿，避免 MediaRecorder 在后台继续占用麦克风。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) retainDraftOnDispose()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    /** 任意外部内容 → 复制进 mediaDir → 已有笔记直接入库，新建则进暂存。 */
    fun importUri(uri: android.net.Uri, mimeHint: String?) {
        if (importing) return
        importing = true
        importScope.launch {
            var destination: File? = null
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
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
                    destination = dst
                    val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选文件")
                    input.use { ins -> dst.outputStream().use { ins.copyTo(it) } }
                    StagedFile(name, mime, 0)
                }
            }
            outcome.onSuccess { staged = staged + it }
                .onFailure {
                    destination?.delete()
                    saveError = "导入附件失败：${it.message ?: "无法读取文件"}"
                }
            importing = false
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { importUri(it, null) }
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { importUri(it, null) }
    }

    // 拍照：先给相机一个 FileProvider 目标 Uri，成功后文件即为成片；取消则删空文件
    var cameraPath by rememberSaveable(noteId) { mutableStateOf<String?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraPath?.let(::File)
        cameraPath = null
        if (f != null) {
            if (ok && f.length() > 0) {
                staged = staged + StagedFile(f.name, "image/jpeg", 0)
            } else {
                f.delete()
            }
        }
    }

    fun takePhoto() {
        val f = File(app.mediaDir, UUID.randomUUID().toString() + ".jpg")
        cameraPath = f.absolutePath
        runCatching {
            takePicture.launch(FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", f))
        }.onFailure {
            cameraPath = null
            f.delete()
            saveError = "无法打开相机，请检查系统相机应用"
        }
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
        runCatching {
            val uri = FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", f)
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, a.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }.onFailure {
            android.widget.Toast.makeText(context, "没有可打开该附件的应用", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val selectedList = remember(listId, dataVersion) {
        app.db.yiqi.listsQueries.selectAllLists().executeAsList()
            .firstOrNull { it._id == listId && it.deleted == 0L }
    }
    val listName = selectedList?.takeIf { it.uuid != UNFILED_LIST_UUID }?.name ?: "无清单"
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
    val canSave = existing != null || title.isNotBlank() || body.isNotBlank() || attachments.isEmpty().not() || staged.isNotEmpty() || recording
    val hasDraft = title != existing?.title.orEmpty() || body != existing?.body.orEmpty() ||
        bodyFormat != (existing?.body_format ?: Markdown.FORMAT) ||
        (listId != originalListId) || linkedProjectIds != initialLinkedProjectIds ||
        staged.isNotEmpty() || recording ||
        removedIds.isNotEmpty() || pinned != ((existing?.pin ?: 0L) != 0L)
    val draftValue = draftPayload()
    SideEffect { draft.write(if (hasDraft) draftValue else null) }
    val currentHasDraft by rememberUpdatedState(hasDraft)
    var confirmExit by remember(noteId) { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { target ->
        if (target == SheetValue.Hidden && currentHasDraft) {
            confirmExit = true
            false
        } else true
    })
    val findMatches = remember(body, findQuery) {
        if (findQuery.isBlank()) emptyList()
        else buildList {
            var idx = 0
            while (idx <= body.length - findQuery.length) {
                val found = body.indexOf(findQuery, idx, ignoreCase = true)
                if (found < 0) break
                add(found)
                idx = found + findQuery.length
            }
        }
    }
    val safeFindIndex = if (findMatches.isEmpty()) 0 else findIndex.coerceIn(0, findMatches.lastIndex)

    val editorBodyContent: @Composable () -> Unit = {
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
        Column(
            Modifier.fillMaxWidth()
                .then(if (fullScreen) Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding() else Modifier)
                .padding(horizontal = 20.dp),
        ) {
            BackHandler {
                when {
                    showFind -> showFind = false
                    fullScreen -> fullScreen = false
                    currentHasDraft -> confirmExit = true
                    else -> onClose()
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = if (fullScreen) 8.dp else 0.dp)) {
                Box(Modifier.weight(1f)) {
                    EditorHeading(if (existing == null) "新建记事" else "编辑记事")
                }
                TextButton(onClick = { fullScreen = !fullScreen }) {
                    Text(if (fullScreen) "收起" else "全屏", fontSize = 13.sp)
                }
                if (!fullScreen) SheetPeekMascot(kind = ToyKind.CORAL)
            }
            if (showFind) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Search, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            BasicTextField(
                                value = findQuery,
                                onValueChange = { findQuery = it; findIndex = 0 },
                                singleLine = true,
                                modifier = Modifier.weight(1f).focusRequester(findFocus),
                                textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorationBox = { inner ->
                                    if (findQuery.isEmpty()) Text("查找正文…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    inner()
                                },
                            )
                            Text(
                                if (findMatches.isEmpty()) "0" else "${safeFindIndex + 1}/${findMatches.size}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            IconButton(
                                enabled = findMatches.isNotEmpty(),
                                onClick = {
                                    findIndex = if (safeFindIndex == 0) findMatches.lastIndex else safeFindIndex - 1
                                },
                                modifier = Modifier.size(30.dp),
                            ) { Icon(Icons.Filled.KeyboardArrowUp, "上一处", Modifier.size(18.dp)) }
                            IconButton(
                                enabled = findMatches.isNotEmpty(),
                                onClick = {
                                    findIndex = if (safeFindIndex >= findMatches.lastIndex) 0 else safeFindIndex + 1
                                },
                                modifier = Modifier.size(30.dp),
                            ) { Icon(Icons.Filled.KeyboardArrowDown, "下一处", Modifier.size(18.dp)) }
                            IconButton(onClick = { showFind = false }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Filled.Close, "关闭查找", Modifier.size(16.dp))
                            }
                        }
                        if (findMatches.isNotEmpty()) {
                            val start = findMatches[safeFindIndex]
                            val from = (start - 16).coerceAtLeast(0)
                            val to = (start + findQuery.length + 24).coerceAtMost(body.length)
                            val snippet = body.substring(from, to).replace('\n', ' ')
                            Text(
                                (if (from > 0) "…" else "") + snippet + (if (to < body.length) "…" else ""),
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
            if (restored != null) Text(
                "已恢复上次草稿", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Column(
                Modifier.weight(1f, fill = fullScreen)
                    .nestedScroll(consumeSheetScroll)
                    .verticalScroll(sheetScroll),
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (dark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Toy.inputFill,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    BasicTextField(
                        value = title,
                        onValueChange = { title = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
                        textStyle = TextStyle(
                            fontSize = 18.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            imeAction = if (reading && bodyFormat == Markdown.FORMAT) ImeAction.Done else ImeAction.Next,
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { if (!reading) runCatching { bodyFocus.requestFocus() } },
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                if (title.isEmpty()) {
                                    Text(
                                        "给这篇记事起个名字…",
                                        fontSize = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))
                if (reading && bodyFormat == Markdown.FORMAT) {
                    MarkdownBody(
                        source = body,
                        onToggleChecklist = { lineIdx ->
                            val nextBody = Markdown.toggleChecklistLine(body, lineIdx)
                            body = nextBody
                        },
                    ) { path ->
                        val index = savedImages.indexOfFirst { it.path == path }
                        if (index >= 0) {
                            NoteImageThumbnails(
                                listOf(File(app.mediaDir, path)),
                                onOpen = { imagePreview = index },
                            )
                        } else {
                            val stagedIndex = stagedImages.indexOfFirst { it.name == path }
                            if (stagedIndex >= 0) {
                                NoteImageThumbnails(
                                    listOf(File(app.mediaDir, path)),
                                    onOpen = { imagePreview = savedImages.size + stagedIndex },
                                )
                            } else Text("附件不可用 · $path")
                        }
                    }
                } else Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (dark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Toy.inputFill,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    BasicTextField(
                        value = body,
                        onValueChange = { body = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(bodyFocus),
                        textStyle = TextStyle(
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        minLines = if (fullScreen) 16 else 6,
                        maxLines = if (fullScreen) Int.MAX_VALUE else 12,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                if (body.isEmpty()) {
                                    Text(
                                        if (bodyFormat == Markdown.FORMAT) "用 Markdown 写点什么…" else "写点什么…",
                                        fontSize = 15.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NoteToolPill(
                        label = "格式与更多操作",
                        active = toolsExpanded,
                        icon = Icons.Filled.Edit,
                    ) { toolsExpanded = !toolsExpanded }
                    // Markdown 阅读/编辑切换常驻在操作行，不再藏进折叠区
                    if (bodyFormat == Markdown.FORMAT) {
                        MarkdownReadingPill(reading = reading) { reading = !reading }
                    }
                    NoteToolPill(
                        label = "查找",
                        active = showFind,
                        icon = Icons.Filled.Search,
                    ) { showFind = !showFind }
                }
                if (toolsExpanded) {
                    if (bodyFormat == Markdown.FORMAT) MarkdownQuickBar(
                        reading = reading,
                        onSetReading = { reading = it },
                        onInsertSnippet = { snippet ->
                            body += snippet
                            reading = false
                        },
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    ) {
                        TextButton(
                            onClick = {
                                if (bodyFormat == Markdown.FORMAT) {
                                    bodyFormat = Markdown.PLAIN_FORMAT
                                    reading = false
                                } else {
                                    bodyFormat = Markdown.FORMAT
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                if (bodyFormat == Markdown.FORMAT) "Markdown · 切纯文本" else "纯文本 · 转 Markdown",
                                fontSize = 13.sp,
                            )
                        }
                        if (existing != null) {
                            TextButton(
                                onClick = {
                                    pinned = !pinned
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Icon(
                                    IcPushPin,
                                    null,
                                    Modifier.size(14.dp),
                                    tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(if (pinned) "已置顶" else "置顶", fontSize = 13.sp)
                            }
                        }
                        TextButton(
                            enabled = title.isNotBlank() || body.isNotBlank(),
                            onClick = { showExportDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(Icons.Filled.Share, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("导出 .md", fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                // 清单行放进低层圆角卡片（同待办/习惯编辑器）；「小房子 + 清单名 + 矢量箭头」整体右对齐
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                            .clickable { showListPick = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text("清单", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                listIcon(selectedList?.icon ?: 0L), null, Modifier.size(16.dp),
                                tint = selectedList?.let { Pal.paint(Color(it.color.toInt()), dark) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                listName, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "选择清单", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (aliveProjects.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .clickable { showProjectPick = true }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Text("关联项目", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val linkedNames = aliveProjects.filter { it._id in linkedProjectIds }.joinToString("、") { it.title }
                            Text(
                                linkedNames.ifBlank { "未关联" },
                                fontSize = 14.sp,
                                color = if (linkedNames.isBlank()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                modifier = Modifier.weight(1f).padding(start = 12.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "关联项目", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AttachAction(IcCamera, "拍照", fill = Toy.sunny, ink = Toy.sunnyDeep, modifier = Modifier.weight(1f)) { takePhoto() }
                    AttachAction(IcImage, "图片", fill = Toy.mint, ink = Toy.mintDeep, modifier = Modifier.weight(1f)) {
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    AttachAction(Icons.Filled.PlayArrow, "视频", fill = Toy.lavender, ink = Toy.lavenderDeep, modifier = Modifier.weight(1f)) {
                        pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                    AttachAction(
                        IcMic,
                        if (recording) "停止录音" else "录音",
                        fill = Toy.sky,
                        ink = Toy.skyDeep,
                        danger = recording,
                        modifier = Modifier.weight(1f),
                    ) {
                        playback.stop()
                        recordHint = ""
                        if (recording) stopRecording()
                        else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                        else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                if (recordHint.isNotBlank() && !recording) {
                    Text(
                        recordHint,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    )
                }
                if (recording) NoteRecordingBanner(recording, recordStart)
                NoteAttachmentsSection(
                    mediaDir = app.mediaDir,
                    imageFiles = imageFiles,
                    savedVideos = savedVideos,
                    stagedVideos = stagedVideos,
                    recordings = recordings,
                    displayedRecordingPage = displayedRecordingPage,
                    lastRecordingPage = lastRecordingPage,
                    otherSaved = attachments.filterNot {
                        it.mime.startsWith("image/") || it.mime.startsWith("audio/") || it.mime.startsWith("video/")
                    },
                    otherStaged = staged.filterNot {
                        it.mime.startsWith("image/") || it.mime.startsWith("audio/") || it.mime.startsWith("video/")
                    },
                    playback = playback,
                    onOpenImage = { imagePreview = it },
                    onOpenVideo = { playback.stop(); videoPreview = it },
                    onRequestDeleteRecording = { recordingToDelete = it },
                    onChangeRecordingPage = { playback.stop(); recordingPage = it },
                    onOpenSavedAttachment = ::openAttachment,
                    onDeleteSavedAttachment = ::removeSavedAttachment,
                    onDeleteStagedAttachment = ::removeStagedAttachment,
                )
            }
            HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 8.dp))
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (existing != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                ToySavePill(enabled = canSave, onClick = ::saveNote)
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (fullScreen) {
        Dialog(
            onDismissRequest = {
                when {
                    showFind -> showFind = false
                    fullScreen -> fullScreen = false
                    currentHasDraft -> confirmExit = true
                    else -> onClose()
                }
            },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            DialogSystemBars(darkBackground = dark)
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                editorBodyContent()
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = {
                if (currentHasDraft) confirmExit = true else onClose()
            },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            dragHandle = { ToySheetDragHandle() },
        ) {
            editorBodyContent()
        }
    }

    if (showProjectPick) {
        AlertDialog(
            onDismissRequest = { showProjectPick = false },
            title = { Text("关联项目") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    aliveProjects.forEach { p ->
                        val checked = p._id in linkedProjectIds
                        val pc = Pal.paint(Color(p.color.toInt()), dark)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    linkedProjectIds = if (checked) linkedProjectIds - p._id else linkedProjectIds + p._id
                                }
                                .padding(vertical = 4.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Spacer(Modifier.width(6.dp))
                            Box(Modifier.size(10.dp).background(pc, CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(p.title, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { ToyDialogConfirm { showProjectPick = false } },
        )
    }

    saveError?.let { message ->
        AlertDialog(
            onDismissRequest = { saveError = null },
            title = { Text("暂时无法保存") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { saveError = null }) { Text("继续编辑") } },
        )
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除记事") },
            text = { Text("删掉「${existing.title.ifBlank { "这篇记事" }}」？可在回收站恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    if (recording) stopRecording()
                    app.db.yiqi.notesQueries.softDeleteNote(System.currentTimeMillis(), System.currentTimeMillis(), existing._id)
                    abandonStaged(); draft.clear(); onBump(); onClose()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }

    if (confirmExit) DraftExitDialog(
        onKeep = {
            if (recording) stopRecording()
            draft.write(draftPayload())
            onClose()
        },
        onDiscard = { abandonStaged(); draft.clear(); onClose() },
        onContinue = { confirmExit = false },
    )

    videoPreview?.let { file ->
        val savedTarget = savedVideos.firstOrNull { File(app.mediaDir, it.path) == file }
        val stagedTarget = stagedVideos.firstOrNull { File(app.mediaDir, it.name) == file }
        NoteVideoViewer(
            file = file,
            onDelete = if (savedTarget != null || stagedTarget != null) {
                {
                    if (savedTarget != null) {
                        removeSavedAttachment(savedTarget)
                    } else if (stagedTarget != null) {
                        removeStagedAttachment(stagedTarget)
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
                        removeSavedAttachment(savedRecordings[index])
                    } else {
                        removeStagedAttachment(stagedRecordings[index - savedRecordings.size])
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
                    removeSavedAttachment(savedImages[it])
                } else {
                    removeStagedAttachment(stagedImages[it - savedImages.size])
                }
            },
            onClose = { imagePreview = null },
        )
    }

    if (showListPick) {
        val noteLists = remember(dataVersion) {
            app.db.yiqi.listsQueries.selectAllLists().executeAsList()
                .filter { it.deleted == 0L && it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
        }
        NoteListPickerDialog(
            noteLists = noteLists,
            selectedId = listId,
            dark = dark,
            unfiledOptionId = app.unfiledListId(),
            unfiledOptionLabel = "无清单（仅全部记事）",
            onSelect = { listId = it; showListPick = false },
            onCreateNew = { showListPick = false; showNewList = true },
            onDismiss = { showListPick = false },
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
    if (showExportDialog) {
        NoteExportDialog(title = title, body = body, onDismiss = { showExportDialog = false })
    }
}


/** 格式工具的轻量胶囊：替换默认占行的折叠条。 */
@Composable
private fun NoteToolPill(
    label: String,
    active: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val interaction = remember { MutableInteractionSource() }
    val tint = toyTint(ToyKind.SKY)
    val fg = if (active) tint.content else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .bouncyPress(interaction, pressedScale = 0.93f)
            .clip(shape)
            .background(if (active) tint.fill else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .then(if (active) Modifier.border(1.dp, tint.border, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Icon(icon, null, Modifier.size(15.dp), tint = fg)
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = fg)
    }
}