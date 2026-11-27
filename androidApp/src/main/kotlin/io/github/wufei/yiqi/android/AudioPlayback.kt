package io.github.wufei.yiqi.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

internal class AudioPlayback(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private var pending = false
    private var focused = false
    private var resumeOnFocusGain = false
    private var noisyReceiver: BroadcastReceiver? = null
    var file by mutableStateOf<File?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var progress by mutableStateOf(0f)
        private set

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (change == AudioManager.AUDIOFOCUS_LOSS) focused = false
                if (playing) {
                    resumeOnFocusGain = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                    runCatching { player?.pause() }
                    playing = false
                    unregisterNoisy()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeOnFocusGain && !pending) {
                    resumeOnFocusGain = false
                    runCatching {
                        player?.start()
                        playing = true
                        registerNoisy()
                    }.onFailure { stop() }
                }
            }
        }
    }

    private val focusRequest: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build()
    }

    private fun requestFocus(): Boolean {
        if (focused) return true
        val granted = runCatching {
            audioManager?.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }.getOrDefault(false)
        focused = granted
        return granted
    }

    private fun abandonFocus() {
        if (!focused) return
        runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
        focused = false
        resumeOnFocusGain = false
    }

    private fun registerNoisy() {
        if (noisyReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) stop()
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_EXPORTED,
            )
            noisyReceiver = receiver
        }
    }

    private fun unregisterNoisy() {
        noisyReceiver?.let { receiver -> runCatching { appContext.unregisterReceiver(receiver) } }
        noisyReceiver = null
    }

    fun toggle(source: File) {
        val current = player
        if (file == source && current != null) {
            if (!pending) {
                if (playing) {
                    runCatching { current.pause() }
                    playing = false
                    unregisterNoisy()
                    abandonFocus()
                } else if (requestFocus()) {
                    runCatching {
                        current.start()
                        playing = true
                        registerNoisy()
                    }.onFailure { stop() }
                }
            }
            return
        }
        stop()
        if (!source.isFile) return
        if (!requestFocus()) return
        val next = MediaPlayer()
        player = next
        file = source
        pending = true
        runCatching {
            next.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            next.setDataSource(source.absolutePath)
            next.setOnPreparedListener {
                if (player === it) {
                    pending = false
                    runCatching {
                        it.start()
                        playing = true
                        registerNoisy()
                    }.onFailure { stop() }
                }
            }
            next.setOnCompletionListener { if (player === it) stop() }
            next.setOnErrorListener { failed, _, _ ->
                if (player === failed) stop()
                true
            }
            next.prepareAsync()
        }.onFailure { stop() }
    }

    fun stop() {
        val previous = player
        player = null
        pending = false
        file = null
        playing = false
        progress = 0f
        unregisterNoisy()
        abandonFocus()
        previous?.release()
    }

    fun updateProgress() {
        val current = player ?: return
        runCatching {
            val duration = current.duration
            if (duration > 0) progress = (current.currentPosition.toFloat() / duration).coerceIn(0f, 1f)
        }.onFailure { stop() }
    }
}

@Composable
internal fun rememberAudioPlayback(): AudioPlayback {
    val context = LocalContext.current
    val playback = remember(context) { AudioPlayback(context) }
    DisposableEffect(playback) { onDispose { playback.stop() } }
    LaunchedEffect(playback.file, playback.playing) {
        while (playback.playing) {
            playback.updateProgress()
            delay(100)
        }
    }
    return playback
}

@Composable
internal fun AudioPlaybackRow(
    file: File,
    durationMs: Long,
    playback: AudioPlayback,
    modifier: Modifier = Modifier,
    container: Boolean = true,
    action: @Composable (() -> Unit)? = null,
) {
    key(file, durationMs) {
        val duration by produceState(durationMs) {
            if (durationMs <= 0) value = readAudioDuration(file)
        }
        val samples by produceState(emptyList<Float>(), duration) {
            value = readAudioWaveform(file, duration)
        }
        val playing = playback.file == file && playback.playing
        val active = playback.file == file
        val progress = if (active) playback.progress else 0f
        val colors = MaterialTheme.colorScheme
        Row(
            modifier.fillMaxWidth()
                .then(
                    if (container) {
                        Modifier.clip(RoundedCornerShape(12.dp))
                            .background(if (active) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceVariant.copy(alpha = 0.45f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    } else Modifier,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledIconButton(
                onClick = { playback.toggle(file) },
                modifier = Modifier.size(36.dp)
                    .semantics { contentDescription = if (playing) "暂停" else "播放" },
            ) {
                if (playing) {
                    Row {
                        Spacer(Modifier.size(2.5.dp, 11.dp).background(colors.onPrimary))
                        Spacer(Modifier.width(3.dp))
                        Spacer(Modifier.size(2.5.dp, 11.dp).background(colors.onPrimary))
                    }
                } else {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
            Box(Modifier.weight(1f).height(24.dp), contentAlignment = Alignment.CenterStart) {
                if (samples.isEmpty()) {
                    Icon(IcMic, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                } else {
                    Waveform(
                        samples,
                        color = if (progress > 0f) colors.outlineVariant else colors.primary.copy(alpha = 0.8f),
                        modifier = Modifier.fillMaxSize(),
                        playedColor = colors.primary,
                        progress = if (progress > 0f) progress else -1f,
                    )
                }
            }
            Text(
                if (duration > 0) "%d:%02d".format(duration / 60_000, duration / 1000 % 60) else "–:–",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            action?.invoke()
        }
    }
}

private suspend fun readAudioDuration(file: File): Long = withContext(Dispatchers.IO) {
    val retriever = MediaMetadataRetriever()
    val metaDuration = try {
        runCatching {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        }.getOrDefault(0L)
    } finally {
        retriever.release()
    }
    if (metaDuration > 0L) metaDuration else readWavDurationMs(file)
}

internal fun readWavDurationMs(file: File): Long {
    val info = runCatching { parseWavHeader(file) }.getOrNull() ?: return 0L
    if (info.dataOffset < 0L || info.dataSize <= 0L) return 0L
    val effectiveByteRate = if (info.byteRate > 0) {
        info.byteRate.toLong()
    } else if (info.sampleRate > 0 && info.blockAlign > 0) {
        info.sampleRate.toLong() * info.blockAlign.toLong()
    } else {
        return 0L
    }
    return (info.dataSize * 1000L) / effectiveByteRate
}
