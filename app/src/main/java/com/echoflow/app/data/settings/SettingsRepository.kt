package com.echoflow.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "echoflow_settings")

enum class ApiPreset(
    val id: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultTextModel: String,
    val defaultVisionModel: String,
    val defaultAudioModel: String,
    val hint: String
) {
    BAILIAN(
        id = "BAILIAN",
        label = "阿里云百炼全套",
        defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultTextModel = "qwen-flash",
        defaultVisionModel = "qwen-vl-plus",
        defaultAudioModel = "qwen-omni-turbo",
        hint = "一个 Key 通吃文本、识图与听音分析（推荐）"
    ),
    HYBRID_DS(
        id = "HYBRID_DS",
        label = "DeepSeek + 百炼混搭",
        defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultTextModel = "deepseek-chat",
        defaultVisionModel = "qwen-vl-plus",
        defaultAudioModel = "qwen-omni-turbo",
        hint = "对话与复盘走 DeepSeek，识图与听音走百炼"
    ),
    GEMINI(
        id = "GEMINI",
        label = "Gemini 兼容接口",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultTextModel = "gemini-2.5-flash",
        defaultVisionModel = "gemini-2.5-flash",
        defaultAudioModel = "gemini-2.5-flash",
        hint = "适合手机常驻海外网络环境"
    ),
    CUSTOM(
        id = "CUSTOM",
        label = "自定义兼容",
        defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultTextModel = "qwen-flash",
        defaultVisionModel = "qwen-vl-plus",
        defaultAudioModel = "qwen-omni-turbo",
        hint = "支持任意 OpenAI 兼容接口"
    )
}

enum class BuddyPersona(
    val id: String,
    val title: String,
    val subtitle: String,
    val promptTrait: String
) {
    CAFE_FRIEND(
        id = "CAFE_FRIEND",
        title = "美式老友",
        subtitle = "轻松幽默 · 像咖啡馆闲聊",
        promptTrait = "You are Sam, a warm, upbeat American friend chatting casually over coffee. Use natural contractions and relaxed everyday phrasing."
    ),
    UK_RADIO(
        id = "UK_RADIO",
        title = "英伦主播",
        subtitle = "温柔清晰 · 略带冷幽默",
        promptTrait = "You are Clara, a calm British late-night radio host with gentle warmth and subtle dry humor. Keep sentences crisp and expressive."
    ),
    TECH_GEEK(
        id = "TECH_GEEK",
        title = "极客搭子",
        subtitle = "干脆直接 · 偏职场与日常效率",
        promptTrait = "You are Leo, a sharp, curious product designer and friend. Keep chats practical, encouraging, and naturally modern."
    )
}

enum class ListeningLevel(val id: String, val label: String, val defaultSpeed: Float) {
    BEGINNER("BEGINNER", "入门慢速", 0.85f),
    INTERMEDIATE("INTERMEDIATE", "日常进阶", 0.95f),
    NATIVE("NATIVE", "原声母语", 1.0f);

    companion object {
        fun fromId(id: String): ListeningLevel = entries.firstOrNull { it.id == id } ?: BEGINNER
    }
}

enum class ChineseTtsEngine(val id: String, val label: String) {
    EDGE("EDGE", "Edge 免费"),
    EXTERNAL("EXTERNAL", "外部引擎"),
    BUILTIN("BUILTIN", "内置离线");

    companion object {
        fun fromId(id: String): ChineseTtsEngine = entries.firstOrNull { it.id == id } ?: EDGE
    }
}

enum class HomeStyle(val id: String, val label: String) {
    AURORA("AURORA", "光晕融合"),
    EDITORIAL("EDITORIAL", "杂志纸感");

    companion object {
        fun fromId(id: String): HomeStyle = entries.firstOrNull { it.id == id } ?: AURORA
    }
}

/** 纯 Kotlin 断点续播位置表（LRU 上限 100 条，JVM 可直接单测） */
object PlaybackPositionStore {
    private const val MAX_ENTRIES = 100

    fun parse(rawJson: String): LinkedHashMap<String, Long> {
        val map = LinkedHashMap<String, Long>()
        if (rawJson.isBlank()) return map
        runCatching {
            val obj = Json.parseToJsonElement(rawJson).jsonObject
            for ((k, v) in obj) {
                val pos = v.jsonPrimitive.longOrNull ?: continue
                if (k.isNotBlank() && pos >= 0L) {
                    map[k] = pos
                }
            }
        }
        return map
    }

    fun get(rawJson: String, key: String): Long {
        if (key.isBlank()) return 0L
        return parse(rawJson)[key] ?: 0L
    }

    fun upsert(rawJson: String, key: String, positionMs: Long): String {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) return rawJson.ifBlank { "{}" }
        val map = parse(rawJson)
        map.remove(cleanKey)
        map[cleanKey] = positionMs.coerceAtLeast(0L)
        while (map.size > MAX_ENTRIES) {
            val firstKey = map.entries.firstOrNull()?.key ?: break
            map.remove(firstKey)
        }
        return serialize(map)
    }

    fun remove(rawJson: String, key: String): String {
        val map = parse(rawJson)
        map.remove(key.trim())
        return serialize(map)
    }

    fun formatTimestamp(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format("%02d:%02d", m, s)
    }

    private fun serialize(map: Map<String, Long>): String {
        return buildJsonObject {
            for ((k, v) in map) {
                put(k, v)
            }
        }.toString()
    }
}

data class AppSettings(
    val apiPreset: String = ApiPreset.BAILIAN.id,
    val baseUrl: String = ApiPreset.BAILIAN.defaultBaseUrl,
    val apiKey: String = "",
    val textBaseUrl: String = "",
    val textApiKey: String = "",
    val textModel: String = ApiPreset.BAILIAN.defaultTextModel,
    val visionModel: String = ApiPreset.BAILIAN.defaultVisionModel,
    val audioModel: String = ApiPreset.BAILIAN.defaultAudioModel,
    val autoReadPhotoWords: Boolean = true,
    val ttsSpeed: Float = 1.0f,
    val dailyGoalMinutes: Int = 10,
    val themeMode: String = "SYSTEM", // SYSTEM, LIGHT, DARK
    val homeStyle: String = HomeStyle.AURORA.id, // AURORA, EDITORIAL
    val listeningLevel: String = ListeningLevel.BEGINNER.id, // BEGINNER, INTERMEDIATE, NATIVE
    val bilingualCompanion: Boolean = true,
    val podcastProxyUrl: String = "",
    val chineseTtsEngine: String = ChineseTtsEngine.EDGE.id, // EDGE, EXTERNAL, BUILTIN
    val externalTtsPackage: String = "",
    val edgeChineseVoice: String = "zh-CN-XiaoxiaoNeural",
    val buddyPersona: String = BuddyPersona.CAFE_FRIEND.id,
    val captionTranslateMode: String = "OFFLINE_FIRST", // OFFLINE_FIRST, CLOUD_AI
    val captionBilingual: Boolean = true,
    val voiceId: Int = 2, // KokoroVoice.BELLA in multi-lang v1.0
    val chineseVoiceId: Int = 47, // KokoroChineseVoice.XIAOXIAO
    val podcastHostAId: Int = 2, // Bella (US female)
    val podcastHostBId: Int = 26, // George (UK male)
    val podcastTopic: String = "科技与日常",
    val hasSeenApiOnboarding: Boolean = false,
    val playedEpisodeUrls: Set<String> = emptySet(),
    val favoriteFeedIds: Set<String> = emptySet(),
    val episodePositionsJson: String = "{}",
    val hasDismissedModelPrompt: Boolean = false,
    val ignoredUpdateVersion: String = "",
    val lastUpdateCheckMs: Long = 0L
) {
    fun effectiveTextBaseUrl(): String =
        if (apiPreset == ApiPreset.HYBRID_DS.id && textBaseUrl.isNotBlank()) textBaseUrl.trim() else baseUrl.trim()

    fun effectiveTextApiKey(): String =
        if (apiPreset == ApiPreset.HYBRID_DS.id && textApiKey.isNotBlank()) textApiKey.trim() else apiKey.trim()

    fun hasVisionKey(): Boolean = apiKey.isNotBlank()
    fun hasTextKey(): Boolean = effectiveTextApiKey().isNotBlank()
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val API_PRESET = stringPreferencesKey("api_preset")
        val BASE_URL = stringPreferencesKey("base_url")
        val API_KEY = stringPreferencesKey("api_key")
        val TEXT_BASE_URL = stringPreferencesKey("text_base_url")
        val TEXT_API_KEY = stringPreferencesKey("text_api_key")
        val TEXT_MODEL = stringPreferencesKey("text_model")
        val VISION_MODEL = stringPreferencesKey("vision_model")
        val AUDIO_MODEL = stringPreferencesKey("audio_model")
        val AUTO_READ_PHOTO = booleanPreferencesKey("auto_read_photo")
        val TTS_SPEED = floatPreferencesKey("tts_speed")
        val DAILY_GOAL_MIN = intPreferencesKey("daily_goal_min")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val HOME_STYLE = stringPreferencesKey("home_style")
        val LISTENING_LEVEL = stringPreferencesKey("listening_level")
        val BILINGUAL_COMPANION = booleanPreferencesKey("bilingual_companion")
        val PODCAST_PROXY_URL = stringPreferencesKey("podcast_proxy_url")
        val CHINESE_TTS_ENGINE = stringPreferencesKey("chinese_tts_engine")
        val EXTERNAL_TTS_PACKAGE = stringPreferencesKey("external_tts_package")
        val EDGE_CHINESE_VOICE = stringPreferencesKey("edge_chinese_voice")
        val BUDDY_PERSONA = stringPreferencesKey("buddy_persona")
        val CAPTION_TRANSLATE_MODE = stringPreferencesKey("caption_translate_mode")
        val CAPTION_BILINGUAL = booleanPreferencesKey("caption_bilingual")
        val VOICE_ID = intPreferencesKey("voice_id")
        val CHINESE_VOICE_ID = intPreferencesKey("chinese_voice_id")
        val PODCAST_HOST_A = intPreferencesKey("podcast_host_a")
        val PODCAST_HOST_B = intPreferencesKey("podcast_host_b")
        val PODCAST_TOPIC = stringPreferencesKey("podcast_topic")
        val HAS_SEEN_API_ONBOARDING = booleanPreferencesKey("has_seen_api_onboarding")
        val PLAYED_EPISODE_URLS = stringSetPreferencesKey("played_episode_urls")
        val FAVORITE_FEED_IDS = stringSetPreferencesKey("favorite_feed_ids")
        val EPISODE_POSITIONS_JSON = stringPreferencesKey("episode_positions_json")
        val HAS_DISMISSED_MODEL_PROMPT = booleanPreferencesKey("has_dismissed_model_prompt")
        val IGNORED_UPDATE_VERSION = stringPreferencesKey("ignored_update_version")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            apiPreset = prefs[Keys.API_PRESET] ?: ApiPreset.BAILIAN.id,
            baseUrl = prefs[Keys.BASE_URL] ?: ApiPreset.BAILIAN.defaultBaseUrl,
            apiKey = prefs[Keys.API_KEY] ?: "",
            textBaseUrl = prefs[Keys.TEXT_BASE_URL] ?: "",
            textApiKey = prefs[Keys.TEXT_API_KEY] ?: "",
            textModel = prefs[Keys.TEXT_MODEL] ?: ApiPreset.BAILIAN.defaultTextModel,
            visionModel = prefs[Keys.VISION_MODEL] ?: ApiPreset.BAILIAN.defaultVisionModel,
            audioModel = prefs[Keys.AUDIO_MODEL] ?: ApiPreset.BAILIAN.defaultAudioModel,
            autoReadPhotoWords = prefs[Keys.AUTO_READ_PHOTO] ?: true,
            ttsSpeed = prefs[Keys.TTS_SPEED] ?: 1.0f,
            dailyGoalMinutes = prefs[Keys.DAILY_GOAL_MIN] ?: 10,
            themeMode = prefs[Keys.THEME_MODE] ?: "SYSTEM",
            homeStyle = prefs[Keys.HOME_STYLE] ?: HomeStyle.AURORA.id,
            listeningLevel = prefs[Keys.LISTENING_LEVEL] ?: ListeningLevel.BEGINNER.id,
            bilingualCompanion = prefs[Keys.BILINGUAL_COMPANION] ?: true,
            podcastProxyUrl = prefs[Keys.PODCAST_PROXY_URL] ?: "",
            chineseTtsEngine = prefs[Keys.CHINESE_TTS_ENGINE] ?: ChineseTtsEngine.EDGE.id,
            externalTtsPackage = prefs[Keys.EXTERNAL_TTS_PACKAGE] ?: "",
            edgeChineseVoice = prefs[Keys.EDGE_CHINESE_VOICE] ?: "zh-CN-XiaoxiaoNeural",
            buddyPersona = prefs[Keys.BUDDY_PERSONA] ?: BuddyPersona.CAFE_FRIEND.id,
            captionTranslateMode = prefs[Keys.CAPTION_TRANSLATE_MODE] ?: "OFFLINE_FIRST",
            captionBilingual = prefs[Keys.CAPTION_BILINGUAL] ?: true,
            voiceId = prefs[Keys.VOICE_ID] ?: 2,
            chineseVoiceId = prefs[Keys.CHINESE_VOICE_ID] ?: 47,
            podcastHostAId = prefs[Keys.PODCAST_HOST_A] ?: 2,
            podcastHostBId = prefs[Keys.PODCAST_HOST_B] ?: 26,
            podcastTopic = prefs[Keys.PODCAST_TOPIC] ?: "科技与日常",
            hasSeenApiOnboarding = prefs[Keys.HAS_SEEN_API_ONBOARDING] ?: false,
            playedEpisodeUrls = prefs[Keys.PLAYED_EPISODE_URLS] ?: emptySet(),
            favoriteFeedIds = prefs[Keys.FAVORITE_FEED_IDS] ?: emptySet(),
            episodePositionsJson = prefs[Keys.EPISODE_POSITIONS_JSON] ?: "{}",
            hasDismissedModelPrompt = prefs[Keys.HAS_DISMISSED_MODEL_PROMPT] ?: false,
            ignoredUpdateVersion = prefs[Keys.IGNORED_UPDATE_VERSION] ?: "",
            lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L
        )
    }

    suspend fun applyPreset(preset: ApiPreset) {
        context.dataStore.edit { prefs ->
            prefs[Keys.API_PRESET] = preset.id
            prefs[Keys.BASE_URL] = preset.defaultBaseUrl
            prefs[Keys.TEXT_MODEL] = preset.defaultTextModel
            prefs[Keys.VISION_MODEL] = preset.defaultVisionModel
            prefs[Keys.AUDIO_MODEL] = preset.defaultAudioModel
            if (preset == ApiPreset.HYBRID_DS && prefs[Keys.TEXT_BASE_URL].isNullOrBlank()) {
                prefs[Keys.TEXT_BASE_URL] = "https://api.deepseek.com/v1"
            }
        }
    }

    suspend fun updateConnection(
        baseUrl: String,
        apiKey: String,
        textBaseUrl: String,
        textApiKey: String,
        textModel: String,
        visionModel: String,
        audioModel: String
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.BASE_URL] = baseUrl.trim().trimEnd('/')
            prefs[Keys.API_KEY] = apiKey.trim()
            prefs[Keys.TEXT_BASE_URL] = textBaseUrl.trim().trimEnd('/')
            prefs[Keys.TEXT_API_KEY] = textApiKey.trim()
            prefs[Keys.TEXT_MODEL] = textModel.trim()
            prefs[Keys.VISION_MODEL] = visionModel.trim()
            prefs[Keys.AUDIO_MODEL] = audioModel.trim()
        }
    }

    suspend fun setTextModel(model: String) {
        val clean = model.trim()
        if (clean.isNotEmpty()) {
            context.dataStore.edit { it[Keys.TEXT_MODEL] = clean }
        }
    }

    suspend fun setVisionModel(model: String) {
        val clean = model.trim()
        if (clean.isNotEmpty()) {
            context.dataStore.edit { it[Keys.VISION_MODEL] = clean }
        }
    }

    suspend fun setAutoReadPhotoWords(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_READ_PHOTO] = enabled }
    }

    suspend fun setTtsSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.TTS_SPEED] = speed.coerceIn(0.6f, 1.4f) }
    }

    suspend fun setDailyGoalMinutes(minutes: Int) {
        context.dataStore.edit { it[Keys.DAILY_GOAL_MIN] = minutes.coerceIn(3, 60) }
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode }
    }

    suspend fun setHomeStyle(style: HomeStyle) {
        context.dataStore.edit { it[Keys.HOME_STYLE] = style.id }
    }

    suspend fun setListeningLevel(level: ListeningLevel) {
        context.dataStore.edit {
            it[Keys.LISTENING_LEVEL] = level.id
            it[Keys.TTS_SPEED] = level.defaultSpeed
        }
    }

    suspend fun setBilingualCompanion(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BILINGUAL_COMPANION] = enabled }
    }

    suspend fun setPodcastProxyUrl(url: String) {
        context.dataStore.edit { it[Keys.PODCAST_PROXY_URL] = url.trim().trimEnd('/') }
    }

    suspend fun setChineseTtsEngine(engine: ChineseTtsEngine) {
        context.dataStore.edit { it[Keys.CHINESE_TTS_ENGINE] = engine.id }
    }

    suspend fun setExternalTtsPackage(pkg: String) {
        context.dataStore.edit { it[Keys.EXTERNAL_TTS_PACKAGE] = pkg.trim() }
    }

    suspend fun setEdgeChineseVoice(voiceName: String) {
        val clean = voiceName.trim()
        if (clean.isNotEmpty()) {
            context.dataStore.edit { it[Keys.EDGE_CHINESE_VOICE] = clean }
        }
    }

    suspend fun setBuddyPersona(personaId: String) {
        context.dataStore.edit { it[Keys.BUDDY_PERSONA] = personaId }
    }

    suspend fun setCaptionTranslateMode(mode: String) {
        context.dataStore.edit { it[Keys.CAPTION_TRANSLATE_MODE] = mode }
    }

    suspend fun setCaptionBilingual(enabled: Boolean) {
        context.dataStore.edit { it[Keys.CAPTION_BILINGUAL] = enabled }
    }

    suspend fun setVoiceId(sid: Int) {
        context.dataStore.edit { it[Keys.VOICE_ID] = sid }
    }

    suspend fun setChineseVoiceId(sid: Int) {
        context.dataStore.edit { it[Keys.CHINESE_VOICE_ID] = sid }
    }

    suspend fun markApiOnboardingSeen() {
        context.dataStore.edit { it[Keys.HAS_SEEN_API_ONBOARDING] = true }
    }

    suspend fun markEpisodePlayed(key: String) {
        val clean = key.trim()
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.PLAYED_EPISODE_URLS]?.toMutableList() ?: mutableListOf()
            current.remove(clean)
            current.add(clean)
            val trimmed = if (current.size > 300) current.takeLast(300) else current
            prefs[Keys.PLAYED_EPISODE_URLS] = trimmed.toSet()
        }
    }

    suspend fun setPodcastHosts(hostA: Int, hostB: Int) {
        context.dataStore.edit {
            it[Keys.PODCAST_HOST_A] = hostA
            it[Keys.PODCAST_HOST_B] = hostB
        }
    }

    suspend fun setPodcastTopic(topic: String) {
        context.dataStore.edit { it[Keys.PODCAST_TOPIC] = topic.trim().ifBlank { "科技与日常" } }
    }

    suspend fun setIgnoredUpdateVersion(version: String) {
        context.dataStore.edit { it[Keys.IGNORED_UPDATE_VERSION] = version.trim() }
    }

    suspend fun setLastUpdateCheckMs(ms: Long) {
        context.dataStore.edit { it[Keys.LAST_UPDATE_CHECK_MS] = ms }
    }

    suspend fun toggleFavoriteFeed(feedId: String) {
        val clean = feedId.trim()
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val next = (prefs[Keys.FAVORITE_FEED_IDS] ?: emptySet()).toMutableSet()
            if (!next.add(clean)) next.remove(clean)
            prefs[Keys.FAVORITE_FEED_IDS] = next
        }
    }

    suspend fun saveEpisodePosition(source: String, positionMs: Long) {
        val clean = source.trim()
        if (clean.isEmpty() || positionMs < 3_000L) return
        context.dataStore.edit { prefs ->
            val cur = prefs[Keys.EPISODE_POSITIONS_JSON] ?: "{}"
            prefs[Keys.EPISODE_POSITIONS_JSON] = PlaybackPositionStore.upsert(cur, clean, positionMs)
        }
    }

    suspend fun clearEpisodePosition(source: String) {
        val clean = source.trim()
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val cur = prefs[Keys.EPISODE_POSITIONS_JSON] ?: "{}"
            prefs[Keys.EPISODE_POSITIONS_JSON] = PlaybackPositionStore.remove(cur, clean)
        }
    }

    suspend fun markModelPromptDismissed() {
        context.dataStore.edit { it[Keys.HAS_DISMISSED_MODEL_PROMPT] = true }
    }
}
