package io.github.wufei.yiqi.android

import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun NoteVideoPoster(file: File, count: Int, onPlay: () -> Unit, modifier: Modifier = Modifier) {
    val preview by produceState<VideoPreview?>(null, file) {
        value = null
        value = loadVideoPreview(file)
    }
    Box(
        modifier.fillMaxWidth().height(136.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onPlay),
        contentAlignment = Alignment.Center,
    ) {
        preview?.image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Icon(
            Icons.Filled.PlayArrow, "播放视频",
            Modifier.size(42.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(24.dp)).padding(7.dp),
            tint = Color.White,
        )
        val duration = preview?.durationMs ?: 0L
        if (duration > 0) {
            val seconds = duration / 1000
            Text(
                "%d:%02d".format(seconds / 60, seconds % 60),
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        if (count > 1) {
            Text(
                "+${count - 1}", modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
internal fun NoteVideoViewer(file: File, onDelete: (() -> Unit)? = null, onClose: () -> Unit) {
    var loading by remember(file) { mutableStateOf(true) }
    var failed by remember(file) { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf(false) }
    var videoView by remember(file) { mutableStateOf<VideoView?>(null) }
    var playing by remember(file) { mutableStateOf(false) }
    var durationMs by remember(file) { mutableStateOf(0) }
    var positionMs by remember(file) { mutableStateOf(0) }
    var scrubbing by remember(file) { mutableStateOf(false) }

    // 切到后台时暂停视频，避免声音在后台继续播放。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                videoView?.let { view ->
                    if (view.isPlaying) {
                        view.pause()
                        playing = false
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(playing, videoView, scrubbing) {
        while (playing && !scrubbing) {
            positionMs = videoView?.currentPosition ?: positionMs
            delay(200)
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogSystemBars(darkBackground = true)
        BackHandler(onBack = onClose)
        Column(Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "关闭视频", tint = Color.White) }
                Spacer(Modifier.weight(1f))
                if (onDelete != null) {
                    IconButton(onClick = { pendingDelete = true }) {
                        Icon(Icons.Filled.Delete, "删除视频", tint = Color.White)
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth().weight(1f).clickable(enabled = !loading && !failed) {
                    val v = videoView ?: return@clickable
                    if (playing) {
                        v.pause()
                        playing = false
                    } else {
                        v.start()
                        playing = true
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                AndroidView(
                    factory = { context ->
                        FrameLayout(context).apply {
                            val video = VideoView(context)
                            videoView = video
                            addView(video, FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                Gravity.CENTER,
                            ))
                            video.setOnPreparedListener {
                                loading = false
                                durationMs = video.duration.coerceAtLeast(0)
                                video.start()
                                playing = true
                            }
                            video.setOnCompletionListener {
                                playing = false
                                positionMs = durationMs
                            }
                            video.setOnErrorListener { _, _, _ ->
                                loading = false
                                playing = false
                                failed = true
                                true
                            }
                            video.setVideoPath(file.absolutePath)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { frame ->
                        (frame.getChildAt(0) as VideoView).stopPlayback()
                    },
                )
                if (loading) CircularProgressIndicator(color = Color.White)
                if (failed) Text("无法播放视频", color = Color.White)
            }
            if (!failed) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    IconButton(
                        enabled = !loading,
                        onClick = {
                            val v = videoView ?: return@IconButton
                            if (playing) {
                                v.pause()
                                playing = false
                            } else {
                                v.start()
                                playing = true
                            }
                        },
                    ) {
                        if (playing) {
                            Row {
                                Spacer(Modifier.size(3.5.dp, 15.dp).background(Color.White))
                                Spacer(Modifier.size(4.dp, 15.dp))
                                Spacer(Modifier.size(3.5.dp, 15.dp).background(Color.White))
                            }
                        } else {
                            Icon(Icons.Filled.PlayArrow, "播放", Modifier.size(26.dp), tint = Color.White)
                        }
                    }
                    Text(formatVideoTime(positionMs), color = Color.White, fontSize = 12.sp)
                    Slider(
                        value = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                        onValueChange = { ratio ->
                            scrubbing = true
                            positionMs = (ratio * durationMs).toInt()
                        },
                        onValueChangeFinished = {
                            videoView?.seekTo(positionMs)
                            scrubbing = false
                        },
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                        ),
                    )
                    Text(formatVideoTime(durationMs), color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
    if (pendingDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = false },
            title = { Text("删除这个视频？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = false
                    onDelete()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = false }) { Text("取消") } },
        )
    }
}

private fun formatVideoTime(ms: Int): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

private data class VideoPreview(val image: ImageBitmap?, val durationMs: Long)
private data class VideoKey(val file: File, val updated: Long, val length: Long)
private val videoPreviews = LruCache<VideoKey, VideoPreview>(24)
@OptIn(ExperimentalCoroutinesApi::class)
private val videoPreviewDispatcher = Dispatchers.IO.limitedParallelism(2)

private suspend fun loadVideoPreview(file: File): VideoPreview = withContext(videoPreviewDispatcher) {
    val key = VideoKey(file, file.lastModified(), file.length())
    videoPreviews.get(key)?.let { return@withContext it }
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val frame = runCatching {
            if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 360)
            } else {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(file.absolutePath, MediaStore.Video.Thumbnails.MINI_KIND)
            }
        }.getOrNull()
        VideoPreview(frame?.asImageBitmap(), duration).also { videoPreviews.put(key, it) }
    } catch (_: IllegalArgumentException) {
        VideoPreview(null, 0L)
    } catch (_: RuntimeException) {
        VideoPreview(null, 0L)
    } finally {
        retriever.release()
    }
}
