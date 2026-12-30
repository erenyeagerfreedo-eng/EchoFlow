package com.echoflow.app.data.podcast

import android.content.Context
import com.echoflow.app.data.audio.KokoroVoice
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.caption.WavFileWriter
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.remote.VisionResponseParser
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.ListeningLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ScriptLine(val speaker: String, val en: String, val zh: String)

/**
 * Synthesizes a real dual-host offline AI mini-podcast WAV using two distinct Kokoro-82M voices,
 * weaving in the learner's latest captured words/phrases with exact segment timestamps!
 */
object AiPodcastGenerator {

    suspend fun generateDailyEpisode(
        context: Context,
        settings: AppSettings,
        dao: EchoDao,
        apiClient: AiApiClient,
        tts: TtsSpeaker,
        onProgress: (String) -> Unit
    ): Result<AudioEntryEntity> = withContext(Dispatchers.IO) {
        onProgress("正在梳理你最近收下的表达...")
        val dueVocab = runCatching { dao.getDueVocabOnce(System.currentTimeMillis(), 4) }.getOrDefault(emptyList())
        val recentVocab = dao.getRecentVocab(6)
        val wordList = (dueVocab + recentVocab).map { it.word.take(28) }.filter { it.isNotBlank() }.distinct().take(6)
        val avoidTitles = runCatching { dao.getRecentAiPodcastTitles(8) }.getOrDefault(emptyList())

        val level = ListeningLevel.fromId(settings.listeningLevel)
        val lines = if (settings.hasTextKey()) {
            onProgress("正在创作双人对话脚本...")
            val raw = apiClient.generatePodcastScript(settings, settings.podcastTopic, wordList, avoidTitles, level).getOrNull()
            parseScript(raw.orEmpty()).ifEmpty { fallbackOfflineScript(wordList, settings.podcastTopic) }
        } else {
            fallbackOfflineScript(wordList, settings.podcastTopic)
        }

        val hostA = KokoroVoice.fromSid(settings.podcastHostAId)
        val hostB = KokoroVoice.fromSid(settings.podcastHostBId)

        val dir = File(context.filesDir, "podcasts").apply { mkdirs() }
        val outFile = File(dir, "echo_fm_${System.currentTimeMillis()}.wav")
        val allPcm = mutableListOf<ShortArray>()
        val segments = mutableListOf<TranscriptSegment>()
        var sampleRate = 24000
        var cursorSamples = 0L

        val synthRate = if (settings.ttsSpeed in 0.6f..1.4f) settings.ttsSpeed else level.defaultSpeed
        lines.forEachIndexed { idx, line ->
            onProgress("正在合成第 ${idx + 1}/${lines.size} 句...")
            val sid = if (line.speaker == "A") hostA.sid else hostB.sid
            val synth = tts.synthesizeToPcm(line.en, speakerId = sid, rate = synthRate)
                ?: return@withContext Result.failure(IllegalStateException("Kokoro 离线音色尚未就绪，请重试"))
            val (pcm, sr) = synth
            sampleRate = sr
            val startMs = (cursorSamples * 1000L) / sampleRate
            allPcm.add(pcm)
            cursorSamples += pcm.size
            val endMs = (cursorSamples * 1000L) / sampleRate
            segments.add(
                TranscriptSegment(
                    startMs = startMs,
                    endMs = endMs,
                    en = "${if (line.speaker == "A") hostA.displayName else hostB.displayName}: ${line.en}",
                    zh = line.zh
                )
            )
            // Natural 360ms conversational pause between turns
            val pause = ShortArray((sampleRate * 0.36f).toInt())
            allPcm.add(pause)
            cursorSamples += pause.size
        }

        val totalSize = allPcm.sumOf { it.size }
        val merged = ShortArray(totalSize)
        var pos = 0
        for (chunk in allPcm) {
            System.arraycopy(chunk, 0, merged, pos, chunk.size)
            pos += chunk.size
        }
        WavFileWriter.writeClip(outFile, merged, sampleRate)

        val durationMs = (cursorSamples * 1000L) / sampleRate
        val dateTag = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date())
        val entry = AudioEntryEntity(
            title = settings.podcastTopic.ifBlank { "Echo FM" },
            subtitle = "${level.label} · ${hostA.displayName} & ${hostB.displayName} · $dateTag",
            sourceType = "AI_PODCAST",
            audioPathOrUrl = outFile.absolutePath,
            coverColorInt = 0xFF1F2937.toInt(),
            durationMs = durationMs,
            transcriptJson = Json.encodeToString(segments)
        )
        val newId = dao.insertAudioEntry(entry)
        Result.success(entry.copy(id = newId))
    }

    private fun parseScript(raw: String): List<ScriptLine> {
        if (raw.isBlank()) return emptyList()
        return try {
            val cleaned = VisionResponseParser.stripCodeFences(raw)
            val arr = Json.parseToJsonElement(cleaned).jsonArray
            arr.mapNotNull { elem ->
                val obj = elem.jsonObject
                val en = obj["en"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val zh = obj["zh"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val sp = obj["speaker"]?.jsonPrimitive?.contentOrNull?.uppercase() ?: "A"
                ScriptLine(if (sp.startsWith("B")) "B" else "A", en, zh)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fallbackOfflineScript(words: List<String>, topic: String): List<ScriptLine> {
        val w1 = words.getOrNull(0) ?: "grab a coffee"
        val w2 = words.getOrNull(1) ?: "catch up"
        return listOf(
            ScriptLine("A", "Welcome back to Echo FM. Today we're chatting casually about $topic.", "欢迎回到 Echo FM，今天我们轻松聊聊$topic。"),
            ScriptLine("B", "Lovely to be here. I actually spotted something cool earlier — $w1.", "很高兴来做客。我刚才还注意到一个挺有意思的词：$w1。"),
            ScriptLine("A", "Oh nice! In real everyday talk, you don't need fancy grammar to sound natural.", "真不错！日常聊天其实不需要复杂语法也能听起来很地道。"),
            ScriptLine("B", "Exactly. When people speak quickly, just listen for the stressed words like $w2.", "没错。母语者说得快时，只要抓住像 $w2 这样的重读词就行。"),
            ScriptLine("A", "If a sentence feels blurry, hit rewind, slow it down, and hear it once more.", "如果哪一句听糊了，就倒退放慢再听一遍。"),
            ScriptLine("B", "Small daily minutes add up faster than marathon study sessions. Talk soon!", "每天几分钟的积累，比突击学好几个小时有效多了。下次见！")
        )
    }
}
