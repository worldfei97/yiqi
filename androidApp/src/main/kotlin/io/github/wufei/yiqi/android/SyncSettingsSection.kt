package io.github.wufei.yiqi.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.sync.SyncDevice
import io.github.wufei.yiqi.sync.SyncErrorText
import io.github.wufei.yiqi.sync.SyncServerUrl
import io.github.wufei.yiqi.sync.SyncSession
import io.github.wufei.yiqi.sync.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android 设置页「账号与数据同步」专区：服务器配置、注册/登录、立即同步、设备管理、退出登录。
 * 未登录时所有四域功能与离线备份保持完全可用，不弹窗打扰。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SyncSettingsSection(
    dataVersion: Int,
    onBump: () -> Unit,
    initialExpanded: Boolean = false,
) {
    val context = LocalContext.current
    val app = context.app
    val syncVer = app.syncVersion.intValue
    var session by remember(dataVersion, syncVer) { mutableStateOf(app.syncEngine.currentSession()) }
    var syncState by remember(dataVersion, syncVer) { mutableStateOf(app.syncEngine.currentState()) }
    var serverUrl by remember {
        mutableStateOf(session?.serverUrl ?: app.prefs.getString(App.PREF_SYNC_SERVER_URL, "http://127.0.0.1:8742") ?: "http://127.0.0.1:8742")
    }
    var email by remember { mutableStateOf(session?.email ?: "") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var showDevices by remember { mutableStateOf(false) }
    var autoSync by remember { mutableStateOf(app.isAutoSyncEnabled()) }
    var expanded by rememberSaveable { mutableStateOf(initialExpanded) }
    LaunchedEffect(initialExpanded) {
        if (initialExpanded) expanded = true
    }
    val scope = rememberCoroutineScope()
    val divColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    LaunchedEffect(notice, syncState.lastSyncResult) {
        if (notice?.contains("失败") == true || syncState.lastSyncResult.contains("失败")) {
            expanded = true
        }
    }

    fun reloginIfNeeded() {
        session = app.syncEngine.currentSession()
        syncState = app.syncEngine.currentState()
        app.notifySyncStateChanged()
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
        notice = null
        scope.launch {
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    app.prefs.edit().putString(App.PREF_SYNC_SERVER_URL, normalizedUrl).apply()
                    if (register) {
                        app.syncEngine.register(normalizedUrl, email, password)
                    } else {
                        app.syncEngine.login(normalizedUrl, email, password)
                    }
                }.exceptionOrNull()
            }
            password = ""
            reloginIfNeeded()
            busy = false
            notice = if (failure == null) "已登录 ${session?.email ?: ""}" else "登录失败：${SyncErrorText.login(failure)}"
        }
    }

    fun syncNow() {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                app.runAutoSyncIfDue(minIntervalMs = 0L, ignoreAutoToggle = true)
                    ?: runCatching { error("正在同步中，请稍候") }
            }
            result.onSuccess {
                onBump()
                notice = "同步完成：${it.lastSyncResult}" + (it.preSyncBackup?.let { b -> "\n首次同步本地备份：$b" } ?: "")
            }.onFailure { notice = "同步失败：${SyncErrorText.sync(it)}" }
            reloginIfNeeded()
            busy = false
        }
    }

    val currentSession = session
    val syncSummary = when {
        busy -> "处理中…"
        currentSession == null -> "未登录 · 仅本机使用，登录后可多端同步"
        syncState.lastSyncAt > 0L -> "${currentSession.email} · 上次同步 ${Ui.dateHead(syncState.lastSyncAt)} ${Ui.time(syncState.lastSyncAt)}"
        else -> "${currentSession.email} · 尚未同步"
    }

    SettingsSectionTitle("账号与数据同步")
    SettingsGroupCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable {
                if (expanded) password = ""
                expanded = !expanded
            }.padding(vertical = 13.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("登录状态", fontSize = 16.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    syncSummary,
                    fontSize = 12.sp,
                    color = if (currentSession == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                if (expanded) "收起账号与同步" else "展开账号与同步",
                Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (expanded) {
            HorizontalDivider(color = divColor)
        if (session == null) {
            val serverUrlError = SyncServerUrl.validationError(serverUrl)
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("连接自托管 yiqi-sync 后可多端增量同步；不登录时四域功能与本地备份完全可用。", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                SyncTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = "服务器地址",
                    placeholder = "http://192.168.1.10:8742",
                )
                if (serverUrlError != null) {
                    Text(serverUrlError, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                Text(
                    "手机与电脑在同一局域网时，可填电脑的内网地址，例如 http://192.168.1.10:8742",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                SyncTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = "邮箱",
                    placeholder = "you@example.com",
                    keyboardType = KeyboardType.Email,
                )
                SyncTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = "密码（至少 6 位）",
                    password = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        enabled = !busy && serverUrlError == null && email.isNotBlank() && password.length >= 6,
                        onClick = { authenticate(register = false) },
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            disabledContentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                        ),
                    ) { Text(if (busy) "处理中…" else "登录") }
                    OutlinedButton(
                        enabled = !busy && serverUrlError == null && email.isNotBlank() && password.length >= 6,
                        onClick = { authenticate(register = true) },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        ),
                    ) { Text("注册并登录") }
                }
            }
        } else {
            val current = session!!
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                SyncInfoRow("账号", current.email)
                HorizontalDivider(color = divColor)
                SyncInfoRow("服务器", current.serverUrl)
                HorizontalDivider(color = divColor)
                SyncInfoRow("设备", current.deviceName.ifBlank { "本机" })
                HorizontalDivider(color = divColor)
                SyncInfoRow(
                    "最近同步",
                    if (syncState.lastSyncAt > 0L) "${Ui.dateHead(syncState.lastSyncAt)} ${Ui.time(syncState.lastSyncAt)}"
                    else "尚未同步",
                )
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
                        "${Ui.dateHead(syncState.lastErrorAt)} ${Ui.time(syncState.lastErrorAt)} · ${syncState.lastError}",
                    )
                }
                HorizontalDivider(color = divColor)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("自动同步", fontSize = 16.sp)
                        Text("应用在前台时每 5 分钟增量同步；离线改动自动排队等待重试", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Spacer(Modifier.width(12.dp))
                    ToySwitch(autoSync, { checked ->
                        autoSync = checked
                        app.setAutoSyncEnabled(checked)
                    })
                }
                HorizontalDivider(color = divColor)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                ) {
                    Button(enabled = !busy, onClick = { syncNow() }) { Text(if (busy) "同步中…" else "立即同步") }
                    OutlinedButton(enabled = !busy, onClick = { showDevices = true }) { Text("设备管理") }
                    TextButton(enabled = !busy, onClick = {
                        app.syncEngine.logout()
                        reloginIfNeeded()
                        onBump()
                        notice = "已退出登录，本地数据仍完整保留"
                    }) { Text("退出登录", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        }
        if (notice != null) {
            HorizontalDivider(color = divColor)
        }
        notice?.let {
            Text(
                it,
                fontSize = 12.sp,
                color = if (it.contains("失败")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            )
        }
    }

    if (showDevices) {
        DeviceManagerDialog(
            onClose = { showDevices = false },
            onChanged = { reloginIfNeeded(); onBump() },
        )
    }
}

@Composable
private fun SyncInfoRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(label, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp))
        Text(
            value,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 在线设备列表：显示设备名与最近同步时间，支持远程注销单台设备。 */
@Composable
private fun DeviceManagerDialog(onClose: () -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    var devices by remember { mutableStateOf<List<SyncDevice>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    androidx.compose.runtime.LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) { runCatching { app.syncEngine.listDevices() } }
        result.onSuccess { devices = it }.onFailure { error = SyncErrorText.sync(it) }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("在线设备") },
        text = {
            Column(Modifier.fillMaxWidth().height(320.dp).verticalScroll(rememberScrollState())) {
                val list = devices
                when {
                    error != null -> Text("获取设备失败：$error", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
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
                                    fontSize = 15.sp,
                                    fontWeight = if (device.current) FontWeight.Medium else FontWeight.Normal,
                                )
                                Text(
                                    if (device.lastSyncAt > 0L) "最近同步 ${Ui.dateHead(device.lastSyncAt)} ${Ui.time(device.lastSyncAt)}" else "尚未同步",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            TextButton(
                                enabled = !busy && !device.current,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val failure = withContext(Dispatchers.IO) {
                                            runCatching { app.syncEngine.revokeDevice(device.deviceId) }.exceptionOrNull()
                                        }
                                        if (failure == null) {
                                            devices = devices?.filterNot { it.deviceId == device.deviceId }
                                            onChanged()
                                        } else {
                                            error = SyncErrorText.sync(failure)
                                        }
                                        busy = false
                                    }
                                },
                            ) { Text("注销", color = if (device.current) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error) }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )
}

/** 无边框浅色圆角输入框：与记事/待办编辑器的暖纸填充保持一致，弱化表单线框感。 */
@Composable
private fun SyncTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 13.sp) },
        placeholder = placeholder?.let { { Text(it, fontSize = 13.sp) } },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}
