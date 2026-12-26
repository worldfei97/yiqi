package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sun.jna.platform.win32.WinUser
import io.github.wufei.yiqi.AppInfo
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.Markdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import java.awt.event.KeyEvent as AwtKeyEvent

/** Windows 设置主工作区：7 分类响应导航（宽屏左侧栏 / 窄屏顶部横向条），所有表单与协程状态提升至顶层避免切分类丢失。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPane(
    selectedCategory: SettingsCategory = SettingsCategory.APPEARANCE,
    onSelectCategory: (SettingsCategory) -> Unit = {},
    onModalStateChange: (Boolean) -> Unit = {},
    searchFocus: FocusRequester = remember { FocusRequester() },
) {
    var localCategory by remember { mutableStateOf(selectedCategory) }
    LaunchedEffect(selectedCategory) { localCategory = selectedCategory }
    var settingsQuery by remember { mutableStateOf("") }
    val categories = matchingSettings(settingsQuery)
    LaunchedEffect(categories) {
        if (categories.isNotEmpty() && localCategory !in categories) {
            localCategory = categories.first()
        }
    }
    val activeCategory = localCategory
    @Composable
    fun SettingsSearch(modifier: Modifier) {
        OutlinedTextField(
            value = settingsQuery, onValueChange = { settingsQuery = it }, singleLine = true,
            placeholder = { Text("搜索设置", fontSize = 13.sp) },
            modifier = modifier.focusRequester(searchFocus),
            trailingIcon = if (settingsQuery.isEmpty()) null else ({
                TextButton(onClick = { settingsQuery = "" }) { Text("×") }
            }),
        )
    }
    fun selectCat(cat: SettingsCategory) {
        settingsQuery = ""
        localCategory = cat
        onSelectCategory(cat)
    }

    var showTitle by remember { mutableStateOf(DesktopApp.prefShowTitle()) }
    var strongReminder by remember { mutableStateOf(DesktopApp.prefStrongReminder()) }
    var alarmDuration by remember { mutableIntStateOf(DesktopApp.prefAlarmDurationSec()) }
    var autoBackupEnabled by remember { mutableStateOf(DesktopApp.prefAutoBackupEnabled()) }
    var autoBackupKeep by remember { mutableIntStateOf(DesktopApp.prefAutoBackupKeepCount()) }
    var trashAutoPurge by remember { mutableStateOf(DesktopApp.prefTrashAutoPurge()) }
    var backupCount by remember { mutableIntStateOf(DesktopApp.listAutoBackups().size) }
    var message by remember { mutableStateOf("") }
    var reminderNotice by remember { mutableStateOf("") }
    var showExportPassword by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var exportPasswordConfirm by remember { mutableStateOf("") }
    var exportPasswordVisible by remember { mutableStateOf(false) }
    var exportPasswordError by remember { mutableStateOf<String?>(null) }
    var backupBusy by remember { mutableStateOf(false) }
    var pendingImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingPlainImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var importPassword by remember { mutableStateOf("") }
    var importPasswordError by remember { mutableStateOf<String?>(null) }
    var autostart by remember { mutableStateOf(DesktopApp.autostartEnabled()) }
    var autostartMsg by remember { mutableStateOf("") }
    var capturingHotkey by remember { mutableStateOf(false) }
    var hotkeyCaptureHint by remember { mutableStateOf("") }
    var syncModalOpen by remember { mutableStateOf(false) }
    var layoutResetNotice by remember { mutableStateOf(false) }
    val syncFormState = rememberSyncSettingsFormState()
    val hotkeyFocus = remember { FocusRequester() }
    val hotkeyStatus = DesktopApp.hotkeyStatus.value
    val lastAutoBackup = DesktopApp.lastAutoBackupMs.value
    val canAutostart = remember { DesktopApp.launcherPath() != null }
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val dark = Pal.isDark(MaterialTheme.colorScheme)

    LaunchedEffect(capturingHotkey, showExportPassword, pendingImportBytes, pendingPlainImportBytes, syncModalOpen) {
        onModalStateChange(capturingHotkey || showExportPassword || pendingImportBytes != null || pendingPlainImportBytes != null || syncModalOpen)
    }
    LaunchedEffect(activeCategory) {
        if (capturingHotkey) {
            capturingHotkey = false
            hotkeyCaptureHint = ""
            DesktopApp.resumeHotkeyAfterCapture()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (capturingHotkey) {
                capturingHotkey = false
                DesktopApp.resumeHotkeyAfterCapture()
            }
            onModalStateChange(false)
        }
    }

    fun handleHotkeyCaptureEvent(ev: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (!capturingHotkey || ev.type != KeyEventType.KeyDown) return false
        if (ev.key == Key.Escape) {
            capturingHotkey = false
            hotkeyCaptureHint = ""
            DesktopApp.resumeHotkeyAfterCapture()
            return true
        }
        val awt = ev.nativeKeyEvent as? AwtKeyEvent ?: return true
        val vk = awt.keyCode
        if (vk == AwtKeyEvent.VK_CONTROL || vk == AwtKeyEvent.VK_ALT ||
            vk == AwtKeyEvent.VK_SHIFT || vk == AwtKeyEvent.VK_META ||
            vk == AwtKeyEvent.VK_WINDOWS || vk == AwtKeyEvent.VK_UNDEFINED
        ) {
            return true
        }
        var mods = 0
        if (ev.isCtrlPressed) mods = mods or WinUser.MOD_CONTROL
        if (ev.isAltPressed) mods = mods or WinUser.MOD_ALT
        if (ev.isShiftPressed) mods = mods or WinUser.MOD_SHIFT
        if (ev.isMetaPressed) mods = mods or WinUser.MOD_WIN
        if (mods != 0) {
            hotkeyCaptureHint = ""
            DesktopApp.updateHotkey(HotkeySpec(mods, HotkeySpec.fromAwtKeyCode(vk)))
            capturingHotkey = false
        } else {
            hotkeyCaptureHint = "请至少按住 Ctrl / Alt / Shift / Win 中的一个修饰键"
        }
        return true
    }

    fun performImport(bytes: ByteArray, password: String?) {
        if (backupBusy) return
        backupBusy = true
        message = "正在导入备份…"
        scope.launch(Dispatchers.Swing) {
            try {
                runCatching {
                    val result = withContext(Dispatchers.IO) {
                        val safety = DesktopApp.writeSafetyBackup("pre-import")
                        val res = Backup.importFrom(
                            bytes,
                            DesktopApp.db,
                            DesktopApp.mediaDir,
                            safety.absolutePath,
                            password = password,
                        )
                        DesktopApp.importStylePrefs(res.settings?.jsonObject)
                        DesktopApp.ensureUnfiledList()
                        SchemaMigrations.backfillUuids(DesktopApp.db, System.currentTimeMillis())
                        DesktopApp.resetReminderRuntimeAfterImport()
                        res
                    }
                    DesktopApp.bump()
                    backupCount = DesktopApp.listAutoBackups().size
                    message = "已导入 ${result.ideas} 条想法、${result.tasks} 条待办、${result.habits} 个习惯、${result.notes} 条记事\n导入前安全副本：${result.safety}"
                }.onFailure {
                    if (password != null) {
                        // 密码错误/文件损坏时重新打开密码框，方便直接重试
                        pendingImportBytes = bytes
                        importPassword = ""
                        importPasswordError = it.message
                        message = ""
                    } else {
                        message = "导入失败：${it.message}"
                    }
                }
            } finally {
                backupBusy = false
            }
        }
    }
    val appVersion = remember {
        checkNotNull(DesktopApp::class.java.getResource("/yiqi-version.txt")).readText(Charsets.UTF_8).trim()
    }
    val divColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    LaunchedEffect(capturingHotkey) {
        if (capturingHotkey) {
            hotkeyCaptureHint = ""
            DesktopApp.pauseHotkeyForCapture()
            runCatching { hotkeyFocus.requestFocus() }
        } else {
            hotkeyCaptureHint = ""
        }
    }

    LaunchedEffect(activeCategory) {
        scrollState.scrollTo(0)
    }

    val categoryContent: @Composable () -> Unit = {
        when (activeCategory) {
            SettingsCategory.APPEARANCE -> {
                SettingsSectionLabel("外观与布局")
                SettingsGroupCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        AdaptiveSettingRow(
                            title = "外观主题",
                            description = "跟随系统时会自动响应 Windows 浅色/深色切换",
                        ) { stacked ->
                            SingleChoiceSegmentedButtonRow(
                                if (stacked) Modifier.widthIn(max = 360.dp).fillMaxWidth() else Modifier.width(240.dp),
                            ) {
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
                        AdaptiveSettingRow(
                            title = "界面字号",
                            description = "调整主窗口文字大小，不改变系统缩放。",
                        ) { stacked ->
                            SingleChoiceSegmentedButtonRow(
                                if (stacked) Modifier.widthIn(max = 260.dp).fillMaxWidth() else Modifier.width(210.dp),
                            ) {
                                listOf(90 to "小", 100 to "标准", 110 to "大").forEachIndexed { idx, (size, label) ->
                                    SegmentedButton(
                                        selected = DesktopApp.textScalePercent.value == size,
                                        onClick = {
                                            DesktopApp.textScalePercent.value = size
                                            DesktopApp.setPref("text_scale", size.toString())
                                        },
                                        icon = {},
                                        shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                    ) { Text(label, fontSize = 12.sp) }
                                }
                            }
                        }
                        HorizontalDivider(color = divColor)
                        AdaptiveSettingRow(
                            title = "待办列表密度",
                            description = "舒适模式显示更多任务信息，紧凑模式可在一屏内查看更多待办。",
                        ) { stacked ->
                            SingleChoiceSegmentedButtonRow(
                                if (stacked) Modifier.widthIn(max = 260.dp).fillMaxWidth() else Modifier.width(190.dp),
                            ) {
                                TaskListDensity.entries.forEachIndexed { idx, density ->
                                    SegmentedButton(
                                        selected = DesktopApp.taskListDensity.value == density,
                                        onClick = { DesktopApp.setTaskListDensity(density) },
                                        icon = {},
                                        shape = SegmentedButtonDefaults.itemShape(idx, TaskListDensity.entries.size),
                                    ) { Text(density.label, fontSize = 12.sp) }
                                }
                            }
                        }
                        HorizontalDivider(color = divColor)
                        AdaptiveSettingRow(
                            title = "桌面布局",
                            description = "拖动左右栏调整宽度后会自动记住，也可以恢复默认布局。",
                        ) { stacked ->
                            Column(
                                horizontalAlignment = if (stacked) Alignment.Start else Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                OutlinedButton(onClick = {
                                    DesktopApp.resetLayoutDefaults()
                                    layoutResetNotice = true
                                }) { Text("恢复默认布局", fontSize = 12.5.sp) }
                                if (layoutResetNotice) {
                                    Text("已恢复默认布局", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        HorizontalDivider(color = divColor)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("强调色（实时联动品牌图标与柔彩底色）", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                val palette = if (dark) Pal.accentPresetsDark else Pal.accentPresets
                                palette.forEachIndexed { idx, c ->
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
                                            if (idx == Pal.accentIndex) Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = Pal.onAccent(c))
                                        }
                                        Spacer(Modifier.height(3.dp))
                                        Text(Pal.accentNames[idx], fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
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
            }
            SettingsCategory.REMINDERS -> {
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
                            AdaptiveSettingRow(
                                title = "提示音持续时间",
                                description = "强提醒窗未关闭时持续循环提示音的最长时长",
                            ) { stacked ->
                                SingleChoiceSegmentedButtonRow(
                                    if (stacked) Modifier.widthIn(max = 300.dp).fillMaxWidth() else Modifier.width(210.dp),
                                ) {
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
                                reminderNotice = "已安排 5 秒后弹出测试提醒"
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
                                if (autostartMsg.isNotBlank()) Text(autostartMsg, fontSize = 12.sp, color = Pal.dangerColor(dark))
                            }
                            Switch(autostart, enabled = canAutostart, onCheckedChange = { on ->
                                if (DesktopApp.setAutostart(on)) { autostart = on; autostartMsg = "" }
                                else autostartMsg = "写入注册表失败"
                            })
                        }
                        if (reminderNotice.isNotBlank()) {
                            Text(reminderNotice, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            SettingsCategory.SHORTCUTS -> {
                SettingsSectionLabel("快捷键")
                SettingsGroupCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("全局快速记想法热键", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    if (hotkeyStatus.registered) "状态：已生效（${hotkeyStatus.spec.label()}）" else "冲突警告：${hotkeyStatus.message}",
                                    fontSize = 12.sp,
                                    color = if (hotkeyStatus.registered) MaterialTheme.colorScheme.primary else Pal.dangerColor(dark),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(
                                    onClick = {
                                        val next = !capturingHotkey
                                        capturingHotkey = next
                                        if (!next) DesktopApp.resumeHotkeyAfterCapture()
                                    },
                                    modifier = Modifier
                                        .focusRequester(hotkeyFocus)
                                        .focusable()
                                        .onPreviewKeyEvent(::handleHotkeyCaptureEvent),
                                ) {
                                    Text(if (capturingHotkey) "请按下组合键 (Esc取消)…" else "修改热键", fontSize = 12.sp)
                                }
                                if (hotkeyStatus.spec != HotkeySpec.DEFAULT) {
                                    TextButton(onClick = {
                                        capturingHotkey = false
                                        DesktopApp.resetHotkeyToDefault()
                                    }) { Text("恢复默认", fontSize = 12.sp) }
                                }
                            }
                        }
                        if (hotkeyCaptureHint.isNotBlank()) {
                            Text(hotkeyCaptureHint, fontSize = 12.sp, color = Pal.dangerColor(dark))
                        }
                        HorizontalDivider(color = divColor)
                        val shortcuts = listOf(
                            "快速记想法浮条（全局可用）" to hotkeyStatus.spec.label(),
                            "跨四域全局搜索（主窗）" to "Ctrl + K",
                            "当前页搜索（主窗）" to "Ctrl + F",
                            "记事专注写作模式" to "Ctrl + Shift + F",
                            "收起 / 展开侧边栏" to "Ctrl + \\",
                            "快速切换 想法 / 待办 / 习惯 / 记事" to "Ctrl + 1 / 2 / 3 / 4",
                            "快速切换 项目 / 日历 / 设置" to "Ctrl + 5 / 6 / ,",
                            "待办/编辑器 撤销与重做" to "Ctrl + Z / Ctrl + Y (Ctrl + Shift + Z)",
                            "待办新建 / 复制 / 全选" to "Ctrl + N / Ctrl + D / Ctrl + A",
                            "记事/想法粘贴截图或文件" to "Ctrl + V",
                            "记事原地保存（不关窗）" to "Ctrl + S",
                            "记事切换 编辑 / 分栏 / 阅读" to "Ctrl + Shift + P",
                            "弹窗保存并关闭" to "Ctrl + Enter",
                            "Markdown 粗体 / 斜体开关" to "Ctrl + B / Ctrl + I",
                            "Markdown 插入链接（编辑窗）" to "Ctrl + K",
                            "Markdown 标题 H1–H3" to "Ctrl + 1 / 2 / 3",
                            "Markdown 插入代码块" to "Ctrl + Shift + C",
                            "Markdown 列表/代码缩进与反缩进" to "Tab / Shift + Tab",
                            "Markdown 列表/清单/引用自动续行" to "Enter",
                        )
                        shortcuts.forEach { (action, keys) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                            ) {
                                Text(action, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                Surface(
                                    shape = RoundedCornerShape(DesignTokens.chip),
                                    color = Pal.subtleSurfaceBg(dark),
                                ) {
                                    Text(
                                        keys,
                                        fontSize = 12.sp,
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
            SettingsCategory.PET -> {
                SettingsSectionLabel("桌面桌宠")
                SettingsGroupCard {
                    val petEnabled = DesktopPetController.enabled.value
                    val activePet = DesktopPetController.character.value
                    val petBubbleYiqi = DesktopPetController.bubbleForYiqiReminders.value
                    val petHideFs = DesktopPetController.hideOnFullscreen.value
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("启用桌面 2.5D 桌宠", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    if (petEnabled && DesktopPetController.fullscreenHidden.value) {
                                        "当前检测到全屏应用，桌宠已自动暂时隐身"
                                    } else {
                                        "常驻任务栏上方陪伴，支持自定义间隔/每日提醒、番茄专注与今日待办打卡"
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            Switch(petEnabled, onCheckedChange = { DesktopPetController.setEnabled(it) })
                        }
                        HorizontalDivider(color = divColor)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("当前桌宠角色", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                PetCharacter.entries.forEach { ch ->
                                    val selected = ch == activePet
                                    val portrait = remember(ch) { PetAssetCache.portraitOf(ch) }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(DesignTokens.card))
                                            .background(
                                                if (selected) Color(ch.themeHex).copy(alpha = 0.16f)
                                                else Pal.subtleSurfaceBg(dark),
                                            )
                                            .border(
                                                if (selected) 1.5.dp else 0.dp,
                                                if (selected) Color(ch.themeHex) else Color.Transparent,
                                                RoundedCornerShape(DesignTokens.card),
                                            )
                                            .clickable { DesktopPetController.selectCharacter(ch) }
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                    ) {
                                        if (portrait != null) {
                                            Image(
                                                bitmap = portrait,
                                                contentDescription = ch.displayName,
                                                modifier = Modifier.size(22.dp).clip(CircleShape),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            ch.displayName,
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = divColor)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("意栖提醒联动桌宠气泡", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text("待办与习惯到点时由桌宠气泡同步播报，可直接点完成或打卡 +1", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            Switch(petBubbleYiqi, onCheckedChange = { DesktopPetController.setBubbleForYiqiReminders(it) })
                        }
                        HorizontalDivider(color = divColor)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("全屏应用时自动隐藏", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text("玩全屏游戏或全屏看视频时自动隐身，退出后恢复", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            Switch(petHideFs, onCheckedChange = { DesktopPetController.setHideOnFullscreen(it) })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("专注写作时隐藏桌宠", fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Switch(DesktopPetController.hideWhileWriting.value, onCheckedChange = {
                                DesktopPetController.hideWhileWriting.value = it
                                DesktopApp.setPref("pet_hide_writing", it.toString())
                            })
                        }
                        HorizontalDivider(color = divColor)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                enabled = petEnabled,
                                onClick = { DesktopPetController.openPanel(PetPanelTab.REMINDER) },
                            ) { Text("打开桌宠提醒面板") }
                            OutlinedButton(
                                enabled = petEnabled,
                                onClick = { DesktopPetController.resetToBottomRight() },
                            ) { Text("归位屏幕右下角") }
                        }
                    }
                }
            }
            SettingsCategory.SYNC -> {
                SyncSettingsSection(
                    formState = syncFormState,
                    scope = scope,
                    onModalStateChange = { syncModalOpen = it },
                )
            }
            SettingsCategory.BACKUP -> {
                SettingsSectionLabel("数据与备份（与 Android 备份 ZIP 互通）")
                SettingsGroupCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(enabled = !backupBusy, onClick = {
                                exportPassword = ""
                                exportPasswordConfirm = ""
                                exportPasswordVisible = false
                                exportPasswordError = null
                                showExportPassword = true
                            }) { Text("导出完整备份 (.zip)") }
                            OutlinedButton(enabled = !backupBusy, onClick = {
                                scope.launch(Dispatchers.Swing) {
                                    val selected = WindowsMedia.pickOpenFiles(
                                        title = "选择意栖备份文件 (.zip)",
                                        extensions = listOf("zip", "json"),
                                        multiSelect = false,
                                    ).firstOrNull()
                                    if (selected != null) {
                                        backupBusy = true
                                        message = "正在读取备份…"
                                        runCatching {
                                            withContext(Dispatchers.IO) { selected.readBytes() }
                                        }.onSuccess { bytes ->
                                            if (Backup.isEncrypted(bytes)) {
                                                pendingImportBytes = bytes
                                                importPassword = ""
                                                importPasswordError = null
                                            } else {
                                                pendingPlainImportBytes = bytes
                                            }
                                        }.onFailure {
                                            message = "导入失败：${it.message}"
                                        }
                                        backupBusy = false
                                    }
                                }
                            }) { Text("导入备份 (.zip)") }
                        }
                        HorizontalDivider(color = divColor)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("本地自动滚动备份", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                val lastText = if (lastAutoBackup > 0L) {
                                    "上次备份：${dateHead(lastAutoBackup)} ${timeOf(lastAutoBackup)} · 当前保留 $backupCount 份（含安全副本）"
                                } else {
                                    "每天自动写入 %APPDATA%\\yiqi\\backups\\，自动备份与导入/恢复前安全副本合计仅保留最近 $autoBackupKeep 份 ZIP"
                                }
                                Text(lastText, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            Switch(autoBackupEnabled, onCheckedChange = { on ->
                                autoBackupEnabled = on
                                DesktopApp.setPref("auto_backup_enabled", on.toString())
                            })
                        }
                        if (autoBackupEnabled) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text("保留份数", fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                SingleChoiceSegmentedButtonRow(Modifier.width(210.dp)) {
                                    listOf(5, 10, 20).forEachIndexed { idx, keep ->
                                        SegmentedButton(
                                            selected = autoBackupKeep == keep,
                                            onClick = {
                                                autoBackupKeep = keep
                                                DesktopApp.setPref("auto_backup_keep", keep.toString())
                                            },
                                            icon = {},
                                            shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                        ) { Text("${keep}份", fontSize = 12.sp) }
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(enabled = !backupBusy, onClick = {
                                scope.launch(Dispatchers.Swing) {
                                    backupBusy = true
                                    val res = withContext(Dispatchers.IO) { DesktopApp.runAutoBackupNow() }
                                    res.onSuccess { file ->
                                        backupCount = DesktopApp.listAutoBackups().size
                                        message = "已生成本地备份：${file.name}"
                                    }.onFailure {
                                        message = "自动备份失败：${it.message}"
                                    }
                                    backupBusy = false
                                }
                            }) { Text("立即备份", fontSize = 12.5.sp) }
                            TextButton(onClick = { WindowsMedia.openFolder(DesktopApp.backupsDir) }) {
                                Text("打开备份目录", fontSize = 12.5.sp)
                            }
                        }
                        val autoBackupFiles = remember(backupCount, message) { DesktopApp.listAutoBackups().take(5) }
                        if (autoBackupFiles.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("最近自动备份（点击可恢复）", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                autoBackupFiles.forEach { bf ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                            .clip(RoundedCornerShape(DesignTokens.button))
                                            .background(Pal.subtleSurfaceBg(dark))
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text(
                                            bf.name,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(
                                            enabled = !backupBusy,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            onClick = {
                                                scope.launch(Dispatchers.Swing) {
                                                    backupBusy = true
                                                    runCatching {
                                                        withContext(Dispatchers.IO) { bf.readBytes() }
                                                    }.onSuccess { bytes ->
                                                        if (Backup.isEncrypted(bytes)) {
                                                            pendingImportBytes = bytes
                                                            importPassword = ""
                                                            importPasswordError = null
                                                        } else {
                                                            pendingPlainImportBytes = bytes
                                                        }
                                                    }.onFailure {
                                                        message = "读取备份失败：${it.message}"
                                                    }
                                                    backupBusy = false
                                                }
                                            },
                                        ) { Text("恢复", fontSize = 12.sp) }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = divColor)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("回收站 30 天自动清理", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    if (trashAutoPurge) "开：自动永久清理删除满 30 天的想法、待办、习惯、记事及闲置附件" else "关：回收站项目一直保留，直到手动清空",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            Switch(trashAutoPurge, onCheckedChange = { on ->
                                trashAutoPurge = on
                                DesktopApp.setPref("trash_auto_purge", on.toString())
                                if (on) {
                                    scope.launch(Dispatchers.IO) {
                                        runCatching { DesktopApp.runTrashAutoPurgeIfEnabled() }
                                    }
                                }
                            })
                        }
                        if (message.isNotBlank()) {
                            Text(
                                message,
                                fontSize = 12.sp,
                                color = if (message.contains("失败")) Pal.dangerColor(dark) else MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            SettingsCategory.ABOUT -> {
                SettingsSectionLabel("关于意栖")
                SettingsGroupCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BrandIconTile(size = 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(AppInfo.appName, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text("意有所栖，行有所归 · Windows 桌面端", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        HorizontalDivider(color = divColor)
                        AboutInfoRow("版本", appVersion)
                        AboutInfoRow("开发者", AppInfo.developerName)
                        AboutInfoRow("隐私", AppInfo.privacyNote)
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent(::handleHotkeyCaptureEvent)) {
        val wide = isWideSettingsLayout(maxWidth.value)
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier.width(184.dp)
                        .padding(start = DesignTokens.pagePaddingH, top = DesignTokens.pagePaddingV, end = 12.dp, bottom = DesignTokens.pagePaddingV),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text("设置", fontSize = DesignTokens.pageTitle, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp, bottom = 10.dp))
                    SettingsSearch(Modifier.fillMaxWidth().padding(bottom = 6.dp))
                    if (categories.isEmpty()) Text("无匹配分类", fontSize = 13.sp)
                    categories.forEach { cat ->
                        val selected = activeCategory == cat
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .height(36.dp)
                                .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                                .background(if (selected) Pal.selectedBgColor(dark) else Color.Transparent)
                                .clickable { selectCat(cat) }
                                .padding(horizontal = 10.dp),
                        ) {
                            Text(
                                cat.title,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Box(Modifier.width(1.dp).fillMaxSize().background(Pal.hairlineDivider(MaterialTheme.colorScheme)))
                Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 740.dp).fillMaxSize()) {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(scrollState).padding(start = 24.dp, end = 28.dp, top = 20.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            categoryContent()
                            Spacer(Modifier.height(12.dp))
                        }
                        DesktopVerticalScrollbar(scrollState)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = DesignTokens.pagePaddingH, vertical = DesignTokens.pagePaddingV)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("设置", fontSize = DesignTokens.pageTitle, fontWeight = FontWeight.SemiBold)
                    SettingsSearch(Modifier.width(220.dp))
                    if (categories.isEmpty()) Text("无匹配分类", fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                val tabs = rememberScrollState()
                val tabGap = 6.dp
                val available = this@BoxWithConstraints.maxWidth - DesignTokens.pagePaddingH * 2
                val overflow = available < (86.dp + tabGap) * categories.size - tabGap
                val viewport = if (overflow) available - 60.dp else available
                val visibleCount = ((viewport + tabGap) / (86.dp + tabGap)).toInt().coerceIn(1, SettingsCategory.entries.size)
                val tabWidth = (viewport + tabGap) / visibleCount - tabGap
                @Composable
                fun ScrollButton(forward: Boolean) {
                    val enabled = if (forward) tabs.canScrollForward else tabs.canScrollBackward
                    TextButton(
                        enabled = enabled,
                        modifier = Modifier.width(30.dp).height(36.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                        onClick = {
                            val delta = tabs.viewportSize * if (forward) 1 else -1
                            scope.launch { tabs.animateScrollTo(tabs.value + delta) }
                        },
                    ) { Text(if (forward) "›" else "‹", fontSize = 18.sp) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (overflow) ScrollButton(false)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(tabGap),
                        modifier = Modifier.weight(1f).horizontalScroll(tabs),
                    ) {
                        categories.forEach { cat ->
                            val selected = activeCategory == cat
                            val requester = remember { BringIntoViewRequester() }
                            LaunchedEffect(selected, tabs.viewportSize) {
                                if (selected && tabs.viewportSize > 0) requester.bringIntoView()
                            }
                            Box(
                                Modifier.width(tabWidth).bringIntoViewRequester(requester).clip(RoundedCornerShape(DesignTokens.chip))
                                    .background(if (selected) Pal.selectedBgColor(dark) else Pal.subtleSurfaceBg(dark))
                                    .clickable { selectCat(cat) }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    cat.title,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    if (overflow) ScrollButton(true)
                }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(scrollState).padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        categoryContent()
                        Spacer(Modifier.height(12.dp))
                    }
                    DesktopVerticalScrollbar(scrollState)
                }
            }
        }
    }

    if (showExportPassword) {
        AlertDialog(
            onDismissRequest = { showExportPassword = false },
            title = { Text("导出备份") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("可设置密码加密整个备份（含图片、视频、录音）。留空则导出明文 ZIP，与旧版本互通。", fontSize = 13.sp)
                    OutlinedTextField(
                        value = exportPassword,
                        onValueChange = {
                            exportPassword = it
                            exportPasswordError = null
                        },
                        singleLine = true,
                        label = { Text("密码（可选）") },
                        visualTransformation = if (exportPasswordVisible) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { exportPasswordVisible = !exportPasswordVisible }) {
                                Text(if (exportPasswordVisible) "隐藏" else "显示", fontSize = 11.5.sp)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (exportPassword.isNotEmpty()) {
                        OutlinedTextField(
                            value = exportPasswordConfirm,
                            onValueChange = {
                                exportPasswordConfirm = it
                                exportPasswordError = null
                            },
                            singleLine = true,
                            label = { Text("确认密码") },
                            isError = exportPasswordError != null,
                            supportingText = exportPasswordError?.let { err -> { Text(err) } },
                            visualTransformation = if (exportPasswordVisible) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !backupBusy, onClick = {
                    if (exportPassword.isNotEmpty() && exportPassword != exportPasswordConfirm) {
                        exportPasswordError = "两次输入的密码不一致"
                        return@TextButton
                    }
                    val password = exportPassword
                    showExportPassword = false
                    scope.launch(Dispatchers.Swing) {
                        backupBusy = true
                        val target = WindowsMedia.pickSaveFile(
                            title = "导出完整备份 (.zip)",
                            defaultFileName = Backup.fileName(System.currentTimeMillis()),
                            extension = "zip",
                        )
                        if (target != null) {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    val stylePrefs = DesktopApp.exportStylePrefs()
                                    target.outputStream().use { out ->
                                        Backup.exportTo(out, DesktopApp.db, stylePrefs, password = password.takeIf { it.isNotEmpty() }) { name ->
                                            DesktopApp.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes()
                                        }
                                    }
                                }
                                message = if (password.isNotEmpty()) {
                                    "已导出加密备份：${target.absolutePath}"
                                } else {
                                    "已导出备份：${target.absolutePath}"
                                }
                            }.onFailure { message = "导出失败：${it.message}" }
                        }
                        backupBusy = false
                    }
                }) { Text("选择保存位置") }
            },
            dismissButton = { TextButton(onClick = { showExportPassword = false }) { Text("取消") } },
        )
    }
    pendingPlainImportBytes?.let { plainBytes ->
        AlertDialog(
            onDismissRequest = { pendingPlainImportBytes = null },
            title = { Text("确认覆盖导入") },
            text = { Text("将使用该未加密备份覆盖当前本地全部数据（系统会先自动保存一份安全副本）。是否继续？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingPlainImportBytes = null
                    performImport(plainBytes, password = null)
                }) { Text("确认导入", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { pendingPlainImportBytes = null }) { Text("取消") } },
        )
    }
    if (pendingImportBytes != null) {
        AlertDialog(
            onDismissRequest = { pendingImportBytes = null },
            title = { Text("输入备份密码") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("该备份已加密，请输入导出时设置的密码。", fontSize = 13.sp)
                    OutlinedTextField(
                        value = importPassword,
                        onValueChange = {
                            importPassword = it
                            importPasswordError = null
                        },
                        singleLine = true,
                        label = { Text("备份密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        isError = importPasswordError != null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    importPasswordError?.let { err ->
                        Text(err, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val bytes = pendingImportBytes
                    if (bytes != null) {
                        if (importPassword.isEmpty()) {
                            importPasswordError = "请输入备份密码"
                        } else {
                            pendingImportBytes = null
                            performImport(bytes, importPassword)
                        }
                    }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { pendingImportBytes = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
}

/** 狭宽敏感设置行：宽屏左右排布，窄宽/高缩放时自动换行纵向堆叠，避免挤压文字与分段按钮。 */
@Composable
private fun AdaptiveSettingRow(
    title: String,
    description: String,
    trailing: @Composable (stacked: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 520.dp
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column {
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(description, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
                trailing(true)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(description, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
                Spacer(Modifier.width(8.dp))
                trailing(false)
            }
        }
    }
}

@Composable
private fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DesignTokens.card),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.subtleCardBorder(MaterialTheme.colorScheme),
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

/** Windows 宽屏回收站主工作区（想法/待办/项目/习惯/记事恢复与彻底删除，清空时同步清理闲置媒体）。 */
@Composable
fun TrashPane(
    version: Long,
    onModalStateChange: (Boolean) -> Unit = {},
    searchFocus: FocusRequester = remember { FocusRequester() },
) {
    val db = DesktopApp.db
    val dissolve = LocalDissolveController.current
    var deletedIdeas by remember { mutableStateOf<List<io.github.wufei.yiqi.db.Ideas>>(emptyList()) }
    var deletedTasks by remember { mutableStateOf<List<io.github.wufei.yiqi.db.Tasks>>(emptyList()) }
    var recoveryReport by remember { mutableStateOf(ProjectRecoveryReport(0, emptyList(), emptyList())) }
    var deletedHabits by remember { mutableStateOf<List<io.github.wufei.yiqi.db.Habits>>(emptyList()) }
    var deletedNotes by remember { mutableStateOf<List<io.github.wufei.yiqi.db.Notes>>(emptyList()) }
    LaunchedEffect(version) {
        val loaded = withContext(Dispatchers.IO) {
            val ideas = db.yiqi.ideasQueries.selectAllIdeas().executeAsList().filter { it.deleted != 0L }.sortedByDescending { it.deleted }
            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted != 0L }.sortedByDescending { it.deleted }
            val recovery = inspectProjectRecovery(db)
            val habits = db.yiqi.habitsQueries.selectAllHabits().executeAsList().filter { it.deleted != 0L }.sortedByDescending { it.deleted }
            val notes = db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted != 0L }.sortedByDescending { it.deleted }
            listOf(ideas, tasks, recovery, habits, notes)
        }
        @Suppress("UNCHECKED_CAST")
        deletedIdeas = loaded[0] as List<io.github.wufei.yiqi.db.Ideas>
        @Suppress("UNCHECKED_CAST")
        deletedTasks = loaded[1] as List<io.github.wufei.yiqi.db.Tasks>
        recoveryReport = loaded[2] as ProjectRecoveryReport
        @Suppress("UNCHECKED_CAST")
        deletedHabits = loaded[3] as List<io.github.wufei.yiqi.db.Habits>
        @Suppress("UNCHECKED_CAST")
        deletedNotes = loaded[4] as List<io.github.wufei.yiqi.db.Notes>
    }
    val deletedProjects = recoveryReport.deletedProjects
    var tab by remember { mutableIntStateOf(1) }
    var autoTabSelected by remember { mutableStateOf(false) }
    var trashSearch by remember { mutableStateOf("") }
    var confirmEmpty by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var pendingPurge by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var pendingProjectRestore by remember { mutableStateOf<DeletedProjectCandidate?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(confirmEmpty, pendingProjectRestore, pendingPurge) {
        onModalStateChange(confirmEmpty || pendingProjectRestore != null || pendingPurge != null)
    }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }
    val listState = rememberLazyListState()
    val totalCount = deletedIdeas.size + deletedTasks.size + deletedProjects.size + deletedHabits.size + deletedNotes.size
    LaunchedEffect(deletedIdeas.size, deletedTasks.size, deletedProjects.size, deletedHabits.size, deletedNotes.size) {
        if (!autoTabSelected && totalCount > 0) {
            autoTabSelected = true
            val counts = listOf(deletedIdeas.size, deletedTasks.size, deletedProjects.size, deletedHabits.size, deletedNotes.size)
            val firstNonEmpty = counts.indexOfFirst { it > 0 }
            if (firstNonEmpty >= 0) tab = firstNonEmpty
        }
    }
    val trashBusy = clearing || dissolve?.hasBusy() == true
    val dark = Pal.isDark(MaterialTheme.colorScheme)
    val tabScroll = rememberScrollState()
    val trashTabs = listOf(
        "想法 (${deletedIdeas.size})",
        "待办 (${deletedTasks.size})",
        "项目 (${deletedProjects.size})",
        "习惯 (${deletedHabits.size})",
        "记事 (${deletedNotes.size})",
    )
    val clearTrash: () -> Unit = {
        if (!(clearing || dissolve?.hasBusy() == true)) confirmEmpty = true
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 960.dp).fillMaxSize().padding(24.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stacked = maxWidth < 640.dp
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("回收站", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Spacer(Modifier.weight(1f))
                            if (totalCount > 0) {
                                TextButton(enabled = !trashBusy, onClick = clearTrash) {
                                    Text(
                                        if (clearing) "清空中…" else "清空回收站",
                                        color = if (trashBusy) MaterialTheme.colorScheme.outline else Pal.dangerColor(dark),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(tabScroll)) {
                            TrashTabSelector(trashTabs, tab) { tab = it }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("回收站", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Spacer(Modifier.width(12.dp))
                        Row(Modifier.weight(1f).horizontalScroll(tabScroll)) {
                            TrashTabSelector(trashTabs, tab) { tab = it }
                        }
                        if (totalCount > 0) {
                            Spacer(Modifier.width(8.dp))
                            TextButton(enabled = !trashBusy, onClick = clearTrash) {
                                Text(
                                    if (clearing) "清空中…" else "清空回收站",
                                    color = if (trashBusy) MaterialTheme.colorScheme.outline else Pal.dangerColor(dark),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
            if (DesktopApp.prefTrashAutoPurge()) {
                Spacer(Modifier.height(6.dp))
                Text("已开启 30 天自动清理：删除满 30 天的项目将自动永久移除", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
            Spacer(Modifier.height(10.dp))
            val trashSearchFocus = searchFocus
            DesktopSearchBox(
                value = trashSearch,
                onValueChange = { trashSearch = it },
                placeholder = "搜索回收站中的项目…",
                focusRequester = trashSearchFocus,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            val trashQ = trashSearch.trim()
            val shownIdeas = remember(deletedIdeas, trashQ) {
                if (trashQ.isEmpty()) deletedIdeas else deletedIdeas.filter { it.content.contains(trashQ, ignoreCase = true) }
            }
            val shownTasks = remember(deletedTasks, trashQ) {
                if (trashQ.isEmpty()) deletedTasks else deletedTasks.filter { it.title.contains(trashQ, ignoreCase = true) }
            }
            val shownProjects = remember(deletedProjects, trashQ) {
                if (trashQ.isEmpty()) deletedProjects else deletedProjects.filter { it.project.title.contains(trashQ, ignoreCase = true) || it.project.description.contains(trashQ, ignoreCase = true) }
            }
            val shownHabits = remember(deletedHabits, trashQ) {
                if (trashQ.isEmpty()) deletedHabits else deletedHabits.filter { it.title.contains(trashQ, ignoreCase = true) }
            }
            val shownNotes = remember(deletedNotes, trashQ) {
                if (trashQ.isEmpty()) deletedNotes else deletedNotes.filter {
                    val cleanBody = if (it.body_format == Markdown.FORMAT) Markdown.plainText(it.body) else it.body
                    it.title.contains(trashQ, ignoreCase = true) || cleanBody.contains(trashQ, ignoreCase = true)
                }
            }
            fun purgeCountdown(deletedAt: Long): String {
                if (!DesktopApp.prefTrashAutoPurge()) return ""
                val daysLeft = (30L - ((System.currentTimeMillis() - deletedAt) / 86_400_000L)).coerceAtLeast(0L)
                return if (daysLeft <= 0L) " · 即将自动清理" else " · ${daysLeft} 天后自动清理"
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (tab) {
                        0 -> {
                            items(shownIdeas.size, key = { "trash-i-${shownIdeas[it]._id}" }) { i ->
                                val idea = shownIdeas[i]
                                val dKey = "trash-i-${idea._id}"
                                val preview = idea.content.lineSequence().firstOrNull { it.isNotBlank() }?.take(60) ?: "（附件想法）"
                                TrashRow(dKey, preview, "删除于 ${dateHead(idea.deleted)} ${timeOf(idea.deleted)}${purgeCountdown(idea.deleted)}",
                                    onRestore = {
                                        db.yiqi.transaction {
                                            IdeaActions.restoreIdea(db, idea._id, System.currentTimeMillis())
                                            db.yiqi.attachmentsQueries.restoreForIdea(System.currentTimeMillis(), idea._id)
                                        }
                                        DesktopApp.bump()
                                    },
                                    onPurge = {
                                        pendingPurge = preview to {
                                            val commit = {
                                                val candidatePaths = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                                                    .filter { it.idea == idea._id }.map { it.path }
                                                db.yiqi.transaction {
                                                    db.yiqi.attachmentsQueries.deleteForIdea(idea._id)
                                                    db.yiqi.ideasQueries.deleteIdeaHard(idea._id)
                                                }
                                                WindowsMedia.deleteUnusedMediaFiles(db, candidatePaths)
                                                DesktopApp.bump()
                                            }
                                            if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.DUST, commit) else commit()
                                        }
                                    },
                                )
                            }
                            if (shownIdeas.isEmpty()) item { EmptyMascotState(if (trashQ.isNotEmpty()) "没有匹配的想法" else "回收站里没有想法", kind = DomainKind.IDEA) }
                        }
                        1 -> {
                            items(shownTasks.size, key = { "trash-t-${shownTasks[it]._id}" }) { i ->
                                val t = shownTasks[i]
                                val dKey = "trash-t-${t._id}"
                                TrashRow(dKey, t.title.ifBlank { "（无标题）" }, "删除于 ${dateHead(t.deleted)} ${timeOf(t.deleted)}${purgeCountdown(t.deleted)}",
                                    onRestore = {
                                        ProjectActions.restoreMainTask(db, t._id, System.currentTimeMillis())
                                        DesktopApp.bump()
                                    },
                                    onPurge = {
                                        val label = t.title.ifBlank { "（无标题）" }
                                        pendingPurge = label to {
                                            val commit = {
                                                db.yiqi.transaction {
                                                    db.yiqi.remindersQueries.deleteForTask(t._id)
                                                    db.yiqi.subsQueries.deleteForTask(t._id)
                                                    db.yiqi.tagsQueries.deleteForTask(t._id)
                                                    db.yiqi.tasksQueries.deleteTaskHard(t._id)
                                                }
                                                DesktopApp.bump()
                                            }
                                            if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                                        }
                                    },
                                )
                            }
                            if (shownTasks.isEmpty()) item { EmptyMascotState(if (trashQ.isNotEmpty()) "没有匹配的待办" else "回收站里没有待办", kind = DomainKind.TASK) }
                        }
                        2 -> {
                            items(shownProjects.size, key = { "trash-p-${shownProjects[it].project._id}" }) { i ->
                                val candidate = shownProjects[i]
                                val project = candidate.project
                                val dKey = "trash-p-${project._id}"
                                val subtitle = buildString {
                                    append("项目 · 删除于 ${dateHead(project.deleted)} ${timeOf(project.deleted)}")
                                    append(purgeCountdown(project.deleted))
                                    if (candidate.coDeletedTaskCount > 0) {
                                        append(" · 同批任务 ${candidate.coDeletedTaskCount} 条")
                                    }
                                }
                                TrashRow(
                                    dKey,
                                    project.title.ifBlank { "（无标题项目）" },
                                    subtitle,
                                    onRestore = { pendingProjectRestore = candidate },
                                    onPurge = {
                                        val label = project.title.ifBlank { "（无标题项目）" }
                                        pendingPurge = label to {
                                            val commit = {
                                                // 永久删除项目时绝不静默删除其任务：同批任务留在待办回收站，存活任务保持原样
                                                db.yiqi.transaction {
                                                    db.yiqi.project_notesQueries.deleteForProjectHard(project._id)
                                                    db.yiqi.projectsQueries.deleteProjectHard(project._id)
                                                }
                                                DesktopApp.bump()
                                            }
                                            if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                                        }
                                    },
                                )
                            }
                            if (shownProjects.isEmpty()) item { EmptyMascotState(if (trashQ.isNotEmpty()) "没有匹配的项目" else "回收站里没有项目", kind = DomainKind.TASK) }
                        }
                        3 -> {
                            items(shownHabits.size, key = { "trash-h-${shownHabits[it]._id}" }) { i ->
                                val h = shownHabits[i]
                                val dKey = "trash-h-${h._id}"
                                TrashRow(dKey, h.title, "习惯 · 删除于 ${dateHead(h.deleted)} ${timeOf(h.deleted)}${purgeCountdown(h.deleted)}",
                                    onRestore = {
                                        db.yiqi.habitsQueries.restoreHabit(System.currentTimeMillis(), h._id)
                                        DesktopApp.bump()
                                    },
                                    onPurge = {
                                        pendingPurge = h.title to {
                                            val commit = {
                                                db.yiqi.transaction {
                                                    db.yiqi.habit_logsQueries.deleteForHabit(h._id)
                                                    db.yiqi.habitsQueries.deleteHabitHard(h._id)
                                                }
                                                DesktopApp.bump()
                                            }
                                            if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                                        }
                                    },
                                )
                            }
                            if (shownHabits.isEmpty()) item { EmptyMascotState(if (trashQ.isNotEmpty()) "没有匹配的习惯" else "回收站里没有习惯", kind = DomainKind.HABIT) }
                        }
                        else -> {
                            items(shownNotes.size, key = { "trash-n-${shownNotes[it]._id}" }) { i ->
                                val n = shownNotes[i]
                                val dKey = "trash-n-${n._id}"
                                val cleanBody = if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
                                val preview = n.title.ifBlank { cleanBody.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }.ifBlank { "（空记事）" }
                                TrashRow(dKey, preview, "删除于 ${dateHead(n.deleted)} ${timeOf(n.deleted)}${purgeCountdown(n.deleted)}",
                                    onRestore = {
                                        db.yiqi.notesQueries.restoreNote(System.currentTimeMillis(), n._id)
                                        DesktopApp.bump()
                                    },
                                    onPurge = {
                                        pendingPurge = preview to {
                                            val commit = {
                                                val candidatePaths = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                                                    .filter { it.note == n._id }.map { it.path }
                                                db.yiqi.transaction {
                                                    db.yiqi.project_notesQueries.deleteForNoteHard(n._id)
                                                    db.yiqi.attachmentsQueries.deleteForNote(n._id)
                                                    db.yiqi.notesQueries.deleteNoteHard(n._id)
                                                }
                                                WindowsMedia.deleteUnusedMediaFiles(db, candidatePaths)
                                                DesktopApp.bump()
                                            }
                                            if (dissolve != null) dissolve.trigger(dKey, DissolvePreset.SHATTER, commit) else commit()
                                        }
                                    },
                                )
                            }
                            if (shownNotes.isEmpty()) item { EmptyMascotState(if (trashQ.isNotEmpty()) "没有匹配的记事" else "回收站里没有记事", kind = DomainKind.NOTE) }
                        }
                    }
                }
                DesktopVerticalScrollbar(listState)
            }
        }
    }

    pendingProjectRestore?.let { candidate ->
        val project = candidate.project
        val coDeleted = candidate.coDeletedTaskCount
        AlertDialog(
            onDismissRequest = { pendingProjectRestore = null },
            title = { Text("恢复项目") },
            text = {
                Text(
                    if (coDeleted > 0) {
                        "将恢复项目「${project.title}」及其原始 UUID。该项目有 $coDeleted 条同批删除的待办：请明确选择仅恢复项目，还是连同同批任务一起恢复（不会恢复其他未选中的回收站记录）。"
                    } else {
                        "将恢复项目「${project.title}」及其原始 UUID。本次仅恢复该项目，不会自动恢复其他回收站记录，也不会自动为无归属待办推断项目。"
                    },
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (coDeleted > 0) {
                        TextButton(onClick = {
                            restoreSelectedProjects(db, listOf(project._id), restoreCoDeletedTasks = false, nowMillis = System.currentTimeMillis())
                            pendingProjectRestore = null
                            DesktopApp.bump()
                        }) { Text("仅恢复项目") }
                        Button(onClick = {
                            restoreSelectedProjects(db, listOf(project._id), restoreCoDeletedTasks = true, nowMillis = System.currentTimeMillis())
                            pendingProjectRestore = null
                            DesktopApp.bump()
                        }) { Text("恢复项目及同批任务") }
                    } else {
                        Button(onClick = {
                            restoreSelectedProjects(db, listOf(project._id), restoreCoDeletedTasks = false, nowMillis = System.currentTimeMillis())
                            pendingProjectRestore = null
                            DesktopApp.bump()
                        }) { Text("恢复项目") }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { pendingProjectRestore = null }) { Text("取消") } },
        )
    }

    pendingPurge?.let { (label, runPurge) ->
        AlertDialog(
            onDismissRequest = { pendingPurge = null },
            title = { Text("彻底删除") },
            text = { Text("确定要永久删除「$label」吗？删除后将无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingPurge = null
                    runPurge()
                }) { Text("彻底删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { pendingPurge = null }) { Text("取消") } },
        )
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { if (!clearing) confirmEmpty = false },
            title = { Text("清空回收站") },
            text = { Text("将永久删除回收站内全部 ${deletedIdeas.size} 条想法、${deletedTasks.size} 条待办、${deletedProjects.size} 个项目、${deletedHabits.size} 个习惯与 ${deletedNotes.size} 条记事（及不再被引用的附件文件），无法恢复。") },
            confirmButton = {
                TextButton(
                    enabled = !trashBusy,
                    onClick = {
                        if (trashBusy || dissolve?.hasBusy() == true) return@TextButton
                        clearing = true
                        val noteIdsSnapshot = deletedNotes.mapTo(HashSet()) { it._id }
                        val ideaIdsSnapshot = deletedIdeas.mapTo(HashSet()) { it._id }
                        scope.launch(Dispatchers.Swing) {
                            try {
                                withContext(Dispatchers.IO) {
                                    val allAttachments = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                                    val deletedAttachmentIds = allAttachments.filter { it.deleted != 0L }.map { it._id }
                                    val candidatePaths = allAttachments
                                        .filter { (it.note in noteIdsSnapshot) || (it.idea in ideaIdsSnapshot) || it.deleted != 0L }
                                        .map { it.path }
                                    db.yiqi.transaction {
                                        db.yiqi.tasksQueries.deleteOrphanReminders()
                                        db.yiqi.tasksQueries.deleteOrphanSubs()
                                        db.yiqi.tasksQueries.deleteOrphanTags()
                                        db.yiqi.tasksQueries.purgeDeletedTasks()
                                        db.yiqi.project_notesQueries.purgeDeletedProjectNotes()
                                        db.yiqi.projectsQueries.purgeDeletedProjects()
                                        db.yiqi.notesQueries.deleteOrphanAttachments()
                                        db.yiqi.notesQueries.purgeDeletedNotes()
                                        db.yiqi.ideasQueries.deleteOrphanIdeaAttachments()
                                        db.yiqi.ideasQueries.purgeDeletedIdeas()
                                        db.yiqi.habit_logsQueries.deleteOrphanHabitLogs()
                                        db.yiqi.habitsQueries.purgeDeletedHabits()
                                        deletedAttachmentIds.forEach { attId ->
                                            db.yiqi.attachmentsQueries.deleteAttachment(attId)
                                        }
                                    }
                                    WindowsMedia.deleteUnusedMediaFiles(db, candidatePaths)
                                    WindowsMedia.clearThumbCache()
                                }
                                DesktopApp.bump()
                            } finally {
                                clearing = false
                                confirmEmpty = false
                            }
                        }
                    },
                ) { Text(if (clearing) "正在清空…" else "清空", color = if (trashBusy) MaterialTheme.colorScheme.outline else Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }, enabled = !clearing) { Text("取消") } },
        )
    }
}

@Composable
private fun TrashRow(
    dissolveKey: String,
    title: String,
    subtitle: String,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    val busy = LocalDissolveController.current?.isBusy(dissolveKey) == true
    val dark = Pal.isDark(MaterialTheme.colorScheme)
    Surface(
        modifier = Modifier.fillMaxWidth().dissolveTarget(dissolveKey),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
            TextButton(onClick = onRestore, enabled = !busy) { Text("恢复") }
            TextButton(onClick = onPurge, enabled = !busy) { Text("彻底删除", color = Pal.dangerColor(dark)) }
        }
    }
}

@Composable
private fun TrashTabSelector(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    SingleChoiceSegmentedButtonRow {
        tabs.forEachIndexed { idx, label ->
            SegmentedButton(
                selected == idx,
                { onSelect(idx) },
                icon = {},
                shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
            ) {
                Text(label, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}
internal fun matchingSettings(query: String): List<SettingsCategory> = SettingsCategory.entries.filter { category ->
    val keywords = when (category) {
        SettingsCategory.APPEARANCE -> "主题 浅色 深色 字号 文字大小 密度 布局 强调色 动效"
        SettingsCategory.REMINDERS -> "通知 闹钟 强提醒 开机自启 时长 系统"
        SettingsCategory.SHORTCUTS -> "全局热键 速记 快捷键 Ctrl"
        SettingsCategory.PET -> "宠物 桌宠 番茄钟 全屏 专注 写作 隐藏 VRM 角色"
        SettingsCategory.SYNC -> "登录 注册 设备 服务器 同步 账号 待上传"
        SettingsCategory.BACKUP -> "导入 导出 还原 备份 恢复 自动 回收站 ZIP"
        SettingsCategory.ABOUT -> "版本 关于 意栖"
    }
    (category.title + " " + keywords).contains(query.trim(), ignoreCase = true)
}
