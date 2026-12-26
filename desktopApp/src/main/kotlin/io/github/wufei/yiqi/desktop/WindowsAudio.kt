package io.github.wufei.yiqi.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

data class DecodedPcm(
    val sampleRate: Int,
    val channels: Int,
    val pcmBytes: ByteArray,
    val durationMs: Long,
)

data class RecordedAudioTake(
    val file: File,
    val relPath: String,
    val durationMs: Long,
    val size: Long,
    val sha256: String,
)

/**
 * Windows 原生音频工具：
 * 1. 纯 JVM RIFF `.wav` 读写与解码（+ `AudioSystem` 兜底）；
 * 2. JNA 调用 Windows Media Foundation（`mfplat.dll` / `mfreadwrite.dll`）解码 Android `.m4a`/`.mp3`/`.aac` 至 16-bit PCM；
 * 3. 与 Android `AudioWaveform.kt` 完全对齐的 48 条波形峰值 + 开方归一化提取与 96 项 LRU 缓存。
 */
object WindowsAudio {

    const val WAVEFORM_BARS = 48
    const val RECORD_SAMPLE_RATE = 16000
    const val RECORD_CHANNELS = 1
    const val RECORD_BITS = 16

    val RECORD_FORMAT = AudioFormat(
        AudioFormat.Encoding.PCM_SIGNED,
        RECORD_SAMPLE_RATE.toFloat(),
        RECORD_BITS,
        RECORD_CHANNELS,
        RECORD_CHANNELS * (RECORD_BITS / 8),
        RECORD_SAMPLE_RATE.toFloat(),
        false,
    )

    private val waveformCache: MutableMap<String, List<Float>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<Float>>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Float>>?): Boolean = size > 96
        },
    )

    private const val MF_VERSION = 0x00020070
    private const val MFSTARTUP_LITE = 1
    private const val MF_SOURCE_READER_ALL_STREAMS = -2
    private const val MF_SOURCE_READER_FIRST_AUDIO_STREAM = -3
    private const val MF_SOURCE_READER_MEDIASOURCE = -1
    private const val MF_SOURCE_READERF_ERROR = 0x1
    private const val MF_SOURCE_READERF_ENDOFSTREAM = 0x2
    private const val MF_SOURCE_READERF_CURRENTMEDIATYPECHANGED = 0x20
    private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
    private const val VT_UI8 = 21
    private const val MAX_DECODED_PCM_BYTES = 64 * 1024 * 1024

    private val MF_MT_MAJOR_TYPE = Guid.GUID("{48eba18e-f8c9-4687-bf11-0a74c9f96a8f}")
    private val MF_MT_SUBTYPE = Guid.GUID("{f7e34c9a-42e8-4714-b74b-cb29d72c35e5}")
    private val MFMediaType_Audio = Guid.GUID("{73647561-0000-0010-8000-00aa00389b71}")
    private val MFAudioFormat_PCM = Guid.GUID("{00000001-0000-0010-8000-00aa00389b71}")
    private val MF_MT_AUDIO_NUM_CHANNELS = Guid.GUID("{37e48bf5-645e-4c5b-89de-ada9e29b696a}")
    private val MF_MT_AUDIO_SAMPLES_PER_SECOND = Guid.GUID("{5faeeae7-0290-4c31-9e8a-c534f68d9dba}")
    private val MF_MT_AUDIO_BITS_PER_SAMPLE = Guid.GUID("{f2deb57f-40fa-4764-aa33-ed4f2d1ff669}")
    private val MF_PD_DURATION = Guid.GUID("{6c990d33-bb8e-477a-8598-0d5d96fcd88a}")

    private interface Mfplat : StdCallLibrary {
        fun MFStartup(version: Int, dwFlags: Int): WinNT.HRESULT
        fun MFShutdown(): WinNT.HRESULT
        fun MFCreateMediaType(ppMFType: PointerByReference): WinNT.HRESULT

        companion object {
            val INSTANCE: Mfplat by lazy {
                Native.load("mfplat", Mfplat::class.java, W32APIOptions.DEFAULT_OPTIONS)
            }
        }
    }

    private interface Mfreadwrite : StdCallLibrary {
        fun MFCreateSourceReaderFromURL(
            pwszURL: WString,
            pAttributes: Pointer?,
            ppSourceReader: PointerByReference,
        ): WinNT.HRESULT

        companion object {
            val INSTANCE: Mfreadwrite by lazy {
                Native.load("mfreadwrite", Mfreadwrite::class.java, W32APIOptions.DEFAULT_OPTIONS)
            }
        }
    }

    fun formatAudioTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
    }

    /**
     * 强提醒提示音：直接合成短促双音，不依赖 Windows 系统声音方案。
     * 系统关闭提示音或音频设备不可用时再退回 Toolkit.beep()。
     */
    fun playAlertTone() {
        var line: SourceDataLine? = null
        try {
            val sampleRate = 44_100
            val format = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
            val info = DataLine.Info(SourceDataLine::class.java, format)
            line = AudioSystem.getLine(info) as SourceDataLine
            line.open(format, 4096)
            line.start()
            val frames = sampleRate * 380 / 1000
            val buf = ByteArray(frames * 2)
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                val env = when {
                    i < 600 -> i / 600.0
                    i > frames - 1200 -> (frames - i) / 1200.0
                    else -> 1.0
                }.coerceIn(0.0, 1.0)
                val freq = if (i < frames / 2) 880.0 else 1174.66
                val sample = (sin(2.0 * PI * freq * t) * 0.24 * env * Short.MAX_VALUE).toInt()
                buf[i * 2] = (sample and 0xFF).toByte()
                buf[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
            }
            line.write(buf, 0, buf.size)
            line.drain()
        } catch (_: Throwable) {
            runCatching { java.awt.Toolkit.getDefaultToolkit().beep() }
        } finally {
            runCatching {
                line?.stop()
                line?.close()
            }
        }
    }

    /** 将 16-bit LE PCM 字节流封装为标准 44 字节 RIFF/WAVE 文件。 */
    fun writeWav(
        pcmBytes: ByteArray,
        sampleRate: Int = RECORD_SAMPLE_RATE,
        channels: Int = RECORD_CHANNELS,
        outFile: File,
    ) {
        outFile.parentFile?.mkdirs()
        FileOutputStream(outFile).use { out ->
            out.write(buildWavHeader(pcmBytes.size.toLong(), sampleRate, channels, 16))
            out.write(pcmBytes)
        }
    }

    /** 将已有裸 PCM 文件流式加上 RIFF/WAVE 头写入目标 `.wav` 文件。 */
    fun writeWavFromPcmFile(
        pcmFile: File,
        sampleRate: Int = RECORD_SAMPLE_RATE,
        channels: Int = RECORD_CHANNELS,
        outFile: File,
    ) {
        outFile.parentFile?.mkdirs()
        val dataSize = pcmFile.length().coerceAtLeast(0L)
        FileOutputStream(outFile).use { out ->
            out.write(buildWavHeader(dataSize, sampleRate, channels, 16))
            FileInputStream(pcmFile).use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
        }
    }

    private fun buildWavHeader(dataSize: Long, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate.toLong() * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val riffSize = (36L + dataSize).coerceAtMost(0xFFFFFFFFL)
        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put('R'.code.toByte()); bb.put('I'.code.toByte()); bb.put('F'.code.toByte()); bb.put('F'.code.toByte())
        bb.putInt(riffSize.toInt())
        bb.put('W'.code.toByte()); bb.put('A'.code.toByte()); bb.put('V'.code.toByte()); bb.put('E'.code.toByte())
        bb.put('f'.code.toByte()); bb.put('m'.code.toByte()); bb.put('t'.code.toByte()); bb.put(' '.code.toByte())
        bb.putInt(16)
        bb.putShort(1.toShort())
        bb.putShort(channels.toShort())
        bb.putInt(sampleRate)
        bb.putInt(byteRate.toInt())
        bb.putShort(blockAlign.toShort())
        bb.putShort(bitsPerSample.toShort())
        bb.put('d'.code.toByte()); bb.put('a'.code.toByte()); bb.put('t'.code.toByte()); bb.put('a'.code.toByte())
        bb.putInt(dataSize.coerceAtMost(0xFFFFFFFFL).toInt())
        return bb.array()
    }

    /** 探测音频时长（毫秒），`.wav` 走零内存 RIFF 解析，其余优先 Media Foundation 容器元数据（不解码），失败才回退全量解码。 */
    fun probeDurationMs(file: File): Long {
        if (!file.isFile || file.length() < 12L) return 0L
        if (file.extension.equals("wav", ignoreCase = true)) {
            probeWavHeader(file)?.let { return it.durationMs }
        }
        if (isWindows()) {
            probeMediaFoundationDurationMs(file).takeIf { it > 0L }?.let { return it }
        }
        return decodePcm(file)?.durationMs ?: 0L
    }

    /**
     * 轻量媒体时长探测：仅打开 Media Foundation 源并读取 MF_PD_DURATION，不解码任何采样，
     * 避免为拿时长把整段 `.m4a`/`.mp3` 额外全量解码一遍。
     */
    private fun probeMediaFoundationDurationMs(file: File): Long {
        val coHr = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED).toInt()
        val needCoUninit = (coHr == 0 || coHr == 1)
        if (coHr < 0 && coHr != RPC_E_CHANGED_MODE) return 0L
        var mfStarted = false
        var readerPtr: Pointer? = null
        try {
            val startupHr = Mfplat.INSTANCE.MFStartup(MF_VERSION, MFSTARTUP_LITE).toInt()
            if (startupHr < 0) return 0L
            mfStarted = true
            val readerRef = PointerByReference()
            if (Mfreadwrite.INSTANCE.MFCreateSourceReaderFromURL(WString(file.absolutePath), null, readerRef).toInt() < 0) return 0L
            readerPtr = readerRef.value ?: return 0L
            val propMem = Memory(24).apply { clear() }
            val durHr = invokeComInt(readerPtr, 12, MF_SOURCE_READER_MEDIASOURCE, MF_PD_DURATION.pointer, propMem)
            if (durHr >= 0 && (propMem.getShort(0).toInt() and 0xFFFF) == VT_UI8) {
                return (propMem.getLong(8) / 10_000L).coerceAtLeast(0L)
            }
            return 0L
        } catch (_: Throwable) {
            return 0L
        } finally {
            releaseCom(readerPtr)
            if (mfStarted) runCatching { Mfplat.INSTANCE.MFShutdown() }
            if (needCoUninit) runCatching { Ole32.INSTANCE.CoUninitialize() }
        }
    }

    /** 解码音频为 16-bit signed LE PCM；支持 `.wav`（RIFF + AudioSystem）与 `.m4a`/`.mp3`/`.aac`（JNA Media Foundation）。 */
    fun decodePcm(file: File): DecodedPcm? {
        if (!file.isFile || file.length() == 0L) return null
        val ext = file.extension.lowercase()
        if (ext == "wav") {
            decodeWavRiff(file)?.let { return it }
            decodeWithJavaAudioSystem(file)?.let { return it }
        }
        if (isWindows()) {
            decodeWithMediaFoundation(file)?.let { return it }
        }
        if (ext != "wav") {
            decodeWithJavaAudioSystem(file)?.let { return it }
        }
        return null
    }

    /** 提取 48 条归一化波形（带 96 项 LRU 缓存），算法与 Android `AudioWaveform.kt` 对齐。 */
    suspend fun readAudioWaveform(file: File, knownDurationMs: Long = 0L): List<Float> = withContext(Dispatchers.IO) {
        extractWaveform(file, knownDurationMs)
    }

    fun extractWaveform(file: File, knownDurationMs: Long = 0L): List<Float> {
        if (!file.isFile || file.length() == 0L) return emptyList()
        val cacheKey = "${file.absolutePath}_${file.length()}_${file.lastModified()}"
        waveformCache[cacheKey]?.let { return it }

        val bars = if (file.extension.equals("wav", ignoreCase = true)) {
            extractWavWaveformStreaming(file) ?: decodePcm(file)?.let { computeWaveformBars(it) }
        } else {
            decodePcm(file)?.let { computeWaveformBars(it) }
        } ?: emptyList()

        if (bars.isNotEmpty()) {
            waveformCache[cacheKey] = bars
        }
        return bars
    }

    /** 驱逐指定路径或文件名匹配的音频波形缓存（文件被删时调用）。 */
    fun evictWaveformCache(relPath: String) {
        val targetName = File(relPath).name
        if (targetName.isBlank()) return
        synchronized(waveformCache) {
            val it = waveformCache.keys.iterator()
            while (it.hasNext()) {
                val key = it.next()
                if (key.contains("\\${targetName}_") || key.contains("/${targetName}_") || key.startsWith("${targetName}_")) {
                    it.remove()
                }
            }
        }
    }

    internal fun computeWaveformBars(pcm: DecodedPcm): List<Float> {
        val frameSize = (pcm.channels * 2).coerceAtLeast(2)
        val totalFrames = pcm.pcmBytes.size / frameSize
        if (totalFrames <= 0) return emptyList()
        val peaks = FloatArray(WAVEFORM_BARS)
        val bb = ByteBuffer.wrap(pcm.pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (frame in 0 until totalFrames) {
            val bar = ((frame.toLong() * WAVEFORM_BARS) / totalFrames).toInt().coerceIn(0, WAVEFORM_BARS - 1)
            for (ch in 0 until pcm.channels) {
                val sample = bb.short.toInt()
                val amp = abs(sample) / 32768f
                if (amp > peaks[bar]) peaks[bar] = amp
            }
        }
        val scale = peaks.max().coerceAtLeast(0.025f)
        return peaks.map { sqrt(it / scale) }
    }

    private data class WavInfo(
        val audioFormat: Int,
        val channels: Int,
        val sampleRate: Int,
        val bitsPerSample: Int,
        val dataOffset: Long,
        val dataSize: Long,
        val durationMs: Long,
    )

    private fun probeWavHeader(file: File): WavInfo? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            if (fileLen < 44L) return@runCatching null
            val header = ByteArray(12)
            raf.readFully(header)
            if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(header, 8, 4, Charsets.US_ASCII) != "WAVE"
            ) {
                return@runCatching null
            }

            var audioFormat = -1
            var channels = 0
            var sampleRate = 0
            var bitsPerSample = 0
            var dataOffset = -1L
            var dataSize = 0L

            val chunkHdr = ByteArray(8)
            while (raf.filePointer + 8 <= fileLen) {
                raf.readFully(chunkHdr)
                val id = String(chunkHdr, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val payloadPos = raf.filePointer
                if (payloadPos + size > fileLen) break
                when (id) {
                    "fmt " -> if (size >= 16L) {
                        val fmt = ByteArray(16)
                        raf.readFully(fmt)
                        val fb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = fb.short.toInt() and 0xFFFF
                        channels = fb.short.toInt() and 0xFFFF
                        sampleRate = fb.int
                        fb.int // byteRate
                        fb.short // blockAlign
                        bitsPerSample = fb.short.toInt() and 0xFFFF
                    }
                    "data" -> {
                        dataOffset = payloadPos
                        dataSize = size
                    }
                }
                val padded = (size + 1L) and 1L.inv()
                val nextPos = payloadPos + padded
                if (nextPos > fileLen || nextPos <= payloadPos && padded > 0) break
                raf.seek(nextPos)
            }
            if (audioFormat < 0 || channels <= 0 || sampleRate <= 0 || bitsPerSample <= 0 || dataOffset < 0L) {
                return@runCatching null
            }
            val bytesPerFrame = channels * (bitsPerSample / 8).coerceAtLeast(1)
            val totalFrames = dataSize / bytesPerFrame
            val durationMs = if (sampleRate > 0) (totalFrames * 1000L) / sampleRate else 0L
            WavInfo(audioFormat, channels, sampleRate, bitsPerSample, dataOffset, dataSize, durationMs)
        }
    }.getOrNull()

    private fun extractWavWaveformStreaming(file: File): List<Float>? {
        val info = probeWavHeader(file) ?: return null
        if (info.audioFormat != 1 || info.bitsPerSample != 16) return null
        val frameSize = info.channels * 2
        val totalFrames = info.dataSize / frameSize
        if (totalFrames <= 0L) return emptyList()
        return runCatching {
            val peaks = FloatArray(WAVEFORM_BARS)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(info.dataOffset)
                val buf = ByteArray(16 * 1024 - (16 * 1024 % frameSize))
                var remaining = info.dataSize
                var frameIndex = 0L
                while (remaining >= frameSize) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val aligned = toRead - (toRead % frameSize)
                    if (aligned <= 0) break
                    val read = raf.read(buf, 0, aligned)
                    if (read <= 0) break
                    val usable = read - (read % frameSize)
                    val bb = ByteBuffer.wrap(buf, 0, usable).order(ByteOrder.LITTLE_ENDIAN)
                    val framesInChunk = usable / frameSize
                    for (f in 0 until framesInChunk) {
                        val bar = (((frameIndex + f) * WAVEFORM_BARS) / totalFrames).toInt().coerceIn(0, WAVEFORM_BARS - 1)
                        for (ch in 0 until info.channels) {
                            val amp = abs(bb.short.toInt()) / 32768f
                            if (amp > peaks[bar]) peaks[bar] = amp
                        }
                    }
                    frameIndex += framesInChunk
                    remaining -= usable
                }
            }
            val scale = peaks.max().coerceAtLeast(0.025f)
            peaks.map { sqrt(it / scale) }
        }.getOrNull()
    }

    private fun decodeWavRiff(file: File): DecodedPcm? {
        val info = probeWavHeader(file) ?: return null
        if (info.audioFormat != 1) return null
        if (info.bitsPerSample !in listOf(8, 16, 24, 32)) return null
        return runCatching {
            val rawLen = info.dataSize.coerceAtMost(MAX_DECODED_PCM_BYTES.toLong()).toInt()
            val raw = ByteArray(rawLen)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(info.dataOffset)
                raf.readFully(raw)
            }
            val pcm16 = convertPcmTo16BitLe(raw, info.bitsPerSample)
            val frameSize = info.channels * 2
            val totalFrames = pcm16.size / frameSize
            val durationMs = if (info.sampleRate > 0) (totalFrames * 1000L) / info.sampleRate else 0L
            DecodedPcm(info.sampleRate, info.channels, pcm16, durationMs)
        }.getOrNull()
    }

    private fun decodeWithJavaAudioSystem(file: File): DecodedPcm? = runCatching {
        AudioSystem.getAudioInputStream(file).use { rawStream ->
            val base = rawStream.format
            val targetFormat = AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                base.sampleRate.takeIf { it > 0f } ?: 16000f,
                16,
                base.channels.coerceAtLeast(1),
                base.channels.coerceAtLeast(1) * 2,
                base.sampleRate.takeIf { it > 0f } ?: 16000f,
                false,
            )
            val stream = if (
                base.encoding == AudioFormat.Encoding.PCM_SIGNED &&
                base.sampleSizeInBits == 16 &&
                !base.isBigEndian
            ) {
                rawStream
            } else {
                AudioSystem.getAudioInputStream(targetFormat, rawStream)
            }
            stream.use { pcmStream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (out.size() < MAX_DECODED_PCM_BYTES) {
                    val read = pcmStream.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
                val bytes = out.toByteArray()
                val fmt = pcmStream.format
                val sr = fmt.sampleRate.toInt().coerceAtLeast(8000)
                val ch = fmt.channels.coerceAtLeast(1)
                val frameSize = ch * 2
                val totalFrames = bytes.size / frameSize
                val durationMs = (totalFrames * 1000L) / sr
                DecodedPcm(sr, ch, bytes, durationMs)
            }
        }
    }.getOrNull()

    private fun decodeWithMediaFoundation(file: File): DecodedPcm? {
        val coHr = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED).toInt()
        val needCoUninit = (coHr == 0 || coHr == 1)
        if (coHr < 0 && coHr != RPC_E_CHANGED_MODE) {
            return null
        }

        var mfStarted = false
        var readerPtr: Pointer? = null
        var reqTypePtr: Pointer? = null
        var curTypePtr: Pointer? = null

        try {
            val startupHr = Mfplat.INSTANCE.MFStartup(MF_VERSION, MFSTARTUP_LITE).toInt()
            if (startupHr < 0) return null
            mfStarted = true

            val readerRef = PointerByReference()
            val createHr = Mfreadwrite.INSTANCE.MFCreateSourceReaderFromURL(WString(file.absolutePath), null, readerRef).toInt()
            if (createHr < 0) return null
            readerPtr = readerRef.value ?: return null

            // 仅启用首条音频流
            invokeComInt(readerPtr, 4, MF_SOURCE_READER_ALL_STREAMS, 0)
            val selectHr = invokeComInt(readerPtr, 4, MF_SOURCE_READER_FIRST_AUDIO_STREAM, 1)
            if (selectHr < 0) return null

            // 可选探测容器总时长 (100ns 单位)
            var containerDurationMs = 0L
            val propMem = Memory(24).apply { clear() }
            val durHr = invokeComInt(
                readerPtr,
                12,
                MF_SOURCE_READER_MEDIASOURCE,
                MF_PD_DURATION.pointer,
                propMem,
            )
            if (durHr >= 0 && (propMem.getShort(0).toInt() and 0xFFFF) == VT_UI8) {
                containerDurationMs = (propMem.getLong(8) / 10_000L).coerceAtLeast(0L)
            }

            // 创建输出 PCM 媒体类型并请求解码器输出 16-bit PCM
            val reqTypeRef = PointerByReference()
            if (Mfplat.INSTANCE.MFCreateMediaType(reqTypeRef).toInt() < 0) return null
            reqTypePtr = reqTypeRef.value ?: return null

            if (invokeComInt(reqTypePtr, 24, MF_MT_MAJOR_TYPE.pointer, MFMediaType_Audio.pointer) < 0) return null
            if (invokeComInt(reqTypePtr, 24, MF_MT_SUBTYPE.pointer, MFAudioFormat_PCM.pointer) < 0) return null
            invokeComInt(reqTypePtr, 21, MF_MT_AUDIO_BITS_PER_SAMPLE.pointer, 16)

            var setTypeHr = invokeComInt(readerPtr, 7, MF_SOURCE_READER_FIRST_AUDIO_STREAM, null, reqTypePtr)
            if (setTypeHr < 0) {
                // 部分解码器不支持预先指定 bitsPerSample，回退仅指定 MFAudioFormat_PCM
                releaseCom(reqTypePtr)
                reqTypePtr = null
                val fallbackTypeRef = PointerByReference()
                if (Mfplat.INSTANCE.MFCreateMediaType(fallbackTypeRef).toInt() < 0) return null
                reqTypePtr = fallbackTypeRef.value ?: return null
                if (invokeComInt(reqTypePtr, 24, MF_MT_MAJOR_TYPE.pointer, MFMediaType_Audio.pointer) < 0) return null
                if (invokeComInt(reqTypePtr, 24, MF_MT_SUBTYPE.pointer, MFAudioFormat_PCM.pointer) < 0) return null
                setTypeHr = invokeComInt(readerPtr, 7, MF_SOURCE_READER_FIRST_AUDIO_STREAM, null, reqTypePtr)
                if (setTypeHr < 0) return null
            }

            fun queryCurrentAudioFormat(): Triple<Int, Int, Int>? {
                releaseCom(curTypePtr)
                curTypePtr = null
                val curRef = PointerByReference()
                if (invokeComInt(readerPtr, 6, MF_SOURCE_READER_FIRST_AUDIO_STREAM, curRef) < 0) return null
                curTypePtr = curRef.value ?: return null
                val srRef = IntByReference()
                val chRef = IntByReference()
                val bpsRef = IntByReference(16)
                if (invokeComInt(curTypePtr!!, 7, MF_MT_AUDIO_SAMPLES_PER_SECOND.pointer, srRef) < 0) return null
                if (invokeComInt(curTypePtr!!, 7, MF_MT_AUDIO_NUM_CHANNELS.pointer, chRef) < 0) return null
                invokeComInt(curTypePtr!!, 7, MF_MT_AUDIO_BITS_PER_SAMPLE.pointer, bpsRef)
                val sr = srRef.value
                val ch = chRef.value
                val bps = bpsRef.value.takeIf { it in listOf(8, 16, 24, 32) } ?: 16
                return if (sr > 0 && ch > 0) Triple(sr, ch, bps) else null
            }

            var (sampleRate, channels, bitsPerSample) = queryCurrentAudioFormat() ?: return null

            val pcmOut = ByteArrayOutputStream()
            val actualStreamRef = IntByReference()
            val flagsRef = IntByReference()
            val timestampRef = LongByReference()
            val sampleRef = PointerByReference()

            while (pcmOut.size() < MAX_DECODED_PCM_BYTES) {
                sampleRef.value = null
                val readHr = invokeComInt(
                    readerPtr,
                    9,
                    MF_SOURCE_READER_FIRST_AUDIO_STREAM,
                    0,
                    actualStreamRef,
                    flagsRef,
                    timestampRef,
                    sampleRef,
                )
                if (readHr < 0) return null
                val flags = flagsRef.value
                if ((flags and MF_SOURCE_READERF_ERROR) != 0) return null
                if ((flags and MF_SOURCE_READERF_CURRENTMEDIATYPECHANGED) != 0) {
                    val updated = queryCurrentAudioFormat()
                    if (updated != null) {
                        sampleRate = updated.first
                        channels = updated.second
                        bitsPerSample = updated.third
                    }
                }

                val samplePtr = sampleRef.value
                if (samplePtr != null) {
                    var bufPtr: Pointer? = null
                    var locked = false
                    try {
                        val bufRef = PointerByReference()
                        if (invokeComInt(samplePtr, 41, bufRef) >= 0) {
                            bufPtr = bufRef.value
                            if (bufPtr != null) {
                                val dataPtrRef = PointerByReference()
                                val maxLenRef = IntByReference()
                                val curLenRef = IntByReference()
                                if (invokeComInt(bufPtr, 3, dataPtrRef, maxLenRef, curLenRef) >= 0) {
                                    locked = true
                                    val len = curLenRef.value
                                    val dataPtr = dataPtrRef.value
                                    if (len > 0 && dataPtr != null) {
                                        val raw = dataPtr.getByteArray(0, len)
                                        val normalized = if (bitsPerSample == 16) raw else convertPcmTo16BitLe(raw, bitsPerSample)
                                        pcmOut.write(normalized)
                                    }
                                }
                            }
                        }
                    } finally {
                        if (locked && bufPtr != null) {
                            invokeComInt(bufPtr, 4)
                        }
                        releaseCom(bufPtr)
                        releaseCom(samplePtr)
                    }
                }
                if ((flags and MF_SOURCE_READERF_ENDOFSTREAM) != 0) break
            }

            val bytes = pcmOut.toByteArray()
            if (bytes.isEmpty()) return null
            val frameSize = channels * 2
            val totalFrames = bytes.size / frameSize
            val computedDuration = if (sampleRate > 0) (totalFrames * 1000L) / sampleRate else 0L
            val durationMs = if (computedDuration > 0L) computedDuration else containerDurationMs
            return DecodedPcm(sampleRate, channels, bytes, durationMs)
        } catch (_: Throwable) {
            return null
        } finally {
            releaseCom(curTypePtr)
            releaseCom(reqTypePtr)
            releaseCom(readerPtr)
            if (mfStarted) {
                runCatching { Mfplat.INSTANCE.MFShutdown() }
            }
            if (needCoUninit) {
                runCatching { Ole32.INSTANCE.CoUninitialize() }
            }
        }
    }

    private fun convertPcmTo16BitLe(raw: ByteArray, bitsPerSample: Int): ByteArray = when (bitsPerSample) {
        16 -> raw
        8 -> {
            val out = ByteArray(raw.size * 2)
            for (i in raw.indices) {
                val sample16 = (((raw[i].toInt() and 0xFF) - 128) shl 8).toShort()
                out[i * 2] = (sample16.toInt() and 0xFF).toByte()
                out[i * 2 + 1] = ((sample16.toInt() shr 8) and 0xFF).toByte()
            }
            out
        }
        24 -> {
            val count = raw.size / 3
            val out = ByteArray(count * 2)
            for (i in 0 until count) {
                // little-endian 24-bit: take top 2 bytes [1], [2]
                out[i * 2] = raw[i * 3 + 1]
                out[i * 2 + 1] = raw[i * 3 + 2]
            }
            out
        }
        32 -> {
            val count = raw.size / 4
            val out = ByteArray(count * 2)
            for (i in 0 until count) {
                // little-endian 32-bit int PCM: take top 2 bytes [2], [3]
                out[i * 2] = raw[i * 4 + 2]
                out[i * 2 + 1] = raw[i * 4 + 3]
            }
            out
        }
        else -> raw
    }

    private fun invokeComInt(objPtr: Pointer, vtableIndex: Int, vararg args: Any?): Int {
        val vtable = objPtr.getPointer(0) ?: return -1
        val fnPtr = vtable.getPointer(vtableIndex.toLong() * Native.POINTER_SIZE) ?: return -1
        val fn = Function.getFunction(fnPtr, Function.ALT_CONVENTION)
        val fullArgs = Array<Any?>(args.size + 1) { idx -> if (idx == 0) objPtr else args[idx - 1] }
        return fn.invokeInt(fullArgs)
    }

    private fun releaseCom(ptr: Pointer?) {
        if (ptr == null) return
        runCatching { invokeComInt(ptr, 2) }
    }

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().contains("Windows", ignoreCase = true)
}

/**
 * Windows 原生麦克风录音控制器：
 * 通过 `javax.sound.sampled.TargetDataLine` 录制 16 kHz / 16-bit / mono PCM 并封装为 `.wav`。
 */
class WindowsAudioRecorder(
    private val targetDir: File = DesktopApp.mediaDir,
    private val nameAllocator: (String) -> String = { DesktopApp.nextUniqueMediaName(it) },
) {
    companion object {
        private val active: MutableSet<WindowsAudioRecorder> =
            Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

        /** 退出前取消所有仍在进行的录音并删除 .rec-*.pcm 临时文件。 */
        fun cancelAll() {
            active.toList().forEach { runCatching { it.cancel() } }
        }
    }

    var recording by mutableStateOf(false)
        private set
    var elapsedMs by mutableLongStateOf(0L)
        private set
    var currentLevel by mutableFloatStateOf(0f)
        private set
    var waveSamples by mutableStateOf(List(WindowsAudio.WAVEFORM_BARS) { 0.08f })
        private set
    var errorHint by mutableStateOf("")

    @Volatile private var line: TargetDataLine? = null
    @Volatile private var readerThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var tempPcmFile: File? = null
    @Volatile private var pcmBytesWritten: Long = 0L
    @Volatile private var startMillis: Long = 0L

    fun start(): Boolean {
        if (recording) return true
        errorHint = ""
        val info = DataLine.Info(TargetDataLine::class.java, WindowsAudio.RECORD_FORMAT)
        if (!AudioSystem.isLineSupported(info)) {
            errorHint = "未检测到可用麦克风"
            return false
        }
        val opened = runCatching {
            (AudioSystem.getLine(info) as TargetDataLine).apply {
                open(WindowsAudio.RECORD_FORMAT, 8192)
                start()
            }
        }.getOrElse { err ->
            errorHint = if (err.message?.contains("busy", true) == true) {
                "麦克风设备正被其他程序占用"
            } else {
                "未检测到可用麦克风或设备被占用"
            }
            return false
        }

        targetDir.mkdirs()
        val tmp = File(targetDir, ".rec-${System.nanoTime()}.pcm")
        tempPcmFile = tmp
        pcmBytesWritten = 0L
        startMillis = System.currentTimeMillis()
        elapsedMs = 0L
        currentLevel = 0f
        waveSamples = List(WindowsAudio.WAVEFORM_BARS) { 0.08f }
        line = opened
        running = true
        recording = true
        active.add(this)

        val t = Thread {
            val buf = ByteArray(1024) // 32 ms @ 16 kHz mono 16-bit
            val rolling = FloatArray(WindowsAudio.WAVEFORM_BARS) { 0.08f }
            var lastUiUpdate = 0L
            try {
                if (!running) {
                    runCatching { tmp.delete() }
                    return@Thread
                }
                FileOutputStream(tmp).use { out ->
                    while (running) {
                        val read = opened.read(buf, 0, buf.size)
                        if (read <= 0) continue
                        val even = read and 1.inv()
                        if (even <= 0) continue
                        out.write(buf, 0, even)
                        pcmBytesWritten += even
                        var peak = 0f
                        val bb = ByteBuffer.wrap(buf, 0, even).order(ByteOrder.LITTLE_ENDIAN)
                        while (bb.remaining() >= 2) {
                            val amp = abs(bb.short.toInt()) / 32768f
                            if (amp > peak) peak = amp
                        }
                        val norm = sqrt((peak / 0.65f).coerceIn(0f, 1f)).coerceIn(0.08f, 1f)
                        System.arraycopy(rolling, 1, rolling, 0, rolling.size - 1)
                        rolling[rolling.size - 1] = norm
                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdate >= 45L) {
                            lastUiUpdate = now
                            val elapsed = (pcmBytesWritten * 1000L) / (WindowsAudio.RECORD_SAMPLE_RATE * 2L)
                            val snap = rolling.toList()
                            javax.swing.SwingUtilities.invokeLater {
                                if (recording) {
                                    currentLevel = norm
                                    elapsedMs = elapsed
                                    waveSamples = snap
                                }
                            }
                        }
                    }
                }
            } catch (err: Throwable) {
                if (running) {
                    running = false
                    val failedLine = line
                    line = null
                    val pcm = tempPcmFile
                    tempPcmFile = null
                    runCatching { failedLine?.stop() }
                    runCatching { failedLine?.close() }
                    runCatching { pcm?.delete() }
                    active.remove(this)
                    javax.swing.SwingUtilities.invokeLater {
                        recording = false
                        currentLevel = 0f
                        errorHint = "录音中断：${err.message?.take(40) ?: "音频设备异常"}"
                    }
                }
            }
        }.apply {
            isDaemon = true
            name = "yiqi-mic-recorder"
            start()
        }
        readerThread = t
        return true
    }

    fun stop(save: Boolean): RecordedAudioTake? {
        if (!recording && line == null) {
            active.remove(this)
            return null
        }
        running = false
        val activeLine = line
        line = null
        runCatching { activeLine?.stop() }
        runCatching { activeLine?.close() }
        val t = readerThread
        readerThread = null
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(800) }
        }
        recording = false
        active.remove(this)
        val pcmFile = tempPcmFile
        tempPcmFile = null
        val bytes = pcmFile?.takeIf { it.isFile }?.length() ?: pcmBytesWritten
        val durationMs = (bytes * 1000L) / (WindowsAudio.RECORD_SAMPLE_RATE * 2L)

        if (!save || pcmFile == null || !pcmFile.isFile || bytes <= 0L || durationMs < 300L) {
            runCatching { pcmFile?.delete() }
            if (save && durationMs < 300L) {
                errorHint = "录音时间太短"
            }
            elapsedMs = 0L
            currentLevel = 0f
            return null
        }

        return try {
            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
            val relName = nameAllocator("录音-$stamp.wav")
            val outFile = File(targetDir, relName)
            WindowsAudio.writeWavFromPcmFile(pcmFile, WindowsAudio.RECORD_SAMPLE_RATE, WindowsAudio.RECORD_CHANNELS, outFile)
            val hash = NoteUtils.sha256(outFile)
            elapsedMs = 0L
            currentLevel = 0f
            RecordedAudioTake(
                file = outFile,
                relPath = relName,
                durationMs = durationMs,
                size = outFile.length(),
                sha256 = hash,
            )
        } finally {
            runCatching { pcmFile.delete() }
        }
    }

    fun cancel() {
        stop(save = false)
        errorHint = ""
    }
}

/**
 * 线程安全的 PCM 解码 LRU 缓存：同时受条目数与总字节数双重预算约束。
 */
internal class PcmLruCache(
    private val maxEntries: Int = 12,
    private val maxTotalBytes: Long = 32L * 1024 * 1024,
) {
    private val map = LinkedHashMap<String, DecodedPcm>(16, 0.75f, true)
    private var totalBytes: Long = 0L

    @Synchronized
    fun get(key: String): DecodedPcm? = map[key]

    @Synchronized
    fun put(key: String, value: DecodedPcm) {
        val size = value.pcmBytes.size.toLong()
        if (size > maxTotalBytes) return
        map.remove(key)?.let { prev ->
            totalBytes -= prev.pcmBytes.size.toLong()
        }
        map[key] = value
        totalBytes += size
        val it = map.entries.iterator()
        while ((map.size > maxEntries || totalBytes > maxTotalBytes) && it.hasNext()) {
            val eldest = it.next()
            totalBytes -= eldest.value.pcmBytes.size.toLong()
            it.remove()
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
        totalBytes = 0L
    }

    @Synchronized
    fun entryCount(): Int = map.size

    @Synchronized
    fun totalBytes(): Long = totalBytes
}

/**
 * 桌面端单活应用内音频播放器（`javax.sound.sampled.SourceDataLine`）：
 * 支持 `.wav` 与 `.m4a`/`.mp3` 播放、暂停、波形拖拽/点击跳转与 32MB 预算解码 LRU 缓存。
 */
object DesktopAudioPlayer {
    var activePath by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var error by mutableStateOf("")
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** PCM 解码缓存总量上限：12 条 × 16MB 的旧上限最坏 192MB 常驻堆，收敛到 32MB。 */
    private val pcmCache = PcmLruCache(maxEntries = 12, maxTotalBytes = 32L * 1024 * 1024)

    @Volatile private var playThread: Thread? = null
    @Volatile private var currentLine: SourceDataLine? = null
    @Volatile private var currentPcm: DecodedPcm? = null
    @Volatile private var currentFrame: Long = 0L
    @Volatile private var totalFrames: Long = 0L
    @Volatile private var loadJob: Job? = null
    @Volatile private var playbackToken: Long = 0L

    fun toggle(file: File, knownDurationMs: Long = 0L) {
        val pathKey = file.absolutePath
        error = ""
        if (activePath == pathKey && currentPcm != null) {
            if (playing) {
                pause()
            } else {
                startStreamingFromFrame(currentPcm!!, pathKey, currentFrame)
            }
            return
        }

        stopInternal(clearActive = false)
        activePath = pathKey
        durationMs = knownDurationMs.coerceAtLeast(0L)
        positionMs = 0L
        progress = 0f
        playing = false
        val token = ++playbackToken

        loadJob = scope.launch {
            val pcm = loadCachedPcm(file)
            if (token != playbackToken) return@launch
            if (pcm == null || pcm.pcmBytes.isEmpty()) {
                javax.swing.SwingUtilities.invokeLater {
                    if (token == playbackToken) {
                        error = "无法解码音频文件"
                        playing = false
                    }
                }
                return@launch
            }
            val frames = (pcm.pcmBytes.size / (pcm.channels * 2)).toLong().coerceAtLeast(1L)
            javax.swing.SwingUtilities.invokeLater {
                if (token == playbackToken) {
                    currentPcm = pcm
                    totalFrames = frames
                    currentFrame = 0L
                    durationMs = pcm.durationMs.takeIf { it > 0L } ?: knownDurationMs
                    startStreamingFromFrame(pcm, pathKey, 0L)
                }
            }
        }
    }

    fun seek(file: File, fraction: Float) {
        val pathKey = file.absolutePath
        val clamped = fraction.coerceIn(0f, 1f)
        if (activePath != pathKey || currentPcm == null) {
            stopInternal(clearActive = false)
            activePath = pathKey
            positionMs = 0L
            progress = clamped
            playing = false
            val token = ++playbackToken
            loadJob = scope.launch {
                val pcm = loadCachedPcm(file)
                if (token != playbackToken) return@launch
                if (pcm == null || pcm.pcmBytes.isEmpty()) {
                    javax.swing.SwingUtilities.invokeLater {
                        if (token == playbackToken) {
                            error = "无法解码音频文件"
                            playing = false
                        }
                    }
                    return@launch
                }
                val frames = (pcm.pcmBytes.size / (pcm.channels * 2)).toLong().coerceAtLeast(1L)
                val targetFrame = (frames * clamped).toLong().coerceIn(0L, (frames - 1L).coerceAtLeast(0L))
                javax.swing.SwingUtilities.invokeLater {
                    if (token == playbackToken) {
                        currentPcm = pcm
                        totalFrames = frames
                        currentFrame = targetFrame
                        durationMs = pcm.durationMs
                        positionMs = if (frames > 0L) (pcm.durationMs * targetFrame) / frames else 0L
                        progress = clamped
                        startStreamingFromFrame(pcm, pathKey, targetFrame)
                    }
                }
            }
            return
        }
        val pcm = currentPcm ?: return
        val targetFrame = (totalFrames * clamped).toLong().coerceIn(0L, (totalFrames - 1L).coerceAtLeast(0L))
        val wasPlaying = playing
        stopPlayThreadOnly()
        currentFrame = targetFrame
        val newPos = if (totalFrames > 0L) (durationMs * targetFrame) / totalFrames else 0L
        positionMs = newPos
        progress = clamped
        if (wasPlaying) {
            startStreamingFromFrame(pcm, pathKey, targetFrame)
        }
    }

    fun pause() {
        playing = false
        stopPlayThreadOnly()
    }

    fun stop() {
        stopInternal(clearActive = true)
    }

    fun stopIfMatches(file: File) {
        if (activePath == file.absolutePath) {
            stop()
        }
    }

    private fun stopInternal(clearActive: Boolean) {
        playbackToken++
        loadJob?.cancel()
        loadJob = null
        playing = false
        stopPlayThreadOnly()
        currentPcm = null
        currentFrame = 0L
        totalFrames = 0L
        if (clearActive) {
            activePath = null
            positionMs = 0L
            durationMs = 0L
            progress = 0f
            error = ""
        }
    }

    private fun stopPlayThreadOnly() {
        val line = currentLine
        currentLine = null
        runCatching { line?.stop() }
        runCatching { line?.flush() }
        runCatching { line?.close() }
        val t = playThread
        playThread = null
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(500) }
        }
    }

    private fun startStreamingFromFrame(pcm: DecodedPcm, pathKey: String, startFrame: Long) {
        stopPlayThreadOnly()
        val format = AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            pcm.sampleRate.toFloat(),
            16,
            pcm.channels,
            pcm.channels * 2,
            pcm.sampleRate.toFloat(),
            false,
        )
        val info = DataLine.Info(SourceDataLine::class.java, format)
        val sdl = runCatching {
            (AudioSystem.getLine(info) as SourceDataLine).apply {
                open(format, 8192)
                start()
            }
        }.getOrElse {
            error = "音频输出设备不可用"
            playing = false
            return
        }

        currentLine = sdl
        playing = true
        val token = playbackToken
        val frameSize = pcm.channels * 2
        val framesTotal = totalFrames.coerceAtLeast(1L)

        val t = Thread {
            try {
                var offset = (startFrame * frameSize).toInt().coerceIn(0, pcm.pcmBytes.size)
                offset -= offset % frameSize
                val chunkSize = 4096 - (4096 % frameSize)
                var lastUiMs = 0L
                while (playing && currentLine === sdl && token == playbackToken && offset < pcm.pcmBytes.size) {
                    val toWrite = minOf(chunkSize, pcm.pcmBytes.size - offset)
                    val written = sdl.write(pcm.pcmBytes, offset, toWrite)
                    if (written <= 0) break
                    offset += written
                    val frameNow = (offset / frameSize).toLong().coerceIn(0L, framesTotal)
                    currentFrame = frameNow
                    val now = System.currentTimeMillis()
                    if (now - lastUiMs >= 60L || offset >= pcm.pcmBytes.size) {
                        lastUiMs = now
                        val prog = (frameNow.toFloat() / framesTotal.toFloat()).coerceIn(0f, 1f)
                        val posMs = (durationMs * prog).toLong()
                        javax.swing.SwingUtilities.invokeLater {
                            if (token == playbackToken && activePath == pathKey) {
                                positionMs = posMs
                                progress = prog
                            }
                        }
                    }
                }
                if (playing && currentLine === sdl && token == playbackToken && offset >= pcm.pcmBytes.size) {
                    sdl.drain()
                    javax.swing.SwingUtilities.invokeLater {
                        if (token == playbackToken && activePath == pathKey) {
                            playing = false
                            currentFrame = 0L
                            positionMs = 0L
                            progress = 0f
                        }
                    }
                }
            } catch (_: Throwable) {
                // ignore interrupted stop
            } finally {
                runCatching { sdl.stop() }
                runCatching { sdl.close() }
                if (currentLine === sdl) currentLine = null
            }
        }.apply {
            isDaemon = true
            name = "yiqi-audio-player"
            start()
        }
        playThread = t
    }

    private fun loadCachedPcm(file: File): DecodedPcm? {
        val key = "${file.absolutePath}_${file.length()}_${file.lastModified()}"
        pcmCache.get(key)?.let { return it }
        val decoded = WindowsAudio.decodePcm(file)
        if (decoded != null && decoded.pcmBytes.size <= 16 * 1024 * 1024) {
            pcmCache.put(key, decoded)
        }
        return decoded
    }
}
