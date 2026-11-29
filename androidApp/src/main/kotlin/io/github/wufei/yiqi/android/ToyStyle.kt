package io.github.wufei.yiqi.android

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.min

/**
 * 「玩具手账」视觉母题：奶油暖白纸面 + 糖果粉彩 + 底部小投影 + Q 弹按压。
 * 只在浅色主题下全量生效；深色沿用原有暗色，糖果色压低透明度保持可读。
 */
object Toy {

    /** 纸面底色：偏暖的奶油白，替代原来的冷灰底。 */
    val cream = Color(0xFFFAF9F5)
    val paper = Color(0xFFFFFEFB)
    val ink = Color(0xFF2C2723)
    val pencil = Color(0xFF6B6152)
    val line = Color(0xFFE6DDCC)
    val shadow = Color(0xFFC9BFA9)

    /** 四个底栏 Tab 的糖果色（淡彩填充 + 加粗描边）。 */
    val sunny = Color(0xFFFFE9A3)
    val sunnyLine = Color(0xFFD9A227)
    val sky = Color(0xFFCFE6FF)
    val skyLine = Color(0xFF5C97D6)
    val mint = Color(0xFFCCEFDC)
    val mintLine = Color(0xFF4CA97F)
    val coral = Color(0xFFFFD8D3)
    val coralLine = Color(0xFFDE7F72)

    /** 输入框暖纸灰填充（与 cream/paper/line 同一暖色系，避免冷蓝灰割裂）。 */
    val inputFill = Color(0xFFF4F0E7)
    val macaronBlue = Color(0xFF93CFF7)
    val macaronBlueDeep = Color(0xFF12405F)
    val macaronMint = Color(0xFF9FDCBE)
    val macaronMintDeep = Color(0xFF1F5741)
    val macaronCoral = Color(0xFFFFB4A8)
    val macaronCoralDeep = Color(0xFF7A3B32)
    val lavender = Color(0xFFE6DDF8)
    val lavenderLine = Color(0xFF7B61C4)
    /** 附件卡片文字/图标的加深色，保证浅色底上的可读性。 */
    val sunnyDeep = Color(0xFF8C6410)
    val mintDeep = Color(0xFF2C7A58)
    val lavenderDeep = Color(0xFF58439C)
    val skyDeep = Color(0xFF356E9E)

    /** 小云朵被摸头时随机冒出的气泡文案。 */
    val cloudLines = listOf(
        "被摸头啦，灵感 +1",
        "今天也慢一点，不着急",
        "先记一句，说不定是好东西",
        "喝口水，再继续呀",
        "我在这儿帮你看着呢",
        "写字、发呆，都算正经事",
        "想到什么就按住说给我听",
        "摸摸头，好运分你一半",
    )

    /** 统一按压回弹参数：阻尼偏小，回弹有一点过冲的「Q 弹」感。 */
    const val PRESS_DAMPING = 0.42f

    /** 线性混色：fg 占比 alpha，其余取 bg。 */
    fun blend(fg: Color, bg: Color, alpha: Float): Color = Color(
        red = fg.red * alpha + bg.red * (1f - alpha),
        green = fg.green * alpha + bg.green * (1f - alpha),
        blue = fg.blue * alpha + bg.blue * (1f - alpha),
        alpha = 1f,
    )

    /** 糖果语义色三元组：淡彩填充、描边、浅色模式下的深色前景。 */
    fun candy(kind: ToyKind): Triple<Color, Color, Color> = when (kind) {
        ToyKind.SKY -> Triple(sky, skyLine, macaronBlueDeep)
        ToyKind.MINT -> Triple(mint, mintLine, macaronMintDeep)
        ToyKind.SUNNY -> Triple(sunny, sunnyLine, sunnyDeep)
        ToyKind.CORAL -> Triple(coral, coralLine, macaronCoralDeep)
        ToyKind.LAVENDER -> Triple(lavender, lavenderLine, lavenderDeep)
    }
}

/** 糖果语义色：想法黄、待办蓝、习惯绿、记事珊瑚、附件紫。 */
enum class ToyKind { SKY, MINT, SUNNY, CORAL, LAVENDER }

/** 一对可读配色：底色、前景/图标色、1dp 描边色。 */
data class ToyTint(val fill: Color, val content: Color, val border: Color)

/**
 * 半透明糖果胶囊（工具胶囊、步进按钮、附件按钮、今日圆环等）：
 * 浅色保持淡彩底 + 深字；深色改用 0.20 透明度糖果底 + 亮糖果色文字与描边，保证对比度。
 */
@Composable
fun toyTint(kind: ToyKind): ToyTint {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val (fill, line, deep) = Toy.candy(kind)
    return if (dark) {
        ToyTint(fill.copy(alpha = 0.20f), fill, line.copy(alpha = 0.55f))
    } else {
        ToyTint(fill.copy(alpha = 0.62f), deep, line.copy(alpha = 0.32f))
    }
}

/**
 * 域色实心控件（待办编辑器日期胶囊、日历选中日、习惯编辑器单位/步进键等）：
 * 浅色用饱和糖果底 + 深墨字（不透明，避免与 toyShadow 合成接缝）；深色用 0.22 透明糖果底 + 亮糖果字。
 * 与 toySolid（强调色）区分开，保证同一屏内选中态只有一种色相。
 */
@Composable
fun toyKindSolid(kind: ToyKind): ToyTint {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val candy = Toy.candy(kind)
    val (_, line, deep) = candy
    val fill = when (kind) {
        ToyKind.SKY -> Toy.macaronBlue
        ToyKind.MINT -> Toy.macaronMint
        else -> candy.first
    }
    return if (dark) {
        ToyTint(fill.copy(alpha = 0.22f), fill, line.copy(alpha = 0.55f))
    } else {
        ToyTint(fill, deep, line.copy(alpha = 0.32f))
    }
}

/**
 * 通用主交互实心控件（保存键、确定键、日期快捷胶囊、日历选中日、月/周/日切换）：
 * 浅色用主色混白 22% 的柔和手账底 + 主色深字；深色用 primaryContainer + onPrimaryContainer。
 */
@Composable
fun toySolid(): ToyTint {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.4f
    return if (dark) {
        ToyTint(colors.primaryContainer, colors.onPrimaryContainer, colors.primary.copy(alpha = 0.45f))
    } else {
        ToyTint(Toy.blend(colors.primary, colors.surface, 0.22f), colors.primary, colors.primary.copy(alpha = 0.28f))
    }
}

/** 手账卡片的柔和底投影：向下偏移、颜色偏暖，避免发灰（深色下自动转黑）。 */
@Composable
fun Modifier.toyShadow(
    shape: Shape,
    elevation: Dp = 3.dp,
    dark: Boolean = MaterialTheme.colorScheme.background.luminance() < 0.4f,
): Modifier {
    val color = if (dark) Color.Black else Toy.shadow
    return this.graphicsLayer {
        this.shape = shape
        shadowElevation = elevation.toPx()
        ambientShadowColor = color
        spotShadowColor = color
        clip = false
    }
}

/** 按压时缩到 0.94 再弹回，模拟手账贴纸被按下的 Q 弹手感。 */
@Composable
fun Modifier.bouncyPress(
    interaction: MutableInteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.94f,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && Pal.dynamicMotion) pressedScale else 1f,
        animationSpec = spring(dampingRatio = Toy.PRESS_DAMPING, stiffness = 700f),
        label = "bouncyPress",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 底栏糖果图标：粗圆角描边 + 淡彩填充，索引与四个 Tab 一一对应。 */
@Composable
fun CandyTabIcon(kind: Int, modifier: Modifier = Modifier, size: Dp = 22.dp, dark: Boolean = false) {
    val fill = when (kind) {
        0 -> Toy.sunny
        1 -> Toy.sky
        2 -> Toy.mint
        else -> Toy.coral
    }
    val line = when (kind) {
        0 -> Toy.sunnyLine
        1 -> Toy.skyLine
        2 -> Toy.mintLine
        else -> Toy.coralLine
    }
    val body = if (dark) fill.copy(alpha = 0.30f) else fill
    val edge = if (dark) line.copy(alpha = 0.85f) else line
    Canvas(modifier.size(size)) {
        val s = min(this.size.width, this.size.height) / 24f
        val stroke = Stroke(
            width = 2.1f * s,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        when (kind) {
            // 想法：灯泡（圆胖玻璃壳 + 灯座）
            0 -> {
                val bulb = Path().apply { addOval(Rect(5f * s, 2.6f * s, 19f * s, 16.6f * s)) }
                drawPath(bulb, body)
                drawPath(bulb, edge, style = stroke)
                val base = Path().apply {
                    addRoundRect(RoundRect(9.4f * s, 16.4f * s, 14.6f * s, 20.2f * s, CornerRadius(1.4f * s)))
                }
                drawPath(base, body)
                drawPath(base, edge, style = stroke)
            }
            // 待办：大圆环 + 加粗对勾
            1 -> {
                val ring = Path().apply { addOval(Rect(3.4f * s, 3.4f * s, 20.6f * s, 20.6f * s)) }
                drawPath(ring, body)
                drawPath(ring, edge, style = stroke)
                val check = Path().apply {
                    moveTo(7.4f * s, 12.3f * s)
                    lineTo(10.6f * s, 15.4f * s)
                    lineTo(16.8f * s, 8.9f * s)
                }
                drawPath(check, edge, style = stroke)
            }
            // 习惯：三级渐高坚持柱
            2 -> {
                val bars = listOf(
                    Triple(5.0f, 12.2f, 8.8f),
                    Triple(10.2f, 7.8f, 13.8f),
                    Triple(15.2f, 3.6f, 18.8f),
                )
                bars.forEach { (l, t, r) ->
                    val bar = Path().apply {
                        addRoundRect(
                            RoundRect(l * s, t * s, r * s, 20.4f * s, CornerRadius(1.5f * s)),
                        )
                    }
                    drawPath(bar, body)
                    drawPath(bar, edge, style = stroke)
                }
            }
            // 记事：纸页 + 三行文字线
            else -> {
                val page = Path().apply {
                    addRoundRect(RoundRect(4.6f * s, 3.0f * s, 19.4f * s, 21f * s, CornerRadius(3f * s)))
                }
                drawPath(page, body)
                drawPath(page, edge, style = stroke)
                val textStroke = Stroke(width = 1.8f * s, cap = StrokeCap.Round)
                drawPath(
                    Path().apply { moveTo(8.2f * s, 8.2f * s); lineTo(15.8f * s, 8.2f * s) },
                    edge, style = textStroke,
                )
                drawPath(
                    Path().apply { moveTo(8.2f * s, 12.2f * s); lineTo(15.8f * s, 12.2f * s) },
                    edge, style = textStroke,
                )
                drawPath(
                    Path().apply { moveTo(8.2f * s, 16.2f * s); lineTo(12.8f * s, 16.2f * s) },
                    edge, style = textStroke,
                )
            }
        }
    }
}

/** 待办空状态的小云朵：举一面带对勾的小旗，表达「今天清空啦」。 */
@Composable
fun TaskMascot(size: Dp = 100.dp, modifier: Modifier = Modifier, dark: Boolean = MaterialTheme.colorScheme.background.luminance() < 0.4f) {
    val pole = Color(0xFF8FA9C6)
    // 与 YiqiMascot 云朵主体同源：上亮下柔的渐变中值，手臂/小手不显缝
    val (_, _, body) = mascotBodyColors(dark)
    // 旗面用待办天蓝，与清透云白蓝本体形成柔和域色呼应
    val flagFill = if (dark) Toy.sky.copy(alpha = 0.88f) else Toy.sky
    // 加宽画布：云朵占左侧，右侧留出旗杆和手臂的位置，杆才真的在身体外侧
    Box(modifier.size(width = size * 1.5f, height = size)) {
        YiqiMascot(
            MascotMood.HAPPY,
            size = size * 0.92f,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            // 旗杆在云朵右侧外沿，手能真正握住
            val px = w * 0.60f
            val top = h * 0.10f
            val bottom = h * 0.545f
            // 先画从身体伸出的手臂（穿过云朵轮廓，同色不显缝）
            drawRoundRect(
                body,
                topLeft = Offset(w * 0.455f, h * 0.487f),
                size = Size(w * 0.16f, h * 0.086f),
                cornerRadius = CornerRadius(h * 0.043f),
            )
            // 旗杆
            drawLine(pole, Offset(px, top), Offset(px, bottom), strokeWidth = h * 0.028f, cap = StrokeCap.Round)
            // 旗面朝右飘：加高一些，给对勾留出完整的内切空间
            val flag = Path().apply {
                moveTo(px, top + h * 0.010f)
                lineTo(px + w * 0.28f, top + h * 0.095f)
                lineTo(px, top + h * 0.180f)
                close()
            }
            drawPath(flag, flagFill)
            drawPath(flag, Toy.skyLine.copy(alpha = if (dark) 0.70f else 0.55f), style = Stroke(width = h * 0.014f, join = StrokeJoin.Round))
            // 对勾完全收敛在三角旗面内部，深色下也落在旗面中心
            drawPath(
                Path().apply {
                    moveTo(px + w * 0.045f, top + h * 0.105f)
                    lineTo(px + w * 0.085f, top + h * 0.138f)
                    lineTo(px + w * 0.215f, top + h * 0.088f)
                },
                Toy.macaronBlueDeep,
                style = Stroke(width = h * 0.024f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // 握住旗杆的小手（覆盖杆身，杆尾藏进手里）
            drawCircle(body, radius = h * 0.058f, center = Offset(px, h * 0.530f))
            drawLine(
                Toy.skyLine.copy(alpha = 0.18f),
                Offset(px + h * 0.002f, h * 0.502f),
                Offset(px + h * 0.002f, h * 0.558f),
                strokeWidth = h * 0.008f,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** 弹窗右上角自然漂浮的小云朵：按所属域佩戴对应微型道具（待办小旗 / 习惯芽苗 / 记事笔记本）。 */
@Composable
fun SheetPeekMascot(
    modifier: Modifier = Modifier,
    size: Dp = 62.dp,
    kind: ToyKind? = null,
) {
    when (kind) {
        ToyKind.SKY -> TaskMascot(size = size, modifier = modifier)
        ToyKind.MINT -> HabitMascot(size = size, modifier = modifier)
        ToyKind.CORAL -> NoteMascot(size = size, modifier = modifier)
        else -> YiqiMascot(MascotMood.HAPPY, size = size, modifier = modifier)
    }
}

/** 通用圆角方块 FAB：马卡龙底色 + 圆头粗加号，待办/习惯共用。 */
@Composable
fun ToyFab(
    container: Color,
    content: Color,
    description: String,
    onClick: () -> Unit,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    // 深色下把高明度粉彩压成低透明糖果底，前景提亮，避免刺眼光块
    val bg = if (dark) Toy.blend(container, MaterialTheme.colorScheme.background, 0.30f) else container
    val fg = if (dark) Toy.blend(container, Color.White, 0.88f) else content
    val shape = RoundedCornerShape(20.dp)
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(58.dp)
            .toyShadow(shape, 6.dp)
            .bouncyPress(interaction, pressedScale = 0.92f)
            .clip(shape)
            .background(bg)
            .then(if (dark) Modifier.border(1.dp, container.copy(alpha = 0.55f), shape) else Modifier)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(31.dp)) {
            val stroke = this.size.width * 0.17f
            val w = this.size.width
            val h = this.size.height
            drawLine(fg, Offset(w / 2f, h * 0.10f), Offset(w / 2f, h * 0.90f), stroke, cap = StrokeCap.Round)
            drawLine(fg, Offset(w * 0.10f, h / 2f), Offset(w * 0.90f, h / 2f), stroke, cap = StrokeCap.Round)
        }
    }
}

/** 习惯空状态的小云朵：头顶长出一株小芽苗，表达「一天天养成」。 */
@Composable
fun HabitMascot(size: Dp = 100.dp, modifier: Modifier = Modifier) {
    val stem = Color(0xFF6DB68D)
    val leaf = Color(0xFFA9DFC0)
    val leafEdge = Color(0xFF4E9873)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        YiqiMascot(MascotMood.HAPPY, size = size)
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val sx = w * 0.53f
            val baseY = h * 0.27f
            val topY = h * 0.115f
            drawLine(stem, Offset(sx, baseY), Offset(sx, topY), strokeWidth = w * 0.022f, cap = StrokeCap.Round)
            val leftLeaf = Path().apply {
                moveTo(sx, topY + h * 0.032f)
                quadraticTo(sx - w * 0.135f, topY - h * 0.004f, sx - w * 0.148f, topY + h * 0.05f)
                quadraticTo(sx - w * 0.072f, topY + h * 0.078f, sx, topY + h * 0.032f)
                close()
            }
            drawPath(leftLeaf, leaf)
            drawPath(leftLeaf, leafEdge, style = Stroke(width = w * 0.011f, join = StrokeJoin.Round))
            val rightLeaf = Path().apply {
                moveTo(sx, topY + h * 0.020f)
                quadraticTo(sx + w * 0.132f, topY - h * 0.016f, sx + w * 0.145f, topY + h * 0.036f)
                quadraticTo(sx + w * 0.070f, topY + h * 0.062f, sx, topY + h * 0.020f)
                close()
            }
            drawPath(rightLeaf, leaf)
            drawPath(rightLeaf, leafEdge, style = Stroke(width = w * 0.011f, join = StrokeJoin.Round))
            // 叶尖一滴小露珠，让芽苗更自然
            drawCircle(Color(0xFF9AD6F2), radius = w * 0.024f, center = Offset(sx + w * 0.168f, topY + h * 0.046f))
            drawCircle(Color.White.copy(alpha = 0.85f), radius = w * 0.008f, center = Offset(sx + w * 0.160f, topY + h * 0.038f))
            // 一点小星火，强化“正在成长”
            drawPath(starAt(w * 0.70f, h * 0.19f, w * 0.030f), Toy.sunnyLine.copy(alpha = 0.85f))
        }
    }
}

/** 星形：给习惯小云朵与糖果图标共用的小装饰。 */
internal fun starAt(cx: Float, cy: Float, outer: Float): Path {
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

/** 亮天蓝胶囊保存键：输入内容后抬高投影，形成“弹起”反馈。 */
@Composable
fun ToySavePill(enabled: Boolean, label: String = "保存", onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val lift by animateDpAsState(if (enabled) 4.dp else 0.dp, label = "toySaveLift")
    val tint = toySolid()
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(
            containerColor = tint.fill,
            contentColor = tint.content,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = lift,
            pressedElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        interactionSource = interaction,
        contentPadding = PaddingValues(horizontal = 26.dp, vertical = 10.dp),
        modifier = Modifier.bouncyPress(interaction, pressedScale = 0.95f),
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 通用糖果选中胶囊：无描边、全圆角，选中用模块主色，未选中浅底。 */
@Composable
fun ToyChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    selectedFill: Color = Toy.macaronBlue,
    selectedText: Color = Toy.macaronBlueDeep,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val shape = RoundedCornerShape(50)
    val interaction = remember { MutableInteractionSource() }
    val bg = when {
        !selected -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        dark -> selectedFill.copy(alpha = 0.22f)
        else -> selectedFill
    }
    val fg = when {
        !selected -> MaterialTheme.colorScheme.onSurfaceVariant
        dark -> selectedFill
        else -> selectedText
    }
    Box(
        modifier = Modifier
            .bouncyPress(interaction, pressedScale = 0.93f)
            .clip(shape)
            .background(bg)
            .then(if (selected && dark) Modifier.border(1.dp, selectedFill.copy(alpha = 0.55f), shape) else Modifier)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
        )
    }
}

/** 记事空状态的小云朵：怀里抱着笔记本，旁边斜放一支铅笔。 */
@Composable
fun NoteMascot(size: Dp = 104.dp, modifier: Modifier = Modifier) {
    val cover = Toy.macaronCoral
    val page = Color(0xFFFFFDF7)
    val rule = Color(0xFFDCD2C4)
    val pencil = Toy.sunnyLine
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        YiqiMascot(MascotMood.HAPPY, size = size)
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val bw = w * 0.28f
            val bh = h * 0.24f
            val bx = w * 0.56f
            val by = h * 0.63f
            // 笔记本微微倾斜，像摊开正在写；整体压低在脸颊下方，保持表情清晰
            rotate(degrees = -9f, pivot = Offset(bx + bw / 2f, by + bh / 2f)) {
                drawRoundRect(cover, topLeft = Offset(bx, by), size = Size(bw, bh), cornerRadius = CornerRadius(w * 0.035f))
                drawRoundRect(
                    page,
                    topLeft = Offset(bx + bw * 0.10f, by + bh * 0.09f),
                    size = Size(bw * 0.84f, bh * 0.82f),
                    cornerRadius = CornerRadius(w * 0.022f),
                )
                // 内页四行字，末行短一点，像刚写下的句子
                for (i in 0..3) {
                    val y = by + bh * (0.24f + i * 0.17f)
                    drawLine(
                        rule,
                        Offset(bx + bw * 0.22f, y),
                        Offset(bx + bw * (0.78f - i * 0.10f), y),
                        strokeWidth = w * 0.014f,
                        cap = StrokeCap.Round,
                    )
                }
                // 书签
                drawLine(
                    Toy.skyLine,
                    Offset(bx + bw * 0.78f, by + bh * 0.10f),
                    Offset(bx + bw * 0.78f, by + bh * 0.42f),
                    strokeWidth = w * 0.02f,
                    cap = StrokeCap.Round,
                )
            }
            // 铅笔沿笔记本上沿斜放，笔尖落在页面上
            drawLine(
                pencil,
                Offset(bx - w * 0.035f, by + bh * 1.05f),
                Offset(bx + bw * 0.74f, by - h * 0.035f),
                strokeWidth = w * 0.038f,
                cap = StrokeCap.Round,
            )
            drawLine(
                Toy.ink,
                Offset(bx - w * 0.035f, by + bh * 1.05f),
                Offset(bx + w * 0.005f, by + bh * 0.955f),
                strokeWidth = w * 0.038f,
                cap = StrokeCap.Round,
            )
        }
    }
}
