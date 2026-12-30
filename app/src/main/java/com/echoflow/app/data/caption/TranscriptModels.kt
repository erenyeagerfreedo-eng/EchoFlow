package com.echoflow.app.data.caption

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

@Serializable
data class TranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val en: String,
    val zh: String = "",
    val isGrabbed: Boolean = false,
    val clipPath: String? = null
)

enum class CaptureSource(val label: String, val badge: String) {
    SYSTEM_AUDIO("系统内录", "SYS"),
    MICROPHONE("外界麦克风", "MIC")
}

data class LiveCaptionState(
    val isRunning: Boolean = false,
    val source: CaptureSource = CaptureSource.SYSTEM_AUDIO,
    val overlayEnabled: Boolean = true,
    val currentEn: String = "",
    val currentZh: String = "",
    val segments: List<TranscriptSegment> = emptyList(),
    val elapsedMs: Long = 0L,
    val grabCount: Int = 0,
    val modelReady: Boolean = false,
    val statusMessage: String = "就绪"
)

object LiveCaptionBus {
    private val _state = MutableStateFlow(LiveCaptionState())
    val state: StateFlow<LiveCaptionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun update(transform: (LiveCaptionState) -> LiveCaptionState) {
        _state.update(transform)
    }

    fun emitMessage(msg: String) {
        _events.tryEmit(msg)
    }

    fun resetSession(source: CaptureSource, overlayEnabled: Boolean) {
        _state.value = LiveCaptionState(
            isRunning = true,
            source = source,
            overlayEnabled = overlayEnabled,
            statusMessage = "正在初始化离线语音模型..."
        )
    }

    fun markStopped(status: String) {
        _state.update {
            it.copy(
                isRunning = false,
                currentEn = "",
                currentZh = "",
                statusMessage = status
            )
        }
    }
}

/**
 * Pure Kotlin formatter to concatenate all accumulated live/saved transcript segments
 * into clean, copy-ready text (bilingual or English-only).
 */
object TranscriptFormatter {
    fun formatAll(
        segments: List<TranscriptSegment>,
        currentEn: String = "",
        currentZh: String = "",
        includeChinese: Boolean = true
    ): String {
        val parts = mutableListOf<String>()
        for (seg in segments) {
            val en = seg.en.trim()
            if (en.isEmpty()) continue
            val zh = seg.zh.trim()
            parts.add(if (includeChinese && zh.isNotEmpty()) "$en\n$zh" else en)
        }
        val liveEn = currentEn.trim()
        if (liveEn.isNotEmpty()) {
            val liveZh = currentZh.trim()
            parts.add(if (includeChinese && liveZh.isNotEmpty()) "$liveEn\n$liveZh" else liveEn)
        }
        return parts.joinToString("\n\n")
    }

    fun countSentences(
        segments: List<TranscriptSegment>,
        currentEn: String = ""
    ): Int {
        val finalized = segments.count { it.en.isNotBlank() }
        return finalized + if (currentEn.isNotBlank()) 1 else 0
    }
}
