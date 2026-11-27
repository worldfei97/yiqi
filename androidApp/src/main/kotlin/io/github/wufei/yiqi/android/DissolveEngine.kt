package io.github.wufei.yiqi.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
    /** 轻盈尘埃消散：向上与四周轻柔飘散（想法卡片删除）。 */
    DUST,
    /** 方向感碎裂飞散：向左下方抛散并受重力微落（待办/记事/永久删除）。 */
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

class DissolveController internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onHaptic: () -> Unit,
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

    fun isAnimationsEnabled(): Boolean {
        if (!Pal.dynamicMotion) return false
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return scale > 0f
    }

    /**
     * 触发目标组件粒子消散：
     * 1. 若处于静态模式或系统关闭了动画，直接执行 onCommit；
     * 2. 否则离屏截取清晰位图并交由顶层 Overlay 接管渲染，同步隐藏原组件并安全执行 onCommit。
     */
    fun trigger(
        key: Any,
        preset: DissolvePreset = DissolvePreset.SHATTER,
        onCommit: () -> Unit,
    ) {
        if (isBusy(key)) return
        if (!isAnimationsEnabled()) {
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
            onHaptic()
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

/**
 * 根布局最顶层透明 Overlay 宿主：
 * 在原组件精确屏幕坐标处接管并渲染粒子消散动画，结束后自动释放位图引用。
 */
@Composable
fun DissolveOverlayHost(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val controller = remember(context, scope) {
        DissolveController(context, scope) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    var hostOffsetInRoot = remember { Offset.Zero }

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
            if (controller.activeList.isNotEmpty()) {
                Box(Modifier.fillMaxSize()) {
                    controller.activeList.forEach { instance ->
                        DissolveParticleLayer(
                            instance = instance,
                            hostOffsetInRoot = hostOffsetInRoot,
                            onDone = { controller.finish(instance) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 标记可被粒子消散接管的组件：
 * 通过 GraphicsLayer 录制内容并在根坐标系追踪精确位置，消散接管期间自动透明隐藏原组件。
 */
fun Modifier.dissolvable(key: Any): Modifier = composed {
    val controller = LocalDissolveController.current ?: return@composed this
    val graphicsLayer = rememberGraphicsLayer()
    val target = remember(key, graphicsLayer) { DissolveTarget(graphicsLayer) }

    DisposableEffect(controller, key, target) {
        controller.targets[key] = target
        onDispose {
            if (controller.targets[key] === target) {
                controller.targets.remove(key)
            }
        }
    }

    val isHidden = controller.hiddenKeys[key] == true
    this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                target.boundsInRoot = coords.boundsInRoot()
            }
        }
        .drawWithContent {
            graphicsLayer.record {
                this@drawWithContent.drawContent()
            }
            if (!isHidden) {
                drawLayer(graphicsLayer)
            }
        }
        .alpha(if (isHidden) 0f else 1f)
}

@Composable
private fun DissolveParticleLayer(
    instance: ActiveDissolve,
    hostOffsetInRoot: Offset,
    onDone: () -> Unit,
) {
    val progress = remember(instance.id) { Animatable(0f) }
    LaunchedEffect(instance.id) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 900, easing = LinearEasing),
        )
        onDone()
    }

    val density = LocalDensity.current
    val cellPx = with(density) { 4.5f.dp.toPx() }.coerceAtLeast(6f)
    val origin = instance.boundsInRoot.topLeft - hostOffsetInRoot
    val size = instance.boundsInRoot.size
    val p = progress.value

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val agslRendered = remember(instance.id) {
            runCatching { createAgslPaint(instance.bitmap, instance.preset, cellPx) }.getOrNull()
        }
        if (agslRendered != null) {
            AgslDissolveCanvas(
                origin = origin,
                size = size,
                progress = p,
                shader = agslRendered.first,
                paint = agslRendered.second,
                cellPx = cellPx,
            )
            return
        }
    }

    CanvasParticleFallback(
        bitmap = instance.bitmap,
        origin = origin,
        size = size,
        preset = instance.preset,
        progress = p,
        cellPx = cellPx,
    )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createAgslPaint(
    bitmap: ImageBitmap,
    preset: DissolvePreset,
    cellPx: Float,
): Pair<RuntimeShader, Paint> {
    val androidBmp = bitmap.asAndroidBitmap()
    val imgShader = BitmapShader(androidBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    val shader = RuntimeShader(AGSL_DISSOLVE_SHADER).apply {
        setInputShader("uTex", imgShader)
        setFloatUniform("uTexSize", androidBmp.width.toFloat(), androidBmp.height.toFloat())
        setFloatUniform("uCell", cellPx)
        setFloatUniform("uMode", if (preset == DissolvePreset.SHATTER) 1f else 0f)
    }
    val paint = Paint().apply { this.shader = shader }
    return shader to paint
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslDissolveCanvas(
    origin: Offset,
    size: Size,
    progress: Float,
    shader: RuntimeShader,
    paint: Paint,
    cellPx: Float,
) {
    val expand = cellPx * 32f
    Canvas(Modifier.fillMaxSize()) {
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.save()
            nc.translate(origin.x, origin.y)
            shader.setFloatUniform("uProgress", progress)
            shader.setFloatUniform("uSize", size.width, size.height)
            nc.drawRect(-expand, -expand, size.width + expand, size.height + expand, paint)
            nc.restore()
        }
    }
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
private fun CanvasParticleFallback(
    bitmap: ImageBitmap,
    origin: Offset,
    size: Size,
    preset: DissolvePreset,
    progress: Float,
    cellPx: Float,
) {
    val grid = remember(bitmap, size.width, size.height, preset) {
        buildGridParticles(bitmap.asAndroidBitmap(), size, preset, cellPx)
    }
    Canvas(Modifier.fillMaxSize()) {
        val n = grid.count
        for (i in 0 until n) {
            val localT = ((progress - grid.delay[i]) / (1f - grid.delay[i]).coerceAtLeast(0.15f)).coerceIn(0f, 1f)
            if (localT >= 0.99f) continue
            val ease = localT * localT * (3f - 2f * localT)
            val gravity = if (preset == DissolvePreset.SHATTER) 320f * ease * ease else -90f * ease * ease
            val px = origin.x + grid.startX[i] + grid.vx[i] * 1.4f * ease
            val py = origin.y + grid.startY[i] + grid.vy[i] * 1.4f * ease + gravity
            val alpha = (1f - localT * localT).coerceIn(0f, 1f)
            val r = grid.radius * (1f - 0.55f * ease)
            if (alpha > 0.02f && r > 0.5f) {
                drawCircle(
                    color = Color(grid.colors[i]).copy(alpha = alpha * Color(grid.colors[i]).alpha),
                    radius = r,
                    center = Offset(px, py),
                )
            }
        }
    }
}

private fun buildGridParticles(
    src: Bitmap,
    size: Size,
    preset: DissolvePreset,
    baseCellPx: Float,
): GridParticles {
    val area = max(1f, size.width * size.height)
    // 自适应网格步长：总粒子数控制在约 900 以内，保证低版本也能稳定 60fps
    val step = max(baseCellPx, sqrt(area / 900f))
    val cols = max(1, (size.width / step).roundToInt())
    val rows = max(1, (size.height / step).roundToInt())
    val scaled = Bitmap.createScaledBitmap(src, cols, rows, true)
    val total = cols * rows
    val startX = FloatArray(total)
    val startY = FloatArray(total)
    val vx = FloatArray(total)
    val vy = FloatArray(total)
    val delay = FloatArray(total)
    val colors = IntArray(total)
    var count = 0

    for (r in 0 until rows) {
        for (c in 0 until cols) {
            val px = scaled.getPixel(c, r)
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
    if (scaled !== src) scaled.recycle()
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

/**
 * Android 13+ AGSL 粒子消散着色器：
 * 通过 5x5 邻域源网格聚集采样，使像素块真实飞越网格边界并伴随旋转收缩与透明衰减。
 */
private const val AGSL_DISSOLVE_SHADER = """
    uniform shader uTex;
    uniform float2 uTexSize;
    uniform float2 uSize;
    uniform float uCell;
    uniform float uProgress;
    uniform float uMode;

    float hash(float2 p) {
        return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453123);
    }

    half4 main(float2 fragCoord) {
        float2 baseCell = floor(fragCoord / uCell);
        half4 outColor = half4(0.0);

        for (int dy = -5; dy <= 5; dy++) {
            for (int dx = -5; dx <= 5; dx++) {
                float2 cell = baseCell + float2(float(dx), float(dy));
                float2 cellCenter = (cell + 0.5) * uCell;
                if (cellCenter.x < 0.0 || cellCenter.y < 0.0 || cellCenter.x > uSize.x || cellCenter.y > uSize.y) {
                    continue;
                }
                float h1 = hash(cell);
                float h2 = hash(cell + float2(17.3, 41.9));

                float nx = cellCenter.x / max(uSize.x, 1.0);
                float delay = (uMode > 0.5) ? (nx * 0.25 + h1 * 0.12) : ((1.0 - nx) * 0.22 + h1 * 0.14);
                float t = clamp((uProgress - delay) / max(1.0 - delay, 0.18), 0.0, 1.0);
                if (t >= 0.99) continue;

                float ease = t * t * (3.0 - 2.0 * t);
                float angle = h1 * 6.2831853;
                float maxFly = uCell * 4.6;
                float2 vel;
                if (uMode > 0.5) {
                    vel = float2(-maxFly * (0.45 + 0.45 * h2) + cos(angle) * uCell * 0.6, -uCell * 0.8 + sin(angle) * uCell + maxFly * 0.45 * ease);
                } else {
                    vel = float2(cos(angle) * maxFly * 0.45 + uCell * 0.5, -maxFly * (0.4 + 0.45 * h2) + sin(angle) * uCell * 0.5);
                }

                float2 movedCenter = cellCenter + vel * ease;
                float radius = uCell * 0.58 * (1.0 - 0.50 * ease);
                float dist = length(fragCoord - movedCenter);
                if (dist <= radius) {
                    float2 uv = (cellCenter / max(uSize, float2(1.0))) * uTexSize;
                    half4 sampleCol = uTex.eval(uv);
                    float alpha = (1.0 - t * t) * smoothstep(radius, radius * 0.52, dist);
                    half4 premul = half4(sampleCol.rgb * alpha, sampleCol.a * alpha);
                    outColor = premul + outColor * (1.0 - premul.a);
                }
            }
        }
        return outColor;
    }
"""
