package com.echoflow.app.data.caption

import android.content.Context
import com.echoflow.app.data.audio.OfflineModelManager
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

data class AsrUpdate(
    val text: String,
    val isEndpoint: Boolean
)

/**
 * 100% offline streaming English ASR powered by sherpa-onnx + bundled Zipformer-EN 20M int8.
 */
class SherpaStreamingAsr(
    context: Context,
    private val sampleRate: Int = 16000,
    minTrailingSilenceSec: Float = 1.0f,
    maxUtteranceSec: Float = 12.0f
) {
    private val recognizer: OnlineRecognizer
    private val stream: OnlineStream
    private var floatBuf = FloatArray(1600)

    init {
        val useFilesDir = OfflineModelManager.isAsrReady(context)
        val hasBundled = !useFilesDir && OfflineModelManager.hasBundledAsset(context, "asr-en", "encoder.int8.onnx")
        if (!useFilesDir && !hasBundled) {
            throw IllegalStateException("请先在设置中下载离线英文字幕识别包（约 36 MB）")
        }
        val baseDir = if (useFilesDir) OfflineModelManager.asrDir(context).absolutePath else "asr-en"
        val transducer = OnlineTransducerModelConfig(
            encoder = "$baseDir/encoder.int8.onnx",
            decoder = "$baseDir/decoder.int8.onnx",
            joiner = "$baseDir/joiner.int8.onnx"
        )
        val modelConfig = OnlineModelConfig().apply {
            this.transducer = transducer
            this.tokens = "$baseDir/tokens.txt"
            this.numThreads = 2
            this.debug = false
            this.provider = "cpu"
            this.modelType = "zipformer"
        }
        val featConfig = FeatureConfig(
            sampleRate = sampleRate,
            featureDim = 80,
            dither = 0f
        )
        val endpointConfig = EndpointConfig(
            rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 2.0f, minUtteranceLength = 0.0f),
            rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = minTrailingSilenceSec, minUtteranceLength = 0.0f),
            rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0.0f, minUtteranceLength = maxUtteranceSec)
        )
        val config = OnlineRecognizerConfig().apply {
            this.featConfig = featConfig
            this.modelConfig = modelConfig
            this.endpointConfig = endpointConfig
            this.enableEndpoint = true
            this.decodingMethod = "greedy_search"
        }
        recognizer = OnlineRecognizer(
            assetManager = if (useFilesDir) null else context.assets,
            config = config
        )
        stream = recognizer.createStream("")
    }

    fun feedPcm(samples: ShortArray, count: Int): AsrUpdate {
        if (count <= 0) return AsrUpdate("", false)
        val n = count.coerceAtMost(samples.size)
        if (floatBuf.size != n) {
            floatBuf = FloatArray(n)
        }
        for (i in 0 until n) {
            floatBuf[i] = samples[i] / 32768.0f
        }
        stream.acceptWaveform(floatBuf, sampleRate)
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
        }
        val text = recognizer.getResult(stream).text.trim()
        val endpoint = recognizer.isEndpoint(stream)
        if (endpoint) {
            recognizer.reset(stream)
        }
        return AsrUpdate(text = normalizeCasing(text), isEndpoint = endpoint)
    }

    fun forceReset() {
        recognizer.reset(stream)
    }

    fun release() {
        try { stream.release() } catch (_: Exception) {}
        try { recognizer.release() } catch (_: Exception) {}
    }

    private fun normalizeCasing(raw: String): String {
        if (raw.isBlank()) return ""
        // Zipformer-EN emits UPPERCASE tokens; convert cleanly to readable sentence case
        val lower = raw.lowercase()
        val replaced = lower.replace(Regex("\\bi\\b"), "I")
            .replace(Regex("\\bi'"), "I'")
        return replaced.replaceFirstChar { it.uppercaseChar() }
    }
}
