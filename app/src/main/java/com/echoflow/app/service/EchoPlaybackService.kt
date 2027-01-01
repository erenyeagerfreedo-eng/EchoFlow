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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.echoflow.app.EchoApplication
import com.echoflow.app.MainActivity
import com.echoflow.app.data.audio.ChineseVoiceSpeaker
import com.echoflow.app.data.audio.HonestPlaybackTracker
import com.echoflow.app.data.caption.AudioSliceTranscriber
import com.echoflow.app.data.caption.LiveTranslator
import com.echoflow.app.data.caption.SandwichWindowSelector
import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.DailyActivityEntity
import com.echoflow.app.data.local.EchoDatabase
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.podcast.EpisodeCachePipeline
import com.echoflow.app.data.podcast.RssPodcastClient
import com.echoflow.app.data.podcast.RssXmlParser
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.settings.PlaybackPositionStore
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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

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
    val bilingualMode: Boolean = false,
    val companionStatus: String? = null,
    val hasBilingualTranscript: Boolean = false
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
    private var preSynthJob: Job? = null
    private var lastPreSynthIdx: Int = -1
    private var prepareTimeoutJob: Job? = null
    private var autoCacheJob: Job? = null
    private var cachedLocalFile: File? = null
    @Volatile
    private var cachedBytes: Long = 0L
    private var hasBilingualTranscript: Boolean = false
    @Volatile
    private var seekEpoch: Long = 0L
    private var lastCompanionSegIdx: Int = -1
    private val translationCache = ConcurrentHashMap<String, String>()
    private var chineseSpeaker: ChineseVoiceSpeaker? = null
    private var cachedCoverBitmap: Bitmap? = null
    private var cachedCoverKey: String = ""
    private var playQueue: List<AudioEntryEntity> = emptyList()
    private var markedPlayedSource: String? = null
    private var lastSavedPosAtMs: Long = 0L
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
        preSynthJob?.cancel()
        prepareTimeoutJob?.cancel()
        tickerJob?.cancel()
        autoCacheJob?.cancel()
        chineseSpeaker?.clearPreCache()
        releasePlayer()
        cachedBytes = 0L
        lastCompanionSegIdx = -1
        lastPreSynthIdx = -1

        segments = parseSegments(transcriptJson)
        hasBilingualTranscript = segments.any { it.zh.isNotBlank() }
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

        val effectiveBilingual = hasBilingualTranscript &&
            !EpisodeCachePipeline.isWorkingFor(source, title) &&
            EchoPlaybackBus.state.value.bilingualMode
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
                bilingualMode = effectiveBilingual,
                hasBilingualTranscript = hasBilingualTranscript,
                companionStatus = null
            )
        }
        serviceScope.launch(Dispatchers.IO) {
            val s = runCatching { SettingsRepository(applicationContext).settingsFlow.first() }.getOrNull()
            // 若调用方传入空字幕但本地已有该期双语缓存，自动复用
            if (!hasBilingualTranscript && title.isNotBlank()) {
                val cached = runCatching {
                    EchoDatabase.getInstance(applicationContext).echoDao().findCachedByTitle(title)
                }.getOrNull()
                if (cached != null && cached.transcriptJson.isNotBlank() && cached.transcriptJson != "[]") {
                    val cachedSegs = parseSegments(cached.transcriptJson)
                    if (cachedSegs.any { it.zh.isNotBlank() }) {
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            if (EchoPlaybackBus.state.value.audioSource == source) {
                                segments = cachedSegs
                                hasBilingualTranscript = true
                                val curPos = EchoPlaybackBus.state.value.positionMs
                                lastCompanionSegIdx = cachedSegs.indexOfLast { it.endMs <= curPos }
                                val allowBilingual = !EpisodeCachePipeline.isWorkingFor(source, title) && (s?.bilingualCompanion ?: true)
                                EchoPlaybackBus.update {
                                    it.copy(
                                        transcriptJson = cached.transcriptJson,
                                        hasBilingualTranscript = true,
                                        activeSegIdx = resolveActiveSegIdx(curPos),
                                        bilingualMode = allowBilingual
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (s != null) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    if (EchoPlaybackBus.state.value.audioSource == source) {
                        EchoPlaybackBus.update {
                            it.copy(
                                hasBilingualTranscript = hasBilingualTranscript,
                                bilingualMode = hasBilingualTranscript &&
                                    !EpisodeCachePipeline.isWorkingFor(source, title) &&
                                    s.bilingualCompanion
                            )
                        }
                    }
                }
                if (s.externalTtsPackage.isNotBlank()) {
                    chineseSpeaker?.reload(s.externalTtsPackage)
                }
            }
        }
        updateMetadata()
        updateNotification()

        serviceScope.launch {
            val proxyBase = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    SettingsRepository(applicationContext).settingsFlow.first().podcastProxyUrl
                }
            }.getOrDefault("")
            val cleanRemote = if (isRemote) RssXmlParser.unwrapTrackingRedirect(source) else source
            val isDomesticAudio = cleanRemote.contains(".cgtn.com", true) ||
                cleanRemote.contains(".meldingcloud.com", true)
            val playbackUrl = if (isRemote && !isDomesticAudio && proxyBase.isNotBlank()) {
                RssPodcastClient.rewriteWithProxy(cleanRemote, proxyBase)
            } else {
                cleanRemote
            }

            prepareTimeoutJob = serviceScope.launch {
                delay(12_000L)
                val snap = EchoPlaybackBus.state.value
                if (snap.isLoading && snap.audioSource == source) {
                    releasePlayer()
                    EchoPlaybackBus.update {
                        it.copy(
                            isLoading = false,
                            isPlaying = false,
                            companionStatus = null,
                            errorMessage = "音频加载超时，请重试或换源"
                        )
                    }
                    updateSessionState()
                    updateNotification()
                }
            }

            try {
                val mp = MediaPlayer().apply {
                    setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    if (isRemote) {
                        setDataSource(
                            applicationContext,
                            Uri.parse(playbackUrl),
                            mapOf("User-Agent" to "EchoFlow/2.0 (Android)")
                        )
                    } else {
                        setDataSource(localFile!!.absolutePath)
                    }
                    setOnPreparedListener { ready ->
                        prepareTimeoutJob?.cancel()
                        val dur = ready.duration.coerceAtLeast(1000)
                        EchoPlaybackBus.update { it.copy(isLoading = false, durationMs = dur, errorMessage = null) }
                        updateMetadata()
                        if (requestAudioFocus()) {
                            serviceScope.launch {
                                val savedPos = kotlinx.coroutines.withContext(Dispatchers.IO) {
                                    runCatching {
                                        val jsonPos = SettingsRepository(applicationContext).settingsFlow.first().episodePositionsJson
                                        PlaybackPositionStore.get(jsonPos, source)
                                    }.getOrDefault(0L)
                                }
                                val resumeMs = if (savedPos in 5_000L..(dur - 15_000L).coerceAtLeast(5_000L)) savedPos.toInt() else 0
                                try {
                                    if (resumeMs > 0) {
                                        ready.seekTo(resumeMs)
                                        lastCompanionSegIdx = segments.indexOfLast { it.endMs <= resumeMs }
                                        val ts = PlaybackPositionStore.formatTimestamp(resumeMs.toLong())
                                        EchoPlaybackBus.update {
                                            it.copy(
                                                positionMs = resumeMs,
                                                activeSegIdx = resolveActiveSegIdx(resumeMs),
                                                companionStatus = "已从 $ts 续播"
                                            )
                                        }
                                        launch {
                                            delay(2400L)
                                            if (EchoPlaybackBus.state.value.companionStatus == "已从 $ts 续播") {
                                                EchoPlaybackBus.update { it.copy(companionStatus = null) }
                                            }
                                        }
                                    }
                                    ready.start()
                                    applyPlayerSpeed(ready, initialSpeed)
                                    EchoPlaybackBus.update { it.copy(isPlaying = true) }
                                    startTicker()
                                    // 起播后再延迟 1.2s 启动流式缓存，避免抢占首帧带宽
                                    launch {
                                        delay(1200L)
                                        if (EchoPlaybackBus.state.value.audioSource == source) {
                                            startAutoBackgroundCache(source)
                                        }
                                    }
                                } catch (e: Exception) {
                                    EchoPlaybackBus.update { it.copy(isPlaying = false, errorMessage = e.message) }
                                }
                                updateSessionState()
                                updateNotification()
                            }
                        } else {
                            updateSessionState()
                            updateNotification()
                        }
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
                                    runCatching {
                                        val repo = SettingsRepository(applicationContext)
                                        repo.markEpisodePlayed(finishedSrc)
                                        repo.clearEpisodePosition(finishedSrc)
                                    }
                                }
                            }
                            playNextInQueue(finishedSrc)
                        }
                        updateSessionState()
                        updateNotification()
                    }
                    setOnErrorListener { _, what, extra ->
                        prepareTimeoutJob?.cancel()
                        tickerJob?.cancel()
                        EchoPlaybackBus.update {
                            it.copy(
                                isLoading = false,
                                isPlaying = false,
                                companionStatus = null,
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
                prepareTimeoutJob?.cancel()
                EchoPlaybackBus.update {
                    it.copy(isLoading = false, isPlaying = false, companionStatus = null, errorMessage = "无法加载音频：${e.message}")
                }
                updateNotification()
            }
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

    private fun resolveActiveSegIdx(posMs: Int): Int {
        if (segments.isEmpty()) return 0
        val exact = segments.indexOfFirst { posMs in it.startMs..it.endMs }
        if (exact >= 0) return exact
        return segments.indexOfLast { it.startMs <= posMs }.coerceAtLeast(0)
    }

    private fun toggleInternal() {
        val snap = EchoPlaybackBus.state.value
        if (snap.isLoading) return
        // 自愈：若状态显示 playing 但播放器实际已停（且无伴读/三明治占用），直接恢复播放
        val mp = mediaPlayer
        if (snap.isPlaying && mp != null && !runCatching { mp.isPlaying }.getOrDefault(false) &&
            companionJob?.isActive != true && sandwichJob?.isActive != true
        ) {
            resumePlayback()
            return
        }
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

    private fun persistCurrentPositionNow() {
        val snap = EchoPlaybackBus.state.value
        val src = snap.audioSource
        if (src.isBlank() || snap.durationMs <= 15_000) return
        val pos = runCatching { mediaPlayer?.currentPosition }.getOrNull() ?: snap.positionMs
        if (pos < 5_000 || pos >= snap.durationMs - 15_000) return
        serviceScope.launch(Dispatchers.IO) {
            runCatching { SettingsRepository(applicationContext).saveEpisodePosition(src, pos.toLong()) }
        }
    }

    private fun pausePlayback() {
        persistCurrentPositionNow()
        sandwichJob?.cancel()
        companionJob?.cancel()
        tickerJob?.cancel()
        chineseSpeaker?.stop()
        runCatching { (application as? EchoApplication)?.tts?.stop() }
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
        seekEpoch++
        val myEpoch = seekEpoch
        sandwichJob?.cancel()
        sandwichJob = null
        companionJob?.cancel()
        companionJob = null
        preSynthJob?.cancel()
        preSynthJob = null
        chineseSpeaker?.stop()
        runCatching { (application as? EchoApplication)?.tts?.stop() }
        try {
            mp.seekTo(clamped)
            val idx = resolveActiveSegIdx(clamped)
            lastCompanionSegIdx = segments.indexOfLast { it.endMs <= clamped }
            lastPreSynthIdx = -1
            EchoPlaybackBus.update {
                it.copy(positionMs = clamped, activeSegIdx = idx, companionStatus = null, sandwichStatus = null)
            }
            if (EchoPlaybackBus.state.value.isPlaying && !runCatching { mp.isPlaying }.getOrDefault(false)) {
                mp.start()
                applyPlayerSpeed(mp, EchoPlaybackBus.state.value.speed)
                startTicker()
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
            companionJob = null
            preSynthJob?.cancel()
            chineseSpeaker?.stop()
            runCatching { (application as? EchoApplication)?.tts?.stop() }
            EchoPlaybackBus.update { it.copy(bilingualMode = false, companionStatus = null) }
            // 瞬切不卡死：若伴读暂停了英文原声，立刻无缝恢复播放
            val mp = mediaPlayer
            if (EchoPlaybackBus.state.value.isPlaying && sandwichJob?.isActive != true && mp != null) {
                try {
                    if (!mp.isPlaying) {
                        mp.start()
                        applyPlayerSpeed(mp, EchoPlaybackBus.state.value.speed)
                    }
                    startTicker()
                } catch (_: Exception) {}
            }
            serviceScope.launch(Dispatchers.IO) {
                runCatching { SettingsRepository(applicationContext).setBilingualCompanion(false) }
            }
            return
        }
        val snap = EchoPlaybackBus.state.value
        val working = EpisodeCachePipeline.isWorkingFor(snap.audioSource, snap.title)
        if (!hasBilingualTranscript || working) {
            companionJob?.cancel()
            companionJob = null
            chineseSpeaker?.stop()
            EchoPlaybackBus.update {
                it.copy(
                    bilingualMode = false,
                    hasBilingualTranscript = hasBilingualTranscript,
                    companionStatus = null
                )
            }
            return
        }
        val curPos = runCatching { mediaPlayer?.currentPosition }.getOrNull() ?: snap.positionMs
        lastCompanionSegIdx = segments.indexOfLast { it.endMs <= curPos }
        lastPreSynthIdx = -1
        EchoPlaybackBus.update {
            it.copy(
                bilingualMode = true,
                hasBilingualTranscript = true,
                companionStatus = null
            )
        }
        serviceScope.launch(Dispatchers.IO) {
            runCatching { SettingsRepository(applicationContext).setBilingualCompanion(true) }
        }
    }

    private fun startAutoBackgroundCache(sourceUrl: String) {
        autoCacheJob?.cancel()
        cachedLocalFile = null
        cachedBytes = 0L
        if (!sourceUrl.startsWith("http")) {
            val f = File(sourceUrl)
            if (f.exists()) {
                cachedLocalFile = f
                cachedBytes = f.length()
            }
            return
        }
        autoCacheJob = serviceScope.launch(Dispatchers.IO) {
            val cacheDir = File(applicationContext.filesDir, "podcasts").apply { mkdirs() }
            val dest = File(cacheDir, "bg_cache_${sourceUrl.hashCode().toUInt()}.mp3")
            if (dest.exists() && dest.length() > 160 * 1024L) {
                cachedLocalFile = dest
                cachedBytes = dest.length()
                return@launch
            }
            cachedLocalFile = dest
            val proxy = runCatching { SettingsRepository(applicationContext).settingsFlow.first().podcastProxyUrl }.getOrDefault("")
            RssPodcastClient.streamDownloadIncremental(sourceUrl, dest, proxy) { written, _ ->
                cachedBytes = written
            }
        }
    }

    private suspend fun speakChineseHelper(zhText: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val settings = runCatching { SettingsRepository(applicationContext).settingsFlow.first() }.getOrNull()
        val kokoro = (application as? EchoApplication)?.tts
        if (settings != null) {
            val ok = chineseSpeaker?.playPreSynthesizedOrSpeak(zhText, settings, kokoro) == true
            if (!ok) {
                val kokoroOk = runCatching { kokoro?.speakChineseBlocking(zhText, settings.chineseVoiceId) == true }.getOrDefault(false)
                if (!kokoroOk) {
                    runCatching { com.echoflow.app.data.audio.EdgeTtsClient.speakBlocking(applicationContext, zhText, settings.edgeChineseVoice) }
                }
            }
        } else {
            val neuralDone = runCatching { kokoro?.speakChineseBlocking(zhText, 47) == true }.getOrDefault(false)
            if (!neuralDone) chineseSpeaker?.speakBlocking(zhText)
        }
    }

    private fun schedulePreSynthAhead(currentIdx: Int) {
        if (currentIdx == lastPreSynthIdx || !hasBilingualTranscript) return
        lastPreSynthIdx = currentIdx
        val targets = listOfNotNull(
            segments.getOrNull(currentIdx)?.zh?.takeIf { it.isNotBlank() },
            segments.getOrNull(currentIdx + 1)?.zh?.takeIf { it.isNotBlank() }
        )
        if (targets.isEmpty()) return
        preSynthJob?.cancel()
        preSynthJob = serviceScope.launch(Dispatchers.IO) {
            val settings = runCatching { SettingsRepository(applicationContext).settingsFlow.first() }.getOrNull() ?: return@launch
            val kokoro = (application as? EchoApplication)?.tts
            for (zh in targets) {
                chineseSpeaker?.preSynthesizeChinese(zh, settings, kokoro)
            }
        }
    }

    /**
     * 全面升级版精准三明治救场：
     * - 入口立即刹停旧中文语音并递增 seekEpoch，彻底杜绝叠音与旧伴读拉回
     * - 反应延迟感知窗口（刚过句首 900ms 自动回到真正没听懂的上一句；无字幕紧凑回退 3.8s）
     * - 实测 currentPosition 到句尾即停，绝不截半句也不拖泥带水
     * - 阶段 2 动态超时防叠音，未缓存优先 AI 润色完整准确翻译，并去重标星生词
     * - finally 必恢复原倍速并同步 lastCompanionSegIdx，防止中途取消卡死 0.75x 或重复念同一句
     */
    private fun triggerSandwichInternal() {
        val mp = mediaPlayer ?: return
        seekEpoch++
        val myEpoch = seekEpoch
        sandwichJob?.cancel()
        sandwichJob = null
        companionJob?.cancel()
        companionJob = null
        preSynthJob?.cancel()
        preSynthJob = null
        chineseSpeaker?.stop()
        runCatching { (application as? EchoApplication)?.tts?.stop() }
        EchoPlaybackBus.update { it.copy(companionStatus = null) }

        val snap = EchoPlaybackBus.state.value
        val originalSpeed = snap.speed.coerceIn(0.6f, 1.4f)
        val curPosMs = runCatching { mp.currentPosition }.getOrNull() ?: snap.positionMs
        val window = SandwichWindowSelector.selectTargetWindow(segments, curPosMs.toLong())
        val segIdx = window.segIdx
        val seg = segments.getOrNull(segIdx)
        val startMs = window.startMs.toInt()
        val targetEndMs = window.endMs.toInt()
        val segDuration = (window.endMs - window.startMs).coerceIn(1_500L, 8_000L)
        val localPath = when {
            snap.audioSource.startsWith("/") && File(snap.audioSource).exists() -> snap.audioSource
            cachedLocalFile?.exists() == true -> cachedLocalFile?.absolutePath
            else -> null
        }

        sandwichJob = serviceScope.launch {
            val zhDeferred = serviceScope.async(Dispatchers.IO) {
                if (seg != null && seg.zh.isNotBlank()) {
                    return@async Pair(seg.en, seg.zh)
                }
                val dao = EchoDatabase.getInstance(applicationContext).echoDao()
                val settingsRepo = SettingsRepository(applicationContext)
                val settings = runCatching { settingsRepo.settingsFlow.first() }.getOrNull()
                val apiClient = AiApiClient(dao, settingsRepo)
                val translator = LiveTranslator(apiClient)
                try {
                    val rawEn = when {
                        seg != null && seg.en.isNotBlank() -> seg.en
                        localPath != null ->
                            AudioSliceTranscriber.transcribeSlice(
                                context = applicationContext,
                                filePath = localPath,
                                startMs = startMs.toLong(),
                                durationMs = segDuration
                            )
                        else -> ""
                    }.trim()
                    if (rawEn.isBlank()) {
                        Pair("", "")
                    } else {
                        var cleanEn = rawEn
                        var zh = ""
                        if (settings != null && settings.hasTextKey()) {
                            val aiPair = apiClient.polishAndTranslateBatch(settings, listOf(rawEn))
                                .getOrNull()
                                ?.firstOrNull()
                            if (aiPair != null) {
                                if (aiPair.first.isNotBlank()) cleanEn = aiPair.first.trim()
                                zh = aiPair.second.trim()
                            }
                        }
                        if (zh.isBlank()) {
                            zh = if (settings != null) {
                                translator.translate(settings, cleanEn)
                            } else {
                                translator.translateOffline(cleanEn).orEmpty()
                            }.trim()
                        }
                        try {
                            if (dao.countVocabByExample(cleanEn) == 0) {
                                dao.insertVocabCards(
                                    listOf(
                                        VocabCardEntity(
                                            sourceType = "GRABBED",
                                            word = cleanEn.take(44),
                                            ipa = "",
                                            zhMeaning = zh.ifBlank { "来自耳机三明治标星" },
                                            exampleEn = cleanEn,
                                            exampleZh = zh,
                                            isStarred = true
                                        )
                                    )
                                )
                            }
                        } catch (_: Exception) {}
                        Pair(cleanEn, zh)
                    }
                } finally {
                    translator.close()
                }
            }

            suspend fun waitUntilPositionOrCap(startPosMs: Int, endPosMs: Int, minPlayMs: Long, maxWaitMs: Long) {
                var elapsed = 0L
                var enteredWindow = false
                while (isActive && elapsed < maxWaitMs) {
                    delay(50L)
                    elapsed += 50L
                    val pos = runCatching { mp.currentPosition }.getOrDefault(0)
                    val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                    if (!enteredWindow && (pos in (startPosMs - 600)..(endPosMs - 200) || elapsed >= 1_200L)) {
                        enteredWindow = true
                    }
                    if (enteredWindow && elapsed >= minPlayMs) {
                        if (pos >= endPosMs - 40 || !playing) break
                    }
                }
            }

            if (!requestAudioFocus()) return@launch
            var completedPhase3 = false
            try {
                // Phase 1: 0.75x 慢速重听当前句
                EchoPlaybackBus.update { it.copy(sandwichStatus = "三明治 1/3 · 0.75x 慢速") }
                updateNotification()
                try {
                    mp.seekTo(startMs)
                    mp.start()
                    applyPlayerSpeed(mp, 0.75f)
                    EchoPlaybackBus.update {
                        it.copy(isPlaying = true, activeSegIdx = if (segIdx >= 0) segIdx else it.activeSegIdx)
                    }
                    startTicker()
                    updateSessionState()
                } catch (_: Exception) {}
                waitUntilPositionOrCap(
                    startPosMs = startMs,
                    endPosMs = targetEndMs,
                    minPlayMs = ((segDuration / 0.75f) * 0.55f).toLong().coerceIn(900L, 2_400L),
                    maxWaitMs = (segDuration / 0.75f).toLong().coerceIn(2_400L, 11_000L) + 600L
                )

                // Phase 2: 暂停英文，完整准确播报中文翻译
                try { mp.pause() } catch (_: Exception) {}
                delay(150L)
                val resolved = withTimeoutOrNull(7_500L) { zhDeferred.await() } ?: Pair("", "")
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
                    delay(180L)
                } else {
                    EchoPlaybackBus.update {
                        val revealed = if (seg != null && segIdx >= 0) it.revealedSegIndices + segIdx else it.revealedSegIndices
                        it.copy(
                            isPlaying = false,
                            sandwichStatus = "三明治 2/3 · 未缓存该段，建议点缓存开启精准双语",
                            revealedSegIndices = revealed
                        )
                    }
                    updateSessionState()
                    updateNotification()
                    delay(700L)
                }

                // Phase 3: 原速复听强化
                EchoPlaybackBus.update { it.copy(sandwichStatus = "三明治 3/3 · 原速复听") }
                updateNotification()
                try {
                    mp.seekTo(startMs)
                    mp.start()
                    applyPlayerSpeed(mp, originalSpeed)
                    EchoPlaybackBus.update { it.copy(isPlaying = true) }
                    startTicker()
                    updateSessionState()
                } catch (_: Exception) {}
                lastCompanionSegIdx = if (segIdx >= 0) segIdx else segments.indexOfLast { it.endMs <= targetEndMs }
                waitUntilPositionOrCap(
                    startPosMs = startMs,
                    endPosMs = targetEndMs,
                    minPlayMs = ((segDuration / originalSpeed) * 0.55f).toLong().coerceIn(700L, 2_000L),
                    maxWaitMs = (segDuration / originalSpeed).toLong().coerceIn(1_800L, 8_500L) + 600L
                )
                if (isActive && seekEpoch == myEpoch && runCatching { mp.isPlaying }.getOrDefault(false)) {
                    completedPhase3 = true
                }
            } finally {
                if (seekEpoch == myEpoch) {
                    runCatching { applyPlayerSpeed(mp, originalSpeed) }
                    val syncedPos = runCatching { mp.currentPosition }.getOrDefault(targetEndMs)
                    val posIdx = segments.indexOfLast { it.endMs <= syncedPos }
                    lastCompanionSegIdx = maxOf(
                        lastCompanionSegIdx,
                        if (completedPhase3 && segIdx >= 0) segIdx else posIdx
                    )
                    EchoPlaybackBus.update { it.copy(sandwichStatus = null) }
                    updateNotification()
                }
            }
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
                    val resolvedIdx = resolveActiveSegIdx(pos)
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
                    // 零卡顿伴读：英文播时提前预合成当前与下一句中文；到达静音谷底立刻暂停念中文并精准归位下一句开头
                    if (snap.bilingualMode && hasBilingualTranscript && sandwichJob?.isActive != true) {
                        schedulePreSynthAhead(resolvedIdx)
                        if (companionJob?.isActive != true) {
                            val pendingIdx = segments.indices.firstOrNull { idx ->
                                idx > lastCompanionSegIdx && pos >= segments[idx].endMs - 60L && segments[idx].zh.isNotBlank()
                            }
                            if (pendingIdx != null) {
                                val seg = segments[pendingIdx]
                                val myEpoch = seekEpoch
                                lastCompanionSegIdx = pendingIdx
                                companionJob = serviceScope.launch {
                                    var completedNormally = false
                                    try {
                                        try { mp.pause() } catch (_: Exception) {}
                                        EchoPlaybackBus.update { it.copy(companionStatus = seg.zh, activeSegIdx = pendingIdx) }
                                        delay(80L)
                                        speakChineseHelper(seg.zh)
                                        delay(100L)
                                        completedNormally = true
                                    } finally {
                                        if (seekEpoch == myEpoch) {
                                            EchoPlaybackBus.update { it.copy(companionStatus = null) }
                                        }
                                        if (completedNormally && seekEpoch == myEpoch && EchoPlaybackBus.state.value.isPlaying && sandwichJob?.isActive != true) {
                                            try {
                                                // 下一句精准归位，避免硬件缓冲漂移吃掉开头单词
                                                val nextSeg = segments.getOrNull(pendingIdx + 1)
                                                if (nextSeg != null) {
                                                    val nextStart = nextSeg.startMs.toInt()
                                                    val curPos = mp.currentPosition
                                                    if (curPos > nextStart + 100 || curPos < nextStart - 400) {
                                                        mp.seekTo(nextStart)
                                                    }
                                                }
                                                if (!mp.isPlaying) {
                                                    mp.start()
                                                    applyPlayerSpeed(mp, EchoPlaybackBus.state.value.speed)
                                                }
                                            } catch (_: Exception) {}
                                        }
                                    }
                                }
                            }
                        }
                    } else if (snap.bilingualMode && !hasBilingualTranscript && sandwichJob?.isActive != true) {
                        EchoPlaybackBus.update { it.copy(bilingualMode = false, hasBilingualTranscript = false, companionStatus = null) }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastSavedPosAtMs >= 8_000L && snap.audioSource.isNotBlank() && pos in 5_000..(dur - 15_000).coerceAtLeast(5_000)) {
                        lastSavedPosAtMs = now
                        val src = snap.audioSource
                        val posLong = pos.toLong()
                        launch(Dispatchers.IO) {
                            runCatching { SettingsRepository(applicationContext).saveEpisodePosition(src, posLong) }
                        }
                    }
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
                delay(if (EchoPlaybackBus.state.value.bilingualMode && hasBilingualTranscript) 50L else 250L)
            }
        }
    }

    private fun getOrCreateCoverBitmap(title: String): Bitmap {
        val key = title.ifBlank { "EchoFlow" }
        if (cachedCoverKey == key && cachedCoverBitmap != null) return cachedCoverBitmap!!
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, size.toFloat(), size.toFloat(),
                intArrayOf(0xFF1A1F3C.toInt(), 0xFF2B5CE6.toInt(), 0xFFE8C99B.toInt()),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)
        val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFF2D6.toInt() }
        c.drawCircle(size * 0.5f, size * 0.44f, size * 0.21f, moonPaint)
        val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF243B8F.toInt() }
        c.drawCircle(size * 0.59f, size * 0.39f, size * 0.18f, cutPaint)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4F6FB.toInt()
            textSize = 26f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText("ECHOFLOW", size * 0.5f, size * 0.80f, textPaint)
        cachedCoverBitmap = bmp
        cachedCoverKey = key
        return bmp
    }

    private fun updateMetadata() {
        val snap = EchoPlaybackBus.state.value
        val art = runCatching { getOrCreateCoverBitmap(snap.title) }.getOrNull()
        try {
            val builder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, snap.title.ifBlank { "EchoFlow" })
                .putString(MediaMetadata.METADATA_KEY_ARTIST, snap.subtitle.ifBlank { "Echo FM" })
                .putLong(MediaMetadata.METADATA_KEY_DURATION, snap.durationMs.toLong())
            if (art != null) builder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
            mediaSession?.setMetadata(builder.build())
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
            .setLargeIcon(runCatching { getOrCreateCoverBitmap(snap.title) }.getOrNull())
            .setContentTitle(snap.title.ifBlank { "EchoFlow 随身听" })
            .setContentText(snap.sandwichStatus ?: snap.companionStatus ?: snap.subtitle.ifBlank { "耳机下一曲触发三明治精听" })
            .setContentIntent(openIntent)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOngoing(snap.isPlaying)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_rew, "三明治", sandwichPi).build())
            .addAction(Notification.Action.Builder(playIcon, playLabel, togglePi).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "三明治", sandwichPi).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "关闭", stopPi).build())

        mediaSession?.sessionToken?.let { token ->
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(0, 1, 2)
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
        persistCurrentPositionNow()
        prepareTimeoutJob?.cancel()
        sandwichJob?.cancel()
        companionJob?.cancel()
        preSynthJob?.cancel()
        autoCacheJob?.cancel()
        tickerJob?.cancel()
        chineseSpeaker?.stop()
        chineseSpeaker?.clearPreCache()
        runCatching { (application as? EchoApplication)?.tts?.stop() }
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
        prepareTimeoutJob?.cancel()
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

    private fun serializeSegmentsJson(list: List<TranscriptSegment>): String {
        return buildJsonArray {
            list.forEach { seg ->
                add(buildJsonObject {
                    put("startMs", seg.startMs)
                    put("endMs", seg.endMs)
                    put("en", seg.en)
                    put("zh", seg.zh)
                    put("isGrabbed", seg.isGrabbed)
                })
            }
        }.toString()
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

        fun setPendingQueue(entries: List<AudioEntryEntity>) {
            val playable = entries.filter { it.audioPathOrUrl.startsWith("/") || it.audioPathOrUrl.startsWith("http") }
            if (playable.isNotEmpty()) {
                pendingQueue = playable
                activeInstance?.playQueue = playable
            }
        }

        fun updateLiveTranscript(audioSource: String, transcriptJson: String) {
            updateLiveTranscriptForMatch(localPath = audioSource, remoteUrl = audioSource, title = "", transcriptJson = transcriptJson)
        }

        fun updateLiveTranscriptForMatch(
            localPath: String,
            remoteUrl: String,
            title: String,
            transcriptJson: String
        ) {
            val svc = activeInstance ?: return
            val snap = EchoPlaybackBus.state.value
            val matched = (localPath.isNotBlank() && snap.audioSource == localPath) ||
                (remoteUrl.isNotBlank() && snap.audioSource == remoteUrl) ||
                (title.isNotBlank() && snap.title == title)
            if (!matched) return
            val parsed = svc.parseSegments(transcriptJson)
            val nowHasZh = parsed.any { it.zh.isNotBlank() }
            svc.segments = parsed
            svc.hasBilingualTranscript = nowHasZh
            val curPos = runCatching { svc.mediaPlayer?.currentPosition }.getOrNull() ?: snap.positionMs
            svc.lastCompanionSegIdx = parsed.indexOfLast { it.endMs <= curPos }
            svc.lastPreSynthIdx = -1
            val activeIdx = svc.resolveActiveSegIdx(curPos)
            val working = EpisodeCachePipeline.isWorkingFor(snap.audioSource, snap.title)
            EchoPlaybackBus.update {
                it.copy(
                    transcriptJson = transcriptJson,
                    hasBilingualTranscript = nowHasZh,
                    bilingualMode = if (!nowHasZh || working) false else it.bilingualMode,
                    activeSegIdx = activeIdx,
                    companionStatus = if (nowHasZh) null else it.companionStatus
                )
            }
            if (nowHasZh && !working) {
                svc.serviceScope.launch(Dispatchers.IO) {
                    val preferBilingual = runCatching {
                        SettingsRepository(svc.applicationContext).settingsFlow.first().bilingualCompanion
                    }.getOrDefault(true)
                    if (preferBilingual) {
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            EchoPlaybackBus.update { it.copy(bilingualMode = true, hasBilingualTranscript = true) }
                        }
                    }
                }
            }
        }

        fun loadAndPlay(
            context: Context,
            entry: AudioEntryEntity,
            segmentsJson: String = entry.transcriptJson,
            initialSpeed: Float = 1.0f
        ) {
            // 仅当现有队列不包含当前音频时才重置为单曲队列，避免详情页/本地列表误杀自动续播！
            val curQueue = activeInstance?.playQueue.orEmpty()
            val pendQueue = pendingQueue
            if (curQueue.none { it.audioPathOrUrl == entry.audioPathOrUrl } &&
                pendQueue.none { it.audioPathOrUrl == entry.audioPathOrUrl }
            ) {
                activeInstance?.playQueue = listOf(entry)
                pendingQueue = listOf(entry)
            }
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
                EchoPlaybackBus.update {
                    it.copy(
                        bilingualMode = enabled && it.hasBilingualTranscript,
                        companionStatus = null
                    )
                }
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
