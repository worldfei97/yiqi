package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

enum class ShortcutGroup(val title: String) {
    GLOBAL("全局与导航"),
    TASKS("待办列表"),
    NOTES("记事与 Markdown"),
}

data class ShortcutEntry(
    val group: ShortcutGroup,
    val action: String,
    val keys: String,
)

internal fun buildDesktopShortcuts(quickCaptureLabel: String): List<ShortcutEntry> = listOf(
    // 全局与导航
    ShortcutEntry(ShortcutGroup.GLOBAL, "快速记想法 / 建待办浮条（全局可用）", quickCaptureLabel),
    ShortcutEntry(ShortcutGroup.GLOBAL, "速记浮条切换「想法 / 待办」模式", "Tab"),
    ShortcutEntry(ShortcutGroup.GLOBAL, "全局搜索与命令面板（输入 >）", "Ctrl + K"),
    ShortcutEntry(ShortcutGroup.GLOBAL, "打开快捷键速查浮层", "? / Ctrl + /"),
    ShortcutEntry(ShortcutGroup.GLOBAL, "当前页搜索（主窗）", "Ctrl + F"),
    ShortcutEntry(ShortcutGroup.GLOBAL, "收起 / 展开侧边栏", "Ctrl + \\"),
    ShortcutEntry(ShortcutGroup.GLOBAL, "快速切换 想法 / 待办 / 习惯 / 记事", "Ctrl + 1 / 2 / 3 / 4"),
    ShortcutEntry(ShortcutGroup.GLOBAL, "快速切换 项目 / 日历 / 设置", "Ctrl + 5 / 6 / ,"),
    // 待办列表
    ShortcutEntry(ShortcutGroup.TASKS, "新建待办", "Ctrl + N"),
    ShortcutEntry(ShortcutGroup.TASKS, "撤销 / 重做最近操作", "Ctrl + Z / Ctrl + Y"),
    ShortcutEntry(ShortcutGroup.TASKS, "复制 / 全选待办", "Ctrl + D / Ctrl + A"),
    ShortcutEntry(ShortcutGroup.TASKS, "切换完成 / 删除选中项", "Space / Delete"),
    ShortcutEntry(ShortcutGroup.TASKS, "上下移动焦点 / 打开详情", "↑ ↓ / Enter"),
    ShortcutEntry(ShortcutGroup.TASKS, "改期到今天 / 明天（聚焦或选中）", "T / M"),
    ShortcutEntry(ShortcutGroup.TASKS, "设置优先级 高 / 中 / 低 / 无", "1 / 2 / 3 / 0"),
    // 记事与 Markdown
    ShortcutEntry(ShortcutGroup.NOTES, "记事正文查找 / 替换", "Ctrl + F / Ctrl + H"),
    ShortcutEntry(ShortcutGroup.NOTES, "记事专注写作模式", "Ctrl + Shift + F"),
    ShortcutEntry(ShortcutGroup.NOTES, "记事切换 编辑 / 分栏 / 阅读", "Ctrl + Shift + P"),
    ShortcutEntry(ShortcutGroup.NOTES, "记事原地保存（不关窗）", "Ctrl + S"),
    ShortcutEntry(ShortcutGroup.NOTES, "弹窗保存并关闭", "Ctrl + Enter"),
    ShortcutEntry(ShortcutGroup.NOTES, "粘贴截图或文件", "Ctrl + V"),
    ShortcutEntry(ShortcutGroup.NOTES, "Markdown 粗体 / 斜体开关", "Ctrl + B / Ctrl + I"),
    ShortcutEntry(ShortcutGroup.NOTES, "Markdown 插入链接 / 代码块", "Ctrl + K / Ctrl + Shift + C"),
    ShortcutEntry(ShortcutGroup.NOTES, "Markdown 标题 H1–H3", "Ctrl + 1 / 2 / 3"),
    ShortcutEntry(ShortcutGroup.NOTES, "Markdown 缩进 / 反缩进 / 续行", "Tab / Shift + Tab / Enter"),
)

internal fun isShortcutOverlayTrigger(
    key: Key,
    ctrl: Boolean,
    shift: Boolean,
    alt: Boolean,
    utf16CodePoint: Int = 0,
): Boolean {
    if (alt) return false
    if (ctrl && !shift && key == Key.Slash) return true
    if (!ctrl && ((shift && key == Key.Slash) || utf16CodePoint == '?'.code || utf16CodePoint == '？'.code)) {
        return true
    }
    return false
}

@Composable
internal fun ShortcutCheatSheetDialog(
    quickCaptureLabel: String,
    dark: Boolean,
    onClose: () -> Unit,
) {
    val entries = buildDesktopShortcuts(quickCaptureLabel)
    val scroll = rememberScrollState()
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 8.dp,
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth(0.92f)
                .heightIn(max = 600.dp)
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (ev.key == Key.Escape ||
                        isShortcutOverlayTrigger(
                            ev.key,
                            ev.isCtrlPressed,
                            ev.isShiftPressed,
                            ev.isAltPressed,
                            ev.utf16CodePoint,
                        )
                    ) {
                        onClose()
                        true
                    } else false
                },
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("快捷键速查", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "非输入态按 ? 或 Ctrl + / 可随时呼出；输入或弹窗期间单键自动让路",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = Pal.hairlineDivider(MaterialTheme.colorScheme))
                Spacer(Modifier.height(10.dp))
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    BoxWithConstraints(
                        Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 10.dp),
                    ) {
                        val twoCols = maxWidth >= 620.dp
                        if (twoCols) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    ShortcutGroupSection(ShortcutGroup.GLOBAL, entries, dark)
                                    ShortcutGroupSection(ShortcutGroup.TASKS, entries, dark)
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    ShortcutGroupSection(ShortcutGroup.NOTES, entries, dark)
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                ShortcutGroup.entries.forEach { group ->
                                    ShortcutGroupSection(group, entries, dark)
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(scroll)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("关闭 (Esc)") }
                }
            }
        }
    }
}

@Composable
private fun ShortcutGroupSection(
    group: ShortcutGroup,
    allEntries: List<ShortcutEntry>,
    dark: Boolean,
) {
    val rows = allEntries.filter { it.group == group }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            group.title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        rows.forEach { entry ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
            ) {
                Text(
                    entry.action,
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Surface(
                    shape = RoundedCornerShape(DesignTokens.chip),
                    color = Pal.subtleSurfaceBg(dark),
                ) {
                    Text(
                        entry.keys,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
