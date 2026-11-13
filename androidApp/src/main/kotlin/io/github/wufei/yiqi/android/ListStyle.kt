package io.github.wufei.yiqi.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** 20 个清单图标（material-icons-core 子集），索引存 lists.icon。 */
val listIcons: List<ImageVector> = listOf(
    Icons.Filled.Home, Icons.Filled.Star, Icons.Filled.Favorite, Icons.Filled.Person,
    Icons.Filled.Phone, Icons.Filled.Email, Icons.Filled.Place, Icons.Filled.ShoppingCart,
    Icons.Filled.Build, Icons.Filled.Edit, Icons.Filled.Create, Icons.Filled.Lock,
    Icons.Filled.List, Icons.Filled.Search, Icons.Filled.Settings, Icons.Filled.Share,
    Icons.Filled.Send, Icons.Filled.Refresh, Icons.Filled.Info, Icons.Filled.Warning,
)

fun listIcon(index: Long): ImageVector = listIcons[index.toInt().coerceIn(0, listIcons.size - 1)]

/** 吸附：落在常用色 ±8/通道内就吸附成该常用色（避免 HSV 往返脱离色板）。 */
fun snapColor(argb: Int): Int {
    val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
    for (p in Pal.listColors) {
        val pa = p.toArgb()
        val pr = (pa shr 16) and 0xFF; val pg = (pa shr 8) and 0xFF; val pb = pa and 0xFF
        if (kotlin.math.abs(r - pr) <= 8 && kotlin.math.abs(g - pg) <= 8 && kotlin.math.abs(b - pb) <= 8) return pa
    }
    return argb
}

private fun hsvToColor(h: Float, s: Float, v: Float): Color =
    Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))

private fun colorToHsv(c: Color): FloatArray {
    val out = FloatArray(3)
    android.graphics.Color.colorToHSV(c.toArgb(), out)
    return out
}

/** 样式面板：颜色（8 常用 + HSV 圈 + 明度 + 色值）/ 图标 两档，先选后确认。 */
@Composable
fun StylePanelDialog(initialColor: Color, initialIcon: Long, onConfirm: (Color, Long) -> Unit, onDismiss: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val hsv0 = remember { colorToHsv(initialColor) }
    var hue by remember { mutableFloatStateOf(hsv0[0]) }
    var sat by remember { mutableFloatStateOf(hsv0[1]) }
    var value by remember { mutableFloatStateOf(hsv0[2]) }
    var hex by remember { mutableStateOf("#%06X".format(0xFFFFFF and initialColor.toArgb())) }
    var icon by remember { mutableStateOf(initialIcon) }
    val picked = hsvToColor(hue, sat, value)

    fun syncFromHsv() {
        hex = "#%06X".format(0xFFFFFF and picked.toArgb())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("样式") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { tab = 0 }) { Text("颜色", color = if (tab == 0) Pal.accent else MaterialTheme.colorScheme.outline) }
                    TextButton(onClick = { tab = 1 }) { Text("图标", color = if (tab == 1) Pal.accent else MaterialTheme.colorScheme.outline) }
                }
                if (tab == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Pal.listColors.forEach { c ->
                            Box(
                                Modifier.size(24.dp).background(c, CircleShape)
                                    .border(if (c.toArgb() == picked.toArgb()) 2.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    .clickable {
                                        val h = colorToHsv(c); hue = h[0]; sat = h[1]; value = h[2]; syncFromHsv()
                                    },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Canvas(Modifier.size(160.dp).align(Alignment.CenterHorizontally).pointerInput(Unit) {
                        detectTapGestures { off ->
                            val c = Offset(size.width / 2f, size.height / 2f)
                            val dx = off.x - c.x; val dy = off.y - c.y
                            val r = hypot(dx, dy) / (size.width / 2f)
                            hue = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 360) % 360).toFloat()
                            sat = r.coerceIn(0f, 1f)
                            syncFromHsv()
                        }
                    }) {
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val radius = size.width / 2f
                        drawCircle(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red), c), radius, c)
                        drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), c, radius), radius, c)
                    }
                    Slider(value = value, onValueChange = { value = it; syncFromHsv() }, valueRange = 0.08f..1f)
                    OutlinedTextField(
                        value = hex,
                        onValueChange = { s ->
                            val t = s.filter { it.isDigit() || it in "abcdefABCDEF" }.take(6)
                            hex = "#" + t
                            if (t.length == 6) {
                                val h = colorToHsv(Color(0xFF000000 or t.toLong(16)))
                                hue = h[0]; sat = h[1]; value = h[2]
                            }
                        },
                        singleLine = true, label = { Text("色值 #RRGGBB") },
                    )
                } else {
                    LazyVerticalGrid(columns = GridCells.Fixed(5), modifier = Modifier.height(200.dp)) {
                        items(listIcons.size) { i ->
                            Box(
                                Modifier.size(40.dp).clickable { icon = i.toLong() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(listIcons[i], null, tint = if (icon == i.toLong()) Pal.accent else MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(Color(snapColor(picked.toArgb())), icon) }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}