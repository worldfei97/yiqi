package io.github.wufei.yiqi.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import kotlinx.datetime.number
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Notes
import java.io.File
import java.util.UUID

/** 想法页：底部可输入文字或按住录音，上方显示未归类的想法。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeasScreen(
    dataVersion: Int,
    drawerState: DrawerState,
    focusSignal: Int,
    onBump: () -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val ideas = remember(dataVersion) {
        app.db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L && it.list_id == null }
            .sortedByDescending { it.created }
    }
    // LazyColumn 会锚定旧首条目的 key：新记的想法插在最顶上却藏在视口外，
    // 最新一条一变就滚回顶部，让刚存的想法立刻可见
    val ideaListState = rememberLazyListState()
    LaunchedEffect(ideas.firstOrNull()?._id) {
        if (ideas.isNotEmpty()) ideaListState.scrollToItem(0)
    }
    val atts = remember(dataVersion) {
        app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
    }
    var deleteFor by remember { mutableStateOf<Notes?>(null) }
    var editFor by remember { mutableStateOf<Notes?>(null) }

    val playback = rememberAudioPlayback()

    Scaffold(
        // 外层 Scaffold 已消费系统栏 inset，这里关掉避免双重状态栏留白
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "抽屉") }
                },
                title = { Text("想法", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            if (ideas.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                        YiqiMascot(mood = MascotMood.IDLE, size = 96.dp)
                        Spacer(Modifier.height(12.dp))
                        Text("想法有落脚处", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(6.dp))
                        Text("在下方写一句话，或按住说话记下此刻灵感", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f), ideaListState, contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp)) {
                    item(key = "ideas-welcome-banner") {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "想法有落脚处",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "共有 ${ideas.size} 条灵感等待整理",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                                    )
                                }
                                YiqiMascot(mood = MascotMood.HAPPY, size = 56.dp)
                            }
                        }
                    }
                    items(ideas.size, key = { "idea-${ideas[it]._id}" }) { i ->
                        val audio = atts[ideas[i]._id].orEmpty().firstOrNull { it.mime.startsWith("audio/") }
                        IdeaCard(
                            idea = ideas[i],
                            audio = audio,
                            onOpen = { editFor = ideas[i] },
                            onDelete = { deleteFor = ideas[i] },
                            playback = playback,
                        )
                    }
                }
            }
            // 捕获条常驻底部，外层按键盘高度收缩内容区。
            CaptureBar(focusSignal, onStartVoice = { playback.stop() }, onBump = onBump)
            Spacer(Modifier.height(8.dp))
        }
    }

    deleteFor?.let { idea ->
        DeleteIdeaDialog(idea, onBump = onBump, onDismiss = { deleteFor = null })
    }
    editFor?.let { idea ->
        EditIdeaDialog(idea, onBump = onBump, onDismiss = { editFor = null })
    }
}

/** 常驻捕获条：文本 + 🎤（按下即录，上滑取消，松手保存）。想法就是原始文本，不做解析定型。 */
@Composable
private fun CaptureBar(focusSignal: Int, onStartVoice: () -> Unit, onBump: () -> Unit) {
    val app = LocalContext.current.app
    var input by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    // 🎤 按住说话：按下开始录音、上滑取消、松手结束存为语音想法；过短按视为误触自动丢弃
    val voice = rememberVoiceMemo { take ->
        val now = System.currentTimeMillis()
        val uuid = UUID.randomUUID().toString()
        app.db.yiqi.transaction {
            app.db.yiqi.notesQueries.insertNote(null, "语音速记 " + Ui.time(now), "", null, now, now, uuid, now)
            val noteId = app.db.yiqi.notesQueries.selectNoteIdByUuid(uuid).executeAsOne()
            app.db.yiqi.attachmentsQueries.insertAttachment(noteId, take.file.name, "audio/mp4", take.file.length(), take.durationMs, 0)
        }
        onBump()
    }
    // 录音波形与实时秒数：每 50ms 读取一次峰值振幅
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
    val keyboardVisible = WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        if (voice.recording) {
            androidx.compose.material3.Surface(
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                shape = RoundedCornerShape(24.dp),
                placeholder = { Text("记个想法…", fontSize = 15.sp) },
                maxLines = 4,
                trailingIcon = {
                    if (input.isNotEmpty()) {
                        IconButton(onClick = { input = "" }) { Icon(Icons.Filled.Close, "清空") }
                    }
                },
            )
            FilledIconButton(
                onClick = {
                    val now = System.currentTimeMillis()
                    app.db.yiqi.notesQueries.insertNote(null, input.trim(), "", null, now, now, UUID.randomUUID().toString(), now)
                    input = ""
                    onBump()
                },
                enabled = input.isNotBlank() && !voice.recording,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, "记为想法", modifier = Modifier.size(20.dp))
            }
        }
        if (!keyboardVisible || voice.recording) {
            val recording = voice.recording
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
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier.align(Alignment.CenterHorizontally)
                    .width(200.dp).height(64.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .background(bg)
                    .pointerInput(voice) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            onStartVoice()
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            voice.startPress()
                            cancelZone = false
                            var released = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val active = event.changes.firstOrNull { it.pressed }
                                    if (active != null) {
                                        cancelZone = (active.position.y - down.position.y) < -cancelThresholdPx
                                    }
                                    if (event.changes.none { it.pressed }) {
                                        released = event.changes.any { it.changedToUp() }
                                        event.changes.forEach { it.consume() }
                                        break
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } finally {
                                val shouldSave = released && !cancelZone
                                voice.finishPress(save = shouldSave)
                                cancelZone = false
                            }
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(IcMic, contentDescription = null, tint = foreground, modifier = Modifier.size(22.dp))
                    Text(
                        when {
                            recording && cancelZone -> "松手取消"
                            recording -> "松手保存 %d:%02d".format(elapsedSec / 60, elapsedSec % 60)
                            else -> "按住说话"
                        },
                        color = foreground,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                if (recording) {
                    if (!cancelZone) {
                        Waveform(wave, foreground, Modifier.fillMaxWidth().height(14.dp))
                    } else {
                        Spacer(Modifier.height(14.dp))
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

/** 想法条目：时间标在卡片外左上方；卡片左滑露出删除区（滑到底弹确认框），点卡片就地编辑。 */
@Composable
private fun IdeaCard(
    idea: Notes,
    audio: Attachments?,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    playback: AudioPlayback,
) {
    // SwipeToDismissBox 的 confirmValueChange 只在创建时捕获一次，读最新回调防数据刷新后拿到陈旧条目
    val currentOnDelete by rememberUpdatedState(onDelete)
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false // 不真正滑走：确认删除后由数据刷新移除，取消则弹回
    })
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            ideaTime(idea.created),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp),
        )
        SwipeToDismissBox(
            state = dismissState,
            enableDismissFromStartToEnd = false,
            backgroundContent = {
                if (LocalDissolveController.current?.isHidden("idea-${idea._id}") != true) {
                    Box(
                        Modifier.fillMaxSize()
                            .background(Pal.danger, RoundedCornerShape(20.dp)),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 24.dp), tint = Color.White)
                    }
                }
            },
        ) {
            Card(
                modifier = Modifier.fillMaxWidth().dissolvable("idea-${idea._id}").clip(RoundedCornerShape(20.dp)).clickable(onClick = onOpen),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = Pal.softCardBorder(MaterialTheme.colorScheme),
            ) {
                Column(Modifier.padding(14.dp)) {
                    // 默认录音标题省略，自定义标题仍保留在语音波形上方。
                    val showTitle = audio == null || !idea.title.startsWith("语音速记")
                    if (showTitle) {
                        Text(idea.title, fontSize = 16.sp, lineHeight = 23.sp)
                    }
                    if (audio != null) {
                        AudioPlaybackRow(
                            file = File(LocalContext.current.app.mediaDir, audio.path),
                            durationMs = audio.duration,
                            playback = playback,
                            modifier = Modifier.padding(top = if (showTitle) 8.dp else 0.dp),
                            container = showTitle,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/** ⋮ / 长按卡片：删除想法（唯一操作，可在回收站恢复）。 */
@Composable
private fun DeleteIdeaDialog(idea: Notes, onBump: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val dissolve = LocalDissolveController.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除想法") },
        text = { Text("删掉这条想法？可在回收站恢复。") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val commit = {
                    val now = System.currentTimeMillis()
                    app.db.yiqi.notesQueries.softDeleteNote(now, now, idea._id)
                    onBump()
                }
                if (dissolve != null) dissolve.trigger("idea-${idea._id}", DissolvePreset.DUST, commit) else commit()
            }) { Text("删除", color = Pal.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 页内轻量编辑：想法不进记事编辑器，改字就地在对话框完成。 */
@Composable
private fun EditIdeaDialog(idea: Notes, onBump: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    var text by remember { mutableStateOf(idea.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑想法") },
        text = {
            OutlinedTextField(
                text, { text = it },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                minLines = 2,
                maxLines = 6,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                if (text.isNotBlank() && text.trim() != idea.title) {
                    val now = System.currentTimeMillis()
                    app.db.yiqi.notesQueries.updateNote(text.trim(), idea.body, now, now, idea._id)
                    onBump()
                }
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 时间标：每条都带日期与时刻（今天 09:12 / 昨天 22:40 / 11月10日 22:40）。 */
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
