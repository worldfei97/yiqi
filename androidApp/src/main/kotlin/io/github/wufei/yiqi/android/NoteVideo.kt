package io.github.wufei.yiqi.android

import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
internal fun NoteVideoViewer(file: File, onClose: () -> Unit) {
    var loading by remember(file) { mutableStateOf(true) }
    var failed by remember(file) { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "关闭视频", tint = Color.White) }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = { context ->
                        FrameLayout(context).apply {
                            val video = VideoView(context)
                            val controls = MediaController(context)
                            tag = controls
                            addView(video, FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                Gravity.CENTER,
                            ))
                            video.setMediaController(controls)
                            video.setOnPreparedListener {
                                loading = false
                                controls.show()
                            }
                            video.setOnErrorListener { _, _, _ ->
                                loading = false
                                failed = true
                                true
                            }
                            video.setVideoPath(file.absolutePath)
                            video.start()
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { frame ->
                        (frame.tag as MediaController).hide()
                        (frame.getChildAt(0) as VideoView).stopPlayback()
                    },
                )
                if (loading) CircularProgressIndicator(color = Color.White)
                if (failed) Text("无法播放视频", color = Color.White)
            }
        }
    }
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
