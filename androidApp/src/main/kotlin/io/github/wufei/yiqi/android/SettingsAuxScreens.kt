package io.github.wufei.yiqi.android

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.db.Ideas
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

@Composable
internal fun ToySwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = Modifier.scale(1.06f),
    )
}

@Composable
internal fun SettingsSectionTitle(title: String) {    Text(
        title,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
internal fun SettingsGroupCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    // 20dp 与任务/回收站卡片（18dp）量级一致：单行卡片上 24dp 偏像大胶囊
    val shape = RoundedCornerShape(20.dp)
    androidx.compose.material3.Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
        modifier = Modifier.fillMaxWidth().toyShadow(shape, 2.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), content = content)
    }
}

/** 权限状态小胶囊：未开启主色胶囊提示去开启，已开启浅底打勾。 */
@Composable
internal fun PermissionBadge(
    granted: Boolean,
    grantedText: String = "已允许",
    ungrantedText: String = "去开启",
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (granted) MaterialTheme.colorScheme.surfaceVariant
                else MaterialTheme.colorScheme.primaryContainer,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        if (granted) {
            Icon(
                Icons.Filled.Check, null,
                Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            if (granted) grantedText else ungrantedText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (granted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/** 国产机型自启动与后台权限引导入口。 */
@Composable
internal fun AppDetailsGuideRow() {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.parse("package:${context.packageName}")),
                )
            }
        }.padding(vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("应用详情 / 自启动设置", fontSize = 16.sp)
            Spacer(Modifier.height(2.dp))
            Text("国产系统建议开启「自启动、后台活动」并在多任务界面下拉加锁", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        }
        Spacer(Modifier.width(12.dp))
        Text("去查看", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    }
}

/** 提醒铃声与仅震动选择弹窗。 */
@Composable
internal fun AlarmSoundDialog(
    currentMode: String,
    customName: String,
    onSelectDefault: () -> Unit,
    onPickCustom: () -> Unit,
    onSelectVibrateOnly: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("提醒铃声与震动") },
        text = {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onSelectDefault() }.padding(vertical = 10.dp),
                ) {
                    RadioButton(currentMode == Reminders.SOUND_MODE_DEFAULT, onClick = onSelectDefault)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("默认闹钟铃声")
                        Text("使用系统默认闹钟铃声并持续震动", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onPickCustom() }.padding(vertical = 10.dp),
                ) {
                    RadioButton(currentMode == Reminders.SOUND_MODE_CUSTOM, onClick = onPickCustom)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("自定义系统铃声")
                        Text(
                            if (currentMode == Reminders.SOUND_MODE_CUSTOM && customName.isNotBlank()) "当前：$customName（点击更换）"
                            else "从系统铃声库中选择提示音",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onSelectVibrateOnly() }.padding(vertical = 10.dp),
                ) {
                    RadioButton(currentMode == Reminders.SOUND_MODE_VIBRATE_ONLY, onClick = onSelectVibrateOnly)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("仅震动不响铃")
                        Text("安静场景使用，到点只持续震动与弹窗", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 响铃持续时间选择弹窗。 */
@Composable
internal fun AlarmDurationDialog(
    currentSec: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val choices = listOf(30 to "30 秒", 60 to "60 秒（默认）", 120 to "120 秒")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("响铃持续时间") },
        text = {
            Column {
                choices.forEach { (sec, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(sec) }.padding(vertical = 10.dp),
                    ) {
                        RadioButton(currentSec == sec, onClick = { onSelect(sec) })
                        Spacer(Modifier.width(8.dp))
                        Text(label)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 自动本地备份管理弹窗：查看保留副本、立即备份、一键恢复（恢复前自动写安全副本）。 */
@Composable
internal fun AutoBackupManagerDialog(
    onRestored: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    var refreshTick by remember { mutableStateOf(0) }
    val files = remember(refreshTick) { AutoBackup.list(app.autoBackupDir) }
    var confirmRestore by remember { mutableStateOf<File?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("本地备份（最多保留 ${AutoBackup.DEFAULT_MAX_KEEP} 份）") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (notice != null) {
                    Text(notice!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                }
                if (working) {
                    Text(
                        "正在处理备份，请稍候…",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if (files.isEmpty()) {
                    Text(
                        "暂无自动备份。点击下方「立即备份」可马上生成一份本地副本。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    files.forEach { f ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(AutoBackup.displayName(f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "${(f.length() / 1024L).coerceAtLeast(1L)} KB",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            TextButton(onClick = { confirmRestore = f }, enabled = !working) { Text("恢复") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !working, onClick = {
                if (working) return@TextButton
                working = true
                notice = "正在生成备份…"
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching { app.runAutoBackupNow() }
                    }
                    outcome.onSuccess {
                        notice = "已生成：${it.name}"
                        refreshTick++
                    }.onFailure {
                        notice = "备份失败：${it.message}"
                    }
                    working = false
                }
            }) { Text("立即备份") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("关闭") } },
    )

    confirmRestore?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!working) confirmRestore = null },
            title = { Text("恢复此自动备份？") },
            text = { Text("将从 ${target.name} 恢复全部想法、待办、习惯与记事，恢复前会自动保存当前数据的安全副本。") },
            confirmButton = {
                TextButton(enabled = !working, onClick = {
                    if (working) return@TextButton
                    confirmRestore = null
                    working = true
                    notice = "正在恢复备份…"
                    scope.launch {
                        val outcome = withContext(Dispatchers.IO) {
                            runCatching {
                                val safetyFile = AutoBackup.writeSafetyCopy(
                                    backupDir = app.autoBackupDir,
                                    db = app.db,
                                    nowMillis = System.currentTimeMillis(),
                                    kind = "pre-restore",
                                    settings = app.collectStylePrefs(),
                                ) { name -> app.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
                                val result = Backup.importFrom(target.readBytes(), app.db, app.mediaDir, safetyFile.absolutePath)
                                result.settings?.jsonObject?.forEach { (k, v) ->
                                    if (k.startsWith("list_color:") || k.startsWith("list_icon:")) {
                                        app.prefs.edit().putInt(k, (v as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0).apply()
                                    }
                                }
                                SchemaMigrations.backfillUuids(app.db, System.currentTimeMillis())
                                app.ensureUnfiledList()
                                Reminders.rescheduleAll(context)
                                result
                            }
                        }
                        outcome.onSuccess { result ->
                            onRestored("已从自动备份恢复 ${result.ideas} 条想法、${result.tasks} 条待办、${result.habits} 个习惯、${result.notes} 条记事")
                        }.onFailure { e ->
                            notice = "恢复失败：${e.message}"
                        }
                        working = false
                    }
                }) { Text("确认恢复", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }, enabled = !working) { Text("取消") } },
        )
    }
}

/** 回收站：四域 + 项目软删行，支持独立「项目」筛选、关键词搜索、批量多选恢复与永久删除。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun TrashScreen(dataVersion: Int, onBump: () -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val dissolve = LocalDissolveController.current
    val ideas = remember(dataVersion) { app.db.yiqi.ideasQueries.selectAllIdeas().executeAsList().filter { it.deleted != 0L } }
    val tasks = remember(dataVersion) { app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted != 0L } }
    val habits = remember(dataVersion) { app.db.yiqi.habitsQueries.selectAllHabits().executeAsList().filter { it.deleted != 0L } }
    val notes = remember(dataVersion) { app.db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted != 0L } }
    val projects = remember(dataVersion) { app.db.yiqi.projectsQueries.selectAllProjects().executeAsList().filter { it.deleted != 0L } }
    var filter by remember { mutableIntStateOf(0) } // 0=全部 1=想法 2=待办 3=习惯 4=记事 5=项目
    var query by remember { mutableStateOf("") }
    var selectedKeys by remember { mutableStateOf(setOf<String>()) }
    var confirmBatchPurge by remember { mutableStateOf(false) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var purgeIdea by remember { mutableStateOf<Ideas?>(null) }
    var purgeTask by remember { mutableStateOf<Tasks?>(null) }
    var purgeHabit by remember { mutableStateOf<Habits?>(null) }
    var purgeNote by remember { mutableStateOf<Notes?>(null) }
    var purgeProject by remember { mutableStateOf<io.github.wufei.yiqi.db.Projects?>(null) }

    val q = query.trim()
    fun matches(text: String) = q.isEmpty() || text.contains(q, ignoreCase = true)
    val fIdeas = remember(ideas, q) { ideas.filter { matches(it.content) } }
    val fTasks = remember(tasks, q) { tasks.filter { matches(it.title) || matches(it.note) } }
    val fHabits = remember(habits, q) { habits.filter { matches(it.title) || matches(it.description) } }
    val fNotes = remember(notes, q) { notes.filter { matches(it.title) || matches(it.body) } }
    val fProjects = remember(projects, q) { projects.filter { matches(it.title) || matches(it.description) } }

    val totalCount = ideas.size + tasks.size + habits.size + notes.size + projects.size
    val trashBusy = clearing || dissolve?.hasBusy() == true
    val showIdeas = (filter == 0 || filter == 1) && fIdeas.isNotEmpty()
    val showTasks = (filter == 0 || filter == 2) && fTasks.isNotEmpty()
    val showHabits = (filter == 0 || filter == 3) && fHabits.isNotEmpty()
    val showNotes = (filter == 0 || filter == 4) && fNotes.isNotEmpty()
    val showProjects = (filter == 0 || filter == 5) && fProjects.isNotEmpty()
    val visibleAny = showIdeas || showTasks || showHabits || showNotes || showProjects
    val selecting = selectedKeys.isNotEmpty()
    val visibleKeys = buildList {
        if (showIdeas) fIdeas.forEach { add("i:${it._id}") }
        if (showTasks) fTasks.forEach { add("t:${it._id}") }
        if (showHabits) fHabits.forEach { add("h:${it._id}") }
        if (showNotes) fNotes.forEach { add("n:${it._id}") }
        if (showProjects) fProjects.forEach { add("p:${it._id}") }
    }
    fun toggleKey(k: String) {
        selectedKeys = if (k in selectedKeys) selectedKeys - k else selectedKeys + k
    }
    fun batchRestore() {
        val now = System.currentTimeMillis()
        app.db.yiqi.transaction {
            selectedKeys.forEach { k ->
                val id = k.substringAfter(':').toLongOrNull() ?: return@forEach
                when (k.first()) {
                    'i' -> {
                        IdeaActions.restoreIdea(app.db, id, now)
                        app.db.yiqi.attachmentsQueries.restoreForIdea(now, id)
                    }
                    't' -> ProjectActions.restoreMainTask(app.db, id, now)
                    'h' -> app.db.yiqi.habitsQueries.restoreHabit(now, id)
                    'n' -> app.db.yiqi.notesQueries.restoreNote(now, id)
                    'p' -> ProjectActions.restoreProject(app.db, id, true, now)
                }
            }
        }
        selectedKeys = emptySet()
        Reminders.rescheduleAll(app)
        onBump()
    }
    fun batchPurge() {
        if (clearing) return
        clearing = true
        val keysSnapshot = selectedKeys
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val ideaIds = keysSnapshot.filter { it.startsWith("i:") }.mapNotNull { it.substringAfter(':').toLongOrNull() }.toSet()
                    val noteIds = keysSnapshot.filter { it.startsWith("n:") }.mapNotNull { it.substringAfter(':').toLongOrNull() }.toSet()
                    val taskIds = keysSnapshot.filter { it.startsWith("t:") }.mapNotNull { it.substringAfter(':').toLongOrNull() }.toSet()
                    val habitIds = keysSnapshot.filter { it.startsWith("h:") }.mapNotNull { it.substringAfter(':').toLongOrNull() }.toSet()
                    val projectIds = keysSnapshot.filter { it.startsWith("p:") }.mapNotNull { it.substringAfter(':').toLongOrNull() }.toSet()
                    val candidatePaths = app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                        .filter { (it.idea != null && it.idea in ideaIds) || (it.note != null && it.note in noteIds) }
                        .map { it.path }
                    app.db.yiqi.transaction {
                        ideaIds.forEach { id ->
                            app.db.yiqi.attachmentsQueries.deleteForIdea(id)
                            app.db.yiqi.ideasQueries.deleteIdeaHard(id)
                        }
                        noteIds.forEach { id ->
                            app.db.yiqi.attachmentsQueries.deleteForNote(id)
                            app.db.yiqi.project_notesQueries.deleteForNoteHard(id)
                            app.db.yiqi.notesQueries.deleteNoteHard(id)
                        }
                        taskIds.forEach { id ->
                            app.db.yiqi.remindersQueries.deleteForTask(id)
                            app.db.yiqi.subsQueries.deleteForTask(id)
                            app.db.yiqi.tagsQueries.deleteForTask(id)
                            app.db.yiqi.tasksQueries.deleteTaskHard(id)
                        }
                        habitIds.forEach { id ->
                            app.db.yiqi.habit_logsQueries.deleteForHabit(id)
                            app.db.yiqi.habitsQueries.deleteHabitHard(id)
                        }
                        projectIds.forEach { pid ->
                            ProjectActions.purgeProjectHardInTx(app.db, pid, now)
                        }
                    }
                    NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, candidatePaths)
                }
                selectedKeys = emptySet()
                onBump()
            } finally {
                clearing = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            title = { Text(if (selecting) "已选 ${selectedKeys.size} 项" else "回收站", fontWeight = FontWeight.SemiBold) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            actions = {
                if (visibleAny && !selecting) {
                    TextButton(onClick = { selectedKeys = visibleKeys.toSet() }) { Text("选择") }
                }
                TextButton(
                    enabled = totalCount > 0 && !trashBusy,
                    onClick = {
                        if (clearing || dissolve?.hasBusy() == true) return@TextButton
                        confirmEmpty = true
                    },
                ) {
                    Text(
                        if (clearing) "清空中…" else "清空",
                        color = if (totalCount > 0 && !trashBusy) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                    )
                }
            },
        )
        if (totalCount > 0) {
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                ) {
                    Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box(Modifier.padding(vertical = 10.dp)) {
                                if (query.isEmpty()) Text("搜索已删除内容…", fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                inner()
                            }
                        },
                    )
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.Close, "清空", Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        if (app.isTrashAutoPurgeEnabled()) {
            Text(
                "已开启 30 天自动清理：超过 30 天的回收站项目将自动永久移除",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        if (totalCount > 0) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                // 全圆角糖果胶囊 + 四域糖果色，项目独立筛选
                val trashCandy = listOf(
                    Toy.lavender to Toy.lavenderDeep,
                    Toy.sunny to Toy.sunnyDeep,
                    Toy.sky to Toy.macaronBlueDeep,
                    Toy.mint to Toy.macaronMintDeep,
                    Toy.coral to Toy.macaronCoralDeep,
                    Toy.sky to Toy.macaronBlueDeep,
                )
                listOf(
                    0 to "全部 $totalCount",
                    1 to "想法${if (ideas.isNotEmpty()) " ${ideas.size}" else ""}",
                    2 to "待办${if (tasks.isNotEmpty()) " ${tasks.size}" else ""}",
                    3 to "习惯${if (habits.isNotEmpty()) " ${habits.size}" else ""}",
                    4 to "记事${if (notes.isNotEmpty()) " ${notes.size}" else ""}",
                    5 to "项目${if (projects.isNotEmpty()) " ${projects.size}" else ""}",
                ).forEach { (idx, label) ->
                    val (fill, ink) = trashCandy[idx]
                    ToyChoicePill(
                        label = label,
                        selected = filter == idx,
                        onClick = { filter = idx },
                        selectedFill = fill,
                        selectedText = ink,
                    )
                }
            }
        }
        if (!visibleAny) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    YiqiMascot(mood = MascotMood.IDLE, size = 84.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        when {
                            totalCount == 0 -> "回收站是空的"
                            q.isNotEmpty() -> "没有匹配「$q」的已删除项目"
                            else -> "该分类下暂无已删除项目"
                        },
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
                if (showIdeas) {
                    fIdeas.forEach { idea ->
                        val k = "i:${idea._id}"
                        item("i-${idea._id}") {
                            val preview = idea.content.lineSequence().firstOrNull { it.isNotBlank() } ?: "（附件想法）"
                            TrashRowCard(
                                dissolveKey = "trash-i-${idea._id}",
                                domain = 1,
                                title = preview,
                                deletedText = "删除于 " + Ui.dateHead(idea.deleted),
                                selecting = selecting,
                                selected = k in selectedKeys,
                                onToggleSelect = { toggleKey(k) },
                                onRestore = {
                                    val now = System.currentTimeMillis()
                                    app.db.yiqi.transaction {
                                        IdeaActions.restoreIdea(app.db, idea._id, now)
                                        app.db.yiqi.attachmentsQueries.restoreForIdea(now, idea._id)
                                    }
                                    onBump()
                                },
                                onPurge = { purgeIdea = idea },
                            )
                        }
                    }
                }
                if (showTasks) {
                    fTasks.forEach { t ->
                        val k = "t:${t._id}"
                        item("t-${t._id}") {
                            TrashRowCard(
                                dissolveKey = "trash-t-${t._id}",
                                domain = 2,
                                title = t.title,
                                deletedText = "删除于 " + Ui.dateHead(t.deleted),
                                selecting = selecting,
                                selected = k in selectedKeys,
                                onToggleSelect = { toggleKey(k) },
                                onRestore = {
                                    ProjectActions.restoreMainTask(app.db, t._id, System.currentTimeMillis())
                                    Reminders.rescheduleAll(app)
                                    onBump()
                                },
                                onPurge = { purgeTask = t },
                            )
                        }
                    }
                }
                if (showHabits) {
                    fHabits.forEach { h ->
                        val k = "h:${h._id}"
                        item("h-${h._id}") {
                            TrashRowCard(
                                dissolveKey = "trash-h-${h._id}",
                                domain = 3,
                                title = h.title,
                                deletedText = "删除于 " + Ui.dateHead(h.deleted),
                                selecting = selecting,
                                selected = k in selectedKeys,
                                onToggleSelect = { toggleKey(k) },
                                onRestore = {
                                    app.db.yiqi.habitsQueries.restoreHabit(System.currentTimeMillis(), h._id)
                                    Reminders.rescheduleAll(app)
                                    onBump()
                                },
                                onPurge = { purgeHabit = h },
                            )
                        }
                    }
                }
                if (showNotes) {
                    fNotes.forEach { n ->
                        val k = "n:${n._id}"
                        item("n-${n._id}") {
                            TrashRowCard(
                                dissolveKey = "trash-n-${n._id}",
                                domain = 4,
                                title = n.title.ifBlank { "(无标题)" },
                                deletedText = "删除于 " + Ui.dateHead(n.deleted),
                                selecting = selecting,
                                selected = k in selectedKeys,
                                onToggleSelect = { toggleKey(k) },
                                onRestore = {
                                    app.db.yiqi.notesQueries.restoreNote(System.currentTimeMillis(), n._id)
                                    onBump()
                                },
                                onPurge = { purgeNote = n },
                            )
                        }
                    }
                }
                if (showProjects) {
                    fProjects.forEach { p ->
                        val k = "p:${p._id}"
                        item("p-${p._id}") {
                            TrashRowCard(
                                dissolveKey = "trash-p-${p._id}",
                                domain = 2,
                                domainLabel = "项目",
                                title = p.title,
                                deletedText = "删除于 " + Ui.dateHead(p.deleted),
                                selecting = selecting,
                                selected = k in selectedKeys,
                                onToggleSelect = { toggleKey(k) },
                                onRestore = {
                                    io.github.wufei.yiqi.core.ProjectActions.restoreProject(app.db, p._id, true, System.currentTimeMillis())
                                    Reminders.rescheduleAll(app)
                                    onBump()
                                },
                                onPurge = { purgeProject = p },
                            )
                        }
                    }
                }
            }
        }
        if (selecting) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { selectedKeys = visibleKeys.toSet() }) { Text("全选", maxLines = 1) }
                TextButton(onClick = { batchRestore() }) { Text("批量恢复", maxLines = 1) }
                TextButton(onClick = { confirmBatchPurge = true }) { Text("永久删除", color = MaterialTheme.colorScheme.error, maxLines = 1) }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { selectedKeys = emptySet() }) { Icon(Icons.Filled.Close, "退出选择") }
            }
        }
    }
    if (confirmBatchPurge) {
        AlertDialog(
            onDismissRequest = { confirmBatchPurge = false },
            title = { Text("批量永久删除") },
            text = { Text("彻底删除选中的 ${selectedKeys.size} 项内容（含对应附件媒体），不可恢复。确定吗？") },
            confirmButton = {
                TextButton(onClick = { confirmBatchPurge = false; batchPurge() }) {
                    Text("永久删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmBatchPurge = false }) { Text("取消") } },
        )
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("清空回收站") },
            text = { Text("彻底删除回收站里的全部想法、待办、项目、习惯和记事（含附件媒体），不可恢复。确定清空吗？") },
            confirmButton = {
                TextButton(
                    enabled = !trashBusy,
                    onClick = {
                        if (trashBusy || dissolve?.hasBusy() == true) return@TextButton
                        confirmEmpty = false
                        clearing = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val deletedNoteIds = app.db.yiqi.notesQueries.selectAllNotes().executeAsList()
                                        .filter { it.deleted != 0L }.map { it._id }.toSet()
                                    val deletedIdeaIds = app.db.yiqi.ideasQueries.selectAllIdeas().executeAsList()
                                        .filter { it.deleted != 0L }.map { it._id }.toSet()
                                    val allAttachments = app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                                    val deletedAttachmentIds = allAttachments.filter { it.deleted != 0L }.map { it._id }
                                    val candidatePaths = allAttachments
                                        .filter { (it.note != null && it.note in deletedNoteIds) || (it.idea != null && it.idea in deletedIdeaIds) || it.deleted != 0L }
                                        .map { it.path }
                                    val now = System.currentTimeMillis()
                                    val deletedProjectIds = app.db.yiqi.projectsQueries.selectAllProjects().executeAsList()
                                        .filter { it.deleted != 0L }.map { it._id }
                                    app.db.yiqi.transaction {
                                        app.db.yiqi.tasksQueries.deleteOrphanReminders()
                                        app.db.yiqi.tasksQueries.deleteOrphanSubs()
                                        app.db.yiqi.tasksQueries.deleteOrphanTags()
                                        app.db.yiqi.tasksQueries.purgeDeletedTasks()
                                        app.db.yiqi.notesQueries.deleteOrphanAttachments()
                                        app.db.yiqi.notesQueries.purgeDeletedNotes()
                                        app.db.yiqi.ideasQueries.deleteOrphanIdeaAttachments()
                                        app.db.yiqi.ideasQueries.purgeDeletedIdeas()
                                        app.db.yiqi.habit_logsQueries.deleteOrphanHabitLogs()
                                        app.db.yiqi.habitsQueries.purgeDeletedHabits()
                                        deletedProjectIds.forEach { pid ->
                                            ProjectActions.purgeProjectHardInTx(app.db, pid, now)
                                        }
                                        deletedNoteIds.forEach { nid ->
                                            app.db.yiqi.project_notesQueries.deleteForNoteHard(nid)
                                        }
                                        app.db.yiqi.project_notesQueries.purgeDeletedProjectNotes()
                                        app.db.yiqi.projectsQueries.purgeDeletedProjects()
                                        deletedAttachmentIds.forEach { attId ->
                                            app.db.yiqi.attachmentsQueries.deleteAttachment(attId)
                                        }
                                    }
                                    NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, candidatePaths)
                                }
                                selectedKeys = emptySet()
                                onBump()
                            } finally {
                                clearing = false
                            }
                        }
                    },
                ) {
                    Text(
                        if (clearing) "正在清空…" else "清空",
                        color = if (trashBusy) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }, enabled = !clearing) { Text("取消") } },
        )
    }
    purgeIdea?.let { idea ->
        val preview = idea.content.lineSequence().firstOrNull { it.isNotBlank() }?.take(24) ?: "这条想法"
        AlertDialog(
            onDismissRequest = { purgeIdea = null },
            title = { Text("永久删除") },
            text = { Text("彻底删除想法「$preview」？关联附件一并清理，不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    if (clearing) return@TextButton
                    purgeIdea = null
                    val commit: () -> Unit = {
                        clearing = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val candidatePaths = app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                                        .filter { it.idea == idea._id }.map { it.path }
                                    app.db.yiqi.transaction {
                                        app.db.yiqi.attachmentsQueries.deleteForIdea(idea._id)
                                        app.db.yiqi.ideasQueries.deleteIdeaHard(idea._id)
                                    }
                                    NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, candidatePaths)
                                }
                                selectedKeys = selectedKeys - "i:${idea._id}"
                                onBump()
                            } finally {
                                clearing = false
                            }
                        }
                    }
                    if (dissolve != null) dissolve.trigger("trash-i-${idea._id}", DissolvePreset.DUST, commit) else commit()
                }) { Text("永久删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { purgeIdea = null }) { Text("取消") } },
        )
    }
    purgeTask?.let { t ->
        AlertDialog(
            onDismissRequest = { purgeTask = null },
            title = { Text("永久删除") },
            text = { Text("彻底删除「${t.title}」？不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    if (clearing) return@TextButton
                    purgeTask = null
                    val commit: () -> Unit = {
                        clearing = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    app.db.yiqi.transaction {
                                        app.db.yiqi.remindersQueries.deleteForTask(t._id)
                                        app.db.yiqi.subsQueries.deleteForTask(t._id)
                                        app.db.yiqi.tagsQueries.deleteForTask(t._id)
                                        app.db.yiqi.tasksQueries.deleteTaskHard(t._id)
                                    }
                                }
                                selectedKeys = selectedKeys - "t:${t._id}"
                                onBump()
                            } finally {
                                clearing = false
                            }
                        }
                    }
                    if (dissolve != null) dissolve.trigger("trash-t-${t._id}", DissolvePreset.SHATTER, commit) else commit()
                }) { Text("永久删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { purgeTask = null }) { Text("取消") } },
        )
    }
    purgeHabit?.let { h ->
        AlertDialog(
            onDismissRequest = { purgeHabit = null },
            title = { Text("永久删除") },
            text = { Text("彻底删除习惯「${h.title}」及全部打卡记录？不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    purgeHabit = null
                    val commit = {
                        app.db.yiqi.transaction {
                            app.db.yiqi.habit_logsQueries.deleteForHabit(h._id)
                            app.db.yiqi.habitsQueries.deleteHabitHard(h._id)
                        }
                        onBump()
                    }
                    if (dissolve != null) dissolve.trigger("trash-h-${h._id}", DissolvePreset.SHATTER, commit) else commit()
                }) { Text("永久删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { purgeHabit = null }) { Text("取消") } },
        )
    }
    purgeNote?.let { n ->
        AlertDialog(
            onDismissRequest = { purgeNote = null },
            title = { Text("永久删除") },
            text = { Text("彻底删除「${n.title.ifBlank { "(无标题)" }}」？附件媒体一并删除，不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    if (clearing) return@TextButton
                    purgeNote = null
                    val commit: () -> Unit = {
                        clearing = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val candidatePaths = app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                                        .filter { it.note == n._id }.map { it.path }
                                    app.db.yiqi.transaction {
                                        app.db.yiqi.attachmentsQueries.deleteForNote(n._id)
                                        app.db.yiqi.project_notesQueries.deleteForNoteHard(n._id)
                                        app.db.yiqi.notesQueries.deleteNoteHard(n._id)
                                    }
                                    NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, candidatePaths)
                                }
                                selectedKeys = selectedKeys - "n:${n._id}"
                                onBump()
                            } finally {
                                clearing = false
                            }
                        }
                    }
                    if (dissolve != null) dissolve.trigger("trash-n-${n._id}", DissolvePreset.SHATTER, commit) else commit()
                }) { Text("永久删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { purgeNote = null }) { Text("取消") } },
        )
    }
    purgeProject?.let { p ->
        AlertDialog(
            onDismissRequest = { purgeProject = null },
            title = { Text("永久删除") },
            text = { Text("彻底删除项目「${p.title}」及名下已删除的主任务（含提醒与子任务）？不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    if (clearing) return@TextButton
                    purgeProject = null
                    val commit: () -> Unit = {
                        clearing = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val now = System.currentTimeMillis()
                                    app.db.yiqi.transaction {
                                        ProjectActions.purgeProjectHardInTx(app.db, p._id, now)
                                    }
                                }
                                selectedKeys = selectedKeys - "p:${p._id}"
                                onBump()
                            } finally {
                                clearing = false
                            }
                        }
                    }
                    if (dissolve != null) dissolve.trigger("trash-p-${p._id}", DissolvePreset.SHATTER, commit) else commit()
                }) { Text("永久删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { purgeProject = null }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrashRowCard(
    dissolveKey: String,
    domain: Int, // 1 想法 2 待办 3 习惯 4 记事
    title: String,
    deletedText: String,
    domainLabel: String? = null,
    selecting: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    // 四域糖果色小标签：一眼扫出每条回收站项目属于哪个域；toyTint 深色下自动降为低透明底 + 亮糖果字
    val (kind, domainName) = when (domain) {
        1 -> ToyKind.SUNNY to "想法"
        2 -> ToyKind.SKY to "待办"
        3 -> ToyKind.MINT to "习惯"
        else -> ToyKind.CORAL to "记事"
    }
    val tagLabel = domainLabel ?: domainName
    val tagTint = toyTint(kind)
    androidx.compose.material3.Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .dissolvable(dissolveKey)
            .combinedClickable(
                onClick = { if (selecting) onToggleSelect() },
                onLongClick = onToggleSelect,
            ),
    ) {
        val busy = LocalDissolveController.current?.isBusy(dissolveKey) == true
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    Checkbox(checked = selected, onCheckedChange = { onToggleSelect() })
                    Spacer(Modifier.width(4.dp))
                }
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(tagTint.fill)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(tagLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tagTint.content)
                }
                Spacer(Modifier.width(8.dp))
                Text(deletedText, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
            if (!selecting) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onRestore,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) { Text("恢复") }
                    TextButton(
                        onClick = onPurge,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) { Text("永久删除", color = MaterialTheme.colorScheme.error) }
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
