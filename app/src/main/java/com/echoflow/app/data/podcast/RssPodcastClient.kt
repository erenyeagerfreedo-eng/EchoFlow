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
    DAILY("daily", "日常", "生活高频口语"),
    NEWS("news", "新闻", "国际短讯 · 咬字清晰"),
    TALK("talk", "脱口秀", "喜剧接梗 · 地道连读"),
    TECH("tech", "科技职场", "AI · 硅谷 · 效率"),
    STORIES("stories", "故事科普", "TED · 人文 · 冷知识")
}

data class PodcastFeed(
    val id: String,
    val name: String,
    val level: String,
    val accent: String,
    val rssUrl: String,
    val category: PodcastCategory = PodcastCategory.DAILY,
    val artworkUrl: String = ""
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

    fun parseEpisodes(xml: String, feedName: String, limit: Int = 12): List<RssEpisode> {
        return itemRegex.findAll(xml).take(limit).mapNotNull { match ->
            val block = match.groupValues[1]
            val audioUrl = enclosureRegex.find(block)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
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
                    artworkUrl = artwork
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

object RssPodcastClient {
    val curatedFeeds = listOf(
        // ── 日常 (Daily) ──
        PodcastFeed("all_ears", "All Ears English", "中级日常", "美音", "https://feeds.megaphone.fm/allearsenglish", PodcastCategory.DAILY),
        PodcastFeed("culips", "Culips Everyday English", "生活口语", "美音", "https://feeds.buzzsprout.com/1950705.rss", PodcastCategory.DAILY),
        PodcastFeed("espresso", "Espresso English", "短平快口语", "美音", "https://feeds.libsyn.com/61922/rss", PodcastCategory.DAILY),

        // ── 新闻 (News) ──
        PodcastFeed("bbc_6min", "BBC 6 Minute English", "过渡精听", "英音", "https://feeds.bbci.co.uk/learningenglish/english/features/6-minute-english/rss", PodcastCategory.NEWS),
        PodcastFeed("npr_upfirst", "NPR Up First", "晨间短讯", "美音", "https://feeds.npr.org/510318/podcast.xml", PodcastCategory.NEWS),
        PodcastFeed("cnn_5things", "CNN 5 Things", "5 分钟时事", "美音", "https://feeds.megaphone.fm/WMHY3977328265", PodcastCategory.NEWS),

        // ── 脱口秀 (Talk Show) ──
        PodcastFeed("lukes", "Luke's English", "英伦脱口秀", "英音", "https://feeds.acast.com/public/shows/62b0ada25c7ea10012f541cb", PodcastCategory.TALK),
        PodcastFeed("fish", "No Such Thing As A Fish", "冷幽默接梗", "英音", "https://audioboom.com/channels/2399216.rss", PodcastCategory.TALK),
        PodcastFeed("conan", "Conan Needs A Friend", "美式名人脱口秀", "美音", "https://feeds.simplecast.com/dHoohVNH", PodcastCategory.TALK),

        // ── 科技职场 (Tech & Work) ──
        PodcastFeed("hard_fork", "Hard Fork", "AI 与硅谷", "美音", "https://feeds.simplecast.com/l2i9YnTd", PodcastCategory.TECH),
        PodcastFeed("waveform", "Waveform (MKBHD)", "数码科技", "美音", "https://feeds.megaphone.fm/STU4418364045", PodcastCategory.TECH),
        PodcastFeed("hbr_ideacast", "HBR IdeaCast", "职场管理", "美音", "https://feeds.harvardbusiness.org/harvardbusiness/ideacast", PodcastCategory.TECH),

        // ── 故事科普 (Stories & Ideas) ──
        PodcastFeed("ted_daily", "TED Talks Daily", "进阶演讲", "多元", "https://feeds.acast.com/public/shows/67587e77c705e441797aff96", PodcastCategory.STORIES),
        PodcastFeed("sysk", "Stuff You Should Know", "万物科普", "美音", "https://www.omnycontent.com/d/playlist/e73c998e-6e60-432f-8610-ae210140c5b1/a91018a4-ea4f-4130-bf55-ae270180c327/44710ecc-10bb-48d1-93c7-ae270180c33e/podcast.rss", PodcastCategory.STORIES),
        PodcastFeed("99pi", "99% Invisible", "设计与人文", "美音", "https://feeds.simplecast.com/BqbsxVfO", PodcastCategory.STORIES)
    )

    fun feedsForCategory(category: PodcastCategory): List<PodcastFeed> =
        curatedFeeds.filter { it.category == category }

    private val episodeCache = object : LinkedHashMap<String, List<RssEpisode>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RssEpisode>>?): Boolean = size > 12
    }
    private val artworkCache = ConcurrentHashMap<String, String>()

    fun cachedArtwork(feedName: String): String = artworkCache[feedName].orEmpty()

    suspend fun lookupArtworkUrl(feedName: String): String = withContext(Dispatchers.IO) {
        artworkCache[feedName]?.let { return@withContext it }
        val found = searchApplePodcasts(feedName, limit = 1).getOrNull()?.firstOrNull()?.artworkUrl.orEmpty()
        val hiRes = if (found.contains("100x100")) found.replace("100x100", "600x600") else found
        if (hiRes.startsWith("http")) {
            artworkCache[feedName] = hiRes
        }
        hiRes
    }

    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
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

    /**
     * Reads only the leading prefix of a podcast RSS XML stream (max 220 KB or targetItems + 1 closing </item> tags),
     * preventing multi-megabyte full-archive downloads from hanging on mobile networks.
     */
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
                    .addHeader("User-Agent", "EchoFlow/1.4 (Android)")
                    .get()
                    .build()
                searchClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("全球播客检索失败（HTTP ${resp.code}）"))
                    }
                    val body = resp.body?.string().orEmpty()
                    Result.success(ApplePodcastSearchParser.parseResults(body))
                }
            } catch (e: SocketTimeoutException) {
                Result.failure(IllegalStateException("检索海外播客库超时，请检查网络或代理"))
            } catch (e: Exception) {
                Result.failure(IllegalStateException("检索网络不可用：${e.message ?: "请检查网络"}"))
            }
        }

    private suspend fun fetchFromUrl(url: String, feedName: String, limit: Int): Result<List<RssEpisode>> =
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .addHeader("User-Agent", "EchoFlow/1.4 (Android)")
                    .addHeader("Accept", "application/rss+xml, application/xml, text/xml;q=0.9, */*;q=0.8")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("订阅源返回 HTTP ${resp.code}"))
                    }
                    val body = resp.body ?: return@withContext Result.failure(IllegalStateException("订阅源返回空内容"))
                    val maxBytes = if (limit > 12) 600 * 1024 else 240 * 1024
                    val xmlPrefix = readBoundedRssPrefix(body.byteStream(), maxBytes = maxBytes, targetItems = limit)
                    val eps = RssXmlParser.parseEpisodes(xmlPrefix, feedName, limit)
                    if (eps.isEmpty()) Result.failure(IllegalStateException("未解析到音频单集"))
                    else Result.success(eps)
                }
            } catch (_: SocketTimeoutException) {
                Result.failure(IllegalStateException("TIMEOUT"))
            } catch (e: java.io.InterruptedIOException) {
                Result.failure(IllegalStateException("TIMEOUT"))
            } catch (e: Exception) {
                Result.failure(IllegalStateException("订阅拉取失败：${e.message ?: "请检查网络"}"))
            }
        }

    suspend fun fetchEpisodes(feed: PodcastFeed, limit: Int = 10, forceRefresh: Boolean = false): Result<List<RssEpisode>> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                synchronized(episodeCache) { episodeCache[feed.rssUrl] }?.takeIf { it.size >= limit }?.let {
                    return@withContext Result.success(it.take(limit))
                }
            }

            val firstAttempt = fetchFromUrl(feed.rssUrl, feed.name, limit)
            if (firstAttempt.isSuccess) {
                firstAttempt.getOrNull()?.let { eps ->
                    synchronized(episodeCache) { episodeCache[feed.rssUrl] = eps }
                }
                return@withContext firstAttempt
            }

            val errMsg = firstAttempt.exceptionOrNull()?.message.orEmpty()

            // Self-heal migrated or slow RSS URL via fast Apple Podcasts CDN lookup (even on timeout)
            val healedFeed = searchApplePodcasts(feed.name, limit = 1).getOrNull()?.firstOrNull()
            if (healedFeed != null && healedFeed.rssUrl != feed.rssUrl) {
                val retry = fetchFromUrl(healedFeed.rssUrl, feed.name, limit)
                if (retry.isSuccess) {
                    retry.getOrNull()?.let { eps ->
                        synchronized(episodeCache) { episodeCache[feed.rssUrl] = eps }
                    }
                    return@withContext retry
                }
            }

            if (errMsg == "TIMEOUT") {
                return@withContext Result.failure(
                    IllegalStateException("连接海外源超时 · 可开代理后点右侧云朵缓存，或改用 AI 生成同题材")
                )
            }

            firstAttempt
        }

    suspend fun downloadAudio(url: String, destFile: File): Result<File> = withContext(Dispatchers.IO) {
        try {
            destFile.parentFile?.mkdirs()
            val req = Request.Builder()
                .url(url)
                .addHeader("User-Agent", "EchoFlow/1.2 Android")
                .get()
                .build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("下载失败（HTTP ${resp.code}）"))
                }
                val body = resp.body ?: return@withContext Result.failure(IllegalStateException("空响应"))
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
            }
            Result.success(destFile)
        } catch (e: Exception) {
            destFile.delete()
            Result.failure(IllegalStateException("缓存失败：${e.message}"))
        }
    }
}
