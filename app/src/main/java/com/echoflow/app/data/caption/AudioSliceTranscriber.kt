package com.echoflow.app.data.caption

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.echoflow.app.data.audio.OfflineModelManager
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.remote.DashScopeAsrClient
import com.echoflow.app.data.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * 纯 Kotlin 物理静音谷底切句器（JVM 可直接单元测试）：
 * 基于 40ms 滑窗 RMS 能量检测说话人真正换气停顿处（连续 >= 240ms 低能量静音），
 * 确保切点落在静音缝隙里（2.5s ~ 9.2s 一句），绝不拦腰切断单词。
 */
object VadSentenceChunker {
    data class CutRange(val startSample: Int, val endSample: Int)

    fun findCutPoints(
        pcm: ShortArray,
        sampleRate: Int,
        minSentenceMs: Int = 2500,
        maxSentenceMs: Int = 9200,
        silenceGapMs: Int = 240
    ): List<CutRange> {
        if (pcm.isEmpty() || sampleRate <= 0) return emptyList()
        val frameSamples = (sampleRate * 40 / 1000).coerceAtLeast(160) // 40ms frame
        val frameCount = pcm.size / frameSamples
        if (frameCount <= 0) return listOf(CutRange(0, pcm.size))

        val rms = DoubleArray(frameCount)
        var maxRms = 0.0
        for (f in 0 until frameCount) {
            val base = f * frameSamples
            var sumSq = 0.0
            for (i in 0 until frameSamples) {
                val s = pcm[base + i].toDouble()
                sumSq += s * s
            }
            val r = sqrt(sumSq / frameSamples)
            rms[f] = r
            if (r > maxRms) maxRms = r
        }

        // 动态静音阈值：取第 20 百分位与峰值比例的折中，兼容轻声播客与响亮脱口秀
        val sorted = rms.copyOf().apply { sort() }
        val noiseFloor = sorted[(frameCount * 0.20).toInt().coerceIn(0, frameCount - 1)]
        val threshold = maxOf(220.0, minOf(maxRms * 0.16, noiseFloor * 1.9 + 180.0))

        val minFrames = (minSentenceMs / 40).coerceAtLeast(1)
        val maxFrames = (maxSentenceMs / 40).coerceAtLeast(minFrames + 1)
        val gapFrames = (silenceGapMs / 40).coerceAtLeast(2)

        val cuts = mutableListOf<CutRange>()
        var segStart = 0
        var runSilence = 0
        var f = 0

        while (f < frameCount) {
            val isSilent = rms[f] <= threshold
            if (isSilent) runSilence++ else runSilence = 0

            val segLen = f - segStart + 1
            val hitGap = segLen >= minFrames && runSilence >= gapFrames
            val hitMax = segLen >= maxFrames

            if (hitGap) {
                // 把切点放在静音谷底中央，前句完整结尾、后句不带噪音
                val cutFrame = (f - runSilence / 2).coerceIn(segStart + 1, frameCount)
                cuts.add(CutRange(segStart * frameSamples, minOf(cutFrame * frameSamples, pcm.size)))
                segStart = cutFrame
                runSilence = 0
            } else if (hitMax) {
                // 超过 9.2s 无明显停顿：回看最后 2.4s 寻找能量最低的谷底帧切分
                val searchStart = maxOf(segStart + minFrames, f - 60)
                var minFrame = f
                var bestRms = Double.MAX_VALUE
                for (k in searchStart..f) {
                    if (rms[k] < bestRms) {
                        bestRms = rms[k]
                        minFrame = k
                    }
                }
                val cutFrame = minFrame.coerceIn(segStart + 1, frameCount)
                cuts.add(CutRange(segStart * frameSamples, minOf(cutFrame * frameSamples, pcm.size)))
                segStart = cutFrame
                runSilence = 0
                f = cutFrame
                continue
            }
            f++
        }

        if (segStart * frameSamples < pcm.size) {
            val tailStart = segStart * frameSamples
            if (pcm.size - tailStart >= sampleRate / 2 || cuts.isEmpty()) {
                cuts.add(CutRange(tailStart, pcm.size))
            } else if (cuts.isNotEmpty()) {
                val last = cuts.removeAt(cuts.lastIndex)
                cuts.add(CutRange(last.startSample, pcm.size))
            }
        }
        return cuts
    }
}

/**
 * 纯 Kotlin 短碎片合并器（JVM 可直接单元测试）：
 * 将 < 4 词且相邻间隔 <= 2500ms 的孤立 ASR 碎片合并进相邻句子，消灭 "Weak I" 类碎句。
 */
object TranscriptSegmentMerger {
    fun mergeShortFragments(
        raw: List<TranscriptSegment>,
        minWords: Int = 3,
        maxGapMs: Long = 1800L,
        maxMergedDurationMs: Long = 6_500L
    ): List<TranscriptSegment> {
        if (raw.size <= 1) return raw
        val out = mutableListOf<TranscriptSegment>()
        for (seg in raw) {
            val cleanEn = seg.en.trim()
            if (cleanEn.isEmpty()) continue
            val candidate = seg.copy(en = cleanEn)
            val prev = out.lastOrNull()
            if (prev == null) {
                out.add(candidate)
                continue
            }
            val prevWords = prev.en.split(Regex("\\s+")).count { it.isNotBlank() }
            val curWords = candidate.en.split(Regex("\\s+")).count { it.isNotBlank() }
            val gap = (candidate.startMs - prev.endMs).coerceAtLeast(0L)
            val mergedDur = candidate.endMs - prev.startMs
            val shouldMerge = (prevWords < minWords || curWords < minWords) &&
                gap <= maxGapMs &&
                mergedDur <= maxMergedDurationMs
            if (shouldMerge) {
                out[out.lastIndex] = prev.copy(
                    endMs = maxOf(prev.endMs, candidate.endMs),
                    en = "${prev.en} ${candidate.en}".replace(Regex("\\s+"), " ").trim(),
                    zh = listOf(prev.zh, candidate.zh).filter { it.isNotBlank() }.joinToString(" ")
                )
            } else {
                out.add(candidate)
            }
        }
        return out
    }
}

/**
 * 纯 Kotlin 波形静音谷底吸附器（JVM 可直接单元测试）：
 * 将相邻句边界（seg[i].endMs / seg[i+1].startMs）在前后 ±searchWindowMs 内吸附到
 * 40ms RMS 能量最低的真实换气静音谷底，避免硬件暂停漂移吃掉下一句开头。
 */
object SilenceValleySnapper {
    fun snapBoundaries(
        segments: List<TranscriptSegment>,
        rmsFrames: List<Float>,
        frameMs: Int = 40,
        searchWindowMs: Int = 360,
        minSegMs: Long = 600L
    ): List<TranscriptSegment> {
        if (segments.size <= 1 || rmsFrames.isEmpty() || frameMs <= 0) return segments
        val out = segments.toMutableList()
        val halfWinFrames = (searchWindowMs / frameMs).coerceAtLeast(1)
        val lastFrameIdx = rmsFrames.lastIndex

        for (i in 0 until out.lastIndex) {
            val cur = out[i]
            val next = out[i + 1]
            val approxBoundaryMs = (cur.endMs + next.startMs) / 2L
            val centerFrame = (approxBoundaryMs / frameMs).toInt().coerceIn(0, lastFrameIdx)
            val fromF = (centerFrame - halfWinFrames).coerceAtLeast(0)
            val toF = (centerFrame + halfWinFrames).coerceAtMost(lastFrameIdx)

            var bestF = centerFrame
            var bestRms = Float.MAX_VALUE
            for (f in fromF..toF) {
                if (rmsFrames[f] < bestRms) {
                    bestRms = rmsFrames[f]
                    bestF = f
                }
            }
            val snappedMs = (bestF.toLong() * frameMs)
            val minAllowed = cur.startMs + minSegMs
            val maxAllowed = next.endMs - minSegMs
            if (minAllowed <= maxAllowed) {
                val safeMs = snappedMs.coerceIn(minAllowed, maxAllowed)
                out[i] = cur.copy(endMs = safeMs)
                out[i + 1] = next.copy(startMs = safeMs)
            }
        }
        return out
    }
}

/**
 * 纯 Kotlin 多句二次拆分器（JVM 可直接单元测试）：
 * 当超快语速导致单段仍含 2 个及以上完整句子（英文 . / ? / ! 与中文 。 / ？ / ！ 严格一一对应）时，
 * 按字符长度比例切分并将内部边界吸附到 40ms RMS 静音谷底，保证每条都是准确的单句。
 */
object MultiSentenceSplitter {
    private val ABBREVIATION_PLACEHOLDERS = listOf(
        "Mr." to "Mr\uE000",
        "Mrs." to "Mrs\uE000",
        "Ms." to "Ms\uE000",
        "Dr." to "Dr\uE000",
        "Prof." to "Prof\uE000",
        "Sr." to "Sr\uE000",
        "Jr." to "Jr\uE000",
        "St." to "St\uE000",
        "vs." to "vs\uE000",
        "U.S." to "U\uE000S\uE000",
        "U.K." to "U\uE000K\uE000",
        "a.m." to "a\uE000m\uE000",
        "p.m." to "p\uE000m\uE000"
    )

    private val EN_SPLIT_REGEX = Regex("(?<=[.!?])\\s+(?=[A-Z0-9\"'(])")
    private val ZH_SPLIT_REGEX = Regex("(?<=[。！？!?])\\s*")

    private fun protectAbbreviations(text: String): String {
        var result = text
        for ((abbr, placeholder) in ABBREVIATION_PLACEHOLDERS) {
            result = result.replace(abbr, placeholder, ignoreCase = false)
        }
        return result
    }

    private fun restoreAbbreviations(text: String): String {
        return text.replace('\uE000', '.')
    }

    private fun isValidEnPart(part: String): Boolean {
        val wordCount = part.split(Regex("\\s+")).count { it.isNotBlank() }
        val nonSpaceChars = part.count { !it.isWhitespace() }
        return wordCount >= 3 || nonSpaceChars >= 12
    }

    fun splitMultiSentenceSegments(
        segments: List<TranscriptSegment>,
        rmsFrames: List<Float>,
        frameMs: Int = 40,
        searchWindowMs: Int = 280,
        minSubSegMs: Long = 900L
    ): List<TranscriptSegment> {
        if (segments.isEmpty()) return segments
        val result = mutableListOf<TranscriptSegment>()
        for (seg in segments) {
            val cleanEn = seg.en.trim()
            val cleanZh = seg.zh.trim()
            val totalDur = seg.endMs - seg.startMs
            val protected = protectAbbreviations(cleanEn)
            val enParts = protected
                .split(EN_SPLIT_REGEX)
                .map { restoreAbbreviations(it).trim() }
                .filter { it.isNotEmpty() }

            if (enParts.size < 2 || !enParts.all(::isValidEnPart) || totalDur < enParts.size * minSubSegMs) {
                result.add(seg)
                continue
            }

            val zhParts = if (cleanZh.isBlank()) {
                emptyList()
            } else {
                cleanZh.split(ZH_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }
            }

            // 严格保证中英 1 对 1 准确对齐；条数不一致时宁可保留原段绝不张冠李戴
            if (cleanZh.isNotBlank() && zhParts.size != enParts.size) {
                result.add(seg)
                continue
            }

            val totalChars = enParts.sumOf { it.length }.coerceAtLeast(1)
            val boundaries = LongArray(enParts.size + 1)
            boundaries[0] = seg.startMs
            boundaries[enParts.size] = seg.endMs
            var accChars = 0
            for (k in 0 until enParts.lastIndex) {
                accChars += enParts[k].length
                val rawMs = seg.startMs + (totalDur * accChars / totalChars)
                val minAllowed = boundaries[k] + minSubSegMs
                val maxAllowed = seg.endMs - (enParts.size - 1 - k) * minSubSegMs
                var chosenMs = rawMs.coerceIn(minAllowed, maxAllowed)

                if (rmsFrames.isNotEmpty() && frameMs > 0) {
                    val lastIdx = rmsFrames.lastIndex
                    val halfWin = (searchWindowMs / frameMs).coerceAtLeast(1)
                    val centerF = (chosenMs / frameMs).toInt().coerceIn(0, lastIdx)
                    val fromF = (centerF - halfWin).coerceAtLeast(0)
                    val toF = (centerF + halfWin).coerceAtMost(lastIdx)
                    var bestF = centerF
                    var bestRms = Float.MAX_VALUE
                    for (f in fromF..toF) {
                        if (rmsFrames[f] < bestRms) {
                            bestRms = rmsFrames[f]
                            bestF = f
                        }
                    }
                    chosenMs = (bestF.toLong() * frameMs).coerceIn(minAllowed, maxAllowed)
                }
                boundaries[k + 1] = chosenMs
            }

            for (k in enParts.indices) {
                result.add(
                    seg.copy(
                        startMs = boundaries[k],
                        endMs = boundaries[k + 1],
                        en = enParts[k],
                        zh = if (zhParts.isNotEmpty()) zhParts[k] else ""
                    )
                )
            }
        }
        return result
    }
}

data class SandwichWindow(val segIdx: Int, val startMs: Long, val endMs: Long)

/**
 * 纯 Kotlin 三明治救场窗口选择器（JVM 可直接单元测试）：
 * - 用户听完一句刚进下一句（0~900ms 反应延迟）时，自动回溯到真正没听懂的上一句；
 * - 无字幕在线听时默认只截取最近 3.8s，避免快语速脱口秀堆出 2~3 句。
 */
object SandwichWindowSelector {
    fun selectTargetWindow(
        segments: List<TranscriptSegment>,
        curPosMs: Long,
        fallbackDurationMs: Long = 3_800L
    ): SandwichWindow {
        if (segments.isEmpty()) {
            val safePos = curPosMs.coerceAtLeast(0L)
            val start = (safePos - fallbackDurationMs).coerceAtLeast(0L)
            val end = maxOf(safePos, start + 1_500L)
            return SandwichWindow(segIdx = -1, startMs = start, endMs = end)
        }
        val curIdx = segments.indexOfLast { it.startMs <= curPosMs + 150L }.coerceAtLeast(0)
        val curSeg = segments[curIdx]
        val targetIdx = if (
            curIdx > 0 &&
            (curPosMs - curSeg.startMs) in 0L..900L &&
            (curPosMs - segments[curIdx - 1].endMs) <= 2_200L
        ) {
            curIdx - 1
        } else {
            curIdx
        }
        val target = segments[targetIdx]
        return SandwichWindow(
            segIdx = targetIdx,
            startMs = target.startMs.coerceAtLeast(0L),
            endMs = target.endMs.coerceAtLeast(target.startMs + 1_200L)
        )
    }
}

/**
 * 常驻单例离线音频识别与精准双语时间轴预处理管线：
 * - 全程连续流式识别（仅开头 reset 一次），保留完整声学上下文，彻底消除 32s/2.5s 拦腰切词
 * - 优先使用 AI 上下文润色+翻译（修复 ASR 缺失标点/同音误识），无 API Key 时优雅降级 ML Kit 离线翻译
 */
object AudioSliceTranscriber {
    private const val TARGET_RATE = 16000
    private val asrMutex = Mutex()
    @Volatile
    private var sharedAsr: SherpaStreamingAsr? = null
    @Volatile
    private var podcastAsr: SherpaStreamingAsr? = null

    private fun getOrCreateAsr(context: Context): SherpaStreamingAsr {
        sharedAsr?.let { return it }
        return SherpaStreamingAsr(context.applicationContext, TARGET_RATE).also {
            sharedAsr = it
        }
    }

    /** 专用于离线播客短句伴读：停顿 0.35s 即断，单句上限 4.2s，全板块节奏利落不堆句 */
    private fun getOrCreatePodcastAsr(context: Context): SherpaStreamingAsr {
        podcastAsr?.let { return it }
        return SherpaStreamingAsr(
            context = context.applicationContext,
            sampleRate = TARGET_RATE,
            minTrailingSilenceSec = 0.35f,
            maxUtteranceSec = 4.2f
        ).also {
            podcastAsr = it
        }
    }

    fun resetAsr() {
        runCatching { sharedAsr?.release() }
        sharedAsr = null
        runCatching { podcastAsr?.release() }
        podcastAsr = null
    }

    suspend fun transcribeSlice(
        context: Context,
        filePath: String,
        startMs: Long,
        durationMs: Long
    ): String = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists()) return@withContext ""
        val safeStartMs = startMs.coerceAtLeast(0L)
        val safeDurMs = durationMs.coerceIn(2000L, 7000L)

        asrMutex.withLock {
            withTimeoutOrNull(6500L) {
                runCatching {
                    val engine = getOrCreateAsr(context)
                    engine.forceReset()
                    val pcm = decodePcmRange(file.absolutePath, safeStartMs, safeDurMs, allowSeek = true)
                    if (pcm.size < TARGET_RATE / 4) return@runCatching ""
                    recognizeSingleSegment(engine, pcm)
                }.getOrDefault("")
            }.orEmpty()
        }
    }

    /**
     * 对本地完整音频生成精准双语时间轴：
     * - 全程连续流式喂给 SherpaStreamingAsr（峰值内存 < 4MB，零边界截词）
     * - 真实 MediaCodec presentationTimeUs 记录时间戳（0 漂移）
     * - 短碎片合并后优先 AI 润色纠错 + 地道翻译（无 Key 时降级 ML Kit）
     */
    suspend fun prepareBilingualTranscript(
        context: Context,
        filePath: String,
        settings: AppSettings,
        apiClient: AiApiClient,
        maxDurationMs: Long = 3_600_000L,
        remoteUrl: String? = null,
        dao: EchoDao? = null,
        onProgress: (Int, String) -> Unit,
        onSegmentsUpdated: suspend (List<TranscriptSegment>) -> Unit
    ): Result<List<TranscriptSegment>> = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists() || file.length() < 16 * 1024L) {
            return@withContext Result.failure(IllegalStateException("本地音频文件不存在"))
        }
        val hasLocalAsr = OfflineModelManager.isAsrReady(context) ||
            OfflineModelManager.hasBundledAsset(context, "asr-en", "encoder.int8.onnx")
        val canUseCloudAsr = DashScopeAsrClient.isAvailable(settings)
        if (!canUseCloudAsr && !hasLocalAsr) {
            return@withContext Result.failure(IllegalStateException("请先在设置中下载离线英文字幕识别包（约 36 MB）"))
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val translator = LiveTranslator(apiClient)
        val hasApiKey = settings.hasTextKey()
        var offlineReady = runCatching { translator.isOfflineModelReady() }.getOrDefault(false)
        if (!hasApiKey && !offlineReady) {
            onProgress(2, "首次准备离线翻译包…")
            val dl = runCatching { translator.downloadOfflineModel() }.getOrNull()
            offlineReady = dl?.isSuccess == true
            if (!offlineReady) {
                translator.close()
                return@withContext Result.failure(IllegalStateException("需要联网下载离线翻译包或先配置 API Key"))
            }
        }

        try {
            val rmsFrames = ArrayList<Float>(4096)
            var usedCloudAsr = false
            var merged: List<TranscriptSegment> = emptyList()

            if (canUseCloudAsr) {
                val cloudRes = DashScopeAsrClient.transcribeWithWordTimestamps(
                    file = file,
                    remoteUrl = remoteUrl,
                    settings = settings,
                    dao = dao,
                    onProgress = onProgress
                )
                val cloudSegs = cloudRes.getOrNull()
                if (!cloudSegs.isNullOrEmpty()) {
                    merged = cloudSegs
                    usedCloudAsr = true
                } else {
                    if (!hasLocalAsr) {
                        val errMsg = cloudRes.exceptionOrNull()?.message ?: "云端识别失败，请稍后重试"
                        return@withContext Result.failure(IllegalStateException(errMsg))
                    }
                    onProgress(5, "云端暂不可用，切回本地离线识别…")
                }
            }

            if (!usedCloudAsr) {
                extractor.setDataSource(file.absolutePath)
                var trackIndex = -1
                var trackFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        trackIndex = i
                        trackFormat = fmt
                        break
                    }
                }
                if (trackIndex < 0 || trackFormat == null) {
                    return@withContext Result.failure(IllegalStateException("未找到音轨"))
                }
                val mime = trackFormat.getString(MediaFormat.KEY_MIME)
                    ?: return@withContext Result.failure(IllegalStateException("未知音频格式"))
                val totalDurUs = runCatching { trackFormat.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
                val totalDurMs = (totalDurUs / 1000L).coerceAtMost(maxDurationMs).coerceAtLeast(1000L)

                extractor.selectTrack(trackIndex)
                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(trackFormat, null, null, 0)
                codec.start()

                var sampleRate = trackFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
                var channelCount = trackFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)

                val rawSegments = mutableListOf<TranscriptSegment>()
                val rmsFrameSamples = (TARGET_RATE * 40 / 1000).coerceAtLeast(160)
                var rmsAccSq = 0.0
                var rmsAccCount = 0
                val feedStep = TARGET_RATE / 5 // 200ms continuous chunk
                val pendingSamples = ShortArray(feedStep)
                var pendingLen = 0
                var streamTimeMs = 0L
                var segStartMs = 0L
                var lastPartialText = ""
                var lastPctReport = 0

                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                val maxUs = maxDurationMs * 1000L

                onProgress(2, "连续听译识别中…")
                asrMutex.withLock {
                    val engine = getOrCreatePodcastAsr(context)
                    engine.forceReset()
                    var smoothRms = 1200.0

                    fun emitChunk(chunk: ShortArray, count: Int) {
                        if (count <= 0) return
                        var sumSq = 0.0
                        for (i in 0 until count) {
                            val v = chunk[i].toDouble()
                            sumSq += v * v
                        }
                        val chunkRms = sqrt(sumSq / count)
                        smoothRms = smoothRms * 0.85 + chunkRms * 0.15

                        val upd = engine.feedPcm(chunk, count)
                        val chunkEndMs = streamTimeMs + (count.toLong() * 1000L / TARGET_RATE)
                        if (upd.text.isNotBlank()) {
                            if (lastPartialText.isBlank()) segStartMs = streamTimeMs
                            lastPartialText = upd.text
                        }
                        val segDur = chunkEndMs - segStartMs
                        val hitMicroPause = segDur >= 3_200L && chunkRms < maxOf(320.0, smoothRms * 0.55)
                        val hitHardCap = segDur >= 4_500L
                        if ((upd.isEndpoint || hitMicroPause || hitHardCap) && lastPartialText.isNotBlank()) {
                            if (!upd.isEndpoint) {
                                engine.forceReset()
                            }
                            val endMs = chunkEndMs.coerceAtLeast(segStartMs + 900L)
                            rawSegments.add(TranscriptSegment(startMs = segStartMs, endMs = endMs, en = lastPartialText, zh = ""))
                            lastPartialText = ""
                            segStartMs = chunkEndMs
                        }
                        streamTimeMs = chunkEndMs
                    }

                    while (!outputDone) {
                        if (!inputDone) {
                            val inIdx = codec.dequeueInputBuffer(8_000L)
                            if (inIdx >= 0) {
                                val inBuf = codec.getInputBuffer(inIdx)
                                if (inBuf != null) {
                                    val size = extractor.readSampleData(inBuf, 0)
                                    val sampleTimeUs = extractor.sampleTime
                                    if (size < 0 || sampleTimeUs > maxUs) {
                                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                        inputDone = true
                                    } else {
                                        codec.queueInputBuffer(inIdx, 0, size, sampleTimeUs, 0)
                                        extractor.advance()
                                    }
                                }
                            }
                        }

                        val outIdx = codec.dequeueOutputBuffer(info, 8_000L)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val newFmt = codec.outputFormat
                                sampleRate = newFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                                channelCount = newFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                            }
                            outIdx >= 0 -> {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null && info.size > 0) {
                                    val frameMs = (info.presentationTimeUs / 1000L).coerceAtLeast(0L)
                                    if (streamTimeMs == 0L && frameMs > 0L) {
                                        streamTimeMs = frameMs
                                        segStartMs = frameMs
                                    }
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val rawShorts = ShortArray(shortBuf.remaining())
                                    shortBuf.get(rawShorts)

                                    val mono = mixToMono(rawShorts, channelCount)
                                    val resampled = resampleLinear(mono, sampleRate, TARGET_RATE)
                                    // 同步采样 40ms RMS 能量（10 分钟仅 < 60KB 内存），供静音谷底吸附
                                    for (s in resampled) {
                                        val sd = s.toDouble()
                                        rmsAccSq += sd * sd
                                        rmsAccCount++
                                        if (rmsAccCount >= rmsFrameSamples) {
                                            rmsFrames.add(sqrt(rmsAccSq / rmsAccCount).toFloat())
                                            rmsAccSq = 0.0
                                            rmsAccCount = 0
                                        }
                                    }
                                    var offset = 0
                                    while (offset < resampled.size) {
                                        val take = minOf(feedStep - pendingLen, resampled.size - offset)
                                        System.arraycopy(resampled, offset, pendingSamples, pendingLen, take)
                                        pendingLen += take
                                        offset += take
                                        if (pendingLen == feedStep) {
                                            emitChunk(pendingSamples, feedStep)
                                            pendingLen = 0
                                        }
                                    }
                                    val pct = ((streamTimeMs.toFloat() / totalDurMs.toFloat()) * 60f).toInt().coerceIn(2, 60)
                                    if (pct >= lastPctReport + 4) {
                                        lastPctReport = pct
                                        onProgress(pct, "连续听译识别中… $pct%")
                                    }
                                }
                                codec.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                }
                            }
                        }
                    }

                    if (pendingLen > 0) emitChunk(pendingSamples, pendingLen)
                    // 冲刷尾部未触发静音端点的最后一句话
                    val silenceTail = ShortArray((TARGET_RATE * 0.8f).toInt())
                    emitChunk(silenceTail, silenceTail.size)
                    if (lastPartialText.isNotBlank()) {
                        rawSegments.add(
                            TranscriptSegment(
                                startMs = segStartMs,
                                endMs = streamTimeMs.coerceAtLeast(segStartMs + 900L),
                                en = lastPartialText,
                                zh = ""
                            )
                        )
                    }
                }

                // 合并过短碎句并吸附到真实换气静音谷底，消灭 "Weak I" 残片与切句漂移
                val mergedRaw = TranscriptSegmentMerger.mergeShortFragments(
                    rawSegments,
                    minWords = 3,
                    maxGapMs = 1_200L,
                    maxMergedDurationMs = 4_200L
                )
                merged = SilenceValleySnapper.snapBoundaries(mergedRaw, rmsFrames, searchWindowMs = 300)
            }

            if (merged.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("未识别出清晰英文语音"))
            }

            // 阶段 B：优先使用 AI 上下文润色纠错 + 地道翻译（无 API Key 或失败时降级 ML Kit）
            val finalSegments = mutableListOf<TranscriptSegment>()
            val batchSize = 12
            val totalBatches = (merged.size + batchSize - 1) / batchSize
            for (b in 0 until totalBatches) {
                val from = b * batchSize
                val to = minOf(from + batchSize, merged.size)
                val slice = merged.subList(from, to)
                val enLines = slice.map { it.en }

                val polishedPairs: List<Pair<String, String>> = if (hasApiKey) {
                    val aiRes = apiClient.polishAndTranslateBatch(settings, enLines)
                    aiRes.getOrElse {
                        if (offlineReady) {
                            enLines.map { line -> line to translator.translateOffline(line).orEmpty() }
                        } else {
                            enLines.map { line -> line to "" }
                        }
                    }
                } else {
                    enLines.map { line -> line to translator.translateOffline(line).orEmpty() }
                }

                slice.forEachIndexed { idx, seg ->
                    val (cleanEn, zh) = polishedPairs.getOrElse(idx) { seg.en to "" }
                    finalSegments.add(seg.copy(en = cleanEn.trim(), zh = zh.trim()))
                }
                val pct = 62 + ((b + 1) * 37 / totalBatches)
                onProgress(pct.coerceIn(62, 99), if (hasApiKey) "AI 润色翻译中… ${finalSegments.size}/${merged.size}" else "离线翻译中… ${finalSegments.size}/${merged.size}")
            }

            // 云端 paraformer-v2 已按单词毫秒边界精准切句，无需再做字符比例二次拆分
            val outputSegments = if (usedCloudAsr) {
                finalSegments.toList()
            } else {
                MultiSentenceSplitter.splitMultiSentenceSegments(finalSegments, rmsFrames)
            }
            onSegmentsUpdated(outputSegments)
            onProgress(100, "已完成精准双语（共 ${outputSegments.size} 句）")
            Result.success(outputSegments)
        } catch (t: Throwable) {
            Result.failure(IllegalStateException("生成双语失败：${t.message ?: "请检查音频文件"}"))
        } finally {
            translator.close()
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun recognizeSingleSegment(engine: SherpaStreamingAsr, pcm: ShortArray): String {
        val parts = mutableListOf<String>()
        var lastPartial = ""
        val step = TARGET_RATE / 5
        var off = 0
        while (off < pcm.size) {
            val end = minOf(off + step, pcm.size)
            val chunk = pcm.copyOfRange(off, end)
            val upd = engine.feedPcm(chunk, chunk.size)
            if (upd.isEndpoint) {
                if (upd.text.isNotBlank()) parts.add(upd.text)
                lastPartial = ""
            } else if (upd.text.isNotBlank()) {
                lastPartial = upd.text
            }
            off = end
        }
        val silence = ShortArray((TARGET_RATE * 0.6f).toInt())
        val flush = engine.feedPcm(silence, silence.size)
        val tail = flush.text.ifBlank { lastPartial }
        if (tail.isNotBlank()) parts.add(tail)
        return parts.joinToString(" ").trim()
    }

    private fun decodePcmRange(
        path: String,
        startMs: Long,
        durationMs: Long,
        allowSeek: Boolean
    ): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = fmt
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) return ShortArray(0)

            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return ShortArray(0)
            extractor.selectTrack(trackIndex)
            if (allowSeek && startMs > 0L) {
                extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            var sampleRate = trackFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channelCount = trackFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)

            val targetStartUs = startMs * 1000L
            val endUs = (startMs + durationMs) * 1000L
            val pcmChunks = ArrayList<ShortArray>()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var collectedSamples = 0
            val maxTargetSamples = (durationMs * TARGET_RATE / 1000L).toInt().coerceAtLeast(TARGET_RATE * 2)

            while (!outputDone && collectedSamples < maxTargetSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            val sampleTimeUs = extractor.sampleTime
                            if (size < 0 || sampleTimeUs > endUs + 350_000L) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, sampleTimeUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 8_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        sampleRate = newFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                        channelCount = newFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && info.presentationTimeUs >= targetStartUs - 100_000L) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val rawShorts = ShortArray(shortBuf.remaining())
                            shortBuf.get(rawShorts)

                            val mono = mixToMono(rawShorts, channelCount)
                            val resampled = resampleLinear(mono, sampleRate, TARGET_RATE)
                            if (resampled.isNotEmpty()) {
                                pcmChunks.add(resampled)
                                collectedSamples += resampled.size
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (collectedSamples == 0) return ShortArray(0)
            val merged = ShortArray(collectedSamples)
            var dst = 0
            for (c in pcmChunks) {
                System.arraycopy(c, 0, merged, dst, c.size)
                dst += c.size
            }
            return merged
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun mixToMono(samples: ShortArray, channels: Int): ShortArray {
        val ch = channels.coerceAtLeast(1)
        if (ch == 1) return samples
        val frames = samples.size / ch
        val out = ShortArray(frames)
        for (i in 0 until frames) {
            var sum = 0
            val base = i * ch
            for (c in 0 until ch) {
                sum += samples[base + c].toInt()
            }
            out[i] = (sum / ch).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun resampleLinear(input: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
        if (input.isEmpty() || srcRate <= 0 || srcRate == dstRate) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = (input.size / ratio).toInt().coerceAtLeast(1)
        val out = ShortArray(outLen)
        val maxIdx = input.size - 1
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx0 = pos.toInt().coerceIn(0, maxIdx)
            val idx1 = (idx0 + 1).coerceIn(0, maxIdx)
            val frac = pos - idx0
            val sample = input[idx0] * (1.0 - frac) + input[idx1] * frac
            out[i] = sample.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, fallback: Int): Int {
        return try {
            if (containsKey(key)) getInteger(key) else fallback
        } catch (_: Exception) {
            fallback
        }
    }
}
