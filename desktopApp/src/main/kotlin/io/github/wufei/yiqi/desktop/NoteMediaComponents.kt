package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.db.Attachments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 记事/想法统一多媒体呈现区块：
 * 按「图片画廊（后台异步解码缓存）→ 视频封面卡片（Windows 原生真实首帧）→ 文档/音频卡片」三层清晰排版。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NoteMediaBlock(
    attachments: List<Attachments>,
    compact: Boolean = false,
    onRemove: ((Attachments) -> Unit)? = null,
    onDeleteInViewer: ((Attachments) -> Unit)? = onRemove,
    onImageClick: ((Attachments) -> Unit)? = null,
) {
    if (attachments.isEmpty()) return
    val images = remember(attachments) { attachments.filter { it.mime.startsWith("image/") } }
    val videos = remember(attachments) { attachments.filter { it.mime.startsWith("video/") } }
    val audios = remember(attachments) { attachments.filter { it.mime.startsWith("audio/") } }
    val others = remember(attachments) {
        attachments.filter {
            !it.mime.startsWith("image/") && !it.mime.startsWith("video/") && !it.mime.startsWith("audio/")
        }
    }
    var viewerIndex by remember(attachments) { mutableStateOf<Int?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        // 1. 图片画廊
        if (images.isNotEmpty()) {
            if (compact && images.size == 1) {
                val att = images[0]
                ImageThumbTile(
                    att = att,
                    modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().height(176.dp),
                    onClick = { if (onImageClick != null) onImageClick(att) else viewerIndex = 0 },
                    onRemove = onRemove?.let { { it(att) } },
                )
            } else if (!compact && images.size == 1 && onImageClick != null) {
                val att = images[0]
                ImageThumbTile(
                    att = att,
                    modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(min = 120.dp, max = 300.dp),
                    contentScale = ContentScale.Fit,
                    onClick = { onImageClick(att) },
                    onRemove = onRemove?.let { { it(att) } },
                )
            } else {
                val maxShow = if (compact) 4 else images.size
                val shown = images.take(maxShow)
                val overflow = images.size - shown.size
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    shown.forEachIndexed { idx, att ->
                        val isLastOverflow = overflow > 0 && idx == shown.lastIndex
                        ImageThumbTile(
                            att = att,
                            modifier = Modifier.size(width = if (compact) 118.dp else 108.dp, height = if (compact) 86.dp else 82.dp),
                            overflowCount = if (isLastOverflow) overflow else 0,
                            onClick = { if (onImageClick != null) onImageClick(att) else viewerIndex = idx },
                            onRemove = onRemove?.let { { it(att) } },
                        )
                    }
                }
            }
        }

        // 2. 视频封面画廊（通过 Windows Shell 提取真实首帧缩略图）
        if (videos.isNotEmpty()) {
            val maxVid = if (compact) 2 else videos.size
            val shownVids = videos.take(maxVid)
            val extraVids = videos.size - shownVids.size
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                shownVids.forEachIndexed { idx, att ->
                    VideoPosterCard(
                        att = att,
                        extraBadge = if (extraVids > 0 && idx == shownVids.lastIndex) extraVids else 0,
                        onPlay = { DesktopApp.openMediaFile(att.path) },
                        onReveal = { WindowsMedia.revealInExplorer(att.path) },
                        onRemove = onRemove?.let { { it(att) } },
                    )
                }
            }
        }

        // 3. 音频交互式波形播放行（支持 .wav 与 .m4a/.mp3）
        if (audios.isNotEmpty()) {
            val maxAudios = if (compact) 3 else audios.size
            val shownAudios = audios.take(maxAudios)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                shownAudios.forEach { att ->
                    AudioPlaybackRow(
                        att = att,
                        onReveal = { WindowsMedia.revealInExplorer(att.path) },
                        onRemove = onRemove?.let { {
                            DesktopAudioPlayer.stopIfMatches(DesktopApp.mediaDir.resolve(att.path))
                            it(att)
                        } },
                    )
                }
                if (audios.size > maxAudios) {
                    Text(
                        "还有 ${audios.size - maxAudios} 条录音，点击打开查看全部",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }

        // 4. 遗留通用文档附件卡片（只读兜底）
        if (others.isNotEmpty()) {
            val maxFiles = if (compact) 3 else others.size
            val shownFiles = others.take(maxFiles)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                shownFiles.forEach { att ->
                    FileAttachmentRow(
                        att = att,
                        onOpen = { DesktopApp.openMediaFile(att.path) },
                        onReveal = { WindowsMedia.revealInExplorer(att.path) },
                        onRemove = onRemove?.let { { it(att) } },
                    )
                }
                if (others.size > maxFiles) {
                    Text(
                        "还有 ${others.size - maxFiles} 个文件附件，点击编辑查看全部",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }

    // 多图灯箱预览弹窗
    val currentIdx = viewerIndex
    if (onImageClick == null && currentIdx != null && images.isNotEmpty()) {
        MultiImageLightbox(
            images = images,
            currentIndex = currentIdx.coerceIn(0, images.lastIndex),
            onIndexChange = { viewerIndex = it },
            onDelete = onDeleteInViewer?.let { del ->
                { att ->
                    del(att)
                    if (images.size <= 1) viewerIndex = null
                    else viewerIndex = currentIdx.coerceAtMost(images.size - 2)
                }
            },
            onClose = { viewerIndex = null },
        )
    }
}

@Composable
private fun ImageThumbTile(
    att: Attachments,
    modifier: Modifier,
    overflowCount: Int = 0,
    contentScale: ContentScale = ContentScale.Crop,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val file = remember(att.path) { DesktopApp.mediaDir.resolve(att.path) }
    val dataVersion = DesktopApp.dataVersion.value
    var bmp by remember(att.path) { mutableStateOf<ImageBitmap?>(null) }
    var loadDone by remember(att.path) { mutableStateOf(false) }
    LaunchedEffect(att.path, dataVersion) {
        if (bmp != null) return@LaunchedEffect
        loadDone = false
        bmp = WindowsMedia.loadImageThumb(file, maxDim = 720)
        loadDone = true
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!,
                contentDescription = att.path,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                if (!loadDone) "加载中…" else att.path.substringAfterLast('/'),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(8.dp),
            )
        }
        if (overflowCount > 0) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.48f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("+$overflowCount", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        if (onRemove != null) {
            RemoveCornerBadge(
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                onClick = onRemove,
            )
        }
    }
}

/** 16:9 视频封面卡片：异步加载 Windows Shell 真实视频首帧 + 中央磨砂播放钮 + 底部文件名与大小。 */
@Composable
private fun VideoPosterCard(
    att: Attachments,
    extraBadge: Int = 0,
    onPlay: () -> Unit,
    onReveal: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val file = remember(att.path) { DesktopApp.mediaDir.resolve(att.path) }
    val dataVersion = DesktopApp.dataVersion.value
    var thumb by remember(att.path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(att.path, dataVersion) {
        if (thumb != null) return@LaunchedEffect
        thumb = WindowsMedia.loadThumbnail(file, width = 440, height = 248)
    }
    val fileName = remember(att.path) { att.path.substringAfterLast('/').substringAfterLast('\\') }
    val sizeText = remember(att.size, att.path) {
        val bytes = if (att.size > 0L) att.size else file.takeIf { it.isFile }?.length() ?: 0L
        WindowsMedia.formatFileSize(bytes)
    }

    Box(
        modifier = Modifier
            .size(width = 236.dp, height = 132.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.linearGradient(listOf(Color(0xFF1F2430), Color(0xFF2D3648)))
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .clickable(onClick = onPlay),
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb!!,
                contentDescription = fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                if (sizeText.isNotEmpty()) "视频 · $sizeText" else "视频",
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
            )
            if (extraBadge > 0) {
                Text("  +$extraBadge", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF2C94C))
            }
        }

        Box(
            modifier = Modifier.align(Alignment.Center)
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.52f))
                .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.PlayArrow, "播放视频", modifier = Modifier.size(26.dp), tint = Color.White)
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                .padding(start = 10.dp, end = 6.dp, top = 14.dp, bottom = 6.dp),
        ) {
            Text(
                fileName,
                fontSize = 12.sp,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "定位",
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onReveal)
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }

        if (onRemove != null) {
            RemoveCornerBadge(
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                onClick = onRemove,
            )
        }
    }
}

/** 48 条音频波形视图：progress 传 0..1 时已播放部分用 playedColor 高亮，<0 时单色。 */
@Composable
fun DesktopWaveform(
    samples: List<Float>,
    color: Color,
    modifier: Modifier = Modifier,
    playedColor: Color = color,
    progress: Float = -1f,
) {
    Canvas(modifier) {
        if (samples.isEmpty()) return@Canvas
        val step = size.width / samples.size
        val stroke = (step * 0.52f).coerceAtMost(3.2f)
        samples.forEachIndexed { i, amplitude ->
            val height = (size.height - stroke) * amplitude.coerceIn(0.07f, 1f)
            val x = (i + 0.5f) * step
            val played = progress >= 0f && (i + 0.5f) / samples.size <= progress
            drawLine(
                if (played) playedColor else color,
                Offset(x, (size.height - height) / 2f),
                Offset(x, (size.height + height) / 2f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** 录音进行中的实时声波横幅（含计时器、48 条实时声波与完成/取消按钮）。 */
@Composable
fun NoteRecordingBanner(
    recorder: WindowsAudioRecorder,
    onStopAndAttach: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
            .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
        Spacer(Modifier.width(8.dp))
        Text(
            "正在录音  ${WindowsAudio.formatAudioTime(recorder.elapsedMs)}",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onErrorContainer,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(12.dp))
        DesktopWaveform(
            samples = recorder.waveSamples,
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
            modifier = Modifier.weight(1f).height(24.dp),
        )
        Spacer(Modifier.width(10.dp))
        TextButton(
            onClick = onCancel,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            modifier = Modifier.height(30.dp),
        ) {
            Text("取消", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(4.dp))
        Button(
            onClick = onStopAndAttach,
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            modifier = Modifier.height(30.dp),
        ) {
            Text("完成", fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
    }
}

/** 音频附件应用内播放行：播放/暂停钮 + 可点击跳转 48 条波形 + mm:ss 时长 + 定位 + 删除。 */
@Composable
private fun AudioPlaybackRow(
    att: Attachments,
    onReveal: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val file = remember(att.path) { DesktopApp.mediaDir.resolve(att.path) }
    val fileName = remember(att.path) { att.path.substringAfterLast('/').substringAfterLast('\\') }
    val dataVersion = DesktopApp.dataVersion.value
    var waveform by remember(att.path) { mutableStateOf<List<Float>>(emptyList()) }
    var probedDurationMs by remember(att.path, att.duration) { mutableLongStateOf(att.duration) }
    var dragPreviewProgress by remember(att.path) { mutableStateOf<Float?>(null) }
    LaunchedEffect(att.path, dataVersion) {
        if (waveform.isNotEmpty() && probedDurationMs > 0L) return@LaunchedEffect
        if (waveform.isEmpty()) waveform = WindowsAudio.readAudioWaveform(file, att.duration)
        if (probedDurationMs <= 0L) {
            probedDurationMs = withContext(Dispatchers.IO) { WindowsAudio.probeDurationMs(file) }
        }
    }

    val isActive = DesktopAudioPlayer.activePath == file.absolutePath
    val isPlaying = isActive && DesktopAudioPlayer.playing
    val totalMs = if (isActive && DesktopAudioPlayer.durationMs > 0L) DesktopAudioPlayer.durationMs else probedDurationMs
    val progress = if (isActive) DesktopAudioPlayer.progress else -1f
    val timeLabel = if (isActive && totalMs > 0L) {
        "${WindowsAudio.formatAudioTime(DesktopAudioPlayer.positionMs)} / ${WindowsAudio.formatAudioTime(totalMs)}"
    } else if (totalMs > 0L) {
        WindowsAudio.formatAudioTime(totalMs)
    } else {
        "--:--"
    }

    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                1.dp,
                if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            DesktopTooltip(if (isPlaying) "暂停录音" else "播放录音") {
            FilledIconButton(
                onClick = { DesktopAudioPlayer.toggle(file, totalMs) },
                modifier = Modifier.size(34.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                if (isPlaying) {
                    val iconTint = MaterialTheme.colorScheme.onPrimary
                    Canvas(Modifier.size(14.dp)) {
                        val barW = size.width * 0.28f
                        drawRect(iconTint, topLeft = Offset(size.width * 0.14f, 0f), size = androidx.compose.ui.geometry.Size(barW, size.height))
                        drawRect(iconTint, topLeft = Offset(size.width * 0.58f, 0f), size = androidx.compose.ui.geometry.Size(barW, size.height))
                    }
                } else {
                    Icon(Icons.Filled.PlayArrow, "播放录音", modifier = Modifier.size(18.dp))
                }
            }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val bars = waveform.ifEmpty { List(WindowsAudio.WAVEFORM_BARS) { 0.14f } }
                DesktopWaveform(
                    samples = bars,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.42f),
                    playedColor = MaterialTheme.colorScheme.primary,
                    progress = dragPreviewProgress ?: progress,
                    modifier = Modifier.fillMaxWidth().height(24.dp)
                        .pointerInput(att.path, totalMs) {
                            detectTapGestures { pos ->
                                val frac = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                DesktopAudioPlayer.seek(file, frac)
                            }
                        }
                        .pointerInput(att.path, totalMs) {
                            detectHorizontalDragGestures(
                                onDragStart = { pos ->
                                    dragPreviewProgress = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    dragPreviewProgress = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                },
                                onDragEnd = {
                                    val target = dragPreviewProgress
                                    dragPreviewProgress = null
                                    if (target != null) DesktopAudioPlayer.seek(file, target)
                                },
                                onDragCancel = { dragPreviewProgress = null },
                            )
                        },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        fileName,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        timeLabel,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            TextButton(
                onClick = onReveal,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.height(28.dp),
            ) { Text("定位", fontSize = 11.5.sp, maxLines = 1, softWrap = false) }
            if (onRemove != null) {
                DesktopTooltip("删除录音") {
                    IconButton(onClick = onRemove, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Filled.Close, "删除录音", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
        if (isActive && DesktopAudioPlayer.error.isNotBlank()) {
            Text(
                DesktopAudioPlayer.error,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp, start = 44.dp),
            )
        }
    }
}

/** 遗留通用文档附件横条：按扩展名着色徽标 + 文件名 + 大小 + 打开/定位/删除。 */
@Composable
private fun FileAttachmentRow(
    att: Attachments,
    onOpen: () -> Unit,
    onReveal: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val file = remember(att.path) { DesktopApp.mediaDir.resolve(att.path) }
    val fileName = remember(att.path) { att.path.substringAfterLast('/').substringAfterLast('\\') }
    val ext = remember(fileName) { fileName.substringAfterLast('.', "").uppercase().take(4).ifBlank { "FILE" } }
    val badgeColor = remember(ext, att.mime) {
        when {
            att.mime.startsWith("audio/") -> Color(0xFF2D9CDB)
            ext == "PDF" -> Color(0xFFE05246)
            ext in listOf("DOC", "DOCX", "RTF") -> Color(0xFF3B74E6)
            ext in listOf("XLS", "XLSX", "CSV") -> Color(0xFF2F9E66)
            ext in listOf("PPT", "PPTX") -> Color(0xFFE67E22)
            ext in listOf("ZIP", "RAR", "7Z", "TAR", "GZ") -> Color(0xFF8E54E9)
            else -> Color(0xFF6B7280)
        }
    }
    val meta = remember(att.size, att.duration, att.mime) {
        val bytes = if (att.size > 0L) att.size else file.takeIf { it.isFile }?.length() ?: 0L
        buildList {
            if (att.mime.startsWith("audio/") && att.duration > 0L) add("${att.duration / 1000}秒")
            val sz = WindowsMedia.formatFileSize(bytes)
            if (sz.isNotEmpty()) add(sz)
        }.joinToString(" · ")
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Box(
            modifier = Modifier.size(width = 40.dp, height = 34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(badgeColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(ext, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = badgeColor)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(fileName, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (meta.isNotEmpty()) {
                Text(meta, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
        TextButton(onClick = onOpen) { Text("打开", fontSize = 12.sp) }
        TextButton(onClick = onReveal) { Text("定位", fontSize = 12.sp) }
        if (onRemove != null) {
            DesktopTooltip("删除附件") {
                IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, "删除附件", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
private fun RemoveCornerBadge(modifier: Modifier, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(22.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(onClick = onClick),
    ) {
        Icon(Icons.Filled.Close, "删除附件", modifier = Modifier.size(13.dp), tint = Color.White)
    }
}

@Composable
fun MultiImageLightbox(
    images: List<Attachments>,
    currentIndex: Int,
    onIndexChange: (Int) -> Unit,
    onDelete: ((Attachments) -> Unit)?,
    onClose: () -> Unit,
) {
    val safeIndex = currentIndex.coerceIn(0, images.lastIndex)
    val currentAtt = images[safeIndex]
    val file = remember(currentAtt.path) { DesktopApp.mediaDir.resolve(currentAtt.path) }
    val dataVersion = DesktopApp.dataVersion.value
    var currentBmp by remember(currentAtt.path) { mutableStateOf<ImageBitmap?>(null) }
    var loaded by remember(currentAtt.path) { mutableStateOf(false) }
    LaunchedEffect(currentAtt.path, dataVersion) {
        if (currentBmp != null) return@LaunchedEffect
        loaded = false
        currentBmp = WindowsMedia.loadFullImage(file)
        loaded = true
    }
    val sizeText = remember(currentAtt.size, currentAtt.path) {
        val bytes = if (currentAtt.size > 0L) currentAtt.size else file.takeIf { it.isFile }?.length() ?: 0L
        WindowsMedia.formatFileSize(bytes)
    }

    val dark = Pal.isDark(MaterialTheme.colorScheme)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            val maxImageHeight = (maxHeight - 150.dp).coerceAtLeast(120.dp)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 8.dp,
            modifier = Modifier
                .widthIn(max = 780.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when (ev.key) {
                        Key.DirectionLeft -> {
                            if (safeIndex > 0) onIndexChange(safeIndex - 1)
                            true
                        }
                        Key.DirectionRight -> {
                            if (safeIndex < images.lastIndex) onIndexChange(safeIndex + 1)
                            true
                        }
                        Key.Escape -> {
                            onClose()
                            true
                        }
                        else -> false
                    }
                } else false
            },
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${safeIndex + 1} / ${images.size}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        currentAtt.path.substringAfterLast('/') + if (sizeText.isNotEmpty()) "  ($sizeText)" else "",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (images.size > 1) {
                        TextButton(enabled = safeIndex > 0, onClick = { onIndexChange(safeIndex - 1) }) { Text("‹ 上一张", maxLines = 1, softWrap = false) }
                        TextButton(enabled = safeIndex < images.lastIndex, onClick = { onIndexChange(safeIndex + 1) }) { Text("下一张 ›", maxLines = 1, softWrap = false) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (currentBmp != null) {
                    Image(
                        bitmap = currentBmp!!,
                        contentDescription = currentAtt.path,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = maxImageHeight).clip(RoundedCornerShape(12.dp)),
                    )
                } else {
                    Text(
                        if (!loaded) "正在加载图片…" else "无法读取图片文件",
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(40.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (onDelete != null) {
                        TextButton(onClick = { onDelete(currentAtt) }) { Text("删除图片", color = Pal.dangerColor(dark), maxLines = 1, softWrap = false) }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { WindowsMedia.revealInExplorer(currentAtt.path) }) { Text("定位文件", maxLines = 1, softWrap = false) }
                    TextButton(onClick = { DesktopApp.openMediaFile(currentAtt.path) }) { Text("系统程序打开", maxLines = 1, softWrap = false) }
                    TextButton(onClick = onClose) { Text("关闭", maxLines = 1, softWrap = false) }
                }
            }
        }
        }
    }
}
