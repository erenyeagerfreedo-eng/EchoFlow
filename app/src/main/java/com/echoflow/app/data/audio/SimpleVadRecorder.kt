package com.echoflow.app.data.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.echoflow.app.data.caption.SherpaStreamingAsr
import com.echoflow.app.data.caption.WavFileWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

data class VadTurnResult(
    val transcript: String,
    val wavFile: File
)

/**
 * Hands-free Voice Activity Detection recorder:
 * - Emits live normalized RMS amplitude (0..1) to drive VoiceOrb animation
 * - Auto-stops after 1.5s trailing silence once speech was detected
 * - Transcribes offline using bundled sherpa-onnx Zipformer-EN 20M int8
 * - Saves raw WAV for optional Qwen-Omni pronunciation diagnosis!
 */
class SimpleVadRecorder(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    private var job: Job? = null
    @Volatile
    private var active = false

    @SuppressLint("MissingPermission")
    fun startTurn(
        onComplete: (VadTurnResult) -> Unit,
        onError: (String) -> Unit
    ) {
        if (active) return
        active = true
        _partialText.value = ""

        job = scope.launch(Dispatchers.IO) {
            val sr = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(sr)
            val rec = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2
                )
            } catch (e: Throwable) {
                active = false
                onError("无法打开麦克风：${e.message}")
                return@launch
            }

            val asr = try {
                SherpaStreamingAsr(context, sr)
            } catch (_: Throwable) {
                null
            }

            val turnDir = File(context.filesDir, "turns").apply { mkdirs() }
            val wavFile = File(turnDir, "turn_${System.currentTimeMillis()}.wav")
            val writer = WavFileWriter(wavFile, sr, 1)
            val buf = ShortArray(1600) // 100ms

            var speechMs = 0L
            var silenceMs = 0L
            var bestText = ""

            try {
                rec.startRecording()
                while (isActive && active) {
                    val read = rec.read(buf, 0, buf.size)
                    if (read <= 0) continue

                    writer.appendSamples(buf, read)

                    // RMS energy for live VoiceOrb breathing + simple energy VAD
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val v = buf[i] / 32768.0
                        sumSq += v * v
                    }
                    val rms = sqrt(sumSq / read).toFloat()
                    val normAmp = (rms * 5.2f).coerceIn(0f, 1f)
                    _amplitude.value = normAmp

                    if (asr != null) {
                        val upd = asr.feedPcm(buf, read)
                        if (upd.text.isNotBlank()) {
                            bestText = upd.text
                            _partialText.value = upd.text
                        }
                    }

                    if (rms > 0.024f) {
                        speechMs += 100L
                        silenceMs = 0L
                    } else if (speechMs >= 400L) {
                        silenceMs += 100L
                        if (silenceMs >= 1500L) {
                            break
                        }
                    }
                }
            } catch (e: Throwable) {
                onError(e.message ?: "录音中断")
            } finally {
                try { rec.stop() } catch (_: Throwable) {}
                try { rec.release() } catch (_: Throwable) {}
                try { writer.finish() } catch (_: Throwable) {}
                try { asr?.release() } catch (_: Throwable) {}
                _amplitude.value = 0f
                active = false
            }

            if (wavFile.exists() && speechMs >= 300L) {
                onComplete(VadTurnResult(bestText, wavFile))
            } else {
                wavFile.delete()
                onError("没听清，可以再说一遍")
            }
        }
    }

    fun stopEarly() {
        active = false
    }
}
