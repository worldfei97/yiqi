package io.github.wufei.yiqi.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 摸头 Q 弹：每次触发先横向撑开、纵向压扁，再用低阻尼弹簧弹回。
 * 与按压缩放叠加，模拟手指按在软乎乎云朵上的形变。
 */
@Composable
fun Modifier.squashBounce(trigger: Int, dynamic: Boolean = Pal.dynamicMotion): Modifier {
    val scaleX = remember { Animatable(1f) }
    val scaleY = remember { Animatable(1f) }
    LaunchedEffect(trigger) {
        if (trigger == 0 || !dynamic) return@LaunchedEffect
        scaleX.snapTo(1.16f)
        scaleY.snapTo(0.82f)
        coroutineScope {
            launch { scaleX.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = 380f)) }
            launch { scaleY.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = 380f)) }
        }
    }
    return graphicsLayer {
        this.scaleX = scaleX.value
        this.scaleY = scaleY.value
    }
}

private data class Sparkle(
    val angleDeg: Float,
    val distance: Float,
    val radius: Float,
    val heart: Boolean,
    val color: Color,
    val spin: Float,
)

/** 摸头时从云朵周围散开的一小把星星/爱心粒子。 */
@Composable
fun SparkleBurst(burst: Int, modifier: Modifier = Modifier) {
    if (!Pal.dynamicMotion) return
    var sparkles by remember { mutableStateOf<List<Sparkle>>(emptyList()) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(burst) {
        if (burst == 0) return@LaunchedEffect
        val rnd = Random(burst * 7919L)
        sparkles = List(7) { i ->
            Sparkle(
                angleDeg = -168f + i * 26f + rnd.nextFloat() * 14f - 7f,
                distance = 0.58f + rnd.nextFloat() * 0.34f,
                radius = 0.028f + rnd.nextFloat() * 0.018f,
                heart = i % 3 == 0,
                color = when (i % 3) {
                    0 -> Toy.coralLine
                    1 -> Toy.sunnyLine
                    else -> Toy.coral
                },
                spin = rnd.nextFloat() * 70f - 35f,
            )
        }
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = 760, easing = FastOutSlowInEasing))
        sparkles = emptyList()
    }
    if (sparkles.isEmpty()) return
    Canvas(modifier) {
        val p = progress.value
        val cx = size.width / 2f
        val cy = size.height * 0.42f
        val reach = size.minDimension * 0.52f
        val fade = (1f - p).coerceIn(0f, 1f)
        sparkles.forEach { s ->
            val rad = s.angleDeg * PI.toFloat() / 180f
            val dist = reach * s.distance * p
            val dx = cx + cos(rad) * dist
            val dy = cy + sin(rad) * dist - p * size.height * 0.05f
            val r = s.radius * size.minDimension * (1f - p * 0.25f)
            val color = s.color.copy(alpha = fade * 0.9f)
            rotate(degrees = s.spin * p, pivot = Offset(dx, dy)) {
                if (s.heart) {
                    drawPath(heartPath(dx, dy, r), color)
                } else {
                    drawPath(starPath(dx, dy, r), color)
                }
            }
        }
    }
}

private fun starPath(cx: Float, cy: Float, outer: Float): Path {
    val inner = outer * 0.46f
    return Path().apply {
        for (i in 0 until 10) {
            val radius = if (i % 2 == 0) outer else inner
            val angle = (-PI / 2 + i * PI / 5).toFloat()
            val x = cx + cos(angle) * radius
            val y = cy + sin(angle) * radius
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

private fun heartPath(cx: Float, cy: Float, r: Float): Path = Path().apply {
    moveTo(cx, cy + r * 0.78f)
    cubicTo(cx - r * 1.42f, cy - r * 0.24f, cx - r * 0.56f, cy - r * 1.12f, cx, cy - r * 0.34f)
    cubicTo(cx + r * 0.56f, cy - r * 1.12f, cx + r * 1.42f, cy - r * 0.24f, cx, cy + r * 0.78f)
    close()
}
