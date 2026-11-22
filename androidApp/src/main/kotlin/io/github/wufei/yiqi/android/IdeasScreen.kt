package io.github.wufei.yiqi.android

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import java.io.File
import java.util.UUID

private sealed class UnifiedIdeaItem {
    abstract val created: Long
    abstract val stableKey: String
    abstract val displayTitle: String
    abstract val displaySubtitle: String
    /** 仅无附件想法与无日期待办允许转成/操作待办（完成/排期/优先级）；带附件记事须避免转待办导致附件变孤儿。 */
    abstract val canConvertToTask: Boolean

    data class TaskItem(
        val task: Tasks,
        val subProgress: Pair<Int, Int>?,
    ) : UnifiedIdeaItem() {
        override val created: Long get() = task.created
        override val stableKey: String get() = "idea-task-${task._id}"
        override val displayTitle: String get() = task.title
        override val displaySubtitle: String get() = task.note.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        override val canConvertToTask: Boolean get() = true
    }

    data class NoteItem(
        val note: Notes,
        val attachments: List<Attachments>,
    ) : UnifiedIdeaItem() {
        override val created: Long get() = note.created
        override val stableKey: String get() = "idea-note-${note._id}"
        override val displayTitle: String
            get() {
                val combined = listOf(note.title, note.body).filter { it.isNotBlank() }.joinToString("\n")
                return combined.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().ifBlank { "（附件想法）" }
            }
        override val displaySubtitle: String
            get() {
                val combined = listOf(note.title, note.body).filter { it.isNotBlank() }.joinToString("\n")
                return combined.lineSequence().drop(1).firstOrNull { it.isNotBlank() }.orEmpty()
            }
        override val canConvertToTask: Boolean get() = attachments.isEmpty()
    }
}

/**
 * 想法页（方案 A，与桌面端统一口径）：
 * 统一承载未完成的无日期待办 `tasks(due=null, done=0)` 与未归类/语音想法 `notes(list_id=null)`。
 * 支持勾选完成、快捷排期（今天/明天/选日期并自动补准时提醒）、优先级设置、归入记事以及文本/按住说话快记。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeasScreen(
    dark: Boolean,
    dataVersion: Int,
    drawerState: DrawerState,
    focusSignal: Int,
    openIdeaNoteId: Long? = null,
    onConsumedOpenIdeaNote: () -> Unit = {},
    onOpenTask: (Long) -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onBump: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()

    val subCountsByTask = remember(dataVersion) {
        app.db.yiqi.subsQueries.selectAllSubs().executeAsList()
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
    }
    val attsByNote = remember(dataVersion) {
        app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().groupBy { it.note }
    }
    val noteLists = remember(dataVersion) {
        app.db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind == 2L }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort }.thenBy { it._id })
    }
    val ideas = remember(dataVersion) {
        val noDateTasks = app.db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .filter { it.deleted == 0L && it.done == 0L && it.due == null }
            .map { t -> UnifiedIdeaItem.TaskItem(t, subCountsByTask[t._id]) }
        val unfiledNotes = app.db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L && it.list_id == null }
            .map { n -> UnifiedIdeaItem.NoteItem(n, attsByNote[n._id].orEmpty()) }
        (noDateTasks + unfiledNotes).sortedByDescending { it.created }
    }

    val ideaListState = rememberLazyListState()
    LaunchedEffect(ideas.firstOrNull()?.stableKey) {
        if (ideas.isNotEmpty()) ideaListState.scrollToItem(0)
    }

    var deleteFor by remember { mutableStateOf<UnifiedIdeaItem?>(null) }
    var editNoteFor by remember { mutableStateOf<Notes?>(null) }
    var scheduleDateFor by remember { mutableStateOf<UnifiedIdeaItem?>(null) }
    var archiveFor by remember { mutableStateOf<UnifiedIdeaItem?>(null) }
    var priorityFor by remember { mutableStateOf<UnifiedIdeaItem?>(null) }

    LaunchedEffect(openIdeaNoteId, dataVersion) {
        if (openIdeaNoteId != null) {
            val found = app.db.yiqi.notesQueries.selectAllNotes().executeAsList()
                .firstOrNull { it._id == openIdeaNoteId && it.deleted == 0L }
            if (found != null) editNoteFor = found
            onConsumedOpenIdeaNote()
        }
    }

    val playback = rememberAudioPlayback()

    fun todayQuickDueMillis(): Long {
        val now = System.currentTimeMillis()
        val nowLocal = Ui.local(now)
        val (h, m) = if (nowLocal.hour < 22) (nowLocal.hour + 1) to 0 else 23 to 30
        return nowLocal.date.atTime(h, m).toInstant(Ui.zone).toEpochMilliseconds()
    }

    fun tomorrowQuickDueMillis(): Long {
        val now = System.currentTimeMillis()
        return Ui.local(now).date.plus(DatePeriod(days = 1)).atTime(9, 0).toInstant(Ui.zone).toEpochMilliseconds()
    }

    fun completeItem(item: UnifiedIdeaItem) {
        if (!item.canConvertToTask) return
        playback.stop()
        val now = System.currentTimeMillis()
        when (item) {
            is UnifiedIdeaItem.TaskItem -> IdeaActions.completeNoDateTask(app.db, item.task._id, now)
            is UnifiedIdeaItem.NoteItem -> IdeaActions.completeIdeaNoteAsTask(app.db, item.note, now) ?: return
        }
        Reminders.rescheduleAll(app)
        Toast.makeText(context, "已完成，已移入「待办 → 已完成」", Toast.LENGTH_SHORT).show()
        onBump()
    }

    fun scheduleItem(item: UnifiedIdeaItem, dueMillis: Long, label: String) {
        if (!item.canConvertToTask) return
        playback.stop()
        val now = System.currentTimeMillis()
        when (item) {
            is UnifiedIdeaItem.TaskItem -> IdeaActions.scheduleNoDateTask(app.db, item.task._id, dueMillis, now)
            is UnifiedIdeaItem.NoteItem -> IdeaActions.scheduleIdeaNoteToTask(app.db, item.note, dueMillis, now) ?: return
        }
        Reminders.rescheduleAll(app)
        Toast.makeText(context, "已排期到$label，并设置准时提醒", Toast.LENGTH_SHORT).show()
        onBump()
    }

    fun setItemPriority(item: UnifiedIdeaItem, priority: Long) {
        if (!item.canConvertToTask) return
        val now = System.currentTimeMillis()
        when (item) {
            is UnifiedIdeaItem.TaskItem -> {
                val t = item.task
                app.db.yiqi.tasksQueries.updateOneOff(t.title, t.note, priority, t.due, t.end, t.list_id, now, t._id)
            }
            is UnifiedIdeaItem.NoteItem -> {
                IdeaActions.promoteIdeaNotePriority(app.db, item.note, priority, now) ?: return
            }
        }
        onBump()
    }

    fun archiveItemToList(item: UnifiedIdeaItem, targetList: Lists) {
        playback.stop()
        val now = System.currentTimeMillis()
        when (item) {
            is UnifiedIdeaItem.TaskItem -> IdeaActions.archiveTaskToNote(app.db, item.task, targetList._id, now)
            is UnifiedIdeaItem.NoteItem -> IdeaActions.archiveIdeaNoteToNote(app.db, item.note, targetList._id, now)
        }
        Toast.makeText(context, "已归入记事「${targetList.name}」", Toast.LENGTH_SHORT).show()
        onBump()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "抽屉") }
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
                                        "共有 ${ideas.size} 条未排期想法，可勾选、排期或归入记事",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                                    )
                                }
                                YiqiMascot(mood = MascotMood.HAPPY, size = 56.dp)
                            }
                        }
                    }
                    items(ideas.size, key = { ideas[it].stableKey }) { i ->
                        val item = ideas[i]
                        UnifiedIdeaCard(
                            dark = dark,
                            item = item,
                            playback = playback,
                            onComplete = { completeItem(item) },
                            onScheduleToday = { scheduleItem(item, todayQuickDueMillis(), "今天") },
                            onScheduleTomorrow = { scheduleItem(item, tomorrowQuickDueMillis(), "明天") },
                            onPickDate = { scheduleDateFor = item },
                            onArchive = { archiveFor = item },
                            onPickPriority = { priorityFor = item },
                            onOpen = {
                                playback.stop()
                                when (item) {
                                    is UnifiedIdeaItem.TaskItem -> onOpenTask(item.task._id)
                                    is UnifiedIdeaItem.NoteItem -> editNoteFor = item.note
                                }
                            },
                            onDelete = { deleteFor = item },
                        )
                    }
                }
            }
            CaptureBar(focusSignal, onStartVoice = { playback.stop() }, onBump = onBump)
            Spacer(Modifier.height(8.dp))
        }
    }

    scheduleDateFor?.let { target ->
        val dateState = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { scheduleDateFor = null },
            confirmButton = {
                TextButton(onClick = {
                    dateState.selectedDateMillis?.let { picked ->
                        val ld = java.time.Instant.ofEpochMilli(picked).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        val d = LocalDate(ld.year, ld.monthValue, ld.dayOfMonth)
                        val due = d.atTime(9, 0).toInstant(Ui.zone).toEpochMilliseconds()
                        scheduleItem(target, due, Ui.dateHead(due))
                    }
                    scheduleDateFor = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { scheduleDateFor = null }) { Text("取消") } },
        ) { DatePicker(dateState) }
    }

    archiveFor?.let { target ->
        AlertDialog(
            onDismissRequest = { archiveFor = null },
            title = { Text("归入记事清单") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    noteLists.forEach { l ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    archiveFor = null
                                    archiveItemToList(target, l)
                                }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                        ) {
                            Icon(listIcon(l.icon), null, Modifier.size(18.dp), tint = Pal.paint(Color(l.color.toInt()), dark))
                            Spacer(Modifier.width(10.dp))
                            Text(l.name, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { archiveFor = null }) { Text("取消") } },
        )
    }

    priorityFor?.let { target ->
        val currentPriority = (target as? UnifiedIdeaItem.TaskItem)?.task?.priority ?: 0L
        AlertDialog(
            onDismissRequest = { priorityFor = null },
            title = { Text("设置优先级") },
            text = {
                Column {
                    listOf(0L to "无", 2L to "中", 3L to "高").forEach { (v, name) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    priorityFor = null
                                    setItemPriority(target, v)
                                }
                                .padding(vertical = 10.dp),
                        ) {
                            RadioButton(v == currentPriority, onClick = {
                                priorityFor = null
                                setItemPriority(target, v)
                            })
                            Box(Modifier.size(12.dp).background(Pal.priority(v), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(name)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { priorityFor = null }) { Text("取消") } },
        )
    }

    deleteFor?.let { target ->
        DeleteUnifiedIdeaDialog(
            item = target,
            onBump = {
                playback.stop()
                Reminders.rescheduleAll(app)
                onBump()
            },
            onDismiss = { deleteFor = null },
        )
    }
    editNoteFor?.let { idea ->
        EditIdeaDialog(idea, onBump = onBump, onDismiss = { editNoteFor = null })
    }
}

/** 常驻捕获条：纯文本落库为无日期待办 `tasks(due=null)`，语音速记落库为 `notes(list_id=null)` + 音频附件。 */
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
                    if (IdeaActions.createQuickIdea(app.db, input, emptyList(), now) != null) {
                        input = ""
                        onBump()
                    }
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

/** 统一想法卡片：左侧完成圆圈 + 内容/语音播放 + 快捷排期（今天/明天/选日期）/归入记事/优先级 + 左滑删除。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnifiedIdeaCard(
    dark: Boolean,
    item: UnifiedIdeaItem,
    playback: AudioPlayback,
    onComplete: () -> Unit,
    onScheduleToday: () -> Unit,
    onScheduleTomorrow: () -> Unit,
    onPickDate: () -> Unit,
    onArchive: () -> Unit,
    onPickPriority: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val currentOnDelete by rememberUpdatedState(onDelete)
    @Suppress("DEPRECATION")
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) currentOnDelete()
        false
    })
    val allowTaskActions = item.canConvertToTask
    val priority = (item as? UnifiedIdeaItem.TaskItem)?.task?.priority ?: 0L
    val subProgress = (item as? UnifiedIdeaItem.TaskItem)?.subProgress
    val attachments = (item as? UnifiedIdeaItem.NoteItem)?.attachments.orEmpty()
    val audio = remember(attachments) { attachments.firstOrNull { it.mime.startsWith("audio/") } }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            ideaTime(item.created),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp),
        )
        SwipeToDismissBox(
            state = dismissState,
            enableDismissFromStartToEnd = false,
            backgroundContent = {
                if (LocalDissolveController.current?.isHidden(item.stableKey) != true) {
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
                    .dissolvable(item.stableKey)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpen),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = Pal.softCardBorder(MaterialTheme.colorScheme),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                        if (allowTaskActions) {
                            Box(
                                modifier = Modifier.padding(top = 2.dp)
                                    .size(22.dp)
                                    .border(
                                        if (priority == 3L) 2.5.dp else 1.8.dp,
                                        Pal.priorityRing(priority, dark),
                                        CircleShape,
                                    )
                                    .clickable(onClick = onComplete),
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            val showTitle = audio == null || !(item as UnifiedIdeaItem.NoteItem).note.title.startsWith("语音速记")
                            if (showTitle) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        item.displayTitle,
                                        fontSize = 16.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (priority >= 2L) {
                                        val pColor = Pal.priorityRing(priority, dark)
                                        Box(
                                            Modifier.clip(RoundedCornerShape(6.dp))
                                                .background(pColor.copy(alpha = if (dark) 0.22f else 0.12f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        ) {
                                            Text(
                                                if (priority == 3L) "高" else "中",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = pColor,
                                            )
                                        }
                                    }
                                }
                            }
                            if (item.displaySubtitle.isNotBlank() || (subProgress != null && subProgress.second > 0)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    if (subProgress != null && subProgress.second > 0) {
                                        Text(
                                            "子任务 ${subProgress.first}/${subProgress.second}",
                                            fontSize = 11.5.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    if (item.displaySubtitle.isNotBlank()) {
                                        Text(
                                            item.displaySubtitle,
                                            fontSize = 12.5.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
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

                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().padding(start = if (allowTaskActions) 34.dp else 0.dp),
                    ) {
                        if (allowTaskActions) {
                            IdeaQuickChip("今天", onClick = onScheduleToday)
                            IdeaQuickChip("明天", onClick = onScheduleTomorrow)
                            IdeaQuickChip("选日期", onClick = onPickDate)
                        }
                        IdeaQuickChip("归入记事", onClick = onArchive)
                        if (allowTaskActions) {
                            IdeaQuickChip(
                                label = when (priority) {
                                    3L -> "优先级:高"
                                    2L -> "优先级:中"
                                    else -> "优先级"
                                },
                                tint = if (priority >= 2L) Pal.priorityRing(priority, dark) else null,
                                onClick = onPickPriority,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun IdeaQuickChip(
    label: String,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val fg = tint ?: MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(0.75.dp, (tint ?: MaterialTheme.colorScheme.outlineVariant).copy(alpha = 0.5f)),
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
    ) {
        Text(
            label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun DeleteUnifiedIdeaDialog(item: UnifiedIdeaItem, onBump: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val dissolve = LocalDissolveController.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除想法") },
        text = { Text("删掉「${item.displayTitle}」？可在回收站恢复。") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val commit = {
                    val now = System.currentTimeMillis()
                    when (item) {
                        is UnifiedIdeaItem.TaskItem -> app.db.yiqi.tasksQueries.softDeleteTask(now, now, item.task._id)
                        is UnifiedIdeaItem.NoteItem -> app.db.yiqi.notesQueries.softDeleteNote(now, now, item.note._id)
                    }
                    onBump()
                }
                if (dissolve != null) dissolve.trigger(item.stableKey, DissolvePreset.DUST, commit) else commit()
            }) { Text("删除", color = Pal.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 记事类/语音想法轻量编辑对话框。 */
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
