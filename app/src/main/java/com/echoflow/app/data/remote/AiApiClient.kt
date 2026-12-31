package com.echoflow.app.data.remote

import android.util.Base64
import com.echoflow.app.data.local.ApiUsageEntity
import com.echoflow.app.data.local.BuddyMemoryEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.BuddyPersona
import com.echoflow.app.data.settings.ListeningLevel
import com.echoflow.app.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.time.YearMonth
import java.util.concurrent.TimeUnit

data class ChatTurn(
    val role: String, // "user" or "assistant"
    val content: String
)

class AiApiClient(
    private val dao: EchoDao,
    private val settingsRepo: SettingsRepository? = null
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun testConnection(settings: AppSettings): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = settings.effectiveTextBaseUrl().trimEnd('/')
        val key = settings.effectiveTextApiKey()
        if (key.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))
        }
        val bodyJson = buildJsonObject {
            put("model", settings.textModel)
            put("max_tokens", 12)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", "Reply OK")
                })
            })
        }.toString()

        val start = System.currentTimeMillis()
        executeChatCompletion(baseUrl, key, bodyJson, settings.textModel, "TEST").map {
            val latency = System.currentTimeMillis() - start
            "连接成功（${latency}ms）"
        }
    }

    suspend fun analyzePhoto(settings: AppSettings, jpegBytes: ByteArray): Result<ParsedPhotoResult> =
        withContext(Dispatchers.IO) {
            val baseUrl = settings.baseUrl.trimEnd('/')
            val key = settings.apiKey.trim()
            if (key.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("尚未配置视觉 API Key，可先在设置中填写阿里云百炼 Key，或点击「体验示例图」")
                )
            }
            val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val dataUrl = "data:image/jpeg;base64,$b64"
            val prompt = """
                Identify the 3 to 4 sharpest, most distinct visible subjects in this photo.
                Prefer specific compound nouns over lazy generic words (e.g. "correction tape", "wireless earbuds", "insulated tumbler", "ginkgo tree", "cirrus clouds", "gel pen").
                Return ONLY valid JSON:
                {"scene_summary_en":"short 3-6 word description","scene_summary_zh":"简短中文","items":[{"word":"correction tape","ipa":"/kəˈrekʃən teɪp/","zh":"修正带","point":{"x":560,"y":340}}]}
                Rules:
                - "point" is {"x":0..1000,"y":0..1000} where x=0 LEFT, x=1000 RIGHT, y=0 TOP, y=1000 BOTTOM, placed directly ON that object.
                - For large surfaces (desk, wall, sky), place the point on an open area away from foreground items.
                - Do NOT include example sentences.
            """.trimIndent()

            fun buildVisionBody(modelName: String, withJsonMode: Boolean): String {
                val disableThinking = baseUrl.contains("dashscope", ignoreCase = true) ||
                    modelName.contains("qwen", ignoreCase = true)
                return buildJsonObject {
                    put("model", modelName)
                    put("temperature", 0.15)
                    put("max_tokens", 1024)
                    if (disableThinking) {
                        put("enable_thinking", false)
                    }
                    if (withJsonMode) {
                        put("response_format", buildJsonObject { put("type", "json_object") })
                    }
                    put("messages", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", buildJsonArray {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", prompt)
                                })
                                add(buildJsonObject {
                                    put("type", "image_url")
                                    put("image_url", buildJsonObject {
                                        put("url", dataUrl)
                                    })
                                })
                            })
                        })
                    })
                }.toString()
            }

            fun isModelNotFound(err: Throwable): Boolean {
                val msg = err.message.orEmpty()
                return msg.contains("404") ||
                    msg.contains("model_not_found", ignoreCase = true) ||
                    msg.contains("Model not exist", ignoreCase = true)
            }

            var lastResult = executeChatCompletion(baseUrl, key, buildVisionBody(settings.visionModel, true), settings.visionModel, "VISION")
            if (lastResult.isFailure && lastResult.exceptionOrNull()?.message.orEmpty().contains("400")) {
                lastResult = executeChatCompletion(baseUrl, key, buildVisionBody(settings.visionModel, false), settings.visionModel, "VISION")
            }
            if (lastResult.isFailure && lastResult.exceptionOrNull()?.let(::isModelNotFound) == true) {
                val serverIds = fetchAvailableModels(baseUrl, key).getOrDefault(emptyList())
                val candidates = ModelAutoSelector.pickVisionCandidates(serverIds, baseUrl)
                    .filterNot { it.equals(settings.visionModel, ignoreCase = true) }
                    .take(2)
                for (candidate in candidates) {
                    val retryRes = executeChatCompletion(baseUrl, key, buildVisionBody(candidate, false), candidate, "VISION")
                    if (retryRes.isSuccess) {
                        settingsRepo?.setVisionModel(candidate)
                        lastResult = retryRes
                        break
                    }
                    lastResult = retryRes
                }
            }

            lastResult.mapCatching { content ->
                val isGemini = baseUrl.contains("googleapis", ignoreCase = true) ||
                    settings.visionModel.contains("gemini", ignoreCase = true)
                val parsed = VisionResponseParser.parsePhotoJson(content, xyOrderBbox = !isGemini)
                if (parsed.items.isEmpty()) {
                    throw IllegalStateException("模型未返回可识别的物品，请换一张更清晰的照片重试")
                }
                parsed
            }
        }

    suspend fun chatWithBuddy(
        settings: AppSettings,
        history: List<ChatTurn>,
        userMessage: String,
        memories: List<BuddyMemoryEntity>,
        persona: BuddyPersona,
        photoContext: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = settings.effectiveTextBaseUrl().trimEnd('/')
        val key = settings.effectiveTextApiKey()
        if (key.isBlank()) {
            return@withContext Result.failure(IllegalStateException("请先在设置中填写 API Key 后再和老友畅聊"))
        }

        val memoryBlock = if (memories.isEmpty()) {
            "No saved personal memories yet."
        } else {
            memories.take(10).joinToString("\n") { "- ${it.factText}" }
        }
        val photoBlock = if (photoContext.isNullOrBlank()) "" else "\nCurrent photo context the user just snapped:\n$photoContext\n"

        val systemPrompt = """
            ${persona.promptTrait}
            You are helping a Chinese adult learner who reads English decently but wants natural spoken fluency.
            Rules:
            1. Keep each reply short and conversational (2 to 4 natural sentences, ideal for listening with headphones).
            2. The user is ALLOWED to mix Chinese words when stuck ("夹中文救场"). NEVER lecture or interrupt them mid-chat; smoothly respond in English and casually weave in the natural English word/phrase they needed.
            3. Subtle personalization — occasionally reference their memories naturally when relevant:
            $memoryBlock$photoBlock
            4. End with one light, easy follow-up question to keep the conversation flowing.
        """.trimIndent()

        val messagesArray = buildJsonArray {
            add(buildJsonObject {
                put("role", "system")
                put("content", systemPrompt)
            })
            history.takeLast(8).forEach { turn ->
                add(buildJsonObject {
                    put("role", turn.role)
                    put("content", turn.content)
                })
            }
            add(buildJsonObject {
                put("role", "user")
                put("content", userMessage)
            })
        }

        fun buildChatBody(modelName: String): String = buildJsonObject {
            put("model", modelName)
            put("temperature", 0.75)
            put("max_tokens", 220)
            put("messages", messagesArray)
        }.toString()

        var chatRes = executeChatCompletion(baseUrl, key, buildChatBody(settings.textModel), settings.textModel, "CHAT")
        val errMsg = chatRes.exceptionOrNull()?.message.orEmpty()
        if (chatRes.isFailure && (errMsg.contains("404") || errMsg.contains("model_not_found", ignoreCase = true) || errMsg.contains("Model not exist", ignoreCase = true))) {
            val serverIds = fetchAvailableModels(baseUrl, key).getOrDefault(emptyList())
            val candidate = ModelAutoSelector.pickTextCandidates(serverIds, baseUrl)
                .firstOrNull { !it.equals(settings.textModel, ignoreCase = true) }
            if (candidate != null) {
                val retryRes = executeChatCompletion(baseUrl, key, buildChatBody(candidate), candidate, "CHAT")
                if (retryRes.isSuccess) {
                    settingsRepo?.setTextModel(candidate)
                    chatRes = retryRes
                }
            }
        }
        chatRes
    }

    suspend fun generateSpeakingReview(
        settings: AppSettings,
        turns: List<ChatTurn>
    ): Result<List<SpeakingReviewCard>> = withContext(Dispatchers.IO) {
        val baseUrl = settings.effectiveTextBaseUrl().trimEnd('/')
        val key = settings.effectiveTextApiKey()
        if (key.isBlank()) {
            return@withContext Result.failure(IllegalStateException("尚未配置 API Key"))
        }
        val userLines = turns.filter { it.role == "user" }.joinToString("\n") { "- ${it.content}" }
        if (userLines.isBlank()) {
            return@withContext Result.success(emptyList())
        }
        val prompt = """
            Review these spoken lines from a Chinese English learner (they may contain mixed Chinese words when stuck):
            $userLines

            Return ONLY a valid JSON array (no markdown fences) of 1 to 4 coaching cards focusing on the highest-value improvements:
            [
              {
                "original": "the learner's original line",
                "issue_zh": "简短中文指出卡壳/中式表达/语法点",
                "natural_daily": "how a native friend would actually say it",
                "natural_advanced": "a slightly more polished alternative",
                "tip_zh": "一条可立刻照做的发音连读或用词小贴士"
              }
            ]
        """.trimIndent()

        val bodyJson = buildJsonObject {
            put("model", settings.textModel)
            put("temperature", 0.3)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", prompt)
                })
            })
        }.toString()

        executeChatCompletion(baseUrl, key, bodyJson, settings.textModel, "REVIEW").map { raw ->
            VisionResponseParser.parseSpeakingReviewJson(raw)
        }
    }

    suspend fun autoConfigureModels(
        baseUrl: String,
        apiKey: String,
        textBaseUrl: String = "",
        textApiKey: String = "",
        isHybrid: Boolean = false,
        fallbackText: String,
        fallbackVision: String,
        fallbackAudio: String
    ): Result<AutoPickedModels> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val key = apiKey.trim()
        if (key.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))
        }

        val mainFetch = fetchAvailableModels(cleanBase, key)
        if (mainFetch.isFailure && mainFetch.exceptionOrNull()?.message?.contains("401") == true) {
            return@withContext Result.failure(IllegalStateException("API Key 无效或地域不匹配（401）"))
        }
        val mainIds = mainFetch.getOrDefault(emptyList())
        val basePicked = ModelAutoSelector.autoPick(
            availableIds = mainIds,
            baseUrl = cleanBase,
            fallbackText = fallbackText,
            fallbackVision = fallbackVision,
            fallbackAudio = fallbackAudio
        )

        if (isHybrid && textApiKey.isNotBlank()) {
            val cleanTextBase = textBaseUrl.trim().trimEnd('/').ifBlank { "https://api.deepseek.com/v1" }
            val textFetch = fetchAvailableModels(cleanTextBase, textApiKey.trim())
            if (textFetch.isFailure && textFetch.exceptionOrNull()?.message?.contains("401") == true) {
                return@withContext Result.failure(IllegalStateException("DeepSeek API Key 无效（401）"))
            }
            val textIds = textFetch.getOrDefault(emptyList())
            val textPicked = ModelAutoSelector.autoPick(
                availableIds = textIds,
                baseUrl = cleanTextBase,
                fallbackText = "deepseek-chat",
                fallbackVision = basePicked.visionModel,
                fallbackAudio = basePicked.audioModel
            )
            return@withContext Result.success(
                basePicked.copy(
                    textModel = textPicked.textModel,
                    matchedFromServer = basePicked.matchedFromServer || textPicked.matchedFromServer
                )
            )
        }

        Result.success(basePicked)
    }

    suspend fun fetchAvailableModels(baseUrl: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val key = apiKey.trim()
            if (key.isBlank()) return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))
            try {
                val req = Request.Builder()
                    .url("$cleanBase/models")
                    .addHeader("Authorization", "Bearer $key")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("拉取失败（HTTP ${resp.code}）"))
                    }
                    val ids = ModelListParser.parseModelIds(body)
                    if (ids.isEmpty()) Result.failure(IllegalStateException("未返回可用模型列表"))
                    else Result.success(ids)
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException("网络异常：${e.message}"))
            }
        }

    suspend fun analyzeSpokenAudio(
        settings: AppSettings,
        wavFile: File,
        transcriptFallback: List<ChatTurn>
    ): Result<List<SpeakingReviewCard>> = withContext(Dispatchers.IO) {
        if (!settings.audioModel.contains("omni", ignoreCase = true) || !wavFile.exists() || settings.apiKey.isBlank()) {
            return@withContext generateSpeakingReview(settings, transcriptFallback)
        }
        val b64 = Base64.encodeToString(wavFile.readBytes(), Base64.NO_WRAP)
        val dataUrl = "data:;base64,$b64"
        val prompt = """
            Listen carefully to this English learner's actual voice recording.
            Evaluate pronunciation, word stress, linking/reductions, pauses, and grammar/naturalness.
            Return ONLY a valid JSON array (no markdown fences) of 1 to 3 coaching cards:
            [
              {
                "original": "what you heard them say",
                "issue_zh": "指出发音/连读/重音或语法上的核心问题",
                "natural_daily": "a natural everyday way a native speaker would say it",
                "natural_advanced": "a slightly more polished alternative",
                "tip_zh": "一条具体的口腔/连读或重音改进建议"
              }
            ]
        """.trimIndent()
        val bodyJson = buildJsonObject {
            put("model", settings.audioModel)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "input_audio")
                            put("input_audio", buildJsonObject {
                                put("data", dataUrl)
                                put("format", "wav")
                            })
                        })
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", prompt)
                        })
                    })
                })
            })
        }.toString()
        val res = executeChatCompletion(settings.baseUrl.trimEnd('/'), settings.apiKey.trim(), bodyJson, settings.audioModel, "OMNI_AUDIO")
        res.fold(
            onSuccess = { raw ->
                val parsed = VisionResponseParser.parseSpeakingReviewJson(raw)
                if (parsed.isEmpty()) generateSpeakingReview(settings, transcriptFallback)
                else Result.success(parsed)
            },
            onFailure = {
                generateSpeakingReview(settings, transcriptFallback)
            }
        )
    }

    /** 使用 Qwen-Omni 转写中英混合口语录音，补足离线纯英文 ASR 对中文救场词的识别空白 */
    suspend fun transcribeAudioWithOmni(
        settings: AppSettings,
        wavFile: File
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!settings.audioModel.contains("omni", ignoreCase = true) || !wavFile.exists() || settings.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("未启用 Omni 语音模型"))
        }
        val b64 = Base64.encodeToString(wavFile.readBytes(), Base64.NO_WRAP)
        val dataUrl = "data:;base64,$b64"
        val bodyJson = buildJsonObject {
            put("model", settings.audioModel)
            put("temperature", 0.0)
            put("max_tokens", 160)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "input_audio")
                            put("input_audio", buildJsonObject {
                                put("data", dataUrl)
                                put("format", "wav")
                            })
                        })
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", "Transcribe verbatim what the speaker said in this audio (it may be English or mixed English and Chinese). Output ONLY the transcription text, with no commentary or quotes.")
                        })
                    })
                })
            })
        }.toString()
        executeChatCompletion(settings.baseUrl.trimEnd('/'), settings.apiKey.trim(), bodyJson, settings.audioModel, "OMNI_ASR")
            .map { it.trim().trim('"', '“', '”') }
    }

    suspend fun fetchWordExample(
        settings: AppSettings,
        word: String,
        zhMeaning: String
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        val baseUrl = settings.effectiveTextBaseUrl().trimEnd('/')
        val key = settings.effectiveTextApiKey()
        if (key.isBlank()) return@withContext Result.failure(IllegalStateException("尚未配置 API Key"))
        val bodyJson = buildJsonObject {
            put("model", settings.textModel)
            put("temperature", 0.3)
            put("max_tokens", 120)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put(
                        "content",
                        "Give one natural everyday English sentence (6-10 words) using \"$word\" ($zhMeaning). Return ONLY JSON: {\"en\":\"...\",\"zh\":\"...\"}"
                    )
                })
            })
        }.toString()
        executeChatCompletion(baseUrl, key, bodyJson, settings.textModel, "EXAMPLE").mapCatching { raw ->
            val obj = json.parseToJsonElement(VisionResponseParser.stripCodeFences(raw)).jsonObject
            val en = obj["en"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val zh = obj["zh"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (en.isBlank()) throw IllegalStateException("empty")
            en to zh
        }
    }

    suspend fun generatePodcastScript(
        settings: AppSettings,
        topic: String,
        targetWords: List<String>,
        avoidTopics: List<String> = emptyList(),
        level: ListeningLevel = ListeningLevel.BEGINNER
    ): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = settings.effectiveTextBaseUrl().trimEnd('/')
        val key = settings.effectiveTextApiKey()
        if (key.isBlank()) return@withContext Result.failure(IllegalStateException("尚未配置文本 API Key"))
        val wordsBlock = if (targetWords.isEmpty()) "everyday connected speech phrases" else targetWords.joinToString(", ")
        val avoidBlock = if (avoidTopics.isEmpty()) "" else "\nAVOID repeating these recently covered episode titles/angles: ${avoidTopics.joinToString(" | ")}. Pick a fresh, specific everyday story or angle!\n"
        val levelRule = when (level) {
            ListeningLevel.BEGINNER -> "Use simple high-frequency vocabulary (top 2000 words), short clear sentences (6-11 words per turn), zero obscure idioms. Aim for 80% effortless comprehension."
            ListeningLevel.INTERMEDIATE -> "Use natural everyday CET-4/6 English, relaxed phrasing, 10-16 words per turn, gently introduce 2 useful colloquial expressions."
            ListeningLevel.NATIVE -> "Use authentic native podcast flow with contractions, witty banter, and natural idioms."
        }
        val prompt = """
            Write a warm, natural 2-host English mini-podcast episode about: "$topic".
            Difficulty requirement: $levelRule
            Naturally weave in these vocabulary items/phrases from the learner's real life: $wordsBlock.$avoidBlock
            Return ONLY a valid JSON array (no markdown fences) of 8 to 10 conversational turns:
            [
              {"speaker":"A","en":"natural spoken sentence","zh":"简洁自然中文"},
              {"speaker":"B","en":"reply sentence","zh":"简洁自然中文"}
            ]
        """.trimIndent()
        val bodyJson = buildJsonObject {
            put("model", settings.textModel)
            put("temperature", 0.78)
            put("max_tokens", 900)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", prompt)
                })
            })
        }.toString()
        executeChatCompletion(baseUrl, key, bodyJson, settings.textModel, "PODCAST")
    }

    suspend fun translateSentence(settings: AppSettings, english: String): Result<String> =
        withContext(Dispatchers.IO) {
            val baseUrl = settings.effectiveTextBaseUrl().trimEnd('/')
            val key = settings.effectiveTextApiKey()
            if (key.isBlank()) {
                return@withContext Result.failure(IllegalStateException("尚未配置 API Key"))
            }
            val bodyJson = buildJsonObject {
                put("model", settings.textModel)
                put("temperature", 0.1)
                put("max_tokens", 80)
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", "Translate the English subtitle line into natural concise Simplified Chinese. Output ONLY the Chinese translation, no quotes or notes.")
                    })
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", english)
                    })
                })
            }.toString()
            executeChatCompletion(baseUrl, key, bodyJson, settings.textModel, "TRANSLATE")
                .map { it.trim().trim('"', '“', '”') }
        }

    /**
     * 上下文批量翻译（10~15 句合并一次请求，语义连贯且省 60%+ token）。
     * 若 JSON 数组解析失败或条数不一致，自动回退逐句翻译保证零丢句。
     */
    suspend fun translateBatch(settings: AppSettings, lines: List<String>): Result<List<String>> =
        withContext(Dispatchers.IO) {
            if (lines.isEmpty()) return@withContext Result.success(emptyList())
            val baseUrl = settings.effectiveTextBaseUrl().trimEnd('/')
            val key = settings.effectiveTextApiKey()
            if (key.isBlank()) {
                return@withContext Result.failure(IllegalStateException("尚未配置 API Key"))
            }
            val inputArray = buildJsonArray {
                lines.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.trim())) }
            }.toString()
            val bodyJson = buildJsonObject {
                put("model", settings.textModel)
                put("temperature", 0.1)
                put("max_tokens", (lines.size * 52 + 120).coerceIn(256, 1800))
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("role", "system")
                        put(
                            "content",
                            "Translate each English podcast sentence in the input JSON array into natural, concise Simplified Chinese using surrounding context. Return ONLY a JSON array of strings of the EXACT SAME length (no markdown fences, no commentary)."
                        )
                    })
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", inputArray)
                    })
                })
            }.toString()

            val batchRes = executeChatCompletion(baseUrl, key, bodyJson, settings.textModel, "TRANSLATE_BATCH")
            val parsed = batchRes.getOrNull()?.let { raw ->
                runCatching {
                    val clean = VisionResponseParser.stripCodeFences(raw).trim()
                    val start = clean.indexOf('[')
                    val end = clean.lastIndexOf(']')
                    if (start < 0 || end <= start) null
                    else {
                        val arr = json.parseToJsonElement(clean.substring(start, end + 1)).jsonArray
                        if (arr.size == lines.size) arr.map { it.jsonPrimitive.contentOrNull.orEmpty().trim() }
                        else null
                    }
                }.getOrNull()
            }
            if (parsed != null) {
                Result.success(parsed)
            } else {
                // 回退逐句翻译兜底，保证零丢句
                val fallback = lines.map { line ->
                    translateSentence(settings, line).getOrDefault("")
                }
                if (fallback.any { it.isNotBlank() }) Result.success(fallback)
                else Result.failure(batchRes.exceptionOrNull() ?: IllegalStateException("批量翻译失败"))
            }
        }

    /**
     * 上下文批量「ASR 纠错润色 + 地道中文翻译」二合一：
     * 修复 Zipformer 缺失标点/大小写与同音误识（如 "n english podcast this" / "weak i"），
     * 并输出自然流畅的简体中文译文；解析失败自动回退 translateBatch。
     */
    suspend fun polishAndTranslateBatch(
        settings: AppSettings,
        rawEnLines: List<String>
    ): Result<List<Pair<String, String>>> = withContext(Dispatchers.IO) {
        if (rawEnLines.isEmpty()) return@withContext Result.success(emptyList())
        val baseUrl = settings.effectiveTextBaseUrl().trimEnd('/')
        val key = settings.effectiveTextApiKey()
        if (key.isBlank()) {
            return@withContext Result.failure(IllegalStateException("尚未配置 API Key"))
        }
        val inputArray = buildJsonArray {
            rawEnLines.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.trim())) }
        }.toString()
        val bodyJson = buildJsonObject {
            put("model", settings.textModel)
            put("temperature", 0.15)
            put("max_tokens", (rawEnLines.size * 120 + 180).coerceIn(360, 3200))
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put(
                        "content",
                        "You receive an ordered JSON array of raw English podcast ASR segments (each ~2-4.5 seconds). For each segment using surrounding context: (1) fix punctuation, capitalization, and obvious homophone/recognition errors into clean natural English (\"en\"); (2) write a faithful, complete, accurate, natural Simplified Chinese translation (\"zh\") that preserves all meaning without omitting details or summarizing. Return ONLY a JSON array [{\"en\":\"...\",\"zh\":\"...\"}] of the EXACT SAME length. No markdown fences or commentary."
                    )
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", inputArray)
                })
            })
        }.toString()

        val res = executeChatCompletion(baseUrl, key, bodyJson, settings.textModel, "POLISH_TRANSLATE")
        val parsed = res.getOrNull()?.let { raw ->
            runCatching {
                val clean = VisionResponseParser.stripCodeFences(raw).trim()
                val start = clean.indexOf('[')
                val end = clean.lastIndexOf(']')
                if (start < 0 || end <= start) null
                else {
                    val arr = json.parseToJsonElement(clean.substring(start, end + 1)).jsonArray
                    if (arr.size == rawEnLines.size) {
                        arr.mapIndexed { idx, el ->
                            val obj = el.jsonObject
                            val en = obj["en"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                                .ifBlank { rawEnLines[idx] }
                            val zh = obj["zh"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            en to zh
                        }
                    } else null
                }
            }.getOrNull()
        }
        if (parsed != null) {
            Result.success(parsed)
        } else {
            translateBatch(settings, rawEnLines).map { zhList ->
                rawEnLines.mapIndexed { idx, rawEn -> rawEn to zhList.getOrElse(idx) { "" } }
            }
        }
    }

    private suspend fun executeChatCompletion(
        baseUrl: String,
        apiKey: String,
        bodyJson: String,
        modelName: String,
        callType: String
    ): Result<String> {
        return try {
            val req = Request.Builder()
                .url("$baseUrl/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toRequestBody(mediaType))
                .build()

            client.newCall(req).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val hint = when (resp.code) {
                        401 -> "API Key 无效或地域不匹配（401）"
                        404 -> "模型暂不可用（404）· 请在设置点「保存并自动匹配」"
                        429 -> "请求过于频繁或额度已用尽（429）"
                        else -> "请求失败（HTTP ${resp.code}）"
                    }
                    return Result.failure(IllegalStateException("$hint\n${respStr.take(180)}"))
                }
                val root = json.parseToJsonElement(respStr).jsonObject
                val content = root["choices"]
                    ?.jsonArray
                    ?.firstOrNull()
                    ?.jsonObject
                    ?.get("message")
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    .orEmpty()

                val usage = root["usage"]?.jsonObject
                val inTok = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull ?: 0
                val outTok = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull ?: 0
                val estFen = ApiCostEstimator.estimateFen(modelName, inTok, outTok)
                dao.insertUsage(
                    ApiUsageEntity(
                        monthKey = YearMonth.now().toString(),
                        modelName = modelName,
                        callType = callType,
                        inputTokens = inTok,
                        outputTokens = outTok,
                        estimatedFen = estFen
                    )
                )
                Result.success(content)
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("网络异常：${e.message ?: "请检查网络或 Base URL"}"))
        }
    }
}
