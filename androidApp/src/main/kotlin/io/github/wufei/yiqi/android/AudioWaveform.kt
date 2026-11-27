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
import java.io.RandomAccessFile
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

private const val WAVEFORM_BARS = 48
private const val CODEC_WAIT_US = 10_000L
private data class WaveformKey(val path: String, val modified: Long, val size: Long)
private val waveforms = LruCache<WaveformKey, List<Float>>(96)
private val waveformDispatcher = Dispatchers.IO.limitedParallelism(2)

/** 从附件解码波形（支持 `.m4a` 及跨平台 `.wav` PCM 录音），导入或升级前录下的语音也能显示。 */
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
    decodeWavWaveform(file, checkCancellation)?.let { return it }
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

internal data class WavHeaderInfo(
    val audioFormat: Int,
    val channels: Int,
    val sampleRate: Int,
    val byteRate: Int,
    val blockAlign: Int,
    val bitsPerSample: Int,
    val dataOffset: Long,
    val dataSize: Long,
)

/**
 * 解析 RIFF/WAVE 文件头并定位 `fmt ` 与 `data` 子块（兼容 LIST/INFO/JUNK/fact 等扩展块及奇数字节填充）。
 * 若文件非 RIFF/WAVE 返回 `null`；若头损坏返回不完整或空数据信息。
 */
internal fun parseWavHeader(file: File): WavHeaderInfo? {
    if (!file.isFile || file.length() < 12L) return null
    RandomAccessFile(file, "r").use { raf ->
        val riff = ByteArray(12)
        if (raf.read(riff) != 12) return null
        if (riff[0] != 'R'.code.toByte() || riff[1] != 'I'.code.toByte() ||
            riff[2] != 'F'.code.toByte() || riff[3] != 'F'.code.toByte() ||
            riff[8] != 'W'.code.toByte() || riff[9] != 'A'.code.toByte() ||
            riff[10] != 'V'.code.toByte() || riff[11] != 'E'.code.toByte()
        ) {
            return null
        }

        val fileLen = raf.length()
        var audioFormat = 0
        var channels = 0
        var sampleRate = 0
        var byteRate = 0
        var blockAlign = 0
        var bitsPerSample = 0
        var hasFmt = false
        var dataOffset = -1L
        var dataSize = 0L

        val chunkHeader = ByteArray(8)
        while (raf.filePointer + 8 <= fileLen) {
            if (raf.read(chunkHeader) != 8) break
            val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
            val rawSize = readUInt32LE(chunkHeader, 4)
            val payloadStart = raf.filePointer
            val available = (fileLen - payloadStart).coerceAtLeast(0L)
            val clampedSize = minOf(rawSize, available)

            when (id) {
                "fmt " -> {
                    if (clampedSize >= 16L) {
                        val fmtBytes = ByteArray(minOf(clampedSize.toInt(), 64))
                        raf.readFully(fmtBytes)
                        var fmtCode = readUInt16LE(fmtBytes, 0)
                        channels = readUInt16LE(fmtBytes, 2)
                        sampleRate = readUInt32LE(fmtBytes, 4).toInt()
                        byteRate = readUInt32LE(fmtBytes, 8).toInt()
                        blockAlign = readUInt16LE(fmtBytes, 12)
                        bitsPerSample = readUInt16LE(fmtBytes, 14)
                        if (fmtCode == 0xFFFE && fmtBytes.size >= 26) {
                            fmtCode = readUInt16LE(fmtBytes, 24)
                        }
                        audioFormat = fmtCode
                        hasFmt = true
                    }
                }
                "data" -> {
                    dataOffset = payloadStart
                    dataSize = clampedSize
                    if (hasFmt) break
                }
            }
            val paddedSize = if ((rawSize and 1L) != 0L) rawSize + 1L else rawSize
            val nextPos = payloadStart + paddedSize
            if (nextPos <= payloadStart || nextPos > fileLen) break
            raf.seek(nextPos)
        }

        if (!hasFmt || dataOffset < 0L) {
            return WavHeaderInfo(0, 0, 0, 0, 0, 0, -1L, 0L)
        }
        return WavHeaderInfo(audioFormat, channels, sampleRate, byteRate, blockAlign, bitsPerSample, dataOffset, dataSize)
    }
}

/**
 * 确定性 RIFF/WAVE PCM 波形解码器（供 Android 端跨平台播放 Windows `.wav` 录音）：
 * - 非 RIFF/WAVE 返回 `null`，交给 `MediaExtractor`；
 * - 支持 PCM 8/16/24/32-bit 与 IEEE Float 32-bit，1..8 声道，输出 48 根归一化峰值柱。
 */
internal fun decodeWavWaveform(file: File, checkCancellation: () -> Unit = {}): List<Float>? {
    val info = parseWavHeader(file) ?: return null
    if (info.dataOffset < 0L || info.dataSize <= 0L) return emptyList()
    if (info.channels !in 1..8 || info.sampleRate <= 0 || info.blockAlign <= 0) return emptyList()
    val validFormat = when (info.audioFormat) {
        1 -> info.bitsPerSample in listOf(8, 16, 24, 32)
        3 -> info.bitsPerSample == 32
        else -> false
    }
    if (!validFormat) return emptyList()
    val bytesPerSample = info.bitsPerSample / 8
    if (info.blockAlign < info.channels * bytesPerSample) return emptyList()

    val totalFrames = info.dataSize / info.blockAlign
    if (totalFrames <= 0L) return emptyList()

    val peaks = FloatArray(WAVEFORM_BARS)
    val framesPerBuf = (8192 / info.blockAlign).coerceAtLeast(1)
    val buf = ByteArray(framesPerBuf * info.blockAlign)
    var remaining = totalFrames * info.blockAlign
    var frameIndex = 0L

    RandomAccessFile(file, "r").use { raf ->
        raf.seek(info.dataOffset)
        while (remaining > 0L) {
            checkCancellation()
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = raf.read(buf, 0, toRead)
            if (read <= 0) break
            val framesInBuf = read / info.blockAlign
            for (f in 0 until framesInBuf) {
                val bar = ((frameIndex * WAVEFORM_BARS) / totalFrames).toInt().coerceIn(peaks.indices)
                val frameBase = f * info.blockAlign
                for (ch in 0 until info.channels) {
                    val sampleOff = frameBase + ch * bytesPerSample
                    val amp = when {
                        info.audioFormat == 3 && info.bitsPerSample == 32 -> {
                            val bits = readInt32LE(buf, sampleOff)
                            abs(Float.fromBits(bits)).coerceIn(0f, 1f)
                        }
                        info.bitsPerSample == 8 -> {
                            abs((buf[sampleOff].toInt() and 0xFF) - 128) / 128f
                        }
                        info.bitsPerSample == 16 -> {
                            val lo = buf[sampleOff].toInt() and 0xFF
                            val hi = buf[sampleOff + 1].toInt()
                            val s = (hi shl 8) or lo
                            abs(s) / 32768f
                        }
                        info.bitsPerSample == 24 -> {
                            val b0 = buf[sampleOff].toInt() and 0xFF
                            val b1 = buf[sampleOff + 1].toInt() and 0xFF
                            val b2 = buf[sampleOff + 2].toInt()
                            val s = (b2 shl 16) or (b1 shl 8) or b0
                            abs(s) / 8388608f
                        }
                        info.bitsPerSample == 32 -> {
                            val s = readInt32LE(buf, sampleOff)
                            abs(s.toDouble() / 2147483648.0).toFloat()
                        }
                        else -> 0f
                    }
                    if (amp > peaks[bar]) peaks[bar] = amp
                }
                frameIndex++
            }
            remaining -= framesInBuf.toLong() * info.blockAlign
            if (framesInBuf == 0) break
        }
    }

    if (frameIndex == 0L) return emptyList()
    val scale = peaks.max().coerceAtLeast(0.025f)
    return peaks.map { sqrt(it / scale) }
}

private fun readUInt16LE(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

private fun readUInt32LE(b: ByteArray, off: Int): Long =
    (b[off].toLong() and 0xFFL) or
        ((b[off + 1].toLong() and 0xFFL) shl 8) or
        ((b[off + 2].toLong() and 0xFFL) shl 16) or
        ((b[off + 3].toLong() and 0xFFL) shl 24)

private fun readInt32LE(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xFF) or
        ((b[off + 1].toInt() and 0xFF) shl 8) or
        ((b[off + 2].toInt() and 0xFF) shl 16) or
        (b[off + 3].toInt() shl 24)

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
