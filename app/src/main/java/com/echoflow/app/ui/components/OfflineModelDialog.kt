package com.echoflow.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.audio.OfflineModelManager
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.update.AppUpdateManager
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch

@Composable
fun OfflineModelDialog(
    tts: TtsSpeaker?,
    onDismiss: () -> Unit,
    onCompleted: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = EchoTheme.colors
    val dlState by OfflineModelManager.state.collectAsState()
    val missing = remember(dlState.isDownloading, dlState.overallPct) {
        OfflineModelManager.missingPacks(context)
    }
    val totalMb = remember(missing) { AppUpdateManager.formatMb(missing.sumOf { it.sizeBytes }) }

    AlertDialog(
        onDismissRequest = { if (!dlState.isDownloading) onDismiss() },
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.muted,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = if (dlState.isDownloading) "正在准备离线语音包" else "下载离线语音包",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!dlState.isDownloading && dlState.error == null) {
                    Text(
                        text = "只需下载一次，后续升级 App 不再重复下载，支持断点续传。",
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = colors.muted
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceSubtle)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        missing.forEach { p ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(p.displayName, color = colors.ink, fontSize = 12.5.sp)
                                Text(
                                    AppUpdateManager.formatMb(p.sizeBytes),
                                    color = colors.subtleInk,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp
                                )
                            }
                        }
                    }
                } else if (dlState.isDownloading) {
                    Text(dlState.activePackName, color = colors.ink, fontSize = 13.sp)
                    LinearProgressIndicator(
                        progress = { (dlState.overallPct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = colors.cobalt,
                        trackColor = colors.surfaceSubtle
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "${dlState.overallPct}%",
                            color = colors.ink,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp
                        )
                        Text(
                            "${AppUpdateManager.formatMb(dlState.writtenBytes)} / ${AppUpdateManager.formatMb(dlState.totalBytes)}",
                            color = colors.muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp
                        )
                    }
                    if (dlState.sourceLabel.isNotBlank()) {
                        Text(dlState.sourceLabel, color = colors.subtleInk, fontSize = 11.sp)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceSubtle)
                            .padding(12.dp)
                    ) {
                        Text(
                            dlState.error.orEmpty(),
                            color = colors.ink.copy(alpha = 0.85f),
                            fontSize = 12.5.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!dlState.isDownloading) {
                TextButton(onClick = {
                    if (missing.isEmpty()) {
                        onCompleted()
                        return@TextButton
                    }
                    scope.launch {
                        OfflineModelManager.downloadAndInstallMissingPacks(context, missing, tts)
                            .onSuccess {
                                onShowToast("离线语音包已就绪")
                                onCompleted()
                            }
                            .onFailure {
                                onShowToast(it.message ?: "下载中断，重试可断点续传")
                            }
                    }
                }) {
                    val label = if (dlState.error != null) "断点重试" else "下载（$totalMb）"
                    Text(label, color = colors.cobalt, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            if (!dlState.isDownloading) {
                TextButton(onClick = onDismiss) {
                    Text("稍后", color = colors.muted)
                }
            }
        }
    )
}
