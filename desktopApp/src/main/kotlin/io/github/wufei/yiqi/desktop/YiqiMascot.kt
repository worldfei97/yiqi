package io.github.wufei.yiqi.desktop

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
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class MascotMood {
    IDLE,
    RECORDING,
    ALARM,
    HAPPY,
}

/** 意栖矢量小角色「小栖」（与 Android 端同源）：随强调色自动换色，支持动态/静态双模式。 */
@Composable
fun YiqiMascot(
    mood: MascotMood = MascotMood.IDLE,
    size: Dp = 72.dp,
    modifier: Modifier = Modifier,
) {
    val dynamic = Pal.dynamicMotion && LocalWindowVisible.current
    val bobState: State<Float>
    val pulseState: State<Float>
    if (dynamic) {
        val transition = rememberInfiniteTransition(label = "mascot")
        bobState = transition.animateFloat(
            initialValue = -0.04f,
            targetValue = 0.04f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (mood == MascotMood.ALARM) 650 else 1800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bob",
        )
        pulseState = transition.animateFloat(
            initialValue = 0.97f,
            targetValue = 1.03f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (mood == MascotMood.RECORDING || mood == MascotMood.ALARM) 700 else 2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulse",
        )
    } else {
        bobState = remember { mutableFloatStateOf(0f) }
        pulseState = remember { mutableFloatStateOf(1f) }
    }

    val primary = MaterialTheme.colorScheme.primary
    val container = MaterialTheme.colorScheme.primaryContainer
    val bodyTop = remember(primary) { blendMascotColor(Color.White, primary, 0.35f) }
    val bodyBottom = remember(primary, container) { blendMascotColor(primary, container, 0.25f) }
    val bodyBrush = remember(bodyTop, bodyBottom) { Brush.verticalGradient(listOf(bodyTop, bodyBottom)) }
    val mouthPath = remember { Path() }
    val cheekColor = remember { Color(0xFFFF9BB3).copy(alpha = 0.72f) }
    val eyeColor = remember { Color(0xFF1E2230) }

    Canvas(modifier = modifier.size(size)) {
        // 在绘制阶段读取动画值，避免每帧触发组合阶段重组
        val floatOffset = bobState.value
        val pulseScale = pulseState.value
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f + h * floatOffset
        val r = w.coerceAtMost(h) * 0.28f * pulseScale

        drawOval(
            color = primary.copy(alpha = 0.14f),
            topLeft = Offset(cx - r * 1.05f, h * 0.84f),
            size = Size(r * 2.1f, h * 0.10f),
        )

        if (mood == MascotMood.RECORDING || mood == MascotMood.ALARM) {
            drawCircle(
                color = primary.copy(alpha = 0.14f),
                radius = r * 1.55f,
                center = Offset(cx, cy),
            )
        }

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

        drawCircle(brush = bodyBrush, radius = r * 0.92f, center = Offset(cx, cy - r * 0.18f))
        drawCircle(brush = bodyBrush, radius = r * 0.72f, center = Offset(cx - r * 0.68f, cy + r * 0.14f))
        drawCircle(brush = bodyBrush, radius = r * 0.72f, center = Offset(cx + r * 0.68f, cy + r * 0.14f))
        drawRoundRect(
            brush = bodyBrush,
            topLeft = Offset(cx - r * 0.95f, cy - r * 0.05f),
            size = Size(r * 1.9f, r * 0.92f),
            cornerRadius = CornerRadius(r * 0.48f, r * 0.48f),
        )

        drawOval(
            color = Color.White.copy(alpha = 0.35f),
            topLeft = Offset(cx - r * 0.42f, cy - r * 0.85f),
            size = Size(r * 0.62f, r * 0.24f),
        )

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

        mouthPath.reset()
        val my = cy + r * 0.24f
        mouthPath.moveTo(cx - r * 0.14f, my)
        mouthPath.quadraticTo(cx, my + r * 0.18f, cx + r * 0.14f, my)
        drawPath(
            path = mouthPath,
            color = eyeColor,
            style = Stroke(width = w * 0.032f, cap = StrokeCap.Round),
        )
    }
}

private fun blendMascotColor(a: Color, b: Color, ratioA: Float): Color {
    val rB = 1f - ratioA
    return Color(
        red = a.red * ratioA + b.red * rB,
        green = a.green * ratioA + b.green * rB,
        blue = a.blue * ratioA + b.blue * rB,
        alpha = 1f,
    )
}
