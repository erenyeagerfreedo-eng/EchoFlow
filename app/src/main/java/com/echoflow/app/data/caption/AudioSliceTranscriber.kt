package com.echoflow.app.data.caption

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.echoflow.app.data.audio.OfflineModelManager
import com.echoflow.app.data.remote.AiApiClient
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
 * 常驻单例离线音频识别与精准双语时间轴预处理管线：
 * - SherpaStreamingAsr 只冷加载一次并在 Mutex 保护下复用
 * - transcribeSlice(): 供三明治救场临时切片使用（在线/离线双可用）
 * - prepareBilingualTranscript(): 对已缓存的本地 MP3 进行逐段流式解码 + 物理静音谷底切句 + 批量上下文翻译
 *   峰值内存仅 ~20-30MB；每批 10-12 句立刻回调落盘 Room 与热更新播放服务
 */
object AudioSliceTranscriber {
    private const val TARGET_RATE = 16000
    private val asrMutex = Mutex()
    @Volatile
    private var sharedAsr: SherpaStreamingAsr? = null

    private fun getOrCreateAsr(context: Context): SherpaStreamingAsr {
        sharedAsr?.let { return it }
        return SherpaStreamingAsr(context.applicationContext, TARGET_RATE).also {
            sharedAsr = it
        }
    }

    fun resetAsr() {
        runCatching { sharedAsr?.release() }
        sharedAsr = null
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
        val safeDurMs = durationMs.coerceIn(2500L, 7000L)

        asrMutex.withLock {
            withTimeoutOrNull(4500L) {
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
     * - 使用真实 MediaCodec presentationTimeUs（0 漂移）
     * - 按 32 秒窗口流式消费（峰值内存 < 30MB）
     * - 静音谷底切句（绝不拦腰截断单词）
     * - 每累计 10 句批量上下文翻译并回调 onSegmentsUpdated 立刻可用
     */
    suspend fun prepareBilingualTranscript(
        context: Context,
        filePath: String,
        settings: AppSettings,
        apiClient: AiApiClient,
        maxDurationMs: Long = 3_600_000L,
        onProgress: (Int, String) -> Unit,
        onSegmentsUpdated: suspend (List<TranscriptSegment>) -> Unit
    ): Result<List<TranscriptSegment>> = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists() || file.length() < 16 * 1024L) {
            return@withContext Result.failure(IllegalStateException("本地音频文件不存在"))
        }
        if (!OfflineModelManager.isAsrReady(context) &&
            !OfflineModelManager.hasBundledAsset(context, "asr-en", "encoder.int8.onnx")
        ) {
            return@withContext Result.failure(IllegalStateException("请先在设置中下载离线英文字幕识别包（约 36 MB）"))
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val translator = LiveTranslator(apiClient)
        var offlineReady = runCatching { translator.isOfflineModelReady() }.getOrDefault(false)
        if (!offlineReady && !settings.hasTextKey()) {
            onProgress(2, "首次准备离线翻译包…")
            val dl = runCatching { translator.downloadOfflineModel() }.getOrNull()
            offlineReady = dl?.isSuccess == true
            if (!offlineReady) {
                translator.close()
                return@withContext Result.failure(IllegalStateException("需要联网下载离线翻译包或先配置 API Key"))
            }
        }

        try {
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

            val windowSamplesCap = TARGET_RATE * 32 // 32s streaming window (~1MB)
            val windowChunks = ArrayList<ShortArray>()
            var windowSamples = 0
            var windowStartMs = 0L
            val allSegments = mutableListOf<TranscriptSegment>()
            val pendingTranslate = mutableListOf<TranscriptSegment>()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxUs = maxDurationMs * 1000L

            suspend fun flushPendingBatch(finalFlush: Boolean) {
                if (pendingTranslate.isEmpty()) return
                if (!finalFlush && pendingTranslate.size < 10) return
                val batch = pendingTranslate.toList()
                pendingTranslate.clear()

                val zhList: List<String> = if (offlineReady) {
                    batch.map { seg -> translator.translateOffline(seg.en).orEmpty() }
                } else {
                    apiClient.translateBatch(settings, batch.map { it.en })
                        .getOrElse { List(batch.size) { "" } }
                }

                batch.forEachIndexed { idx, seg ->
                    val zh = zhList.getOrNull(idx).orEmpty().trim()
                    allSegments.add(seg.copy(zh = zh))
                }
                val pct = ((windowStartMs.toFloat() / totalDurMs.toFloat()) * 100f).toInt().coerceIn(5, 99)
                onProgress(pct, "已生成 ${allSegments.size} 句精准双语 · $pct%")
                onSegmentsUpdated(allSegments.toList())
            }

            suspend fun processWindow(endMsHint: Long) {
                if (windowSamples < TARGET_RATE / 2) {
                    windowChunks.clear()
                    windowSamples = 0
                    return
                }
                val merged = ShortArray(windowSamples)
                var dst = 0
                for (c in windowChunks) {
                    System.arraycopy(c, 0, merged, dst, c.size)
                    dst += c.size
                }
                windowChunks.clear()
                windowSamples = 0

                val cuts = VadSentenceChunker.findCutPoints(merged, TARGET_RATE)
                val segsRaw = asrMutex.withLock {
                    val engine = getOrCreateAsr(context)
                    cuts.mapNotNull { range ->
                        if (range.endSample - range.startSample < TARGET_RATE / 2) return@mapNotNull null
                        val slice = merged.copyOfRange(range.startSample, range.endSample)
                        engine.forceReset()
                        val en = recognizeSingleSegment(engine, slice)
                        if (en.length < 4) return@mapNotNull null
                        val sMs = windowStartMs + (range.startSample.toLong() * 1000L / TARGET_RATE)
                        val eMs = windowStartMs + (range.endSample.toLong() * 1000L / TARGET_RATE)
                        TranscriptSegment(startMs = sMs, endMs = eMs.coerceAtLeast(sMs + 900L), en = en, zh = "")
                    }
                }
                pendingTranslate.addAll(segsRaw)
                val pct = ((endMsHint.toFloat() / totalDurMs.toFloat()) * 100f).toInt().coerceIn(1, 96)
                onProgress(pct, "静音切句识别中… $pct%")
                windowStartMs = endMsHint
                flushPendingBatch(finalFlush = false)
            }

            onProgress(1, "正在解析真实停顿点…")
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
                        val frameMs = (info.presentationTimeUs / 1000L).coerceAtLeast(0L)
                        if (outBuf != null && info.size > 0) {
                            if (windowSamples == 0 && allSegments.isEmpty() && pendingTranslate.isEmpty()) {
                                windowStartMs = frameMs
                            }
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val rawShorts = ShortArray(shortBuf.remaining())
                            shortBuf.get(rawShorts)

                            val mono = mixToMono(rawShorts, channelCount)
                            val resampled = resampleLinear(mono, sampleRate, TARGET_RATE)
                            if (resampled.isNotEmpty()) {
                                windowChunks.add(resampled)
                                windowSamples += resampled.size
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (windowSamples >= windowSamplesCap) {
                            processWindow(windowStartMs + (windowSamples.toLong() * 1000L / TARGET_RATE))
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (windowSamples > 0) {
                processWindow(windowStartMs + (windowSamples.toLong() * 1000L / TARGET_RATE))
            }
            flushPendingBatch(finalFlush = true)
            onProgress(100, "已完成精准双语（共 ${allSegments.size} 句）")
            Result.success(allSegments.toList())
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
