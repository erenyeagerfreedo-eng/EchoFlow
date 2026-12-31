package com.echoflow.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.podcast.RssPodcastClient
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.service.PlaybackSnapshot
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun BilingualCacheGuideDialog(
    playback: PlaybackSnapshot,
    audioEntries: List<AudioEntryEntity>,
    settings: AppSettings,
    dao: EchoDao,
    onDismiss: () -> Unit,
    onOpenDetail: (AudioEntryEntity) -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = EchoTheme.colors
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }

    val existingCached = remember(audioEntries, playback.title) {
        audioEntries.firstOrNull {
            it.sourceType == "RSS" && it.audioPathOrUrl.startsWith("/") && it.title == playback.title
        }
    }

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.muted,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = if (downloading) "正在缓存当前单集" else "开启精准中英伴听",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (existingCached != null) {
                        "该单集已缓存，前往详情页点击「生成精准双语」即可启用逐句停顿伴听。"
                    } else {
                        "在线流直接伴读容易断句错位。先缓存本集到手机，即可生成高精度双语时间轴。"
                    },
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp
                )
                if (downloading) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0.02f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                        color = colors.cobalt,
                        trackColor = colors.surfaceSubtle
                    )
                }
            }
        },
        confirmButton = {
            if (!downloading) {
                TextButton(onClick = {
                    if (existingCached != null) {
                        onDismiss()
                        onOpenDetail(existingCached)
                        return@TextButton
                    }
                    downloading = true
                    scope.launch {
                        val dest = File(context.filesDir, "podcasts/rss_${System.currentTimeMillis()}.mp3")
                        RssPodcastClient.downloadAudio(
                            url = playback.audioSource,
                            destFile = dest,
                            proxyBase = settings.podcastProxyUrl,
                            onProgress = { written, total ->
                                progress = if (total > 0L) (written.toFloat() / total.toFloat()) else 0.1f
                            }
                        ).fold(
                            onSuccess = { file ->
                                val newEntry = AudioEntryEntity(
                                    title = playback.title.ifBlank { "已缓存播客" },
                                    subtitle = "${playback.subtitle} · 已离线缓存",
                                    sourceType = "RSS",
                                    audioPathOrUrl = file.absolutePath,
                                    coverColorInt = 0xFF1F2937.toInt(),
                                    durationMs = playback.durationMs.toLong(),
                                    transcriptJson = "[]"
                                )
                                val id = dao.insertAudioEntry(newEntry)
                                onShowToast("已缓存，点「生成精准双语」即可伴听")
                                onDismiss()
                                onOpenDetail(newEntry.copy(id = id))
                            },
                            onFailure = { err ->
                                downloading = false
                                onShowToast(err.message ?: "缓存失败，请稍后重试")
                            }
                        )
                    }
                }) {
                    Text(
                        text = if (existingCached != null) "去生成双语" else "一键缓存",
                        color = colors.cobalt,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        dismissButton = {
            if (!downloading) {
                TextButton(onClick = onDismiss) {
                    Text("继续纯英听", color = colors.muted)
                }
            }
        }
    )
}
