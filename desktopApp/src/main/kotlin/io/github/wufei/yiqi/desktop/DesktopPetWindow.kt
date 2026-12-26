@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import kotlinx.coroutines.delay
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

object PetAssetCache {
    private val sprites = ConcurrentHashMap<PetCharacter, ImageBitmap>()
    private val portraits = ConcurrentHashMap<PetCharacter, ImageBitmap>()
    private val externalPacks = ConcurrentHashMap<PetCharacter, CharacterSpritePack>()
    private val missingSprites = ConcurrentHashMap.newKeySet<PetCharacter>()
    private val missingPortraits = ConcurrentHashMap.newKeySet<PetCharacter>()

    fun spriteOf(ch: PetCharacter): ImageBitmap? {
        sprites[ch]?.let { return it }
        if (ch in missingSprites) return null
        val loaded = loadBitmap(ch.spriteResourcePath) ?: run {
            missingSprites += ch
            return null
        }
        return sprites.putIfAbsent(ch, loaded) ?: loaded
    }

    fun portraitOf(ch: PetCharacter): ImageBitmap? {
        portraits[ch]?.let { return it }
        if (ch in missingPortraits) return null
        val loaded = loadBitmap(ch.portraitResourcePath) ?: run {
            missingPortraits += ch
            return null
        }
        return portraits.putIfAbsent(ch, loaded) ?: loaded
    }

    fun packOf(ch: PetCharacter): CharacterSpritePack = externalPacks[ch] ?: CharacterSpritePack.EMPTY

    fun reloadExternalPacks(externalPetsDir: File) {
        PetCharacter.entries.forEach { ch ->
            externalPacks[ch] = PetSpriteSheetLoader.loadCharacterPack(externalPetsDir, ch.id)
        }
    }

    private fun loadBitmap(resourcePath: String): ImageBitmap? = runCatching {
        PetAssetCache::class.java.classLoader.getResourceAsStream(resourcePath)
            ?.use { it.readBytes() }
            ?.decodeToImageBitmap()
    }.getOrNull()
}

private fun formatPomodoroTime(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return "%02d:%02d".format(safe / 60, safe % 60)
}

/**
 * 意栖 Windows 2.5D 透明悬浮桌宠窗：
 * - 无任务栏占位、无焦点抢占；
 * - 支持 2.5D 鼠标透视跟随、呼吸、漫步、Q 弹摸头/戳戳、拖拽磁吸任务栏与右键菜单；
 * - 顶部支持自定义提醒 / 意栖待办习惯联动气泡 / 番茄专注胶囊。
 */
@Composable
fun DesktopPetWindow(dark: Boolean) {
    if (!DesktopPetController.isPetWindowVisible()) return

    val scale = DesktopPetController.petScale.value
    val winW = DesktopPetController.windowWidthPx()
    val winH = DesktopPetController.windowHeightPx()
    val winX = DesktopPetController.windowX.value
    val winY = DesktopPetController.windowY.value

    val dialogState = rememberDialogState(
        width = winW.dp,
        height = winH.dp,
        position = WindowPosition(winX.dp, winY.dp),
    )

    LaunchedEffect(winW, winH) {
        dialogState.size = androidx.compose.ui.unit.DpSize(winW.dp, winH.dp)
    }

    SwingDialog(
        onCloseRequest = { DesktopPetController.setEnabled(false) },
        state = dialogState,
        title = "意栖桌宠",
        decoration = WindowDecoration.Undecorated(),
        transparent = true,
        resizable = false,
        focusable = false,
        init = {
            it.type = AwtWindow.Type.UTILITY
            it.isAlwaysOnTop = true
        },
    ) {
        LaunchedEffect(window) {
            runCatching {
                window.isAlwaysOnTop = true
            }
            // 句柄要等 AWT peer 真正创建；首次可能还是 0，重试几次
            repeat(20) {
                if (DesktopPetController.attachPetWindow(window)) return@LaunchedEffect
                delay(50)
            }
        }
        DisposableEffect(window) {
            onDispose {
                DesktopPetController.detachPetWindow()
                DesktopPetController.setPointerOverPet(false)
            }
        }
        LaunchedEffect(winX, winY) {
            if (window.x != winX || window.y != winY) {
                window.setLocation(winX, winY)
            }
        }

        MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
            PetStageContent(
                dark = dark,
                scale = scale,
                winW = winW,
                winH = winH,
                awtWindow = window,
            )
        }
    }
}

@Composable
private fun PetStageContent(
    dark: Boolean,
    scale: Float,
    winW: Int,
    winH: Int,
    awtWindow: AwtWindow,
) {
    val ch = DesktopPetController.character.value
    val behavior = DesktopPetController.behavior.value
    val facingLeft = DesktopPetController.facingLeft.value
    val bubbleText = DesktopPetController.bubbleText.value
    val activeAlert = DesktopPetController.activeAlert.value
    val pomodoro = DesktopPetController.pomodoro.value
    val autoRoam = DesktopPetController.autoRoam.value

    val spritePackVersion = DesktopPetController.spritePackVersion.value
    val sprite = remember(ch) { PetAssetCache.spriteOf(ch) }
    val activeClip = remember(ch, behavior, spritePackVersion) {
        PetAssetCache.packOf(ch).resolve(behavior)
    }
    val interactionSource = remember { MutableInteractionSource() }
    val stageHovered by interactionSource.collectIsHoveredAsState()

    // 立绘 alpha 掩码：决定透明留白是否放行鼠标（3D 模式下由渲染器写入）
    val render3dOn = DesktopPetController.render3d.value
    LaunchedEffect(ch, spritePackVersion, sprite, render3dOn) {
        if (!render3dOn) PetHitMask.buildFromBitmap(sprite)
    }
    // 指针进入桌宠后整窗保持可点，直到指针离开（否则下巴上方的工具栏还没点到就穿透了）
    LaunchedEffect(stageHovered) {
        DesktopPetController.setPointerOverPet(stageHovered)
    }
    DisposableEffect(Unit) {
        onDispose { DesktopPetController.setPointerOverPet(false) }
    }

    var contextMenuOpen by remember { mutableStateOf(false) }
    var contextMenuOffset by remember { mutableStateOf(DpOffset(80.dp, 120.dp)) }

    var hoverNormX by remember { mutableFloatStateOf(0f) }
    var hoverNormY by remember { mutableFloatStateOf(0f) }
    var tiltX by remember { mutableFloatStateOf(0f) }
    var tiltY by remember { mutableFloatStateOf(0f) }
    var flingTiltShown by remember { mutableFloatStateOf(0f) }

    var animTime by remember { mutableFloatStateOf(0f) }
    var behaviorStartTime by remember { mutableFloatStateOf(0f) }
    val dynamic = Pal.dynamicMotion

    LaunchedEffect(behavior) {
        behaviorStartTime = animTime
    }

    DisposableEffect(Unit) {
        onDispose { Pet3dRenderer.setPaused(true) }
    }

    LaunchedEffect(dynamic, behavior, stageHovered, activeAlert != null, bubbleText != null, render3dOn) {
        if (!dynamic) {
            Pet3dRenderer.setPaused(true)
            animTime = 0f
            behaviorStartTime = 0f
            tiltX = 0f
            tiltY = 0f
            flingTiltShown = 0f
            return@LaunchedEffect
        }
        val startNanos = withFrameNanos { it }
        var lastLookNanos = 0L
        var lastCursor: Pair<Int, Int>? = null
        var lastPetX = DesktopPetController.windowX.value
        val isIdleQuiet = !render3dOn &&
            !stageHovered &&
            (behavior == PetBehaviorState.IDLE || behavior == PetBehaviorState.SIT || behavior == PetBehaviorState.SLEEP) &&
            abs(DesktopPetController.flingTilt.value) < 0.05f &&
            activeAlert == null
        while (true) {
            if (isIdleQuiet) {
                // 空闲静止态降频至 ~12 FPS，显著降低透明分层窗持续重绘的 CPU 占用
                kotlinx.coroutines.delay(80L)
            }
            val now = withFrameNanos { it }
            animTime = ((now - startNanos) / 1_000_000_000.0).toFloat()

            // 全局视线：鼠标移动时才更新朝向（静止时跳过 State 写入避免多余重绘）
            val lookIntervalNanos = if (isIdleQuiet) 120_000_000L else 33_000_000L
            if (!stageHovered && now - lastLookNanos > lookIntervalNanos) {
                lastLookNanos = now
                DesktopPetWin32.cursorScreenPoint()?.let { cursor ->
                    if (cursor != lastCursor) {
                        lastCursor = cursor
                        val look = PetPointerMath.normalizedLook(
                            cursorX = cursor.first.toDouble(),
                            cursorY = cursor.second.toDouble(),
                            centerX = DesktopPetController.windowX.value + DesktopPetController.windowWidthPx() / 2.0,
                            centerY = DesktopPetController.windowY.value + DesktopPetController.windowHeightPx() * 0.62,
                            radius = 420.0 * scale,
                        )
                        if (abs(look.first - hoverNormX) > 0.01f) hoverNormX = look.first
                        if (abs(look.second - hoverNormY) > 0.01f) hoverNormY = look.second
                    }
                }
            }

            val nextTiltY = tiltY + (hoverNormX * 11f - tiltY) * 0.16f
            val nextTiltX = tiltX + (-hoverNormY * 8f - tiltX) * 0.16f
            val nextFling = flingTiltShown + (DesktopPetController.flingTilt.value - flingTiltShown) * 0.22f
            if (abs(nextTiltY - tiltY) > 0.02f) tiltY = nextTiltY
            if (abs(nextTiltX - tiltX) > 0.02f) tiltX = nextTiltX
            if (abs(nextFling - flingTiltShown) > 0.02f) flingTiltShown = nextFling
            if (DesktopPetController.render3d.value) {
                Pet3dRenderer.setPaused(!DesktopPetController.enabled.value || !Pal.dynamicMotion)
                Pet3dRenderer.setLook(hoverNormX, hoverNormY)
                Pet3dRenderer.setBehavior(DesktopPetController.behavior.value)
                val wx = DesktopPetController.windowX.value
                Pet3dRenderer.setMotion((wx - lastPetX) * 30f)
                lastPetX = wx
            } else {
                Pet3dRenderer.setPaused(true)
            }
        }
    }

    // Drag & pointer state
    var dragStartCursor by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var dragStartWin by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var isDraggingNow by remember { mutableStateOf(false) }
    var dragSlopCrossed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            if (isDraggingNow && dragSlopCrossed) {
                DesktopPetController.finishDragAndSnap(DesktopPetController.windowX.value, DesktopPetController.windowY.value)
            }
        }
    }
    var headHoverTicks by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current

    val t = animTime
    val actionT = (t - behaviorStartTime).coerceAtLeast(0f)
    var bodyScaleX = 1f
    var bodyScaleY = 1f
    var bodyOffsetYDp = 0f
    var bodyRotZ = 0f
    var actionRotY = 0f

    if (dynamic) {
        when (behavior) {
            PetBehaviorState.IDLE -> {
                val breath = sin(t * 2.5f) * 0.042f
                bodyScaleY = 1f + breath
                bodyScaleX = 1f - breath * 0.52f
                bodyRotZ = sin(t * 1.3f) * 2.2f
            }
            PetBehaviorState.FOCUS -> {
                val breath = sin(t * 2.3f) * 0.03f
                bodyScaleY = 1f + breath
                bodyScaleX = 1f - breath * 0.45f
            }
            PetBehaviorState.THINKING -> {
                val breath = sin(t * 2.0f) * 0.032f
                bodyScaleY = 1f + breath
                bodyScaleX = 1f - breath * 0.45f
                bodyRotZ = -4.5f + sin(t * 2.0f) * 2.2f
            }
            PetBehaviorState.SPEAKING -> {
                val talk = abs(sin(t * 11f))
                bodyOffsetYDp = -talk * 9f
                bodyScaleY = 0.96f + talk * 0.07f
                bodyScaleX = 1.03f - talk * 0.04f
                bodyRotZ = sin(t * 7.5f) * 3.5f
            }
            PetBehaviorState.WALK -> {
                val stride = abs(sin(t * 10.5f))
                bodyOffsetYDp = -stride * 16f
                bodyScaleY = 0.92f + stride * 0.13f
                bodyScaleX = 1.06f - stride * 0.08f
                bodyRotZ = sin(t * 10.5f) * 7.5f
                actionRotY = sin(t * 10.5f) * 8f
            }
            PetBehaviorState.HOP -> {
                val jumpCycle = abs(sin(actionT * 5.6f))
                bodyOffsetYDp = -jumpCycle * 26f
                bodyScaleY = 0.89f + jumpCycle * 0.17f
                bodyScaleX = 1.09f - jumpCycle * 0.12f
                bodyRotZ = sin(actionT * 5.6f) * 6f
            }
            PetBehaviorState.LOOK_AROUND -> {
                val look = sin(actionT * 3.0f)
                bodyRotZ = look * 8.5f
                actionRotY = look * 22f
                bodyScaleY = 1f + sin(t * 3.0f) * 0.025f
            }
            PetBehaviorState.SPIN -> {
                val p = (actionT / 1.15f).coerceIn(0f, 1f)
                val eased = (1f - kotlin.math.cos(p * PI.toFloat())) * 0.5f
                actionRotY = eased * 360f
                bodyOffsetYDp = -sin(p * PI.toFloat()) * 18f
                bodyScaleY = 1f + sin(p * PI.toFloat()) * 0.06f
            }
            PetBehaviorState.STRETCH -> {
                val p = (actionT / 2.2f).coerceIn(0f, 1f)
                val stretchCurve = sin(p * PI.toFloat())
                bodyScaleY = 1f + stretchCurve * 0.13f
                bodyScaleX = 1f - stretchCurve * 0.08f
                bodyRotZ = sin(actionT * 6f) * 3.5f * stretchCurve
            }
            PetBehaviorState.PET -> {
                val squish = sin(t * 11f) * 0.075f
                bodyScaleY = 0.91f + squish
                bodyScaleX = 1.08f - squish * 0.5f
                bodyRotZ = sin(t * 6.5f) * 4f
            }
            PetBehaviorState.POKE -> {
                val hop = sin((actionT / 0.55f).coerceIn(0f, 1f) * PI.toFloat()) * 14f
                val wobble = sin(actionT * 24f) * 0.09f
                bodyOffsetYDp = -hop
                bodyScaleY = 1f - abs(wobble) * 0.5f
                bodyScaleX = 1f + abs(wobble) * 0.45f
                bodyRotZ = wobble * 80f
            }
            PetBehaviorState.DRAG -> {
                bodyOffsetYDp = -14f
                bodyScaleY = 1.06f
                bodyScaleX = 0.95f
                bodyRotZ = sin(t * 12f) * 6.5f
            }
            PetBehaviorState.HAPPY, PetBehaviorState.REMIND -> {
                val bounce = abs(sin(t * 8.0f))
                bodyOffsetYDp = -bounce * 22f
                bodyScaleY = 0.94f + bounce * 0.11f
                bodyScaleX = 1.04f - bounce * 0.06f
                bodyRotZ = sin(t * 8.0f) * 5f
            }
            PetBehaviorState.SLEEP -> {
                val slow = sin(t * 1.6f) * 0.035f
                bodyScaleY = 0.91f + slow
                bodyScaleX = 1.05f - slow * 0.4f
                bodyRotZ = 4.5f
            }
            PetBehaviorState.SIT -> {
                // 坐在窗口沿上：呼吸更轻，身体轻轻左右晃，像腿在晃
                val breath = sin(t * 1.9f) * 0.022f
                bodyScaleY = 1f + breath
                bodyScaleX = 1f - breath * 0.45f
                bodyRotZ = sin(t * 0.95f) * 1.8f
            }
        }
    }

    val spriteSize = (DesktopPetController.PET_SPRITE_SIZE_DP * scale).dp
    val spriteAreaDp =
        (DesktopPetController.PET_SPRITE_SIZE_DP + DesktopPetController.PET_SPRITE_BOTTOM_PADDING_DP) * scale
    val bubbleHeadroomDp = (winH - spriteAreaDp).coerceAtLeast(0f)
    val showToolbar = stageHovered || contextMenuOpen

    Box(
        modifier = Modifier
            .fillMaxSize()
            .hoverable(interactionSource),
    ) {
        // 1. Speech / Reminder Bubble (top)
        if (bubbleText != null || activeAlert != null) {
            PetSpeechBubble(
                text = bubbleText.orEmpty(),
                alert = activeAlert,
                dark = dark,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 4.dp, start = 8.dp, end = 8.dp),
            )
        } else if (pomodoro.status != PomodoroStatus.IDLE) {
            // Pomodoro compact floating capsule
            Surface(
                shape = RoundedCornerShape(50),
                color = (if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else Color.White).copy(alpha = 0.94f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = (bubbleHeadroomDp - 44f).coerceAtLeast(4f).dp)
                    .clickable { DesktopPetController.openPanel(PetPanelTab.POMODORO) },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (pomodoro.mode == PomodoroMode.FOCUS) MaterialTheme.colorScheme.primary
                                else Color(0xFF4CAF7D),
                            ),
                    )
                    Text(
                        formatPomodoroTime(pomodoro.remainingSeconds),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    IconButton(
                        onClick = {
                            if (pomodoro.status == PomodoroStatus.RUNNING) DesktopPetController.pausePomodoro()
                            else DesktopPetController.startPomodoro()
                        },
                        modifier = Modifier.size(18.dp),
                    ) {
                        Text(
                            if (pomodoro.status == PomodoroStatus.RUNNING) "⏸" else "▶",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        // 2. Sleep "Zzz..." badge
        if (behavior == PetBehaviorState.SLEEP) {
            val floatY = if (dynamic) (-sin(t * 2.2f) * 4f).roundToInt() else 0
            Text(
                "Zzz...",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(ch.themeHex),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 26.dp, bottom = 74.dp)
                    .offset { IntOffset(0, floatY) },
            )
        }

        // 3. Figurine 2.5D Sprite + Contact Shadow + Floating Hearts
        Box(
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = (DesktopPetController.PET_SPRITE_BOTTOM_PADDING_DP * scale).dp)
                .size(spriteSize)
                .pointerInput(winW, winH) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pos = ev.changes.firstOrNull()?.position
                            if (pos != null && size.width > 0 && size.height > 0) {
                                hoverNormX = ((pos.x / size.width) - 0.5f) * 2f
                                hoverNormY = ((pos.y / size.height) - 0.5f) * 2f
                            }
                            when (ev.type) {
                                PointerEventType.Move -> {
                                    if (pos != null && !isDraggingNow && pos.y < size.height * 0.45f) {
                                        headHoverTicks += 1
                                        if (headHoverTicks % 14 == 0) {
                                            DesktopPetController.triggerPet()
                                        }
                                    }
                                    if (isDraggingNow) {
                                        val startCur = dragStartCursor
                                        val startWin = dragStartWin
                                        val cur = DesktopPetWin32.cursorScreenPoint()
                                        if (startCur != null && startWin != null && cur != null) {
                                            val dx = cur.first - startCur.first
                                            val dy = cur.second - startCur.second
                                            if (!dragSlopCrossed && abs(dx) + abs(dy) >= 6) {
                                                dragSlopCrossed = true
                                                DesktopPetController.startDragging()
                                            }
                                            if (dragSlopCrossed) {
                                                DesktopPetController.updateDragPosition(startWin.first + dx, startWin.second + dy)
                                            }
                                        }
                                    }
                                }
                                PointerEventType.Press -> {
                                    if (ev.buttons.isSecondaryPressed) {
                                        if (pos != null) {
                                            contextMenuOffset = with(density) {
                                                DpOffset(pos.x.toDp(), pos.y.toDp() - 40.dp)
                                            }
                                        }
                                        contextMenuOpen = true
                                    } else {
                                        dragStartCursor = DesktopPetWin32.cursorScreenPoint()
                                        dragStartWin = awtWindow.x to awtWindow.y
                                        isDraggingNow = true
                                        dragSlopCrossed = false
                                    }
                                }
                                PointerEventType.Release -> {
                                    if (isDraggingNow) {
                                        val wasDrag = dragSlopCrossed
                                        isDraggingNow = false
                                        dragSlopCrossed = false
                                        val startCur = dragStartCursor
                                        val startWin = dragStartWin
                                        val endCur = DesktopPetWin32.cursorScreenPoint()
                                        dragStartCursor = null
                                        dragStartWin = null
                                        if (!wasDrag) {
                                            DesktopPetController.triggerPoke()
                                        } else if (startWin != null && startCur != null && endCur != null) {
                                            val fx = startWin.first + (endCur.first - startCur.first)
                                            val fy = startWin.second + (endCur.second - startCur.second)
                                            DesktopPetController.endDragWithFling(fx, fy)
                                        } else {
                                            DesktopPetController.finishDragAndSnap(awtWindow.x, awtWindow.y)
                                        }
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                },
        ) {
            val isMultiFrame = activeClip != null && activeClip.frameCount > 1
            val isSmoothVideoClip = activeClip != null && activeClip.frameCount >= 8
            val clipScaleX = if (isMultiFrame) 1f else bodyScaleX
            val clipScaleY = if (isMultiFrame) 1f else bodyScaleY
            val clipOffsetYDp = when {
                activeClip == null -> bodyOffsetYDp
                isSmoothVideoClip -> if (behavior == PetBehaviorState.DRAG) -10f else 0f
                isMultiFrame -> when (behavior) {
                    PetBehaviorState.WALK -> if (dynamic) -abs(sin(t * 10.5f)) * 5f else 0f
                    PetBehaviorState.DRAG -> -10f
                    else -> 0f
                }
                else -> bodyOffsetYDp
            }
            val clipRotZ = if (isMultiFrame) {
                if (dynamic && behavior == PetBehaviorState.DRAG) sin(t * 12f) * 5f else 0f
            } else bodyRotZ
            val clipActionRotY = if (isSmoothVideoClip && behavior == PetBehaviorState.WALK) 0f else actionRotY
            val effectiveOffsetYDp = if (activeClip != null) clipOffsetYDp else bodyOffsetYDp

            // Ground contact shadow
            val shadowScale = (1f + effectiveOffsetYDp / 40f).coerceIn(0.65f, 1.05f)
            Canvas(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .size(width = spriteSize * 0.56f * shadowScale, height = (14f * scale).dp),
            ) {
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x45281C14), Color.Transparent),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = size.width / 2f,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(size.width, size.height),
                )
            }

            // Thinking badge ("思考中...")
            if (behavior == PetBehaviorState.THINKING) {
                val dots = ".".repeat(((t * 2.2f).toInt() % 3) + 1)
                Surface(
                    shape = RoundedCornerShape(50),
                    color = (if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else Color.White).copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, Color(ch.themeHex).copy(alpha = 0.5f)),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 6.dp),
                ) {
                    Text(
                        "思考中$dots",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(ch.themeHex),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            // Speaking sound-wave bars
            if (dynamic && behavior == PetBehaviorState.SPEAKING) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val baseColor = Color(ch.themeHex)
                    for (i in 0..2) {
                        val barH = (6f + abs(sin(t * 11f + i * 1.1f)) * 11f) * density.density
                        val bx = size.width * 0.84f + i * 5f * density.density
                        val by = size.height * 0.24f - barH / 2f
                        drawRoundRect(
                            color = baseColor.copy(alpha = 0.85f),
                            topLeft = Offset(bx, by),
                            size = Size(3f * density.density, barH),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f, 2f),
                        )
                    }
                }
            }

            val pet3dFrame = Pet3dRenderer.latest()
            if (pet3dFrame != null) {
                Image(
                    bitmap = pet3dFrame,
                    contentDescription = "3D 桌宠（实验）",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = (4f * scale).dp),
                )
            } else if (activeClip != null) {
                val frameIdx = activeClip.frameIndexAt(actionT)
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = (4f * scale).dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 1.0f)
                            val dirSign = if (facingLeft) -1f else 1f
                            scaleX = clipScaleX * dirSign
                            scaleY = clipScaleY
                            translationY = clipOffsetYDp * density.density
                            rotationZ = clipRotZ + flingTiltShown
                            rotationX = tiltX
                            rotationY = (tiltY + clipActionRotY) * dirSign
                            cameraDistance = 12f * density.density
                        },
                ) {
                    val dstW = size.width.roundToInt().coerceAtLeast(1)
                    val dstH = size.height.roundToInt().coerceAtLeast(1)
                    val sheet = activeClip.sheet
                    if (sheet != null) {
                        drawImage(
                            image = sheet,
                            srcOffset = IntOffset(frameIdx * activeClip.frameWidth, 0),
                            srcSize = IntSize(activeClip.frameWidth, activeClip.frameHeight),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(dstW, dstH),
                        )
                    } else if (frameIdx in activeClip.frames.indices) {
                        val bmp = activeClip.frames[frameIdx]
                        drawImage(
                            image = bmp,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(bmp.width, bmp.height),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(dstW, dstH),
                        )
                    }
                }
            } else if (sprite != null) {
                Image(
                    bitmap = sprite,
                    contentDescription = ch.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = (4f * scale).dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 1.0f)
                            val dirSign = if (facingLeft) -1f else 1f
                            scaleX = bodyScaleX * dirSign
                            scaleY = bodyScaleY
                            translationY = bodyOffsetYDp * density.density
                            rotationZ = bodyRotZ + flingTiltShown
                            rotationX = tiltX
                            rotationY = (tiltY + actionRotY) * dirSign
                            cameraDistance = 12f * density.density
                        },
                )
            }

            // Walk dust puffs near feet
            if (dynamic && behavior == PetBehaviorState.WALK) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val trailSign = if (facingLeft) 1f else -1f
                    for (i in 0..2) {
                        val phase = ((t * 2.1f + i * 0.33f) % 1f)
                        val px = size.width * 0.5f + trailSign * (14f + phase * 34f) * density.density
                        val py = size.height - (8f + phase * 14f) * density.density
                        val alpha = (1f - phase) * 0.55f
                        drawCircle(
                            color = Color.White.copy(alpha = alpha),
                            radius = (5.5f - phase * 2.5f) * density.density,
                            center = Offset(px, py),
                        )
                    }
                }
            }

            // Landing dust ring：抛掷落地时脚下扩散一圈
            val landingAgeMs = System.currentTimeMillis() - DesktopPetController.landingPulse.value
            if (dynamic && landingAgeMs in 0L..420L) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val phase = (landingAgeMs / 420f).coerceIn(0f, 1f)
                    val alpha = (1f - phase) * 0.45f
                    val r = (10f + phase * 26f) * density.density
                    drawOval(
                        color = Color.White.copy(alpha = alpha),
                        topLeft = Offset(size.width / 2f - r, size.height - r * 0.55f),
                        size = Size(r * 2f, r * 0.55f),
                    )
                }
            }

            // Golden sparkles for HOP / SPIN / STRETCH
            if (dynamic && (behavior == PetBehaviorState.HOP || behavior == PetBehaviorState.SPIN || behavior == PetBehaviorState.STRETCH)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    for (i in 0..3) {
                        val phase = ((t * 1.4f + i * 0.25f) % 1f)
                        val cx = size.width * (0.22f + i * 0.19f) + sin((t * 4f + i).toDouble()).toFloat() * 7f
                        val cy = size.height * (0.42f - phase * 0.28f)
                        val alpha = (1f - phase).coerceIn(0f, 1f)
                        val r = (4.5f - phase * 1.5f) * density.density
                        drawCircle(
                            color = Color(0xFFFFD55A).copy(alpha = alpha),
                            radius = r,
                            center = Offset(cx, cy),
                        )
                    }
                }
            }

            // Floating hearts when petting or happy
            if (dynamic && (behavior == PetBehaviorState.PET || behavior == PetBehaviorState.HAPPY)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    for (i in 0..2) {
                        val phase = ((t * 1.15f + i * 0.33f) % 1f)
                        val cx = size.width * (0.28f + i * 0.22f) + sin((t * 3f + i).toDouble()).toFloat() * 6f
                        val cy = size.height * (0.34f - phase * 0.26f)
                        val alpha = (1f - phase).coerceIn(0f, 1f)
                        val r = (5.5f - phase * 1.8f) * density.density
                        drawCircle(
                            color = Color(0xFFFF7CA3).copy(alpha = alpha),
                            radius = r,
                            center = Offset(cx - r * 0.45f, cy),
                        )
                        drawCircle(
                            color = Color(0xFFFF7CA3).copy(alpha = alpha),
                            radius = r,
                            center = Offset(cx + r * 0.45f, cy),
                        )
                        drawCircle(
                            color = Color(0xFFFF7CA3).copy(alpha = alpha),
                            radius = r * 1.1f,
                            center = Offset(cx, cy + r * 0.45f),
                        )
                    }
                }
            }

            // Right-click context menu
            DesktopContextMenu(
                expanded = contextMenuOpen,
                offset = contextMenuOffset,
                onDismissRequest = { contextMenuOpen = false },
            ) {
                DesktopMenuItem(label = "打开伴生面板", icon = Icons.Filled.Notifications) {
                    contextMenuOpen = false
                    DesktopPetController.openPanel()
                }
                DesktopMenuItem(label = "快速记想法", icon = IcIdea) {
                    contextMenuOpen = false
                    DesktopApp.openQuickCapture()
                }
                DesktopMenuItem(label = "打开意栖主窗", icon = IcToday) {
                    contextMenuOpen = false
                    DesktopApp.showWindow()
                }
                DesktopMenuDivider()
                PetCharacter.entries.forEach { item ->
                    val active = item == ch
                    DesktopMenuItem(
                        label = "${if (active) "✓ " else ""}${item.displayName} · ${item.subtitle}",
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    ) {
                        contextMenuOpen = false
                        DesktopPetController.selectCharacter(item)
                    }
                }
                DesktopMenuDivider()
                DesktopMenuItem(label = "走一走（任务栏散步）", icon = Icons.Filled.PlayArrow) {
                    contextMenuOpen = false
                    DesktopPetController.triggerWalkNow()
                }
                if (DesktopPetController.seated.value) {
                    DesktopMenuItem(label = "站起来") {
                        contextMenuOpen = false
                        DesktopPetController.leaveSeat()
                    }
                }
                DesktopMenuItem(
                    label = if (DesktopPetController.sitOnWindows.value) "✓ 坐在窗口边缘" else "坐在窗口边缘",
                ) {
                    contextMenuOpen = false
                    DesktopPetController.toggleSitOnWindows()
                }
                DesktopMenuItem(
                    label = if (DesktopPetController.render3d.value) {
                        "✓ 3D 角色（VRM）· ${Pet3dRenderer.fps.value}fps"
                    } else {
                        "3D 角色（VRM）"
                    },
                ) {
                    contextMenuOpen = false
                    DesktopPetController.toggle3d()
                }
                DesktopMenuItem(label = "导入 VRM 模型…") {
                    contextMenuOpen = false
                    DesktopPetController.importVrmModel()
                }
                DesktopMenuItem(label = "做个小动作", icon = Icons.Filled.Refresh) {
                    contextMenuOpen = false
                    DesktopPetController.triggerRandomPlayfulAction(withStretchBubble = false)
                }
                DesktopMenuItem(
                    label = if (autoRoam) "关闭自动漫步" else "开启自动漫步",
                ) {
                    contextMenuOpen = false
                    DesktopPetController.toggleAutoRoam()
                }
                DesktopMenuItem(label = "归位屏幕右下角") {
                    contextMenuOpen = false
                    DesktopPetController.resetToBottomRight()
                }
                DesktopMenuItem(label = "隐藏桌宠", color = Pal.dangerColor(dark)) {
                    contextMenuOpen = false
                    DesktopPetController.setEnabled(false)
                }
            }
        }

        // 4. Bottom hover action capsule
        if (showToolbar) {
            Surface(
                shape = RoundedCornerShape(50),
                color = (if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else Color.White).copy(alpha = 0.94f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    PetToolbarIcon("提醒", Icons.Filled.Notifications) {
                        DesktopPetController.togglePanel(PetPanelTab.REMINDER)
                    }
                    PetToolbarIcon("今日", IcToday) {
                        DesktopPetController.togglePanel(PetPanelTab.TODAY)
                    }
                    PetToolbarIcon("专注", Icons.Filled.Star) {
                        DesktopPetController.togglePanel(PetPanelTab.POMODORO)
                    }
                    PetToolbarIcon("角色", Icons.Filled.Face) {
                        DesktopPetController.togglePanel(PetPanelTab.CHARACTER)
                    }
                    PetToolbarIcon("速记", IcIdea) {
                        DesktopApp.openQuickCapture()
                    }
                    PetToolbarIcon("摸摸", Icons.Filled.Favorite, tint = Color(0xFFE8648D)) {
                        DesktopPetController.triggerPet()
                    }
                    PetToolbarIcon("走走", Icons.Filled.PlayArrow) {
                        DesktopPetController.triggerWalkNow()
                    }
                }
            }
        }
    }
}

@Composable
private fun PetToolbarIcon(
    tip: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    DesktopTooltip(tip) {
        IconButton(onClick = onClick, modifier = Modifier.size(24.dp)) {
            Icon(icon, tip, modifier = Modifier.size(13.5.dp), tint = tint)
        }
    }
}

@Composable
private fun PetSpeechBubble(
    text: String,
    alert: PetBubbleAlert?,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = (if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else Color.White).copy(alpha = 0.96f),
        border = BorderStroke(
            1.dp,
            if (alert != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f),
        ),
        shadowElevation = 8.dp,
        modifier = modifier.widthIn(min = 120.dp, max = 244.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
        ) {
            Text(
                text = text,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = if (alert != null) FontWeight.SemiBold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            when (alert) {
                is PetBubbleAlert.Custom -> {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { DesktopPetController.dismissActiveBubbleAlert() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Text("好的", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { DesktopPetController.snoozeCustomReminder(alert.reminderId, 5) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Text("5分钟后", fontSize = 11.sp)
                        }
                    }
                }
                is PetBubbleAlert.Yiqi -> {
                    Spacer(Modifier.height(6.dp))
                    val a = alert.alert
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when {
                            a.isSummary || a.isTest -> {
                                Button(
                                    onClick = { DesktopApp.dismissYiqiAlertFromPet() },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Text("知道了", fontSize = 11.sp)
                                }
                            }
                            a.isHabit -> {
                                Button(
                                    onClick = { DesktopApp.checkInHabitFromPet(a) },
                                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Text("打卡 +1", fontSize = 11.sp)
                                }
                                TextButton(
                                    onClick = { DesktopApp.dismissYiqiAlertFromPet() },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Text("知道了", fontSize = 11.sp)
                                }
                            }
                            else -> {
                                Button(
                                    onClick = { DesktopApp.completeYiqiAlertFromPet(a) },
                                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Text("完成", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { DesktopApp.snoozeYiqiAlertFromPet(a, 5) },
                                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Text("5分钟", fontSize = 11.sp)
                                }
                                TextButton(
                                    onClick = { DesktopApp.dismissYiqiAlertFromPet() },
                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Text("关闭", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
                is PetBubbleAlert.Pomodoro -> {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { DesktopPetController.startPomodoro() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Text(if (alert.finishedFocus) "开始休息" else "开始专注", fontSize = 11.sp)
                        }
                        TextButton(
                            onClick = { DesktopPetController.dismissActiveBubbleAlert() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Text("好的", fontSize = 11.sp)
                        }
                    }
                }
                is PetBubbleAlert.AiResult -> {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${alert.source} · ${alert.title}",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (alert.isError) Pal.dangerColor(dark) else MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (alert.fullText.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        Toolkit.getDefaultToolkit().systemClipboard
                                            .setContents(StringSelection(alert.fullText), null)
                                    }
                                    DesktopPetController.dismissActiveBubbleAlert()
                                    DesktopPetController.showBubble("已复制完整回答 ✓", 2000L)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(24.dp),
                            ) {
                                Text("复制全文", fontSize = 11.sp)
                            }
                        }
                        Button(
                            onClick = { DesktopPetController.dismissActiveBubbleAlert() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Text("知道了", fontSize = 11.sp)
                        }
                    }
                }
                null -> Unit
            }
        }
    }
}
