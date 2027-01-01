package com.echoflow.app.data.remote

import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.local.ApiUsageEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.time.YearMonth
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class WordToken(
    val beginMs: Long,
    val endMs: Long,
    val text: String,
    val punctuation: String
)

/**
 * 纯 Kotlin 的阿里云百炼 paraformer-v2 词级时间戳解析器（JVM 可直接单元测试）：
 * 严格沿着真实单词边界与句末标点切句，保护常见英文缩写，
 * 对无标点长难句在 ≥ 3.6s（或 ≥ 14 词）处优先在逗号/停顿 >= 220ms 处利落切分，绝不吞词或截半词。
 */
object ParaformerTranscriptParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val PROTECTED_ABBREVIATIONS = setOf(
        "mr.", "mrs.", "ms.", "dr.", "prof.", "sr.", "jr.", "st.", "vs.",
        "u.s.", "u.k.", "a.m.", "p.m.", "etc.", "e.g.", "i.e."
    )

    private fun isTerminalPunctuation(punct: String): Boolean {
        return punct.any { it == '.' || it == '?' || it == '!' || it == '。' || it == '？' || it == '！' }
    }

    private fun isClausePunctuation(punct: String): Boolean {
        return punct.any { it == ',' || it == ';' || it == ':' || it == '—' || it == '，' || it == '；' || it == '：' }
    }

    private fun isProtectedAbbrev(tokenText: String, punct: String): Boolean {
        if (!punct.contains('.')) return false
        val combined = (tokenText.trim() + punct.trim()).lowercase()
        return combined in PROTECTED_ABBREVIATIONS
    }

    private fun formatWordSequence(tokens: List<WordToken>): String {
        val sb = StringBuilder()
        for (tok in tokens) {
            val w = tok.text.trim()
            val p = tok.punctuation.trim()
            if (w.isEmpty() && p.isEmpty()) continue
            if (sb.isNotEmpty() && w.isNotEmpty()) {
                val prev = sb.last()
                if (prev != '"' && prev != '(' && prev != '“' && prev != '‘') {
                    sb.append(' ')
                }
            }
            sb.append(w)
            sb.append(p)
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun countWords(text: String): Int =
        text.split(Regex("\\s+")).count { it.isNotBlank() }

    fun parseTranscriptionJson(rawJson: String): List<TranscriptSegment> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val transcripts = root["transcripts"]?.jsonArray ?: return emptyList()
        if (transcripts.isEmpty()) return emptyList()
        val sentences = transcripts.first().jsonObject["sentences"]?.jsonArray ?: return emptyList()

        val rawSegments = mutableListOf<TranscriptSegment>()
        for (elem in sentences) {
            val sObj = runCatching { elem.jsonObject }.getOrNull() ?: continue
            val sentBegin = sObj["begin_time"]?.jsonPrimitive?.longOrNull ?: 0L
            val sentEnd = sObj["end_time"]?.jsonPrimitive?.longOrNull ?: (sentBegin + 1_200L)
            val sentText = sObj["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val wordsArr = sObj["words"]?.jsonArray

            if (wordsArr == null || wordsArr.isEmpty()) {
                if (sentText.isNotEmpty()) {
                    rawSegments.add(
                        TranscriptSegment(
                            startMs = sentBegin.coerceAtLeast(0L),
                            endMs = maxOf(sentEnd, sentBegin + 300L),
                            en = sentText,
                            zh = ""
                        )
                    )
                }
                continue
            }

            val tokens = wordsArr.mapNotNull { wElem ->
                val wObj = runCatching { wElem.jsonObject }.getOrNull() ?: return@mapNotNull null
                val begin = wObj["begin_time"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val end = wObj["end_time"]?.jsonPrimitive?.longOrNull ?: begin
                val text = wObj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val punct = wObj["punctuation"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (text.isBlank() && punct.isBlank()) null
                else WordToken(beginMs = begin, endMs = maxOf(end, begin), text = text, punctuation = punct)
            }

            if (tokens.isEmpty()) {
                if (sentText.isNotEmpty()) {
                    rawSegments.add(TranscriptSegment(startMs = sentBegin, endMs = maxOf(sentEnd, sentBegin + 300L), en = sentText, zh = ""))
                }
                continue
            }

            val cur = mutableListOf<WordToken>()
            for (i in tokens.indices) {
                val tok = tokens[i]
                cur.add(tok)
                val segStart = cur.first().beginMs
                val segEnd = tok.endMs
                val segDur = segEnd - segStart
                val nextTok = tokens.getOrNull(i + 1)
                val gapToNext = if (nextTok != null) (nextTok.beginMs - segEnd).coerceAtLeast(0L) else Long.MAX_VALUE

                val isTerm = isTerminalPunctuation(tok.punctuation) && !isProtectedAbbrev(tok.text, tok.punctuation)
                val isRunOnClauseCut = (segDur >= 3_600L || cur.size >= 14) &&
                    (isClausePunctuation(tok.punctuation) || gapToNext >= 220L)
                val isHardCap = segDur >= 5_500L
                val isLast = i == tokens.lastIndex

                if (isTerm || isRunOnClauseCut || isHardCap || isLast) {
                    val enText = formatWordSequence(cur)
                    if (enText.isNotEmpty()) {
                        rawSegments.add(
                            TranscriptSegment(
                                startMs = segStart.coerceAtLeast(0L),
                                endMs = maxOf(segEnd, segStart + 250L),
                                en = enText,
                                zh = ""
                            )
                        )
                    }
                    cur.clear()
                }
            }
        }

        if (rawSegments.isEmpty()) return emptyList()

        // 后处理 1：合并 1~2 词的孤立碎句（仅在间隔 <= 900ms 且合并后 <= 4.8s 时合并）
        val merged = mutableListOf<TranscriptSegment>()
        for (seg in rawSegments) {
            val prev = merged.lastOrNull()
            if (prev == null) {
                merged.add(seg)
                continue
            }
            val prevWords = countWords(prev.en)
            val curWords = countWords(seg.en)
            val gap = (seg.startMs - prev.endMs).coerceAtLeast(0L)
            val mergedDur = maxOf(prev.endMs, seg.endMs) - prev.startMs
            if ((prevWords <= 2 || curWords <= 2) && gap <= 900L && mergedDur <= 4_800L) {
                merged[merged.lastIndex] = prev.copy(
                    endMs = maxOf(prev.endMs, seg.endMs),
                    en = "${prev.en} ${seg.en}".replace(Regex("\\s+"), " ").trim()
                )
            } else {
                merged.add(seg)
            }
        }

        // 后处理 2：边界精调，把相邻句的停顿点落在两词之间的正中静音隙
        for (i in 0 until merged.lastIndex) {
            val cur = merged[i]
            val next = merged[i + 1]
            if (cur.endMs > next.startMs) {
                val mid = (cur.endMs + next.startMs) / 2L
                merged[i] = cur.copy(endMs = maxOf(mid, cur.startMs + 200L))
                merged[i + 1] = next.copy(startMs = minOf(mid, next.endMs - 200L).coerceAtLeast(0L))
            } else {
                val gap = next.startMs - cur.endMs
                if (gap in 1L..240L) {
                    val mid = cur.endMs + gap / 2L
                    merged[i] = cur.copy(endMs = mid)
                }
            }
        }
        return merged
    }
}

/**
 * 阿里云百炼 DashScope paraformer-v2 异步录音文件识别客户端：
 * - 支持国内直连播客 URL 直接提交，本地 MP3 / 海外播客自动走临时 OSS 策略上传
 * - 返回精准到每个单词毫秒级的断句时间轴（15 分钟播客约 ¥0.07）
 */
object DashScopeAsrClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun isAvailable(settings: AppSettings): Boolean {
        return settings.apiKey.isNotBlank() && settings.baseUrl.contains("dashscope", ignoreCase = true)
    }

    private fun hostFor(settings: AppSettings): String {
        return if (settings.baseUrl.contains("dashscope-intl", ignoreCase = true)) {
            "https://dashscope-intl.aliyuncs.com"
        } else {
            "https://dashscope.aliyuncs.com"
        }
    }

    private fun isDirectDomesticUrl(url: String?): Boolean {
        if (url.isNullOrBlank() || !url.startsWith("http")) return false
        val lower = url.lowercase()
        return lower.contains(".cgtn.com") ||
            lower.contains(".meldingcloud.com") ||
            lower.contains(".ximalaya.com") ||
            lower.contains(".qingting.fm")
    }

    private fun uploadLocalAudioForPolicy(host: String, apiKey: String, audioFile: File): Result<String> {
        return runCatching {
            val policyReq = Request.Builder()
                .url("$host/api/v1/uploads?action=getPolicy&model=paraformer-v2")
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .get()
                .build()

            val policyData = httpClient.newCall(policyReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("获取上传凭证失败（HTTP ${resp.code}）")
                }
                val root = json.parseToJsonElement(body).jsonObject
                root["data"]?.jsonObject ?: throw IllegalStateException("上传凭证返回格式异常")
            }

            val uploadHost = policyData["upload_host"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val uploadDir = policyData["upload_dir"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val accessKeyId = policyData["oss_access_key_id"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val policy = policyData["policy"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val signature = policyData["signature"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val acl = policyData["x_oss_object_acl"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "private" }
            val forbidOverwrite = policyData["x_oss_forbid_overwrite"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "true" }

            if (uploadHost.isBlank() || accessKeyId.isBlank() || policy.isBlank() || signature.isBlank()) {
                throw IllegalStateException("上传凭证缺少关键字段")
            }

            val ext = audioFile.extension.lowercase().ifBlank { "mp3" }
            val key = "${uploadDir.trimEnd('/')}/echo_${System.currentTimeMillis()}.$ext"
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("OSSAccessKeyId", accessKeyId)
                .addFormDataPart("policy", policy)
                .addFormDataPart("signature", signature)
                .addFormDataPart("key", key)
                .addFormDataPart("x-oss-object-acl", acl)
                .addFormDataPart("x-oss-forbid-overwrite", forbidOverwrite)
                .addFormDataPart("success_action_status", "200")
                .addFormDataPart(
                    "file",
                    audioFile.name,
                    audioFile.asRequestBody("application/octet-stream".toMediaType())
                )
                .build()

            val uploadReq = Request.Builder()
                .url(uploadHost)
                .post(multipart)
                .build()

            httpClient.newCall(uploadReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("音频上传失败（HTTP ${resp.code}）")
                }
            }
            "oss://$key"
        }
    }

    suspend fun transcribeWithWordTimestamps(
        file: File,
        remoteUrl: String?,
        settings: AppSettings,
        dao: EchoDao?,
        onProgress: (Int, String) -> Unit
    ): Result<List<TranscriptSegment>> = withContext(Dispatchers.IO) {
        val apiKey = settings.apiKey.trim()
        if (apiKey.isBlank() || !isAvailable(settings)) {
            return@withContext Result.failure(IllegalStateException("未配置阿里云百炼 Key"))
        }
        val host = hostFor(settings)

        // 1. 决定音频 URL：国内直连源直接引用，其余（本地/海外）走临时 OSS 上传
        val audioUrl = if (isDirectDomesticUrl(remoteUrl)) {
            remoteUrl!!.trim()
        } else {
            onProgress(6, "上传音频至云端精准断句…")
            val uploadRes = uploadLocalAudioForPolicy(host, apiKey, file)
            uploadRes.getOrElse { err ->
                if (!remoteUrl.isNullOrBlank() && remoteUrl.startsWith("http")) {
                    remoteUrl.trim()
                } else {
                    return@withContext Result.failure(err)
                }
            }
        }

        // 2. 提交 paraformer-v2 异步转写任务
        val submitBody = buildJsonObject {
            put("model", "paraformer-v2")
            put("input", buildJsonObject {
                put("file_urls", buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive(audioUrl))
                })
            })
            put("parameters", buildJsonObject {
                put("language_hints", buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("en"))
                })
                put("timestamp_alignment_enabled", true)
            })
        }.toString()

        val submitReqBuilder = Request.Builder()
            .url("$host/api/v1/services/audio/asr/transcription")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("X-DashScope-Async", "enable")
            .post(submitBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (audioUrl.startsWith("oss://")) {
            submitReqBuilder.header("X-DashScope-OssResourceResolve", "enable")
        }

        val taskId = runCatching {
            httpClient.newCall(submitReqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("提交云端断句失败（HTTP ${resp.code}）")
                }
                val root = json.parseToJsonElement(body).jsonObject
                root["output"]?.jsonObject?.get("task_id")?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            }
        }.getOrElse { return@withContext Result.failure(it) }

        if (taskId.isBlank()) {
            return@withContext Result.failure(IllegalStateException("云端未返回 task_id"))
        }

        // 3. 轮询任务完成（最长 180s）
        onProgress(16, "云端单词级精准断句中…")
        var transcriptionUrl: String? = null
        var durationSec = 0L
        var lastStatus = "PENDING"
        for (attempt in 1..150) {
            delay(1_200L)
            val pct = (16 + attempt * 40 / 35).coerceIn(16, 56)
            if (attempt % 2 == 0) {
                onProgress(pct, "云端单词级精准断句中… $pct%")
            }
            val pollReq = Request.Builder()
                .url("$host/api/v1/tasks/$taskId")
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
            val pollRes = runCatching {
                httpClient.newCall(pollReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("查询云端断句状态失败（HTTP ${resp.code}）")
                    }
                    json.parseToJsonElement(body).jsonObject
                }
            }.getOrNull() ?: continue

            val output = pollRes["output"]?.jsonObject ?: continue
            val status = output["task_status"]?.jsonPrimitive?.contentOrNull.orEmpty().uppercase()
            lastStatus = status
            if (status == "SUCCEEDED") {
                val firstResult = output["results"]?.jsonArray?.firstOrNull()?.jsonObject
                val subStatus = firstResult?.get("subtask_status")?.jsonPrimitive?.contentOrNull.orEmpty().uppercase()
                if (subStatus == "FAILED") {
                    val subMsg = firstResult?.get("message")?.jsonPrimitive?.contentOrNull.orEmpty()
                    return@withContext Result.failure(IllegalStateException("云端识别失败：${subMsg.ifBlank { "音频无法解析" }}"))
                }
                transcriptionUrl = firstResult?.get("transcription_url")?.jsonPrimitive?.contentOrNull?.trim()
                durationSec = pollRes["usage"]?.jsonObject?.get("duration")?.jsonPrimitive?.longOrNull ?: 0L
                break
            } else if (status == "FAILED" || status == "CANCELED" || status == "UNKNOWN") {
                val msg = output["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                return@withContext Result.failure(IllegalStateException("云端断句失败（$status）：${msg.ifBlank { "请稍后重试" }}"))
            }
        }

        val resultUrl = transcriptionUrl
            ?: return@withContext Result.failure(IllegalStateException("云端断句超时（状态 $lastStatus）"))

        // 4. 记录 API 用量（paraformer-v2 约 ¥0.00008/秒 = 0.008 分/秒）
        if (dao != null && durationSec > 0L) {
            runCatching {
                val estFen = (durationSec * 0.008).roundToInt().coerceAtLeast(1)
                dao.insertUsage(
                    ApiUsageEntity(
                        monthKey = YearMonth.now().toString(),
                        modelName = "paraformer-v2",
                        callType = "CLOUD_ASR",
                        inputTokens = durationSec.toInt(),
                        outputTokens = 0,
                        estimatedFen = estFen
                    )
                )
            }
        }

        // 5. 下载并解析词级时间戳 JSON
        val resultJson = runCatching {
            val dlReq = Request.Builder().url(resultUrl).get().build()
            httpClient.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("下载识别结果失败（HTTP ${resp.code}）")
                }
                resp.body?.string().orEmpty()
            }
        }.getOrElse { return@withContext Result.failure(it) }

        val segments = ParaformerTranscriptParser.parseTranscriptionJson(resultJson)
        if (segments.isEmpty()) {
            Result.failure(IllegalStateException("云端未识别出清晰英文语音"))
        } else {
            onProgress(60, "云端精准断句完成（共 ${segments.size} 句）")
            Result.success(segments)
        }
    }
}
