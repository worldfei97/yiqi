package io.github.wufei.yiqi.android

import android.app.Activity
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wufei.yiqi.AppInfo
import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** 设置：主题、提醒、回收站、备份和关于信息。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    dark: Boolean,
    dataVersion: Int,
    expandSyncInitially: Boolean = false,
    onBump: () -> Unit,
    onOpenTrash: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    var showTheme by remember { mutableStateOf(false) }
    var showAccent by remember { mutableStateOf(false) }
    var showAlarmDuration by remember { mutableStateOf(false) }
    var showAlarmSound by remember { mutableStateOf(false) }
    var showAutoBackups by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var importResult by remember { mutableStateOf<String?>(null) }
    var backupBusy by remember { mutableStateOf(false) }
    var showExportPassword by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var pendingExportPassword by remember { mutableStateOf("") }
    var pendingImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var importPassword by remember { mutableStateOf("") }
    var importPasswordError by remember { mutableStateOf<String?>(null) }
    val backupScope = rememberCoroutineScope()
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var reminderStyleExpanded by rememberSaveable { mutableStateOf(false) }
    var permissionExpanded by rememberSaveable { mutableStateOf(false) }
    var backupExpanded by rememberSaveable { mutableStateOf(false) }
    var resumeTick by remember { mutableIntStateOf(0) }
    var alarmStrong by remember { mutableStateOf(app.prefs.getBoolean(Reminders.PREF_ALARM_STRONG, true)) }
    var alarmDurationSec by remember { mutableIntStateOf(app.prefs.getInt(Reminders.PREF_ALARM_DURATION_SEC, 60)) }
    var alarmSoundMode by remember {
        mutableStateOf(app.prefs.getString(Reminders.PREF_ALARM_SOUND_MODE, Reminders.SOUND_MODE_DEFAULT) ?: Reminders.SOUND_MODE_DEFAULT)
    }
    var alarmRingtoneName by remember {
        mutableStateOf(app.prefs.getString(Reminders.PREF_ALARM_RINGTONE_NAME, "") ?: "")
    }
    var autoBackupEnabled by remember { mutableStateOf(app.isAutoBackupEnabled()) }
    var trashAutoPurge by remember { mutableStateOf(app.isTrashAutoPurgeEnabled()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused

    fun checkExactAlarm(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val mode = appOps.unsafeCheckOpNoThrow(
            "android:schedule_exact_alarm",
            Process.myUid(),
            context.packageName,
        )
        return when (mode) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_ERRORED, AppOpsManager.MODE_IGNORED -> false
            else -> Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        }
    }

    fun checkIgnoringBattery(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    fun checkFullScreenIntent(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    var exactAlarmGranted by remember { mutableStateOf(checkExactAlarm()) }
    var ignoringBattery by remember { mutableStateOf(checkIgnoringBattery()) }
    var fullScreenGranted by remember { mutableStateOf(checkFullScreenIntent()) }
    var keepAliveEnabled by remember { mutableStateOf(KeepAliveService.isEnabled(context)) }

    // 权限有缺失时自动展开「系统权限与测试」，避免把待处理项藏在折叠里。
    LaunchedEffect(exactAlarmGranted, ignoringBattery, fullScreenGranted) {
        if (!exactAlarmGranted || !ignoringBattery || !fullScreenGranted) {
            permissionExpanded = true
        }
    }

    fun refreshPermissions() {
        exactAlarmGranted = checkExactAlarm()
        ignoringBattery = checkIgnoringBattery()
        fullScreenGranted = checkFullScreenIntent()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_RESUME) {
                refreshPermissions()
                resumeTick++
                Reminders.rescheduleAll(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(resumeTick, windowFocused) {
        refreshPermissions()
        kotlinx.coroutines.delay(250)
        refreshPermissions()
    }

    fun collectStylePrefs() = buildJsonObject {
        app.prefs.all.filterKeys { it.startsWith("list_color:") || it.startsWith("list_icon:") }
            .forEach { (k, v) -> (v as? Int)?.let { put(k, it) } }
    }

    val ringtonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val picked: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            if (picked == null) {
                alarmSoundMode = Reminders.SOUND_MODE_VIBRATE_ONLY
                alarmRingtoneName = ""
                app.prefs.edit()
                    .putString(Reminders.PREF_ALARM_SOUND_MODE, Reminders.SOUND_MODE_VIBRATE_ONLY)
                    .remove(Reminders.PREF_ALARM_RINGTONE_URI)
                    .remove(Reminders.PREF_ALARM_RINGTONE_NAME)
                    .apply()
            } else {
                val title = runCatching { RingtoneManager.getRingtone(context, picked)?.getTitle(context) }
                    .getOrNull()?.takeIf { it.isNotBlank() } ?: "自定义铃声"
                alarmSoundMode = Reminders.SOUND_MODE_CUSTOM
                alarmRingtoneName = title
                app.prefs.edit()
                    .putString(Reminders.PREF_ALARM_SOUND_MODE, Reminders.SOUND_MODE_CUSTOM)
                    .putString(Reminders.PREF_ALARM_RINGTONE_URI, picked.toString())
                    .putString(Reminders.PREF_ALARM_RINGTONE_NAME, title)
                    .apply()
            }
        }
    }

    fun launchRingtonePicker() {
        val currentUri = app.prefs.getString(Reminders.PREF_ALARM_RINGTONE_URI, null)
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "选择提醒铃声")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, currentUri)
        }
        runCatching { ringtonePicker.launch(intent) }.onFailure {
            importResult = "无法打开系统铃声选择器"
        }
    }

    fun performImport(bytes: ByteArray, password: String?) {
        backupBusy = true
        importResult = "正在导入备份…"
        backupScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val safetyFile = AutoBackup.writeSafetyCopy(
                        backupDir = app.autoBackupDir,
                        db = app.db,
                        nowMillis = System.currentTimeMillis(),
                        kind = "pre-import",
                        settings = app.collectStylePrefs(),
                    ) { name -> app.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
                    val result = Backup.importFrom(bytes, app.db, app.mediaDir, safetyFile.absolutePath, password = password)
                    // 清单样式偏好原样写回
                    result.settings?.jsonObject?.forEach { (k, v) ->
                        if (k.startsWith("list_color:") || k.startsWith("list_icon:")) {
                            app.prefs.edit().putInt(k, (v as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0).apply()
                        }
                    }
                    SchemaMigrations.backfillUuids(app.db, System.currentTimeMillis())
                    app.ensureUnfiledList()
                    Reminders.rescheduleAll(context)
                    "已导入 ${result.ideas} 条想法、${result.tasks} 条待办、${result.habits} 个习惯、${result.notes} 条记事\n导入前副本：${result.safety}"
                }
            }
            outcome.onSuccess {
                onBump()
                importResult = it
            }.onFailure {
                if (password != null) {
                    // 密码错误/文件损坏时重新打开密码框，方便直接重试
                    pendingImportBytes = bytes
                    importPassword = ""
                    importPasswordError = it.message
                    importResult = null
                } else {
                    importResult = "导入失败：${it.message}"
                }
            }
            backupBusy = false
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null && !backupBusy) {
            backupBusy = true
            importResult = "正在导出备份…"
            backupScope.launch {
                val password = pendingExportPassword.takeIf { it.isNotEmpty() }
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        val stylePrefs = collectStylePrefs()
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            Backup.exportTo(out, app.db, stylePrefs, password = password) { name ->
                                app.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes()
                            }
                        } ?: error("无法写入所选文件")
                    }
                }
                importResult = outcome.fold(
                    onSuccess = { if (password != null) "已导出加密备份" else "已导出备份" },
                    onFailure = { "导出失败：${it.message}" },
                )
                pendingExportPassword = ""
                backupBusy = false
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !backupBusy) {
            backupBusy = true
            importResult = "正在读取备份…"
            backupScope.launch {
                val read = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("无法读取所选文件")
                    }
                }
                backupBusy = false
                read.onSuccess { bytes ->
                    if (Backup.isEncrypted(bytes)) {
                        pendingImportBytes = bytes
                        importPassword = ""
                        importPasswordError = null
                    } else {
                        performImport(bytes, password = null)
                    }
                }.onFailure {
                    importResult = "导入失败：${it.message}"
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            title = { Text("设置", fontWeight = FontWeight.SemiBold) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        val scrollState = rememberScrollState()
        LaunchedEffect(expandSyncInitially) {
            if (expandSyncInitially) {
                kotlinx.coroutines.delay(80)
                scrollState.animateScrollTo(scrollState.maxValue)
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(scrollState).padding(horizontal = 16.dp, vertical = 8.dp)) {
            val divColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            SettingsSectionTitle("外观与动效")
            SettingsGroupCard {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { showTheme = true }.padding(vertical = 15.dp)) {
                    Text("主题", fontSize = 16.sp)
                    Spacer(Modifier.weight(1f))
                    Text(themeName(app.prefs.getInt("theme_mode", 0)), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                }
                HorizontalDivider(color = divColor)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { showAccent = true }.padding(vertical = 15.dp)) {
                    Text("强调色", fontSize = 16.sp)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(12.dp).clip(CircleShape).background(Pal.accent))
                    Spacer(Modifier.width(8.dp))
                    Text(accentName(app.prefs.getInt("accent", 0)), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                }
                HorizontalDivider(color = divColor)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("界面动效", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (Pal.dynamicMotion) "动态：小栖呼吸互动与丝滑过渡（默认）" else "静态：极简无动画，省电低打扰",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    ToySwitch(Pal.dynamicMotion, { checked ->
                        Pal.dynamicMotion = checked
                        app.prefs.edit().putBoolean("dynamic_motion", checked).apply()
                        onBump()
                    })
                }
            }

            SettingsSectionTitle("进阶设置")
            SettingsGroupCard {
                val pendingPermissionCount = listOf(
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !exactAlarmGranted,
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !fullScreenGranted,
                    !ignoringBattery,
                ).count { it }
                val advancedSummary = buildList {
                    add(if (alarmStrong) "强提醒开" else "强提醒关")
                    add(if (keepAliveEnabled) "后台守护开" else "后台守护关")
                }.joinToString(" · ")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { advancedExpanded = !advancedExpanded }
                        .padding(vertical = 13.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("提醒与后台守护", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "通知、铃声、权限与测试 · $advancedSummary",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        // 权限待处理用暖橙琥珀小徽章单独一行，不挤占副标题导致换行零散
                        if (pendingPermissionCount > 0) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Pal.priorityMid.copy(alpha = if (dark) 0.26f else 0.16f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    "$pendingPermissionCount 项权限待处理",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Pal.priorityInk(2, dark),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        if (advancedExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        if (advancedExpanded) "收起进阶设置" else "展开进阶设置",
                        Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (advancedExpanded) {
                    HorizontalDivider(color = divColor)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("通知显示任务标题", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(if (app.prefs.getBoolean("show_title", false)) "开：通知正文显示任务标题" else "关：通知正文一律「你有一条提醒」", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Spacer(Modifier.width(12.dp))
                    ToySwitch(app.prefs.getBoolean("show_title", false), {
                        app.prefs.edit().putBoolean("show_title", it).apply()
                        onBump()
                    })
                }
                HorizontalDivider(color = divColor)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("强提醒闹钟", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            when {
                                !alarmStrong -> "关：仅发送普通系统提醒通知"
                                alarmSoundMode == Reminders.SOUND_MODE_VIBRATE_ONLY -> "开：到点持续震动（仅震动不响铃）并锁屏全屏弹出"
                                else -> "开：到点持续响铃震动并锁屏全屏弹出"
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    ToySwitch(alarmStrong, { checked ->
                        alarmStrong = checked
                        app.prefs.edit().putBoolean(Reminders.PREF_ALARM_STRONG, checked).apply()
                        onBump()
                    })
                }
                HorizontalDivider(color = divColor)
                if (alarmStrong) {
                    val alarmSoundSummary = when (alarmSoundMode) {
                        Reminders.SOUND_MODE_VIBRATE_ONLY -> "仅震动"
                        Reminders.SOUND_MODE_CUSTOM -> alarmRingtoneName.ifBlank { "自定义铃声" }
                        else -> "默认铃声"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { reminderStyleExpanded = !reminderStyleExpanded }
                            .padding(vertical = 13.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("提醒方式", fontSize = 16.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "$alarmSoundSummary · 响铃 $alarmDurationSec 秒",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Icon(
                            if (reminderStyleExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            if (reminderStyleExpanded) "收起提醒方式" else "展开提醒方式",
                            Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (reminderStyleExpanded) {
                        HorizontalDivider(color = divColor)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { showAlarmSound = true }.padding(vertical = 15.dp),
                        ) {
                            Text("提醒铃声与震动", fontSize = 16.sp)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                alarmSoundSummary,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                            )
                        }
                        HorizontalDivider(color = divColor)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { showAlarmDuration = true }.padding(vertical = 15.dp),
                        ) {
                            Text("响铃持续时间", fontSize = 16.sp)
                            Spacer(Modifier.weight(1f))
                            Text("$alarmDurationSec 秒", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(color = divColor)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("后台常驻守护", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (keepAliveEnabled) "开：保留守护通知，划掉任务卡片后仍持续保护提醒" else "关：仅依靠系统闹钟在到点时唤醒",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    ToySwitch(keepAliveEnabled, { checked ->
                        keepAliveEnabled = checked
                        app.prefs.edit().putBoolean(KeepAliveService.PREF_KEEP_ALIVE, checked).apply()
                        KeepAliveService.sync(context)
                        onBump()
                    })
                }
                HorizontalDivider(color = divColor)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { permissionExpanded = !permissionExpanded }
                        .padding(vertical = 13.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("系统权限与测试", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (pendingPermissionCount == 0) {
                                "全部已授权 · 可测试强提醒"
                            } else {
                                "$pendingPermissionCount 项待处理 · 点开设置或测试"
                            },
                            fontSize = 12.sp,
                            color = if (pendingPermissionCount == 0) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        if (permissionExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        if (permissionExpanded) "收起系统权限与测试" else "展开系统权限与测试",
                        Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (permissionExpanded) {
                    HorizontalDivider(color = divColor)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                            .setData(Uri.parse("package:${context.packageName}")),
                                    )
                                }.onFailure {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                            .setData(Uri.parse("package:${context.packageName}")),
                                    )
                                }
                            }.padding(vertical = 12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("精确闹钟权限", fontSize = 16.sp)
                                Spacer(Modifier.height(2.dp))
                                Text("防省电模式延迟，保证到点准时提醒", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            Spacer(Modifier.width(12.dp))
                            PermissionBadge(exactAlarmGranted)
                        }
                        HorizontalDivider(color = divColor)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                                        .setData(Uri.parse("package:${context.packageName}")),
                                )
                            }.onFailure {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                        .setData(Uri.parse("package:${context.packageName}")),
                                )
                            }
                        }.padding(vertical = 12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("锁屏全屏提醒权限", fontSize = 16.sp)
                            Spacer(Modifier.height(2.dp))
                            Text("允许锁屏状态下直接亮屏弹出强提醒界面", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        Spacer(Modifier.width(12.dp))
                        PermissionBadge(fullScreenGranted)
                    }
                    HorizontalDivider(color = divColor)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        val primary = if (!ignoringBattery) {
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                .setData(Uri.parse("package:${context.packageName}"))
                        } else {
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        }
                        runCatching { context.startActivity(primary) }.onFailure {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            }
                        }
                    }.padding(vertical = 12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("电池优化白名单", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text("在系统设置中设为「不允许」电池优化，防后台冻结", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Spacer(Modifier.width(12.dp))
                    PermissionBadge(ignoringBattery, grantedText = "已加入", ungrantedText = "去设置")
                }
                HorizontalDivider(color = divColor)
                AppDetailsGuideRow()
                HorizontalDivider(color = divColor)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        Reminders.scheduleTest(context, 5_000L)
                        importResult = "已安排 5 秒后强提醒测试，可立即锁屏或切出应用观察效果"
                    }.padding(vertical = 12.dp),
                ) {
                    val lastScheduled = app.prefs.getLong(Reminders.PREF_LAST_SCHEDULED, 0L)
                    val lastFired = app.prefs.getLong(Reminders.PREF_LAST_FIRED, 0L)
                    Column(Modifier.weight(1f)) {
                        Text("测试强提醒（5 秒后）", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        val statusText = buildString {
                            append("最近调度：")
                            append(if (lastScheduled > 0L) Ui.time(lastScheduled) else "无")
                            append("  ·  最近触发：")
                            append(if (lastFired > 0L) Ui.time(lastFired) else "无")
                        }
                        Text(statusText, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("立即测试", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                }
                }
                }
            }

            SettingsSectionTitle("数据与备份")
            SettingsGroupCard {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onOpenTrash() }.padding(vertical = 15.dp)) {
                    Text("回收站", fontSize = 16.sp)
                    Spacer(Modifier.weight(1f))
                    val trashCount = remember(dataVersion) {
                        app.db.yiqi.ideasQueries.selectAllIdeas().executeAsList().count { it.deleted != 0L } +
                            app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().count { it.deleted != 0L } +
                            app.db.yiqi.habitsQueries.selectAllHabits().executeAsList().count { it.deleted != 0L } +
                            app.db.yiqi.notesQueries.selectAllNotes().executeAsList().count { it.deleted != 0L } +
                            app.db.yiqi.projectsQueries.selectAllProjects().executeAsList().count { it.deleted != 0L }
                    }
                    Text("$trashCount 项", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                }
                HorizontalDivider(color = divColor)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("回收站 30 天自动清理", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (trashAutoPurge) "开：自动永久清理删除满 30 天的想法、待办、习惯、记事及闲置附件" else "关：回收站内容一直保留，直到手动清空",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    ToySwitch(trashAutoPurge, { checked ->
                        trashAutoPurge = checked
                        app.prefs.edit().putBoolean(App.PREF_TRASH_AUTO_PURGE, checked).apply()
                        if (checked) {
                            Thread {
                                val res = runCatching { app.runTrashAutoPurgeIfEnabled() }.getOrNull()
                                if (res != null && res.totalPurged > 0) {
                                    android.os.Handler(android.os.Looper.getMainLooper()).post { onBump() }
                                }
                            }.start()
                        }
                        onBump()
                    })
                }
                HorizontalDivider(color = divColor)
                val autoBackupFiles = remember(dataVersion, showAutoBackups, resumeTick) {
                    io.github.wufei.yiqi.backup.AutoBackup.list(app.autoBackupDir)
                }
                val lastAutoMs = app.prefs.getLong(App.PREF_LAST_AUTO_BACKUP, 0L)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("自动本地备份", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        val desc = if (autoBackupEnabled) {
                            val tail = if (lastAutoMs > 0L) " · 最近 ${Ui.dateHead(lastAutoMs)} ${Ui.time(lastAutoMs)}" else ""
                            "每天自动备份，最多保留 7 份（含导入/恢复前安全副本，已存 ${autoBackupFiles.size} 份$tail）"
                        } else {
                            "关：仅在手动点击「导出备份」时生成备份文件"
                        }
                        Text(desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Spacer(Modifier.width(12.dp))
                    ToySwitch(autoBackupEnabled, { checked ->
                        autoBackupEnabled = checked
                        app.prefs.edit().putBoolean(App.PREF_AUTO_BACKUP, checked).apply()
                        if (checked) Thread { runCatching { app.runAutoBackupIfDue() } }.start()
                        onBump()
                    })
                }
                HorizontalDivider(color = divColor)
                val latestBackupMs = if (lastAutoMs > 0L) {
                    lastAutoMs
                } else {
                    autoBackupFiles.maxOfOrNull { it.lastModified() } ?: 0L
                }
                val backupFilesSummary = when {
                    backupBusy -> "正在处理备份…"
                    autoBackupFiles.isEmpty() -> "暂无备份文件"
                    else -> "${autoBackupFiles.size} 份 · 最近 ${Ui.dateHead(latestBackupMs)} ${Ui.time(latestBackupMs)}"
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { backupExpanded = !backupExpanded }
                        .padding(vertical = 13.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("备份与恢复", fontSize = 16.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            backupFilesSummary,
                            fontSize = 12.sp,
                            color = if (backupBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        if (backupExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        if (backupExpanded) "收起备份与恢复" else "展开备份与恢复",
                        Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (backupExpanded) {
                    HorizontalDivider(color = divColor)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { showAutoBackups = true }.padding(vertical = 15.dp),
                    ) {
                        Text("管理自动备份", fontSize = 16.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${autoBackupFiles.size} 份", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = divColor)
                    if (backupBusy) {
                        Text(
                            "正在处理备份，请勿退出…",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        )
                        HorizontalDivider(color = divColor)
                    }
                    Text(
                        "导出备份",
                        fontSize = 16.sp,
                        color = if (backupBusy) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !backupBusy) {
                            exportPassword = ""
                            showExportPassword = true
                        }.padding(vertical = 15.dp),
                    )
                    HorizontalDivider(color = divColor)
                    Text(
                        "导入备份",
                        fontSize = 16.sp,
                        color = if (backupBusy) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !backupBusy) { import.launch(arrayOf("application/zip")) }.padding(vertical = 15.dp),
                    )
                }
            }

            SyncSettingsSection(dataVersion, onBump, initialExpanded = expandSyncInitially)

            SettingsSectionTitle("关于")
            SettingsGroupCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { showAbout = true }.padding(vertical = 15.dp),
                ) {
                    Text("关于意栖", fontSize = 16.sp)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showTheme) {
        AlertDialog(
            onDismissRequest = { showTheme = false },
            title = { Text("主题") },
            text = {
                // 纵向单选列表，大字号（1.5x）下不挤压换行，且点选即刻生效
                Column {
                    listOf(0 to "跟随系统", 1 to "浅色", 2 to "深色").forEach { (v, name) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    app.prefs.edit().putInt("theme_mode", v).apply()
                                    Pal.themeMode = v
                                    onBump()
                                }
                                .padding(vertical = 8.dp),
                        ) {
                            RadioButton(
                                selected = Pal.themeMode == v,
                                onClick = {
                                    app.prefs.edit().putInt("theme_mode", v).apply()
                                    Pal.themeMode = v
                                    onBump()
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(name, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTheme = false }) { Text("完成") } },
        )
    }
    if (showAccent) {
        AlertDialog(
            onDismissRequest = { showAccent = false },
            title = { Text("强调色") },
            text = {
                // 色板即点即生效（写入前后台读 Pal.accent 保证选中圈同步）；8 色 4 列两行
                val presets = if (dark) Pal.accentPresetsDark else Pal.accentPresets
                val selectedIndex = presets.indexOf(Pal.accent)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Pal.accentNames.chunked(4).forEachIndexed { row, names ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            names.forEachIndexed { col, name ->
                                val v = row * 4 + col
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            app.prefs.edit().putInt("accent", v).apply()
                                            Pal.applyAccent(v, dark)
                                            onBump()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                ) {
                                    Box(
                                        Modifier.size(46.dp)
                                            .border(
                                                if (selectedIndex == v) BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface) else BorderStroke(0.dp, androidx.compose.ui.graphics.Color.Transparent),
                                                CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            Modifier.size(38.dp).background(presets[v], CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (selectedIndex == v) Icon(
                                                Icons.Filled.Check, null, Modifier.size(22.dp),
                                                tint = if (dark) androidx.compose.ui.graphics.Color(0xFF0E131B) else androidx.compose.ui.graphics.Color.White,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(name, fontSize = 12.sp, color = if (selectedIndex == v) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAccent = false }) { Text("完成") } },
        )
    }
    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 头部小图标 + 应用名；标语只留在抽屉一处，这里不重复
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(BrandTileBrush),
                            contentAlignment = Alignment.Center,
                        ) {
                            // 品牌标含黄点，不能走 Icon 的单色 tint，用 Image 原样渲染（同抽屉头部）
                            Image(
                                painter = rememberVectorPainter(IcBrandMark),
                                contentDescription = null,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(AppInfo.appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider()
                    AboutRow("版本", "${BuildConfig.VERSION_NAME}")
                    AboutRow("开发者", AppInfo.developerName)
                    AboutRow("隐私", AppInfo.privacyNote)
                }
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("关闭") } },
        )
    }
    if (showAutoBackups) {
        AutoBackupManagerDialog(
            onRestored = { msg ->
                showAutoBackups = false
                onBump()
                importResult = msg
            },
            onDismiss = {
                showAutoBackups = false
                onBump()
            },
        )
    }
    if (showAlarmSound) {
        AlarmSoundDialog(
            currentMode = alarmSoundMode,
            customName = alarmRingtoneName,
            onSelectDefault = {
                alarmSoundMode = Reminders.SOUND_MODE_DEFAULT
                app.prefs.edit().putString(Reminders.PREF_ALARM_SOUND_MODE, Reminders.SOUND_MODE_DEFAULT).apply()
                showAlarmSound = false
            },
            onPickCustom = {
                showAlarmSound = false
                launchRingtonePicker()
            },
            onSelectVibrateOnly = {
                alarmSoundMode = Reminders.SOUND_MODE_VIBRATE_ONLY
                app.prefs.edit().putString(Reminders.PREF_ALARM_SOUND_MODE, Reminders.SOUND_MODE_VIBRATE_ONLY).apply()
                showAlarmSound = false
            },
            onDismiss = { showAlarmSound = false },
        )
    }
    if (showAlarmDuration) {
        AlarmDurationDialog(
            currentSec = alarmDurationSec,
            onSelect = { sec ->
                alarmDurationSec = sec
                app.prefs.edit().putInt(Reminders.PREF_ALARM_DURATION_SEC, sec).apply()
                showAlarmDuration = false
            },
            onDismiss = { showAlarmDuration = false },
        )
    }
    importResult?.let { msg ->
        AlertDialog(
            onDismissRequest = { importResult = null },
            title = { Text("提示") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { importResult = null }) { Text("好") } },
        )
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
                        onValueChange = { exportPassword = it },
                        singleLine = true,
                        label = { Text("密码（可选）") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showExportPassword = false
                    pendingExportPassword = exportPassword
                    export.launch(Backup.fileName(System.currentTimeMillis()))
                }) { Text("选择保存位置") }
            },
            dismissButton = {
                TextButton(onClick = { showExportPassword = false }) { Text("取消") }
            },
        )
    }
    pendingImportBytes?.let { bytes ->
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
                    if (importPassword.isEmpty()) {
                        importPasswordError = "请输入备份密码"
                        return@TextButton
                    }
                    pendingImportBytes = null
                    performImport(bytes, password = importPassword)
                }) { Text("导入") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportBytes = null }) { Text("取消") }
            },
        )
    }
}

/** 关于对话框的信息行。 */
@Composable
private fun AboutRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.widthIn(min = 72.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}

private fun themeName(mode: Int) = when (mode) {
    1 -> "浅色"
    2 -> "深色"
    else -> "跟随系统"
}

private fun accentName(index: Int) = Pal.accentNames.getOrElse(index) { "蓝色" }
