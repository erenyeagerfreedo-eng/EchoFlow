package com.echoflow.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.echoflow.app.EchoApplication
import com.echoflow.app.MainActivity
import com.echoflow.app.data.audio.ChineseVoiceSpeaker
import com.echoflow.app.data.audio.HonestPlaybackTracker
import com.echoflow.app.data.caption.AudioSliceTranscriber
import com.echoflow.app.data.caption.LiveTranslator
import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.DailyActivityEntity
import com.echoflow.app.data.local.EchoDatabase
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.podcast.RssPodcastClient
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.time.LocalDate

data class PlaybackSnapshot(
    val entryId: Long = 0L,
    val title: String = "",
    val subtitle: String = "",
    val audioSource: String = "",
    val transcriptJson: String = "[]",
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val speed: Float = 1.0f,
    val loopCurrentSeg: Boolean = false,
    val activeSegIdx: Int = 0,
    val sandwichStatus: String? = null,
    val errorMessage: String? = null,
    val revealedSegIndices: Set<Int> = emptySet(),
    val bilingualMode: Boolean = true,
    val companionStatus: String? = null
)

object EchoPlaybackBus {
    private val _state = MutableStateFlow(PlaybackSnapshot())
    val state: StateFlow<PlaybackSnapshot> = _state.asStateFlow()

    internal fun update(transform: (PlaybackSnapshot) -> PlaybackSnapshot) {
        _state.update(transform)
    }

    internal fun reset() {
        _state.value = PlaybackSnapshot()
    }
}

/**
 * Persistent foreground audio playback service so Bluetooth earphones (Play/Pause, Next/Prev -> Sandwich rescue)
 * and lockscreen media controls work reliably even when the phone is locked in a pocket.
 */
class EchoPlaybackService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var mediaSession: MediaSession? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var tickerJob: Job? = null
    private var sandwichJob: Job? = null
    private var companionJob: Job? = null
    private var autoCacheJob: Job? = null
    private var cachedLocalFile: File? = null
    private var lastCompanionSegIdx: Int = -1
    private var lastCompanionSliceEndMs: Long = 0L
    private var chineseSpeaker: ChineseVoiceSpeaker? = null
    private var playQueue: List<AudioEntryEntity> = emptyList()
    private var markedPlayedSource: String? = null
    private var segments: List<TranscriptSegment> = emptyList()
    private val tracker = HonestPlaybackTracker()
    private var lastTickMs: Long = 0L
    private var noisyReceiverRegistered = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pausePlayback()
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pausePlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pausePlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                try { mediaPlayer?.setVolume(0.25f, 0.25f) } catch (_: Exception) {}
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                try { mediaPlayer?.setVolume(1.0f, 1.0f) } catch (_: Exception) {}
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        chineseSpeaker = ChineseVoiceSpeaker(applicationContext)
        ensureChannel()
        setupMediaSession()
        registerNoisyReceiver()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Immediately satisfy Android 12–15 startForegroundService contract
        safeStartForeground()

        when (intent?.action) {
            ACTION_LOAD_AND_PLAY -> {
                if (pendingQueue.isNotEmpty()) {
                    playQueue = pendingQueue
                    pendingQueue = emptyList()
                }
                markedPlayedSource = null
                val entryId = intent.getLongExtra(EXTRA_ENTRY_ID, 0L)
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                val subtitle = intent.getStringExtra(EXTRA_SUBTITLE).orEmpty()
                val source = intent.getStringExtra(EXTRA_AUDIO_SOURCE).orEmpty()
                val transcriptJson = intent.getStringExtra(EXTRA_TRANSCRIPT_JSON).orEmpty().ifBlank { "[]" }
                val durationFallback = intent.getLongExtra(EXTRA_DURATION_MS, 0L).toInt()
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.6f, 1.4f)
                loadSource(entryId, title, subtitle, source, transcriptJson, durationFallback, speed)
            }
            ACTION_TOGGLE -> toggleInternal()
            ACTION_SEEK -> {
                val pos = intent.getIntExtra(EXTRA_SEEK_MS, 0)
                seekInternal(pos)
            }
            ACTION_SPEED -> {
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.6f, 1.4f)
                setSpeedInternal(speed)
            }
            ACTION_SANDWICH -> triggerSandwichInternal()
            ACTION_REWIND -> {
                val sec = intent.getIntExtra(EXTRA_REWIND_SEC, 5)
                val cur = runCatching { mediaPlayer?.currentPosition }.getOrNull() ?: EchoPlaybackBus.state.value.positionMs
                seekInternal((cur - sec * 1000).coerceAtLeast(0))
            }
            ACTION_STOP -> {
                stopAndTeardown()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun safeStartForeground() {
        try {
            val notif = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {
            // OEM background restrictions must not crash the app
        }
    }

    private fun setupMediaSession() {
        try {
            val session = MediaSession(this, "EchoFlowBgPlayer").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() { resumePlayback() }
                    override fun onPause() { pausePlayback() }
                    override fun onSkipToNext() { triggerSandwichInternal() }
                    override fun onSkipToPrevious() { triggerSandwichInternal() }
                    override fun onSeekTo(pos: Long) { seekInternal(pos.toInt()) }
                    override fun onStop() {
                        stopAndTeardown()
                        stopSelf()
                    }
                })
                isActive = true
            }
            mediaSession = session
            updateSessionState()
        } catch (_: Exception) {}
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        try {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            ContextCompat.registerReceiver(this, becomingNoisyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyReceiverRegistered = true
        } catch (_: Exception) {}
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        return try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener)
                .setAcceptsDelayedFocusGain(true)
                .build()
            focusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } catch (_: Exception) {
            true
        }
    }

    private fun abandonAudioFocus() {
        try {
            focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } catch (_: Exception) {}
    }

    private fun loadSource(
        entryId: Long,
        title: String,
        subtitle: String,
        source: String,
        transcriptJson: String,
        durationFallback: Int,
        initialSpeed: Float
    ) {
        val cur = EchoPlaybackBus.state.value
        if (source.isNotBlank() && cur.audioSource == source && mediaPlayer != null && cur.errorMessage == null) {
            // Same track already loaded — just update transcript metadata if needed and resume
            segments = parseSegments(transcriptJson)
            EchoPlaybackBus.update {
                it.copy(
                    entryId = entryId,
                    title = title,
                    subtitle = subtitle,
                    transcriptJson = transcriptJson
                )
            }
            if (!cur.isPlaying) resumePlayback()
            return
        }

        sandwichJob?.cancel()
        companionJob?.cancel()
        tickerJob?.cancel()
        releasePlayer()
        lastCompanionSegIdx = -1
        lastCompanionSliceEndMs = 0L
        startAutoBackgroundCache(source)

        segments = parseSegments(transcriptJson)
        val isRemote = source.startsWith("http")
        val localFile = if (source.startsWith("/")) File(source) else null
        if (!isRemote && (localFile == null || !localFile.exists())) {
            EchoPlaybackBus.update {
                PlaybackSnapshot(
                    entryId = entryId,
                    title = title,
                    subtitle = subtitle,
                    audioSource = source,
                    transcriptJson = transcriptJson,
                    durationMs = durationFallback,
                    speed = initialSpeed,
                    errorMessage = "未找到音频文件"
                )
            }
            updateNotification()
            return
        }

        val savedBilingual = EchoPlaybackBus.state.value.bilingualMode
        EchoPlaybackBus.update {
            PlaybackSnapshot(
                entryId = entryId,
                title = title,
                subtitle = subtitle,
                audioSource = source,
                transcriptJson = transcriptJson,
                isLoading = true,
                durationMs = durationFallback.coerceAtLeast(1000),
                speed = initialSpeed,
                bilingualMode = savedBilingual
            )
        }
        serviceScope.launch(Dispatchers.IO) {
            val pref = runCatching { SettingsRepository(applicationContext).settingsFlow.first().bilingualCompanion }.getOrDefault(savedBilingual)
            EchoPlaybackBus.update { it.copy(bilingualMode = pref) }
        }
        updateMetadata()
        updateNotification()

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(if (isRemote) source else localFile!!.absolutePath)
                setOnPreparedListener { ready ->
                    val dur = ready.duration.coerceAtLeast(1000)
                    EchoPlaybackBus.update { it.copy(isLoading = false, durationMs = dur, errorMessage = null) }
                    updateMetadata()
                    if (requestAudioFocus()) {
                        try {
                            ready.start()
                            applyPlayerSpeed(ready, initialSpeed)
                            EchoPlaybackBus.update { it.copy(isPlaying = true) }
                            startTicker()
                        } catch (e: Exception) {
                            EchoPlaybackBus.update { it.copy(isPlaying = false, errorMessage = e.message) }
                        }
                    }
                    updateSessionState()
                    updateNotification()
                }
                setOnCompletionListener {
                    val snap = EchoPlaybackBus.state.value
                    if (snap.loopCurrentSeg && segments.isNotEmpty()) {
                        val seg = segments.getOrNull(snap.activeSegIdx) ?: segments.first()
                        try {
                            seekTo(seg.startMs.toInt())
                            start()
                            EchoPlaybackBus.update { it.copy(isPlaying = true) }
                        } catch (_: Exception) {
                            EchoPlaybackBus.update { it.copy(isPlaying = false) }
                        }
                    } else {
                        tickerJob?.cancel()
                        EchoPlaybackBus.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
                        val finishedSrc = snap.audioSource
                        if (finishedSrc.isNotBlank()) {
                            serviceScope.launch(Dispatchers.IO) {
                                runCatching { SettingsRepository(applicationContext).markEpisodePlayed(finishedSrc) }
                            }
                        }
                        // 自动连播队列里下一集未听过的单集
                        playNextInQueue(finishedSrc)
                    }
                    updateSessionState()
                    updateNotification()
                }
                setOnErrorListener { _, what, extra ->
                    tickerJob?.cancel()
                    EchoPlaybackBus.update {
                        it.copy(
                            isLoading = false,
                            isPlaying = false,
                            errorMessage = "音频播放失败（$what/$extra）"
                        )
                    }
                    updateSessionState()
                    updateNotification()
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (e: Exception) {
            EchoPlaybackBus.update {
                it.copy(isLoading = false, isPlaying = false, errorMessage = "无法加载音频：${e.message}")
            }
            updateNotification()
        }
    }

    private fun applyPlayerSpeed(mp: MediaPlayer, speed: Float) {
        try {
            val wasPlaying = mp.isPlaying
            mp.playbackParams = PlaybackParams().setSpeed(speed.coerceIn(0.6f, 1.4f))
            if (!wasPlaying && mp.isPlaying) {
                mp.pause()
            }
        } catch (_: Exception) {}
    }

    private fun toggleInternal() {
        val snap = EchoPlaybackBus.state.value
        if (snap.isPlaying) pausePlayback() else resumePlayback()
    }

    private fun resumePlayback() {
        val mp = mediaPlayer ?: return
        if (requestAudioFocus()) {
            try {
                mp.start()
                applyPlayerSpeed(mp, EchoPlaybackBus.state.value.speed)
                EchoPlaybackBus.update { it.copy(isPlaying = true) }
                startTicker()
                updateSessionState()
                updateNotification()
            } catch (_: Exception) {}
        }
    }

    private fun pausePlayback() {
        sandwichJob?.cancel()
        companionJob?.cancel()
        tickerJob?.cancel()
        chineseSpeaker?.stop()
        try {
            if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
        } catch (_: Exception) {}
        EchoPlaybackBus.update { it.copy(isPlaying = false, sandwichStatus = null, companionStatus = null) }
        updateSessionState()
        updateNotification()
    }

    private fun seekInternal(targetMs: Int) {
        val mp = mediaPlayer ?: return
        val dur = EchoPlaybackBus.state.value.durationMs.coerceAtLeast(1000)
        val clamped = targetMs.coerceIn(0, dur)
        try {
            mp.seekTo(clamped)
            val idx = segments.indexOfFirst { clamped in it.startMs..it.endMs }
            EchoPlaybackBus.update {
                it.copy(positionMs = clamped, activeSegIdx = if (idx >= 0) idx else it.activeSegIdx)
            }
            updateSessionState()
        } catch (_: Exception) {}
    }

    private fun setSpeedInternal(speed: Float) {
        val clamped = speed.coerceIn(0.6f, 1.4f)
        EchoPlaybackBus.update { it.copy(speed = clamped) }
        mediaPlayer?.let { applyPlayerSpeed(it, clamped) }
        updateSessionState()
    }

    private fun setLoopInternal(enabled: Boolean) {
        EchoPlaybackBus.update { it.copy(loopCurrentSeg = enabled) }
    }

    private fun setBilingualInternal(enabled: Boolean) {
        if (!enabled) {
            companionJob?.cancel()
            chineseSpeaker?.stop()
        }
        EchoPlaybackBus.update { it.copy(bilingualMode = enabled, companionStatus = if (enabled) it.companionStatus else null) }
        serviceScope.launch(Dispatchers.IO) {
            runCatching { SettingsRepository(applicationContext).setBilingualCompanion(enabled) }
        }
    }

    private fun startAutoBackgroundCache(sourceUrl: String) {
        autoCacheJob?.cancel()
        cachedLocalFile = null
        if (!sourceUrl.startsWith("http")) {
            val f = File(sourceUrl)
            if (f.exists()) cachedLocalFile = f
            return
        }
        autoCacheJob = serviceScope.launch(Dispatchers.IO) {
            val cacheDir = File(applicationContext.filesDir, "podcasts").apply { mkdirs() }
            val dest = File(cacheDir, "bg_cache_${sourceUrl.hashCode().toUInt()}.mp3")
            if (dest.exists() && dest.length() > 32 * 1024) {
                cachedLocalFile = dest
                return@launch
            }
            val proxy = runCatching { SettingsRepository(applicationContext).settingsFlow.first().podcastProxyUrl }.getOrDefault("")
            val res = RssPodcastClient.downloadAudio(sourceUrl, dest, proxy)
            res.onSuccess { cachedLocalFile = it }
        }
    }

    private suspend fun speakChineseHelper(zhText: String) {
        val settings = runCatching { SettingsRepository(applicationContext).settingsFlow.first() }.getOrNull()
        val zhSid = settings?.chineseVoiceId ?: 47
        val neuralDone = runCatching {
            (application as? EchoApplication)?.tts?.speakChineseBlocking(zhText, zhSid) == true
        }.getOrDefault(false)
        if (!neuralDone) {
            chineseSpeaker?.speakBlocking(zhText)
        }
    }

    /**
     * 修复版精准三明治救场：
     * - 始终读取播放器真实 currentPosition（有字幕回到当前句开头，无字幕精确回退 5.5 秒，绝不跳回 0 秒）
     * - 严格按真实句长 ÷ 0.75 完整放完慢速，不腰斩句子
     * - 自动读取本地缓存文件或随播静默缓存切片转写+翻译，告别“需要离线缓存”
     */
    private fun triggerSandwichInternal() {
        val mp = mediaPlayer ?: return
        sandwichJob?.cancel()
        companionJob?.cancel()
        EchoPlaybackBus.update { it.copy(companionStatus = null) }
        sandwichJob = serviceScope.launch {
            val snap = EchoPlaybackBus.state.value
            val curPosMs = runCatching { mp.currentPosition }.getOrNull() ?: snap.positionMs
            val segIdx = if (segments.isNotEmpty()) {
                val found = segments.indexOfLast { it.startMs <= curPosMs + 250L }
                if (found >= 0) found else 0
            } else -1
            val seg = segments.getOrNull(segIdx)
            val startMs = seg?.startMs?.toInt() ?: (curPosMs - 5500).coerceAtLeast(0)
            val segDuration = if (seg != null) {
                (seg.endMs - seg.startMs).coerceIn(2200L, 9500L)
            } else {
                5500L
            }
            val localPath = when {
                snap.audioSource.startsWith("/") && File(snap.audioSource).exists() -> snap.audioSource
                cachedLocalFile?.exists() == true -> cachedLocalFile?.absolutePath
                else -> null
            }

            val zhDeferred = serviceScope.async(Dispatchers.IO) {
                if (seg != null && seg.zh.isNotBlank()) {
                    return@async Pair(seg.en, seg.zh)
                }
                val dao = EchoDatabase.getInstance(applicationContext).echoDao()
                val settingsRepo = SettingsRepository(applicationContext)
                val settings = runCatching { settingsRepo.settingsFlow.first() }.getOrNull()
                val translator = LiveTranslator(AiApiClient(dao, settingsRepo))
                try {
                    val sourceEn = when {
                        seg != null && seg.en.isNotBlank() -> seg.en
                        localPath != null ->
                            AudioSliceTranscriber.transcribeSlice(
                                context = applicationContext,
                                filePath = localPath,
                                startMs = startMs.toLong(),
                                durationMs = segDuration
                            )
                        else -> ""
                    }
                    if (sourceEn.isBlank()) {
                        Pair("", "")
                    } else {
                        val zh = if (settings != null) {
                            translator.translate(settings, sourceEn)
                        } else {
                            translator.translateOffline(sourceEn).orEmpty()
                        }
                        try {
                            dao.insertVocabCards(
                                listOf(
                                    VocabCardEntity(
                                        sourceType = "GRABBED",
                                        word = sourceEn.take(44),
                                        ipa = "",
                                        zhMeaning = zh.ifBlank { "来自耳机三明治标星" },
                                        exampleEn = sourceEn,
                                        exampleZh = zh,
                                        isStarred = true
                                    )
                                )
                            )
                        } catch (_: Exception) {}
                        Pair(sourceEn, zh)
                    }
                } finally {
                    translator.close()
                }
            }

            if (!requestAudioFocus()) return@launch
            EchoPlaybackBus.update { it.copy(sandwichStatus = "三明治 1/3 · 0.75x 慢速") }
            updateNotification()
            try {
                mp.seekTo(startMs)
                mp.start()
                applyPlayerSpeed(mp, 0.75f)
                EchoPlaybackBus.update { it.copy(isPlaying = true, activeSegIdx = if (segIdx >= 0) segIdx else it.activeSegIdx) }
                startTicker()
                updateSessionState()
            } catch (_: Exception) {}
            // 严格等待真实慢速时长放完，不腰斩
            delay((segDuration / 0.75f).toLong().coerceIn(2800L, 11500L))

            try { mp.pause() } catch (_: Exception) {}
            val resolved = withTimeoutOrNull(4500L) { zhDeferred.await() } ?: Pair("", "")
            val zhText = resolved.second.trim()
            if (zhText.isNotBlank()) {
                EchoPlaybackBus.update {
                    val revealed = if (seg != null && segIdx >= 0) it.revealedSegIndices + segIdx else it.revealedSegIndices
                    it.copy(
                        isPlaying = false,
                        sandwichStatus = "三明治 2/3 · $zhText",
                        revealedSegIndices = revealed
                    )
                }
                updateSessionState()
                updateNotification()
                speakChineseHelper(zhText)
            } else {
                EchoPlaybackBus.update {
                    val revealed = if (seg != null && segIdx >= 0) it.revealedSegIndices + segIdx else it.revealedSegIndices
                    it.copy(
                        isPlaying = false,
                        sandwichStatus = "三明治 2/3 · 正在缓存音频",
                        revealedSegIndices = revealed
                    )
                }
                updateSessionState()
                updateNotification()
                delay(700L)
            }

            EchoPlaybackBus.update { it.copy(sandwichStatus = "三明治 3/3 · 原速复听") }
            updateNotification()
            try {
                mp.seekTo(startMs)
                mp.start()
                applyPlayerSpeed(mp, snap.speed)
                EchoPlaybackBus.update { it.copy(isPlaying = true) }
                startTicker()
                updateSessionState()
            } catch (_: Exception) {}
            delay((segDuration / snap.speed.coerceIn(0.6f, 1.4f)).toLong().coerceIn(2000L, 8500L))

            EchoPlaybackBus.update { it.copy(sandwichStatus = null) }
            updateNotification()
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        lastTickMs = System.currentTimeMillis()
        tickerJob = serviceScope.launch {
            while (isActive && EchoPlaybackBus.state.value.isPlaying) {
                val mp = mediaPlayer ?: break
                try {
                    val pos = mp.currentPosition
                    val snap = EchoPlaybackBus.state.value
                    val segIdx = segments.indexOfFirst { pos in it.startMs..it.endMs }
                    val resolvedIdx = if (segIdx >= 0) segIdx else snap.activeSegIdx
                    if (snap.loopCurrentSeg && resolvedIdx in segments.indices) {
                        val seg = segments[resolvedIdx]
                        if (pos >= seg.endMs) {
                            mp.seekTo(seg.startMs.toInt())
                        }
                    }
                    val dur = snap.durationMs
                    if (dur > 10_000 && pos >= (dur * 0.88f).toInt() && markedPlayedSource != snap.audioSource && snap.audioSource.isNotBlank()) {
                        markedPlayedSource = snap.audioSource
                        val src = snap.audioSource
                        launch(Dispatchers.IO) {
                            runCatching { SettingsRepository(applicationContext).markEpisodePlayed(src) }
                        }
                    }
                    EchoPlaybackBus.update {
                        it.copy(positionMs = pos, activeSegIdx = resolvedIdx)
                    }
                    // 中英伴听自动引擎（无需手动按耳机）：一句英文播完 -> 自动轻声念中文 -> 继续下一句
                    if (snap.bilingualMode && sandwichJob?.isActive != true && companionJob?.isActive != true) {
                        if (segments.isNotEmpty() && resolvedIdx in segments.indices) {
                            val seg = segments[resolvedIdx]
                            if (resolvedIdx != lastCompanionSegIdx && pos >= seg.endMs - 160L && seg.zh.isNotBlank()) {
                                lastCompanionSegIdx = resolvedIdx
                                companionJob = serviceScope.launch {
                                    try { mp.pause() } catch (_: Exception) {}
                                    EchoPlaybackBus.update { it.copy(companionStatus = seg.zh) }
                                    delay(160L)
                                    speakChineseHelper(seg.zh)
                                    EchoPlaybackBus.update { it.copy(companionStatus = null) }
                                    if (EchoPlaybackBus.state.value.isPlaying && sandwichJob?.isActive != true) {
                                        try { mp.start() } catch (_: Exception) {}
                                    }
                                }
                            }
                        } else if (cachedLocalFile?.exists() == true && pos - lastCompanionSliceEndMs >= 6500L) {
                            val sliceStart = (pos - 6000L).coerceAtLeast(0L)
                            val localPath = cachedLocalFile?.absolutePath ?: ""
                            lastCompanionSliceEndMs = pos.toLong()
                            companionJob = serviceScope.launch(Dispatchers.IO) {
                                val dao = EchoDatabase.getInstance(applicationContext).echoDao()
                                val settingsRepo = SettingsRepository(applicationContext)
                                val settings = runCatching { settingsRepo.settingsFlow.first() }.getOrNull()
                                val translator = LiveTranslator(AiApiClient(dao, settingsRepo))
                                try {
                                    val en = AudioSliceTranscriber.transcribeSlice(applicationContext, localPath, sliceStart, 6000L)
                                    if (en.length >= 6) {
                                        val zh = if (settings != null) translator.translate(settings, en) else translator.translateOffline(en).orEmpty()
                                        if (zh.isNotBlank() && EchoPlaybackBus.state.value.bilingualMode && sandwichJob?.isActive != true) {
                                            launch(Dispatchers.Main.immediate) {
                                                try { mp.pause() } catch (_: Exception) {}
                                                EchoPlaybackBus.update { it.copy(companionStatus = zh) }
                                                delay(140L)
                                                speakChineseHelper(zh)
                                                EchoPlaybackBus.update { it.copy(companionStatus = null) }
                                                if (EchoPlaybackBus.state.value.isPlaying && sandwichJob?.isActive != true) {
                                                    try { mp.start() } catch (_: Exception) {}
                                                }
                                            }
                                        }
                                    }
                                } finally {
                                    translator.close()
                                }
                            }
                        }
                    }
                    val now = System.currentTimeMillis()
                    val deltaSec = tracker.recordElapsedMs(now - lastTickMs)
                    lastTickMs = now
                    if (deltaSec > 0) {
                        launch(Dispatchers.IO) {
                            try {
                                val dao = EchoDatabase.getInstance(applicationContext).echoDao()
                                val todayKey = LocalDate.now().toString()
                                val prev = dao.getActivityForDate(todayKey) ?: DailyActivityEntity(todayKey)
                                dao.upsertActivity(prev.copy(listenSeconds = prev.listenSeconds + deltaSec))
                            } catch (_: Exception) {}
                        }
                    }
                } catch (_: Exception) {}
                delay(250L)
            }
        }
    }

    private fun updateMetadata() {
        val snap = EchoPlaybackBus.state.value
        try {
            mediaSession?.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, snap.title.ifBlank { "EchoFlow" })
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, snap.subtitle.ifBlank { "Echo FM" })
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, snap.durationMs.toLong())
                    .build()
            )
        } catch (_: Exception) {}
    }

    private fun updateSessionState() {
        val snap = EchoPlaybackBus.state.value
        val stateCode = when {
            snap.isLoading -> PlaybackState.STATE_BUFFERING
            snap.isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        try {
            mediaSession?.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or
                            PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_SKIP_TO_NEXT or
                            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                            PlaybackState.ACTION_SEEK_TO or
                            PlaybackState.ACTION_STOP
                    )
                    .setState(stateCode, snap.positionMs.toLong(), snap.speed)
                    .build()
            )
        } catch (_: Exception) {}
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "随身听与耳机控制", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "保持锁屏后台播放与蓝牙耳机三明治控制"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildNotification(): Notification {
        val snap = EchoPlaybackBus.state.value
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val togglePi = servicePendingIntent(ACTION_TOGGLE, 1)
        val sandwichPi = servicePendingIntent(ACTION_SANDWICH, 2)
        val stopPi = servicePendingIntent(ACTION_STOP, 3)

        val playIcon = if (snap.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playLabel = if (snap.isPlaying) "暂停" else "播放"

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(snap.title.ifBlank { "EchoFlow 随身听" })
            .setContentText(snap.sandwichStatus ?: snap.subtitle.ifBlank { "耳机下一曲触发三明治精听" })
            .setContentIntent(openIntent)
            .setOngoing(snap.isPlaying)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(playIcon, playLabel, togglePi).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_rew, "三明治", sandwichPi).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "关闭", stopPi).build())

        mediaSession?.sessionToken?.let { token ->
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(0, 1)
            )
        }
        return builder.build()
    }

    private fun servicePendingIntent(action: String, reqCode: Int): PendingIntent {
        val i = Intent(this, EchoPlaybackService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            reqCode,
            i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun playNextInQueue(finishedSource: String) {
        if (playQueue.isEmpty()) return
        val curIdx = playQueue.indexOfFirst { it.audioPathOrUrl == finishedSource }
        val next = if (curIdx >= 0 && curIdx + 1 < playQueue.size) {
            playQueue[curIdx + 1]
        } else {
            null
        }
        if (next != null) {
            loadSource(
                entryId = next.id,
                title = next.title,
                subtitle = next.subtitle,
                source = next.audioPathOrUrl,
                transcriptJson = next.transcriptJson,
                durationFallback = next.durationMs.toInt(),
                initialSpeed = EchoPlaybackBus.state.value.speed
            )
        }
    }

    private fun releasePlayer() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
    }

    private fun stopAndTeardown() {
        sandwichJob?.cancel()
        companionJob?.cancel()
        autoCacheJob?.cancel()
        tickerJob?.cancel()
        chineseSpeaker?.stop()
        releasePlayer()
        abandonAudioFocus()
        EchoPlaybackBus.reset()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        if (noisyReceiverRegistered) {
            try { unregisterReceiver(becomingNoisyReceiver) } catch (_: Exception) {}
            noisyReceiverRegistered = false
        }
        sandwichJob?.cancel()
        companionJob?.cancel()
        autoCacheJob?.cancel()
        tickerJob?.cancel()
        chineseSpeaker?.shutdown()
        chineseSpeaker = null
        releasePlayer()
        abandonAudioFocus()
        try { mediaSession?.release() } catch (_: Exception) {}
        mediaSession = null
        serviceScope.cancel()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    private fun parseSegments(rawJson: String): List<TranscriptSegment> {
        return try {
            val arr = Json.parseToJsonElement(rawJson).jsonArray
            arr.mapIndexedNotNull { idx, elem ->
                val obj = elem.jsonObject
                val en = obj["en"]?.jsonPrimitive?.content ?: return@mapIndexedNotNull null
                val zh = obj["zh"]?.jsonPrimitive?.content ?: ""
                val start = obj["startMs"]?.jsonPrimitive?.longOrNull ?: (idx * 6000L)
                val end = obj["endMs"]?.jsonPrimitive?.longOrNull ?: (start + 5500L)
                val grabbed = obj["isGrabbed"]?.jsonPrimitive?.booleanOrNull ?: false
                val clip = obj["clipPath"]?.jsonPrimitive?.content
                TranscriptSegment(startMs = start, endMs = end, en = en, zh = zh, isGrabbed = grabbed, clipPath = clip)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val CHANNEL_ID = "echoflow_playback"
        private const val NOTIF_ID = 2048

        private const val ACTION_LOAD_AND_PLAY = "com.echoflow.app.playback.LOAD_AND_PLAY"
        private const val ACTION_TOGGLE = "com.echoflow.app.playback.TOGGLE"
        private const val ACTION_SEEK = "com.echoflow.app.playback.SEEK"
        private const val ACTION_SPEED = "com.echoflow.app.playback.SPEED"
        private const val ACTION_SANDWICH = "com.echoflow.app.playback.SANDWICH"
        private const val ACTION_REWIND = "com.echoflow.app.playback.REWIND"
        private const val ACTION_STOP = "com.echoflow.app.playback.STOP"

        private const val EXTRA_ENTRY_ID = "entry_id"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SUBTITLE = "subtitle"
        private const val EXTRA_AUDIO_SOURCE = "audio_source"
        private const val EXTRA_TRANSCRIPT_JSON = "transcript_json"
        private const val EXTRA_DURATION_MS = "duration_ms"
        private const val EXTRA_SEEK_MS = "seek_ms"
        private const val EXTRA_SPEED = "speed"
        private const val EXTRA_REWIND_SEC = "rewind_sec"

        @Volatile
        private var activeInstance: EchoPlaybackService? = null

        fun loadAndPlay(
            context: Context,
            entry: AudioEntryEntity,
            segmentsJson: String = entry.transcriptJson,
            initialSpeed: Float = 1.0f
        ) {
            activeInstance?.playQueue = listOf(entry)
            val intent = Intent(context, EchoPlaybackService::class.java).apply {
                action = ACTION_LOAD_AND_PLAY
                putExtra(EXTRA_ENTRY_ID, entry.id)
                putExtra(EXTRA_TITLE, entry.title)
                putExtra(EXTRA_SUBTITLE, entry.subtitle)
                putExtra(EXTRA_AUDIO_SOURCE, entry.audioPathOrUrl)
                putExtra(EXTRA_TRANSCRIPT_JSON, segmentsJson)
                putExtra(EXTRA_DURATION_MS, entry.durationMs)
                putExtra(EXTRA_SPEED, initialSpeed)
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {}
        }

        fun loadQueueAndPlay(
            context: Context,
            entries: List<AudioEntryEntity>,
            startIndex: Int = 0,
            initialSpeed: Float = 1.0f
        ) {
            val target = entries.getOrNull(startIndex) ?: return
            pendingQueue = entries
            loadAndPlay(context, target, target.transcriptJson, initialSpeed)
            activeInstance?.playQueue = entries
        }

        @Volatile
        private var pendingQueue: List<AudioEntryEntity> = emptyList()

        fun togglePlayPause(context: Context) {
            activeInstance?.let { it.toggleInternal(); return }
            sendAction(context, ACTION_TOGGLE)
        }

        fun seekTo(context: Context, positionMs: Int) {
            activeInstance?.let { it.seekInternal(positionMs); return }
            val intent = Intent(context, EchoPlaybackService::class.java).apply {
                action = ACTION_SEEK
                putExtra(EXTRA_SEEK_MS, positionMs)
            }
            try { ContextCompat.startForegroundService(context, intent) } catch (_: Exception) {}
        }

        fun setSpeed(context: Context, speed: Float) {
            activeInstance?.let { it.setSpeedInternal(speed); return }
            val intent = Intent(context, EchoPlaybackService::class.java).apply {
                action = ACTION_SPEED
                putExtra(EXTRA_SPEED, speed)
            }
            try { ContextCompat.startForegroundService(context, intent) } catch (_: Exception) {}
        }

        fun setLoopCurrentSegment(enabled: Boolean) {
            activeInstance?.setLoopInternal(enabled) ?: EchoPlaybackBus.update { it.copy(loopCurrentSeg = enabled) }
        }

        fun setBilingualMode(context: Context, enabled: Boolean) {
            activeInstance?.setBilingualInternal(enabled) ?: run {
                EchoPlaybackBus.update { it.copy(bilingualMode = enabled, companionStatus = if (enabled) it.companionStatus else null) }
            }
        }

        fun rewindSeconds(context: Context, seconds: Int = 5) {
            activeInstance?.let {
                val cur = runCatching { it.mediaPlayer?.currentPosition }.getOrNull() ?: EchoPlaybackBus.state.value.positionMs
                it.seekInternal((cur - seconds * 1000).coerceAtLeast(0))
                return
            }
            val intent = Intent(context, EchoPlaybackService::class.java).apply {
                action = ACTION_REWIND
                putExtra(EXTRA_REWIND_SEC, seconds)
            }
            try { ContextCompat.startForegroundService(context, intent) } catch (_: Exception) {}
        }

        fun triggerSandwich(context: Context) {
            activeInstance?.let { it.triggerSandwichInternal(); return }
            sendAction(context, ACTION_SANDWICH)
        }

        fun pauseForShadowing() {
            activeInstance?.pausePlayback()
        }

        fun stopPlayback(context: Context) {
            sendAction(context, ACTION_STOP)
        }

        private fun sendAction(context: Context, action: String) {
            val intent = Intent(context, EchoPlaybackService::class.java).apply { this.action = action }
            try { ContextCompat.startForegroundService(context, intent) } catch (_: Exception) {}
        }
    }
}
