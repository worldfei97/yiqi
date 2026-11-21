package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.notes.Markdown
import kotlinx.coroutines.delay
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** 跨「想法（含无日期待办）+ 待办 + 记事」全局搜索弹窗（Ctrl+K）。 */
@Composable
fun GlobalSearchDialog(
    onOpenTask: (Long) -> Unit,
    onOpenIdeaTask: (Long) -> Unit = onOpenTask,
    onOpenNote: (Long) -> Unit,
    onJumpIdea: () -> Unit,
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(50)
        runCatching { focus.requestFocus() }
    }
    val allTasks = remember { db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    val allNotes = remember { db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted == 0L } }
    val q = query.trim()
    val hitIdeaTasks = remember(q) {
        if (q.isEmpty()) emptyList()
        else allTasks.filter { it.due == null && it.done == 0L && (it.title.contains(q, true) || it.note.contains(q, true)) }.take(15)
    }
    val hitIdeaNotes = remember(q) {
        if (q.isEmpty()) emptyList()
        else allNotes.filter { it.list_id == null && (it.title.contains(q, true) || it.body.contains(q, true)) }.take(15)
    }
    val hitTasks = remember(q) {
        if (q.isEmpty()) emptyList()
        else allTasks.filter { (it.due != null || it.done != 0L) && (it.title.contains(q, true) || it.note.contains(q, true)) }.take(20)
    }
    val hitNotes = remember(q) {
        if (q.isEmpty()) emptyList()
        else allNotes.filter { n ->
            if (n.list_id == null) return@filter false
            val searchableBody = if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
            n.title.contains(q, true) || searchableBody.contains(q, true)
        }.take(20)
    }
    val totalIdeasHit = hitIdeaTasks.size + hitIdeaNotes.size

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 8.dp,
        ) {
            Column(Modifier.width(560.dp).heightIn(max = 580.dp).padding(20.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    placeholder = { Text("全局搜索想法、待办、记事…") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null, Modifier.size(18.dp)) },
                )
                Spacer(Modifier.height(12.dp))
                val searchScroll = rememberScrollState()
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().verticalScroll(searchScroll).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (q.isEmpty()) {
                            Text("输入关键词即可同时检索三域内容", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(12.dp))
                        } else if (totalIdeasHit == 0 && hitTasks.isEmpty() && hitNotes.isEmpty()) {
                            EmptyMascotState("没有找到「$q」")
                        } else {
                            if (hitTasks.isNotEmpty()) {
                                Text("待办 (${hitTasks.size})", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline)
                                hitTasks.forEach { t ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                            .clickable { onClose(); onOpenTask(t._id) }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        Box(Modifier.size(8.dp).background(Pal.priority(t.priority), CircleShape))
                                        Spacer(Modifier.width(10.dp))
                                        Text(t.title, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (t.due != null) Text(dateHead(t.due!!), fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                            if (totalIdeasHit > 0) {
                                Text("想法 ($totalIdeasHit)", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 6.dp))
                                hitIdeaTasks.forEach { t ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                            .clickable { onClose(); onOpenIdeaTask(t._id) }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        Icon(IcIdea, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                                        Spacer(Modifier.width(10.dp))
                                        Text(t.title, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                hitIdeaNotes.forEach { n ->
                                    val preview = n.title.ifBlank { n.body }.lineSequence().firstOrNull().orEmpty()
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                            .clickable { onClose(); onJumpIdea() }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        Icon(IcIdea, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                                        Spacer(Modifier.width(10.dp))
                                        Text(preview, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            if (hitNotes.isNotEmpty()) {
                                Text("记事 (${hitNotes.size})", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 6.dp))
                                hitNotes.forEach { n ->
                                    val plainBody = if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
                                    val preview = n.title.ifBlank { plainBody.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }.ifBlank { "（空记事）" }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                            .clickable { onClose(); onOpenNote(n._id) }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        Icon(IcNote, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                                        Spacer(Modifier.width(10.dp))
                                        Text(preview, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(searchScroll)
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("关闭", maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

/** 桌面强提醒独立置顶窗的内容（含小栖闹钟态、贪睡 5/15 分钟、标记完成）。 */
@Composable
fun ReminderAlertContent(alert: ReminderAlert) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            YiqiMascot(mood = MascotMood.ALARM, size = 76.dp)
            Spacer(Modifier.height(10.dp))
            Text(
                if (alert.isTest) "强提醒测试" else "待办提醒",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                alert.title,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (alert.dueMillis != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "${dateHead(alert.dueMillis)} ${timeOf(alert.dueMillis)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!alert.isTest) {
                    OutlinedButton(onClick = { DesktopApp.snoozeActiveAlert(5) }) { Text("5分钟后") }
                    OutlinedButton(onClick = { DesktopApp.snoozeActiveAlert(15) }) { Text("15分钟后") }
                    Button(onClick = { DesktopApp.completeActiveAlert() }) { Text("标记完成") }
                } else {
                    Button(onClick = { DesktopApp.dismissActiveAlert() }) { Text("测试正常，关闭") }
                }
            }
            if (!alert.isTest) {
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = { DesktopApp.dismissActiveAlert() }) { Text("知道了") }
            }
        }
    }
}

/** 预设 8 色 + HSV 色轮 + 明度滑块 + HEX 自定义色选择器（对齐 Android ListStyle.kt）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPickerSection(
    selectedArgb: Int,
    onSelect: (Int) -> Unit,
) {
    var showCustom by remember { mutableStateOf(Pal.listColors.none { it.toArgb() == selectedArgb }) }
    val initHsv = remember(selectedArgb) { argbToHsv(selectedArgb) }
    var hue by remember(selectedArgb) { mutableFloatStateOf(initHsv[0]) }
    var sat by remember(selectedArgb) { mutableFloatStateOf(initHsv[1]) }
    var bri by remember(selectedArgb) { mutableFloatStateOf(initHsv[2]) }
    var hexText by remember(selectedArgb) { mutableStateOf("%06X".format(selectedArgb and 0xFFFFFF)) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("颜色", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f))
            TextButton(onClick = { showCustom = !showCustom }) {
                Text(if (showCustom) "收起色轮" else "自定义色轮 / HEX", fontSize = 12.sp)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Pal.listColors.forEach { c ->
                val argb = c.toArgb()
                Box(
                    Modifier.size(26.dp).clip(CircleShape).background(c)
                        .border(if (argb == selectedArgb) 2.5.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        .clickable {
                            onSelect(argb)
                            hexText = "%06X".format(argb and 0xFFFFFF)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (argb == selectedArgb) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = Color.White)
                }
            }
        }
        if (showCustom) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier.size(120.dp).pointerInput(bri) {
                        detectTapGestures { pos ->
                            val r = size.width / 2f
                            val dx = pos.x - r
                            val dy = pos.y - r
                            val dist = hypot(dx, dy).coerceAtMost(r)
                            val h = ((atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f
                            val s = (dist / r).coerceIn(0f, 1f)
                            hue = h
                            sat = s
                            val next = hsvToArgb(h, s, bri)
                            onSelect(next)
                            hexText = "%06X".format(next and 0xFFFFFF)
                        }
                    },
                ) {
                    Canvas(Modifier.size(120.dp)) {
                        val r = size.minDimension / 2f
                        val c = Offset(r, r)
                        drawCircle(
                            brush = Brush.sweepGradient(
                                listOf(
                                    Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red,
                                ),
                                center = c,
                            ),
                            radius = r,
                            center = c,
                        )
                        drawCircle(
                            brush = Brush.radialGradient(listOf(Color.White, Color.Transparent), center = c, radius = r),
                            radius = r,
                            center = c,
                        )
                        if (bri < 1f) {
                            drawCircle(color = Color.Black.copy(alpha = 1f - bri), radius = r, center = c)
                        }
                        val rad = hue * PI / 180.0
                        val px = c.x + (cos(rad) * sat * r).toFloat()
                        val py = c.y + (sin(rad) * sat * r).toFloat()
                        drawCircle(Color.White, radius = 6f, center = Offset(px, py))
                        drawCircle(Color(selectedArgb), radius = 4f, center = Offset(px, py))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(Color(selectedArgb)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = hexText,
                            onValueChange = { raw ->
                                val clean = raw.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                                hexText = clean
                                if (clean.length == 6) {
                                    val parsed = (0xFF000000L or clean.toLong(16)).toInt()
                                    onSelect(parsed)
                                }
                            },
                            prefix = { Text("#") },
                            singleLine = true,
                            modifier = Modifier.width(120.dp),
                        )
                    }
                    Text("明度", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    Slider(
                        value = bri,
                        onValueChange = { v ->
                            bri = v
                            val next = hsvToArgb(hue, sat, v)
                            onSelect(next)
                            hexText = "%06X".format(next and 0xFFFFFF)
                        },
                        valueRange = 0.25f..1f,
                    )
                }
            }
        }
    }
}

private fun argbToHsv(argb: Int): FloatArray {
    val r = ((argb shr 16) and 0xFF) / 255f
    val g = ((argb shr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    val h = when {
        d == 0f -> 0f
        max == r -> 60f * (((g - b) / d) % 6f)
        max == g -> 60f * (((b - r) / d) + 2f)
        else -> 60f * (((r - g) / d) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (max == 0f) 0f else d / max
    return floatArrayOf(h, s, max.coerceIn(0.25f, 1f))
}

private fun hsvToArgb(h: Float, s: Float, v: Float): Int {
    val c = v * s
    val x = c * (1f - kotlin.math.abs(((h / 60f) % 2f) - 1f))
    val m = v - c
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val r = ((r1 + m) * 255f).toInt().coerceIn(0, 255)
    val g = ((g1 + m) * 255f).toInt().coerceIn(0, 255)
    val b = ((b1 + m) * 255f).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

/** 新建记事清单（支持色轮选色 + 20 图标 + 可选 onCreated 回调用于编辑页内建清单）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewListDialog(
    onCreated: ((Long) -> Unit)? = null,
    onDone: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var chosenColor by remember { mutableIntStateOf(Pal.listColors[0].toArgb()) }
    var iconIdx by remember { mutableIntStateOf(12) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("新建记事清单") },
        text = {
            Column(Modifier.width(420.dp).heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, shape = RoundedCornerShape(14.dp), placeholder = { Text("清单名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                ColorPickerSection(selectedArgb = chosenColor, onSelect = { chosenColor = it })
                Text("图标", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listIcons.forEachIndexed { idx, vec ->
                        val active = idx == iconIdx
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                                .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { iconIdx = idx },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(vec, null, Modifier.size(18.dp), tint = if (active) Color(chosenColor) else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) {
                    val db = DesktopApp.db
                    val uuid = UUID.randomUUID().toString()
                    db.yiqi.listsQueries.insertList(
                        name.trim(), chosenColor.toLong(), iconIdx.toLong(), 2L,
                        uuid, System.currentTimeMillis(),
                    )
                    val newId = db.yiqi.listsQueries.selectListIdByUuid(uuid).executeAsOneOrNull()
                    DesktopApp.bump()
                    if (newId != null) onCreated?.invoke(newId)
                    onDone()
                }
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("取消") } },
    )
}

/** 清单样式弹窗：色轮 + 预设色 + 20 个图标。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListStyleDialog(list: Lists, onClose: () -> Unit) {
    val db = DesktopApp.db
    var chosenColor by remember(list) { mutableIntStateOf(list.color.toInt()) }
    var chosenIcon by remember(list) { mutableStateOf(list.icon) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("清单样式 · ${list.name}") },
        text = {
            Column(Modifier.width(420.dp).heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ColorPickerSection(selectedArgb = chosenColor, onSelect = { chosenColor = it })
                Text("图标", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listIcons.forEachIndexed { idx, vec ->
                        val active = idx.toLong() == chosenIcon
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                                .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { chosenIcon = idx.toLong() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(vec, null, Modifier.size(18.dp), tint = if (active) Color(chosenColor) else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val now = System.currentTimeMillis()
                db.yiqi.listsQueries.setListColor(chosenColor.toLong(), list._id)
                db.yiqi.listsQueries.setListIcon(chosenIcon, now, list._id)
                DesktopApp.bump()
                onClose()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
    )
}

/** 重命名清单弹窗。 */
@Composable
fun RenameListDialog(list: Lists, onClose: () -> Unit) {
    var text by remember(list) { mutableStateOf(list.name) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("重命名清单") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                shape = RoundedCornerShape(14.dp),
                singleLine = true,
                placeholder = { Text("清单名称") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                if (text.isNotBlank()) {
                    DesktopApp.db.yiqi.listsQueries.renameList(text.trim(), System.currentTimeMillis(), list._id)
                    DesktopApp.bump()
                    onClose()
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
    )
}

/** 删除清单确认弹窗（记事自动回落「未分类」）。 */
@Composable
fun DeleteListDialog(list: Lists, onDeleted: (Long) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("删除清单") },
        text = { Text("删除「${list.name}」？其中的记事会回落到「未分类」，不会丢失。") },
        confirmButton = {
            TextButton(onClick = {
                val db = DesktopApp.db
                val now = System.currentTimeMillis()
                db.yiqi.listsQueries.unassignTasks(now, list._id)
                db.yiqi.notesQueries.moveNotesList(DesktopApp.unfiledListId(), now, list._id)
                db.yiqi.listsQueries.tombstoneList(now, now, list._id)
                DesktopApp.bump()
                onDeleted(list._id)
                onClose()
            }) { Text("删除", color = Pal.danger) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
    )
}
