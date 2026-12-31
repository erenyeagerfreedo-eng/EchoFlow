package com.echoflow.app.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.echoflow.app.BuildConfig
import com.echoflow.app.data.audio.OfflineModelManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionName: String,
    val versionCode: Int = 0,
    val title: String = "",
    val notes: String = "",
    val apkUrl: String,
    val sizeBytes: Long = 0L,
    val mirrorPrefixes: List<String> = emptyList(),
    val modelMirrors: List<String> = emptyList(),
    val publishedAt: String = ""
)

enum class InstallOutcome {
    LAUNCHED,
    NEED_UNKNOWN_SOURCES_PERMISSION,
    FAILED
}

object VersionComparator {
    fun normalize(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V").trim()
    }

    private fun parseNumericSegments(raw: String): List<Int> {
        val core = normalize(raw).substringBefore('-').substringBefore('+').trim()
        if (core.isEmpty()) return emptyList()
        return core.split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
    }

    fun compare(a: String, b: String): Int {
        val segA = parseNumericSegments(a)
        val segB = parseNumericSegments(b)
        val maxLen = maxOf(segA.size, segB.size)
        for (i in 0 until maxLen) {
            val va = segA.getOrElse(i) { 0 }
            val vb = segB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun isNewer(
        remoteVersion: String,
        currentVersion: String,
        remoteCode: Int = 0,
        currentCode: Int = 0
    ): Boolean {
        val cmp = compare(remoteVersion, currentVersion)
        if (cmp != 0) return cmp > 0
        return remoteCode > 0 && currentCode > 0 && remoteCode > currentCode
    }
}

object AppUpdateManager {
    const val REPO_OWNER = "erenyeagerfreedo-eng"
    const val REPO_NAME = "EchoFlow"
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val STALE_APK_MAX_AGE_MS = 3L * 24L * 60L * 60L * 1000L
    private const val MIN_VALID_APK_BYTES = 10L * 1024L * 1024L

    val DEFAULT_MIRRORS = listOf(
        "https://gh.catmak.name/",
        "https://ghproxy.net/"
    )

    val REALTIME_MANIFEST_URLS = listOf(
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/latest.json",
        "https://ghproxy.net/https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/latest.json",
        "https://gh.catmak.name/https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/latest.json"
    )

    val FALLBACK_CDN_URLS = listOf(
        "https://cdn.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@main/latest.json",
        "https://gcore.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@main/latest.json",
        "https://fastly.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@main/latest.json"
    )

    val MANIFEST_URLS = REALTIME_MANIFEST_URLS + FALLBACK_CDN_URLS

    const val GITHUB_RELEASE_API =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val metaClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun parseLatestJson(raw: String): UpdateInfo? {
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val versionName = VersionComparator.normalize(obj.string("versionName").orEmpty())
            val apkUrl = obj.string("apkUrl").orEmpty().trim()
            if (versionName.isBlank() || apkUrl.isBlank()) return@runCatching null
            val mirrors = obj["mirrorPrefixes"]
                ?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                ?.filter { it.startsWith("http://") || it.startsWith("https://") }
                ?: emptyList()
            val modelMirrors = obj["modelMirrors"]
                ?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                ?.filter { it.startsWith("http://") || it.startsWith("https://") }
                ?.takeIf { it.isNotEmpty() }
                ?: mirrors
            UpdateInfo(
                versionName = versionName,
                versionCode = obj["versionCode"]?.jsonPrimitive?.intOrNull ?: 0,
                title = obj.string("title").orEmpty().trim(),
                notes = obj.string("notes").orEmpty().trim(),
                apkUrl = apkUrl,
                sizeBytes = obj["sizeBytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                mirrorPrefixes = mirrors,
                modelMirrors = modelMirrors,
                publishedAt = obj.string("publishedAt").orEmpty().trim()
            )
        }.getOrNull()
    }

    fun parseGithubReleaseJson(raw: String): UpdateInfo? {
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val tag = VersionComparator.normalize(obj.string("tag_name").orEmpty())
            if (tag.isBlank()) return@runCatching null
            val assets = obj["assets"]?.jsonArray ?: return@runCatching null
            val apkAsset = assets
                .mapNotNull { it as? JsonObject }
                .firstOrNull { asset ->
                    val name = asset.string("name").orEmpty()
                    name.endsWith(".apk", ignoreCase = true)
                } ?: return@runCatching null
            val apkUrl = apkAsset.string("browser_download_url").orEmpty().trim()
            if (apkUrl.isBlank()) return@runCatching null
            UpdateInfo(
                versionName = tag,
                versionCode = 0,
                title = obj.string("name").orEmpty().trim(),
                notes = obj.string("body").orEmpty().trim(),
                apkUrl = apkUrl,
                sizeBytes = apkAsset["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                mirrorPrefixes = DEFAULT_MIRRORS,
                modelMirrors = DEFAULT_MIRRORS,
                publishedAt = obj.string("published_at").orEmpty().trim()
            )
        }.getOrNull()
    }

    fun buildDownloadCandidates(info: UpdateInfo): List<String> {
        return buildMirrorCandidates(info.apkUrl, info.mirrorPrefixes)
    }

    fun buildMirrorCandidates(directUrl: String, mirrorPrefixes: List<String>): List<String> {
        val cleanUrl = directUrl.trim()
        if (cleanUrl.isBlank()) return emptyList()
        val result = LinkedHashSet<String>()
        for (rawPrefix in mirrorPrefixes) {
            val prefix = rawPrefix.trim().trimEnd('/')
            if (prefix.startsWith("http://") || prefix.startsWith("https://")) {
                result.add("$prefix/$cleanUrl")
            }
        }
        result.add(cleanUrl)
        return result.toList()
    }

    fun sourceLabelFor(url: String, directUrl: String): String {
        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
        if (url == directUrl.trim() || host.equals("github.com", ignoreCase = true)) {
            return "GitHub 直连"
        }
        return if (host.isNotBlank()) "镜像 $host" else "备用节点"
    }

    suspend fun fetchLatestMirrors(): List<String> = withContext(Dispatchers.IO) {
        for (manifestUrl in MANIFEST_URLS) {
            val text = fetchText("$manifestUrl?t=${System.currentTimeMillis() / 300_000L}").getOrNull() ?: continue
            val parsed = parseLatestJson(text) ?: continue
            val list = parsed.modelMirrors.ifEmpty { parsed.mirrorPrefixes }
            if (list.isNotEmpty()) return@withContext list
        }
        DEFAULT_MIRRORS
    }

    /** 从多个源返回的结果中挑选版本号（及 versionCode）最高者，防止旧代理缓存掩盖新版 */
    fun selectNewest(candidates: List<UpdateInfo>): UpdateInfo? {
        var best: UpdateInfo? = null
        for (candidate in candidates) {
            val cur = best
            if (cur == null || VersionComparator.isNewer(candidate.versionName, cur.versionName, candidate.versionCode, cur.versionCode)) {
                best = candidate
            }
        }
        return best
    }

    suspend fun checkForUpdate(
        currentVersionName: String,
        currentVersionCode: Int
    ): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        val bust = System.currentTimeMillis()

        // 1. 并发查询全部实时源，取版本号最高者（彻底消除单代理 4h 缓存误报“已是最新版”）
        val realtimeResults = coroutineScope {
            REALTIME_MANIFEST_URLS.map { manifestUrl ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(5_500L) {
                        fetchText("$manifestUrl?t=$bust")
                    }
                }
            }.awaitAll()
        }
        val realtimeInfos = mutableListOf<UpdateInfo>()
        for (res in realtimeResults) {
            if (res == null) {
                if (lastError == null) lastError = IOException("实时源请求超时")
                continue
            }
            res.onSuccess { raw -> parseLatestJson(raw)?.let(realtimeInfos::add) }
                .onFailure { lastError = it }
        }
        var best = selectNewest(realtimeInfos)

        // 2. 实时源全部不可达时，并发查询兜底 CDN 与 GitHub API 并取版本号最高者
        if (best == null) {
            val fallbackResults = coroutineScope {
                val cdnJobs = FALLBACK_CDN_URLS.map { manifestUrl ->
                    async(Dispatchers.IO) {
                        withTimeoutOrNull(6_000L) {
                            fetchText("$manifestUrl?t=$bust").mapCatching { parseLatestJson(it) }
                        }
                    }
                }
                val apiJob = async(Dispatchers.IO) {
                    withTimeoutOrNull(6_000L) {
                        fetchText(GITHUB_RELEASE_API, githubApi = true).mapCatching { parseGithubReleaseJson(it) }
                    }
                }
                (cdnJobs + apiJob).awaitAll()
            }
            val fallbackInfos = mutableListOf<UpdateInfo>()
            for (res in fallbackResults) {
                if (res == null) {
                    if (lastError == null) lastError = IOException("兜底源请求超时")
                    continue
                }
                res.onSuccess { parsed -> if (parsed != null) fallbackInfos.add(parsed) }
                    .onFailure { lastError = it }
            }
            best = selectNewest(fallbackInfos)
        }

        val info = best ?: return@withContext Result.failure(
            lastError ?: IOException("暂无法获取更新信息")
        )
        if (VersionComparator.isNewer(info.versionName, currentVersionName, info.versionCode, currentVersionCode)) {
            Result.success(info)
        } else {
            Result.success(null)
        }
    }

    private fun fetchText(url: String, githubApi: Boolean = false): Result<String> {
        return runCatching {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", "EchoFlow-Updater/2.2")
                .header("Cache-Control", "no-cache")
            if (githubApi) {
                builder.header("Accept", "application/vnd.github+json")
            }
            metaClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}")
                }
                val text = resp.body?.string().orEmpty()
                if (text.isBlank()) throw IOException("Empty response")
                text
            }
        }
    }

    fun getUpdateDir(context: Context): File {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun targetApkFile(context: Context, versionName: String): File {
        val safeVer = VersionComparator.normalize(versionName).replace(Regex("[^0-9A-Za-z._-]"), "_")
        return File(getUpdateDir(context), "EchoFlow-$safeVer.apk")
    }

    private fun hasZipMagic(file: File): Boolean {
        if (!file.exists() || file.length() < 2L) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val head = ByteArray(2)
                fis.read(head) == 2 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte()
            }
        }.getOrDefault(false)
    }

    private fun isValidFile(file: File, expectedSize: Long, minBytes: Long, verifyZipMagic: Boolean): Boolean {
        if (!file.exists() || !file.isFile) return false
        val len = file.length()
        if (expectedSize > 0L) {
            if (len != expectedSize) return false
        } else if (len < minBytes) {
            return false
        }
        return !verifyZipMagic || hasZipMagic(file)
    }

    /**
     * 通用 HTTP Range 断点续传下载器（APK 更新 & 离线模型包共用）：
     * - 遇到网络波动时保留有效 `.part`，下次点击重试直接从断点续传
     * - 仅在用户主动取消或文件头损坏时清理 `.part`
     */
    suspend fun downloadFileWithResume(
        candidates: List<String>,
        directUrlForLabel: String,
        targetFile: File,
        expectedSizeBytes: Long,
        minValidBytes: Long = MIN_VALID_APK_BYTES,
        verifyZipMagic: Boolean = true,
        onProgress: (pct: Int, writtenBytes: Long, totalBytes: Long, sourceLabel: String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (isValidFile(targetFile, expectedSizeBytes, minValidBytes, verifyZipMagic)) {
            onProgress(100, targetFile.length(), targetFile.length(), "已缓存")
            return@withContext Result.success(targetFile)
        }
        if (candidates.isEmpty()) {
            return@withContext Result.failure(IOException("缺少下载地址"))
        }

        targetFile.parentFile?.mkdirs()
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        if (partFile.exists() && verifyZipMagic && !hasZipMagic(partFile)) {
            partFile.delete()
        }
        if (expectedSizeBytes > 0L && partFile.exists() && partFile.length() > expectedSizeBytes) {
            partFile.delete()
        }

        var lastError: Throwable? = null

        for (candidate in candidates) {
            currentCoroutineContext().ensureActive()
            val label = sourceLabelFor(candidate, directUrlForLabel)
            try {
                val existingBytes = if (partFile.exists() &&
                    (expectedSizeBytes <= 0L || partFile.length() < expectedSizeBytes)
                ) {
                    partFile.length()
                } else 0L

                val startPct = if (expectedSizeBytes > 0L && existingBytes > 0L) {
                    ((existingBytes * 100L) / expectedSizeBytes).toInt().coerceIn(0, 99)
                } else 0
                onProgress(
                    startPct,
                    existingBytes,
                    expectedSizeBytes,
                    if (existingBytes > 0L) "续传 · $label" else label
                )

                val reqBuilder = Request.Builder()
                    .url(candidate)
                    .header("User-Agent", "EchoFlow-Updater/2.2")
                    .header("Accept", "application/vnd.android.package-archive,application/zip,application/octet-stream,*/*")
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                downloadClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code == 416) {
                        // Range 超出服务器文件长度，若已完整直接校验，否则重来
                        if (isValidFile(partFile, expectedSizeBytes, minValidBytes, verifyZipMagic)) {
                            promotePartFile(partFile, targetFile)
                            onProgress(100, targetFile.length(), targetFile.length(), label)
                            return@withContext Result.success(targetFile)
                        }
                        partFile.delete()
                        throw IOException("$label 断点偏移失效，将重试")
                    }
                    if (!resp.isSuccessful) throw IOException("$label HTTP ${resp.code}")
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("text/html")) {
                        throw IOException("$label 返回了网页而非文件")
                    }
                    val body = resp.body ?: throw IOException("$label 响应体为空")

                    val isResumed206 = resp.code == 206 && existingBytes > 0L
                    var written = if (isResumed206) existingBytes else 0L
                    val bodyLen = body.contentLength().takeIf { it > 0L } ?: 0L
                    val total = when {
                        isResumed206 && bodyLen > 0L -> existingBytes + bodyLen
                        bodyLen > 0L -> bodyLen
                        else -> expectedSizeBytes
                    }

                    val buf = ByteArray(64 * 1024)
                    var checkedMagic = isResumed206 && (!verifyZipMagic || hasZipMagic(partFile))
                    var lastReportMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, isResumed206).use { output ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read <= 0) break
                                if (!checkedMagic) {
                                    if (verifyZipMagic && (read < 2 || buf[0] != 0x50.toByte() || buf[1] != 0x4B.toByte())) {
                                        output.flush()
                                        partFile.delete()
                                        throw IOException("$label 文件头校验失败")
                                    }
                                    checkedMagic = true
                                }
                                output.write(buf, 0, read)
                                written += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 120L) {
                                    lastReportMs = now
                                    val pct = if (total > 0L) ((written * 100L) / total).toInt().coerceIn(0, 99) else 0
                                    onProgress(pct, written, total, if (isResumed206) "续传 · $label" else label)
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!isValidFile(partFile, expectedSizeBytes, minValidBytes, verifyZipMagic)) {
                        throw IOException("$label 下载不完整，重试将断点续传")
                    }
                    promotePartFile(partFile, targetFile)
                    onProgress(100, targetFile.length(), targetFile.length(), label)
                    return@withContext Result.success(targetFile)
                }
            } catch (ce: CancellationException) {
                // 用户主动取消：保留 `.part` 方便下次继续下载
                throw ce
            } catch (t: Throwable) {
                // 网络中断保留有效 `.part` 以便下一节点或下次重试断点续传
                if (partFile.exists() && verifyZipMagic && !hasZipMagic(partFile)) {
                    partFile.delete()
                }
                lastError = t
            }
        }

        Result.failure(lastError ?: IOException("所有下载节点均失败，重试可从断点继续"))
    }

    private fun promotePartFile(partFile: File, targetFile: File) {
        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }
    }

    suspend fun downloadUpdateApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (pct: Int, writtenBytes: Long, totalBytes: Long, sourceLabel: String) -> Unit
    ): Result<File> {
        val target = targetApkFile(context, info.versionName)
        val candidates = buildDownloadCandidates(info)
        return downloadFileWithResume(
            candidates = candidates,
            directUrlForLabel = info.apkUrl,
            targetFile = target,
            expectedSizeBytes = info.sizeBytes,
            minValidBytes = MIN_VALID_APK_BYTES,
            verifyZipMagic = true,
            onProgress = onProgress
        )
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun openUnknownSourcesSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }

    fun installApk(context: Context, apkFile: File): InstallOutcome {
        if (!apkFile.exists()) return InstallOutcome.FAILED
        if (!canRequestPackageInstalls(context)) {
            return InstallOutcome.NEED_UNKNOWN_SOURCES_PERMISSION
        }
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            InstallOutcome.LAUNCHED
        } catch (_: Throwable) {
            InstallOutcome.FAILED
        }
    }

    fun openInBrowser(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun cleanupOldApks(context: Context, currentVersionName: String) {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists() || !dir.isDirectory) return
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name
            val expired = now - file.lastModified() > STALE_APK_MAX_AGE_MS
            val versionMatch = Regex("^EchoFlow-(.+)\\.apk(?:\\.part)?$").find(name)?.groupValues?.getOrNull(1)
            val isAlreadyInstalled = versionMatch != null &&
                VersionComparator.compare(versionMatch, currentVersionName) <= 0
            if (expired || isAlreadyInstalled) {
                runCatching { file.delete() }
            }
        }
    }

    fun buildDiagnosticSummary(context: Context): String {
        val asrReady = if (OfflineModelManager.isAsrReady(context)) "就绪" else "未下载"
        val ttsReady = if (OfflineModelManager.isKokoroReady(context)) "就绪" else "未下载"
        return buildString {
            appendLine("EchoFlow 诊断信息")
            appendLine("版本：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("设备：${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("系统：Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            append("模型：ASR=$asrReady · Kokoro=$ttsReady")
        }
    }

    fun formatMb(bytes: Long): String {
        if (bytes <= 0L) return "未知大小"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format("%.1f MB", mb)
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
