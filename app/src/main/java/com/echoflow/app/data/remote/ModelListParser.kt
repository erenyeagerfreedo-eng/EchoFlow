package com.echoflow.app.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure Kotlin parser for OpenAI-compatible GET /models responses.
 */
object ModelListParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseModelIds(rawJson: String): List<String> {
        return try {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val data = root["data"]?.jsonArray ?: return emptyList()
            data.mapNotNull { elem ->
                elem.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            }.distinct().sorted()
        } catch (_: Exception) {
            emptyList()
        }
    }
}

data class AutoPickedModels(
    val textModel: String,
    val visionModel: String,
    val audioModel: String,
    val matchedFromServer: Boolean
)

/**
 * Pure Kotlin automatic model selector: classifies /models IDs into text / vision / audio
 * so users only need to paste an API Key without knowing model names.
 */
object ModelAutoSelector {
    private val TEXT_EXCLUDE = listOf(
        "embedding", "rerank", "tts", "asr", "whisper", "paraformer", "cosyvoice", "sambert",
        "wanx", "flux", "dall-e", "image", "video", "ocr", "-vl", "_vl", "audio", "omni",
        "moderation", "realtime"
    )
    private val TEXT_PRIORITY = listOf(
        "qwen-flash", "qwen-turbo-latest", "qwen-turbo", "qwen-plus-latest", "qwen-plus",
        "qwen3-max", "qwen2.5-72b-instruct", "qwen2.5-32b-instruct", "deepseek-chat",
        "deepseek-v3", "gemini-2.5-flash", "gemini-2.0-flash", "gpt-4o-mini", "gpt-4.1-mini",
        "gpt-4o", "claude-3-5-haiku", "claude-3-5-sonnet", "glm-4-flash", "doubao-1-5-pro",
        "moonshot-v1-8k"
    )
    private val TEXT_FAMILIES = listOf(
        "qwen", "deepseek", "gemini", "gpt", "claude", "glm", "doubao", "kimi", "moonshot", "llama"
    )

    private val VISION_EXCLUDE = listOf(
        "embedding", "rerank", "tts", "asr", "ocr", "wanx", "flux", "dall-e",
        "image-gen", "image-edit", "video", "realtime", "thinking"
    )
    private val VISION_PRIORITY = listOf(
        "qwen3-vl-flash", "qwen3-vl-plus", "qwen-vl-plus-latest", "qwen-vl-plus",
        "qwen2.5-vl-72b-instruct", "qwen2.5-vl-32b-instruct", "qwen2.5-vl-7b-instruct",
        "qwen-vl-max-latest", "qwen-vl-max", "qwen3-omni-flash", "qwen-omni-turbo-latest",
        "qwen-omni-turbo", "gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-pro",
        "gpt-4o-mini", "gpt-4.1-mini", "gpt-4o", "claude-3-5-sonnet", "glm-4v-flash",
        "glm-4v-plus", "doubao-1-5-vision-pro"
    )
    private val VISION_KEYWORDS = listOf(
        "-vl", "_vl", "vision", "4v", "omni", "gemini-2", "gpt-4o", "gpt-4.1"
    )
    private val DASHSCOPE_VISION_FALLBACK = listOf(
        "qwen-vl-plus", "qwen3-vl-plus", "qwen2.5-vl-72b-instruct", "qwen-vl-max", "qwen-omni-turbo"
    )

    private val AUDIO_EXCLUDE = listOf(
        "tts", "asr", "whisper", "paraformer", "cosyvoice", "sambert", "realtime",
        "embedding", "rerank"
    )
    private val AUDIO_PRIORITY = listOf(
        "qwen-omni-turbo-latest", "qwen-omni-turbo", "qwen3-omni-flash", "qwen2.5-omni-7b",
        "qwen-audio-turbo-latest", "qwen-audio-turbo", "gemini-2.5-flash", "gemini-2.0-flash",
        "gpt-4o-mini-audio-preview", "gpt-4o-audio-preview"
    )

    fun autoPick(
        availableIds: List<String>,
        baseUrl: String,
        fallbackText: String,
        fallbackVision: String,
        fallbackAudio: String
    ): AutoPickedModels {
        val url = baseUrl.lowercase()
        if (availableIds.isEmpty()) {
            return when {
                url.contains("deepseek") -> AutoPickedModels(
                    textModel = "deepseek-chat",
                    visionModel = fallbackVision,
                    audioModel = fallbackAudio,
                    matchedFromServer = false
                )
                url.contains("generativelanguage") || url.contains("gemini") -> AutoPickedModels(
                    textModel = "gemini-2.5-flash",
                    visionModel = "gemini-2.5-flash",
                    audioModel = "gemini-2.5-flash",
                    matchedFromServer = false
                )
                url.contains("openai.com") -> AutoPickedModels(
                    textModel = "gpt-4o-mini",
                    visionModel = "gpt-4o-mini",
                    audioModel = "gpt-4o-mini-audio-preview",
                    matchedFromServer = false
                )
                url.contains("dashscope") -> AutoPickedModels(
                    textModel = "qwen-flash",
                    visionModel = "qwen-vl-plus",
                    audioModel = "qwen-omni-turbo",
                    matchedFromServer = false
                )
                else -> AutoPickedModels(
                    textModel = fallbackText,
                    visionModel = fallbackVision,
                    audioModel = fallbackAudio,
                    matchedFromServer = false
                )
            }
        }

        val textModel = pickTextCandidates(availableIds, baseUrl).firstOrNull() ?: fallbackText
        val visionModel = pickVisionCandidates(availableIds, baseUrl).firstOrNull() ?: fallbackVision
        val audioModel = pickBestAudio(availableIds, fallbackAudio)
        return AutoPickedModels(
            textModel = textModel,
            visionModel = visionModel,
            audioModel = audioModel,
            matchedFromServer = true
        )
    }

    fun pickTextCandidates(availableIds: List<String>, baseUrl: String): List<String> {
        val filtered = availableIds.filter { id ->
            val low = id.lowercase()
            TEXT_EXCLUDE.none { ex -> low.contains(ex) }
        }
        val pool = if (filtered.isNotEmpty()) filtered else availableIds
        val result = mutableListOf<String>()

        for (target in TEXT_PRIORITY) {
            pool.firstOrNull { it.equals(target, ignoreCase = true) }?.let {
                if (it !in result) result.add(it)
            }
        }
        for (target in TEXT_PRIORITY) {
            pool.filter { it.lowercase().startsWith(target) }.forEach {
                if (it !in result) result.add(it)
            }
        }
        pool.filter { id ->
            val low = id.lowercase()
            TEXT_FAMILIES.any { fam -> low.contains(fam) }
        }.forEach {
            if (it !in result) result.add(it)
        }
        if (result.isEmpty() && availableIds.isNotEmpty()) {
            result.add(availableIds.first())
        }
        if (result.isEmpty() && baseUrl.lowercase().contains("dashscope")) {
            result.add("qwen-flash")
        }
        return result
    }

    fun pickVisionCandidates(availableIds: List<String>, baseUrl: String): List<String> {
        val filtered = availableIds.filter { id ->
            val low = id.lowercase()
            VISION_EXCLUDE.none { ex -> low.contains(ex) }
        }
        val result = mutableListOf<String>()

        for (target in VISION_PRIORITY) {
            filtered.firstOrNull { it.equals(target, ignoreCase = true) }?.let {
                if (it !in result) result.add(it)
            }
        }
        for (target in VISION_PRIORITY) {
            filtered.filter { it.lowercase().startsWith(target) }.forEach {
                if (it !in result) result.add(it)
            }
        }
        filtered.filter { id ->
            val low = id.lowercase()
            VISION_KEYWORDS.any { kw -> low.contains(kw) }
        }.forEach {
            if (it !in result) result.add(it)
        }
        if (result.isEmpty() && baseUrl.lowercase().contains("dashscope")) {
            result.addAll(DASHSCOPE_VISION_FALLBACK)
        }
        return result
    }

    fun pickBestAudio(availableIds: List<String>, fallbackAudio: String): String {
        val filtered = availableIds.filter { id ->
            val low = id.lowercase()
            AUDIO_EXCLUDE.none { ex -> low.contains(ex) }
        }
        for (target in AUDIO_PRIORITY) {
            filtered.firstOrNull { it.equals(target, ignoreCase = true) }?.let { return it }
        }
        for (target in AUDIO_PRIORITY) {
            filtered.firstOrNull { it.lowercase().startsWith(target) }?.let { return it }
        }
        filtered.firstOrNull { id ->
            val low = id.lowercase()
            low.contains("omni") || low.contains("audio")
        }?.let { return it }
        return fallbackAudio
    }
}
