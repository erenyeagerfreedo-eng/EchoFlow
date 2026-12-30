package com.echoflow.app.data.caption

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteOrder

/**
 * 本地音频切片离线转写器：
 * 当「三明治精听」遇到已缓存但无预设字幕的播客片段时，
 * 直接解码 5~7 秒音频并通过 bundled SherpaStreamingAsr 转成英文文本。
 */
object AudioSliceTranscriber {
    private const val TARGET_RATE = 16000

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

        withTimeoutOrNull(5500L) {
            runCatching { decodeAndRecognize(context, file.absolutePath, safeStartMs, safeDurMs) }
                .getOrDefault("")
        }.orEmpty()
    }

    private fun decodeAndRecognize(
        context: Context,
        path: String,
        startMs: Long,
        durationMs: Long
    ): String {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var asr: SherpaStreamingAsr? = null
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
            if (trackIndex < 0 || trackFormat == null) return ""

            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return ""
            extractor.selectTrack(trackIndex)
            extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            var sampleRate = trackFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channelCount = trackFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)

            val endUs = (startMs + durationMs) * 1000L
            val targetStartUs = startMs * 1000L
            val pcmChunks = ArrayList<ShortArray>()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var collectedSamples = 0
            val maxTargetSamples = (durationMs * TARGET_RATE / 1000L).toInt().coerceAtLeast(TARGET_RATE * 2)

            while (!outputDone && collectedSamples < maxTargetSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            val sampleTimeUs = extractor.sampleTime
                            if (size < 0 || sampleTimeUs > endUs + 500_000L) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, sampleTimeUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        sampleRate = newFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                        channelCount = newFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && info.presentationTimeUs >= targetStartUs - 200_000L) {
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

            if (collectedSamples < TARGET_RATE / 4) return ""

            val engine = SherpaStreamingAsr(context, TARGET_RATE)
            asr = engine
            val parts = mutableListOf<String>()
            var lastPartial = ""

            for (chunk in pcmChunks) {
                val upd = engine.feedPcm(chunk, chunk.size)
                if (upd.isEndpoint) {
                    if (upd.text.isNotBlank()) parts.add(upd.text)
                    lastPartial = ""
                } else if (upd.text.isNotBlank()) {
                    lastPartial = upd.text
                }
            }
            // 补 0.8 秒静音冲刷尾词
            val silence = ShortArray((TARGET_RATE * 0.8f).toInt())
            val flush = engine.feedPcm(silence, silence.size)
            val tail = flush.text.ifBlank { lastPartial }
            if (tail.isNotBlank()) parts.add(tail)

            return parts.joinToString(" ").trim()
        } finally {
            try { asr?.release() } catch (_: Exception) {}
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
