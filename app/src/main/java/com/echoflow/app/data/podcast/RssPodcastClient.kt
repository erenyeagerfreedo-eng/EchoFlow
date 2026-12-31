package com.echoflow.app.data.podcast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class PodcastCategory(
    val id: String,
    val label: String,
    val subtitle: String
) {
    BEGINNER("beginner", "入门慢听", "零基础慢速"),
    DAILY("daily", "日常", "生活口语"),
    NEWS("news", "新闻", "清晰时事"),
    TALK("talk", "脱口秀", "爆笑接梗"),
    TECH("tech", "科技职场", "AI 与数码"),
    STORIES("stories", "故事科普", "人文与科普")
}

data class PodcastFeed(
    val id: String,
    val name: String,
    val level: String,
    val accent: String,
    val rssUrl: String,
    val category: PodcastCategory = PodcastCategory.BEGINNER,
    val artworkUrl: String = "",
    val domesticDirect: Boolean = false,
    val difficulty: String = "INTERMEDIATE"
)

data class RssEpisode(
    val title: String,
    val description: String,
    val audioUrl: String,
    val durationLabel: String,
    val pubDate: String,
    val feedName: String
)

/**
 * Pure Kotlin RSS XML parser (JVM unit-testable with zero Android framework dependency).
 */
object RssXmlParser {
    private val itemRegex = Regex("<item[\\s>]([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE)
    private val enclosureRegex = Regex("<enclosure[^>]*url=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val podtracRegex = Regex("^https?://(?:dts|www)\\.podtrac\\.com/(?:pts/)?redirect\\.(?:mp3|m4a|aac)/(.+)$", RegexOption.IGNORE_CASE)

    fun unwrapTrackingRedirect(rawUrl: String): String {
        val url = rawUrl.trim()
        podtracRegex.find(url)?.let { match ->
            val target = match.groupValues[1].trimStart('/')
            return if (target.startsWith("http://", true) || target.startsWith("https://", true)) {
                target
            } else {
                "https://$target"
            }
        }
        if (url.contains("podderapp.com/", ignoreCase = true)) {
            val idx = url.indexOf("https://", startIndex = 8)
            if (idx > 0) return url.substring(idx)
        }
        return url
    }

    fun parseEpisodes(xml: String, feedName: String, limit: Int = 12): List<RssEpisode> {
        return itemRegex.findAll(xml).take(limit).mapNotNull { match ->
            val block = match.groupValues[1]
            val rawAudioUrl = enclosureRegex.find(block)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val audioUrl = unwrapTrackingRedirect(rawAudioUrl)
            val title = extractTag(block, "title").cleanHtml().ifBlank { "Untitled Episode" }
            val desc = extractTag(block, "itunes:summary")
                .ifBlank { extractTag(block, "description") }
                .cleanHtml()
                .take(120)
            val dur = extractTag(block, "itunes:duration").trim()
            val pub = extractTag(block, "pubDate").trim().take(16)
            RssEpisode(
                title = title,
                description = desc,
                audioUrl = audioUrl,
                durationLabel = dur,
                pubDate = pub,
                feedName = feedName
            )
        }.toList()
    }

    private fun extractTag(block: String, tag: String): String {
        val pattern = Regex("<$tag(?:\\s[^>]*)?>([\\s\\S]*?)</$tag>", RegexOption.IGNORE_CASE)
        val raw = pattern.find(block)?.groupValues?.get(1)?.trim() ?: return ""
        return raw
            .removePrefix("<![CDATA[")
            .removeSuffix("]]>")
            .trim()
    }

    private fun String.cleanHtml(): String {
        return this
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}

/**
 * Pure Kotlin Apple Podcasts public search API JSON parser (free, no API key required).
 */
object ApplePodcastSearchParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseResults(rawJson: String): List<PodcastFeed> {
        if (rawJson.isBlank()) return emptyList()
        return try {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val arr = root["results"]?.jsonArray ?: return emptyList()
            arr.mapNotNull { elem ->
                val obj = elem.jsonObject
                val feedUrl = obj["feedUrl"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                val name = obj["collectionName"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.ifBlank { null } ?: return@mapNotNull null
                val genre = obj["primaryGenreName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val artist = obj["artistName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val artwork = obj["artworkUrl100"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val id = obj["collectionId"]?.jsonPrimitive?.contentOrNull ?: feedUrl.hashCode().toString()
                val guessedCategory = when {
                    name.contains("beginner", true) || name.contains("slow english", true) -> PodcastCategory.BEGINNER
                    genre.contains("News", true) -> PodcastCategory.NEWS
                    genre.contains("Comedy", true) || genre.contains("Talk", true) -> PodcastCategory.TALK
                    genre.contains("Tech", true) || genre.contains("Business", true) -> PodcastCategory.TECH
                    genre.contains("Science", true) || genre.contains("History", true) || genre.contains("Society", true) -> PodcastCategory.STORIES
                    else -> PodcastCategory.DAILY
                }
                PodcastFeed(
                    id = "apple_$id",
                    name = name,
                    level = artist.take(18).ifBlank { genre.ifBlank { "全球播客" } },
                    accent = genre.take(10).ifBlank { "原声" },
                    rssUrl = feedUrl,
                    category = guessedCategory,
                    artworkUrl = artwork,
                    domesticDirect = false,
                    difficulty = "NATIVE"
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

object RssPodcastClient {
    /**
     * 6 大鲜明主题播客库：
     * - 每大板块均有 >= 2 档纯零代理实测直连源（开箱即听）
     * - 每大板块均精选高口碑海外独家源（切出开梯子回 App 自动探活解锁）
     */
    val curatedFeeds = listOf(
        // ── 入门慢听 (Beginner · 置顶) ──
        PodcastFeed(
            id = "a1_slow",
            name = "Slow English A1",
            level = "零基础极慢速",
            accent = "清晰",
            rssUrl = "https://media.podeo.co/rss/MzIwODk",
            category = PodcastCategory.BEGINNER,
            domesticDirect = true,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "beginner_lang",
            name = "English Beginner",
            level = "基础慢速教学",
            accent = "美音",
            rssUrl = "https://cdn.languagepodcasts.com/english/beginner/feed.xml",
            category = PodcastCategory.BEGINNER,
            domesticDirect = true,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "slow_shadow",
            name = "Slow Shadowing",
            level = "慢速跟读训练",
            accent = "清晰",
            rssUrl = "https://media.podeo.co/rss/MjkyOTk",
            category = PodcastCategory.BEGINNER,
            domesticDirect = true,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "espresso",
            name = "Espresso English",
            level = "短平快口语",
            accent = "美音",
            rssUrl = "https://rss.libsyn.com/shows/56803/destinations/212704.xml",
            category = PodcastCategory.BEGINNER,
            domesticDirect = true,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "speak_now",
            name = "Speak English Now",
            level = "慢速问答故事",
            accent = "美音",
            rssUrl = "https://rss.libsyn.com/shows/95915/destinations/491662.xml",
            category = PodcastCategory.BEGINNER,
            domesticDirect = true,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "voa_learning",
            name = "VOA Learning English",
            level = "慢速美语经典",
            accent = "美音",
            rssUrl = "https://learningenglish.voanews.com/podcast/?zoneId=1689",
            category = PodcastCategory.BEGINNER,
            domesticDirect = false,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "bbc_englishwespeak",
            name = "The English We Speak",
            level = "英音高频表达",
            accent = "英音",
            rssUrl = "https://podcasts.files.bbci.co.uk/p02pc9zn.rss",
            category = PodcastCategory.BEGINNER,
            domesticDirect = false,
            difficulty = "BEGINNER"
        ),

        // ── 日常 (Daily) ──
        PodcastFeed(
            id = "all_ears",
            name = "All Ears English",
            level = "中级日常",
            accent = "美音",
            rssUrl = "https://feeds.megaphone.fm/allearsenglish",
            category = PodcastCategory.DAILY,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "cgtn_roundtable",
            name = "Round Table China",
            level = "直连圆桌",
            accent = "多元",
            rssUrl = "https://cgtn-radio-data.cgtn.com/rss/programother/106",
            category = PodcastCategory.DAILY,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "npr_lifekit",
            name = "NPR Life Kit",
            level = "生活实用指南",
            accent = "美音",
            rssUrl = "https://feeds.npr.org/510338/podcast.xml",
            category = PodcastCategory.DAILY,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "culips",
            name = "Culips Everyday English",
            level = "生活口语",
            accent = "美音",
            rssUrl = "https://esl.culips.com/feed/podcast/",
            category = PodcastCategory.DAILY,
            domesticDirect = false,
            difficulty = "BEGINNER"
        ),

        // ── 新闻 (News) ──
        PodcastFeed(
            id = "npr_upfirst",
            name = "NPR Up First",
            level = "晨间短讯",
            accent = "美音",
            rssUrl = "https://feeds.npr.org/510318/podcast.xml",
            category = PodcastCategory.NEWS,
            domesticDirect = true,
            difficulty = "NATIVE"
        ),
        PodcastFeed(
            id = "cgtn_deepdive",
            name = "Deep Dive",
            level = "直连深度",
            accent = "清晰",
            rssUrl = "https://cgtn-radio-data.cgtn.com/rss/programother/110",
            category = PodcastCategory.NEWS,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "npr_planetmoney",
            name = "NPR Planet Money",
            level = "趣味财经",
            accent = "美音",
            rssUrl = "https://feeds.npr.org/510289/podcast.xml",
            category = PodcastCategory.NEWS,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "bbc_6min",
            name = "BBC 6 Minute English",
            level = "过渡精听",
            accent = "英音",
            rssUrl = "https://podcasts.files.bbci.co.uk/p02pc9tn.rss",
            category = PodcastCategory.NEWS,
            domesticDirect = false,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "bbc_globalnews",
            name = "BBC Global News",
            level = "全球新闻",
            accent = "英音",
            rssUrl = "https://podcasts.files.bbci.co.uk/p02nq0gn.rss",
            category = PodcastCategory.NEWS,
            domesticDirect = false,
            difficulty = "NATIVE"
        ),

        // ── 脱口秀 (Talk Show · 真实笑声/爆梗/喜剧互怼) ──
        PodcastFeed(
            id = "wait_wait",
            name = "Wait Wait... Don't Tell Me!",
            level = "剧场爆笑喜剧",
            accent = "美音",
            rssUrl = "https://feeds.npr.org/344098539/podcast.xml",
            category = PodcastCategory.TALK,
            domesticDirect = true,
            difficulty = "NATIVE"
        ),
        PodcastFeed(
            id = "smartless",
            name = "SmartLess",
            level = "明星互怼脱口秀",
            accent = "美音",
            rssUrl = "https://feeds.simplecast.com/hNaFxXpO",
            category = PodcastCategory.TALK,
            domesticDirect = true,
            difficulty = "NATIVE"
        ),
        PodcastFeed(
            id = "cbb",
            name = "Comedy Bang Bang",
            level = "即兴喜剧脱口秀",
            accent = "美音",
            rssUrl = "https://feeds.simplecast.com/byb4nhvN",
            category = PodcastCategory.TALK,
            domesticDirect = true,
            difficulty = "NATIVE"
        ),
        PodcastFeed(
            id = "conan",
            name = "Conan Needs A Friend",
            level = "柯南脱口秀",
            accent = "美音",
            rssUrl = "https://feeds.simplecast.com/dHoohVNH",
            category = PodcastCategory.TALK,
            domesticDirect = true,
            difficulty = "NATIVE"
        ),
        PodcastFeed(
            id = "lukes",
            name = "Luke's English",
            level = "英伦幽默",
            accent = "英音",
            rssUrl = "https://feeds.acast.com/public/shows/62b0ada25c7ea10012f541cb",
            category = PodcastCategory.TALK,
            domesticDirect = false,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "fish",
            name = "No Such Thing As A Fish",
            level = "英式爆笑冷知识",
            accent = "英音",
            rssUrl = "https://audioboom.com/channels/2399216.rss",
            category = PodcastCategory.TALK,
            domesticDirect = false,
            difficulty = "NATIVE"
        ),

        // ── 科技职场 (Tech & Work) ──
        PodcastFeed(
            id = "hard_fork",
            name = "Hard Fork",
            level = "AI 与硅谷",
            accent = "美音",
            rssUrl = "https://feeds.simplecast.com/l2i9YnTd",
            category = PodcastCategory.TECH,
            domesticDirect = true,
            difficulty = "NATIVE"
        ),
        PodcastFeed(
            id = "waveform",
            name = "Waveform (MKBHD)",
            level = "顶流数码科技",
            accent = "美音",
            rssUrl = "https://feeds.megaphone.fm/STU4418364045",
            category = PodcastCategory.TECH,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "skills360",
            name = "Business Skills 360",
            level = "职场精听",
            accent = "美音",
            rssUrl = "https://feeds.feedburner.com/Skills360",
            category = PodcastCategory.TECH,
            domesticDirect = true,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "lex_fridman",
            name = "Lex Fridman",
            level = "AI 深度访谈",
            accent = "美音",
            rssUrl = "https://lexfridman.com/feed/podcast/",
            category = PodcastCategory.TECH,
            domesticDirect = false,
            difficulty = "NATIVE"
        ),

        // ── 故事科普 (Stories & Ideas) ──
        PodcastFeed(
            id = "99pi",
            name = "99% Invisible",
            level = "设计人文经典",
            accent = "美音",
            rssUrl = "https://feeds.simplecast.com/BqbsxVfO",
            category = PodcastCategory.STORIES,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "npr_shortwave",
            name = "NPR Short Wave",
            level = "科学短故事",
            accent = "美音",
            rssUrl = "https://feeds.npr.org/510351/podcast.xml",
            category = PodcastCategory.STORIES,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "curious_minds",
            name = "Curious Minds",
            level = "慢速科普",
            accent = "英音",
            rssUrl = "https://feeds.transistor.fm/leonardo-english-english-language-learning-for-curious-minds",
            category = PodcastCategory.STORIES,
            domesticDirect = true,
            difficulty = "INTERMEDIATE"
        ),
        PodcastFeed(
            id = "cgtn_forbidden",
            name = "Two Years in the Forbidden City",
            level = "直连人文",
            accent = "清晰",
            rssUrl = "https://cgtn-radio-data.cgtn.com/rss/programother/108",
            category = PodcastCategory.STORIES,
            domesticDirect = true,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "melding_chinastory",
            name = "My China Story",
            level = "直连故事",
            accent = "多元",
            rssUrl = "https://aezfm.meldingcloud.com/rss/program/48",
            category = PodcastCategory.STORIES,
            domesticDirect = true,
            difficulty = "BEGINNER"
        ),
        PodcastFeed(
            id = "ted_daily",
            name = "TED Talks Daily",
            level = "进阶演讲",
            accent = "多元",
            rssUrl = "https://feeds.acast.com/public/shows/67587e77c705e441797aff96",
            category = PodcastCategory.STORIES,
            domesticDirect = false,
            difficulty = "NATIVE"
        ),
        PodcastFeed(
            id = "this_american_life",
            name = "This American Life",
            level = "叙事播客殿堂",
            accent = "美音",
            rssUrl = "https://www.thisamericanlife.org/podcast/rss.xml",
            category = PodcastCategory.STORIES,
            domesticDirect = false,
            difficulty = "NATIVE"
        )
    )

    fun feedsForCategory(category: PodcastCategory): List<PodcastFeed> =
        curatedFeeds.filter { it.category == category }

    fun feedsSortedForUser(
        category: PodcastCategory,
        listeningLevelId: String,
        globalReachable: Boolean,
        proxyBase: String
    ): List<PodcastFeed> {
        val preferDomesticFirst = !globalReachable && proxyBase.isBlank()
        return feedsForCategory(category).sortedWith(
            compareByDescending<PodcastFeed> { if (preferDomesticFirst) it.domesticDirect else false }
                .thenByDescending { it.difficulty == listeningLevelId }
                .thenByDescending { it.domesticDirect }
        )
    }

    fun rewriteWithProxy(targetUrl: String, proxyBase: String): String {
        val cleanProxy = proxyBase.trim().trimEnd('/')
        if (cleanProxy.isEmpty() || targetUrl.startsWith(cleanProxy, ignoreCase = true)) {
            return targetUrl
        }
        val encoded = URLEncoder.encode(targetUrl, "UTF-8")
        return if (cleanProxy.contains("?")) "$cleanProxy&url=$encoded" else "$cleanProxy?url=$encoded"
    }

    private val episodeCache = object : LinkedHashMap<String, List<RssEpisode>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RssEpisode>>?): Boolean = size > 12
    }
    private val artworkCache = ConcurrentHashMap<String, String>()

    fun cachedArtwork(feedName: String): String = artworkCache[feedName].orEmpty()

    private val probeClient = OkHttpClient.Builder()
        .callTimeout(2500, TimeUnit.MILLISECONDS)
        .connectTimeout(2000, TimeUnit.MILLISECONDS)
        .readTimeout(2000, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .build()

    private val client = OkHttpClient.Builder()
        .callTimeout(16, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val searchClient = OkHttpClient.Builder()
        .callTimeout(6, TimeUnit.SECONDS)
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun probeGlobalReachable(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://podcasts.files.bbci.co.uk/p02pc9tn.rss")
                .head()
                .addHeader("User-Agent", "EchoFlow/2.1 (Android)")
                .build()
            probeClient.newCall(req).execute().use { resp ->
                resp.code in 200..399
            }
        }.getOrDefault(false)
    }

    suspend fun lookupArtworkUrl(feedName: String): String = withContext(Dispatchers.IO) {
        artworkCache[feedName]?.let { return@withContext it }
        val found = searchApplePodcasts(feedName, limit = 1).getOrNull()?.firstOrNull()?.artworkUrl.orEmpty()
        val hiRes = if (found.contains("100x100")) found.replace("100x100", "600x600") else found
        if (hiRes.startsWith("http")) {
            artworkCache[feedName] = hiRes
        }
        hiRes
    }

    private fun readBoundedRssPrefix(input: InputStream, maxBytes: Int = 220 * 1024, targetItems: Int = 10): String {
        val out = ByteArrayOutputStream(32 * 1024)
        val buffer = ByteArray(8 * 1024)
        var total = 0
        var seenItems = 0
        var carry = ""
        while (total < maxBytes) {
            val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
            val text = carry + String(buffer, 0, read, Charsets.UTF_8)
            var idx = text.indexOf("</item>", ignoreCase = true)
            while (idx >= 0) {
                seenItems++
                idx = text.indexOf("</item>", startIndex = idx + 7, ignoreCase = true)
            }
            if (seenItems >= targetItems + 1) break
            carry = if (text.length > 16) text.takeLast(16) else text
        }
        return out.toString(Charsets.UTF_8.name())
    }

    suspend fun searchApplePodcasts(query: String, limit: Int = 12): Result<List<PodcastFeed>> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.isEmpty()) return@withContext Result.success(emptyList())
            try {
                val encoded = URLEncoder.encode(clean, "UTF-8")
                val url = "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=$limit&term=$encoded"
                val req = Request.Builder()
                    .url(url)
                    .addHeader("User-Agent", "EchoFlow/2.1 (Android)")
                    .get()
                    .build()
                searchClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("检索失败（HTTP ${resp.code}）"))
                    }
                    val body = resp.body?.string().orEmpty()
                    Result.success(ApplePodcastSearchParser.parseResults(body))
                }
            } catch (_: SocketTimeoutException) {
                Result.failure(IllegalStateException("海外检索超时"))
            } catch (e: Exception) {
                Result.failure(IllegalStateException("网络不可用：${e.message ?: "请重试"}"))
            }
        }

    private suspend fun fetchFromUrl(url: String, feedName: String, limit: Int): Result<List<RssEpisode>> =
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .addHeader("User-Agent", "EchoFlow/2.1 (Android)")
                    .addHeader("Accept", "application/rss+xml, application/xml, text/xml;q=0.9, */*;q=0.8")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("订阅源返回 HTTP ${resp.code}"))
                    }
                    val body = resp.body ?: return@withContext Result.failure(IllegalStateException("订阅源为空"))
                    val maxBytes = if (limit > 12) 600 * 1024 else 240 * 1024
                    val xmlPrefix = readBoundedRssPrefix(body.byteStream(), maxBytes = maxBytes, targetItems = limit)
                    val eps = RssXmlParser.parseEpisodes(xmlPrefix, feedName, limit)
                    if (eps.isEmpty()) Result.failure(IllegalStateException("未解析到音频单集"))
                    else Result.success(eps)
                }
            } catch (_: SocketTimeoutException) {
                Result.failure(IllegalStateException("TIMEOUT"))
            } catch (_: java.io.InterruptedIOException) {
                Result.failure(IllegalStateException("TIMEOUT"))
            } catch (e: Exception) {
                Result.failure(IllegalStateException("拉取失败：${e.message ?: "请检查网络"}"))
            }
        }

    suspend fun fetchEpisodes(
        feed: PodcastFeed,
        limit: Int = 10,
        forceRefresh: Boolean = false,
        proxyBase: String = ""
    ): Result<List<RssEpisode>> = withContext(Dispatchers.IO) {
        val cacheKey = "${feed.rssUrl}|$proxyBase"
        if (!forceRefresh) {
            synchronized(episodeCache) { episodeCache[cacheKey] }?.takeIf { it.size >= limit }?.let {
                return@withContext Result.success(it.take(limit))
            }
        }

        val targetUrl = if (!feed.domesticDirect && proxyBase.isNotBlank()) {
            rewriteWithProxy(feed.rssUrl, proxyBase)
        } else {
            feed.rssUrl
        }

        val firstAttempt = fetchFromUrl(targetUrl, feed.name, limit)
        if (firstAttempt.isSuccess) {
            firstAttempt.getOrNull()?.let { eps ->
                synchronized(episodeCache) { episodeCache[cacheKey] = eps }
            }
            return@withContext firstAttempt
        }

        val errMsg = firstAttempt.exceptionOrNull()?.message.orEmpty()

        if (!feed.domesticDirect && proxyBase.isBlank()) {
            val healedFeed = searchApplePodcasts(feed.name, limit = 1).getOrNull()?.firstOrNull()
            if (healedFeed != null && healedFeed.rssUrl != feed.rssUrl) {
                val retry = fetchFromUrl(healedFeed.rssUrl, feed.name, limit)
                if (retry.isSuccess) {
                    retry.getOrNull()?.let { eps ->
                        synchronized(episodeCache) { episodeCache[cacheKey] = eps }
                    }
                    return@withContext retry
                }
            }
        }

        if (errMsg == "TIMEOUT") {
            return@withContext Result.failure(
                IllegalStateException("连接超时 · 可切换直连源，或在设置填中转地址")
            )
        }

        firstAttempt
    }

    private fun resolveAudioUrl(url: String, proxyBase: String): String {
        val cleanUrl = RssXmlParser.unwrapTrackingRedirect(url)
        val isDomesticAudio = cleanUrl.contains(".cgtn.com", true) ||
            cleanUrl.contains(".meldingcloud.com", true)
        return if (!isDomesticAudio && proxyBase.isNotBlank()) {
            rewriteWithProxy(cleanUrl, proxyBase)
        } else {
            cleanUrl
        }
    }

    /**
     * 增量流式下载：每写入约 64 KB 回调一次 (已写字节, 总字节)，供 UI 显示百分比圆环进度。
     */
    suspend fun streamDownloadIncremental(
        url: String,
        destFile: File,
        proxyBase: String = "",
        onProgress: (writtenBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            destFile.parentFile?.mkdirs()
            val finalUrl = resolveAudioUrl(url, proxyBase)
            val req = Request.Builder()
                .url(finalUrl)
                .addHeader("User-Agent", "EchoFlow/2.1 (Android)")
                .get()
                .build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("下载失败（HTTP ${resp.code}）"))
                }
                val body = resp.body ?: return@withContext Result.failure(IllegalStateException("空响应"))
                val totalLen = body.contentLength()
                val buf = ByteArray(16 * 1024)
                var written = 0L
                var lastNotify = 0L
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            written += read
                            if (written - lastNotify >= 64 * 1024L) {
                                output.flush()
                                lastNotify = written
                                onProgress(written, totalLen)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(written, if (totalLen > 0) totalLen else written)
            }
            Result.success(destFile)
        } catch (e: Exception) {
            if (destFile.length() < 64 * 1024L) destFile.delete()
            Result.failure(IllegalStateException("缓存失败：${e.message ?: "网络异常"}"))
        }
    }

    suspend fun downloadAudio(
        url: String,
        destFile: File,
        proxyBase: String = "",
        onProgress: (writtenBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = streamDownloadIncremental(url, destFile, proxyBase, onProgress)
}
