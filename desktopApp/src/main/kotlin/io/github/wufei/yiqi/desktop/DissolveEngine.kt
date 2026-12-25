package io.github.wufei.yiqi.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class DissolvePreset {
    /** 轻盈尘埃消散：向上与四周飘散（想法卡片删除）。 */
    DUST,
    /** 方向感碎裂飞散：向左下方抛散并受重力微落（待办/记事删除）。 */
    SHATTER,
}

internal class DissolveTarget(
    val graphicsLayer: GraphicsLayer,
    var boundsInRoot: Rect = Rect.Zero,
)

internal class ActiveDissolve(
    val id: Long,
    val key: Any,
    val bitmap: ImageBitmap,
    val boundsInRoot: Rect,
    val preset: DissolvePreset,
    val onCommit: () -> Unit,
)

/** 桌面端原生粒子消散控制器（纯 Compose Canvas 网格粒子引擎，支持动静态自动降级）。 */
class DissolveController internal constructor(
    private val scope: CoroutineScope,
) {
    internal val targets = mutableMapOf<Any, DissolveTarget>()
    internal val activeList = mutableStateListOf<ActiveDissolve>()
    internal val hiddenKeys = mutableStateMapOf<Any, Boolean>()
    internal val pendingKeys = mutableStateMapOf<Any, Boolean>()
    private var nextId = 1L

    fun isHidden(key: Any): Boolean = hiddenKeys[key] == true

    /** 截图或动画进行中：卡片按钮应锁定，避免重复删除 / 恢复与清空竞态。 */
    fun isBusy(key: Any): Boolean = pendingKeys[key] == true || hiddenKeys[key] == true

    /** 是否存在待提交或正在消散的操作。 */
    fun hasBusy(): Boolean = pendingKeys.isNotEmpty() || activeList.isNotEmpty()

    fun trigger(
        key: Any,
        preset: DissolvePreset = DissolvePreset.SHATTER,
        onCommit: () -> Unit,
    ) {
        if (isBusy(key)) return
        if (!Pal.dynamicMotion) {
            onCommit()
            return
        }
        val target = targets[key]
        if (target == null || target.boundsInRoot.width <= 1f || target.boundsInRoot.height <= 1f) {
            onCommit()
            return
        }
        val snapshotBounds = target.boundsInRoot
        pendingKeys[key] = true
        scope.launch {
            val bitmap = runCatching { target.graphicsLayer.toImageBitmap() }.getOrNull()
            if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) {
                pendingKeys.remove(key)
                onCommit()
                return@launch
            }
            if (activeList.size >= MAX_CONCURRENT) {
                val oldest = activeList.removeAt(0)
                hiddenKeys.remove(oldest.key)
                oldest.onCommit()
            }
            pendingKeys.remove(key)
            hiddenKeys[key] = true
            activeList.add(
                ActiveDissolve(
                    id = nextId++,
                    key = key,
                    bitmap = bitmap,
                    boundsInRoot = snapshotBounds,
                    preset = preset,
                    onCommit = onCommit,
                ),
            )
        }
    }

    internal fun finish(instance: ActiveDissolve) {
        if (activeList.remove(instance)) {
            instance.onCommit()
        }
        hiddenKeys.remove(instance.key)
        pendingKeys.remove(instance.key)
    }

    internal fun clearAll() {
        val pending = activeList.toList()
        activeList.clear()
        hiddenKeys.clear()
        pendingKeys.clear()
        pending.forEach { it.onCommit() }
    }

    private companion object {
        const val MAX_CONCURRENT = 3
    }
}

val LocalDissolveController = staticCompositionLocalOf<DissolveController?> { null }

@Composable
fun DissolveOverlayHost(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val controller = remember(scope) { DissolveController(scope) }
    var hostOffsetInRoot by remember { mutableStateOf(Offset.Zero) }

    DisposableEffect(controller) {
        onDispose { controller.clearAll() }
    }

    CompositionLocalProvider(LocalDissolveController provides controller) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) hostOffsetInRoot = coords.positionInRoot()
                },
        ) {
            content()
            controller.activeList.forEach { item ->
                androidx.compose.runtime.key(item.id) {
                    DissolveCanvasItem(
                        instance = item,
                        hostOffset = hostOffsetInRoot,
                        onDone = { controller.finish(item) },
                    )
                }
            }
        }
    }
}

fun Modifier.dissolveTarget(key: Any): Modifier = composed {
    if (!Pal.dynamicMotion) return@composed this
    val controller = LocalDissolveController.current ?: return@composed this
    val layer = rememberGraphicsLayer()
    val target = remember(key, layer) { DissolveTarget(layer) }

    DisposableEffect(controller, key, target) {
        controller.targets[key] = target
        onDispose {
            if (controller.targets[key] === target) {
                controller.targets.remove(key)
            }
        }
    }

    val hidden = controller.isHidden(key)
    this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                target.boundsInRoot = coords.boundsInRoot()
            }
        }
        .drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            if (!hidden) drawLayer(layer)
        }
        .alpha(if (hidden) 0f else 1f)
}

private class GridParticles(
    val count: Int,
    val startX: FloatArray,
    val startY: FloatArray,
    val vx: FloatArray,
    val vy: FloatArray,
    val delay: FloatArray,
    val colors: IntArray,
    val radius: Float,
)

@Composable
private fun DissolveCanvasItem(
    instance: ActiveDissolve,
    hostOffset: Offset,
    onDone: () -> Unit,
) {
    val density = LocalDensity.current
    val baseCellPx = with(density) { 8.dp.toPx() }
    val originX = instance.boundsInRoot.left - hostOffset.x
    val originY = instance.boundsInRoot.top - hostOffset.y
    val boundsSize = instance.boundsInRoot.size
    val particles = remember(instance.id) {
        buildGridParticles(instance.bitmap, boundsSize, instance.preset, baseCellPx)
    }
    val progress = remember(instance.id) { Animatable(0f) }

    LaunchedEffect(instance.id) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 820, easing = LinearEasing),
        )
        onDone()
    }

    Canvas(Modifier.fillMaxSize()) {
        val p = progress.value
        val gravity = if (instance.preset == DissolvePreset.SHATTER) 260f else -45f
        for (i in 0 until particles.count) {
            val d = particles.delay[i]
            val t = ((p - d) / max(1f - d, 0.18f)).coerceIn(0f, 1f)
            if (t >= 0.99f) continue
            val ease = t * t * (3f - 2f * t)
            val px = originX + particles.startX[i] + particles.vx[i] * ease
            val py = originY + particles.startY[i] + particles.vy[i] * ease + gravity * ease * ease
            val alpha = (1f - t * t).coerceIn(0f, 1f)
            val r = particles.radius * (1f - 0.55f * ease)
            if (r > 0.3f && alpha > 0.01f) {
                val c = Color(particles.colors[i])
                drawCircle(
                    color = c.copy(alpha = alpha * c.alpha),
                    radius = r,
                    center = Offset(px, py),
                )
            }
        }
    }
}

private fun buildGridParticles(
    src: ImageBitmap,
    size: Size,
    preset: DissolvePreset,
    baseCellPx: Float,
): GridParticles {
    val w = src.width
    val h = src.height
    val pixels = IntArray(w * h)
    src.readPixels(pixels)

    val area = max(1f, size.width * size.height)
    val step = max(baseCellPx, sqrt(area / 900f))
    val cols = max(1, (size.width / step).roundToInt())
    val rows = max(1, (size.height / step).roundToInt())
    val total = cols * rows

    val startX = FloatArray(total)
    val startY = FloatArray(total)
    val vx = FloatArray(total)
    val vy = FloatArray(total)
    val delay = FloatArray(total)
    val colors = IntArray(total)
    var count = 0

    for (r in 0 until rows) {
        val sy = (((r + 0.5f) / rows) * h).toInt().coerceIn(0, h - 1)
        for (c in 0 until cols) {
            val sx = (((c + 0.5f) / cols) * w).toInt().coerceIn(0, w - 1)
            val px = pixels[sy * w + sx]
            if ((px ushr 24) < 16) continue
            val x = (c + 0.5f) * (size.width / cols)
            val y = (r + 0.5f) * (size.height / rows)
            val h1 = hashFloat(c * 73 + r * 179)
            val h2 = hashFloat(c * 131 + r * 257 + 19)
            val angle = h1 * (2.0 * PI)
            val speed = 60f + h2 * 180f
            startX[count] = x
            startY[count] = y
            if (preset == DissolvePreset.SHATTER) {
                vx[count] = -140f - h2 * 180f + cos(angle).toFloat() * 65f
                vy[count] = -50f + sin(angle).toFloat() * 90f
                delay[count] = ((c.toFloat() / cols) * 0.25f + h1 * 0.12f).coerceIn(0f, 0.45f)
            } else {
                vx[count] = cos(angle).toFloat() * speed * 0.65f + 35f
                vy[count] = -80f - h2 * 150f + sin(angle).toFloat() * 40f
                delay[count] = (((cols - c).toFloat() / cols) * 0.22f + h1 * 0.14f).coerceIn(0f, 0.45f)
            }
            colors[count] = px
            count++
        }
    }
    return GridParticles(
        count = count,
        startX = startX,
        startY = startY,
        vx = vx,
        vy = vy,
        delay = delay,
        colors = colors,
        radius = min(step * 0.58f, 9f),
    )
}

private fun hashFloat(seed: Int): Float {
    var x = seed xor (seed shl 13)
    x = x xor (x ushr 17)
    x = x xor (x shl 5)
    return ((x and 0x7fffffff) % 10000) / 10000f
}
