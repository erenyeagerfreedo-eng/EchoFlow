package com.echoflow.app.data.caption

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteOrder

/**
 * 常驻单例离线音频识别器：
 * - SherpaStreamingAsr 只冷加载一次并在 Mutex 保护下复用（每次识别前 forceReset），耗时从 >5s 降至 <1s
 * - 支持三明治单句切片转写 transcribeSlice()
 * - 支持中英伴听前瞻顺序解码断句 transcribeLookaheadSentences()（不乱跳 seekTo，按自然停顿产出真实时间戳句子）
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
                    val silence = ShortArray((TARGET_RATE * 0.7f).toInt())
                    val flush = engine.feedPcm(silence, silence.size)
                    val tail = flush.text.ifBlank { lastPartial }
                    if (tail.isNotBlank()) parts.add(tail)
                    parts.joinToString(" ").trim()
                }.getOrDefault("")
            }.orEmpty()
        }
    }

    /**
     * 前瞻顺序解码：从文件开头顺序解码至 fromMs + windowMs（避免未下完 VBR MP3 随机 seekTo 偏位），
     * 并将 [fromMs, fromMs + windowMs] 内的音频按 200ms 块喂给单例 ASR，利用静音端点切出完整句子。
     */
    suspend fun transcribeLookaheadSentences(
        context: Context,
        filePath: String,
        fromMs: Long,
        windowMs: Long = 14_000L
    ): List<TranscriptSegment> = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists() || file.length() < 160 * 1024L) return@withContext emptyList()
        val safeFrom = fromMs.coerceAtLeast(0L)
        val safeWindow = windowMs.coerceIn(5000L, 18_000L)

        asrMutex.withLock {
            withTimeoutOrNull(9000L) {
                runCatching {
                    val engine = getOrCreateAsr(context)
                    engine.forceReset()
                    // 前 120s 内不乱 seekTo，确保边下边写盘的 VBR MP3 也能准确顺序解码
                    val allowSeek = safeFrom > 120_000L
                    val pcm = decodePcmRange(file.absolutePath, safeFrom, safeWindow, allowSeek = allowSeek)
                    if (pcm.size < TARGET_RATE) return@runCatching emptyList()

                    val out = mutableListOf<TranscriptSegment>()
                    val step = TARGET_RATE / 5 // 200ms
                    var off = 0
                    var sentStartMs = safeFrom
                    var lastPartial = ""

                    while (off < pcm.size) {
                        val end = minOf(off + step, pcm.size)
                        val chunk = pcm.copyOfRange(off, end)
                        val chunkEndMs = safeFrom + (end.toLong() * 1000L / TARGET_RATE)
                        val upd = engine.feedPcm(chunk, chunk.size)

                        if (upd.isEndpoint) {
                            val finalEn = upd.text.ifBlank { lastPartial }.trim()
                            if (finalEn.length >= 6) {
                                out.add(
                                    TranscriptSegment(
                                        startMs = sentStartMs,
                                        endMs = chunkEndMs.coerceAtLeast(sentStartMs + 1500L),
                                        en = finalEn,
                                        zh = ""
                                    )
                                )
                            }
                            sentStartMs = chunkEndMs
                            lastPartial = ""
                        } else if (upd.text.isNotBlank()) {
                            lastPartial = upd.text
                            // 防止主持一口气说太久：超过 7.5s 且已有至少 6 个词时按自然长度切句
                            val durSoFar = chunkEndMs - sentStartMs
                            if (durSoFar >= 7500L && lastPartial.count { it == ' ' } >= 6) {
                                out.add(
                                    TranscriptSegment(
                                        startMs = sentStartMs,
                                        endMs = chunkEndMs,
                                        en = lastPartial.trim(),
                                        zh = ""
                                    )
                                )
                                engine.forceReset()
                                sentStartMs = chunkEndMs
                                lastPartial = ""
                            }
                        }
                        off = end
                    }

                    // 冲刷最后半句（仅当长度够形成一句）
                    if (lastPartial.trim().length >= 12) {
                        val tailEndMs = safeFrom + (pcm.size.toLong() * 1000L / TARGET_RATE)
                        out.add(
                            TranscriptSegment(
                                startMs = sentStartMs,
                                endMs = tailEndMs.coerceAtLeast(sentStartMs + 1500L),
                                en = lastPartial.trim(),
                                zh = ""
                            )
                        )
                    }
                    out
                }.getOrDefault(emptyList())
            }.orEmpty()
        }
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
