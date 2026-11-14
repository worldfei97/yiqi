package io.github.wufei.yiqi.android

import android.media.MediaPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Notes
import java.io.File
import java.util.UUID

/** 想法页：常驻捕获（文字 / 点🎤录音 / 长按🎤转文字）+ 想法流（未归类记事，含语音速记）。独立的孤岛，没有对外出口。 */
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
    val atts = remember(dataVersion) {
        app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
    }
    var deleteFor by remember { mutableStateOf<Notes?>(null) }
    var editFor by remember { mutableStateOf<Notes?>(null) }

    Scaffold(
        // 外层 Scaffold 已消费系统栏 inset，这里关掉避免双重状态栏留白
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "抽屉") }
                },
                title = { Text("想法") },
            )
            if (ideas.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("想法有落脚处", color = MaterialTheme.colorScheme.outline)
                }
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    items(ideas.size, key = { "idea-${ideas[it]._id}" }) { i ->
                        IdeaCard(
                            idea = ideas[i],
                            audio = atts[ideas[i]._id].orEmpty().firstOrNull { it.mime.startsWith("audio/") },
                            onOpen = { editFor = ideas[i] },
                            onDelete = { deleteFor = ideas[i] },
                            onPlay = { playIdeaAudio(app, it) },
                        )
                    }
                }
            }
            // 捕获条常驻底部：拇指可达；adjustResize 让键盘弹出时窗口收缩、输入框浮在键盘上
            CaptureBar(focusSignal, onBump)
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

/** 点播放按钮：mediaDir 下的音频直接起 MediaPlayer，播完释放。 */
private fun playIdeaAudio(app: App, path: String) {
    val f = File(app.mediaDir, path)
    if (!f.isFile) return
    MediaPlayer().apply {
        setDataSource(f.absolutePath)
        setOnCompletionListener { it.release() }
        prepare(); start()
    }
}

/** 常驻捕获条：文本 + 🎤（按住说话）+ 存为想法。想法就是原始文本，不做解析定型。 */
@Composable
private fun CaptureBar(focusSignal: Int, onBump: () -> Unit) {
    val app = LocalContext.current.app
    var input by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    // 🎤 按住说话：按住录音、松手结束存为语音想法；过短按视为误触自动丢弃（VoiceMemo 内 500ms 阈值）
    val voice = rememberVoiceMemo { take ->
        val now = System.currentTimeMillis()
        val uuid = UUID.randomUUID().toString()
        app.db.yiqi.notesQueries.insertNote(null, "语音速记 " + Ui.time(now), "", null, now, now, uuid, now)
        val noteId = app.db.yiqi.notesQueries.selectNoteIdByUuid(uuid).executeAsOne()
        app.db.yiqi.attachmentsQueries.insertAttachment(noteId, take.file.name, "audio/mp4", take.file.length(), take.durationMs, 0)
        onBump()
    }
    // 录音波形：50ms 轮询峰值振幅，滚动绘制在输入框上（按住说话的画面反馈）
    var wave by remember { mutableStateOf(List(48) { 0.08f }) }
    LaunchedEffect(voice.recording) {
        if (!voice.recording) return@LaunchedEffect
        while (voice.recording) {
            wave = (wave + voice.amplitude().coerceAtLeast(0.08f)).takeLast(48)
            delay(50)
        }
        wave = List(48) { 0.08f }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Box {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                placeholder = { if (!voice.recording) Text("记个想法…") }, singleLine = true,
                trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(40.dp)
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    // 按住说话：按下开始录音，松手结束保存
                                    onPress = {
                                        voice.toggle()
                                        try { awaitRelease() } finally {}
                                        if (voice.recording) voice.toggle()
                                    },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            IcMic,
                            if (voice.recording) "松手结束录音" else "语音想法（按住说话）",
                            tint = if (voice.recording) Pal.danger else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp).graphicsLayer {
                                // 录音中随音量起伏缩放，与输入框上的波形同一份振幅数据
                                if (voice.recording) {
                                    val s = 1f + (wave.lastOrNull() ?: 0f) * 0.6f
                                    scaleX = s; scaleY = s
                                }
                            },
                        )
                    }
                    IconButton(
                        onClick = {
                            if (input.isBlank()) return@IconButton
                            val now = System.currentTimeMillis()
                            app.db.yiqi.notesQueries.insertNote(null, input.trim(), "", null, now, now, UUID.randomUUID().toString(), now)
                            input = ""
                            onBump()
                        },
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(
                            Modifier.fillMaxSize().background(Pal.accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Send, "存为想法", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            },
            )
            // 录音中：实时波形铺在输入框上（无 pointerInput，触摸穿透不影响按住的手势）
            if (voice.recording) {
                Canvas(
                    Modifier.matchParentSize().padding(start = 16.dp, end = 92.dp, top = 14.dp, bottom = 14.dp),
                ) {
                    val n = wave.size
                    val step = size.width / n
                    wave.forEachIndexed { i, a ->
                        val h = size.height * a
                        val x = i * step + step / 2f
                        drawLine(
                            Pal.accent,
                            Offset(x, (size.height - h) / 2f),
                            Offset(x, (size.height + h) / 2f),
                            strokeWidth = step * 0.5f,
                            cap = StrokeCap.Round,
                        )
                    }
                }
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
    onPlay: (String) -> Unit,
) {
    // SwipeToDismissBox 的 confirmValueChange 只在创建时捕获一次，读最新回调防数据刷新后拿到陈旧条目
    val currentOnDelete by rememberUpdatedState(onDelete)
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false // 不真正滑走：确认删除后由数据刷新移除，取消则弹回
    })
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Text(
            ideaTime(idea.created),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp),
        )
        SwipeToDismissBox(
            state = dismissState,
            enableDismissFromStartToEnd = false,
            backgroundContent = {
                Box(
                    Modifier.fillMaxSize()
                        .background(Pal.danger, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, "删除", Modifier.padding(horizontal = 24.dp), tint = Color.White)
                }
            },
        ) {
            Card(
                Modifier.fillMaxWidth().clickable(onClick = onOpen),
            ) {
                Column(Modifier.padding(12.dp)) {
                    // 语音卡只显示 录音图标+时长+播放；默认占位标题（语音速记 HH:mm）不展示，改过名才显示
                    val showTitle = audio == null || !idea.title.startsWith("语音速记")
                    if (showTitle) {
                        Text(idea.title, fontSize = 16.sp)
                    }
                    if (audio != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = if (showTitle) 8.dp else 0.dp),
                        ) {
                            Icon(IcMic, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(durationLabel(audio.duration), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(
                                Modifier.size(36.dp)
                                    .background(Pal.accent, androidx.compose.foundation.shape.CircleShape)
                                    .clickable { onPlay(audio.path) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.PlayArrow, "播放", Modifier.size(22.dp), tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** ⋮ / 长按卡片：删除想法（唯一操作，可在回收站恢复）。 */
@Composable
private fun DeleteIdeaDialog(idea: Notes, onBump: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除想法") },
        text = { Text("删掉这条想法？可在回收站恢复。") },
        confirmButton = {
            TextButton(onClick = {
                val now = System.currentTimeMillis()
                app.db.yiqi.notesQueries.softDeleteNote(now, now, idea._id)
                onBump(); onDismiss()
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
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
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
        else -> "${d.monthNumber}月${d.dayOfMonth}日 $hm"
    }
}

private fun durationLabel(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
