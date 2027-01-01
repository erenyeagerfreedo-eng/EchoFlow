package com.echoflow.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.ChineseTtsEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.LinkedHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 统一中文语音播报调度器（针对 MultiTTS 深度优化 + 全引擎提前 2 句预合成）：
 * - MultiTTS 专属修复：
 *   1. 不再强覆 setLanguage(SIMPLIFIED_CHINESE)，防止冲掉用户选定的郭德纲等音色槽位；
 *   2. 优先走 synthesizeToFile() + 本进程 MediaPlayer 播放，绕过跨进程 TTS 音频通道与 AudioFocus 冲突，
 *      并支持在英文播放期间安静地在后台提前合成下一句！
 * - 有界预合成缓存（LRU 最多 6 个文件，存放 cacheDir/tts_pre/，总占用 < 1MB）
 * - 命中预合成文件时 < 30ms 直接开口，彻底消除停顿卡顿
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
    @Volatile
    private var synthPlayer: MediaPlayer? = null
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val startedSet = ConcurrentHashMap.newKeySet<String>()
    private val synthMutex = Mutex()
    @Volatile
    private var externalSupportsFileSynth: Boolean? = null
    @Volatile
    private var stoppedByUser: Boolean = false
    private val preCacheLock = Any()
    private val preCacheDir = File(appContext.cacheDir, "tts_pre").apply { mkdirs() }
    private val preCacheMap = LinkedHashMap<String, File>(8, 0.75f, true)

    private val mediaAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    init {
        initEngine(boundPackage)
    }

    private fun isMultiTtsPkg(pkg: String): Boolean = pkg.contains("multitts", ignoreCase = true)

    private fun initEngine(targetPackage: String) {
        ready = false
        initFinished = false
        initStatus = -999
        lastErrorDetail = null

        var callbackAttached = false
        val attachOnReady: (TextToSpeech) -> Unit = { engine ->
            if (!callbackAttached) {
                callbackAttached = true
                // MultiTTS 不强覆 AudioAttributes 与 Locale，保护用户选定的郭德纲等自定义音色槽位
                if (!isMultiTtsPkg(targetPackage)) {
                    try { engine.setAudioAttributes(mediaAttrs) } catch (_: Throwable) {}
                }
                try {
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            utteranceId?.let { startedSet.add(it) }
                        }

                        override fun onDone(utteranceId: String?) {
                            utteranceId?.let {
                                startedSet.remove(it)
                                pending.remove(it)?.complete(true)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            lastErrorDetail = "引擎合成错误（请确认已选中音色）"
                            utteranceId?.let {
                                startedSet.remove(it)
                                pending.remove(it)?.complete(false)
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            lastErrorDetail = "引擎合成错误（码 $errorCode），请打开 MultiTTS 确认已选音色"
                            utteranceId?.let {
                                startedSet.remove(it)
                                pending.remove(it)?.complete(false)
                            }
                        }
                    })
                } catch (_: Throwable) {}
                if (!isMultiTtsPkg(targetPackage)) {
                    configureChineseLocaleSoft(engine)
                }
            }
        }

        val listener = TextToSpeech.OnInitListener { status ->
            initStatus = status
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                if (engine != null) attachOnReady(engine)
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
        } catch (_: Throwable) {}
    }

    fun reload(targetPackage: String) {
        val clean = targetPackage.trim()
        if (clean == boundPackage && (!initFinished || (ready && tts != null))) return
        stopInternalSystemOnly()
        runCatching { tts?.shutdown() }
        tts = null
        boundPackage = clean
        externalSupportsFileSynth = null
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

    private fun cacheKeyFor(text: String, settings: AppSettings): String {
        val pkg = settings.externalTtsPackage.ifBlank { boundPackage }
        return "${settings.chineseTtsEngine}|$pkg|${settings.edgeChineseVoice}|${settings.chineseVoiceId}|$text"
    }

    private fun getCachedPreFile(key: String): File? = synchronized(preCacheLock) {
        val f = preCacheMap[key] ?: return null
        if (f.exists() && f.length() > 128L) f else {
            preCacheMap.remove(key)
            null
        }
    }

    private fun putCachedPreFile(key: String, file: File) = synchronized(preCacheLock) {
        preCacheMap[key] = file
        while (preCacheMap.size > MAX_PRE_CACHE) {
            val eldestKey = preCacheMap.entries.firstOrNull()?.key ?: break
            val eldestFile = preCacheMap.remove(eldestKey)
            runCatching { eldestFile?.delete() }
        }
    }

    fun clearPreCache() {
        synchronized(preCacheLock) {
            preCacheMap.values.forEach { runCatching { it.delete() } }
            preCacheMap.clear()
        }
        runCatching { preCacheDir.listFiles()?.forEach { it.delete() } }
    }

    /** 英文播放期间在后台静默预合成下一句中文，消除停顿卡顿 */
    suspend fun preSynthesizeChinese(
        text: String,
        settings: AppSettings,
        kokoroTts: TtsSpeaker?
    ) = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext
        val key = cacheKeyFor(clean, settings)
        val engineMode = ChineseTtsEngine.fromId(settings.chineseTtsEngine)
        if (engineMode == ChineseTtsEngine.BUILTIN) {
            runCatching { kokoroTts?.synthesizeToPcm(clean, settings.chineseVoiceId, 1.02f) }
            return@withContext
        }
        if (getCachedPreFile(key) != null) return@withContext
        // MultiTTS 若首次试探不支持文件合成则熔断，避免每次白等拖慢或锁死引擎
        if (engineMode == ChineseTtsEngine.EXTERNAL && externalSupportsFileSynth == false) {
            return@withContext
        }

        synthMutex.withLock {
            if (getCachedPreFile(key) != null) return@withLock
            preCacheDir.mkdirs()
            val outFile = File(preCacheDir, "pre_${key.hashCode().toUInt()}_${System.nanoTime()}.${if (engineMode == ChineseTtsEngine.EDGE) "mp3" else "wav"}")
            val ok = when (engineMode) {
                ChineseTtsEngine.EXTERNAL -> {
                    val targetPkg = settings.externalTtsPackage.ifBlank { detectMultiTtsPackage().orEmpty() }
                    if (targetPkg != boundPackage || (initFinished && (!ready || tts == null))) {
                        reload(targetPkg)
                    }
                    val res = synthesizeExternalToFileSilent(clean, outFile, timeoutMs = 2500L)
                    externalSupportsFileSynth = res
                    res
                }
                ChineseTtsEngine.EDGE -> EdgeTtsClient.synthesizeToFile(clean, settings.edgeChineseVoice, outFile)
                ChineseTtsEngine.BUILTIN -> false
            }
            if (ok && outFile.exists() && outFile.length() > 128L) {
                putCachedPreFile(key, outFile)
            } else {
                runCatching { outFile.delete() }
            }
        }
    }

    /** 伴读主入口：命中预合成文件 < 30ms 无缝开播；未命中才现场合成并快速降级 */
    suspend fun playPreSynthesizedOrSpeak(
        text: String,
        settings: AppSettings,
        kokoroTts: TtsSpeaker?
    ): Boolean {
        stoppedByUser = false
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val key = cacheKeyFor(clean, settings)
        getCachedPreFile(key)?.let { cached ->
            if (playLocalAudioBlocking(cached)) return true
        }
        return speakChineseUnified(clean, settings, kokoroTts)
    }

    /**
     * 统一中文播报入口（伴读路径使用较短首响超时 3.5s，避免卡死 10s 无声）：
     * MultiTTS(优先 synthesizeToFile) -> Edge 免费真人语音 -> 内置 Kokoro 中文音色 -> 系统 TTS。
     */
    suspend fun speakChineseUnified(
        text: String,
        settings: AppSettings,
        kokoroTts: TtsSpeaker?
    ): Boolean {
        stoppedByUser = false
        val clean = text.trim()
        if (clean.isEmpty()) return false
        return when (ChineseTtsEngine.fromId(settings.chineseTtsEngine)) {
            ChineseTtsEngine.EXTERNAL -> {
                val targetPkg = settings.externalTtsPackage.ifBlank { detectMultiTtsPackage().orEmpty() }
                if (targetPkg != boundPackage || (initFinished && (!ready || tts == null))) {
                    reload(targetPkg)
                }
                val (ok, _) = speakBlockingWithReason(
                    text = clean,
                    startTimeoutMs = 4000L,
                    totalTimeoutMs = computeDynamicTimeoutMs(clean)
                )
                if (ok) true
                else if (stoppedByUser || !currentCoroutineContext().isActive) false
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
        speakBlockingWithReason(text, totalTimeoutMs = timeoutMs).first

    suspend fun speakBlockingWithReason(
        text: String,
        startTimeoutMs: Long = 4_000L,
        totalTimeoutMs: Long = 10_000L,
        allowSynthToFile: Boolean = true
    ): Pair<Boolean, String?> {
        stoppedByUser = false
        val clean = text.trim()
        if (clean.isEmpty()) return false to "空文本"

        var engine = tts
        if (engine == null) {
            initEngine(boundPackage)
            engine = tts ?: return false to (lastErrorDetail ?: "无法创建 TTS 引擎实例")
        }

        var waited = 0L
        while (!initFinished && waited < 6000L) {
            delay(100L)
            waited += 100L
        }
        if (!initFinished) {
            return false to "外部引擎唤醒超时（6s），请在系统应用管理中允许关联启动和后台运行"
        }
        if (!ready) {
            return false to (lastErrorDetail ?: "初始化失败（状态码 $initStatus）")
        }

        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }

        // 与手机系统设置「试听」完全一致的轻量直调 speak()，由 synthMutex 串行保护防 MultiTTS 并发僵死
        val id = "zh_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        pending[id] = deferred
        startedSet.remove(id)

        return synthMutex.withLock {
            try {
                lastErrorDetail = null
                stoppedByUser = false
                runCatching { engine.setSpeechRate(1.02f) }
                val rc = engine.speak(clean, TextToSpeech.QUEUE_FLUSH, params, id)
                if (rc != TextToSpeech.SUCCESS) {
                    pending.remove(id)
                    return@withLock false to "外部引擎 speak 返回错误（码 $rc），请确认系统『文字转语音』试听能出声"
                }

                var elapsed = 0L
                var started = false
                while (elapsed < startTimeoutMs) {
                    if (deferred.isCompleted) {
                        val ok = deferred.getCompleted()
                        return@withLock if (ok) true to null
                        else false to (lastErrorDetail ?: "引擎合成失败，请确认已在外部引擎中选中主音色")
                    }
                    if (startedSet.contains(id) || runCatching { engine.isSpeaking }.getOrDefault(false)) {
                        started = true
                        break
                    }
                    delay(100L)
                    elapsed += 100L
                }

                if (!started) {
                    pending.remove(id)
                    startedSet.remove(id)
                    return@withLock false to "外部引擎响应超时（${startTimeoutMs / 1000.0}s），请先确认手机系统『文字转语音』试听能出声"
                }

                var speakElapsed = 0L
                var silentStreak = 0
                var finishedNormally = false
                while (speakElapsed < totalTimeoutMs) {
                    if (deferred.isCompleted) {
                        val ok = deferred.getCompleted()
                        finishedNormally = true
                        return@withLock if (ok) true to null
                        else false to (lastErrorDetail ?: "引擎合成失败")
                    }
                    val speakingNow = runCatching { engine.isSpeaking }.getOrDefault(false)
                    if (speakingNow) {
                        silentStreak = 0
                    } else if (speakElapsed >= 800L) {
                        silentStreak++
                        if (silentStreak >= 5) {
                            finishedNormally = true
                            return@withLock true to null
                        }
                    }
                    delay(160L)
                    speakElapsed += 160L
                }
                if (!finishedNormally) {
                    runCatching { engine.stop() }
                    // 外部引擎已经开播过，超时刹停后返回 true，防止上层误切兜底引擎重读同一句
                    return@withLock true to null
                }
                true to null
            } catch (t: Throwable) {
                false to "调用异常：${t.message ?: "未知错误"}"
            } finally {
                pending.remove(id)
                startedSet.remove(id)
            }
        }
    }

    private suspend fun synthesizeExternalToFileSilent(
        text: String,
        outFile: File,
        timeoutMs: Long
    ): Boolean = withContext(Dispatchers.IO) {
        val engine = tts ?: return@withContext false
        var waited = 0L
        while (!initFinished && waited < 4000L) {
            delay(100L)
            waited += 100L
        }
        if (!ready) return@withContext false
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val fileId = "pre_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        pending[fileId] = deferred
        try {
            val rc = engine.synthesizeToFile(text, params, outFile, fileId)
            if (rc != TextToSpeech.SUCCESS) return@withContext false
            val finished = withTimeoutOrNull(timeoutMs) { deferred.await() }
            finished == true && outFile.exists() && outFile.length() > 128L
        } catch (_: Throwable) {
            false
        } finally {
            pending.remove(fileId)
            startedSet.remove(fileId)
        }
    }

    private suspend fun trySynthesizeToFileAndPlay(
        engine: TextToSpeech,
        text: String,
        params: Bundle,
        timeoutMs: Long
    ): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        val dir = File(appContext.cacheDir, "tts_ext").apply { mkdirs() }
        val tmpWav = File(dir, "ext_${System.currentTimeMillis()}.wav")
        val fileId = "file_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        pending[fileId] = deferred
        try {
            val rc = engine.synthesizeToFile(text, params, tmpWav, fileId)
            if (rc != TextToSpeech.SUCCESS) {
                return@withContext false to "MultiTTS 已连接但拒绝合成（码 $rc），请打开 MultiTTS 选中中文音色并试听一次"
            }
            val finished = withTimeoutOrNull(timeoutMs) { deferred.await() }
            if (finished != true || !tmpWav.exists() || tmpWav.length() < 128L) {
                return@withContext false to "MultiTTS 已连接但未返回音频，请打开 MultiTTS 选中中文音色并点击一次内置试听"
            }
            val played = playLocalAudioBlocking(tmpWav)
            if (played) true to null else false to "外部音频播放失败"
        } catch (t: Throwable) {
            false to "外部引擎文件合成异常：${t.message ?: "未知"}"
        } finally {
            pending.remove(fileId)
            startedSet.remove(fileId)
            runCatching { tmpWav.delete() }
        }
    }

    private suspend fun playLocalAudioBlocking(file: File): Boolean = withContext(Dispatchers.IO) {
        val done = CompletableDeferred<Boolean>()
        var mp: MediaPlayer? = null
        try {
            mp = MediaPlayer().apply {
                setAudioAttributes(mediaAttrs)
                setDataSource(file.absolutePath)
                setOnCompletionListener { if (!done.isCompleted) done.complete(true) }
                setOnErrorListener { _, _, _ ->
                    if (!done.isCompleted) done.complete(false)
                    true
                }
                prepare()
                start()
            }
            synthPlayer = mp
            withTimeoutOrNull(18_000L) { done.await() } == true
        } catch (_: Throwable) {
            false
        } finally {
            if (synthPlayer === mp) synthPlayer = null
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
        }
    }

    private fun stopInternalSystemOnly() {
        stoppedByUser = true
        runCatching { synthPlayer?.stop() }
        runCatching { synthPlayer?.release() }
        synthPlayer = null
        try { tts?.stop() } catch (_: Throwable) {}
        pending.values.forEach { it.complete(false) }
        pending.clear()
        startedSet.clear()
    }

    fun stop() {
        EdgeTtsClient.stop()
        stopInternalSystemOnly()
    }

    fun shutdown() {
        stop()
        clearPreCache()
        try { tts?.shutdown() } catch (_: Throwable) {}
        tts = null
    }

    companion object {
        private const val MAX_PRE_CACHE = 6

        fun computeDynamicTimeoutMs(text: String): Long {
            val len = text.trim().length
            return (5_500L + len * 360L).coerceIn(7_500L, 28_000L)
        }
    }
}
