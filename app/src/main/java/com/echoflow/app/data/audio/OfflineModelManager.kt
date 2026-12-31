package com.echoflow.app.data.audio

import android.content.Context
import com.echoflow.app.data.caption.AudioSliceTranscriber
import com.echoflow.app.data.update.AppUpdateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

enum class ModelPack(
    val id: String,
    val displayName: String,
    val folderName: String,
    val markerName: String,
    val zipFileName: String,
    val directUrl: String,
    val sizeBytes: Long
) {
    ASR_EN(
        id = "asr_en",
        displayName = "离线英文字幕识别包",
        folderName = "asr-en",
        markerName = ".ready_asr_en_v1",
        zipFileName = "asr-en-v1.zip",
        directUrl = "https://github.com/erenyeagerfreedo-eng/EchoFlow/releases/download/models-v1/asr-en-v1.zip",
        sizeBytes = 38312516L
    ),
    KOKORO_MULTI(
        id = "kokoro_multi",
        displayName = "双语神经语音包（53 音色）",
        folderName = "kokoro-multi",
        // 沿用既有 marker，确保从 v2.1.1 覆盖升级的老用户零重下 127 MB
        markerName = ".ready_kokoro_multi_v1_0",
        zipFileName = "kokoro-multi-v1.zip",
        directUrl = "https://github.com/erenyeagerfreedo-eng/EchoFlow/releases/download/models-v1/kokoro-multi-v1.zip",
        sizeBytes = 133016804L
    )
}

data class ModelDownloadState(
    val isDownloading: Boolean = false,
    val activePackName: String = "",
    val overallPct: Int = 0,
    val writtenBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val sourceLabel: String = "",
    val error: String? = null
)

object OfflineModelManager {
    private val _state = MutableStateFlow(ModelDownloadState())
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()

    fun asrDir(context: Context): File = File(context.filesDir, ModelPack.ASR_EN.folderName)
    fun kokoroDir(context: Context): File = File(context.filesDir, ModelPack.KOKORO_MULTI.folderName)

    fun isAsrReady(context: Context): Boolean {
        val dir = asrDir(context)
        return File(dir, ModelPack.ASR_EN.markerName).exists() &&
            File(dir, "encoder.int8.onnx").exists() &&
            File(dir, "decoder.int8.onnx").exists() &&
            File(dir, "joiner.int8.onnx").exists() &&
            File(dir, "tokens.txt").exists()
    }

    fun isKokoroReady(context: Context): Boolean {
        val dir = kokoroDir(context)
        return File(dir, ModelPack.KOKORO_MULTI.markerName).exists() &&
            File(dir, "model.int8.onnx").exists() &&
            File(dir, "voices.bin").exists() &&
            File(dir, "tokens.txt").exists() &&
            File(dir, "espeak-ng-data").exists()
    }

    fun isAllReady(context: Context): Boolean = isAsrReady(context) && isKokoroReady(context)

    fun missingPacks(context: Context): List<ModelPack> {
        val missing = mutableListOf<ModelPack>()
        if (!isAsrReady(context)) missing.add(ModelPack.ASR_EN)
        if (!isKokoroReady(context)) missing.add(ModelPack.KOKORO_MULTI)
        return missing
    }

    fun totalMissingBytes(context: Context): Long = missingPacks(context).sumOf { it.sizeBytes }

    fun hasBundledAsset(context: Context, folderName: String, checkFile: String): Boolean {
        return runCatching {
            val list = context.assets.list(folderName) ?: return@runCatching false
            list.contains(checkFile)
        }.getOrDefault(false)
    }

    suspend fun downloadAndInstallMissingPacks(
        context: Context,
        packs: List<ModelPack> = missingPacks(context),
        tts: TtsSpeaker? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (packs.isEmpty()) return@withContext Result.success(Unit)
        val totalAll = packs.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        _state.value = ModelDownloadState(
            isDownloading = true,
            activePackName = packs.first().displayName,
            totalBytes = totalAll
        )
        val dlDir = File(context.cacheDir, "model_downloads").apply { mkdirs() }
        val mirrors = AppUpdateManager.fetchLatestMirrors()
        var completedBytes = 0L

        for (pack in packs) {
            val targetZip = File(dlDir, pack.zipFileName)
            val candidates = AppUpdateManager.buildMirrorCandidates(pack.directUrl, mirrors)
            val dlRes = AppUpdateManager.downloadFileWithResume(
                candidates = candidates,
                directUrlForLabel = pack.directUrl,
                targetFile = targetZip,
                expectedSizeBytes = pack.sizeBytes,
                minValidBytes = 1024L * 1024L,
                verifyZipMagic = true
            ) { _, written, _, src ->
                val curTotalWritten = (completedBytes + written).coerceAtMost(totalAll)
                val pct = ((curTotalWritten * 100L) / totalAll).toInt().coerceIn(0, 99)
                _state.value = ModelDownloadState(
                    isDownloading = true,
                    activePackName = pack.displayName,
                    overallPct = pct,
                    writtenBytes = curTotalWritten,
                    totalBytes = totalAll,
                    sourceLabel = src
                )
            }

            if (dlRes.isFailure) {
                val msg = dlRes.exceptionOrNull()?.message ?: "模型下载失败"
                _state.value = _state.value.copy(isDownloading = false, error = msg)
                return@withContext Result.failure(dlRes.exceptionOrNull() ?: IOException(msg))
            }

            _state.value = _state.value.copy(
                activePackName = "正在解压 ${pack.displayName}…",
                sourceLabel = "本地解压"
            )
            val unzipRes = runCatching {
                extractZipSafely(targetZip, context.filesDir)
                val destDir = File(context.filesDir, pack.folderName)
                if (!destDir.exists()) throw IOException("解压目录缺失：${pack.folderName}")
                File(destDir, pack.markerName).writeText("ok")
                targetZip.delete()
            }
            if (unzipRes.isFailure) {
                targetZip.delete()
                val msg = unzipRes.exceptionOrNull()?.message ?: "解压失败"
                _state.value = _state.value.copy(isDownloading = false, error = msg)
                return@withContext Result.failure(unzipRes.exceptionOrNull() ?: IOException(msg))
            }

            completedBytes += pack.sizeBytes
        }

        AudioSliceTranscriber.resetAsr()
        tts?.reloadOfflineModels()
        _state.value = ModelDownloadState(
            isDownloading = false,
            overallPct = 100,
            writtenBytes = totalAll,
            totalBytes = totalAll
        )
        Result.success(Unit)
    }

    /** 防 Zip Slip 安全解压 */
    private fun extractZipSafely(zipFile: File, destRoot: File) {
        val canonicalRoot = destRoot.canonicalPath + File.separator
        val buf = ByteArray(32 * 1024)
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destRoot, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                    throw IOException("非法的压缩包路径：${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().buffered().use { out ->
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }
}
