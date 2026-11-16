package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.AppInfo
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.db.Lists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 新建记事清单（支持选色，与 Android 一致）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewListDialog(onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var colorIdx by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("新建记事清单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, placeholder = { Text("清单名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pal.listColors.forEachIndexed { idx, c ->
                        Box(
                            Modifier.size(26.dp).clip(CircleShape).background(c)
                                .border(if (idx == colorIdx) 2.5.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .clickable { colorIdx = idx },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (idx == colorIdx) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = Color.White)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) {
                    DesktopApp.db.yiqi.listsQueries.insertList(
                        name.trim(), Pal.listColors[colorIdx].toArgb().toLong(), 0L, 2L,
                        UUID.randomUUID().toString(), System.currentTimeMillis(),
                    )
                    DesktopApp.bump()
                    onDone()
                }
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("取消") } },
    )
}

/** 清单管理：置顶 / 重命名 / 改色 / 删除（删除时记事与遗留待办回落，系统「未分类」保护）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManageListsDialog(onClose: () -> Unit) {
    val db = DesktopApp.db
    val version = DesktopApp.dataVersion.value
    val lists = remember(version) {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.uuid != UNFILED_LIST_UUID }
            .sortedWith(compareByDescending<Lists> { it.pin }.thenBy { it.sort })
    }
    var renaming by remember { mutableStateOf<Long?>(null) }
    var renameText by remember { mutableStateOf("") }
    var colorFor by remember { mutableStateOf<Lists?>(null) }
    var deleting by remember { mutableStateOf<Lists?>(null) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("管理清单") },
        text = {
            Column(
                Modifier.width(460.dp).heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (lists.isEmpty()) Text("还没有自定义清单", color = MaterialTheme.colorScheme.outline)
                lists.forEach { l ->
                    if (renaming == l._id) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(renameText, { renameText = it }, singleLine = true, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                if (renameText.isNotBlank()) {
                                    db.yiqi.listsQueries.renameList(renameText.trim(), System.currentTimeMillis(), l._id)
                                    DesktopApp.bump()
                                }
                                renaming = null
                            }) { Text("保存") }
                            TextButton(onClick = { renaming = null }) { Text("取消") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Box(
                                Modifier.size(14.dp).clip(CircleShape).background(Color(l.color.toInt()))
                                    .clickable { colorFor = l },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(l.name, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                db.yiqi.listsQueries.setListPin(if (l.pin == 0L) 1L else 0L, System.currentTimeMillis(), l._id)
                                DesktopApp.bump()
                            }) { Text(if (l.pin == 0L) "置顶" else "取消置顶") }
                            TextButton(onClick = { renaming = l._id; renameText = l.name }) { Text("重命名") }
                            TextButton(onClick = { deleting = l }) { Text("删除", color = Pal.danger) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )

    colorFor?.let { l ->
        AlertDialog(
            onDismissRequest = { colorFor = null },
            title = { Text("选择颜色 · ${l.name}") },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pal.listColors.forEach { c ->
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(c)
                                .clickable {
                                    db.yiqi.listsQueries.setListColor(c.toArgb().toLong(), l._id)
                                    DesktopApp.bump()
                                    colorFor = null
                                },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { colorFor = null }) { Text("取消") } },
        )
    }

    deleting?.let { l ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除清单") },
            text = { Text("删除「${l.name}」？其中的记事会回落到「未分类」，不会丢失。") },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    db.yiqi.listsQueries.unassignTasks(now, l._id)
                    db.yiqi.notesQueries.moveNotesList(DesktopApp.unfiledListId(), now, l._id)
                    db.yiqi.listsQueries.tombstoneList(now, now, l._id)
                    DesktopApp.bump()
                    deleting = null
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

/** 回收站：查看软删的待办与记事，支持恢复、彻底删除、清空。 */
@Composable
fun TrashDialog(onClose: () -> Unit) {
    val db = DesktopApp.db
    val version = DesktopApp.dataVersion.value
    val deletedTasks = remember(version) {
        db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted != 0L }.sortedByDescending { it.deleted }
    }
    val deletedNotes = remember(version) {
        db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted != 0L }.sortedByDescending { it.deleted }
    }
    var tab by remember { mutableIntStateOf(0) } // 0 待办 1 记事

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("回收站") },
        text = {
            Column(Modifier.width(480.dp).heightIn(max = 460.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(tab == 0, { tab = 0 }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                        Text("待办 (${deletedTasks.size})")
                    }
                    SegmentedButton(tab == 1, { tab = 1 }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                        Text("记事 (${deletedNotes.size})")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (tab == 0) {
                        if (deletedTasks.isEmpty()) Text("回收站里没有待办", color = MaterialTheme.colorScheme.outline)
                        deletedTasks.forEach { t ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(t.title.ifBlank { "（无标题）" }, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    db.yiqi.tasksQueries.restoreTask(System.currentTimeMillis(), t._id)
                                    DesktopApp.bump()
                                }) { Text("恢复") }
                                TextButton(onClick = {
                                    db.yiqi.remindersQueries.deleteForTask(t._id)
                                    db.yiqi.subsQueries.deleteForTask(t._id)
                                    db.yiqi.tagsQueries.deleteForTask(t._id)
                                    db.yiqi.tasksQueries.deleteTaskHard(t._id)
                                    DesktopApp.bump()
                                }) { Text("彻底删除", color = Pal.danger) }
                            }
                        }
                    } else {
                        if (deletedNotes.isEmpty()) Text("回收站里没有记事", color = MaterialTheme.colorScheme.outline)
                        deletedNotes.forEach { n ->
                            val preview = n.title.ifBlank { n.body.lineSequence().firstOrNull().orEmpty() }.ifBlank { "（空记事）" }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(preview, modifier = Modifier.weight(1f), maxLines = 1)
                                TextButton(onClick = {
                                    db.yiqi.notesQueries.restoreNote(System.currentTimeMillis(), n._id)
                                    DesktopApp.bump()
                                }) { Text("恢复") }
                                TextButton(onClick = {
                                    db.yiqi.attachmentsQueries.deleteForNote(n._id)
                                    db.yiqi.notesQueries.deleteNoteHard(n._id)
                                    DesktopApp.bump()
                                }) { Text("彻底删除", color = Pal.danger) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } },
        dismissButton = {
            if (deletedTasks.isNotEmpty() || deletedNotes.isNotEmpty()) {
                TextButton(onClick = {
                    db.yiqi.tasksQueries.deleteOrphanReminders()
                    db.yiqi.tasksQueries.deleteOrphanSubs()
                    db.yiqi.tasksQueries.deleteOrphanTags()
                    db.yiqi.tasksQueries.purgeDeletedTasks()
                    db.yiqi.notesQueries.deleteOrphanAttachments()
                    db.yiqi.notesQueries.purgeDeletedNotes()
                    DesktopApp.bump()
                }) { Text("清空回收站", color = Pal.danger) }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(onOpenTrash: () -> Unit, onClose: () -> Unit) {
    var showTitle by remember { mutableStateOf(DesktopApp.prefShowTitle()) }
    var message by remember { mutableStateOf("") }
    var autostart by remember { mutableStateOf(DesktopApp.autostartEnabled()) }
    var autostartMsg by remember { mutableStateOf("") }
    var showAbout by remember { mutableStateOf(false) }
    val canAutostart = remember { DesktopApp.launcherPath() != null }
    val scope = rememberCoroutineScope()

    if (showAbout) {
        val version = remember {
            checkNotNull(DesktopApp::class.java.getResource("/yiqi-version.txt")).readText(Charsets.UTF_8).trim()
        }
        val brandIcon = remember { loadWindowIcon() }
        AlertDialog(
            onDismissRequest = { showAbout = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (brandIcon != null) {
                            Image(bitmap = brandIcon, contentDescription = null, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(AppInfo.appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider()
                    AboutRow("版本", version)
                    AboutRow("开发者", AppInfo.developerName)
                    AboutRow("隐私", AppInfo.privacyNote)
                }
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("关闭") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("设置") },
        text = {
            Column(
                Modifier.width(440.dp).heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("外观主题", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("跟随系统", "浅色", "深色").forEachIndexed { idx, label ->
                        SegmentedButton(
                            selected = Pal.themeMode == idx,
                            onClick = {
                                Pal.themeMode = idx
                                DesktopApp.setPref("theme_mode", idx.toString())
                            },
                            shape = SegmentedButtonDefaults.itemShape(idx, 3),
                        ) { Text(label, fontSize = 12.sp) }
                    }
                }
                Text("强调色", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pal.accentPresets.forEachIndexed { idx, c ->
                        Box(
                            Modifier.size(26.dp).clip(CircleShape).background(c)
                                .border(if (idx == Pal.accentIndex) 2.5.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .clickable {
                                    Pal.accentIndex = idx
                                    DesktopApp.setPref("accent", idx.toString())
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (idx == Pal.accentIndex) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = Color.White)
                        }
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                    DesktopApp.setPref("show_title", (!showTitle).toString())
                    showTitle = !showTitle
                }) {
                    Checkbox(showTitle, onCheckedChange = {
                        DesktopApp.setPref("show_title", (!showTitle).toString())
                        showTitle = !showTitle
                    })
                    Text("通知显示任务标题")
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = canAutostart) {
                    if (DesktopApp.setAutostart(!autostart)) { autostart = !autostart; autostartMsg = "" }
                    else autostartMsg = "写入注册表失败"
                }) {
                    Checkbox(autostart, enabled = canAutostart, onCheckedChange = {
                        if (DesktopApp.setAutostart(!autostart)) { autostart = !autostart; autostartMsg = "" }
                        else autostartMsg = "写入注册表失败"
                    })
                    Text("开机自启")
                }
                if (!canAutostart) Text("开机自启仅安装版可用（当前从 Gradle 运行）", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                if (autostartMsg.isNotBlank()) Text(autostartMsg, fontSize = 11.sp, color = Pal.danger)
                Text("全局快捷键：Ctrl+Alt+Y 唤起窗口并聚焦快速添加", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        scope.launch(Dispatchers.Swing) {
                            val chooser = javax.swing.JFileChooser()
                            if (chooser.showSaveDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                                val picked = chooser.selectedFile
                                val target = if (picked.name.endsWith(".zip", ignoreCase = true)) picked else File(picked.absolutePath + ".zip")
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        target.outputStream().use { out ->
                                            Backup.exportTo(out, DesktopApp.db) { name -> DesktopApp.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
                                        }
                                    }
                                    message = "已导出：${target.name}"
                                }.onFailure { message = "导出失败：${it.message}" }
                            }
                        }
                    }) { Text("导出备份") }
                    TextButton(onClick = {
                        scope.launch(Dispatchers.Swing) {
                            val chooser = javax.swing.JFileChooser()
                            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                                val selected = chooser.selectedFile
                                runCatching {
                                    val result = withContext(Dispatchers.IO) {
                                        val bytes = selected.readBytes()
                                        val safety = File(DesktopApp.dataDir, "pre-import-" + Backup.fileName(System.currentTimeMillis()))
                                        safety.outputStream().use { out ->
                                            Backup.exportTo(out, DesktopApp.db) { name -> DesktopApp.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
                                        }
                                        val res = Backup.importFrom(bytes, DesktopApp.db, DesktopApp.mediaDir, safety.absolutePath)
                                        DesktopApp.ensureUnfiledList()
                                        Recurrence.expand(DesktopApp.db, System.currentTimeMillis())
                                        res
                                    }
                                    DesktopApp.bump()
                                    message = "已导入 ${result.tasks} 条任务\n副本：${result.safety}"
                                }.onFailure { message = "导入失败：${it.message}" }
                            }
                        }
                    }) { Text("导入备份") }
                }
                if (message.isNotBlank()) Text(message, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { onClose(); onOpenTrash() }) { Text("回收站") }
                    TextButton(onClick = { showAbout = true }) { Text("关于意栖") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(52.dp))
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}
