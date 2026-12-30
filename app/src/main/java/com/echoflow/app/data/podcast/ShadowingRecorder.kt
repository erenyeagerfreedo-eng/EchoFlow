package com.echoflow.app.data.podcast

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.echoflow.app.data.caption.WavFileWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Lightweight 16kHz mono shadowing recorder for "原声 ↔ 自己" alternating comparison.
 */
class ShadowingRecorder(private val scope: CoroutineScope) {
    private var job: Job? = null
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var recording = false

    @SuppressLint("MissingPermission")
    fun start(destFile: File, onError: (String) -> Unit) {
        if (recording) return
        recording = true
        job = scope.launch(Dispatchers.IO) {
            val sr = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(sr)
            val rec = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sr,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            } catch (e: Exception) {
                recording = false
                onError(e.message ?: "无法启动跟读录音")
                return@launch
            }
            audioRecord = rec
            val writer = WavFileWriter(destFile, sr, 1)
            val buf = ShortArray(1600)
            try {
                rec.startRecording()
                while (isActive && recording) {
                    val read = rec.read(buf, 0, buf.size)
                    if (read > 0) writer.appendSamples(buf, read)
                }
            } catch (e: Exception) {
                onError(e.message ?: "跟读录音中断")
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                try { rec.release() } catch (_: Exception) {}
                try { writer.finish() } catch (_: Exception) {}
                audioRecord = null
                recording = false
            }
        }
    }

    fun stop() {
        recording = false
        job?.cancel()
        job = null
    }
}
