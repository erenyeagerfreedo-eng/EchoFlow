package com.echoflow.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.echoflow.app.data.update.AppUpdateManager
import com.echoflow.app.data.update.InstallOutcome
import com.echoflow.app.data.update.UpdateInfo
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

private enum class UpdateUiStage {
    IDLE,
    DOWNLOADING,
    NEED_PERMISSION,
    ERROR
}

@Composable
fun AppUpdateDialog(
    info: UpdateInfo,
    onDismiss: () -> Unit,
    onIgnoreVersion: (String) -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val colors = EchoTheme.colors

    var stage by remember(info.versionName) { mutableStateOf(UpdateUiStage.IDLE) }
    var progressPct by remember(info.versionName) { mutableIntStateOf(0) }
    var writtenBytes by remember(info.versionName) { mutableLongStateOf(0L) }
    var totalBytes by remember(info.versionName) { mutableLongStateOf(info.sizeBytes) }
    var sourceLabel by remember(info.versionName) { mutableStateOf("") }
    var errorMsg by remember(info.versionName) { mutableStateOf("") }
    var downloadedApk by remember(info.versionName) { mutableStateOf<File?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    val preferredBrowserUrl = remember(info) {
        AppUpdateManager.buildDownloadCandidates(info).firstOrNull() ?: info.apkUrl
    }

    val launchInstall: (File) -> Unit = { file ->
        when (AppUpdateManager.installApk(context, file)) {
            InstallOutcome.LAUNCHED -> {
                onShowToast("已打开系统安装器")
                onDismiss()
            }
            InstallOutcome.NEED_UNKNOWN_SOURCES_PERMISSION -> {
                stage = UpdateUiStage.NEED_PERMISSION
            }
            InstallOutcome.FAILED -> {
                errorMsg = "无法调起安装器，请点击下方「浏览器下载」手动安装"
                stage = UpdateUiStage.ERROR
            }
        }
    }

    val startDownload: () -> Unit = {
        downloadJob?.cancel()
        stage = UpdateUiStage.DOWNLOADING
        progressPct = 0
        writtenBytes = 0L
        errorMsg = ""
        downloadJob = scope.launch {
            try {
                val res = AppUpdateManager.downloadUpdateApk(context, info) { pct, written, total, src ->
                    progressPct = pct
                    writtenBytes = written
                    if (total > 0L) totalBytes = total
                    sourceLabel = src
                }
                res.onSuccess { file ->
                    downloadedApk = file
                    launchInstall(file)
                }.onFailure { err ->
                    errorMsg = err.message?.take(100) ?: "下载失败，请检查网络"
                    stage = UpdateUiStage.ERROR
                }
            } catch (_: CancellationException) {
                stage = UpdateUiStage.IDLE
            }
        }
    }

    // 授权「允许安装未知来源应用」返回后自动继续安装
    DisposableEffect(lifecycleOwner, stage, downloadedApk) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && stage == UpdateUiStage.NEED_PERMISSION) {
                val file = downloadedApk
                if (file != null && AppUpdateManager.canRequestPackageInstalls(context)) {
                    launchInstall(file)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        onDispose { downloadJob?.cancel() }
    }

    AlertDialog(
        onDismissRequest = {
            if (stage != UpdateUiStage.DOWNLOADING) onDismiss()
        },
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.muted,
        shape = RoundedCornerShape(24.dp),
        title = {
            UpdateDialogTitle(info = info, stage = stage)
        },
        text = {
            UpdateDialogBody(
                info = info,
                stage = stage,
                progressPct = progressPct,
                writtenBytes = writtenBytes,
                totalBytes = totalBytes,
                sourceLabel = sourceLabel,
                errorMsg = errorMsg,
                onOpenBrowser = {
                    AppUpdateManager.openInBrowser(context, preferredBrowserUrl)
                },
                onCopyLink = {
                    clipboard.setText(AnnotatedString(preferredBrowserUrl))
                    onShowToast("已复制下载链接")
                }
            )
        },
        confirmButton = {
            UpdateDialogConfirmButton(
                stage = stage,
                onStartDownload = startDownload,
                onOpenPermissionSettings = { AppUpdateManager.openUnknownSourcesSettings(context) },
                onCancelDownload = {
                    downloadJob?.cancel()
                    stage = UpdateUiStage.IDLE
                }
            )
        },
        dismissButton = {
            if (stage != UpdateUiStage.DOWNLOADING) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (stage == UpdateUiStage.IDLE) {
                        TextButton(onClick = { onIgnoreVersion(info.versionName) }) {
                            Text("忽略此版", color = colors.subtleInk, fontSize = 13.sp)
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("稍后", color = colors.muted, fontSize = 13.sp)
                    }
                }
            }
        }
    )
}

@Composable
private fun UpdateDialogTitle(info: UpdateInfo, stage: UpdateUiStage) {
    val colors = EchoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = when (stage) {
                UpdateUiStage.DOWNLOADING -> "正在下载更新"
                UpdateUiStage.NEED_PERMISSION -> "需要允许安装"
                else -> "发现新版本 v${info.versionName}"
            },
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink
        )
        if (info.sizeBytes > 0L) {
            Text(
                text = "覆盖安装保留全部数据 · ${AppUpdateManager.formatMb(info.sizeBytes)}",
                fontSize = 12.sp,
                color = colors.subtleInk
            )
        }
    }
}

@Composable
private fun UpdateDialogBody(
    info: UpdateInfo,
    stage: UpdateUiStage,
    progressPct: Int,
    writtenBytes: Long,
    totalBytes: Long,
    sourceLabel: String,
    errorMsg: String,
    onOpenBrowser: () -> Unit,
    onCopyLink: () -> Unit
) {
    val colors = EchoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (stage) {
            UpdateUiStage.IDLE -> {
                if (info.notes.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceSubtle)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        Text(
                            text = info.notes,
                            color = colors.ink.copy(alpha = 0.88f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
                UpdateFallbackLinksRow(onOpenBrowser = onOpenBrowser, onCopyLink = onCopyLink)
            }

            UpdateUiStage.DOWNLOADING -> {
                LinearProgressIndicator(
                    progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = colors.cobalt,
                    trackColor = colors.surfaceSubtle
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$progressPct%",
                        color = colors.ink,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    val totalText = if (totalBytes > 0L) AppUpdateManager.formatMb(totalBytes) else "计算中"
                    Text(
                        text = "${AppUpdateManager.formatMb(writtenBytes)} / $totalText",
                        color = colors.muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
                if (sourceLabel.isNotBlank()) {
                    Text(text = sourceLabel, color = colors.subtleInk, fontSize = 11.5.sp)
                }
            }

            UpdateUiStage.NEED_PERMISSION -> {
                Text(
                    text = "安装包已下载完成。请开启「允许来自此来源的应用」，返回后会自动启动安装器。",
                    color = colors.ink.copy(alpha = 0.88f),
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp
                )
            }

            UpdateUiStage.ERROR -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceSubtle)
                        .padding(12.dp)
                ) {
                    Text(
                        text = errorMsg.ifBlank { "下载失败" },
                        color = colors.ink.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
                UpdateFallbackLinksRow(onOpenBrowser = onOpenBrowser, onCopyLink = onCopyLink)
            }
        }
    }
}

@Composable
private fun UpdateFallbackLinksRow(
    onOpenBrowser: () -> Unit,
    onCopyLink: () -> Unit
) {
    val colors = EchoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "浏览器下载",
            color = colors.cobalt,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.clickable(onClick = onOpenBrowser)
        )
        Text(
            text = "复制链接",
            color = colors.muted,
            fontSize = 12.5.sp,
            modifier = Modifier.clickable(onClick = onCopyLink)
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun UpdateDialogConfirmButton(
    stage: UpdateUiStage,
    onStartDownload: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onCancelDownload: () -> Unit
) {
    val colors = EchoTheme.colors
    when (stage) {
        UpdateUiStage.IDLE -> {
            TextButton(onClick = onStartDownload) {
                Text("立即更新", color = colors.cobalt, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
        UpdateUiStage.DOWNLOADING -> {
            TextButton(onClick = onCancelDownload) {
                Text("取消下载", color = colors.muted, fontSize = 13.5.sp)
            }
        }
        UpdateUiStage.NEED_PERMISSION -> {
            TextButton(onClick = onOpenPermissionSettings) {
                Text("去授权", color = colors.cobalt, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
        UpdateUiStage.ERROR -> {
            TextButton(onClick = onStartDownload) {
                Text("重试下载", color = colors.cobalt, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
    }
}
