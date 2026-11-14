package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Lists

/** 记事清单菜单：重命名、样式、置顶和删除。 */
@Composable
fun ListMenuDialog(list: Lists, onDismiss: () -> Unit, onBump: () -> Unit, onDeleted: () -> Unit) {
    val app = LocalContext.current.app
    var showRename by remember { mutableStateOf(false) }
    var showStyle by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(list.name) }

    if (!showRename && !showStyle && !showDelete) AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(list.name) },
        text = {
            Column {
                MenuRow(Icons.Filled.Edit, "重命名") { showRename = true }
                MenuRow(IcDroplet, "样式") { showStyle = true }
                MenuRow(IcPushPin, if (list.pin == 0L) "置顶" else "取消置顶") {
                    app.db.yiqi.listsQueries.setListPin(if (list.pin == 0L) 1L else 0L, System.currentTimeMillis(), list._id)
                    onBump(); onDismiss()
                }
                MenuRow(Icons.Filled.Delete, "删除清单", danger = true) { showDelete = true }
            }
        },
        confirmButton = {},
    )

    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("重命名") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("清单名称") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    app.db.yiqi.listsQueries.renameList(name.trim(), System.currentTimeMillis(), list._id)
                    showRename = false; onBump(); onDismiss()
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("取消") } },
        )
    }
    if (showStyle) {
        StylePanelDialog(
            initialColor = Color(list.color.toInt()),
            initialIcon = list.icon,
            onConfirm = { c, icon ->
                app.db.yiqi.transaction {
                    app.db.yiqi.listsQueries.setListColor(c.toArgb().toLong(), list._id)
                    app.db.yiqi.listsQueries.setListIcon(icon, System.currentTimeMillis(), list._id)
                }
                showStyle = false; onBump(); onDismiss()
            },
            onDismiss = { showStyle = false },
        )
    }
    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("删除清单") },
            text = { Text("删除「${list.name}」？其中的记事会移入「未分类」。") },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    app.db.yiqi.transaction {
                        app.db.yiqi.notesQueries.moveNotesList(app.unfiledListId(), now, list._id)
                        app.db.yiqi.listsQueries.tombstoneList(now, now, list._id)
                    }
                    onDeleted()
                    showDelete = false; onBump(); onDismiss()
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("取消") } },
        )
    }
}

/** 清单菜单行：图标 + 文案，整行可点（清单菜单与想法操作菜单共用）。 */
@Composable
fun MenuRow(
    icon: ImageVector,
    text: String,
    danger: Boolean = false,
    iconTint: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        val tint = when {
            danger -> Pal.danger
            iconTint != Color.Unspecified -> iconTint
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Spacer(Modifier.width(14.dp))
        Text(text, fontSize = 15.sp, color = if (danger) Pal.danger else MaterialTheme.colorScheme.onSurface)
    }
}

/** 抽屉自定义清单区块：图标+名称，行面干净；长按松手弹菜单，长按拖动重排并写 sort。 */
@Composable
fun DraggableListSection(
    lists: List<Lists>,
    selectedKey: String,
    keyPrefix: String,
    dark: Boolean,
    onSelect: (String) -> Unit,
    onMenu: (Lists) -> Unit,
    onReorder: (List<Long>) -> Unit,
) {
    var order by remember(lists) { mutableStateOf(lists.map { it._id }) }
    val byId = remember(lists) { lists.associateBy { it._id } }
    var dragAcc by remember { mutableStateOf(0f) }
    // 拖动中的行：高亮 + 跟手平移，给拖动以视觉反馈（此前只有整列瞬间换位，手感差）
    var draggingId by remember { mutableStateOf<Long?>(null) }

    Column {
        order.forEach { id ->
            val l = byId[id] ?: return@forEach
            val rowKey = "$keyPrefix${l._id}"
            val active = selectedKey == rowKey
            key(id) {
                var moved by remember(id) { mutableStateOf(false) }
                // pointerInput(id) 不随数据重启，闭包须读最新对象，否则长按菜单拿到陈旧的 pin/名称
                val currentList by rememberUpdatedState(l)
                var rowPx by remember { mutableStateOf(1) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.zIndex(if (draggingId == id) 1f else 0f)
                        .graphicsLayer { translationY = if (draggingId == id) dragAcc else 0f }
                        .onSizeChanged { rowPx = it.height.coerceAtLeast(1) }
                        .padding(horizontal = 12.dp, vertical = 1.dp).fillMaxWidth().heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            when {
                                draggingId == id -> MaterialTheme.colorScheme.surfaceVariant
                                active -> MaterialTheme.colorScheme.secondaryContainer
                                else -> Color.Transparent
                            },
                        )
                        .clickable { onSelect(rowKey) }
                        .pointerInput(id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { moved = false; draggingId = id },
                                onDragEnd = { draggingId = null; if (moved) onReorder(order) else onMenu(currentList); dragAcc = 0f },
                                onDragCancel = { draggingId = null; dragAcc = 0f },
                            ) { change, drag ->
                                change.consume()
                                moved = true
                                dragAcc += drag.y
                                // 拖过 60% 行高就换位，比整行高度更跟手
                                val threshold = rowPx * 0.6f
                                while (dragAcc > threshold) {
                                    val i = order.indexOf(id)
                                    if (i < order.size - 1) {
                                        order = order.toMutableList().also { it[i] = it[i + 1]; it[i + 1] = id }
                                    }
                                    dragAcc -= rowPx
                                }
                                while (dragAcc < -threshold) {
                                    val i = order.indexOf(id)
                                    if (i > 0) {
                                        order = order.toMutableList().also { it[i] = it[i - 1]; it[i - 1] = id }
                                    }
                                    dragAcc += rowPx
                                }
                            }
                        }
                        .padding(horizontal = 12.dp),
                ) {
                    Icon(listIcon(l.icon), null, Modifier.size(20.dp), tint = Pal.paint(Color(l.color.toInt()), dark))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        l.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (l.pin != 0L) Icon(
                        IcPushPin, "置顶", Modifier.size(14.dp),
                        tint = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
}
