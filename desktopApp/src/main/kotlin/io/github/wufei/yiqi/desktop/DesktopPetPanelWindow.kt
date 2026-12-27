@file:OptIn(kotlin.time.ExperimentalTime::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.awt.datatransfer.StringSelection
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.util.UUID

private const val PANEL_WIDTH_DP = 364
private const val PANEL_HEIGHT_DP = 508

/**
 * 桌宠伴生 4-Tab 悬浮面板（提醒 / 今日 / 专注 / 角色）：
 * 紧贴桌宠左侧（空间不足自动翻至右侧）弹出，跟随意栖深浅色与强调色主题。
 */
@Composable
fun DesktopPetPanelWindow(dark: Boolean) {
    if (!DesktopPetController.panelOpen.value || !DesktopPetController.isPetWindowVisible()) return

    val petX = DesktopPetController.windowX.value
    val petY = DesktopPetController.windowY.value
    val petW = DesktopPetController.windowWidthPx()
    val petH = DesktopPetController.windowHeightPx()

    val pos = remember(petX, petY, petW, petH) {
        val area = DesktopPetWin32.workAreaForPoint(petX + petW / 2, petY + petH / 2)
        val leftX = petX - PANEL_WIDTH_DP - 8
        val px = if (leftX >= area.x) {
            leftX
        } else {
            (petX + petW + 8).coerceAtMost((area.x + area.width - PANEL_WIDTH_DP).coerceAtLeast(area.x))
        }
        val py = (petY + petH - PANEL_HEIGHT_DP).coerceIn(
            area.y,
            (area.y + area.height - PANEL_HEIGHT_DP).coerceAtLeast(area.y),
        )
        px to py
    }

    val state = rememberDialogState(
        width = PANEL_WIDTH_DP.dp,
        height = PANEL_HEIGHT_DP.dp,
        position = WindowPosition(pos.first.dp, pos.second.dp),
    )

    SwingDialog(
        onCloseRequest = { DesktopPetController.closePanel() },
        state = state,
        title = "意栖桌宠面板",
        decoration = WindowDecoration.Undecorated(),
        transparent = true,
        resizable = false,
        focusable = true,
        init = {
            it.type = AwtWindow.Type.UTILITY
            it.isAlwaysOnTop = true
        },
        onPreviewKeyEvent = { ev ->
            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                DesktopPetController.closePanel()
                true
            } else false
        },
    ) {
        val openedAt = remember { System.currentTimeMillis() }
        DisposableEffect(window) {
            var hadFocus = false
            val listener = object : WindowFocusListener {
                override fun windowGainedFocus(e: WindowEvent?) {
                    hadFocus = true
                }

                override fun windowLostFocus(e: WindowEvent?) {
                    if (!DesktopPetController.panelPinned.value &&
                        (hadFocus || System.currentTimeMillis() - openedAt > 250L)
                    ) {
                        DesktopPetController.closePanel()
                    }
                }
            }
            window.addWindowFocusListener(listener)
            onDispose { window.removeWindowFocusListener(listener) }
        }
        LaunchedEffect(window) {
            runCatching {
                window.isAlwaysOnTop = true
                window.toFront()
                window.requestFocus()
            }
        }
        LaunchedEffect(pos) {
            if (window.x != pos.first || window.y != pos.second) {
                window.setLocation(pos.first, pos.second)
            }
        }

        MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
            PetPanelContent(dark = dark)
        }
    }
}

@Composable
private fun PetPanelContent(dark: Boolean) {
    val ch = DesktopPetController.character.value
    val activeTab = DesktopPetController.panelTab.value
    val pinned = DesktopPetController.panelPinned.value
    val portrait = remember(ch) { PetAssetCache.portraitOf(ch) }

    Surface(
        modifier = Modifier.fillMaxSize().padding(6.dp),
        shape = RoundedCornerShape(20.dp),
        color = if (dark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
        shadowElevation = 12.dp,
    ) {
        Column(Modifier.fillMaxSize()) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
            ) {
                if (portrait != null) {
                    Image(
                        bitmap = portrait,
                        contentDescription = ch.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .border(1.dp, Color(ch.themeHex).copy(alpha = 0.6f), CircleShape),
                    )
                    Spacer(Modifier.width(9.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        ch.displayName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        ch.subtitle,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                }
                DesktopTooltip(if (pinned) "已置顶" else "置顶面板") {
                    IconButton(onClick = { DesktopPetController.togglePanelPinned() }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            IcPushPin,
                            "置顶",
                            modifier = Modifier.size(15.dp),
                            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                DesktopTooltip("收起", "Esc") {
                    IconButton(onClick = { DesktopPetController.closePanel() }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Close, "收起", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                }
            }

            // 4 Tabs
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            ) {
                PetPanelTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    val icon = when (tab) {
                        PetPanelTab.REMINDER -> Icons.Filled.Notifications
                        PetPanelTab.TODAY -> IcToday
                        PetPanelTab.POMODORO -> Icons.Filled.Star
                        PetPanelTab.CHARACTER -> Icons.Filled.Face
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                            )
                            .clickable { DesktopPetController.setPanelTab(tab) }
                            .padding(horizontal = 4.dp),
                    ) {
                        Icon(
                            icon,
                            null,
                            modifier = Modifier.size(13.dp),
                            tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            tab.label,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(top = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            // Body
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    PetPanelTab.REMINDER -> PetReminderTab(dark)
                    PetPanelTab.TODAY -> PetTodayTab(dark)
                    PetPanelTab.POMODORO -> PetPomodoroTab()
                    PetPanelTab.CHARACTER -> PetCharacterTab()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PetReminderTab(dark: Boolean) {
    val reminders = DesktopPetController.reminders.value
    val playSound = DesktopPetController.playSoundForCustomReminders.value
    val quietEnabled = DesktopPetController.quietHoursEnabled.value
    val quietStart = DesktopPetController.quietStartMin.value
    val quietEnd = DesktopPetController.quietEndMin.value

    var title by remember { mutableStateOf(TextFieldValue("")) }
    var kind by remember { mutableStateOf(PetReminderKind.INTERVAL) }
    var intervalMinText by remember { mutableStateOf("45") }
    var dailyTimeText by remember { mutableStateOf("15:00") }
    var quietExpanded by remember { mutableStateOf(false) }
    var webhookExpanded by remember { mutableStateOf(false) }
    var copiedHint by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val submitThrottle = remember { SubmitThrottle(260L) }

    val webhookEnabled = DesktopPetController.webhookEnabled.value
    val webhookStatus = DesktopPetController.webhookStatusText.value
    val webhookAutoSwitch = DesktopPetController.webhookAutoSwitchCharacter.value
    val recentAi = DesktopPetController.recentAiResults.value

    fun submitReminder() {
        val clean = title.text.trim()
        if (clean.isEmpty()) return
        if (!submitThrottle.tryAcquire(clean, System.currentTimeMillis())) return
        if (kind == PetReminderKind.INTERVAL) {
            val mins = (intervalMinText.toIntOrNull() ?: 45).coerceIn(1, 480)
            DesktopPetController.addCustomReminder(clean, PetReminderKind.INTERVAL, intervalMinutes = mins)
        } else {
            DesktopPetController.addCustomReminder(clean, PetReminderKind.DAILY, dailyTime = dailyTimeText)
        }
        title = TextFieldValue("")
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(12.dp),
        ) {
            // Quick Add Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Pal.cardColor(dark),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        singleLine = true,
                        placeholder = { Text("自定义提醒（如：起来喝口水 / 远眺护眼）", fontSize = 12.sp) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.shouldCommitOnEnter(title.composition)) {
                                    submitReminder()
                                    true
                                } else false
                            }.trackTextFocus(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        listOf("喝口水润嗓子" to 45, "伸个懒腰活动" to 60, "远眺护眼 20 秒" to 20).forEach { (presetTitle, mins) ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier.clickable {
                                    title = TextFieldValue(presetTitle, TextRange(presetTitle.length))
                                    kind = PetReminderKind.INTERVAL
                                    intervalMinText = mins.toString()
                                },
                            ) {
                                Text(
                                    "$presetTitle · ${mins}m",
                                    fontSize = 10.5.sp,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SingleChoiceSegmentedButtonRow(Modifier.width(116.dp).height(32.dp)) {
                            listOf(PetReminderKind.INTERVAL to "间隔", PetReminderKind.DAILY to "每天").forEachIndexed { idx, (k, label) ->
                                SegmentedButton(
                                    selected = kind == k,
                                    onClick = { kind = k },
                                    icon = {},
                                    shape = SegmentedButtonDefaults.itemShape(idx, 2),
                                ) { Text(label, fontSize = 11.sp) }
                            }
                        }
                        if (kind == PetReminderKind.INTERVAL) {
                            OutlinedTextField(
                                value = intervalMinText,
                                onValueChange = { raw -> intervalMinText = raw.filter { it.isDigit() }.take(3) },
                                singleLine = true,
                                suffix = { Text("分", fontSize = 11.sp) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).trackTextFocus(),
                            )
                        } else {
                            OutlinedTextField(
                                value = dailyTimeText,
                                onValueChange = { raw -> dailyTimeText = raw.take(5) },
                                singleLine = true,
                                placeholder = { Text("HH:mm", fontSize = 11.sp) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).trackTextFocus(),
                            )
                        }
                        Button(
                            enabled = title.text.isNotBlank(),
                            onClick = ::submitReminder,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("添加", fontSize = 12.sp)
                        }
                    }
                }
            }

            // Reminder List
            if (reminders.isEmpty()) {
                Text(
                    "还没有自定义提醒，在上方添加一条让桌宠准时提醒你~",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                )
            } else {
                reminders.forEach { r ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Pal.cardColor(dark),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    r.title,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val scheduleText = when (r.kind) {
                                    PetReminderKind.INTERVAL -> "每 ${r.intervalMinutes} 分钟"
                                    PetReminderKind.DAILY -> "每天 ${r.dailyTime}"
                                }
                                val nextText = if (r.enabled) " · 下次 ${timeOf(r.nextTriggerAt)}" else " · 已暂停"
                                Text(
                                    scheduleText + nextText,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                )
                            }
                            TextButton(
                                onClick = { DesktopPetController.triggerTestCustomReminder(r.id) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.height(26.dp),
                            ) {
                                Text("测试", fontSize = 11.sp)
                            }
                            Switch(
                                checked = r.enabled,
                                onCheckedChange = { DesktopPetController.toggleCustomReminder(r.id) },
                            )
                            IconButton(
                                onClick = { DesktopPetController.deleteCustomReminder(r.id) },
                                modifier = Modifier.size(26.dp),
                            ) {
                                Icon(Icons.Filled.Delete, "删除", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }

            // Quiet hours & sound collapsible footer
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Pal.cardColor(dark),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { quietExpanded = !quietExpanded },
                    ) {
                        Text(
                            "提醒提示音与免打扰",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (quietExpanded) "收起 ▴" else "展开 ▾",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (quietExpanded) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("自定义提醒播放提示音", fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Switch(
                                checked = playSound,
                                onCheckedChange = { DesktopPetController.setPlaySoundForCustomReminders(it) },
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("夜间免打扰时段", fontSize = 12.sp)
                                Text(
                                    "${PetReminderScheduler.formatMinutesOfDay(quietStart)} – ${PetReminderScheduler.formatMinutesOfDay(quietEnd)}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            Switch(
                                checked = quietEnabled,
                                onCheckedChange = { DesktopPetController.setQuietHours(it, quietStart, quietEnd) },
                            )
                        }
                        if (quietEnabled) {
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "22:00-08:30" to (22 * 60 to 8 * 60 + 30),
                                    "23:00-08:00" to (23 * 60 to 8 * 60),
                                    "12:30-14:00" to (12 * 60 + 30 to 14 * 60),
                                ).forEach { (label, range) ->
                                    val active = quietStart == range.first && quietEnd == range.second
                                    OutlinedButton(
                                        onClick = { DesktopPetController.setQuietHours(true, range.first, range.second) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(26.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        ),
                                    ) {
                                        Text(label, fontSize = 10.5.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // AI Question/Answer Webhook collapsible card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Pal.cardColor(dark),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { webhookExpanded = !webhookExpanded },
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("AI 问答提醒 Webhook", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(webhookStatus, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                        }
                        Text(
                            if (webhookExpanded) "收起 ▴" else "展开 ▾",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (webhookExpanded) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("启用本机 HTTP 回调服务", fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Switch(checked = webhookEnabled, onCheckedChange = { DesktopPetController.setWebhookEnabled(it) })
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("按模型名自动切换对应桌宠", fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Switch(checked = webhookAutoSwitch, onCheckedChange = { DesktopPetController.setWebhookAutoSwitch(it) })
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    DesktopPetController.onAiThinking(
                                        source = DesktopPetController.character.value.displayName,
                                        message = "正在整理思路并生成回答…",
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp),
                            ) { Text("模拟思考", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    val name = DesktopPetController.character.value.displayName
                                    DesktopPetController.onAiAnswerReady(
                                        source = name,
                                        title = "问答已完成",
                                        summary = "我已经把关键结论整理好了，快来看看吧~",
                                        fullText = "[$name] 这是完整回答示例文本，可直接复制。",
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp),
                            ) { Text("模拟回答完成", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val cmd = DesktopPetController.buildWebhookPowerShellExample()
                                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(cmd), null)
                                        copiedHint = true
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp),
                            ) { Text(if (copiedHint) "已复制命令 ✓" else "复制调用命令", fontSize = 11.sp) }
                        }
                        if (recentAi.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("最近收到（${recentAi.size}）", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.height(4.dp))
                            recentAi.take(3).forEach { ai ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            val text = ai.fullText.ifBlank { ai.summary }
                                            runCatching {
                                                Toolkit.getDefaultToolkit().systemClipboard
                                                    .setContents(StringSelection(text), null)
                                            }
                                            DesktopPetController.showBubble("已复制「${ai.title}」✓", 1800L)
                                        }
                                        .padding(vertical = 3.dp, horizontal = 4.dp),
                                ) {
                                    Text(
                                        "[${ai.source}] ${ai.summary}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text("复制", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
        DesktopVerticalScrollbar(scroll)
    }
}

@Composable
private fun PetTodayTab(dark: Boolean) {
    val version = DesktopApp.dataVersion.value
    val minuteTick = DesktopApp.minuteTick.value
    val db = DesktopApp.db
    val now = System.currentTimeMillis()
    val snapshot = remember(version) { DesktopDataCache.getOrLoad(db, version) }

    val todayTaskGroups = remember(version, minuteTick, snapshot) {
        TaskGrouper.group(snapshot.aliveTasks, "today", desktopZone, System.currentTimeMillis())
    }
    val todayTasks = remember(todayTaskGroups) {
        todayTaskGroups.flatMap { it.second }
    }

    val todayLocal = remember(version, minuteTick) { HabitMath.todayDate(System.currentTimeMillis(), desktopZone) }
    val todayYmd = remember(todayLocal) { HabitMath.toYmd(todayLocal) }
    val todayHabits = remember(version, minuteTick, snapshot) {
        snapshot.activeHabits.mapNotNull { h ->
            val logs = snapshot.habitLogsByHabit[h._id].orEmpty()
            val status = HabitMath.statusOnDate(h, logs, todayLocal)
            if (status.bucket == HabitMath.TodayBucket.DUE_PENDING || status.bucket == HabitMath.TodayBucket.COMPLETED_TODAY) {
                h to status
            } else null
        }
    }

    var quickInput by remember { mutableStateOf(TextFieldValue("")) }
    val scroll = rememberScrollState()
    val taskSubmitThrottle = remember { SubmitThrottle(260L) }

    fun addTodayTask() {
        val raw = quickInput.text.trim()
        if (raw.isEmpty()) return
        if (!taskSubmitThrottle.tryAcquire(raw, System.currentTimeMillis())) return
        val ts = System.currentTimeMillis()
        val parsed = QuickAdd.parse(raw, ts, desktopZone)
        val title = parsed.title.trim().ifBlank { raw }
        val due = if (parsed.due > 0L) parsed.due else {
            val nl = local(ts)
            val (hh, mm) = if (nl.hour < 22) (nl.hour + 1) to 0 else 23 to 30
            nl.date.atTime(hh, mm).toInstant(desktopZone).toEpochMilliseconds()
        }
        val end = parsed.end.takeIf { it > due }
        val uuid = UUID.randomUUID().toString()
        db.yiqi.transaction {
            db.yiqi.tasksQueries.insertOneOff(
                title,
                "",
                parsed.priority.toLong(),
                0L,
                ts,
                due,
                end,
                null,
                uuid,
                ts,
            )
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            Reminds.replace(db, id, listOf(0))
        }
        quickInput = TextFieldValue("")
        DesktopApp.bump()
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(12.dp),
        ) {
            // Quick actions row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { DesktopApp.openQuickCapture() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).height(34.dp),
                ) {
                    Icon(IcIdea, null, Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("快速记想法", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { DesktopApp.showWindow() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).height(34.dp),
                ) {
                    Text("打开意栖主窗", fontSize = 12.sp)
                }
            }

            // Inline QuickAdd today task
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = quickInput,
                    onValueChange = { quickInput = it },
                    singleLine = true,
                    placeholder = { Text("添加今日待办（支持：下午3点开会）", fontSize = 12.sp) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.shouldCommitOnEnter(quickInput.composition)) {
                                addTodayTask()
                                true
                            } else false
                        }.trackTextFocus(),
                )
                Button(
                    enabled = quickInput.text.isNotBlank(),
                    onClick = ::addTodayTask,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Filled.Add, "添加", Modifier.size(16.dp))
                }
            }

            // Today Tasks
            Text(
                "今日待办（${todayTasks.size}）",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            if (todayTasks.isEmpty()) {
                Text("今日待办已清空，真棒~", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            } else {
                todayTasks.take(12).forEach { task ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Pal.cardColor(dark),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val ts = System.currentTimeMillis()
                                    db.yiqi.tasksQueries.markCompleted(ts, ts, task._id)
                                    DesktopApp.bump()
                                    DesktopPetController.onYiqiGoalCompleted(task.title)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(18.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(5.dp)),
                            )
                            Spacer(Modifier.width(9.dp))
                            Text(
                                task.title,
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            task.due?.let { dueMs ->
                                Text(
                                    timeOf(dueMs),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                    }
                }
            }

            // Today Habits
            Text(
                "今日习惯（${todayHabits.count { it.second.bucket == HabitMath.TodayBucket.COMPLETED_TODAY }}/${todayHabits.size}）",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (todayHabits.isEmpty()) {
                Text("今日暂无待打卡习惯", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            } else {
                todayHabits.forEach { (habit, status) ->
                    val done = status.bucket == HabitMath.TodayBucket.COMPLETED_TODAY
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Pal.cardColor(dark),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val ts = System.currentTimeMillis()
                                    val next = HabitCheckIn.toggleSingleOrIncrement(habit, todayYmd.toLong(), ts)
                                    DesktopApp.bump()
                                    if (next >= habit.target_count.toInt().coerceAtLeast(1)) {
                                        DesktopPetController.onYiqiGoalCompleted(habit.title)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(if (done) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
                            ) {
                                if (done) Icon(Icons.Filled.Check, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onPrimary)
                            }
                            Spacer(Modifier.width(9.dp))
                            Text(
                                habit.title,
                                fontSize = 12.5.sp,
                                color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${status.todayCount}/${status.targetCount} ${habit.unit}",
                                fontSize = 11.sp,
                                color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
            }
        }
        DesktopVerticalScrollbar(scroll)
    }
}

@Composable
private fun PetPomodoroTab() {
    val p = DesktopPetController.pomodoro.value
    val presets = listOf(
        Triple("1 / 1 体验", 1, 1),
        Triple("25 / 5 经典", 25, 5),
        Triple("45 / 10 深度", 45, 10),
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().padding(16.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(vertical = 22.dp, horizontal = 16.dp),
            ) {
                Text(
                    if (p.mode == PomodoroMode.FOCUS) "专注陪伴中" else "休息放松中",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "%02d:%02d".format(p.remainingSeconds / 60, p.remainingSeconds % 60),
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "今日已完成 ${p.completedToday} 轮专注",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (p.status == PomodoroStatus.RUNNING) {
                        Button(onClick = { DesktopPetController.pausePomodoro() }) {
                            Text("暂停专注")
                        }
                    } else {
                        Button(onClick = { DesktopPetController.startPomodoro() }) {
                            Text(if (p.status == PomodoroStatus.PAUSED) "继续专注" else "开始专注")
                        }
                    }
                    OutlinedButton(onClick = { DesktopPetController.resetPomodoro() }) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重置")
                    }
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("时长预设", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                presets.forEach { (label, f, b) ->
                    val selected = p.focusMinutes == f && p.breakMinutes == b
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { DesktopPetController.setPomodoroDurations(f, b) },
                    ) {
                        Text(
                            label,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PetCharacterTab() {
    val active = DesktopPetController.character.value
    val petScale = DesktopPetController.petScale.value
    val autoRoam = DesktopPetController.autoRoam.value
    val hideFs = DesktopPetController.hideOnFullscreen.value
    val bubbleYiqi = DesktopPetController.bubbleForYiqiReminders.value
    val packVersion = DesktopPetController.spritePackVersion.value
    val loadedActions = remember(active, packVersion) { PetAssetCache.packOf(active).loadedActionNames() }
    val scroll = rememberScrollState()

    Box(Modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(12.dp),
        ) {
            Text("6 位桌面手办角色", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline)
            PetCharacter.entries.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    row.forEach { ch ->
                        val selected = ch == active
                        val portrait = remember(ch) { PetAssetCache.portraitOf(ch) }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) Color(ch.themeHex).copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                            border = BorderStroke(
                                if (selected) 1.5.dp else 1.dp,
                                if (selected) Color(ch.themeHex) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { DesktopPetController.selectCharacter(ch) },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(8.dp),
                            ) {
                                if (portrait != null) {
                                    Image(
                                        bitmap = portrait,
                                        contentDescription = ch.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        ch.displayName,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                    )
                                    Text(
                                        ch.subtitle,
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            // ---- 3D 角色（VRM）----
            Text("3D 角色（VRM）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.outline)
            val vrmPath = DesktopPetController.vrmPath.value
            val render3d = DesktopPetController.render3d.value
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        vrmPath?.let { java.io.File(it).name } ?: "未导入模型",
                        fontSize = 12.5.sp,
                        maxLines = 1,
                    )
                    Text(
                        if (vrmPath == null) "导入自己的 .vrm 模型后即可切换" else Pet3dRenderer.status.value,
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                }
                Switch(
                    checked = render3d,
                    enabled = vrmPath != null,
                    onCheckedChange = { DesktopPetController.toggle3d() },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { DesktopPetController.importVrmModel() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("导入 VRM…", fontSize = 12.sp)
                }
                if (vrmPath != null) {
                    OutlinedButton(
                        onClick = { DesktopPetController.remove3dModel() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("移除", fontSize = 12.sp)
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("桌宠大小", fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                SingleChoiceSegmentedButtonRow(Modifier.width(180.dp)) {
                    listOf(0.75f to "小", 1.0f to "标准", 1.25f to "大").forEachIndexed { idx, (sc, label) ->
                        SegmentedButton(
                            selected = kotlin.math.abs(petScale - sc) < 0.05f,
                            onClick = { DesktopPetController.setPetScale(sc) },
                            icon = {},
                            shape = SegmentedButtonDefaults.itemShape(idx, 3),
                        ) { Text(label, fontSize = 11.sp) }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("任务栏自主漫步与打盹", fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                Switch(checked = autoRoam, onCheckedChange = { DesktopPetController.toggleAutoRoam() })
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("全屏游戏/视频自动隐藏", fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                Switch(checked = hideFs, onCheckedChange = { DesktopPetController.setHideOnFullscreen(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("意栖待办/习惯提醒联动气泡", fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                Switch(checked = bubbleYiqi, onCheckedChange = { DesktopPetController.setBubbleForYiqiReminders(it) })
            }

            OutlinedButton(
                onClick = { DesktopPetController.resetToBottomRight() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("归位屏幕右下角", fontSize = 12.sp)
            }

            // Sprite sheet extension card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Pal.cardColor(dark = MaterialTheme.colorScheme.surface.red < 0.3f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                ) {
                    Text("动作精灵表（手脚动画扩展）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (loadedActions.isEmpty()) {
                            "当前使用内置 2.5D 立绘；将 walk.png / thinking.png / speaking.png 等透明序列帧放入素材目录即可激活手脚动画"
                        } else {
                            "已加载 ${loadedActions.size} 套动作帧：${loadedActions.joinToString("、")}"
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { DesktopPetController.openExternalPetsFolder() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(32.dp),
                        ) { Text("打开素材目录", fontSize = 11.5.sp) }
                        OutlinedButton(
                            onClick = { DesktopPetController.reloadExternalSprites() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(32.dp),
                        ) { Text("重新加载帧", fontSize = 11.5.sp) }
                    }
                }
            }
        }
        DesktopVerticalScrollbar(scroll)
    }
}
