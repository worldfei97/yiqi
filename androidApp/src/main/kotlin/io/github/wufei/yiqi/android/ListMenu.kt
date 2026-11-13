package io.github.wufei.yiqi.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Lists

/** 清单菜单：重命名 / 样式 / 置顶 / 删除（删除回落收集箱）。 */
@Composable
fun ListMenuDialog(list: Lists, onDismiss: () -> Unit, onBump: () -> Unit) {
    val app = LocalContext.current.app
    var showRename by remember { mutableStateOf(false) }
    var showStyle by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(list.name) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(list.name) },
        text = {
            Column {
                TextButton(onClick = { showRename = true }) { Text("重命名") }
                TextButton(onClick = { showStyle = true }) { Text("样式") }
                TextButton(onClick = {
                    app.db.yiqi.listsQueries.setListPin(if (list.pin == 0L) 1L else 0L, System.currentTimeMillis(), list._id)
                    onBump(); onDismiss()
                }) { Text(if (list.pin == 0L) "置顶" else "取消置顶") }
                TextButton(onClick = { showDelete = true }) { Text("删除清单", color = Pal.danger) }
            }
        },
        confirmButton = {},
    )

    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("重命名") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) app.db.yiqi.listsQueries.renameList(name.trim(), System.currentTimeMillis(), list._id)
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
                app.db.yiqi.listsQueries.setListColor(c.toArgb().toLong(), list._id)
                app.db.yiqi.listsQueries.setListIcon(icon, System.currentTimeMillis(), list._id)
                showStyle = false; onBump(); onDismiss()
            },
            onDismiss = { showStyle = false },
        )
    }
    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("删除清单") },
            text = { Text("删除「${list.name}」？其中的任务和记事会回落收集箱。") },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    app.db.yiqi.listsQueries.unassignTasks(now, list._id)
                    app.db.yiqi.notesQueries.unassignNotes(now, list._id)
                    app.db.yiqi.listsQueries.tombstoneList(now, now, list._id)
                    showDelete = false; onBump(); onDismiss()
                }) { Text("删除", color = Pal.danger) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("取消") } },
        )
    }
}

/** 抽屉自定义清单区块：图标+名称+拖柄+菜单；拖柄拖动重排并写 sort。 */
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
    val rowH = 48f
    val rowPx = with(LocalDensity.current) { rowH.dp.toPx() }

    Column {
        order.forEach { id ->
            val l = byId[id] ?: return@forEach
            val rowKey = "$keyPrefix${l._id}"
            key(id) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().height(rowH.dp)
                    .background(if (selectedKey == rowKey) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, RoundedCornerShape(8.dp))
                    .clickable { onSelect(rowKey) }
                    .padding(horizontal = 12.dp),
            ) {
                Icon(listIcon(l.icon), null, Modifier.size(18.dp), tint = Pal.paint(Color(l.color.toInt()), dark))
                Spacer(Modifier.width(10.dp))
                Text(l.name, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (l.pin != 0L) Text("置顶", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                Box(
                    Modifier.size(28.dp).pointerInput(id) {
                        detectDragGestures(
                            onDragEnd = { onReorder(order); dragAcc = 0f },
                            onDragCancel = { dragAcc = 0f },
                        ) { change, drag ->
                            change.consume()
                            dragAcc += drag.y
                            while (dragAcc > rowPx) {
                                val i = order.indexOf(id)
                                if (i < order.size - 1) {
                                    order = order.toMutableList().also { it[i] = it[i + 1]; it[i + 1] = id }
                                }
                                dragAcc -= rowH
                            }
                            while (dragAcc < -rowPx) {
                                val i = order.indexOf(id)
                                if (i > 0) {
                                    order = order.toMutableList().also { it[i] = it[i - 1]; it[i - 1] = id }
                                }
                                dragAcc += rowH
                            }
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(14.dp)) {
                        val c = Color(0xFF8D97A6)
                        for (r in 0..2) for (col in 0..1) {
                            drawCircle(c, 1.6.dp.toPx(), Offset(size.width * (0.3f + 0.4f * col), size.height * (0.2f + 0.3f * r)))
                        }
                    }
                }
                IconButton(onClick = { onMenu(l) }) { Icon(Icons.Filled.MoreVert, "清单菜单") }
            }
            }
        }
    }
}