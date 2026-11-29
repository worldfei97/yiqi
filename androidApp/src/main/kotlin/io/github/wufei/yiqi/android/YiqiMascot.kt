package io.github.wufei.yiqi.android

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class MascotMood {
    IDLE,
    RECORDING,
    ALARM,
    HAPPY,
}

/** 云朵主体色三元组（顶亮、底柔、中值）：以高明度云白为底，仅在底部渐变与柔边轻轻掺入当前强调色，四域百搭又随皮肤呼吸。 */
internal fun mascotBodyColors(dark: Boolean, accent: Color = Pal.accent): Triple<Color, Color, Color> {
    val top = if (dark) blendColor(Color(0xFFE2E7F0), accent, 0.82f) else blendColor(Color.White, accent, 0.94f)
    val bottom = if (dark) blendColor(Color(0xFFAAB4C4), accent, 0.72f) else blendColor(Color.White, accent, 0.80f)
    return Triple(top, bottom, blendColor(top, bottom, 0.5f))
}

/**
 * 意栖矢量小角色「小栖」：
 * 以清透云白为主底、底部渐变与柔和外轮廓轻轻呼应当前强调色，在想法/待办/习惯/记事四域与浅深模式下皆保持轻盈协调；
 * 支持动态模式（轻柔呼吸浮动）与静态模式（零循环动画）。
 */
@Composable
fun YiqiMascot(
    mood: MascotMood = MascotMood.IDLE,
    size: Dp = 72.dp,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    val dynamic = Pal.dynamicMotion
    val floatOffset: Float
    val pulseScale: Float
    if (dynamic && active) {
        val transition = rememberInfiniteTransition(label = "mascot")
        val bob by transition.animateFloat(
            initialValue = -0.04f,
            targetValue = 0.04f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (mood == MascotMood.ALARM) 650 else 1800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bob",
        )
        val pulse by transition.animateFloat(
            initialValue = 0.97f,
            targetValue = 1.03f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (mood == MascotMood.RECORDING || mood == MascotMood.ALARM) 700 else 2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulse",
        )
        floatOffset = bob
        pulseScale = pulse
    } else {
        floatOffset = 0f
        pulseScale = 1f
    }

    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val accent = Pal.accent
    val (bodyTop, bodyBottom, _) = mascotBodyColors(dark, accent)
    val outlineColor = if (dark) blendColor(Color.White, accent, 0.55f).copy(alpha = 0.38f) else accent.copy(alpha = 0.42f)
    val shadowColor = accent.copy(alpha = if (dark) 0.16f else 0.11f)
    val haloColor = accent.copy(alpha = if (dark) 0.22f else 0.15f)
    val cheekColor = Color(0xFFFF9BB3).copy(alpha = 0.72f)
    val eyeColor = Color(0xFF1E2230)

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f + h * floatOffset
        val r = w.coerceAtMost(h) * 0.28f * pulseScale

        // 柔和底影（更宽更淡的椭圆，避免小尺寸下看起来像一条横线）
        drawOval(
            color = shadowColor,
            topLeft = Offset(cx - r * 1.15f, h * 0.835f),
            size = Size(r * 2.3f, h * 0.13f),
        )

        // 录音/闹钟状态外圈光晕
        if (mood == MascotMood.RECORDING || mood == MascotMood.ALARM) {
            drawCircle(
                color = haloColor,
                radius = r * 1.55f,
                center = Offset(cx, cy),
            )
        }

        // 耳机头梁（录音状态）
        if (mood == MascotMood.RECORDING) {
            drawArc(
                color = Color(0xFF3E4559),
                startAngle = 195f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(cx - r * 1.15f, cy - r * 1.25f),
                size = Size(r * 2.3f, r * 2.1f),
                style = Stroke(width = w * 0.055f, cap = StrokeCap.Round),
            )
        }

        // 云朵身体（4 个柔圆合并为单一平滑轮廓 + 柔和外描边，浅色暖纸底上清晰立住）
        val topCircle = Path().apply {
            addOval(Rect(cx - r * 0.92f, cy - r * 0.18f - r * 0.92f, cx + r * 0.92f, cy - r * 0.18f + r * 0.92f))
        }
        val leftCircle = Path().apply {
            addOval(Rect(cx - r * 0.68f - r * 0.72f, cy + r * 0.14f - r * 0.72f, cx - r * 0.68f + r * 0.72f, cy + r * 0.14f + r * 0.72f))
        }
        val rightCircle = Path().apply {
            addOval(Rect(cx + r * 0.68f - r * 0.72f, cy + r * 0.14f - r * 0.72f, cx + r * 0.68f + r * 0.72f, cy + r * 0.14f + r * 0.72f))
        }
        val baseRect = Path().apply {
            addRoundRect(
                RoundRect(
                    left = cx - r * 0.95f,
                    top = cy - r * 0.05f,
                    right = cx + r * 0.95f,
                    bottom = cy - r * 0.05f + r * 0.92f,
                    cornerRadius = CornerRadius(r * 0.48f, r * 0.48f),
                ),
            )
        }
        val cloudPath = Path.combine(
            PathOperation.Union,
            Path.combine(PathOperation.Union, topCircle, leftCircle),
            Path.combine(PathOperation.Union, rightCircle, baseRect),
        )
        val brush = Brush.verticalGradient(listOf(bodyTop, bodyBottom))
        drawPath(path = cloudPath, brush = brush)
        drawPath(
            path = cloudPath,
            color = outlineColor,
            style = Stroke(width = w * 0.022f, join = StrokeJoin.Round),
        )

        // 顶部高光
        drawOval(
            color = Color.White.copy(alpha = if (dark) 0.35f else 0.55f),
            topLeft = Offset(cx - r * 0.42f, cy - r * 0.85f),
            size = Size(r * 0.62f, r * 0.24f),
        )

        // 耳机耳罩（录音状态）
        if (mood == MascotMood.RECORDING) {
            val earW = r * 0.34f
            val earH = r * 0.62f
            drawRoundRect(
                color = Color(0xFF8BE0C5),
                topLeft = Offset(cx - r * 1.28f, cy - earH * 0.35f),
                size = Size(earW, earH),
                cornerRadius = CornerRadius(earW * 0.5f, earW * 0.5f),
            )
            drawRoundRect(
                color = Color(0xFF8BE0C5),
                topLeft = Offset(cx + r * 0.94f, cy - earH * 0.35f),
                size = Size(earW, earH),
                cornerRadius = CornerRadius(earW * 0.5f, earW * 0.5f),
            )
        }

        // 脸颊腮红
        drawOval(
            color = cheekColor,
            topLeft = Offset(cx - r * 0.68f, cy + r * 0.16f),
            size = Size(r * 0.32f, r * 0.18f),
        )
        drawOval(
            color = cheekColor,
            topLeft = Offset(cx + r * 0.36f, cy + r * 0.16f),
            size = Size(r * 0.32f, r * 0.18f),
        )

        // 眼睛
        val eyeY = cy + r * 0.04f
        val eyeDx = r * 0.34f
        when (mood) {
            MascotMood.HAPPY, MascotMood.RECORDING -> {
                val eyeStroke = Stroke(width = w * 0.036f, cap = StrokeCap.Round)
                drawArc(
                    color = eyeColor,
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(cx - eyeDx - r * 0.14f, eyeY - r * 0.10f),
                    size = Size(r * 0.28f, r * 0.24f),
                    style = eyeStroke,
                )
                drawArc(
                    color = eyeColor,
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(cx + eyeDx - r * 0.14f, eyeY - r * 0.10f),
                    size = Size(r * 0.28f, r * 0.24f),
                    style = eyeStroke,
                )
            }
            MascotMood.IDLE, MascotMood.ALARM -> {
                val eyeR = if (mood == MascotMood.ALARM) r * 0.15f else r * 0.13f
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx - eyeDx, eyeY))
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx + eyeDx, eyeY))
                drawCircle(color = Color.White, radius = eyeR * 0.38f, center = Offset(cx - eyeDx - eyeR * 0.28f, eyeY - eyeR * 0.28f))
                drawCircle(color = Color.White, radius = eyeR * 0.38f, center = Offset(cx + eyeDx - eyeR * 0.28f, eyeY - eyeR * 0.28f))
            }
        }

        // 小嘴巴
        val mouthPath = Path().apply {
            val my = cy + r * 0.24f
            moveTo(cx - r * 0.14f, my)
            quadraticTo(cx, my + r * 0.18f, cx + r * 0.14f, my)
        }
        drawPath(
            path = mouthPath,
            color = eyeColor,
            style = Stroke(width = w * 0.032f, cap = StrokeCap.Round),
        )
    }
}

private fun blendColor(a: Color, b: Color, ratioA: Float): Color {
    val rB = 1f - ratioA
    return Color(
        red = a.red * ratioA + b.red * rB,
        green = a.green * ratioA + b.green * rB,
        blue = a.blue * ratioA + b.blue * rB,
        alpha = 1f,
    )
}
