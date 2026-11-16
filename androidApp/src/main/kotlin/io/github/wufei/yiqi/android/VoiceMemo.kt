package io.github.wufei.yiqi.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.io.File
import java.util.UUID

/** 一段录音：文件已落盘 mediaDir，时长毫秒。 */
class VoiceTake internal constructor(val file: File, val durationMs: Long)

/** 语音速记录音器：toggle 开始/停止，停止时回调 VoiceTake（文件已写好，由调用方决定落库方式）。 */
class VoiceMemo internal constructor(
    private val context: Context,
    private val currentOnTake: () -> (VoiceTake) -> Unit,
) {
    var recording by mutableStateOf(false)
        private set
    var hint by mutableStateOf("")
    internal var requestPermission: (() -> Unit)? = null

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    fun startPress() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            begin()
        } else {
            requestPermission?.invoke()
        }
    }

    private fun begin() {
        if (recording) return
        val f = File(context.app.mediaDir, UUID.randomUUID().toString() + ".m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        val started = runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
        }.isSuccess
        if (!started) {
            r.release()
            f.delete()
            hint = "无法开始录音"
            return
        }
        recorder = r
        file = f
        startedAt = SystemClock.elapsedRealtime()
        recording = true
        hint = ""
    }

    /** 录音中的峰值振幅（0..1，供波形动画轮询）；未录音返回 0。 */
    fun amplitude(): Float {
        val r = recorder ?: return 0f
        return runCatching { (r.maxAmplitude / 32767f).coerceIn(0f, 1f) }.getOrDefault(0f)
    }

    fun finishPress(save: Boolean) {
        val r = recorder ?: return
        val stopped = runCatching { r.stop() }.isSuccess
        r.release()
        recorder = null
        recording = false
        val f = file ?: return
        val dur = SystemClock.elapsedRealtime() - startedAt
        file = null
        // 按住说话场景下过短按视为误触：丢弃文件不落想法
        if (save && stopped && f.length() > 0L && dur >= 500L) {
            currentOnTake().invoke(VoiceTake(f, dur))
        } else {
            f.delete()
            if (!save) hint = "已取消"
            else if (stopped && dur < 500L) hint = "说话时间太短"
        }
    }

}

/** 录音控制器 + 权限申请封装。 */
@Composable
fun rememberVoiceMemo(onTake: (VoiceTake) -> Unit): VoiceMemo {
    val context = LocalContext.current
    val currentOnTake = rememberUpdatedState(onTake)
    val memo = remember { VoiceMemo(context) { { t -> currentOnTake.value(t) } } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        memo.hint = if (granted) "按住麦克风开始录音" else "需要麦克风权限"
    }
    DisposableEffect(memo) {
        memo.requestPermission = { launcher.launch(Manifest.permission.RECORD_AUDIO) }
        onDispose {
            memo.requestPermission = null
            memo.finishPress(save = false)
        }
    }
    return memo
}

/** 系统语音识别转文字：设备不支持时返回 null。listening/partial 供 UI 反馈，toggle 开始/停止聆听。 */
class SpeechText internal constructor(
    val listening: Boolean,
    val partial: String,
    val toggle: () -> Unit,
)

@Composable
fun rememberSpeechToText(onText: (String) -> Unit): SpeechText? {
    val context = LocalContext.current
    if (!SpeechRecognizer.isRecognitionAvailable(context)) return null
    val currentOnText = rememberUpdatedState(onText)

    var listening by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf("") }
    val recognizer = remember {
        SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onError(error: Int) { listening = false; partial = "" }
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { partial = it }
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    partial = ""
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { currentOnText.value(it) }
                }
            })
        }
    }
    DisposableEffect(Unit) { onDispose { recognizer.destroy() } }

    val speech = SpeechText(listening, partial) {
        if (listening) {
            recognizer.stopListening()
        } else {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            partial = ""
            listening = true
            recognizer.startListening(intent)
        }
    }
    return speech
}
