package com.echoflow.app.data.local

import android.content.Context
import android.net.Uri
import com.echoflow.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupSummary(
    val versionName: String,
    val snapCount: Int,
    val sizeBytes: Long
)

/**
 * 零云端成本本地一键备份 / 换机恢复：
 * 打包 Room 数据库（先执行 WAL checkpoint）、DataStore 设置与拍立得照片，
 * 恢复前严格校验 SQLite 文件头与压缩包路径安全。
 */
object LocalBackupManager {
    private const val DB_NAME = "echoflow.db"
    private const val PREFS_NAME = "echoflow_settings.preferences_pb"
    private const val META_NAME = "backup_meta.json"

    suspend fun exportBackup(context: Context, outputUri: Uri): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val db = EchoDatabase.getInstance(context)
            runCatching {
                db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { cursor ->
                    cursor.moveToFirst()
                }
            }

            val dbFile = context.getDatabasePath(DB_NAME)
            if (!dbFile.exists()) throw IllegalStateException("未找到本地数据库")

            val prefsFile = File(context.filesDir, "datastore/$PREFS_NAME")
            val snapsDir = File(context.filesDir, "snaps")
            val snapFiles = snapsDir.listFiles()?.filter { it.isFile }.orEmpty()

            val metaJson = """{"app":"EchoFlow","versionName":"${BuildConfig.VERSION_NAME}","snapCount":${snapFiles.size},"exportedAt":${System.currentTimeMillis()}}"""

            var totalBytes = 0L
            val resolver = context.contentResolver
            resolver.openOutputStream(outputUri)?.use { rawOut ->
                ZipOutputStream(rawOut.buffered()).use { zos ->
                    // 1. Metadata
                    zos.putNextEntry(ZipEntry(META_NAME))
                    val metaBytes = metaJson.toByteArray(Charsets.UTF_8)
                    zos.write(metaBytes)
                    zos.closeEntry()
                    totalBytes += metaBytes.size

                    // 2. Room DB
                    totalBytes += writeFileToZip(zos, dbFile, "db/$DB_NAME")

                    // 3. DataStore settings (if exists)
                    if (prefsFile.exists()) {
                        totalBytes += writeFileToZip(zos, prefsFile, "datastore/$PREFS_NAME")
                    }

                    // 4. Polaroid snap photos
                    for (img in snapFiles) {
                        totalBytes += writeFileToZip(zos, img, "snaps/${img.name}")
                    }
                }
            } ?: throw IllegalStateException("无法写入目标文件")

            BackupSummary(
                versionName = BuildConfig.VERSION_NAME,
                snapCount = snapFiles.size,
                sizeBytes = totalBytes
            )
        }
    }

    suspend fun importBackup(context: Context, inputUri: Uri): Result<BackupSummary> = withContext(Dispatchers.IO) {
        val stageDir = File(context.cacheDir, "backup_restore_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val canonicalRoot = stageDir.canonicalPath + File.separator
            val buf = ByteArray(32 * 1024)
            var foundMeta = false
            var sizeTotal = 0L

            context.contentResolver.openInputStream(inputUri)?.use { rawIn ->
                ZipInputStream(rawIn.buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val outFile = File(stageDir, entry.name)
                        if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                            throw SecurityException("备份包包含非法路径")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n <= 0) break
                                    fos.write(buf, 0, n)
                                    sizeTotal += n
                                }
                            }
                            if (entry.name == META_NAME) foundMeta = true
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("无法读取所选备份文件"))

            val stagedDb = File(stageDir, "db/$DB_NAME")
            if (!foundMeta || !stagedDb.exists() || !isSqliteFile(stagedDb)) {
                return@withContext Result.failure(IllegalArgumentException("所选文件不是有效的 EchoFlow 备份包"))
            }

            // 关闭当前数据库单例后再原子替换
            runCatching { EchoDatabase.getInstance(context).close() }
            val targetDb = context.getDatabasePath(DB_NAME)
            targetDb.parentFile?.mkdirs()
            File(targetDb.absolutePath + "-wal").delete()
            File(targetDb.absolutePath + "-shm").delete()
            stagedDb.copyTo(targetDb, overwrite = true)

            val stagedPrefs = File(stageDir, "datastore/$PREFS_NAME")
            if (stagedPrefs.exists()) {
                val targetPrefs = File(context.filesDir, "datastore/$PREFS_NAME")
                targetPrefs.parentFile?.mkdirs()
                stagedPrefs.copyTo(targetPrefs, overwrite = true)
            }

            val stagedSnaps = File(stageDir, "snaps")
            val snapFiles = stagedSnaps.listFiles()?.filter { it.isFile }.orEmpty()
            if (snapFiles.isNotEmpty()) {
                val targetSnaps = File(context.filesDir, "snaps").apply { mkdirs() }
                for (img in snapFiles) {
                    img.copyTo(File(targetSnaps, img.name), overwrite = true)
                }
            }

            Result.success(
                BackupSummary(
                    versionName = BuildConfig.VERSION_NAME,
                    snapCount = snapFiles.size,
                    sizeBytes = sizeTotal
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }

    private fun writeFileToZip(zos: ZipOutputStream, file: File, entryName: String): Long {
        zos.putNextEntry(ZipEntry(entryName))
        val bytes = FileInputStream(file).use { input ->
            input.copyTo(zos, bufferSize = 32 * 1024)
        }
        zos.closeEntry()
        return bytes
    }

    private fun isSqliteFile(file: File): Boolean {
        if (file.length() < 16L) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val head = ByteArray(16)
                fis.read(head) == 16 && String(head, Charsets.US_ASCII).startsWith("SQLite format 3")
            }
        }.getOrDefault(false)
    }
}
