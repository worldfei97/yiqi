package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 品牌图标底色渐变：与 design/icon.svg 正式稿「落点」保持固定品牌蓝，不随主题强调色变化。 */
val BrandTileBrush: Brush = Brush.verticalGradient(
    listOf(Color(0xFF4F83F2), Color(0xFF3E68DE)),
)

/** 统一品牌图标块：固定品牌蓝渐变 + 23% 圆角（232/1024）+ design/icon.svg 同坐标矢量。 */
@Composable
fun BrandIconTile(
    size: Dp,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(percent = 23))
            .background(BrandTileBrush),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = rememberVectorPainter(IcBrandMark),
            contentDescription = contentDescription,
            modifier = Modifier.size(size),
        )
    }
}

private val SolidColorBlack = SolidColor(Color.Black)

private fun PathBuilder.roundRect(l: Float, t: Float, r: Float, b: Float, rad: Float): PathBuilder {
    moveTo(l + rad, t)
    lineTo(r - rad, t)
    if (rad > 0f) quadTo(r, t, r, t + rad) else lineTo(r, t)
    lineTo(r, b - rad)
    if (rad > 0f) quadTo(r, b, r - rad, b) else lineTo(r, b)
    lineTo(l + rad, b)
    if (rad > 0f) quadTo(l, b, l, b - rad) else lineTo(l, b)
    lineTo(l, t + rad)
    if (rad > 0f) quadTo(l, t, l + rad, t) else lineTo(l, t)
    close()
    return this
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float): PathBuilder {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, true, false, cx + r, cy)
    arcTo(r, r, 0f, true, false, cx - r, cy)
    close()
    return this
}

private fun calendarFrame(pb: PathBuilder) {
    pb.roundRect(3f, 4.6f, 21f, 21f, 2f)
    pb.roundRect(5f, 6.6f, 19f, 19f, 1f)
}

private fun calendarTabs(pb: PathBuilder) {
    pb.roundRect(7f, 3f, 9f, 6f, 0.5f)
    pb.roundRect(15f, 3f, 17f, 6f, 0.5f)
}

private fun smartVector(name: String): ImageVector.Builder =
    ImageVector.Builder(
        name = name, defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    )

val IcInbox: ImageVector = smartVector("IcInbox").apply {
    addPath(
        pathData = PathBuilder().apply {
            roundRect(3f, 4f, 21f, 20f, 2f)
            roundRect(5f, 6f, 19f, 18f, 1f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(pathData = PathBuilder().apply { roundRect(5f, 12.4f, 19f, 13.6f, 0.6f) }.nodes, fill = SolidColorBlack)
}.build()

val IcIdea: ImageVector = smartVector("IcIdea").apply {
    addPath(
        pathData = PathBuilder().apply {
            circle(12f, 9.8f, 7.2f)
            circle(12f, 9.8f, 5.2f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(pathData = PathBuilder().apply { roundRect(9.2f, 15.4f, 14.8f, 17.6f, 1f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(10f, 18.8f, 14f, 20.4f, 0.8f) }.nodes, fill = SolidColorBlack)
}.build()

val IcNote: ImageVector = smartVector("IcNote").apply {
    addPath(
        pathData = PathBuilder().apply {
            roundRect(4f, 3f, 20f, 21f, 2f)
            roundRect(6f, 5f, 18f, 19f, 1f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(pathData = PathBuilder().apply { roundRect(8.4f, 8.6f, 15.6f, 10.2f, 0.8f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(8.4f, 12.2f, 15.6f, 13.8f, 0.8f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(8.4f, 15.8f, 13f, 17.4f, 0.8f) }.nodes, fill = SolidColorBlack)
}.build()

val IcToday: ImageVector = smartVector("IcToday").apply {
    addPath(
        pathData = PathBuilder().apply { calendarFrame(this) }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(pathData = PathBuilder().apply { calendarTabs(this) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { circle(12f, 15.2f, 2.4f) }.nodes, fill = SolidColorBlack)
}.build()

val IcWeek7: ImageVector = smartVector("IcWeek7").apply {
    addPath(
        pathData = PathBuilder().apply { calendarFrame(this) }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(pathData = PathBuilder().apply { calendarTabs(this) }.nodes, fill = SolidColorBlack)
    addPath(
        pathData = PathBuilder().apply {
            moveTo(8.2f, 9.8f); lineTo(15.8f, 9.8f); lineTo(15.8f, 11.5f)
            lineTo(12.3f, 18.4f); lineTo(9.9f, 18.4f); lineTo(13.4f, 11.5f)
            lineTo(8.2f, 11.5f); close()
        }.nodes,
        fill = SolidColorBlack,
    )
}.build()

val IcPlan: ImageVector = smartVector("IcPlan").apply {
    addPath(pathData = PathBuilder().apply { roundRect(6f, 3f, 7.6f, 21f, 0.8f) }.nodes, fill = SolidColorBlack)
    addPath(
        pathData = PathBuilder().apply {
            moveTo(7f, 4.2f); lineTo(19f, 4.2f); lineTo(15.7f, 8.1f)
            lineTo(19f, 12f); lineTo(7f, 12f); close()
        }.nodes,
        fill = SolidColorBlack,
    )
}.build()

val IcDone: ImageVector = smartVector("IcDone").apply {
    addPath(
        pathData = PathBuilder().apply {
            circle(12f, 12f, 9f)
            circle(12f, 12f, 7f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(
        pathData = PathBuilder().apply {
            moveTo(7.6f, 12.4f); lineTo(10.6f, 15.4f); lineTo(16.4f, 9.6f)
            lineTo(17.8f, 11f); lineTo(10.6f, 18.2f); lineTo(6.2f, 13.8f); close()
        }.nodes,
        fill = SolidColorBlack,
    )
}.build()

val IcPushPin: ImageVector = smartVector("IcPushPin").apply {
    addPath(
        pathData = PathBuilder().apply {
            moveTo(13.77f, 3.16f); lineTo(20.84f, 10.23f); lineTo(17.66f, 13.41f)
            lineTo(12.71f, 13.41f); lineTo(12.28f, 12.99f); lineTo(7.33f, 17.94f)
            lineTo(6.06f, 16.67f); lineTo(11.01f, 11.72f); lineTo(10.59f, 11.29f)
            lineTo(10.59f, 6.34f); close()
        }.nodes,
        fill = SolidColorBlack,
    )
}.build()

val IcBrandMark: ImageVector = ImageVector.Builder(
    name = "IcBrandMark", defaultWidth = 24.dp, defaultHeight = 24.dp,
    viewportWidth = 1024f, viewportHeight = 1024f,
).apply {
    addPath(
        pathData = PathBuilder().apply {
            moveTo(240f, 578f)
            lineTo(400f, 720f)
            curveTo(490f, 650f, 600f, 520f, 758f, 504f)
        }.nodes,
        stroke = SolidColor(Color.White), strokeLineWidth = 90f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    )
    addPath(pathData = PathBuilder().apply { circle(690f, 414f, 62f) }.nodes, fill = SolidColor(Color(0xFFF2C94C)))
}.build()

val IcPower: ImageVector = smartVector("IcPower").apply {
    addPath(
        pathData = PathBuilder().apply {
            moveTo(12f, 3.2f)
            lineTo(12f, 11.4f)
        }.nodes,
        stroke = SolidColorBlack, strokeLineWidth = 2.1f,
        strokeLineCap = StrokeCap.Round,
    )
    addPath(
        pathData = PathBuilder().apply {
            moveTo(16.6f, 5.8f)
            arcTo(7.4f, 7.4f, 0f, true, true, 7.4f, 5.8f)
        }.nodes,
        stroke = SolidColorBlack, strokeLineWidth = 2.1f,
        strokeLineCap = StrokeCap.Round,
    )
}.build()

/** 习惯：循环节奏环 + 打卡箭头 + 核心圆点。 */
val IcHabit: ImageVector = smartVector("IcHabit").apply {
    addPath(
        pathData = PathBuilder().apply {
            moveTo(12f, 4.2f)
            arcTo(7.8f, 7.8f, 0f, true, true, 5.1f, 15.6f)
        }.nodes,
        stroke = SolidColorBlack, strokeLineWidth = 2.1f,
        strokeLineCap = StrokeCap.Round,
    )
    addPath(
        pathData = PathBuilder().apply {
            moveTo(9.4f, 4.4f)
            lineTo(13.2f, 4.2f)
            lineTo(11.3f, 7.5f)
            close()
        }.nodes,
        fill = SolidColorBlack,
    )
    addPath(
        pathData = PathBuilder().apply {
            moveTo(8.8f, 12.4f)
            lineTo(11.1f, 14.7f)
            lineTo(15.6f, 10.1f)
        }.nodes,
        stroke = SolidColorBlack, strokeLineWidth = 2.0f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    )
}.build()

/** 图片：相框 + 山形 + 太阳。 */
val IcImage: ImageVector = smartVector("IcImage").apply {
    addPath(
        pathData = PathBuilder().apply {
            roundRect(3f, 5f, 21f, 19f, 2f)
            roundRect(5f, 7f, 19f, 17f, 1f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(
        pathData = PathBuilder().apply {
            moveTo(5.8f, 16.4f); lineTo(10f, 11f); lineTo(12.6f, 14f)
            lineTo(14.6f, 11.6f); lineTo(18.4f, 16.4f); close()
        }.nodes,
        fill = SolidColorBlack,
    )
    addPath(pathData = PathBuilder().apply { circle(15.5f, 9.5f, 1.6f) }.nodes, fill = SolidColorBlack)
}.build()

/** 录音：麦克风（胶囊头 + U 形托架 + 针杆 + 底座）。 */
val IcMic: ImageVector = smartVector("IcMic").apply {
    addPath(pathData = PathBuilder().apply { roundRect(9f, 3f, 15f, 13f, 3f) }.nodes, fill = SolidColorBlack)
    addPath(
        pathData = PathBuilder().apply {
            moveTo(7f, 11f)
            arcTo(5f, 5f, 0f, true, false, 17f, 11f)
            lineTo(15.6f, 11f)
            arcTo(3.4f, 3.4f, 0f, true, true, 8.4f, 11f)
            close()
        }.nodes,
        fill = SolidColorBlack,
    )
    addPath(pathData = PathBuilder().apply { roundRect(11.2f, 16f, 12.8f, 19.3f, 0.4f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(8.8f, 20.4f, 15.2f, 21.4f, 0.5f) }.nodes, fill = SolidColorBlack)
}.build()

/** 20 个清单图标（与 Android ListStyle.kt 索引完全一致，备份互通无错位）。 */
val listIcons: List<ImageVector> = listOf(
    Icons.Filled.Home, Icons.Filled.Star, Icons.Filled.Favorite, Icons.Filled.Person,
    Icons.Filled.Phone, Icons.Filled.Email, Icons.Filled.Place, Icons.Filled.ShoppingCart,
    Icons.Filled.Build, Icons.Filled.Edit, Icons.Filled.Create, IcNote,
    Icons.Filled.List, Icons.Filled.Search, Icons.Filled.Settings, Icons.Filled.Share,
    Icons.Filled.Send, Icons.Filled.Refresh, Icons.Filled.Info, Icons.Filled.Warning,
)

fun listIcon(index: Long): ImageVector = listIcons[index.toInt().coerceIn(0, listIcons.size - 1)]
