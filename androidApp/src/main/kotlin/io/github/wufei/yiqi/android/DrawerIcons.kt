package io.github.wufei.yiqi.android

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.unit.dp

/** 品牌图标底色渐变：随当前强调色实时同步（保留白色屋檐与黄色圆点）。 */
val BrandTileBrush: Brush
    get() {
        val base = Pal.accent
        val top = Color(
            red = (base.red * 0.88f + 0.12f).coerceIn(0f, 1f),
            green = (base.green * 0.88f + 0.12f).coerceIn(0f, 1f),
            blue = (base.blue * 0.88f + 0.12f).coerceIn(0f, 1f),
            alpha = 1f,
        )
        val bottom = Color(
            red = (base.red * 0.82f).coerceIn(0f, 1f),
            green = (base.green * 0.82f).coerceIn(0f, 1f),
            blue = (base.blue * 0.82f).coerceIn(0f, 1f),
            alpha = 1f,
        )
        return Brush.verticalGradient(listOf(top, bottom))
    }

/** 智能清单图标统一底色，由 Icon 的 tint 替换。 */
private val SolidColorBlack = SolidColor(Color.Black)

/** 顺时针圆角矩形。 */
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

/** 整圆（两段半圆弧），方向无关紧要——只作实心填充。 */
private fun PathBuilder.circle(cx: Float, cy: Float, r: Float): PathBuilder {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, true, false, cx + r, cy)
    arcTo(r, r, 0f, true, false, cx - r, cy)
    close()
    return this
}

/** 日历外框（EvenOdd 环：外圈 2 / 内腔 1）与顶部两个吊耳，今天、最近7天共用。 */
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

/** 收集箱：托盘（框 + 中隔条）。 */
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

/** 想法：灯泡（玻璃壳环 + 灯座两截）。 */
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

/** 记事：文档页（页框环 + 三行内容线，末行短）。 */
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

/** 今天：日历 + 实心日期点。 */
val IcToday: ImageVector = smartVector("IcToday").apply {
    addPath(
        pathData = PathBuilder().apply { calendarFrame(this) }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(pathData = PathBuilder().apply { calendarTabs(this) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { circle(12f, 15.2f, 2.4f) }.nodes, fill = SolidColorBlack)
}.build()

/** 最近7天：日历 + 数字 7。 */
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

/** 计划：旗标（旗杆 + 燕尾旗）。 */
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

/** 项目：文件夹（外壳环 + 页签 + 内部三级阶梯线，示意「项目 → 主任务 → 子任务」）。 */
val IcProject: ImageVector = smartVector("IcProject").apply {
    addPath(
        pathData = PathBuilder().apply {
            roundRect(3f, 5f, 21f, 20f, 2f)
            roundRect(5f, 7f, 19f, 18f, 1f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(pathData = PathBuilder().apply { roundRect(3f, 5f, 9.4f, 8.8f, 1.2f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(7.4f, 10.6f, 13.4f, 12.2f, 0.6f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(7.4f, 13.6f, 16.4f, 15.2f, 0.6f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(7.4f, 16.6f, 11.8f, 18.2f, 0.6f) }.nodes, fill = SolidColorBlack)
}.build()

/** 已完成：圆环 + 对勾。 */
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

/** 习惯：圆环 + 三级渐高坚持柱（体现周期积累与连续打卡）。 */
val IcHabit: ImageVector = smartVector("IcHabit").apply {
    addPath(
        pathData = PathBuilder().apply {
            circle(12f, 12f, 9.2f)
            circle(12f, 12f, 7.2f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(pathData = PathBuilder().apply { roundRect(7.6f, 12.6f, 9.6f, 16.4f, 0.9f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(11.0f, 9.8f, 13.0f, 16.4f, 0.9f) }.nodes, fill = SolidColorBlack)
    addPath(pathData = PathBuilder().apply { roundRect(14.4f, 7.2f, 16.4f, 16.4f, 0.9f) }.nodes, fill = SolidColorBlack)
}.build()

/** 样式：水滴（取色）。 */
val IcDroplet: ImageVector = smartVector("IcDroplet").apply {
    addPath(
        pathData = PathBuilder().apply {
            moveTo(12f, 3.5f)
            curveTo(9.2f, 7.3f, 5.5f, 10.6f, 5.5f, 14.5f)
            arcTo(6.5f, 6.5f, 0f, true, false, 18.5f, 14.5f)
            curveTo(18.5f, 10.6f, 14.8f, 7.3f, 12f, 3.5f)
            close()
        }.nodes,
        fill = SolidColorBlack,
    )
}.build()

/** 置顶：图钉（45° 斜置：头条 → 锥肩 → 针，正立时像高脚杯故倾斜）。 */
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

/** 拍照：相机（机身 + 顶盖 + 镜头环 + 闪光灯孔）。 */
val IcCamera: ImageVector = smartVector("IcCamera").apply {
    addPath(
        pathData = PathBuilder().apply {
            // 机身与顶盖不再重叠，避免 EvenOdd 在交叠处挖出透明缝
            roundRect(2.8f, 7f, 21.2f, 19.2f, 2.6f)
            roundRect(8.8f, 4.2f, 15.2f, 7f, 1.2f)
            // 镜头外圈与内圈形成透明环形，内圈实心作为镜片
            circle(12f, 13.4f, 4.1f)
            circle(12f, 13.4f, 2.2f)
            // 右上闪光灯小孔
            circle(18.3f, 9.6f, 0.9f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
}.build()

/** 文件：折角文档页 + 内容行。 */
val IcFile: ImageVector = smartVector("IcFile").apply {
    addPath(
        pathData = PathBuilder().apply {
            moveTo(6f, 3f); lineTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
            lineTo(19f, 21f); lineTo(6f, 21f); close()
            roundRect(8.5f, 11.5f, 16.5f, 12.9f, 0.6f)
            roundRect(8.5f, 15f, 14f, 16.4f, 0.6f)
        }.nodes,
        fill = SolidColorBlack, pathFillType = PathFillType.EvenOdd,
    )
    addPath(
        pathData = PathBuilder().apply {
            moveTo(14f, 3f); lineTo(19f, 8f); lineTo(14f, 8f); close()
        }.nodes,
        fill = SolidColorBlack,
    )
}.build()

/** 双列网格视图图标：四枚圆角小方块。 */
val IcGrid: ImageVector = smartVector("IcGrid").apply {
    addPath(
        pathData = PathBuilder().apply {
            roundRect(3.5f, 3.5f, 10.5f, 10.5f, 2f)
            roundRect(13.5f, 3.5f, 20.5f, 10.5f, 2f)
            roundRect(3.5f, 13.5f, 10.5f, 20.5f, 2f)
            roundRect(13.5f, 13.5f, 20.5f, 20.5f, 2f)
        }.nodes,
        fill = SolidColorBlack,
    )
}.build()

/** 品牌标「落点」：launcher 前景白线 + 黄点，按内容裁边距重绘（72.12 视图，几何来自 design/icon.svg ×108/1024）。 */
val IcBrandMark: ImageVector = ImageVector.Builder(
    name = "IcBrandMark", defaultWidth = 24.dp, defaultHeight = 24.dp,
    viewportWidth = 72.12f, viewportHeight = 72.12f,
).apply {
    addPath(
        pathData = PathBuilder().apply {
            moveTo(8.746f, 38.121f)
            lineTo(25.621f, 53.098f)
            curveTo(35.113f, 45.715f, 46.714f, 32.004f, 63.378f, 30.316f)
        }.nodes,
        stroke = SolidColor(Color.White), strokeLineWidth = 9.492f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    )
    addPath(pathData = PathBuilder().apply { circle(56.206f, 20.824f, 6.539f) }.nodes, fill = SolidColor(Color(0xFFF2C94C)))
}.build()
