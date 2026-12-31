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
 * - Edge 免费真人神经语音（国内零代理直连）
 * - 定向绑定外部 TTS 引擎（如 MultiTTS，不改系统默认设置，对其他 App 零影响）
 *   * 监听器与 AudioAttributes 必须在 OnInitListener(SUCCESS) 回调内设置，防止 ColorOS/OriginOS 丢弃回调
 *   * 首次冷启动最多等待 6000ms（适配 454MB~2GB 语音模型加载），期间绝不中途 reload 杀进程
 * - 内置离线 Kokoro 中文音色兜底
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
    private var initStatus: Int = -999
    @Volatile
    private var lastErrorDetail: String? = null
    @Volatile
    private var tts: TextToSpeech? = null
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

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
        initStatus = -999
        lastErrorDetail = null

        var callbackAttached = false
        val attachOnReady: (TextToSpeech) -> Unit = { engine ->
            if (!callbackAttached) {
                callbackAttached = true
                // ColorOS / OriginOS / 部分定制 ROM 必须在 onInit(SUCCESS) 内设置属性与回调才可靠触发
                try {
                    engine.setAudioAttributes(mediaAttrs)
                } catch (_: Throwable) {}
                try {
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            utteranceId?.let { pending.remove(it)?.complete(true) }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            lastErrorDetail = "引擎合成错误（请确认已选中音色）"
                            utteranceId?.let { pending.remove(it)?.complete(false) }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            lastErrorDetail = "引擎合成错误（错误码 $errorCode），请打开 MultiTTS 确认已选音色"
                            utteranceId?.let { pending.remove(it)?.complete(false) }
                        }
                    })
                } catch (_: Throwable) {}
                configureChineseLocaleSoft(engine)
            }
        }

        val listener = TextToSpeech.OnInitListener { status ->
            initStatus = status
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                if (engine != null) {
                    attachOnReady(engine)
                }
                ready = true
            } else {
                lastErrorDetail = "引擎初始化失败（状态码 $status）"
            }
            initFinished = true
        }

        val created = try {
            if (targetPackage.isNotBlank()) {
                TextToSpeech(appContext, listener, targetPackage)
            } else {
                TextToSpeech(appContext, listener)
            }
        } catch (t: Throwable) {
            lastErrorDetail = "无法启动引擎：${t.message ?: "未知错误"}"
            initFinished = true
            null
        }
        tts = created
        // 防止极少数 ROM 同步触发 onInit 时 tts 尚未赋值而跳过监听器绑定
        if (created != null && ready && !callbackAttached) {
            attachOnReady(created)
        }
    }

    private fun configureChineseLocaleSoft(engine: TextToSpeech) {
        try {
            val resZh = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
            if (resZh == TextToSpeech.LANG_MISSING_DATA || resZh == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.CHINESE)
            }
        } catch (_: Throwable) {
            // 部分社区版外部引擎自行管理语言，忽略异常
        }
    }

    fun reload(targetPackage: String) {
        val clean = targetPackage.trim()
        // 正在冷加载同一个引擎时绝不销毁重建，避免死循环杀掉刚拉起的 MultiTTS
        if (clean == boundPackage && (!initFinished || (ready && tts != null))) return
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
                if (targetPkg != boundPackage || (initFinished && (!ready || tts == null))) {
                    reload(targetPkg)
                }
                val (ok, _) = speakBlockingWithReason(clean)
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

    suspend fun speakBlocking(text: String, timeoutMs: Long = 10_000L): Boolean =
        speakBlockingWithReason(text, timeoutMs).first

    /**
     * 带精确诊断原因的同步播报，用于设置页「试听」定位 MultiTTS 超时/未选音色/后台拦截问题。
     */
    suspend fun speakBlockingWithReason(
        text: String,
        timeoutMs: Long = 10_000L
    ): Pair<Boolean, String?> {
        val clean = text.trim()
        if (clean.isEmpty()) return false to "空文本"

        var engine = tts
        if (engine == null) {
            initEngine(boundPackage)
            engine = tts ?: return false to (lastErrorDetail ?: "无法创建 TTS 引擎实例")
        }

        // 首次唤醒最多等待 6000ms（适配 MultiTTS 首次加载 454MB~2GB 本地语音包）
        var waited = 0L
        while (!initFinished && waited < 6000L) {
            delay(100L)
            waited += 100L
        }
        if (!initFinished) {
            return false to "外部引擎唤醒超时（6s），请在系统应用管理中允许关联启动和后台运行"
        }
        if (!ready) {
            val detail = lastErrorDetail ?: "初始化失败（状态码 $initStatus）"
            return false to detail
        }

        val id = "zh_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        pending[id] = deferred

        return try {
            lastErrorDetail = null
            runCatching { engine.setSpeechRate(1.02f) }
            val rc = engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, id)
            if (rc != TextToSpeech.SUCCESS) {
                pending.remove(id)
                return false to "引擎 speak 返回错误（码 $rc），请打开 MultiTTS 确认已选定音色"
            }
            val finished = withTimeoutOrNull(timeoutMs) { deferred.await() }
            when (finished) {
                true -> true to null
                false -> false to (lastErrorDetail ?: "引擎合成失败，请确认 MultiTTS 内已导入并选中音色")
                null -> false to "等待引擎发声超时（${timeoutMs / 1000}s），可能模型仍在加载或被省电冻结"
            }
        } catch (t: Throwable) {
            false to "调用异常：${t.message ?: "未知错误"}"
        } finally {
            pending.remove(id)
        }
    }

    private fun stopInternalSystemOnly() {
        try { tts?.stop() } catch (_: Throwable) {}
        pending.values.forEach { it.complete(false) }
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
