package io.github.wufei.yiqi.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private const val MAX_THUMBNAILS = 5
internal const val THUMBNAIL_SIZE = 480
private const val PREVIEW_SIZE = 2048

@Composable
internal fun NoteImageThumbnails(files: List<File>, onOpen: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (files.isEmpty()) return
    val visible = files.take(MAX_THUMBNAILS)
    val columns = when (visible.size) {
        1 -> 1
        2, 4 -> 2
        else -> 3
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        visible.chunked(columns).forEachIndexed { row, images ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                images.forEachIndexed { column, file ->
                    val index = row * columns + column
                    key(file, index) {
                        val bitmap by noteImage(file, THUMBNAIL_SIZE)
                        val label = "查看第 ${index + 1} 张图片"
                        Box(
                            Modifier.weight(1f).height(if (visible.size == 1) 144.dp else 88.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable(role = Role.Button) { onOpen(index) },
                            contentAlignment = Alignment.Center,
                        ) {
                            val image = bitmap?.getOrNull()
                            if (image == null) {
                                Icon(IcImage, label, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                Image(image, label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                            if (index == MAX_THUMBNAILS - 1 && files.size > MAX_THUMBNAILS) {
                                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.48f)),
                                    contentAlignment = Alignment.Center) {
                                    Text("+${files.size - MAX_THUMBNAILS}", color = Color.White, style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NoteImageViewer(files: List<File>, initialImage: Int, onDelete: (Int) -> Unit, onClose: () -> Unit) {
    if (files.isEmpty()) return
    val pager = rememberPagerState(initialPage = initialImage.coerceIn(files.indices)) { files.size }
    val current = pager.currentPage.coerceIn(files.indices)
    var pendingDelete by remember { mutableStateOf<Int?>(null) }
    var zoomed by remember { mutableStateOf(false) }
    LaunchedEffect(current) { zoomed = false }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogSystemBars(darkBackground = true)
        Column(Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, "关闭图片", tint = Color.White)
                }
                Text("${current + 1} / ${files.size}", color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp))
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { pendingDelete = current }) {
                    Icon(Icons.Filled.Delete, "删除图片", tint = Color.White)
                }
            }
            HorizontalPager(state = pager, userScrollEnabled = !zoomed, modifier = Modifier.fillMaxWidth().weight(1f)) { index ->
                val file = files[index]
                key(file) {
                    val result by noteImage(file, PREVIEW_SIZE)
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val image = result?.getOrNull()
                        when {
                            image != null -> ZoomableNoteImage(image, "第 ${index + 1} 张图片") { isZoomed ->
                                if (index == current) zoomed = isZoomed
                            }
                            result == null -> CircularProgressIndicator(color = Color.White)
                            else -> Text("无法读取图片", color = Color.White)
                        }
                    }
                }
            }
        }
    }
    pendingDelete?.let { index ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这张图片？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    if (index in files.indices) onDelete(index)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ZoomableNoteImage(image: ImageBitmap, description: String, onZoomChange: (Boolean) -> Unit = {}) {
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        onZoomChange(scale > 1.01f)
        val fit = minOf(viewport.width.toFloat() / image.width, viewport.height.toFloat() / image.height)
        val maxX = ((image.width * fit * scale - viewport.width) / 2f).coerceAtLeast(0f)
        val maxY = ((image.height * fit * scale - viewport.height) / 2f).coerceAtLeast(0f)
        val moved = offset + pan
        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
    }
    Box(
        Modifier.fillMaxSize()
            .clipToBounds()
            .onSizeChanged { viewport = it; offset = Offset.Zero }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    scale = if (scale > 1f) 1f else 2f
                    offset = Offset.Zero
                    onZoomChange(scale > 1.01f)
                })
            }
            .transformable(transform, canPan = { scale > 1f }),
    ) {
        Image(
            image,
            description,
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }.semantics { stateDescription = "${(scale * 100).roundToInt()}%" },
            contentScale = ContentScale.Fit,
        )
    }
}

private data class ThumbnailKey(val file: File, val modified: Long, val length: Long)

private val thumbnails = object : LruCache<ThumbnailKey, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: ThumbnailKey, value: Bitmap) = value.byteCount
}

@Composable
internal fun noteImage(file: File, limit: Int): State<Result<ImageBitmap>?> =
    produceState<Result<ImageBitmap>?>(null, file, limit) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bitmap = if (limit == THUMBNAIL_SIZE) {
                    val key = ThumbnailKey(file, file.lastModified(), file.length())
                    thumbnails.get(key) ?: decodeImage(file, limit).also { thumbnails.put(key, it) }
                } else {
                    decodeImage(file, limit)
                }
                bitmap.asImageBitmap()
            }
        }
    }

private fun decodeImage(file: File, limit: Int): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            val scale = limit.toFloat() / maxOf(width, height)
            if (scale < 1f) {
                decoder.setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
            }
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val largestSide = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (largestSide / sample > limit) sample *= 2
    val decoded = requireNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }))
    return rotateForExif(file, decoded)
}

/** Android 8.x 的 BitmapFactory 不读取 EXIF 方向，竖拍图会横置；这里手动旋转。 */
@Suppress("DEPRECATION")
private fun rotateForExif(file: File, bitmap: Bitmap): Bitmap {
    val orientation = runCatching {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return bitmap
    }
    val rotated = runCatching {
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }.getOrNull()
    if (rotated == null || rotated === bitmap) return bitmap
    bitmap.recycle()
    return rotated
}
