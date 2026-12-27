package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.sync.SyncDevice
import io.github.wufei.yiqi.sync.SyncErrorText
import io.github.wufei.yiqi.sync.SyncServerUrl
import io.github.wufei.yiqi.sync.SyncSession
import io.github.wufei.yiqi.sync.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

/** 提升后的同步设置表单状态：切分类时不丢失输入内容，也不打断进行中的登录/同步任务。 */
class SyncSettingsFormState(
    initialServerUrl: String,
    initialEmail: String,
    initialAutoSync: Boolean,
) {
    internal val serverUrlState = mutableStateOf(initialServerUrl)
    internal val emailState = mutableStateOf(initialEmail)
    internal val passwordState = mutableStateOf("")
    internal val passwordVisibleState = mutableStateOf(false)
    internal val busyState = mutableStateOf(false)
    internal val noticeState = mutableStateOf("")
    internal val showDevicesState = mutableStateOf(false)
    internal val autoSyncState = mutableStateOf(initialAutoSync)

    var serverUrl by serverUrlState
    var email by emailState
    var password by passwordState
    var passwordVisible by passwordVisibleState
    var busy by busyState
    var notice by noticeState
    var showDevices by showDevicesState
    var autoSync by autoSyncState
}

@Composable
fun rememberSyncSettingsFormState(): SyncSettingsFormState = remember {
    val session = DesktopApp.syncEngine.currentSession()
    SyncSettingsFormState(
        initialServerUrl = session?.serverUrl ?: DesktopApp.syncServerUrl(),
        initialEmail = session?.email ?: "",
        initialAutoSync = DesktopApp.prefAutoSyncEnabled(),
    )
}

/**
 * Windows 设置页「账号与数据同步」专区：与 Android 同一套 SyncEngine，
 * 支持服务器配置、注册/登录、立即同步、自动同步、设备管理与退出登录（保留本地数据）。
 */
@Composable
fun SyncSettingsSection(
    formState: SyncSettingsFormState = rememberSyncSettingsFormState(),
    scope: CoroutineScope = rememberCoroutineScope(),
    onModalStateChange: (Boolean) -> Unit = {},
) {
    // 订阅 syncUiTick：后台自动同步完成/失败时本页与侧边栏同步刷新「最近同步」与错误红点
    val syncTick = DesktopApp.syncUiTick.value
    val dataVersion = DesktopApp.dataVersion.value
    var session by remember(syncTick, dataVersion) { mutableStateOf<SyncSession?>(DesktopApp.syncEngine.currentSession()) }
    var syncState by remember(syncTick, dataVersion) { mutableStateOf<SyncState>(DesktopApp.syncEngine.currentState()) }
    var serverUrl by formState.serverUrlState
    var email by formState.emailState
    var password by formState.passwordState
    var passwordVisible by formState.passwordVisibleState
    var busy by formState.busyState
    val autoSyncRunning = DesktopApp.autoSyncRunningUi.value
    val syncBusy = busy || autoSyncRunning
    var notice by formState.noticeState
    var showDevices by formState.showDevicesState
    var autoSync by formState.autoSyncState
    var confirmLogout by remember { mutableStateOf(false) }
    val dark = Pal.isDark(MaterialTheme.colorScheme)
    val divColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    // 设备管理弹窗 / 退出确认打开期间上报全局模态状态，屏蔽 Ctrl+K/Ctrl+1..4 等全局快捷键
    LaunchedEffect(showDevices, confirmLogout) { onModalStateChange(showDevices || confirmLogout) }
    DisposableEffect(Unit) { onDispose { onModalStateChange(false) } }

    fun refreshSession() {
        session = DesktopApp.syncEngine.currentSession()
        syncState = DesktopApp.syncEngine.currentState()
    }

    fun authenticate(register: Boolean) {
        if (busy) return
        val urlError = SyncServerUrl.validationError(serverUrl)
        if (urlError != null) {
            notice = "登录失败：$urlError"
            return
        }
        val normalizedUrl = SyncServerUrl.normalize(serverUrl)
        busy = true
        notice = ""
        scope.launch {
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    DesktopApp.setSyncServerUrl(normalizedUrl)
                    if (register) {
                        DesktopApp.syncEngine.register(normalizedUrl, email, password)
                    } else {
                        DesktopApp.syncEngine.login(normalizedUrl, email, password)
                    }
                }.exceptionOrNull()
            }
            password = ""
            refreshSession()
            if (failure == null) {
                // 登录成功：立即通知侧边栏换掉「本地模式」，并顺手触发首次同步
                Snapshot.withMutableSnapshot { DesktopApp.syncUiTick.value = DesktopApp.syncUiTick.value + 1L }
                DesktopApp.syncNowAsync()
            }
            busy = false
            notice = if (failure == null) "已登录 ${session?.email ?: ""}" else "登录失败：${SyncErrorText.login(failure)}"
        }
    }

    fun syncNow() {
        if (busy) return
        busy = true
        notice = ""
        // 走 DesktopApp.syncNowAsync：与后台自动同步串行排队，成功自动清红点/刷新侧边栏
        DesktopApp.syncNowAsync { result ->
            result.onSuccess {
                notice = "同步完成：${it.lastSyncResult}" + (it.preSyncBackup?.let { b -> " · 首次同步备份：$b" } ?: "")
            }.onFailure { notice = "同步失败：${SyncErrorText.sync(it)}" }
            refreshSession()
            busy = false
        }
    }

    SyncSectionLabel("账号与数据同步")
    SyncGroupCard {
        if (session == null) {
            val serverUrlError = SyncServerUrl.validationError(serverUrl)
            val canSubmit = !busy && serverUrlError == null && email.isNotBlank() && password.length >= 6
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "连接自托管 yiqi-sync 后可多端增量同步；未登录时四域功能、强提醒与本地备份完全离线可用，不会弹窗打扰。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val narrow = maxWidth < 560.dp
                    val serverField: @Composable (Modifier) -> Unit = { mod ->
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("服务器地址") },
                            placeholder = { Text("http://127.0.0.1:8742") },
                            singleLine = true,
                            isError = serverUrlError != null,
                            shape = RoundedCornerShape(16.dp),
                            colors = softFieldColors(),
                            modifier = mod.trackTextFocus(),
                        )
                    }
                    val emailField: @Composable (Modifier) -> Unit = { mod ->
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text("邮箱") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = softFieldColors(),
                            modifier = mod.trackTextFocus(),
                        )
                    }
                    val passwordField: @Composable (Modifier) -> Unit = { mod ->
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("密码（至少 6 位）") },
                            singleLine = true,
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(
                                    onClick = { passwordVisible = !passwordVisible },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) { Text(if (passwordVisible) "隐藏" else "显示", fontSize = 12.sp) }
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = softFieldColors(),
                            modifier = mod.onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter && canSubmit) {
                                    authenticate(register = false)
                                    true
                                } else {
                                    false
                                }
                            }.trackTextFocus(),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        if (narrow) {
                            serverField(Modifier.fillMaxWidth())
                            emailField(Modifier.fillMaxWidth())
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                serverField(Modifier.weight(1f))
                                emailField(Modifier.weight(1f))
                            }
                        }
                        if (serverUrlError != null) {
                            Text(serverUrlError, fontSize = 12.sp, color = Pal.dangerColor(dark), modifier = Modifier.padding(start = 4.dp))
                        }
                        if (narrow) {
                            passwordField(Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(enabled = canSubmit, onClick = { authenticate(register = false) }) { Text(if (busy) "处理中…" else "登录") }
                                OutlinedButton(enabled = canSubmit, onClick = { authenticate(register = true) }) { Text("注册并登录") }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                passwordField(Modifier.weight(1f))
                                Button(enabled = canSubmit, onClick = { authenticate(register = false) }) { Text(if (busy) "处理中…" else "登录") }
                                OutlinedButton(enabled = canSubmit, onClick = { authenticate(register = true) }) { Text("注册并登录") }
                            }
                        }
                    }
                }
            }
        } else {
            val current = session!!
            var pending by remember(current, dataVersion, syncTick) { mutableStateOf<Int?>(null) }
            LaunchedEffect(current, dataVersion, syncTick) {
                pending = withContext(Dispatchers.IO) {
                    runCatching { DesktopApp.syncEngine.pendingPushCount() }.getOrDefault(-1)
                }
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                SyncInfoRow("账号", current.email)
                HorizontalDivider(color = divColor)
                SyncInfoRow("服务器", current.serverUrl)
                HorizontalDivider(color = divColor)
                SyncInfoRow("设备", current.deviceName.ifBlank { "本机" })
                HorizontalDivider(color = divColor)
                SyncInfoRow(
                    "最近同步",
                    if (syncState.lastSyncAt > 0L) {
                        "${dateHead(syncState.lastSyncAt)} ${timeOf(syncState.lastSyncAt)}"
                    } else {
                        "尚未同步"
                    },
                )
                HorizontalDivider(color = divColor)
                SyncInfoRow("待上传记录", when (pending) {
                    null -> "正在统计…"
                    -1 -> "暂时无法统计"
                    else -> "$pending 条（不含媒体文件）"
                })
                if (syncState.lastSyncResult.isNotBlank()) {
                    HorizontalDivider(color = divColor)
                    SyncInfoRow("同步结果", syncState.lastSyncResult)
                }
                if (syncState.lastConflictCount > 0) {
                    HorizontalDivider(color = divColor)
                    SyncInfoRow("冲突提示", "${syncState.lastConflictCount} 处本地修改已被其他设备的较新版本覆盖")
                }
                if (syncState.lastError.isNotBlank()) {
                    HorizontalDivider(color = divColor)
                    SyncInfoRow(
                        "上次失败",
                        "${dateHead(syncState.lastErrorAt)} ${timeOf(syncState.lastErrorAt)} · ${syncState.lastError}",
                    )
                }
                HorizontalDivider(color = divColor)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("自动同步", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("运行时每 5 分钟增量同步；离线改动自动排队，网络恢复后重试", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Switch(autoSync, onCheckedChange = { checked ->
                        autoSync = checked
                        DesktopApp.setAutoSyncEnabled(checked)
                    })
                }
                HorizontalDivider(color = divColor)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Button(enabled = !syncBusy, onClick = { syncNow() }) { Text(if (syncBusy) "同步中…" else if (syncState.lastError.isNotBlank()) "重试同步" else "立即同步") }
                    OutlinedButton(enabled = !syncBusy, onClick = { showDevices = true }) { Text("设备管理") }
                    TextButton(enabled = !syncBusy, onClick = { confirmLogout = true }) { Text("退出登录", color = Pal.dangerColor(dark)) }
                }
            }
        }
        if (notice.isNotBlank()) {
            Text(
                notice,
                fontSize = 12.sp,
                color = if (notice.contains("失败")) Pal.dangerColor(dark) else MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            )
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录") },
            text = { Text("退出后将停止自动同步并清除同步游标，但本机所有想法、待办、习惯、记事与附件都会完整保留。") },
            confirmButton = {
                TextButton(enabled = !syncBusy, onClick = {
                    if (DesktopApp.autoSyncRunningUi.value) {
                        notice = "正在同步，请稍后再退出登录"
                        confirmLogout = false
                        return@TextButton
                    }
                    confirmLogout = false
                    DesktopApp.syncEngine.logout()
                    DesktopApp.autoSyncError.value = null
                    refreshSession()
                    DesktopApp.syncUiTick.value = DesktopApp.syncUiTick.value + 1L
                    DesktopApp.bump()
                    notice = "已退出登录，本地数据仍完整保留"
                }) { Text("退出登录", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
        )
    }

    if (showDevices) {
        DesktopDeviceManagerDialog(
            dark = dark,
            onClose = { showDevices = false },
            onChanged = { refreshSession(); DesktopApp.bump() },
        )
    }
}

@Composable
private fun SyncSectionLabel(text: String) {
    Text(
        text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

@Composable
private fun SyncGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(DesignTokens.card),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.subtleCardBorder(MaterialTheme.colorScheme),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), content = content)
    }
}

@Composable
private fun SyncInfoRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp)) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(92.dp))
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun DesktopDeviceManagerDialog(dark: Boolean, onClose: () -> Unit, onChanged: () -> Unit) {
    var devices by remember { mutableStateOf<List<SyncDevice>?>(null) }
    var error by remember { mutableStateOf("") }
    var revokeError by remember { mutableStateOf("") }
    var pendingRevoke by remember { mutableStateOf<SyncDevice?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reloadSeq by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reloadSeq) {
        error = ""
        revokeError = ""
        withContext(Dispatchers.IO) { runCatching { DesktopApp.syncEngine.listDevices() } }
            .onSuccess { devices = it }
            .onFailure { error = SyncErrorText.sync(it) }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("在线设备") },
        text = {
            Column(Modifier.fillMaxWidth().height(320.dp).verticalScroll(rememberScrollState())) {
                val list = devices
                if (revokeError.isNotBlank()) {
                    Text("注销失败：$revokeError", fontSize = 12.sp, color = Pal.dangerColor(dark), modifier = Modifier.padding(bottom = 8.dp))
                }
                when {
                    error.isNotBlank() -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("获取设备失败：$error", fontSize = 13.sp, color = Pal.dangerColor(dark))
                        OutlinedButton(onClick = { reloadSeq += 1 }) { Text("重试") }
                    }
                    list == null -> Text("正在获取…", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                    list.isEmpty() -> Text("暂无在线设备", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                    else -> list.forEach { device ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    device.deviceName.ifBlank { device.deviceId } + if (device.current) "（本机）" else "",
                                    fontSize = 14.sp,
                                    fontWeight = if (device.current) FontWeight.Medium else FontWeight.Normal,
                                )
                                Text(
                                    if (device.lastSyncAt > 0L) {
                                        "最近同步 ${dateHead(device.lastSyncAt)} ${timeOf(device.lastSyncAt)}"
                                    } else {
                                        "尚未同步"
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            TextButton(
                                enabled = !busy && !device.current,
                                onClick = { pendingRevoke = device },
                            ) { Text("注销", color = if (device.current) MaterialTheme.colorScheme.outline else Pal.dangerColor(dark)) }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { reloadSeq += 1 }) { Text("刷新") } },
    )

    pendingRevoke?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRevoke = null },
            title = { Text("注销设备") },
            text = { Text("确定要注销「${target.deviceName.ifBlank { target.deviceId }}」吗？该设备需要重新登录后才能同步。") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    pendingRevoke = null
                    busy = true
                    revokeError = ""
                    scope.launch(Dispatchers.Swing) {
                        val failure = withContext(Dispatchers.IO) {
                            runCatching { DesktopApp.syncEngine.revokeDevice(target.deviceId) }.exceptionOrNull()
                        }
                        if (failure == null) {
                            devices = devices?.filterNot { it.deviceId == target.deviceId }
                            onChanged()
                        } else {
                            revokeError = SyncErrorText.sync(failure)
                        }
                        busy = false
                    }
                }) { Text("确认注销", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { pendingRevoke = null }) { Text("取消") } },
        )
    }
}
