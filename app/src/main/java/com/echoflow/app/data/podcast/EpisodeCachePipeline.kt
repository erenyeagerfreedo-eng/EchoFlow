package com.echoflow.app.data.podcast

import android.content.Context
import com.echoflow.app.data.audio.OfflineModelManager
import com.echoflow.app.data.caption.AudioSliceTranscriber
import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.remote.DashScopeAsrClient
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.service.EchoPlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

enum class CacheTaskPhase {
    DOWNLOADING,
    GENERATING,
    ERROR
}

data class EpisodeCacheTask(
    val key: String,
    val title: String,
    val phase: CacheTaskPhase,
    val progress: Float, // 0f..1f (overall: 0..0.35 download, 0.35..1.0 bilingual gen), or -1f indeterminate
    val statusText: String
)

/** 纯 Kotlin 字幕 JSON 辅助工具（JVM 可直接单元测试） */
object TranscriptHelper {
    fun parseSegments(rawJson: String): List<TranscriptSegment> {
        if (rawJson.isBlank() || rawJson == "[]") return emptyList()
        return runCatching {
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
        }.getOrDefault(emptyList())
    }

    fun hasBilingual(rawJson: String): Boolean {
        return parseSegments(rawJson).any { it.zh.isNotBlank() }
    }

    fun serializeSegments(list: List<TranscriptSegment>): String {
        return buildJsonArray {
            list.forEach { seg ->
                add(buildJsonObject {
                    put("startMs", seg.startMs)
                    put("endMs", seg.endMs)
                    put("en", seg.en)
                    put("zh", seg.zh)
                    put("isGrabbed", seg.isGrabbed)
                    if (!seg.clipPath.isNullOrBlank()) put("clipPath", seg.clipPath)
                })
            }
        }.toString()
    }

    fun mapPipelineProgress(phase: CacheTaskPhase, innerPct: Int): Float {
        val clamped = innerPct.coerceIn(0, 100) / 100f
        return when (phase) {
            CacheTaskPhase.DOWNLOADING -> (clamped * 0.35f).coerceIn(0.01f, 0.35f)
            CacheTaskPhase.GENERATING -> (0.35f + clamped * 0.65f).coerceIn(0.35f, 0.99f)
            CacheTaskPhase.ERROR -> 0f
        }
    }
}

/**
 * 全局「一键缓存 + 同步生成精准中英伴读」后台管线：
 * - 自有 Application 级协程域，切页面/收起播客绝不中断
 * - 阶段 1 (0%~35%)：下载 MP3 到 filesDir/podcasts/ 并写入 Room
 * - 阶段 2 (35%~100%)：紧接自动调用 VAD 静音切句 + 批量翻译，每 10 句立刻落盘并热注入当前播放器
 */
object EpisodeCachePipeline {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow<Map<String, EpisodeCacheTask>>(emptyMap())
    val tasks: StateFlow<Map<String, EpisodeCacheTask>> = _tasks.asStateFlow()

    fun isRunning(key: String): Boolean {
        val t = _tasks.value[key] ?: return false
        return t.phase == CacheTaskPhase.DOWNLOADING || t.phase == CacheTaskPhase.GENERATING
    }

    fun isWorkingFor(source: String, title: String = ""): Boolean {
        val t = taskFor(source, title) ?: return false
        return t.phase == CacheTaskPhase.DOWNLOADING || t.phase == CacheTaskPhase.GENERATING
    }

    fun taskFor(sourceOrTitle: String, altTitle: String = ""): EpisodeCacheTask? {
        val map = _tasks.value
        map[sourceOrTitle]?.let { return it }
        if (altTitle.isNotBlank()) {
            map.values.firstOrNull { it.title == altTitle }?.let { return it }
        }
        return null
    }

    fun enqueueCacheAndBilingual(
        context: Context,
        dao: EchoDao,
        settings: AppSettings,
        apiClient: AiApiClient,
        title: String,
        feedName: String,
        remoteUrl: String,
        durationFallbackMs: Long = 360_000L,
        existingLocalEntry: AudioEntryEntity? = null,
        onToast: ((String) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val key = remoteUrl.ifBlank { existingLocalEntry?.audioPathOrUrl.orEmpty() }.ifBlank { title }
        if (key.isBlank() || isRunning(key)) return

        scope.launch {
            var localEntry = existingLocalEntry ?: dao.findCachedByTitle(title)
            val localFileExists = localEntry != null &&
                localEntry.audioPathOrUrl.startsWith("/") &&
                File(localEntry.audioPathOrUrl).exists()

            // 阶段 1：下载音频（若本地已有则直接跳过）
            if (!localFileExists) {
                if (!remoteUrl.startsWith("http")) {
                    setError(key, title, "缺少有效的音频链接")
                    onToast?.let { cb -> kotlinx.coroutines.withContext(Dispatchers.Main) { cb("缺少有效的音频链接") } }
                    return@launch
                }
                updateTask(key, EpisodeCacheTask(key, title, CacheTaskPhase.DOWNLOADING, -1f, "下载中…"))
                val dir = File(appCtx.filesDir, "podcasts").apply { mkdirs() }
                val dest = File(dir, "rss_${System.currentTimeMillis()}.mp3")
                val dlRes = RssPodcastClient.downloadAudio(
                    url = remoteUrl,
                    destFile = dest,
                    proxyBase = settings.podcastProxyUrl,
                    onProgress = { written, total ->
                        val innerPct = if (total > 0L) ((written * 100L) / total).toInt().coerceIn(0, 100) else -1
                        if (innerPct >= 0) {
                            updateTask(
                                key,
                                EpisodeCacheTask(
                                    key = key,
                                    title = title,
                                    phase = CacheTaskPhase.DOWNLOADING,
                                    progress = TranscriptHelper.mapPipelineProgress(CacheTaskPhase.DOWNLOADING, innerPct),
                                    statusText = "下载中 $innerPct%"
                                )
                            )
                        }
                    }
                )
                val file = dlRes.getOrElse { err ->
                    val msg = err.message ?: "下载失败，请重试"
                    setError(key, title, msg)
                    onToast?.let { cb -> kotlinx.coroutines.withContext(Dispatchers.Main) { cb(msg) } }
                    return@launch
                }

                val entryToInsert = AudioEntryEntity(
                    title = title,
                    subtitle = "$feedName · 生成双语中…",
                    sourceType = "RSS",
                    audioPathOrUrl = file.absolutePath,
                    coverColorInt = 0xFF1F2937.toInt(),
                    durationMs = durationFallbackMs,
                    transcriptJson = "[]"
                )
                val newId = dao.insertAudioEntry(entryToInsert)
                localEntry = entryToInsert.copy(id = newId)
            } else {
                dao.updateAudioSubtitle(localEntry!!.id, "$feedName · 生成双语中…")
            }

            val readyEntry = localEntry!!

            // 阶段 2：无缝自动生成精准双语时间轴并热注入当前播放器（有百炼 Key 时无需本地 36MB 识别包）
            if (!DashScopeAsrClient.isAvailable(settings) &&
                !OfflineModelManager.isAsrReady(appCtx) &&
                !OfflineModelManager.hasBundledAsset(appCtx, "asr-en", "encoder.int8.onnx")
            ) {
                dao.updateAudioSubtitle(readyEntry.id, "$feedName · 已离线（缺识别包）")
                setError(key, title, "音频已存，请先下载离线识别包")
                onToast?.let { cb ->
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        cb("音频已缓存，请先在「设置 → 离线语音包」下载识别包（36 MB）")
                    }
                }
                return@launch
            }

            updateTask(
                key,
                EpisodeCacheTask(
                    key = key,
                    title = title,
                    phase = CacheTaskPhase.GENERATING,
                    progress = 0.36f,
                    statusText = "生成双语中…"
                )
            )

            val genRes = AudioSliceTranscriber.prepareBilingualTranscript(
                context = appCtx,
                filePath = readyEntry.audioPathOrUrl,
                settings = settings,
                apiClient = apiClient,
                remoteUrl = remoteUrl,
                dao = dao,
                onProgress = { pct, msg ->
                    updateTask(
                        key,
                        EpisodeCacheTask(
                            key = key,
                            title = title,
                            phase = CacheTaskPhase.GENERATING,
                            progress = TranscriptHelper.mapPipelineProgress(CacheTaskPhase.GENERATING, pct),
                            statusText = msg.ifBlank { "生成双语 $pct%" }
                        )
                    )
                },
                onSegmentsUpdated = { updated ->
                    // 仅落盘进度数据，不半途提前热注入激活「中英」假象，等全部完成一次性启用
                    val json = TranscriptHelper.serializeSegments(updated)
                    dao.updateAudioTranscript(readyEntry.id, json)
                }
            )

            genRes.fold(
                onSuccess = { list ->
                    val finalJson = TranscriptHelper.serializeSegments(list)
                    dao.updateAudioTranscript(readyEntry.id, finalJson)
                    val hasZh = list.any { it.zh.isNotBlank() }
                    dao.updateAudioSubtitle(
                        readyEntry.id,
                        if (hasZh) "$feedName · 双语已就绪" else "$feedName · 纯英字幕已存"
                    )
                    // 必须先移除任务状态，再热注入播放器，确保 isWorkingFor() 已变为 false
                    removeTask(key)
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        EchoPlaybackService.updateLiveTranscriptForMatch(
                            localPath = readyEntry.audioPathOrUrl,
                            remoteUrl = remoteUrl,
                            title = title,
                            transcriptJson = finalJson
                        )
                        onToast?.invoke(
                            if (hasZh) "《${title.take(14)}》双语伴读已就绪"
                            else "《${title.take(14)}》英文字幕已就绪"
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "双语生成失败，点可重试"
                    dao.updateAudioSubtitle(readyEntry.id, "$feedName · 已离线（点重试双语）")
                    setError(key, title, msg)
                    onToast?.let { cb ->
                        kotlinx.coroutines.withContext(Dispatchers.Main) { cb(msg) }
                    }
                }
            )
        }
    }

    private fun updateTask(key: String, task: EpisodeCacheTask) {
        _tasks.update { it + (key to task) }
    }

    private fun setError(key: String, title: String, msg: String) {
        _tasks.update { it + (key to EpisodeCacheTask(key, title, CacheTaskPhase.ERROR, 0f, msg)) }
    }

    private fun removeTask(key: String) {
        _tasks.update { it - key }
    }
}
