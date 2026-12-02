package io.github.wufei.yiqi.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import kotlin.math.roundToInt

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
                val now = System.currentTimeMillis()
                app.db.yiqi.transaction {
                    app.db.yiqi.listsQueries.setListColor(c.toArgb().toLong(), now, list._id)
                    app.db.yiqi.listsQueries.setListIcon(icon, now, list._id)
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
            text = { Text("删除「${list.name}」？其中的记事仍会保留在「全部记事」中。") },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    app.db.yiqi.transaction {
                        app.db.yiqi.notesQueries.moveNotesList(app.unfiledListId(), now, list._id)
                        app.db.yiqi.listsQueries.tombstoneList(now, now, list._id)
                    }
                    onDeleted()
                    showDelete = false; onBump(); onDismiss()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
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
            danger -> MaterialTheme.colorScheme.error
            iconTint != Color.Unspecified -> iconTint
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Spacer(Modifier.width(14.dp))
        Text(text, fontSize = 15.sp, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}

/** 抽屉自定义清单区块：点按打开清单，长按松手显示菜单，长按拖动排序。 */
@Composable
fun DraggableListSection(
    lists: List<Lists>,
    selectedKey: String,
    keyPrefix: String,
    dark: Boolean,
    selectedFill: Color = MaterialTheme.colorScheme.primaryContainer,
    selectedContent: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    onSelect: (String) -> Unit,
    onMenu: (Lists) -> Unit,
    onDragActiveChange: (Boolean) -> Unit,
    onReorder: (List<Long>) -> Unit,
) {
    var order by remember(lists) { mutableStateOf(lists.map { it._id }) }
    val byId = remember(lists) { lists.associateBy { it._id } }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    var dropLineY by remember { mutableStateOf<Float?>(null) }
    val currentOnMenu by rememberUpdatedState(onMenu)
    val currentOnDragActiveChange by rememberUpdatedState(onDragActiveChange)
    val currentOnReorder by rememberUpdatedState(onReorder)
    val dropLineColor = MaterialTheme.colorScheme.primary

    Box {
        Column {
            order.forEach { id ->
                val list = byId.getValue(id)
                val rowKey = "$keyPrefix$id"
                val active = selectedKey == rowKey
                key(id) {
                    var rowPx by remember { mutableStateOf(1) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.zIndex(if (draggingId == id) 1f else 0f)
                            .graphicsLayer { translationY = if (draggingId == id) dragOffset else 0f }
                            .onSizeChanged { rowPx = it.height.coerceAtLeast(1) }
                            .padding(horizontal = 12.dp, vertical = 1.dp)
                            .fillMaxWidth().heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                when {
                                    draggingId == id -> MaterialTheme.colorScheme.surfaceVariant
                                    active -> selectedFill
                                    else -> Color.Transparent
                                },
                            )
                            .clickable { onSelect(rowKey) }
                            // lists 更新会替换 order 的状态，手势也要切换到新状态。
                            .pointerInput(id, lists) {
                                var origin = 0
                                var target = 0
                                var firstAllowed = 0
                                var lastAllowed = 0
                                var moved = false

                                fun finishDrag() {
                                    draggingId = null
                                    dragOffset = 0f
                                    dropLineY = null
                                    currentOnDragActiveChange(false)
                                }

                                detectDragGesturesAfterLongPress(
                                    onDragStart = start@{
                                        if (draggingId != null) return@start
                                        origin = order.indexOf(id)
                                        target = origin
                                        firstAllowed = order.indexOfFirst { byId.getValue(it).pin == list.pin }
                                        lastAllowed = order.indexOfLast { byId.getValue(it).pin == list.pin }
                                        moved = false
                                        draggingId = id
                                        currentOnDragActiveChange(true)
                                    },
                                    onDragEnd = end@{
                                        if (draggingId != id) return@end
                                        finishDrag()
                                        if (!moved) {
                                            currentOnMenu(list)
                                        } else if (origin != target) {
                                            order = order.toMutableList().apply { add(target, removeAt(origin)) }
                                            currentOnReorder(order)
                                        }
                                    },
                                    onDragCancel = {
                                        if (draggingId == id) finishDrag()
                                    },
                                ) drag@{ _, drag ->
                                    if (draggingId != id) return@drag
                                    moved = true
                                    dragOffset = (dragOffset + drag.y).coerceIn(
                                        (firstAllowed - origin) * rowPx.toFloat(),
                                        (lastAllowed - origin) * rowPx.toFloat(),
                                    )
                                    target = origin + (dragOffset / rowPx).roundToInt()
                                    // 原列表保留到松手：下拖插在目标行之后，上拖插在目标行之前。
                                    val insertionIndex = if (target > origin) target + 1 else target
                                    dropLineY = insertionIndex * rowPx.toFloat()
                                }
                            }
                            .padding(horizontal = 12.dp),
                    ) {
                        Icon(listIcon(list.icon), null, Modifier.size(20.dp), tint = Pal.paint(Color(list.color.toInt()), dark))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            list.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                            color = if (active) selectedContent else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (list.pin != 0L) Icon(
                            IcPushPin, "置顶", Modifier.size(14.dp),
                            tint = if (active) selectedContent else MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }
        }
        Canvas(Modifier.matchParentSize()) {
            val lineY = dropLineY ?: return@Canvas
            val stroke = 2.dp.toPx()
            val y = lineY.coerceIn(stroke / 2, size.height - stroke / 2)
            val inset = 16.dp.toPx()
            drawLine(
                color = dropLineColor,
                start = Offset(inset, y),
                end = Offset(size.width - inset, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}
