package com.echoflow.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.ChineseTtsEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 统一中文语音播报调度器（走媒体/蓝牙耳机通道）：
 * - 支持 Edge 免费真人神经语音（国内零代理直连）
 * - 支持定向绑定外部 TTS 引擎（如 MultiTTS，不改系统默认设置，对其他 App 零影响）
 * - 支持内置离线 Kokoro 中文音色兜底
 */
class ChineseVoiceSpeaker(context: Context, initialPackage: String = "") {
    private val appContext = context.applicationContext
    @Volatile
    private var boundPackage: String = initialPackage.trim()
    @Volatile
    private var ready = false
    @Volatile
    private var initFinished = false
    @Volatile
    private var tts: TextToSpeech? = null
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private val mediaAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    init {
        initEngine(boundPackage)
    }

    private fun initEngine(targetPackage: String) {
        ready = false
        initFinished = false
        val listener = TextToSpeech.OnInitListener { status ->
            if (status == TextToSpeech.SUCCESS) {
                // 兼容部分社区版 MultiTTS 返回非常规 setLanguage 状态码：初始化成功即放行发声
                configureChineseLocaleSoft()
                ready = true
            }
            initFinished = true
        }
        tts = try {
            val engine = if (targetPackage.isNotBlank()) {
                TextToSpeech(appContext, listener, targetPackage)
            } else {
                TextToSpeech(appContext, listener)
            }
            engine.setAudioAttributes(mediaAttrs)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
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
            engine
        } catch (_: Throwable) {
            initFinished = true
            null
        }
    }

    private fun configureChineseLocaleSoft() {
        val engine = tts ?: return
        try {
            val resZh = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
            if (resZh == TextToSpeech.LANG_MISSING_DATA || resZh == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.CHINESE)
            }
        } catch (_: Throwable) {
            // 部分外部引擎自行管理音色语言，忽略异常
        }
    }

    fun reload(targetPackage: String) {
        val clean = targetPackage.trim()
        if (clean == boundPackage && ready && tts != null) return
        stopInternalSystemOnly()
        runCatching { tts?.shutdown() }
        tts = null
        boundPackage = clean
        initEngine(clean)
    }

    fun listInstalledEngines(): List<Pair<String, String>> {
        return try {
            val probe = tts ?: TextToSpeech(appContext) {}
            val engines = probe.engines.orEmpty()
                .map { it.name to (it.label.ifBlank { it.name }) }
                .distinctBy { it.first }
                .sortedByDescending { (pkg, label) ->
                    pkg.contains("multitts", true) || label.contains("multitts", true)
                }
            if (tts == null) runCatching { probe.shutdown() }
            engines
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun detectMultiTtsPackage(): String? {
        return listInstalledEngines().firstOrNull { (pkg, label) ->
            pkg.contains("multitts", true) || label.contains("multitts", true)
        }?.first
    }

    fun currentBoundPackage(): String = boundPackage

    /**
     * 统一中文播报入口：按用户设置自动调度 Edge / 外部引擎(MultiTTS) / 内置 Kokoro，并内置降级兜底。
     */
    suspend fun speakChineseUnified(
        text: String,
        settings: AppSettings,
        kokoroTts: TtsSpeaker?
    ): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        return when (ChineseTtsEngine.fromId(settings.chineseTtsEngine)) {
            ChineseTtsEngine.EXTERNAL -> {
                val targetPkg = settings.externalTtsPackage.ifBlank { detectMultiTtsPackage().orEmpty() }
                if (targetPkg != boundPackage || !ready || tts == null) {
                    reload(targetPkg)
                }
                val ok = speakBlocking(clean)
                if (ok) true
                else if (EdgeTtsClient.speakBlocking(appContext, clean, settings.edgeChineseVoice)) true
                else kokoroTts?.speakChineseBlocking(clean, settings.chineseVoiceId) == true
            }
            ChineseTtsEngine.EDGE -> {
                if (EdgeTtsClient.speakBlocking(appContext, clean, settings.edgeChineseVoice)) true
                else if (kokoroTts?.speakChineseBlocking(clean, settings.chineseVoiceId) == true) true
                else speakBlocking(clean)
            }
            ChineseTtsEngine.BUILTIN -> {
                if (kokoroTts?.speakChineseBlocking(clean, settings.chineseVoiceId) == true) true
                else speakBlocking(clean)
            }
        }
    }

    suspend fun speakBlocking(text: String, timeoutMs: Long = 9000L): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false

        var engine = tts
        if (engine == null) {
            initEngine(boundPackage)
            engine = tts ?: return false
        }

        // 首次使用等待引擎初始化（最多 2400ms，适配 MultiTTS 首次冷唤醒）
        var waited = 0L
        while (!initFinished && waited < 2400L) {
            delay(80L)
            waited += 80L
        }
        if (!ready) {
            // 若被国产 ROM 冻结，重连一次
            reload(boundPackage)
            waited = 0L
            while (!initFinished && waited < 2000L) {
                delay(80L)
                waited += 80L
            }
            engine = tts ?: return false
        }
        if (!ready) return false

        val id = "zh_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Unit>()
        pending[id] = deferred

        return try {
            engine.setSpeechRate(1.02f)
            val rc = engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, id)
            if (rc != TextToSpeech.SUCCESS) {
                pending.remove(id)
                // 失败重试一次重连（应对进程被系统回收）
                reload(boundPackage)
                var retryWait = 0L
                while (!initFinished && retryWait < 1800L) {
                    delay(80L)
                    retryWait += 80L
                }
                val retryEngine = tts ?: return false
                if (!ready) return false
                val retryId = "zh_${UUID.randomUUID()}"
                val retryDef = CompletableDeferred<Unit>()
                pending[retryId] = retryDef
                val retryRc = retryEngine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, retryId)
                if (retryRc != TextToSpeech.SUCCESS) {
                    pending.remove(retryId)
                    return false
                }
                withTimeoutOrNull(timeoutMs) { retryDef.await() }
                true
            } else {
                withTimeoutOrNull(timeoutMs) { deferred.await() }
                true
            }
        } catch (_: Throwable) {
            false
        } finally {
            pending.remove(id)
        }
    }

    private fun stopInternalSystemOnly() {
        try { tts?.stop() } catch (_: Throwable) {}
        pending.values.forEach { it.complete(Unit) }
        pending.clear()
    }

    fun stop() {
        EdgeTtsClient.stop()
        stopInternalSystemOnly()
    }

    fun shutdown() {
        stop()
        try { tts?.shutdown() } catch (_: Throwable) {}
        tts = null
    }
}
