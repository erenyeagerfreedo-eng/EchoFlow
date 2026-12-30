package com.echoflow.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 独立的中文语音播报器（走媒体/蓝牙耳机通道），
 * 专用于「三明治精听」第 2 步直接读出中文翻译。
 */
class ChineseVoiceSpeaker(context: Context) {
    private val appContext = context.applicationContext
    @Volatile
    private var ready = false
    @Volatile
    private var initFinished = false
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private val mediaAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val tts: TextToSpeech? = try {
        TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = configureChineseLocale()
            }
            initFinished = true
        }
    } catch (_: Throwable) {
        initFinished = true
        null
    }

    init {
        try {
            tts?.setAudioAttributes(mediaAttrs)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { pending.remove(it)?.complete(Unit) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { pending.remove(it)?.complete(Unit) }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    utteranceId?.let { pending.remove(it)?.complete(Unit) }
                }
            })
        } catch (_: Throwable) {}
    }

    private fun configureChineseLocale(): Boolean {
        val engine = tts ?: return false
        return try {
            val resZh = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
            if (resZh != TextToSpeech.LANG_MISSING_DATA && resZh != TextToSpeech.LANG_NOT_SUPPORTED) {
                true
            } else {
                val resAlt = engine.setLanguage(Locale.CHINESE)
                resAlt != TextToSpeech.LANG_MISSING_DATA && resAlt != TextToSpeech.LANG_NOT_SUPPORTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun speakBlocking(text: String, timeoutMs: Long = 8000L) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val engine = tts ?: return

        // 首次使用等待引擎初始化（最多 1500ms）
        var waited = 0L
        while (!initFinished && waited < 1500L) {
            delay(80L)
            waited += 80L
        }
        if (!ready) {
            ready = configureChineseLocale()
        }
        if (!ready) return

        val id = "zh_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Unit>()
        pending[id] = deferred

        try {
            engine.setSpeechRate(1.05f)
            val rc = engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, id)
            if (rc != TextToSpeech.SUCCESS) {
                pending.remove(id)
                return
            }
            withTimeoutOrNull(timeoutMs) {
                deferred.await()
            }
        } catch (_: Throwable) {
            // 忽略系统 TTS 异常，确保三明治流程继续推进
        } finally {
            pending.remove(id)
        }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (_: Throwable) {}
        pending.values.forEach { it.complete(Unit) }
        pending.clear()
    }

    fun shutdown() {
        stop()
        try {
            tts?.shutdown()
        } catch (_: Throwable) {}
    }
}
