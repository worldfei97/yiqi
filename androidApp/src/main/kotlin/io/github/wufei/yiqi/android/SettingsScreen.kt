package io.github.wufei.yiqi.android

import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Intent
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wufei.yiqi.AppInfo
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Tasks
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** 设置：主题、提醒、回收站、备份和关于信息。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(dark: Boolean, dataVersion: Int, onBump: () -> Unit, onOpenTrash: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    var showTheme by remember { mutableStateOf(false) }
    var showAccent by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var importResult by remember { mutableStateOf<String?>(null) }
    var resumeTick by remember { mutableIntStateOf(0) }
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

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            val stylePrefs = buildJsonObject {
                app.prefs.all.filterKeys { it.startsWith("list_color:") || it.startsWith("list_icon:") }
                    .forEach { (k, v) -> put(k, (v as Int)) }
            }
            context.contentResolver.openOutputStream(uri)?.use { out ->
                Backup.exportTo(out, app.db, stylePrefs) { name -> app.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
            }
            importResult = "已导出"
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@rememberLauncherForActivityResult
                val safetyFile = java.io.File(app.getExternalFilesDir(null), "pre-import-" + Backup.fileName(System.currentTimeMillis()))
                safetyFile.outputStream().use { out ->
                    Backup.exportTo(out, app.db) { name -> app.mediaDir.resolve(name).takeIf { it.isFile }?.readBytes() }
                }
                val result = Backup.importFrom(bytes, app.db, app.mediaDir, safetyFile.absolutePath)
                // 清单样式偏好原样写回
                result.settings?.jsonObject?.forEach { (k, v) ->
                    if (k.startsWith("list_color:") || k.startsWith("list_icon:")) {
                        app.prefs.edit().putInt(k, (v as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0).apply()
                    }
                }
                Recurrence.expand(app.db, System.currentTimeMillis())
                app.ensureUnfiledList()
                Reminders.rescheduleAll(context)
                onBump()
                importResult = "已导入 ${result.tasks} 条任务、${result.notes} 条记事\n导入前副本：${result.safety}"
            } catch (e: Exception) {
                importResult = "导入失败：${e.message}"
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            title = { Text("设置", fontWeight = FontWeight.SemiBold) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            val divColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = divColor)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { showTheme = true }.padding(vertical = 16.dp)) {
                Text("主题", fontSize = 16.sp)
                Spacer(Modifier.weight(1f))
                Text(themeName(app.prefs.getInt("theme_mode", 0)), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = divColor)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { showAccent = true }.padding(vertical = 16.dp)) {
                Text("强调色", fontSize = 16.sp)
                Spacer(Modifier.weight(1f))
                Text(accentName(app.prefs.getInt("accent", 0)), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = divColor)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("通知显示任务标题", fontSize = 16.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(if (app.prefs.getBoolean("show_title", false)) "开：通知正文显示任务标题" else "关：通知正文一律「你有一条提醒」", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
                Switch(app.prefs.getBoolean("show_title", false), {
                    app.prefs.edit().putBoolean("show_title", it).apply()
                    onBump()
                })
            }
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
                Switch(keepAliveEnabled, { checked ->
                    keepAliveEnabled = checked
                    app.prefs.edit().putBoolean(KeepAliveService.PREF_KEEP_ALIVE, checked).apply()
                    KeepAliveService.sync(context)
                    onBump()
                })
            }
            HorizontalDivider(color = divColor)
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
            HorizontalDivider(color = divColor)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onOpenTrash() }.padding(vertical = 16.dp)) {
                Text("回收站", fontSize = 16.sp)
                Spacer(Modifier.weight(1f))
                val trashCount = remember(dataVersion) {
                    app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().count { it.deleted != 0L } +
                        app.db.yiqi.notesQueries.selectAllNotes().executeAsList().count { it.deleted != 0L }
                }
                Text("$trashCount 项", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = divColor)
            Text("导出备份", fontSize = 16.sp, modifier = Modifier.fillMaxWidth().clickable { export.launch("yiqi-backup.zip") }.padding(vertical = 16.dp))
            HorizontalDivider(color = divColor)
            Text("导入备份", fontSize = 16.sp, modifier = Modifier.fillMaxWidth().clickable { import.launch(arrayOf("application/zip")) }.padding(vertical = 16.dp))
            HorizontalDivider(color = divColor)
            Text(
                "关于意栖", fontSize = 16.sp,
                modifier = Modifier.fillMaxWidth().clickable { showAbout = true }.padding(vertical = 16.dp),
            )
        }
    }

    if (showTheme) {
        AlertDialog(
            onDismissRequest = { showTheme = false },
            title = { Text("主题") },
            text = {
                // 分段按钮即点即生效，弹窗保持打开可反复试
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(0 to "跟随系统", 1 to "浅色", 2 to "深色").forEachIndexed { i, (v, name) ->
                        SegmentedButton(
                            selected = Pal.themeMode == v,
                            onClick = {
                                app.prefs.edit().putInt("theme_mode", v).apply()
                                Pal.themeMode = v
                                onBump()
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = 3),
                        ) { Text(name) }
                    }
                }
            },
            confirmButton = {},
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
                                        Modifier.size(44.dp)
                                            .background(presets[v], CircleShape)
                                            .border(
                                                if (selectedIndex == v) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else BorderStroke(0.dp, androidx.compose.ui.graphics.Color.Transparent),
                                                CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selectedIndex == v) Icon(
                                            Icons.Filled.Check, null, Modifier.size(22.dp),
                                            tint = if (dark) androidx.compose.ui.graphics.Color(0xFF0E131B) else androidx.compose.ui.graphics.Color.White,
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(name, fontSize = 12.sp, color = if (selectedIndex == v) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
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
    importResult?.let { msg ->
        AlertDialog(
            onDismissRequest = { importResult = null },
            title = { Text(msg) },
            confirmButton = { TextButton(onClick = { importResult = null }) { Text("好") } },
        )
    }
}

/** 权限状态小胶囊：未开启主色胶囊提示去开启，已开启浅底打勾。 */
@Composable
private fun PermissionBadge(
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

/** 关于对话框的信息行。 */
@Composable
private fun AboutRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(52.dp))
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}

private fun themeName(mode: Int) = when (mode) {
    1 -> "浅色"
    2 -> "深色"
    else -> "跟随系统"
}

private fun accentName(index: Int) = Pal.accentNames.getOrElse(index) { "蓝色" }

/** 回收站：任务与记事的软删行，恢复或永久删除；「清空」连附件媒体一起清——清空与永久删除都先弹确认。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(dataVersion: Int, onBump: () -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.app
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
        if (tasks.isEmpty() && notes.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Delete, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                    Spacer(Modifier.height(10.dp))
                    Text("回收站是空的", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
        LazyColumn(Modifier.fillMaxSize()) {
            tasks.forEach { t ->
                item("t-${t._id}") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.title, fontSize = 15.sp)
                            Text("任务 · 删除于 " + Ui.dateHead(t.deleted), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        TextButton(onClick = {
                            app.db.yiqi.tasksQueries.restoreTask(System.currentTimeMillis(), t._id)
                            Reminders.rescheduleAll(app)
                            onBump()
                        }) { Text("恢复") }
                        TextButton(onClick = { purgeTask = t }) { Text("永久删除", color = Pal.danger) }
                    }
                }
            }
            notes.forEach { n ->
                item("n-${n._id}") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(n.title.ifBlank { "(无标题)" }, fontSize = 15.sp)
                            Text("记事 · 删除于 " + Ui.dateHead(n.deleted), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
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
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("清空回收站") },
            text = { Text("彻底删除回收站里的全部任务和记事（含附件媒体），不可恢复。确定清空吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    val now = System.currentTimeMillis()
                    val deletedNoteIds = app.db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted != 0L }.map { it._id }
                    app.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                        .filter { it.note in deletedNoteIds }
                        .forEach { java.io.File(app.mediaDir, it.path).delete() }
                    app.db.yiqi.tasksQueries.deleteOrphanReminders()
                    app.db.yiqi.tasksQueries.deleteOrphanSubs()
                    app.db.yiqi.tasksQueries.deleteOrphanTags()
                    app.db.yiqi.tasksQueries.purgeDeletedTasks()
                    app.db.yiqi.notesQueries.deleteOrphanAttachments()
                    app.db.yiqi.notesQueries.purgeDeletedNotes()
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
                    app.db.yiqi.remindersQueries.deleteForTask(t._id)
                    app.db.yiqi.subsQueries.deleteForTask(t._id)
                    app.db.yiqi.tagsQueries.deleteForTask(t._id)
                    app.db.yiqi.tasksQueries.deleteTaskHard(t._id)
                    onBump()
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
                    app.db.yiqi.attachmentsQueries.deleteForNote(n._id)
                    app.db.yiqi.notesQueries.deleteNoteHard(n._id)
                    onBump()
                }) { Text("永久删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { purgeNote = null }) { Text("取消") } },
        )
    }
}
