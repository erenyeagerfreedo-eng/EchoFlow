package com.echoflow.app.data.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 长期运行存储卫生守护：
 * - 自动清理超过 1 天的临时拍照/录音文件
 * - 播客缓存目录硬上限 300MB（优先淘汰已听完且最旧的缓存，回到 240MB 安全水位）
 * - 绝不触碰用户的拍照原图、单词本、学习统计和老友记忆
 */
object StorageHygieneManager {
    const val PODCAST_CACHE_HARD_CAP_BYTES = 300L * 1024L * 1024L
    const val PODCAST_CACHE_TARGET_BYTES = 240L * 1024L * 1024L
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    suspend fun runMaintenance(
        context: Context,
        dao: EchoDao,
        playedKeys: Set<String>
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        // 1. 清理临时目录中超过 1 天的拍照/录音切片
        runCatching {
            context.cacheDir.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.startsWith("cam_") || f.name.startsWith("vad_") || f.name.startsWith("shadow_"))) {
                    if (now - f.lastModified() > DAY_MS) {
                        f.delete()
                    }
                }
            }
        }

        // 2. 控制 podcasts/ 目录总大小不超过 300MB
        val podDir = File(context.filesDir, "podcasts")
        if (!podDir.exists()) return@withContext
        val audioFiles = podDir.listFiles()?.filter { it.isFile }?.toMutableList() ?: return@withContext

        var totalBytes = audioFiles.sumOf { it.length() }

        // 先尝试清理已听完且超过 3 天的缓存播客（保留最近 AI 生成文件以防误删）
        val stalePlayed = audioFiles
            .filter { f ->
                playedKeys.contains(f.absolutePath) &&
                    f.name.startsWith("rss_") &&
                    now - f.lastModified() > 3L * DAY_MS
            }
            .sortedBy { it.lastModified() }

        for (file in stalePlayed) {
            val len = file.length()
            if (file.delete()) {
                totalBytes -= len
                audioFiles.remove(file)
            }
        }

        if (totalBytes <= PODCAST_CACHE_HARD_CAP_BYTES) return@withContext

        // 仍超硬上限：优先删已听完，再按最旧时间淘汰直到回到 240MB 以下
        val evictionOrder = audioFiles.sortedWith(
            compareBy<File> { !playedKeys.contains(it.absolutePath) }
                .thenBy { it.lastModified() }
        )

        for (file in evictionOrder) {
            if (totalBytes <= PODCAST_CACHE_TARGET_BYTES) break
            val len = file.length()
            if (file.delete()) {
                totalBytes -= len
                runCatching { dao.deleteAudioEntryByPath(file.absolutePath) }
            }
        }
    }

    fun calculateAudioCacheBytes(context: Context): Long {
        val podDir = File(context.filesDir, "podcasts")
        if (!podDir.exists()) return 0L
        return podDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    suspend fun clearAudioCache(context: Context, dao: EchoDao): Long = withContext(Dispatchers.IO) {
        val podDir = File(context.filesDir, "podcasts")
        var freed = 0L
        if (podDir.exists()) {
            podDir.listFiles()?.filter { it.isFile && it.name.startsWith("rss_") }?.forEach { file ->
                val len = file.length()
                if (file.delete()) {
                    freed += len
                    runCatching { dao.deleteAudioEntryByPath(file.absolutePath) }
                }
            }
        }
        freed
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L * 1024L -> "${safe / 1024L} KB"
            else -> String.format("%.1f MB", safe / (1024.0 * 1024.0))
        }
    }
}
