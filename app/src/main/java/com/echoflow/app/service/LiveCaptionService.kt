package com.echoflow.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.glance.appwidget.updateAll
import com.echoflow.app.EchoApplication
import com.echoflow.app.MainActivity
import com.echoflow.app.R
import com.echoflow.app.data.caption.CaptureSource
import com.echoflow.app.data.caption.LiveCaptionBus
import com.echoflow.app.data.caption.LiveTranslator
import com.echoflow.app.data.caption.PcmRingBuffer
import com.echoflow.app.data.caption.SherpaStreamingAsr
import com.echoflow.app.data.caption.TranscriptFormatter
import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.caption.WavFileWriter
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.DailyActivityEntity
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.widget.MascotWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

class LiveCaptionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var captureJob: Job? = null
    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var asr: SherpaStreamingAsr? = null
    private var wavWriter: WavFileWriter? = null
    private var overlay: FloatingCaptionOverlay? = null
    private var translator: LiveTranslator? = null

    private val ringBuffer = PcmRingBuffer(SAMPLE_RATE * 20) // 20s ring buffer
    private val segmentsLock = Any()
    private val recordedSegments = mutableListOf<TranscriptSegment>()

    @Volatile
    private var isStopping = false
    @Volatile
    private var activeSource = CaptureSource.SYSTEM_AUDIO
    @Volatile
    private var sessionStartMs = 0L
    @Volatile
    private var currentUtteranceStartMs = 0L
    @Volatile
    private var latestPartialEn = ""
    @Volatile
    private var latestZh = ""
    @Volatile
    private var grabCounter = 0
    @Volatile
    private var overlayEnabled = true
    @Volatile
    private var bilingualEnabled = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val app = application as EchoApplication
        translator = LiveTranslator(app.apiClient)
        overlay = FloatingCaptionOverlay(
            context = this,
            onCopyAllClick = { handleCopyAllTranscript() },
            onGrabClick = { handleGrabSentence() },
            onToggleBilingualClick = { toggleBilingualMode(!bilingualEnabled) }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val srcName = intent.getStringExtra(EXTRA_SOURCE) ?: CaptureSource.MICROPHONE.name
                val source = runCatching { CaptureSource.valueOf(srcName) }.getOrDefault(CaptureSource.MICROPHONE)
                val showOverlay = intent.getBooleanExtra(EXTRA_SHOW_OVERLAY, true)
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val projData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                }
                startCaptureSession(source, showOverlay, resultCode, projData)
            }
            ACTION_GRAB_SENTENCE -> handleGrabSentence()
            ACTION_COPY_ALL -> handleCopyAllTranscript()
            ACTION_TOGGLE_OVERLAY -> {
                overlayEnabled = !overlayEnabled
                if (overlayEnabled) {
                    overlay?.show(activeSource.badge)
                    pushOverlayHistory(latestPartialEn, latestZh)
                } else {
                    overlay?.hide()
                }
                LiveCaptionBus.update { it.copy(overlayEnabled = overlayEnabled) }
            }
            ACTION_SET_BILINGUAL -> {
                val next = if (intent.hasExtra(EXTRA_BILINGUAL)) {
                    intent.getBooleanExtra(EXTRA_BILINGUAL, !bilingualEnabled)
                } else {
                    !bilingualEnabled
                }
                toggleBilingualMode(next)
            }
            ACTION_STOP_DISCARD -> {
                saveOnStop = false
                stopCaptureAndSave()
            }
            ACTION_STOP -> {
                saveOnStop = true
                stopCaptureAndSave()
            }
        }
        return START_NOT_STICKY
    }

    @Volatile
    private var saveOnStop = true

    private fun toggleBilingualMode(enabled: Boolean) {
        bilingualEnabled = enabled
        val app = application as EchoApplication
        serviceScope.launch {
            runCatching { app.settings.setCaptionBilingual(enabled) }
        }
        pushOverlayHistory(latestPartialEn, if (enabled) latestZh else "")
        LiveCaptionBus.emitMessage(if (enabled) "已切为双语字幕" else "已切为纯英语字幕")
    }

    @SuppressLint("MissingPermission")
    private fun startCaptureSession(
        source: CaptureSource,
        showOverlay: Boolean,
        resultCode: Int,
        projectionData: Intent?
    ) {
        if (captureJob?.isActive == true) return
        isStopping = false
        activeSource = source
        overlayEnabled = showOverlay
        grabCounter = 0
        latestPartialEn = ""
        latestZh = ""
        synchronized(segmentsLock) { recordedSegments.clear() }
        ringBuffer.clear()

        // CRITICAL Android 14/15 order: call startForeground FIRST before getMediaProjection()
        val fgsType = if (source == CaptureSource.SYSTEM_AUDIO) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        val notif = buildNotification("正在初始化离线识别...")
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notif, fgsType)
        } catch (e: Exception) {
            LiveCaptionBus.markStopped("无法启动前台服务：${e.message}")
            stopSelf()
            return
        }

        LiveCaptionBus.resetSession(source, showOverlay)
        if (overlayEnabled) {
            overlay?.show(source.badge)
        }

        captureJob = serviceScope.launch {
            val app = application as EchoApplication
            val settings = app.settings.settingsFlow.first()
            bilingualEnabled = settings.captionBilingual
            saveOnStop = true

            val localAsr = try {
                SherpaStreamingAsr(this@LiveCaptionService, SAMPLE_RATE)
            } catch (e: Exception) {
                LiveCaptionBus.markStopped("离线语音模型加载失败：${e.message}")
                overlay?.hide()
                stopForegroundCompat()
                stopSelf()
                return@launch
            }
            asr = localAsr
            LiveCaptionBus.update { it.copy(modelReady = true, statusMessage = "录制与离线字幕运行中") }

            val record = try {
                buildAudioRecord(source, resultCode, projectionData)
            } catch (e: Exception) {
                LiveCaptionBus.markStopped("无法启动音频采集：${e.message}")
                localAsr.release()
                asr = null
                overlay?.hide()
                stopForegroundCompat()
                stopSelf()
                return@launch
            }
            audioRecord = record

            val recDir = File(filesDir, "recordings").apply { mkdirs() }
            val wavFile = File(recDir, "rec_${System.currentTimeMillis()}.wav")
            val writer = WavFileWriter(wavFile, SAMPLE_RATE, 1)
            wavWriter = writer

            sessionStartMs = System.currentTimeMillis()
            currentUtteranceStartMs = 0L

            try {
                record.startRecording()
            } catch (e: Exception) {
                LiveCaptionBus.markStopped("录音启动失败：${e.message}")
                cleanupResources(save = false, wavFile = wavFile, settings = settings)
                return@launch
            }

            updateNotification("正在听译 · ${source.label}")

            val pcmBuf = ShortArray(CHUNK_SAMPLES)
            var lastUiPush = 0L

            while (isActive && !isStopping) {
                val read = record.read(pcmBuf, 0, pcmBuf.size)
                if (read > 0) {
                    writer.appendSamples(pcmBuf, read)
                    ringBuffer.append(pcmBuf, read)

                    val nowRelMs = System.currentTimeMillis() - sessionStartMs
                    val update = localAsr.feedPcm(pcmBuf, read)

                    if (update.text.isNotBlank()) {
                        if (latestPartialEn.isBlank()) {
                            currentUtteranceStartMs = (nowRelMs - 600L).coerceAtLeast(0L)
                        }
                        latestPartialEn = update.text
                    }

                    if (update.isEndpoint && latestPartialEn.isNotBlank()) {
                        val finalizedEn = latestPartialEn
                        val segStart = currentUtteranceStartMs
                        val segEnd = nowRelMs
                        latestPartialEn = ""
                        currentUtteranceStartMs = nowRelMs

                        val seg = TranscriptSegment(
                            startMs = segStart,
                            endMs = segEnd,
                            en = finalizedEn,
                            zh = ""
                        )
                        val segIndex: Int
                        synchronized(segmentsLock) {
                            recordedSegments.add(seg)
                            segIndex = recordedSegments.lastIndex
                        }
                        pushUiSnapshot(nowRelMs)
                        pushOverlayHistory(finalizedEn, latestZh)

                        // Pure English mode skips translation entirely (zero latency, zero API cost)
                        if (bilingualEnabled) {
                            serviceScope.launch {
                                val zh = translator?.translate(settings, finalizedEn).orEmpty()
                                if (zh.isNotBlank()) {
                                    latestZh = zh
                                    synchronized(segmentsLock) {
                                        if (segIndex in recordedSegments.indices) {
                                            val cur = recordedSegments[segIndex]
                                            recordedSegments[segIndex] = cur.copy(zh = zh)
                                        }
                                    }
                                    pushUiSnapshot(System.currentTimeMillis() - sessionStartMs)
                                    pushOverlayHistory(latestPartialEn.ifBlank { finalizedEn }, zh)
                                }
                            }
                        }
                    } else if (System.currentTimeMillis() - lastUiPush >= 220L) {
                        lastUiPush = System.currentTimeMillis()
                        pushUiSnapshot(nowRelMs)
                        if (latestPartialEn.isNotBlank()) {
                            pushOverlayHistory(latestPartialEn, latestZh)
                        }
                    }
                }
            }

            // Flush trailing partial utterance on stop
            if (latestPartialEn.isNotBlank()) {
                val endMs = System.currentTimeMillis() - sessionStartMs
                synchronized(segmentsLock) {
                    recordedSegments.add(
                        TranscriptSegment(
                            startMs = currentUtteranceStartMs,
                            endMs = endMs,
                            en = latestPartialEn,
                            zh = latestZh
                        )
                    )
                }
            }

            cleanupResources(save = saveOnStop, wavFile = wavFile, settings = settings)
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildAudioRecord(
        source: CaptureSource,
        resultCode: Int,
        projectionData: Intent?
    ): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE * 2)

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        return if (source == CaptureSource.SYSTEM_AUDIO) {
            requireNotNull(projectionData) { "缺少系统内录授权数据" }
            val projMgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = projMgr.getMediaProjection(resultCode, projectionData)
                ?: error("系统拒绝了内录授权")
            mediaProjection = projection
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(config)
                .build()
        } else {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }
    }

    private fun handleGrabSentence() {
        if (sessionStartMs == 0L) return
        vibrateLight()
        overlay?.flashGrabbed()
        serviceScope.launch {
            val clipDir = File(filesDir, "clips").apply { mkdirs() }
            val clipFile = File(clipDir, "clip_${System.currentTimeMillis()}.wav")
            val samples = ringBuffer.snapshotLast(SAMPLE_RATE * 15)
            if (samples.isNotEmpty()) {
                WavFileWriter.writeClip(clipFile, samples, SAMPLE_RATE)
            }

            val grabbedEn: String
            val grabbedZh: String
            synchronized(segmentsLock) {
                if (latestPartialEn.isNotBlank()) {
                    grabbedEn = latestPartialEn
                    grabbedZh = latestZh
                    val nowRel = System.currentTimeMillis() - sessionStartMs
                    recordedSegments.add(
                        TranscriptSegment(
                            startMs = currentUtteranceStartMs,
                            endMs = nowRel,
                            en = grabbedEn,
                            zh = grabbedZh,
                            isGrabbed = true,
                            clipPath = clipFile.takeIf { it.exists() }?.absolutePath
                        )
                    )
                    latestPartialEn = ""
                    asr?.forceReset()
                } else if (recordedSegments.isNotEmpty()) {
                    val lastIdx = recordedSegments.lastIndex
                    val last = recordedSegments[lastIdx]
                    grabbedEn = last.en
                    grabbedZh = last.zh
                    recordedSegments[lastIdx] = last.copy(
                        isGrabbed = true,
                        clipPath = clipFile.takeIf { it.exists() }?.absolutePath
                    )
                } else {
                    grabbedEn = "Captured audio highlight"
                    grabbedZh = "原声片段已摘录"
                }
            }

            grabCounter += 1
            val app = application as EchoApplication
            val dao = app.database.echoDao()
            dao.insertVocabCards(
                listOf(
                    VocabCardEntity(
                        sourceType = "GRABBED",
                        word = grabbedEn.take(48),
                        ipa = "",
                        zhMeaning = grabbedZh.ifBlank { "来自${activeSource.label}的抓句" },
                        exampleEn = grabbedEn,
                        exampleZh = grabbedZh,
                        isStarred = true
                    )
                )
            )
            pushUiSnapshot(System.currentTimeMillis() - sessionStartMs)
            LiveCaptionBus.emitMessage("已抓句并保存原声切片（共 $grabCounter 句）")
        }
    }

    private fun stopCaptureAndSave() {
        isStopping = true
    }

    private suspend fun cleanupResources(save: Boolean, wavFile: File, settings: AppSettings) {
        val durationMs = if (sessionStartMs > 0L) (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0L) else 0L
        try { audioRecord?.stop() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
        try { asr?.release() } catch (_: Exception) {}
        asr = null
        try { wavWriter?.finish() } catch (_: Exception) {}
        wavWriter = null

        val snapshotSegments = synchronized(segmentsLock) { recordedSegments.toList() }

        if (save && durationMs >= 2000L && wavFile.exists()) {
            val app = application as EchoApplication
            val dao = app.database.echoDao()
            val timeTitle = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(sessionStartMs))
            val title = "${activeSource.label} · $timeTitle"
            val subtitle = "${snapshotSegments.size} 句字幕 · $grabCounter 句抓句"
            val transcriptJson = Json.encodeToString(snapshotSegments)
            dao.insertAudioEntry(
                AudioEntryEntity(
                    title = title,
                    subtitle = subtitle,
                    sourceType = "RECORDING",
                    audioPathOrUrl = wavFile.absolutePath,
                    coverColorInt = if (activeSource == CaptureSource.SYSTEM_AUDIO) 0xFF3E5C5E.toInt() else 0xFF8C5332.toInt(),
                    durationMs = durationMs,
                    transcriptJson = transcriptJson
                )
            )
            val todayKey = LocalDate.now().toString()
            val prev = dao.getActivityForDate(todayKey) ?: DailyActivityEntity(todayKey)
            dao.upsertActivity(prev.copy(listenSeconds = prev.listenSeconds + (durationMs / 1000L).toInt()))
            try { MascotWidget().updateAll(this@LiveCaptionService) } catch (_: Exception) {}
            LiveCaptionBus.emitMessage("已保存录音与 ${snapshotSegments.size} 句双语逐字稿到精听库")
        } else {
            wavFile.delete()
        }

        overlay?.hide()
        LiveCaptionBus.markStopped(if (save) "已保存并停止" else "已停止（未保存）")
        stopForegroundCompat()
        stopSelf()
    }

    private fun pushOverlayHistory(displayEn: String, displayZh: String) {
        val snap = synchronized(segmentsLock) { recordedSegments.toList() }
        val showZh = bilingualEnabled
        val full = TranscriptFormatter.formatAll(snap, latestPartialEn, if (showZh) latestZh else "", includeChinese = showZh)
        val count = TranscriptFormatter.countSentences(snap, latestPartialEn)
        overlay?.updateHistory(displayEn, if (showZh) displayZh else "", full, count, activeSource.badge, bilingual = showZh)
    }

    private fun handleCopyAllTranscript(): Int {
        val snap = synchronized(segmentsLock) { recordedSegments.toList() }
        val showZh = bilingualEnabled
        val full = TranscriptFormatter.formatAll(snap, latestPartialEn, if (showZh) latestZh else "", includeChinese = showZh)
        val count = TranscriptFormatter.countSentences(snap, latestPartialEn)
        if (full.isBlank()) {
            LiveCaptionBus.emitMessage("当前还没有可复制的字幕")
            return 0
        }
        vibrateLight()
        Handler(Looper.getMainLooper()).post {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("EchoFlow 实时字幕", full))
            } catch (_: Exception) {}
        }
        LiveCaptionBus.emitMessage("已复制全部 $count 句字幕")
        return count
    }

    private fun pushUiSnapshot(elapsedMs: Long) {
        val copy = synchronized(segmentsLock) { recordedSegments.toList() }
        LiveCaptionBus.update {
            it.copy(
                currentEn = latestPartialEn,
                currentZh = latestZh,
                segments = copy,
                elapsedMs = elapsedMs,
                grabCount = grabCounter
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_LIVE_CAPTION)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val grabIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LiveCaptionService::class.java).setAction(ACTION_GRAB_SENTENCE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val discardIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, LiveCaptionService::class.java).setAction(ACTION_STOP_DISCARD),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopSaveIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, LiveCaptionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_fox_mascot_dark)
            .setContentTitle("EchoFlow 实时字幕")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "抓这句", grabIntent)
            .addAction(0, "停止", discardIntent)
            .addAction(0, "保存入库", stopSaveIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "实时字幕与录制",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setSound(null, null)
            enableVibration(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun vibrateLight() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        isStopping = true
        overlay?.hide()
        translator?.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.echoflow.app.action.CAPTION_START"
        const val ACTION_STOP = "com.echoflow.app.action.CAPTION_STOP"
        const val ACTION_STOP_DISCARD = "com.echoflow.app.action.CAPTION_STOP_DISCARD"
        const val ACTION_GRAB_SENTENCE = "com.echoflow.app.action.CAPTION_GRAB"
        const val ACTION_COPY_ALL = "com.echoflow.app.action.CAPTION_COPY_ALL"
        const val ACTION_TOGGLE_OVERLAY = "com.echoflow.app.action.CAPTION_TOGGLE_OVERLAY"
        const val ACTION_SET_BILINGUAL = "com.echoflow.app.action.CAPTION_SET_BILINGUAL"

        const val EXTRA_SOURCE = "extra_source"
        const val EXTRA_SHOW_OVERLAY = "extra_show_overlay"
        const val EXTRA_BILINGUAL = "extra_bilingual"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        private const val CHANNEL_ID = "echoflow_live_caption"
        private const val NOTIF_ID = 2002
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_SAMPLES = 1600 // 100ms
    }
}
