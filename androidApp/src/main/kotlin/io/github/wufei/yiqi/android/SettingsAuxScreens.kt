package io.github.wufei.yiqi.android

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Tasks
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import io.github.wufei.yiqi.notes.NoteUtils

@Composable
internal fun SettingsSectionTitle(title: String) {
    Text(
        title,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 12.dp, bottom = 6.dp),
    )
}

@Composable
internal fun SettingsGroupCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    androidx.compose.material3.Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
        modifier = Modifier.fillMaxWidth(),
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
    var refreshTick by remember { mutableStateOf(0) }
    val files = remember(refreshTick) { AutoBackup.list(app.autoBackupDir) }
    var confirmRestore by remember { mutableStateOf<File?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("本地自动备份（最近 ${AutoBackup.DEFAULT_MAX_KEEP} 份）") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (notice != null) {
                    Text(notice!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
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
                                Text(f.name.removePrefix(AutoBackup.PREFIX).removeSuffix(AutoBackup.SUFFIX), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "${(f.length() / 1024L).coerceAtLeast(1L)} KB",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            TextButton(onClick = { confirmRestore = f }) { Text("恢复") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching { app.runAutoBackupNow() }
                    .onSuccess {
                        notice = "已生成：${it.name}"
                        refreshTick++
                    }
                    .onFailure { notice = "备份失败：${it.message}" }
            }) { Text("立即备份") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )

    confirmRestore?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("恢复此自动备份？") },
            text = { Text("将从 ${target.name} 恢复全部任务与记事，恢复前会自动保存当前数据的安全副本。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    runCatching {
                        val safetyFile = File(app.getExternalFilesDir(null) ?: app.filesDir, "pre-restore-" + Backup.fileName(System.currentTimeMillis()))
                        safetyFile.outputStream().use { out ->
                            Backup.exportTo(out, app.db, app.collectStylePrefs()) { name -> app.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
                        }
                        val result = Backup.importFrom(target.readBytes(), app.db, app.mediaDir, safetyFile.absolutePath)
                        result.settings?.jsonObject?.forEach { (k, v) ->
                            if (k.startsWith("list_color:") || k.startsWith("list_icon:")) {
                                app.prefs.edit().putInt(k, (v as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0).apply()
                            }
                        }
                        Recurrence.expand(app.db, System.currentTimeMillis())
                        app.ensureUnfiledList()
                        Reminders.rescheduleAll(context)
                        result
                    }.onSuccess { result ->
                        onRestored("已从自动备份恢复 ${result.tasks} 条任务、${result.notes} 条记事")
                    }.onFailure { e ->
                        notice = "恢复失败：${e.message}"
                    }
                }) { Text("确认恢复", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("取消") } },
        )
    }
}

/** 回收站：任务与记事的软删行，恢复或永久删除；「清空」连附件媒体一起清——清空与永久删除都先弹确认。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(dataVersion: Int, onBump: () -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val dissolve = LocalDissolveController.current
    val tasks = remember(dataVersion) { app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted != 0L } }
    val notes = remember(dataVersion) { app.db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted != 0L } }
    var confirmEmpty by remember { mutableStateOf(false) }
    var purgeTask by remember { mutableStateOf<Tasks?>(null) }
    var purgeNote by remember { mutableStateOf<Notes?>(null) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            title = { Text("回收站", fontWeight = FontWeight.SemiBold) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            actions = {
                TextButton(
                    enabled = tasks.isNotEmpty() || notes.isNotEmpty(),
                    onClick = { confirmEmpty = true },
                ) { Text("清空", color = if (tasks.isNotEmpty() || notes.isNotEmpty()) Pal.danger else MaterialTheme.colorScheme.outline) }
            },
        )
        if (app.isTrashAutoPurgeEnabled()) {
            Text(
                "已开启 30 天自动清理：超过 30 天的回收站项目将自动永久移除",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        if (tasks.isEmpty() && notes.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    YiqiMascot(mood = MascotMood.IDLE, size = 84.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("回收站是空的", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
                tasks.forEach { t ->
                    item("t-${t._id}") {
                        androidx.compose.material3.Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = Pal.softCardBorder(MaterialTheme.colorScheme),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).dissolvable("trash-t-${t._id}"),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 6.dp)) {
                                Text(t.title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(2.dp))
                                Text("任务 · 删除于 " + Ui.dateHead(t.deleted), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                                ) {
                                    TextButton(onClick = {
                                        app.db.yiqi.tasksQueries.restoreTask(System.currentTimeMillis(), t._id)
                                        Reminders.rescheduleAll(app)
                                        onBump()
                                    }) { Text("恢复") }
                                    TextButton(onClick = { purgeTask = t }) { Text("永久删除", color = Pal.danger) }
                                }
                            }
                        }
                    }
                }
                notes.forEach { n ->
                    item("n-${n._id}") {
                        androidx.compose.material3.Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = Pal.softCardBorder(MaterialTheme.colorScheme),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).dissolvable("trash-n-${n._id}"),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 6.dp)) {
                                Text(n.title.ifBlank { "(无标题)" }, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(2.dp))
                                Text("记事 · 删除于 " + Ui.dateHead(n.deleted), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                                ) {
                                    TextButton(onClick = {
                                        app.db.yiqi.notesQueries.restoreNote(System.currentTimeMillis(), n._id)
                                        onBump()
                                    }) { Text("恢复") }
                                    TextButton(onClick = { purgeNote = n }) { Text("永久删除", color = Pal.danger) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("清空回收站") },
            text = { Text("彻底删除回收站里的全部任务和记事（含附件媒体），不可恢复。确定清空吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    val deletedNoteIds = app.db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted != 0L }.map { it._id }.toSet()
                    val candidatePaths = app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                        .filter { it.note in deletedNoteIds }
                        .map { it.path }
                    app.db.yiqi.transaction {
                        app.db.yiqi.tasksQueries.deleteOrphanReminders()
                        app.db.yiqi.tasksQueries.deleteOrphanSubs()
                        app.db.yiqi.tasksQueries.deleteOrphanTags()
                        app.db.yiqi.tasksQueries.purgeDeletedTasks()
                        app.db.yiqi.notesQueries.deleteOrphanAttachments()
                        app.db.yiqi.notesQueries.purgeDeletedNotes()
                    }
                    NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, candidatePaths)
                    onBump()
                }) { Text("清空", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("取消") } },
        )
    }
    purgeTask?.let { t ->
        AlertDialog(
            onDismissRequest = { purgeTask = null },
            title = { Text("永久删除") },
            text = { Text("彻底删除「${t.title}」？不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    purgeTask = null
                    val commit = {
                        app.db.yiqi.remindersQueries.deleteForTask(t._id)
                        app.db.yiqi.subsQueries.deleteForTask(t._id)
                        app.db.yiqi.tagsQueries.deleteForTask(t._id)
                        app.db.yiqi.tasksQueries.deleteTaskHard(t._id)
                        onBump()
                    }
                    if (dissolve != null) dissolve.trigger("trash-t-${t._id}", DissolvePreset.SHATTER, commit) else commit()
                }) { Text("永久删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { purgeTask = null }) { Text("取消") } },
        )
    }
    purgeNote?.let { n ->
        AlertDialog(
            onDismissRequest = { purgeNote = null },
            title = { Text("永久删除") },
            text = { Text("彻底删除「${n.title.ifBlank { "(无标题)" }}」？附件媒体一并删除，不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    purgeNote = null
                    val commit = {
                        val candidatePaths = app.db.yiqi.attachmentsQueries.selectForNote(n._id).executeAsList().map { it.path }
                        app.db.yiqi.transaction {
                            app.db.yiqi.attachmentsQueries.deleteForNote(n._id)
                            app.db.yiqi.notesQueries.deleteNoteHard(n._id)
                        }
                        NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, candidatePaths)
                        onBump()
                    }
                    if (dissolve != null) dissolve.trigger("trash-n-${n._id}", DissolvePreset.SHATTER, commit) else commit()
                }) { Text("永久删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { purgeNote = null }) { Text("取消") } },
        )
    }
}
