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
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.sqrt

data class VadTurnResult(
    val transcript: String,
    val wavFile: File
)

/**
 * 免手 / 单次语音活动检测录音器：
 * - 实时输出归一化 RMS 振幅（0..1）驱动 VoiceOrb 呼吸动效
 * - 累积多句 endpoint 结果（绝不因停顿换气清空前半句）
 * - 结束时冲刷 500ms 静音，确保句尾单词完整识别
 * - 30s 安全上限 + 自动清理旧 turn_*.wav（仅保留最新 5 个）
 * - 所有回调统一切回 Dispatchers.Main，避免后台线程直接修改 Compose 状态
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
    @Volatile
    private var deliverOnEarlyStop = false

    private fun pruneOldTurnFiles(turnDir: File, keepCount: Int = 5) {
        runCatching {
            val files = turnDir.listFiles { f -> f.isFile && f.name.startsWith("turn_") && f.name.endsWith(".wav") }
                ?.sortedByDescending { it.lastModified() }
                ?: return
            files.drop(keepCount).forEach { runCatching { it.delete() } }
        }
    }

    @SuppressLint("MissingPermission")
    fun startTurn(
        onComplete: (VadTurnResult) -> Unit,
        onError: (String) -> Unit
    ) {
        if (active) return
        active = true
        deliverOnEarlyStop = false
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
                withContext(Dispatchers.Main) {
                    onError("无法打开麦克风：${e.message}")
                }
                return@launch
            }

            val asr = try {
                SherpaStreamingAsr(context, sr)
            } catch (_: Throwable) {
                null
            }

            val turnDir = File(context.filesDir, "turns").apply { mkdirs() }
            pruneOldTurnFiles(turnDir, keepCount = 5)
            val wavFile = File(turnDir, "turn_${System.currentTimeMillis()}.wav")
            val writer = WavFileWriter(wavFile, sr, 1)
            val buf = ShortArray(1600) // 100ms

            val finalizedParts = mutableListOf<String>()
            var currentPartial = ""
            var speechMs = 0L
            var silenceMs = 0L
            var totalMs = 0L
            var runtimeError: String? = null

            fun combinedText(): String =
                (finalizedParts + listOfNotNull(currentPartial.takeIf { it.isNotBlank() }))
                    .joinToString(" ")
                    .trim()

            try {
                rec.startRecording()
                while (isActive && active) {
                    val read = rec.read(buf, 0, buf.size)
                    if (read <= 0) continue

                    writer.appendSamples(buf, read)
                    totalMs += (read * 1000L) / sr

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
                        if (upd.isEndpoint) {
                            val finished = upd.text.ifBlank { currentPartial }.trim()
                            if (finished.isNotEmpty()) finalizedParts.add(finished)
                            currentPartial = ""
                        } else if (upd.text.isNotBlank()) {
                            currentPartial = upd.text.trim()
                        }
                        _partialText.value = combinedText()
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

                    if (totalMs >= 30_000L) {
                        break
                    }
                }

                // 若有效开口且并非用户主动挂断，冲刷 500ms 静音吐出句尾单词
                if (asr != null && speechMs >= 300L && (active || deliverOnEarlyStop)) {
                    val silenceFlush = ShortArray(sr / 2)
                    val upd = asr.feedPcm(silenceFlush, silenceFlush.size)
                    val tail = upd.text.ifBlank { currentPartial }.trim()
                    if (tail.isNotEmpty()) {
                        finalizedParts.add(tail)
                        currentPartial = ""
                    }
                }
            } catch (e: Throwable) {
                runtimeError = e.message ?: "录音中断"
            } finally {
                val cancelledWithoutDelivery = !active && !deliverOnEarlyStop
                try { rec.stop() } catch (_: Throwable) {}
                try { rec.release() } catch (_: Throwable) {}
                try { writer.finish() } catch (_: Throwable) {}
                try { asr?.release() } catch (_: Throwable) {}
                _amplitude.value = 0f
                active = false
                deliverOnEarlyStop = false
                if (cancelledWithoutDelivery) {
                    runCatching { wavFile.delete() }
                }
            }

            if (runtimeError != null) {
                runCatching { wavFile.delete() }
                withContext(Dispatchers.Main) {
                    onError(runtimeError)
                }
                return@launch
            }

            if (!wavFile.exists()) {
                return@launch
            }

            val transcript = combinedText()
            if (speechMs >= 300L) {
                withContext(Dispatchers.Main) {
                    onComplete(VadTurnResult(transcript, wavFile))
                }
            } else {
                runCatching { wavFile.delete() }
                withContext(Dispatchers.Main) {
                    onError("没听清，可以再说一遍")
                }
            }
        }
    }

    fun stopEarly(deliverIfSpeech: Boolean = false) {
        deliverOnEarlyStop = deliverIfSpeech
        active = false
    }
}
