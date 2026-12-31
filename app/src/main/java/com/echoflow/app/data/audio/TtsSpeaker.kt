package com.echoflow.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.util.LruCache
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class HonestPlaybackTracker {
    private var accumulatedMs: Long = 0L

    fun recordElapsedMs(deltaMs: Long): Int {
        if (deltaMs <= 0L) return 0
        accumulatedMs += deltaMs
        val wholeSeconds = (accumulatedMs / 1000L).toInt()
        accumulatedMs %= 1000L
        return wholeSeconds
    }

    fun reset() {
        accumulatedMs = 0L
    }

    companion object {
        fun formatGoalProgress(totalSeconds: Int, goalMinutes: Int): String {
            val safe = totalSeconds.coerceAtLeast(0)
            val m = safe / 60
            val s = safe % 60
            return if (m == 0) {
                "${s}s / ${goalMinutes}m"
            } else if (m < 10 && s > 0) {
                "${m}m ${s}s / ${goalMinutes}m"
            } else {
                "${m}m / ${goalMinutes}m"
            }
        }

        fun formatTotalListenShort(totalSeconds: Int): String {
            val safe = totalSeconds.coerceAtLeast(0)
            return when {
                safe == 0 -> "0m"
                safe < 60 -> "${safe}s"
                safe < 3600 -> "${safe / 60}m"
                else -> String.format(Locale.US, "%.1fh", safe / 3600.0)
            }
        }

        fun formatTotalListenDetail(totalSeconds: Int): String {
            val safe = totalSeconds.coerceAtLeast(0)
            return when {
                safe == 0 -> "0 分钟"
                safe < 60 -> "${safe} 秒"
                safe < 3600 -> "${safe / 60} 分钟"
                else -> String.format(Locale.US, "%.1f 小时", safe / 3600.0)
            }
        }
    }
}

/**
 * 中英双语离线神经 TTS 引擎（kokoro-int8-multi-lang-v1_0，53 音色含美音/英音/中文晓晓/云希等）：
 * - generationId 代际令牌：连点 10 次也立刻秒停旧 AudioTrack，彻底杜绝叠音混乱
 * - synthMutex 串行推理 + 4 线程加速：零并发抢占 CPU
 * - 严格有界 8MB LruCache PCM 缓存：重复点击气泡/短句瞬播，且内存永不暴涨
 */
class TtsSpeaker(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initMutex = Mutex()
    private val synthMutex = Mutex()
    private val generationId = AtomicLong(0L)

    // 有界 8MB 内存缓存（按实际 PCM 字节数计费，自动淘汰最久未用）
    private val pcmCache = object : LruCache<String, Pair<ShortArray, Int>>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Pair<ShortArray, Int>): Int = value.first.size * 2
    }

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isPreparing = MutableStateFlow(false)
    val isPreparing: StateFlow<Boolean> = _isPreparing.asStateFlow()

    private val _currentPlayingId = MutableStateFlow<String?>(null)
    val currentPlayingId: StateFlow<String?> = _currentPlayingId.asStateFlow()

    private val _offlineReady = MutableStateFlow(false)
    val offlineReady: StateFlow<Boolean> = _offlineReady.asStateFlow()

    @Volatile
    private var offlineTts: OfflineTts? = null
    @Volatile
    private var offlineInitAttempted = false
    @Volatile
    private var systemTtsReady = false
    @Volatile
    private var speed: Float = 1.0f
    @Volatile
    private var defaultSpeakerId: Int = KokoroVoice.BELLA.sid
    @Volatile
    private var activeJob: Job? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
    @Volatile
    private var onDoneCallback: (() -> Unit)? = null

    private val mediaAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val systemTts: TextToSpeech? = try {
        TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                systemTtsReady = configureSystemLocale()
            }
        }
    } catch (_: Throwable) {
        null
    }

    init {
        try {
            systemTts?.setAudioAttributes(mediaAttrs)
            systemTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { _isSpeaking.value = true }
                override fun onDone(utteranceId: String?) {
                    if (activeJob == null && utteranceId?.startsWith("final_") == true) markIdle()
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (activeJob == null) markIdle()
                }
            })
        } catch (_: Throwable) {}
    }

    /** 后台静默预热中英双语引擎，消除首次点击气泡时的等待延迟 */
    fun prewarm() {
        if (offlineTts != null || offlineInitAttempted) return
        scope.launch {
            runCatching { ensureOfflineTts() }
        }
    }

    /** 离线语音包下载完成后热加载 Kokoro，无需重启 App */
    fun reloadOfflineModels() {
        offlineInitAttempted = false
        prewarm()
    }

    fun updateVoiceAndSpeed(speakerId: Int, newSpeed: Float) {
        defaultSpeakerId = KokoroVoice.fromSid(speakerId).sid
        speed = newSpeed.coerceIn(0.6f, 1.4f)
        if (systemTtsReady) {
            try { systemTts?.setSpeechRate(speed) } catch (_: Throwable) {}
        }
    }

    fun updateSpeed(newSpeed: Float) {
        speed = newSpeed.coerceIn(0.6f, 1.4f)
        if (systemTtsReady) {
            try { systemTts?.setSpeechRate(speed) } catch (_: Throwable) {}
        }
    }

    fun setOnStateChanged(onDone: () -> Unit) {
        onDoneCallback = onDone
    }

    suspend fun synthesizeToPcm(text: String, speakerId: Int, rate: Float = speed): Pair<ShortArray, Int>? {
        return synthesizeCached(text, speakerId, rate, expectedGen = null)
    }

    private suspend fun synthesizeCached(
        text: String,
        speakerId: Int,
        rate: Float,
        expectedGen: Long?
    ): Pair<ShortArray, Int>? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val safeRate = rate.coerceIn(0.6f, 1.4f)
        val rateBucket = (safeRate * 20).roundToInt()
        val cacheKey = "$speakerId|$rateBucket|$clean"

        pcmCache.get(cacheKey)?.let { return it }

        val engine = ensureOfflineTts() ?: return null
        return synthMutex.withLock {
            // 若期间用户又点了新词，立刻放弃过期合成，零浪费 CPU
            if (expectedGen != null && expectedGen != generationId.get()) {
                return@withLock null
            }
            pcmCache.get(cacheKey)?.let { return@withLock it }
            try {
                val count = engine.numSpeakers().coerceAtLeast(1)
                val sid = speakerId.coerceAtLeast(0) % count
                val generated = engine.generate(clean, sid, safeRate)
                val floats = generated.samples
                if (floats.isEmpty()) return@withLock null
                val pcm16 = ShortArray(floats.size) { i ->
                    (floats[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                }
                val pair = pcm16 to generated.sampleRate
                // 仅缓存短词/短句（<= 8 秒），保持 8MB 缓存能装下几百个常用词
                if (pcm16.size <= generated.sampleRate * 8) {
                    pcmCache.put(cacheKey, pair)
                }
                pair
            } catch (t: Throwable) {
                Log.w(TAG, "Kokoro synthesize error: ${t.message}")
                null
            }
        }
    }

    /**
     * 使用内置 Kokoro 中文真人音色（如晓晓 47 / 云希 50）同步播报三明治中文翻译。
     * 返回 true 表示已成功由神经语音包播报；返回 false 时调用方可回退系统 TTS。
     */
    suspend fun speakChineseBlocking(
        text: String,
        chineseSid: Int = KokoroChineseVoice.XIAOXIAO.sid,
        rate: Float = 1.02f
    ): Boolean = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext false
        val pair = synthesizeCached(clean, chineseSid, rate, expectedGen = null) ?: return@withContext false
        val myGen = generationId.incrementAndGet()
        playPcmChunked(
            pcm16 = pair.first,
            sampleRate = pair.second,
            myGen = myGen,
            tracker = HonestPlaybackTracker(),
            onRealSecondPlayed = null
        )
        true
    }

    /**
     * 阻塞朗读一句英文（供「通勤盲听复习」精确等待读完再进入回想倒计时）。
     * 未下载 Kokoro 模型时自动优雅降级为系统 TTS 并按字数估算等待。
     */
    suspend fun speakEnglishBlocking(
        text: String,
        rate: Float = speed,
        speakerIdOverride: Int? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext false
        val safeRate = rate.coerceIn(0.6f, 1.4f)
        val sid = speakerIdOverride ?: defaultSpeakerId
        val pair = synthesizeCached(clean, sid, safeRate, expectedGen = null)
        if (pair != null && pair.first.isNotEmpty()) {
            val myGen = generationId.incrementAndGet()
            playPcmChunked(
                pcm16 = pair.first,
                sampleRate = pair.second,
                myGen = myGen,
                tracker = HonestPlaybackTracker(),
                onRealSecondPlayed = null
            )
            return@withContext true
        }
        if (systemTtsReady) {
            speakWithSystemFallback(listOf(clean), safeRate, playingId = null)
            val approxMs = ((clean.length * 75L) / safeRate).toLong().coerceIn(1100L, 6500L)
            delay(approxMs)
            return@withContext true
        }
        false
    }

    fun speak(
        text: String,
        rateOverride: Float? = null,
        playingId: String? = null,
        speakerIdOverride: Int? = null,
        onRealSecondPlayed: ((Int) -> Unit)? = null
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        speakQueue(listOf(clean), rateOverride, playingId, speakerIdOverride, onRealSecondPlayed)
    }

    fun speakQueue(
        lines: List<String>,
        rateOverride: Float? = null,
        playingId: String? = null,
        speakerIdOverride: Int? = null,
        onRealSecondPlayed: ((Int) -> Unit)? = null
    ) {
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return
        val targetRate = (rateOverride ?: speed).coerceIn(0.6f, 1.4f)
        val targetSpeaker = speakerIdOverride ?: defaultSpeakerId

        // 原子递增代际令牌并立即停掉上一条音轨，彻底根治连点叠音
        val myGen = stopInternalAndNextGen()
        _isSpeaking.value = true
        _currentPlayingId.value = playingId

        activeJob = scope.launch {
            val tracker = HonestPlaybackTracker()
            try {
                val engine = ensureOfflineTts()
                if (myGen != generationId.get()) return@launch
                if (engine == null) {
                    if (systemTtsReady) speakWithSystemFallback(cleaned, targetRate, playingId)
                    else markIdleIfCurrent(myGen)
                    return@launch
                }

                for (line in cleaned) {
                    if (myGen != generationId.get()) break
                    val pair = synthesizeCached(line, targetSpeaker, targetRate, expectedGen = myGen)
                    if (myGen != generationId.get()) break
                    if (pair == null || pair.first.isEmpty()) continue
                    playPcmChunked(pair.first, pair.second, myGen, tracker, onRealSecondPlayed)
                }
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                Log.w(TAG, "Kokoro playback error: ${t.message}")
                if (myGen == generationId.get() && systemTtsReady) {
                    speakWithSystemFallback(cleaned, targetRate, playingId)
                    return@launch
                }
            } finally {
                if (myGen == generationId.get()) {
                    activeJob = null
                    markIdle()
                }
            }
        }
    }

    /**
     * 双语交替伴听队列（适用于内置示例等无音轨文稿）：一句英文 → 停顿 → 中文 → 下一句英文。
     */
    fun speakBilingualQueue(
        pairs: List<Pair<String, String>>,
        rateOverride: Float? = null,
        playingId: String? = null,
        speakerIdOverride: Int? = null,
        onSpeakChinese: (suspend (String) -> Unit)? = null,
        onRealSecondPlayed: ((Int) -> Unit)? = null
    ) {
        val cleaned = pairs.map { it.first.trim() to it.second.trim() }.filter { it.first.isNotEmpty() }
        if (cleaned.isEmpty()) return
        val targetRate = (rateOverride ?: speed).coerceIn(0.6f, 1.4f)
        val targetSpeaker = speakerIdOverride ?: defaultSpeakerId

        val myGen = stopInternalAndNextGen()
        _isSpeaking.value = true
        _currentPlayingId.value = playingId

        activeJob = scope.launch {
            val tracker = HonestPlaybackTracker()
            try {
                val engine = ensureOfflineTts()
                if (myGen != generationId.get()) return@launch
                for ((en, zh) in cleaned) {
                    if (myGen != generationId.get()) break
                    if (engine != null) {
                        val pcm = synthesizeCached(en, targetSpeaker, targetRate, expectedGen = myGen)
                        if (myGen != generationId.get()) break
                        if (pcm != null && pcm.first.isNotEmpty()) {
                            playPcmChunked(pcm.first, pcm.second, myGen, tracker, onRealSecondPlayed)
                        }
                    } else if (systemTtsReady) {
                        speakWithSystemFallback(listOf(en), targetRate, playingId)
                        delay(1800L)
                    }
                    if (myGen != generationId.get()) break
                    if (zh.isNotBlank() && onSpeakChinese != null) {
                        delay(160L)
                        if (myGen != generationId.get()) break
                        onSpeakChinese.invoke(zh)
                        delay(120L)
                    }
                }
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                Log.w(TAG, "Bilingual queue error: ${t.message}")
            } finally {
                if (myGen == generationId.get()) {
                    activeJob = null
                    markIdle()
                }
            }
        }
    }

    private fun playPcmChunked(
        pcm16: ShortArray,
        sampleRate: Int,
        myGen: Long,
        tracker: HonestPlaybackTracker,
        onRealSecondPlayed: ((Int) -> Unit)?
    ) {
        if (myGen != generationId.get()) return
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val localTrack = try {
            AudioTrack.Builder()
                .setAudioAttributes(mediaAttrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Throwable) {
            return
        }

        if (myGen != generationId.get()) {
            try { localTrack.release() } catch (_: Throwable) {}
            return
        }

        activeTrack = localTrack
        var completedNaturally = false
        try {
            localTrack.play()
            var offset = 0
            val chunk = 2048
            var lastTickMs = System.currentTimeMillis()
            while (offset < pcm16.size && myGen == generationId.get()) {
                val toWrite = minOf(chunk, pcm16.size - offset)
                val written = localTrack.write(pcm16, offset, toWrite)
                if (written <= 0) break
                offset += written
                val now = System.currentTimeMillis()
                val delta = tracker.recordElapsedMs(now - lastTickMs)
                lastTickMs = now
                if (delta > 0) onRealSecondPlayed?.invoke(delta)
            }
            if (myGen == generationId.get()) {
                // 追加 140ms 静音垫尾并等待硬件播放头播完最后一帧，彻底消除末尾截断咔哒声
                val tailFrames = (sampleRate * 0.14f).toInt().coerceAtLeast(512)
                val silenceTail = ShortArray(tailFrames)
                localTrack.write(silenceTail, 0, silenceTail.size)
                localTrack.stop()
                val targetHead = pcm16.size
                var waitedMs = 0L
                while (myGen == generationId.get() && waitedMs < 480L) {
                    val head = runCatching { localTrack.playbackHeadPosition }.getOrDefault(targetHead)
                    if (head >= targetHead) break
                    Thread.sleep(25L)
                    waitedMs += 25L
                }
                completedNaturally = (myGen == generationId.get())
                val finalDelta = tracker.recordElapsedMs(System.currentTimeMillis() - lastTickMs)
                if (finalDelta > 0) onRealSecondPlayed?.invoke(finalDelta)
            }
        } catch (_: Throwable) {
        } finally {
            // 只安全释放自己创建的 localTrack；仅在被打断时才 flush() 瞬切
            if (activeTrack === localTrack) activeTrack = null
            if (!completedNaturally) {
                try { localTrack.pause() } catch (_: Throwable) {}
                try { localTrack.flush() } catch (_: Throwable) {}
                try { localTrack.stop() } catch (_: Throwable) {}
            }
            try { localTrack.release() } catch (_: Throwable) {}
        }
    }

    private suspend fun ensureOfflineTts(): OfflineTts? = initMutex.withLock {
        offlineTts?.let { return@withLock it }
        if (offlineInitAttempted) return@withLock null
        val modelDir = ensureAssetsExtracted() ?: return@withLock null
        offlineInitAttempted = true
        _isPreparing.value = true
        try {
            val modelFile = File(modelDir, "model.int8.onnx")
            val voicesFile = File(modelDir, "voices.bin")
            val tokensFile = File(modelDir, "tokens.txt")
            val espeakDir = File(modelDir, "espeak-ng-data")
            if (!modelFile.exists() || !voicesFile.exists() || !tokensFile.exists() || !espeakDir.exists()) {
                Log.w(TAG, "Kokoro multi-lang assets incomplete after extraction")
                return@withLock null
            }

            val lexicons = listOf("lexicon-us-en.txt", "lexicon-zh.txt")
                .map { File(modelDir, it) }
                .filter { it.exists() }
                .joinToString(",") { it.absolutePath }

            val dictDir = File(modelDir, "dict")
            val ruleFsts = listOf("date-zh.fst", "number-zh.fst", "phone-zh.fst")
                .map { File(modelDir, it) }
                .filter { it.exists() }
                .joinToString(",") { it.absolutePath }

            val kokoro = OfflineTtsKokoroModelConfig().apply {
                model = modelFile.absolutePath
                voices = voicesFile.absolutePath
                tokens = tokensFile.absolutePath
                dataDir = espeakDir.absolutePath
                if (lexicons.isNotBlank()) lexicon = lexicons
                if (dictDir.exists()) this.dictDir = dictDir.absolutePath
                lengthScale = 1.0f
            }
            val modelCfg = OfflineTtsModelConfig().apply {
                this.kokoro = kokoro
                this.numThreads = 4
                this.debug = false
                this.provider = "cpu"
            }
            val cfg = OfflineTtsConfig().apply {
                this.model = modelCfg
                this.ruleFsts = ruleFsts
                this.ruleFars = ""
                this.maxNumSentences = 1
                this.silenceScale = 0.2f
            }
            val created = OfflineTts(assetManager = null, config = cfg)
            offlineTts = created
            _offlineReady.value = true
            Log.i(TAG, "Kokoro multi-lang v1.0 ready (speakers=${created.numSpeakers()}, rate=${created.sampleRate()})")
            created
        } catch (t: Throwable) {
            Log.w(TAG, "Kokoro init failed, fallback to system TTS: ${t.message}")
            null
        } finally {
            _isPreparing.value = false
        }
    }

    private fun configureSystemLocale(): Boolean {
        return try {
            val engine = systemTts ?: return false
            engine.setAudioAttributes(mediaAttrs)
            for (loc in listOf(Locale.US, Locale.ENGLISH, Locale.UK, Locale.getDefault())) {
                val res = engine.setLanguage(loc)
                if (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setSpeechRate(speed)
                    return true
                }
            }
            false
        } catch (_: Throwable) { false }
    }

    private fun speakWithSystemFallback(lines: List<String>, rate: Float, playingId: String?) {
        val engine = systemTts ?: run { markIdle(); return }
        _isSpeaking.value = true
        _currentPlayingId.value = playingId
        try {
            engine.setSpeechRate(rate)
            lines.forEachIndexed { idx, line ->
                val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                val prefix = if (idx == lines.lastIndex) "final_" else "q_"
                engine.speak(line, mode, null, "$prefix${UUID.randomUUID()}")
            }
        } catch (_: Throwable) { markIdle() }
    }

    fun stop() {
        stopInternalAndNextGen()
        markIdle()
    }

    private fun stopInternalAndNextGen(): Long {
        val next = generationId.incrementAndGet()
        activeJob?.cancel()
        activeJob = null
        activeTrack?.let {
            try { it.pause() } catch (_: Throwable) {}
            try { it.flush() } catch (_: Throwable) {}
            try { it.stop() } catch (_: Throwable) {}
        }
        try { if (systemTtsReady) systemTts?.stop() } catch (_: Throwable) {}
        return next
    }

    private fun markIdleIfCurrent(myGen: Long) {
        if (myGen == generationId.get()) {
            markIdle()
        }
    }

    private fun markIdle() {
        _isSpeaking.value = false
        _currentPlayingId.value = null
        try { onDoneCallback?.invoke() } catch (_: Throwable) {}
    }

    fun shutdown() {
        stopInternalAndNextGen()
        pcmCache.evictAll()
        try { offlineTts?.release() } catch (_: Throwable) {}
        offlineTts = null
        try { systemTts?.shutdown() } catch (_: Throwable) {}
    }

    private fun ensureAssetsExtracted(): File? {
        val legacyDir = File(appContext.filesDir, "kokoro-en")
        if (legacyDir.exists()) {
            runCatching { legacyDir.deleteRecursively() }
        }
        val outDir = File(appContext.filesDir, "kokoro-multi")
        val marker = File(outDir, ".ready_kokoro_multi_v1_0")
        if (marker.exists() && File(outDir, "model.int8.onnx").exists() && File(outDir, "voices.bin").exists()) {
            return outDir
        }
        if (!OfflineModelManager.hasBundledAsset(appContext, "kokoro-multi", "model.int8.onnx")) {
            return null
        }
        outDir.mkdirs()
        copyAssetFolder("kokoro-multi", outDir)
        marker.writeText("ok")
        return outDir
    }

    private fun copyAssetFolder(assetPath: String, destDir: File) {
        val children = appContext.assets.list(assetPath) ?: return
        destDir.mkdirs()
        for (name in children) {
            val childAsset = "$assetPath/$name"
            val childDest = File(destDir, name)
            val subList = appContext.assets.list(childAsset)
            if (subList.isNullOrEmpty()) {
                appContext.assets.open(childAsset).use { input ->
                    childDest.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
            } else {
                copyAssetFolder(childAsset, childDest)
            }
        }
    }

    companion object {
        private const val TAG = "EchoFlowTTS"
    }
}
