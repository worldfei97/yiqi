package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.AppInfo
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.Recurrence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import java.io.File

/** Windows 宽屏设置主工作区（分组柔彩卡片，不再挤在窄弹窗里）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPane() {
    var showTitle by remember { mutableStateOf(DesktopApp.prefShowTitle()) }
    var strongReminder by remember { mutableStateOf(DesktopApp.prefStrongReminder()) }
    var alarmDuration by remember { mutableIntStateOf(DesktopApp.prefAlarmDurationSec()) }
    var message by remember { mutableStateOf("") }
    var autostart by remember { mutableStateOf(DesktopApp.autostartEnabled()) }
    var autostartMsg by remember { mutableStateOf("") }
    val canAutostart = remember { DesktopApp.launcherPath() != null }
    val scope = rememberCoroutineScope()
    val appVersion = remember {
        checkNotNull(DesktopApp::class.java.getResource("/yiqi-version.txt")).readText(Charsets.UTF_8).trim()
    }
    val divColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("设置", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)

            // 一、外观与动效
            SettingsSectionLabel("外观与动效")
            SettingsGroupCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("外观主题", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("跟随系统时会自动响应 Windows 浅色/深色切换", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        SingleChoiceSegmentedButtonRow(Modifier.width(240.dp)) {
                            listOf("跟随系统", "浅色", "深色").forEachIndexed { idx, label ->
                                SegmentedButton(
                                    selected = Pal.themeMode == idx,
                                    onClick = {
                                        Pal.themeMode = idx
                                        DesktopApp.setPref("theme_mode", idx.toString())
                                    },
                                    icon = {},
                                    shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                ) { Text(label, fontSize = 12.sp) }
                            }
                        }
                    }
                    HorizontalDivider(color = divColor)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("强调色（实时联动品牌图标与柔彩底色）", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Pal.accentPresets.forEachIndexed { idx, c ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(
                                        Modifier.size(30.dp).clip(CircleShape).background(c)
                                            .border(if (idx == Pal.accentIndex) 2.5.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                            .clickable {
                                                Pal.accentIndex = idx
                                                DesktopApp.setPref("accent", idx.toString())
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (idx == Pal.accentIndex) Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = Color.White)
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(Pal.accentNames[idx], fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = divColor)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("界面动效", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (Pal.dynamicMotion) "动态：小栖呼吸互动与删除粒子消散（默认）" else "静态：零循环动画，省电低打扰",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        Switch(Pal.dynamicMotion, onCheckedChange = { dyn ->
                            Pal.dynamicMotion = dyn
                            DesktopApp.setPref("dynamic_motion", dyn.toString())
                        })
                    }
                }
            }

            // 二、提醒与系统
            SettingsSectionLabel("提醒与系统")
            SettingsGroupCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("桌面强提醒弹窗", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("开：居中置顶强提醒窗并循环响提示音；关：右下角柔彩 Toast 浮窗（不抢焦点）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        Switch(strongReminder, onCheckedChange = { on ->
                            strongReminder = on
                            DesktopApp.setPref("strong_reminder", on.toString())
                        })
                    }
                    if (strongReminder) {
                        HorizontalDivider(color = divColor)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("提示音持续时间", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text("强提醒窗未关闭时持续循环提示音的最长时长", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            SingleChoiceSegmentedButtonRow(Modifier.width(210.dp)) {
                                listOf(30, 60, 120).forEachIndexed { idx, sec ->
                                    SegmentedButton(
                                        selected = alarmDuration == sec,
                                        onClick = {
                                            alarmDuration = sec
                                            DesktopApp.setPref("alarm_duration_sec", sec.toString())
                                        },
                                        icon = {},
                                        shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                    ) { Text("${sec}秒", fontSize = 12.sp) }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = divColor)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("通知显示任务标题", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (showTitle) "开：提醒正文显示具体任务标题" else "关：隐私模式，一律显示「你有一条待办提醒」",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        Switch(showTitle, onCheckedChange = { on ->
                            showTitle = on
                            DesktopApp.setPref("show_title", on.toString())
                        })
                    }
                    HorizontalDivider(color = divColor)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("强提醒链路自检", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("5 秒后弹出测试提醒，可关闭主窗进托盘测试置顶弹出效果", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        OutlinedButton(onClick = {
                            DesktopApp.scheduleTestReminder5s()
                            message = "已安排 5 秒后弹出测试提醒"
                        }) { Text("5 秒测试") }
                    }
                    HorizontalDivider(color = divColor)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("开机自启", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (canAutostart) "随 Windows 登录自动启动并常驻系统托盘" else "仅安装版可用（当前从 Gradle 运行）",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            if (autostartMsg.isNotBlank()) Text(autostartMsg, fontSize = 11.sp, color = Pal.danger)
                        }
                        Switch(autostart, enabled = canAutostart, onCheckedChange = { on ->
                            if (DesktopApp.setAutostart(on)) { autostart = on; autostartMsg = "" }
                            else autostartMsg = "写入注册表失败"
                        })
                    }
                    HorizontalDivider(color = divColor)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("键盘快捷键", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        listOf(
                            "快速记想法（全局可用）" to "Ctrl + Alt + Y",
                            "跨三域全局搜索" to "Ctrl + K",
                            "当前页搜索" to "Ctrl + F",
                            "记事粘贴截图或文件" to "Ctrl + V",
                            "弹窗快速保存" to "Ctrl + Enter",
                        ).forEach { (action, keys) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                            ) {
                                Text(action, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                Surface(
                                    shape = RoundedCornerShape(7.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                                ) {
                                    Text(
                                        keys,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 三、数据与备份
            SettingsSectionLabel("数据与备份（与 Android 备份 ZIP 互通）")
            SettingsGroupCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = {
                            scope.launch(Dispatchers.Swing) {
                                val chooser = javax.swing.JFileChooser().apply {
                                    selectedFile = File(Backup.fileName(System.currentTimeMillis()))
                                }
                                if (chooser.showSaveDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                                    val picked = chooser.selectedFile
                                    val target = if (picked.name.endsWith(".zip", ignoreCase = true)) picked else File(picked.absolutePath + ".zip")
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            val stylePrefs = DesktopApp.exportStylePrefs()
                                            target.outputStream().use { out ->
                                                Backup.exportTo(out, DesktopApp.db, stylePrefs) { name ->
                                                    DesktopApp.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes()
                                                }
                                            }
                                        }
                                        message = "已导出备份：${target.absolutePath}"
                                    }.onFailure { message = "导出失败：${it.message}" }
                                }
                            }
                        }) { Text("导出完整备份 (.zip)") }
                        OutlinedButton(onClick = {
                            scope.launch(Dispatchers.Swing) {
                                val chooser = javax.swing.JFileChooser()
                                if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                                    val selected = chooser.selectedFile
                                    runCatching {
                                        val result = withContext(Dispatchers.IO) {
                                            val bytes = selected.readBytes()
                                            val safety = File(DesktopApp.dataDir, "pre-import-" + Backup.fileName(System.currentTimeMillis()))
                                            safety.outputStream().use { out ->
                                                Backup.exportTo(out, DesktopApp.db, DesktopApp.exportStylePrefs()) { name ->
                                                    DesktopApp.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes()
                                                }
                                            }
                                            val res = Backup.importFrom(bytes, DesktopApp.db, DesktopApp.mediaDir, safety.absolutePath)
                                            DesktopApp.importStylePrefs(res.settings?.jsonObject)
                                            DesktopApp.ensureUnfiledList()
                                            Recurrence.expand(DesktopApp.db, System.currentTimeMillis())
                                            DesktopApp.resetReminderRuntimeAfterImport()
                                            res
                                        }
                                        DesktopApp.bump()
                                        message = "已导入 ${result.tasks} 条待办、${result.notes} 条记事\n导入前安全副本：${result.safety}"
                                    }.onFailure { message = "导入失败：${it.message}" }
                                }
                            }
                        }) { Text("导入备份 (.zip)") }
                    }
                    if (message.isNotBlank()) {
                        Text(message, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            // 四、关于意栖
            SettingsSectionLabel("关于意栖")
            SettingsGroupCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(BrandTileBrush),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(painter = rememberVectorPainter(IcBrandMark), contentDescription = null, modifier = Modifier.size(40.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(AppInfo.appName, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text("想法有落脚处 · Windows 桌面端", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                    HorizontalDivider(color = divColor)
                    AboutInfoRow("版本", appVersion)
                    AboutInfoRow("开发者", AppInfo.developerName)
                    AboutInfoRow("隐私", AppInfo.privacyNote)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
}

@Composable
private fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), content = content)
    }
}

@Composable
private fun AboutInfoRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.width(64.dp))
        Text(value, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

/** Windows 宽屏回收站主工作区（支持待办/记事切换、恢复、粒子消散永久删除、清空确认）。 */
@Composable
fun TrashPane(version: Long) {
    val db = DesktopApp.db
    val dissolve = LocalDissolveController.current
    val deletedTasks = remember(version) {
        db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted != 0L }.sortedByDescending { it.deleted }
    }
    val deletedNotes = remember(version) {
        db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted != 0L }.sortedByDescending { it.deleted }
    }
    var tab by remember { mutableIntStateOf(0) }
    var confirmEmpty by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 920.dp).fillMaxSize().padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("回收站", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(16.dp))
                SingleChoiceSegmentedButtonRow(Modifier.width(236.dp)) {
                    SegmentedButton(tab == 0, { tab = 0 }, icon = {}, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                        Text("待办 (${deletedTasks.size})", fontSize = 12.sp, maxLines = 1)
                    }
                    SegmentedButton(tab == 1, { tab = 1 }, icon = {}, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                        Text("记事 (${deletedNotes.size})", fontSize = 12.sp, maxLines = 1)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (deletedTasks.isNotEmpty() || deletedNotes.isNotEmpty()) {
                    TextButton(onClick = { confirmEmpty = true }) { Text("清空回收站", color = Pal.danger) }
                }
            }
            Spacer(Modifier.height(14.dp))

            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tab == 0) {
                items(deletedTasks.size, key = { "trash-t-${deletedTasks[it]._id}" }) { i ->
                    val t = deletedTasks[i]
                    val dKey = "trash-t-${t._id}"
                    Surface(
                        modifier = Modifier.fillMaxWidth().dissolveTarget(dKey),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(t.title.ifBlank { "（无标题）" }, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("删除于 ${dateHead(t.deleted)} ${timeOf(t.deleted)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            TextButton(onClick = {
                                db.yiqi.tasksQueries.restoreTask(System.currentTimeMillis(), t._id)
                                DesktopApp.bump()
                            }) { Text("恢复") }
                            TextButton(onClick = {
                                val commit = {
                                    db.yiqi.remindersQueries.deleteForTask(t._id)
                                    db.yiqi.subsQueries.deleteForTask(t._id)
                                    db.yiqi.tagsQueries.deleteForTask(t._id)
                                    db.yiqi.tasksQueries.deleteTaskHard(t._id)
                                    DesktopApp.bump()
                                }
                                if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                            }) { Text("彻底删除", color = Pal.danger) }
                        }
                    }
                }
                if (deletedTasks.isEmpty()) {
                    item { EmptyMascotState("回收站里没有待办") }
                }
            } else {
                items(deletedNotes.size, key = { "trash-n-${deletedNotes[it]._id}" }) { i ->
                    val n = deletedNotes[i]
                    val dKey = "trash-n-${n._id}"
                    val preview = n.title.ifBlank { n.body.lineSequence().firstOrNull().orEmpty() }.ifBlank { "（空记事）" }
                    Surface(
                        modifier = Modifier.fillMaxWidth().dissolveTarget(dKey),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(preview, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("删除于 ${dateHead(n.deleted)} ${timeOf(n.deleted)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            TextButton(onClick = {
                                db.yiqi.notesQueries.restoreNote(System.currentTimeMillis(), n._id)
                                DesktopApp.bump()
                            }) { Text("恢复") }
                            TextButton(onClick = {
                                val commit = {
                                    db.yiqi.attachmentsQueries.deleteForNote(n._id)
                                    db.yiqi.notesQueries.deleteNoteHard(n._id)
                                    DesktopApp.bump()
                                }
                                if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                            }) { Text("彻底删除", color = Pal.danger) }
                        }
                    }
                }
                if (deletedNotes.isEmpty()) {
                    item { EmptyMascotState("回收站里没有记事") }
                }
            }
        }
    }
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("清空回收站") },
            text = { Text("将永久删除回收站内全部 ${deletedTasks.size} 条待办与 ${deletedNotes.size} 条记事，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    db.yiqi.tasksQueries.deleteOrphanReminders()
                    db.yiqi.tasksQueries.deleteOrphanSubs()
                    db.yiqi.tasksQueries.deleteOrphanTags()
                    db.yiqi.tasksQueries.purgeDeletedTasks()
                    db.yiqi.notesQueries.deleteOrphanAttachments()
                    db.yiqi.notesQueries.purgeDeletedNotes()
                    WindowsMedia.clearThumbCache()
                    DesktopApp.bump()
                    confirmEmpty = false
                }) { Text("清空", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("取消") } },
        )
    }
}
