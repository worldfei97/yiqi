package io.github.wufei.yiqi.android

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

private const val WAVEFORM_BARS = 48
private const val CODEC_WAIT_US = 10_000L
private data class WaveformKey(val path: String, val modified: Long, val size: Long)
private val waveforms = LruCache<WaveformKey, List<Float>>(96)
private val waveformDispatcher = Dispatchers.IO.limitedParallelism(2)

/** 从附件解码波形，导入或升级前录下的语音也能显示。 */
internal suspend fun readAudioWaveform(file: File, durationMs: Long): List<Float> = withContext(waveformDispatcher) {
    val key = WaveformKey(file.absolutePath, file.lastModified(), file.length())
    if (key.size == 0L) return@withContext emptyList()
    waveforms.get(key)?.let { return@withContext it }
    val samples = try {
        decodeWaveform(file, durationMs) { ensureActive() }
    } catch (_: IOException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    } catch (_: IllegalStateException) {
        emptyList()
    }
    if (samples.isNotEmpty()) waveforms.put(key, samples)
    samples
}

private fun decodeWaveform(file: File, durationMs: Long, checkCancellation: () -> Unit): List<Float> {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return emptyList()
        extractor.selectTrack(track)
        val startUs = extractor.sampleTime.coerceAtLeast(0L)
        val format = extractor.getTrackFormat(track)
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION)
            else durationMs * 1_000
        if (durationUs <= 0) return emptyList()
        format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME) ?: return emptyList())
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val peaks = FloatArray(WAVEFORM_BARS)
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var idlePolls = 0
            var decoded = false
            while (idlePolls < 200) {
                checkCancellation()
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(CODEC_WAIT_US)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index) ?: return emptyList()
                        buffer.clear()
                        val size = extractor.readSampleData(buffer, 0)
                        inputEnded = size < 0
                        val flags = if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                        codec.queueInputBuffer(index, 0, size.coerceAtLeast(0), if (inputEnded) 0 else extractor.sampleTime, flags)
                        if (!inputEnded) extractor.advance()
                    }
                }
                val index = codec.dequeueOutputBuffer(info, CODEC_WAIT_US)
                idlePolls = if (index == MediaCodec.INFO_TRY_AGAIN_LATER) idlePolls + 1 else 0
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val output = codec.outputFormat
                    if (output.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        output.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
                    ) return emptyList()
                    sampleRate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                if (index < 0) continue
                if (info.size > 0 && sampleRate > 0 && channels > 0 &&
                    info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                ) {
                    val buffer = codec.getOutputBuffer(index) ?: return emptyList()
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val samples = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                    for (frame in 0 until samples.remaining() / channels) {
                        val positionUs = info.presentationTimeUs - startUs + frame * 1_000_000L / sampleRate
                        val bar = (positionUs.toDouble() * WAVEFORM_BARS / durationUs).toInt().coerceIn(peaks.indices)
                        for (channel in 0 until channels) {
                            peaks[bar] = maxOf(peaks[bar], abs(samples.get().toInt()) / 32768f)
                        }
                    }
                    decoded = true
                }
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            val scale = peaks.max().coerceAtLeast(0.025f)
            return if (decoded) peaks.map { sqrt(it / scale) } else emptyList()
        } finally {
            codec.release()
        }
    } finally {
        extractor.release()
    }
}

/** 波形条：progress 传 0..1 时已播放部分用 playedColor 高亮，<0 时单色。 */
@Composable
internal fun Waveform(
    samples: List<Float>,
    color: Color,
    modifier: Modifier = Modifier,
    playedColor: Color = color,
    progress: Float = -1f,
) {
    Canvas(modifier) {
        if (samples.isEmpty()) return@Canvas
        val step = size.width / samples.size
        val stroke = (step * 0.52f).coerceAtMost(3f)
        samples.forEachIndexed { i, amplitude ->
            val height = (size.height - stroke) * amplitude.coerceIn(0.07f, 1f)
            val x = (i + 0.5f) * step
            val played = progress >= 0f && (i + 0.5f) / samples.size <= progress
            drawLine(
                if (played) playedColor else color,
                Offset(x, (size.height - height) / 2f), Offset(x, (size.height + height) / 2f),
                strokeWidth = stroke, cap = StrokeCap.Round,
            )
        }
    }
}
