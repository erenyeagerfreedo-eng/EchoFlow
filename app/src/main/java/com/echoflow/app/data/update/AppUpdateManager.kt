package com.echoflow.app.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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

    val MANIFEST_URLS = listOf(
        "https://cdn.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@main/latest.json",
        "https://gcore.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@main/latest.json",
        "https://fastly.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@main/latest.json",
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/latest.json"
    )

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
            UpdateInfo(
                versionName = versionName,
                versionCode = obj["versionCode"]?.jsonPrimitive?.intOrNull ?: 0,
                title = obj.string("title").orEmpty().trim(),
                notes = obj.string("notes").orEmpty().trim(),
                apkUrl = apkUrl,
                sizeBytes = obj["sizeBytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                mirrorPrefixes = mirrors,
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
                mirrorPrefixes = emptyList(),
                publishedAt = obj.string("published_at").orEmpty().trim()
            )
        }.getOrNull()
    }

    fun buildDownloadCandidates(info: UpdateInfo): List<String> {
        val cleanApkUrl = info.apkUrl.trim()
        if (cleanApkUrl.isBlank()) return emptyList()
        val result = LinkedHashSet<String>()
        for (rawPrefix in info.mirrorPrefixes) {
            val prefix = rawPrefix.trim().trimEnd('/')
            if (prefix.startsWith("http://") || prefix.startsWith("https://")) {
                result.add("$prefix/$cleanApkUrl")
            }
        }
        result.add(cleanApkUrl)
        return result.toList()
    }

    fun sourceLabelFor(url: String, info: UpdateInfo): String {
        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
        if (url == info.apkUrl.trim() || host.equals("github.com", ignoreCase = true)) {
            return "GitHub 直连"
        }
        return if (host.isNotBlank()) "镜像 $host" else "备用节点"
    }

    suspend fun checkForUpdate(
        currentVersionName: String,
        currentVersionCode: Int
    ): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        var parsed: UpdateInfo? = null

        for (manifestUrl in MANIFEST_URLS) {
            currentCoroutineContext().ensureActive()
            val urlWithBust = if (manifestUrl.contains('?')) {
                "$manifestUrl&t=${System.currentTimeMillis() / 60_000L}"
            } else {
                "$manifestUrl?t=${System.currentTimeMillis() / 60_000L}"
            }
            val body = fetchText(urlWithBust)
            body.onSuccess { raw ->
                parseLatestJson(raw)?.let { parsed = it }
            }.onFailure { lastError = it }
            if (parsed != null) break
        }

        if (parsed == null) {
            currentCoroutineContext().ensureActive()
            fetchText(GITHUB_RELEASE_API, githubApi = true)
                .onSuccess { raw ->
                    parsed = parseGithubReleaseJson(raw)
                }
                .onFailure { lastError = it }
        }

        val info = parsed ?: return@withContext Result.failure(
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
                .header("User-Agent", "EchoFlow-Updater/2.1")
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

    private fun isValidApkFile(file: File, expectedSize: Long): Boolean {
        if (!file.exists() || !file.isFile) return false
        val len = file.length()
        if (expectedSize > 0L) {
            if (len != expectedSize) return false
        } else if (len < MIN_VALID_APK_BYTES) {
            return false
        }
        return runCatching {
            FileInputStream(file).use { fis ->
                val head = ByteArray(2)
                fis.read(head) == 2 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte()
            }
        }.getOrDefault(false)
    }

    suspend fun downloadUpdateApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (pct: Int, writtenBytes: Long, totalBytes: Long, sourceLabel: String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val target = targetApkFile(context, info.versionName)
        if (isValidApkFile(target, info.sizeBytes)) {
            onProgress(100, target.length(), target.length(), "已缓存安装包")
            return@withContext Result.success(target)
        }

        val candidates = buildDownloadCandidates(info)
        if (candidates.isEmpty()) {
            return@withContext Result.failure(IOException("缺少安装包下载地址"))
        }

        val partFile = File(target.parentFile, "${target.name}.part")
        var lastError: Throwable? = null

        for (candidate in candidates) {
            currentCoroutineContext().ensureActive()
            val label = sourceLabelFor(candidate, info)
            if (partFile.exists()) partFile.delete()
            try {
                onProgress(0, 0L, info.sizeBytes, label)
                val req = Request.Builder()
                    .url(candidate)
                    .header("User-Agent", "EchoFlow-Updater/2.1")
                    .header("Accept", "application/vnd.android.package-archive,application/octet-stream,*/*")
                    .build()

                downloadClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("$label HTTP ${resp.code}")
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("text/html")) {
                        throw IOException("$label 返回了网页而非安装包")
                    }
                    val body = resp.body ?: throw IOException("$label 响应体为空")
                    val total = body.contentLength().takeIf { it > 0L } ?: info.sizeBytes
                    val buf = ByteArray(64 * 1024)
                    var written = 0L
                    var checkedMagic = false
                    var lastReportMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read <= 0) break
                                if (!checkedMagic) {
                                    if (read < 2 || buf[0] != 0x50.toByte() || buf[1] != 0x4B.toByte()) {
                                        throw IOException("$label 文件头校验失败（非有效 APK）")
                                    }
                                    checkedMagic = true
                                }
                                output.write(buf, 0, read)
                                written += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 120L) {
                                    lastReportMs = now
                                    val pct = if (total > 0L) ((written * 100L) / total).toInt().coerceIn(0, 99) else 0
                                    onProgress(pct, written, total, label)
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!isValidApkFile(partFile, info.sizeBytes)) {
                        throw IOException("$label 安装包不完整")
                    }
                    if (target.exists()) target.delete()
                    if (!partFile.renameTo(target)) {
                        partFile.copyTo(target, overwrite = true)
                        partFile.delete()
                    }
                    onProgress(100, target.length(), target.length(), label)
                    return@withContext Result.success(target)
                }
            } catch (ce: CancellationException) {
                partFile.delete()
                throw ce
            } catch (t: Throwable) {
                partFile.delete()
                lastError = t
            }
        }

        Result.failure(lastError ?: IOException("所有下载节点均失败，请尝试浏览器下载"))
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
            val isPart = name.endsWith(".part")
            val versionMatch = Regex("^EchoFlow-(.+)\\.apk$").find(name)?.groupValues?.getOrNull(1)
            val isAlreadyInstalled = versionMatch != null &&
                VersionComparator.compare(versionMatch, currentVersionName) <= 0
            if (isPart || expired || isAlreadyInstalled) {
                runCatching { file.delete() }
            }
        }
    }

    fun formatMb(bytes: Long): String {
        if (bytes <= 0L) return "未知大小"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format("%.1f MB", mb)
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
