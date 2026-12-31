package com.echoflow.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.podcast.EpisodeCachePipeline
import com.echoflow.app.data.podcast.TranscriptHelper
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.SettingsRepository
import com.echoflow.app.service.PlaybackSnapshot
import com.echoflow.app.ui.theme.EchoTheme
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
    val colors = EchoTheme.colors
    val apiClient = remember { AiApiClient(dao, SettingsRepository(context)) }

    val existingCached = remember(audioEntries, playback.title) {
        audioEntries.firstOrNull {
            it.sourceType == "RSS" &&
                it.audioPathOrUrl.startsWith("/") &&
                it.title == playback.title &&
                File(it.audioPathOrUrl).exists()
        }
    }
    val hasBilingual = existingCached != null && TranscriptHelper.hasBilingual(existingCached.transcriptJson)
    val runningTask = EpisodeCachePipeline.taskFor(playback.audioSource, playback.title)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.muted,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = when {
                    hasBilingual -> "双语伴读已就绪"
                    runningTask != null -> "正在生成双语字幕"
                    else -> "需先缓存才能中英伴读"
                },
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = when {
                        hasBilingual -> "该单集双语字幕已准备完毕，点开即可同步体验。"
                        runningTask != null -> "当前进度：${runningTask.statusText}。已为你暂切回纯英播放，就绪后会自动开启双语。"
                        else -> "已为你自动切回纯英播放。点「一键缓存并生成」会在后台同步下载音频和双语字幕，不打断当前收听。"
                    },
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (hasBilingual && existingCached != null) {
                    onDismiss()
                    onOpenDetail(existingCached)
                    return@TextButton
                }
                if (runningTask == null) {
                    val feedName = playback.subtitle.substringBefore(" ·").ifBlank { "Echo FM" }
                    EpisodeCachePipeline.enqueueCacheAndBilingual(
                        context = context,
                        dao = dao,
                        settings = settings,
                        apiClient = apiClient,
                        title = playback.title.ifBlank { "播客单集" },
                        feedName = feedName,
                        remoteUrl = if (playback.audioSource.startsWith("http")) playback.audioSource else "",
                        durationFallbackMs = playback.durationMs.toLong(),
                        existingLocalEntry = existingCached,
                        onToast = onShowToast
                    )
                    onShowToast("已开始后台缓存并生成双语字幕")
                }
                onDismiss()
            }) {
                Text(
                    text = when {
                        hasBilingual -> "打开详情"
                        runningTask != null -> "知道了"
                        else -> "一键缓存并生成"
                    },
                    color = colors.cobalt,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            if (runningTask == null) {
                TextButton(onClick = onDismiss) {
                    Text("继续纯英听", color = colors.muted)
                }
            }
        }
    )
}
