@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.wufei.yiqi.core.PickerDate
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Ideas
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.MarkdownEditorLogic
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import java.io.File
import java.util.UUID

/**
 * 想法页（Stage F 独立 `ideas` 表 + `attachments.idea`）：
 * 支持快速文字、按住说话录音、图片捕获；支持编辑与「转待办 / 转习惯 / 归入记事」三向流转。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeasScreen(
    dark: Boolean,
    dataVersion: Int,
    drawerState: DrawerState,
    focusSignal: Int,
    openIdeaId: Long? = null,
    onConsumedOpenIdea: () -> Unit = {},
    onConvertToHabit: (ideaId: Long, prefillTitle: String, prefillDescription: String) -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onBump: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()

    val attsByIdea = remember(dataVersion) {
        app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            .filter { it.deleted == 0L && it.idea != null }
            .groupBy { it.idea!! }
    }
    val ideas = remember(dataVersion) {
        app.db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
    }

    val ideaListState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(ideas.firstOrNull()?._id) {
        if (ideas.isNotEmpty()) ideaListState.scrollToItem(0)
    }

    var deleteFor by remember { mutableStateOf<Ideas?>(null) }
    var editIdeaId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editIdeaFor = editIdeaId?.let { id -> ideas.firstOrNull { it._id == id } }
    var convertTaskIdea by remember { mutableStateOf<Ideas?>(null) }
    var pendingDropTask by remember { mutableStateOf<Pair<Ideas, Long>?>(null) }
    var pendingDropHabit by remember { mutableStateOf<Ideas?>(null) }
    var archiveIdeaFor by remember { mutableStateOf<Ideas?>(null) }
    var showNewListForArchive by remember { mutableStateOf(false) }
    var imagePreview by remember { mutableStateOf<Pair<Long, Int>?>(null) }

    LaunchedEffect(openIdeaId, dataVersion) {
        if (openIdeaId != null) {
            val found = app.db.yiqi.ideasQueries.selectIdeaById(openIdeaId).executeAsOneOrNull()
                ?.takeIf { it.deleted == 0L }
            if (found != null) editIdeaId = found._id
            onConsumedOpenIdea()
        }
    }

    val playback = rememberAudioPlayback()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "打开导航抽屉") }
                },
                title = { Text("想法", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    IconButton(onClick = onOpenGlobalSearch) {
                        Icon(Icons.Filled.Search, "全局搜索")
                    }
                },
            )
            if (ideas.isEmpty()) {
                var cloudHappy by rememberSaveable { mutableStateOf(false) }
                var cloudTap by remember { mutableStateOf(0) }
                var bubbleText by remember { mutableStateOf<String?>(null) }
                val cloudHaptic = LocalHapticFeedback.current
                LaunchedEffect(bubbleText) {
                    if (bubbleText != null) {
                        delay(4200)
                        bubbleText = null
                    }
                }
                val cloudInteraction = remember { MutableInteractionSource() }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                        // 气泡位固定预留，出现/消失时小云朵不跳动
                        Box(Modifier.height(46.dp), contentAlignment = Alignment.BottomCenter) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                AnimatedVisibility(
                                    visible = bubbleText != null,
                                    enter = fadeIn(tween(if (Pal.dynamicMotion) 180 else 0)) + scaleIn(initialScale = 0.82f),
                                    exit = fadeOut(tween(if (Pal.dynamicMotion) 150 else 0)) + scaleOut(targetScale = 0.86f),
                                ) {
                                    CloudBubble(bubbleText.orEmpty())
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .size(116.dp)
                                .squashBounce(cloudTap)
                                .bouncyPress(cloudInteraction)
                                .semantics { contentDescription = "摸摸小云朵" }
                                .clickable(
                                    interactionSource = cloudInteraction,
                                    indication = null,
                                ) {
                                    cloudHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    cloudHappy = !cloudHappy
                                    cloudTap++
                                    bubbleText = Toy.cloudLines.filter { it != bubbleText }.random()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            YiqiMascot(
                                mood = if (cloudHappy) MascotMood.HAPPY else MascotMood.IDLE,
                                size = 104.dp,
                            )
                            SparkleBurst(burst = cloudTap, modifier = Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            if (cloudHappy) "嘿嘿，被摸头啦" else "意有所栖，行有所归",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "点我摸摸头 · 写句话、发张图或按住说",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f), ideaListState, contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp)) {
                    items(ideas.size, key = { "idea-${ideas[it]._id}" }) { i ->
                        val idea = ideas[i]
                        val attachments = attsByIdea[idea._id].orEmpty()
                        IdeaCard(
                            idea = idea,
                            attachments = attachments,
                            playback = playback,
                            onOpen = {
                                playback.stop()
                                editIdeaId = idea._id
                            },
                            onOpenImage = { idx ->
                                playback.stop()
                                imagePreview = idea._id to idx
                            },
                            onConvertToTask = {
                                playback.stop()
                                convertTaskIdea = idea
                            },
                            onConvertToHabit = {
                                playback.stop()
                                if (attsByIdea[idea._id].orEmpty().isNotEmpty()) {
                                    // 习惯域不承载附件：先确认再进编辑器，避免附件被无声丢弃
                                    pendingDropHabit = idea
                                } else {
                                    val (t, d) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.content, "")
                                    onConvertToHabit(idea._id, t, d)
                                }
                            },
                            onArchiveToNote = {
                                playback.stop()
                                archiveIdeaFor = idea
                            },
                            onDelete = { deleteFor = idea },
                        )
                    }
                }
            }
            CaptureBar(focusSignal, onStartVoice = { playback.stop() }, onBump = onBump)
            Spacer(Modifier.height(8.dp))
        }
    }

    deleteFor?.let { target ->
        DeleteIdeaDialog(
            idea = target,
            onBump = {
                playback.stop()
                onBump()
            },
            onDismiss = { deleteFor = null },
        )
    }

    editIdeaFor?.let { idea ->
        EditIdeaDialog(idea, onBump = onBump, onDismiss = { editIdeaId = null })
    }

    convertTaskIdea?.let { idea ->
        val state = rememberDatePickerState(
            initialSelectedDateMillis = PickerDate.localMillisToUtcPickerMillis(System.currentTimeMillis()),
        )
        DatePickerDialog(
            onDismissRequest = { convertTaskIdea = null },
            confirmButton = {
                TextButton(onClick = {
                    val picked = state.selectedDateMillis ?: PickerDate.localMillisToUtcPickerMillis(System.currentTimeMillis())
                    val ld = java.time.Instant.ofEpochMilli(picked).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                    val date = LocalDate(ld.year, ld.monthValue, ld.dayOfMonth)
                    val nowDt = Ui.local(System.currentTimeMillis())
                    val hour = if (date == nowDt.date && nowDt.hour >= 9) (nowDt.hour + 1).coerceAtMost(23) else 9
                    val dueMillis = date.atTime(hour, 0).toInstant(Ui.zone).toEpochMilliseconds()
                    convertTaskIdea = null
                    if (IdeaActions.canConvertIdeaToTask(app.db, idea._id)) {
                        IdeaActions.convertIdeaToTask(
                            db = app.db,
                            ideaId = idea._id,
                            dueMillis = dueMillis,
                            allowDropAttachments = false,
                            nowMillis = System.currentTimeMillis(),
                        )
                        Reminders.rescheduleAll(app)
                        onBump()
                        scope.launch { snackbar.showSnackbar("已转为待办") }
                    } else {
                        pendingDropTask = idea to dueMillis
                    }
                }) { Text("转为待办") }
            },
            dismissButton = { TextButton(onClick = { convertTaskIdea = null }) { Text("取消") } },
        ) { DatePicker(state) }
    }

    pendingDropTask?.let { (idea, dueMillis) ->
        AlertDialog(
            onDismissRequest = { pendingDropTask = null },
            title = { Text("附件将被移除") },
            text = { Text("该想法带有图片或语音附件，待办不支持保留多媒体附件；若需完整保留，请选择「归入记事」。是否仍继续转为待办？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDropTask = null
                    IdeaActions.convertIdeaToTask(
                        db = app.db,
                        ideaId = idea._id,
                        dueMillis = dueMillis,
                        allowDropAttachments = true,
                        nowMillis = System.currentTimeMillis(),
                    )
                    Reminders.rescheduleAll(app)
                    onBump()
                    scope.launch { snackbar.showSnackbar("已转为待办 · 附件已移除") }
                }) { Text("继续转待办", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDropTask = null }) { Text("取消") } },
        )
    }

    pendingDropHabit?.let { idea ->
        AlertDialog(
            onDismissRequest = { pendingDropHabit = null },
            title = { Text("附件将被移除") },
            text = { Text("该想法带有图片或语音附件，转习惯不会保留附件；若需完整保留，请选择「归入记事」。是否仍继续转为习惯？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDropHabit = null
                    val (t, d) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.content, "")
                    onConvertToHabit(idea._id, t, d)
                }) { Text("继续转习惯", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDropHabit = null }) { Text("取消") } },
        )
    }

    archiveIdeaFor?.let { idea ->
        val noteLists = remember(dataVersion) {
            app.db.yiqi.listsQueries.selectAllLists().executeAsList()
                .filter { it.deleted == 0L && it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
        }
        val defaultListId = remember(dataVersion) { app.unfiledListId() }
        NoteListPickerDialog(
            noteLists = noteLists,
            selectedId = defaultListId,
            dark = dark,
            unfiledOptionId = defaultListId,
            unfiledOptionLabel = "全部记事（不指定清单）",
            onSelect = { targetListId ->
                archiveIdeaFor = null
                IdeaActions.archiveIdeaToNote(
                    db = app.db,
                    ideaId = idea._id,
                    targetListId = targetListId,
                    nowMillis = System.currentTimeMillis(),
                )
                onBump()
                scope.launch { snackbar.showSnackbar("已归入记事") }
            },
            onCreateNew = { showNewListForArchive = true },
            onDismiss = { archiveIdeaFor = null },
        )
    }

    if (showNewListForArchive && archiveIdeaFor != null) {
        val targetIdea = archiveIdeaFor!!
        NewListDialog(
            dark = dark,
            onCreated = { newListId ->
                showNewListForArchive = false
                archiveIdeaFor = null
                IdeaActions.archiveIdeaToNote(
                    db = app.db,
                    ideaId = targetIdea._id,
                    targetListId = newListId,
                    nowMillis = System.currentTimeMillis(),
                )
                onBump()
                scope.launch { snackbar.showSnackbar("已归入记事 · 新建清单") }
            },
            onDismiss = { showNewListForArchive = false },
        )
    }

    imagePreview?.let { (ideaId, index) ->
        val images = remember(attsByIdea, ideaId) { orderedMediaAttachments(attsByIdea[ideaId].orEmpty(), "image/") }
        NoteImageViewer(
            files = images.map { File(app.mediaDir, it.path) },
            initialImage = index,
            onDelete = { idx ->
                val target = images[idx]
                val now = System.currentTimeMillis()
                app.db.yiqi.attachmentsQueries.softDeleteDetachedAttachment(now, now, target._id)
                if (images.size == 1) imagePreview = null
                onBump()
            },
            onClose = { imagePreview = null },
        )
    }
}

private val StagedFileListSaver = listSaver<List<StagedFile>, String>(
    save = { list -> list.flatMap { listOf(it.name, it.mime, it.duration.toString()) } },
    restore = { values ->
        values.chunked(3).mapNotNull { chunk ->
            if (chunk.size == 3) StagedFile(chunk[0], chunk[1], chunk[2].toLongOrNull() ?: 0L) else null
        }
    },
)

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

/** 常驻捕获条：支持文本、图片与按住说话录音，统一写入 `ideas` 表。 */
@Composable
private fun CaptureBar(focusSignal: Int, onStartVoice: () -> Unit, onBump: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var stagedImages by rememberSaveable(stateSaver = StagedFileListSaver) {
        mutableStateOf<List<StagedFile>>(emptyList())
    }
    val currentStagedImages by rememberUpdatedState(stagedImages)
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            // 只有 Activity 真正 finish（返回退出应用）才清理暂存文件：
            // 切换底栏 Tab 走 Crossfade 会 dispose 本组合，若当「离开页面」处理会把未发送的图误删。
            // 旋转/深色切换重建 Activity（isFinishing=false）同样不清，文件与输入由 saveable 状态保留。
            if (activity?.isFinishing == true) {
                val remaining = currentStagedImages.map { it.name }
                if (remaining.isNotEmpty()) {
                    NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, remaining)
                }
            }
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let {
            scope.launch {
                val sf = withContext(Dispatchers.IO) { importIdeaImageUri(context, app, it) }
                if (sf != null) stagedImages = stagedImages + sf
            }
        }
    }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraPath?.let(::File)
        cameraPath = null
        if (f != null) {
            if (ok && f.length() > 0L) {
                stagedImages = stagedImages + StagedFile(f.name, "image/jpeg", 0L)
            } else {
                f.delete()
            }
        }
    }

    fun takeIdeaPhoto() {
        val f = File(app.mediaDir, UUID.randomUUID().toString() + ".jpg")
        cameraPath = f.absolutePath
        runCatching {
            takePicture.launch(FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", f))
        }.onFailure {
            cameraPath = null
            f.delete()
            Toast.makeText(context, "无法打开相机", Toast.LENGTH_SHORT).show()
        }
    }

    val voice = rememberVoiceMemo { take ->
        scope.launch {
            val att = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val sha = NoteUtils.sha256(take.file)
                val input = IdeaActions.IdeaAttachmentInput(
                    path = take.file.name,
                    mime = "audio/mp4",
                    size = take.file.length(),
                    duration = take.durationMs,
                    sha256 = sha,
                )
                IdeaActions.createIdea(app.db, "", listOf(input), now)
                Unit
            }
            onBump()
        }
    }

    var wave by remember { mutableStateOf(List(48) { 0.08f }) }
    var elapsedSec by remember { mutableStateOf(0L) }
    var cancelZone by remember { mutableStateOf(false) }
    LaunchedEffect(voice.recording) {
        wave = List(48) { 0.08f }
        elapsedSec = 0L
        val started = System.currentTimeMillis()
        while (voice.recording) {
            wave = (wave + voice.amplitude().coerceAtLeast(0.08f)).takeLast(48)
            elapsedSec = (System.currentTimeMillis() - started) / 1000L
            delay(50)
        }
        cancelZone = false
    }

    val density = LocalDensity.current
    val cancelThresholdPx = with(density) { 60.dp.toPx() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        if (voice.recording) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = if (cancelZone) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                border = Pal.softCardBorder(MaterialTheme.colorScheme),
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    YiqiMascot(
                        mood = if (cancelZone) MascotMood.IDLE else MascotMood.RECORDING,
                        size = 76.dp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (cancelZone) "松手取消录音" else "%02d:%02d".format(elapsedSec / 60, elapsedSec % 60),
                        fontSize = if (cancelZone) 16.sp else 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (cancelZone) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (!cancelZone) {
                        Waveform(wave, MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth().height(20.dp))
                    } else {
                        Text(
                            "继续松手将丢弃这段语音",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        }
        if (stagedImages.isNotEmpty()) {
            StagedIdeaImagesStrip(
                files = stagedImages.map { File(app.mediaDir, it.name) },
                onRemove = { idx ->
                    val removed = stagedImages[idx]
                    stagedImages = stagedImages.toMutableList().apply { removeAt(idx) }
                    NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, listOf(removed.name))
                },
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        // 图片 + 输入 + 发送/按住说 同住一个圆润白胶囊：空输入且无待发图片时右侧是「按住说」，
        // 一开始打字或添加图片就平滑换成发送飞机，不再单独占一行。
        val canSend = input.isNotBlank() || stagedImages.isNotEmpty()
        val capsuleShape = RoundedCornerShape(28.dp)
        Surface(
            shape = capsuleShape,
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            modifier = Modifier.fillMaxWidth().toyShadow(capsuleShape, 4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(spring(dampingRatio = 0.78f, stiffness = 600f))
                    .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            ) {
                IconButton(
                    onClick = {
                        onStartVoice()
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !voice.recording,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        IcImage,
                        "添加图片",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        onStartVoice()
                        takeIdeaPhoto()
                    },
                    enabled = !voice.recording,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        IcCamera,
                        "拍照",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        textStyle = TextStyle(
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        maxLines = 4,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                                if (input.isEmpty()) {
                                    Text("记个想法…", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                inner()
                            }
                        },
                    )
                }
                Spacer(Modifier.width(4.dp))
                AnimatedContent(
                    targetState = canSend,
                    transitionSpec = {
                        (fadeIn(tween(if (Pal.dynamicMotion) 160 else 0)) + scaleIn(initialScale = 0.82f)) togetherWith
                            (fadeOut(tween(if (Pal.dynamicMotion) 110 else 0)) + scaleOut(targetScale = 0.82f)) using
                            SizeTransform(clip = false)
                    },
                    label = "capture_action",
                ) { sendMode ->
                    if (sendMode) {
                        var sending by remember { mutableStateOf(false) }
                        CaptureSendButton(
                            onClick = {
                                if (sending) return@CaptureSendButton
                                val stagedSnapshot = stagedImages
                                val textSnapshot = input
                                sending = true
                                input = ""
                                stagedImages = emptyList()
                                scope.launch {
                                    try {
                                        val created = withContext(Dispatchers.IO) {
                                            val now = System.currentTimeMillis()
                                            val attInputs = stagedSnapshot.mapNotNull { sf ->
                                                val file = File(app.mediaDir, sf.name)
                                                if (!file.isFile) return@mapNotNull null
                                                IdeaActions.IdeaAttachmentInput(
                                                    path = sf.name,
                                                    mime = sf.mime,
                                                    size = file.length(),
                                                    duration = sf.duration,
                                                    sha256 = NoteUtils.sha256(file),
                                                )
                                            }
                                            IdeaActions.createIdea(app.db, textSnapshot, attInputs, now)
                                        }
                                        if (created != null) {
                                            onBump()
                                        } else {
                                            if (input.isEmpty()) input = textSnapshot
                                            if (stagedImages.isEmpty()) stagedImages = stagedSnapshot
                                        }
                                    } finally {
                                        sending = false
                                    }
                                }
                            },
                        )
                    } else {
                        HoldToTalkPill(
                            voice = voice,
                            recording = voice.recording,
                            cancelZone = cancelZone,
                            elapsedSec = elapsedSec,
                            cancelThresholdPx = cancelThresholdPx,
                            haptic = haptic,
                            onStartVoice = onStartVoice,
                            onCancelZoneChange = { cancelZone = it },
                        )
                    }
                }
            }
        }
        LaunchedEffect(voice.hint) {
            if (voice.hint.isNotBlank()) {
                delay(1500)
                voice.hint = ""
            }
        }
        Box(
            modifier = Modifier.fillMaxWidth().height(20.dp).padding(top = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (voice.hint.isNotBlank()) {
                Text(
                    voice.hint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** 空状态小云朵的随机气泡。 */
@Composable
private fun CloudBubble(text: String) {
    if (text.isBlank()) return
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = Toy.sunny.copy(alpha = if (dark) 0.20f else 0.55f),
        border = BorderStroke(1.dp, Toy.sunnyLine.copy(alpha = if (dark) 0.55f else 0.45f)),
        modifier = Modifier.toyShadow(shape, 2.dp),
    ) {
        Text(
            text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (dark) Toy.sunny else Color(0xFF6B4E12),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

/** 胶囊右侧发送键：开始打字后替代「按住说」。 */
@Composable
private fun CaptureSendButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(42.dp)
            .bouncyPress(interaction)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.Send,
            "记为想法",
            modifier = Modifier.size(19.dp),
            tint = MaterialTheme.colorScheme.onPrimary,
        )
    }
}

/** 胶囊右侧的「按住说」：录音中就地变成松手保存/取消，不再单独占一行。 */
@Composable
private fun HoldToTalkPill(
    voice: VoiceMemo,
    recording: Boolean,
    cancelZone: Boolean,
    elapsedSec: Long,
    cancelThresholdPx: Float,
    haptic: HapticFeedback,
    onStartVoice: () -> Unit,
    onCancelZoneChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bg = when {
        recording && cancelZone -> colors.errorContainer
        recording -> colors.primary
        else -> colors.primaryContainer
    }
    val foreground = when {
        recording && cancelZone -> colors.onErrorContainer
        recording -> colors.onPrimary
        else -> colors.onPrimaryContainer
    }
    var pressed by remember { mutableStateOf(false) }
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed && Pal.dynamicMotion) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 700f),
        label = "holdPillPress",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(40.dp)
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 700f))
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .pointerInput(voice) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    onStartVoice()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    voice.startPress()
                    onCancelZoneChange(false)
                    var localCancel = false
                    var released = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val active = event.changes.firstOrNull { it.pressed }
                            if (active != null) {
                                localCancel = (active.position.y - down.position.y) < -cancelThresholdPx
                                onCancelZoneChange(localCancel)
                            }
                            if (event.changes.none { it.pressed }) {
                                released = event.changes.any { it.changedToUp() }
                                event.changes.forEach { it.consume() }
                                break
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } finally {
                        pressed = false
                        voice.finishPress(save = released && !localCancel)
                        onCancelZoneChange(false)
                    }
                }
            }
            .padding(horizontal = 13.dp),
    ) {
        Icon(IcMic, contentDescription = null, tint = foreground, modifier = Modifier.size(18.dp))
        Text(
            when {
                recording && cancelZone -> "松手取消"
                recording -> "松手保存 %d:%02d".format(elapsedSec / 60, elapsedSec % 60)
                else -> "按住说"
            },
            color = foreground,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 想法卡片：正文/图片/语音 + 转待办/转习惯/归入记事快捷流转 + 左滑删除。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdeaCard(
    idea: Ideas,
    attachments: List<Attachments>,
    playback: AudioPlayback,
    onOpen: () -> Unit,
    onOpenImage: (Int) -> Unit,
    onConvertToTask: () -> Unit,
    onConvertToHabit: () -> Unit,
    onArchiveToNote: () -> Unit,
    onDelete: () -> Unit,
) {
    val app = LocalContext.current.app
    val stableKey = "idea-${idea._id}"
    val currentOnDelete by rememberUpdatedState(onDelete)
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false
    })
    val images = remember(attachments) { orderedMediaAttachments(attachments, "image/").map { File(app.mediaDir, it.path) } }
    val audios = remember(attachments) { orderedMediaAttachments(attachments, "audio/") }
    val lines = remember(idea.content) {
        idea.content.replace("\r\n", "\n").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }
    val headline = lines.firstOrNull().orEmpty()
    val rest = lines.drop(1).joinToString("\n")

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            ideaTime(idea.created),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp),
        )
        SwipeToDismissBox(
            state = dismissState,
            enableDismissFromStartToEnd = false,
            backgroundContent = {
                if (LocalDissolveController.current?.isHidden(stableKey) != true) {
                    Box(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error, RoundedCornerShape(20.dp)),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 24.dp), tint = MaterialTheme.colorScheme.onError)
                    }
                }
            },
        ) {
            val cardShape = RoundedCornerShape(20.dp)
            val cardInteraction = remember { MutableInteractionSource() }
            Card(
                modifier = Modifier.fillMaxWidth()
                    .dissolvable(stableKey)
                    .toyShadow(cardShape, 3.dp)
                    .bouncyPress(cardInteraction, pressedScale = 0.975f)
                    .clip(cardShape)
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = LocalIndication.current,
                        onClick = onOpen,
                    ),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = Pal.softCardBorder(MaterialTheme.colorScheme),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                    if (headline.isNotBlank()) {
                        Text(
                            headline,
                            fontSize = 17.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    } else if (images.isEmpty() && audios.isEmpty()) {
                        Text(
                            "（空想法）",
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (rest.isNotBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            rest,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (images.isNotEmpty()) {
                        NoteImageThumbnails(
                            files = images,
                            onOpen = onOpenImage,
                            modifier = Modifier.padding(top = if (headline.isNotBlank() || rest.isNotBlank()) 8.dp else 0.dp),
                        )
                    }
                    if (audios.isNotEmpty()) {
                        Column(
                            modifier = Modifier.padding(top = if (headline.isNotBlank() || rest.isNotBlank() || images.isNotEmpty()) 8.dp else 0.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            audios.forEach { audio ->
                                AudioPlaybackRow(
                                    file = File(app.mediaDir, audio.path),
                                    durationMs = audio.duration,
                                    playback = playback,
                                    container = headline.isNotBlank() || rest.isNotBlank() || images.isNotEmpty() || audios.size > 1,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IdeaActionChip("转待办", IdeaActionKind.TASK, onConvertToTask)
                        IdeaActionChip("转习惯", IdeaActionKind.HABIT, onConvertToHabit)
                        IdeaActionChip("归入记事", IdeaActionKind.NOTE, onArchiveToNote)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/** 想法卡片的三个流转动作：糖果色与底栏 Tab 呼应，图标做形状区分。 */
private enum class IdeaActionKind { TASK, HABIT, NOTE }

@Composable
private fun IdeaActionChip(label: String, kind: IdeaActionKind, onClick: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val fill = when (kind) {
        IdeaActionKind.TASK -> Toy.sky
        IdeaActionKind.HABIT -> Toy.mint
        IdeaActionKind.NOTE -> Toy.coral
    }
    val edge = when (kind) {
        IdeaActionKind.TASK -> Toy.skyLine
        IdeaActionKind.HABIT -> Toy.mintLine
        IdeaActionKind.NOTE -> Toy.coralLine
    }
    val ink = when (kind) {
        IdeaActionKind.TASK -> Toy.skyDeep
        IdeaActionKind.HABIT -> Toy.mintDeep
        IdeaActionKind.NOTE -> Toy.macaronCoralDeep
    }
    val icon = when (kind) {
        IdeaActionKind.TASK -> Icons.Filled.Check
        IdeaActionKind.HABIT -> Icons.Filled.Refresh
        IdeaActionKind.NOTE -> Icons.Filled.Edit
    }
    val shape = RoundedCornerShape(50)
    val interaction = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .toyShadow(shape, 1.5.dp)
            .bouncyPress(interaction, pressedScale = 0.9f)
            .clip(shape)
            .background(fill.copy(alpha = if (dark) 0.18f else 0.62f))
            .border(1.dp, edge.copy(alpha = if (dark) 0.5f else 0.38f), shape)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(start = 9.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Icon(icon, null, modifier = Modifier.size(13.dp), tint = if (dark) MaterialTheme.colorScheme.onSurface else ink)
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (dark) MaterialTheme.colorScheme.onSurface else ink,
        )
    }
}

@Composable
private fun DeleteIdeaDialog(idea: Ideas, onBump: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val dissolve = LocalDissolveController.current
    val preview = idea.content.lineSequence().firstOrNull { it.isNotBlank() }?.take(24) ?: "这条想法"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除想法") },
        text = { Text("删掉「$preview」？可在回收站恢复。") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val commit = {
                    IdeaActions.softDeleteIdea(app.db, idea._id, System.currentTimeMillis())
                    onBump()
                }
                if (dissolve != null) dissolve.trigger("idea-${idea._id}", DissolvePreset.DUST, commit) else commit()
            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun EditIdeaDialog(idea: Ideas, onBump: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    var text by rememberSaveable(idea._id) { mutableStateOf(idea.content) }
    val originalImages = remember(idea._id) {
        orderedMediaAttachments(app.db.yiqi.attachmentsQueries.selectForIdea(idea._id).executeAsList(), "image/")
    }
    val hasOtherAttachments = remember(idea._id) {
        app.db.yiqi.attachmentsQueries.selectForIdea(idea._id).executeAsList().any { !it.mime.startsWith("image/") }
    }
    var removedIdsRaw by rememberSaveable(idea._id) { mutableStateOf(ArrayList<Long>()) }
    val removedIds = remember(removedIdsRaw) { removedIdsRaw.toSet() }
    fun setRemovedIds(next: Set<Long>) { removedIdsRaw = ArrayList(next) }
    var stagedRaw by rememberSaveable(idea._id) { mutableStateOf(ArrayList<String>()) }
    val stagedImages = remember(stagedRaw) {
        stagedRaw.mapNotNull { entry ->
            val parts = entry.split('\t')
            if (parts.size == 3) StagedFile(parts[0], parts[1], parts[2].toLongOrNull() ?: 0L) else null
        }
    }
    fun setStagedImages(next: List<StagedFile>) {
        stagedRaw = ArrayList(next.map { "${it.name}\t${it.mime}\t${it.duration}" })
    }
    val currentStagedImages by rememberUpdatedState(stagedImages)
    var confirmDiscard by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    // 仅当 Activity 真正结束时才清理暂存图片：旋转/深浅色重建由 rememberSaveable 恢复对话框与列表
    DisposableEffect(idea._id) {
        onDispose {
            if (activity?.isFinishing == true) {
                val remaining = currentStagedImages.map { it.name }
                if (remaining.isNotEmpty()) {
                    NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, remaining)
                }
            }
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let {
            scope.launch {
                val sf = withContext(Dispatchers.IO) { importIdeaImageUri(context, app, it) }
                if (sf != null) setStagedImages(stagedImages + sf)
            }
        }
    }
    var cameraPath by rememberSaveable(idea._id) { mutableStateOf<String?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraPath?.let(::File)
        cameraPath = null
        if (f != null) {
            if (ok && f.length() > 0L) {
                setStagedImages(stagedImages + StagedFile(f.name, "image/jpeg", 0L))
            } else {
                f.delete()
            }
        }
    }

    val visibleExisting = originalImages.filterNot { it._id in removedIds }
    val displayFiles = visibleExisting.map { File(app.mediaDir, it.path) } + stagedImages.map { File(app.mediaDir, it.name) }
    val canSave = text.trim().isNotEmpty() || displayFiles.isNotEmpty() || hasOtherAttachments
    val hasUnsavedChanges = text != idea.content || removedIds.isNotEmpty() || stagedImages.isNotEmpty()
    fun discardStaged() {
        val remaining = stagedImages.map { it.name }
        if (remaining.isNotEmpty()) {
            NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, remaining)
        }
        setStagedImages(emptyList())
    }
    fun requestClose() {
        if (saving) return
        if (hasUnsavedChanges) confirmDiscard = true else onDismiss()
    }

    AlertDialog(
        onDismissRequest = ::requestClose,
        title = { Text("编辑想法") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    placeholder = { Text("补充文字或说明…") },
                    minLines = 2,
                    maxLines = 8,
                )
                if (displayFiles.isNotEmpty()) {
                    StagedIdeaImagesStrip(
                        files = displayFiles,
                        onRemove = { idx ->
                            if (idx < visibleExisting.size) {
                                setRemovedIds(removedIds + visibleExisting[idx]._id)
                            } else {
                                val stagedIdx = idx - visibleExisting.size
                                val removed = stagedImages[stagedIdx]
                                setStagedImages(stagedImages.toMutableList().apply { removeAt(stagedIdx) })
                                NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, listOf(removed.name))
                            }
                        },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) {
                        Icon(IcImage, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("添加图片")
                    }
                    TextButton(onClick = {
                        val f = File(app.mediaDir, UUID.randomUUID().toString() + ".jpg")
                        cameraPath = f.absolutePath
                        runCatching {
                            takePicture.launch(FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", f))
                        }.onFailure {
                            cameraPath = null
                            f.delete()
                            Toast.makeText(context, "无法打开相机", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(IcCamera, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("拍照")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave && !saving,
                onClick = {
                    if (saving) return@TextButton
                    saving = true
                    val trimmed = text.trim()
                    val removedSnapshot = removedIds
                    val stagedSnapshot = stagedImages
                    val changed = trimmed != idea.content || removedSnapshot.isNotEmpty() || stagedSnapshot.isNotEmpty()
                    scope.launch {
                        try {
                            if (changed) {
                                val now = System.currentTimeMillis()
                                val shaByName = withContext(Dispatchers.IO) {
                                    stagedSnapshot.associate { sf ->
                                        val file = File(app.mediaDir, sf.name)
                                        sf.name to (if (file.isFile) NoteUtils.sha256(file) else "")
                                    }
                                }
                                withContext(Dispatchers.IO) {
                                    app.db.yiqi.transaction {
                                        if (trimmed != idea.content) {
                                            IdeaActions.updateIdea(app.db, idea._id, trimmed, now)
                                        }
                                        removedSnapshot.forEach { attId ->
                                            app.db.yiqi.attachmentsQueries.softDeleteDetachedAttachment(now, now, attId)
                                        }
                                        val saved = app.db.yiqi.attachmentsQueries.selectForIdea(idea._id).executeAsList()
                                        val nextSort = (saved.maxOfOrNull { it.sort } ?: -1L) + 1L
                                        stagedSnapshot.forEachIndexed { idx, sf ->
                                            val file = File(app.mediaDir, sf.name)
                                            if (file.isFile) {
                                                app.db.yiqi.attachmentsQueries.insertIdeaAttachment(
                                                    idea = idea._id,
                                                    path = sf.name,
                                                    mime = sf.mime,
                                                    size = file.length(),
                                                    duration = sf.duration,
                                                    sort = nextSort + idx,
                                                    sha256 = shaByName[sf.name].orEmpty(),
                                                    uuid = UUID.randomUUID().toString(),
                                                    updated_at = now,
                                                )
                                            }
                                        }
                                    }
                                }
                                setStagedImages(emptyList())
                                onBump()
                            }
                            onDismiss()
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = ::requestClose) { Text("取消") } },
    )
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("放弃修改") },
            text = { Text("当前修改尚未保存，放弃后将丢失新增图片与文字修改。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    discardStaged()
                    onDismiss()
                }) { Text("放弃并关闭", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } },
        )
    }
}

@Composable
private fun StagedIdeaImagesStrip(
    files: List<File>,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        files.forEachIndexed { idx, file ->
            val bitmap by noteImage(file, THUMBNAIL_SIZE)
            Box(Modifier.size(64.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    val img = bitmap?.getOrNull()
                    if (img != null) {
                        Image(img, "待发送图片", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Icon(IcImage, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .clickable { onRemove(idx) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, "移除图片", Modifier.size(12.dp), tint = Color.White)
                }
            }
        }
    }
}

internal fun importIdeaImageUri(context: android.content.Context, app: App, uri: Uri): StagedFile? {
    val mime = context.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
    val fallbackExt = when (mime) {
        "image/png" -> ".png"
        "image/webp" -> ".webp"
        "image/gif" -> ".gif"
        else -> ".jpg"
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
    val copied = runCatching {
        context.contentResolver.openInputStream(uri)?.use { ins ->
            dst.outputStream().use { ins.copyTo(it) }
        } != null
    }.getOrDefault(false)
    if (!copied || !dst.isFile || dst.length() <= 0L) {
        dst.delete()
        return null
    }
    return StagedFile(name, mime, 0L)
}

private fun ideaTime(created: Long): String {
    val d = Ui.local(created)
    val hm = "%02d:%02d".format(d.hour, d.minute)
    val today = Ui.local(System.currentTimeMillis()).date
    return when (d.date) {
        today -> "今天 $hm"
        today.minus(DatePeriod(days = 1)) -> "昨天 $hm"
        else -> "${d.month.number}月${d.day}日 $hm"
    }
}
