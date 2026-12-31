package com.echoflow.app.ui.components

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.BuildConfig
import com.echoflow.app.data.audio.OfflineModelManager
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.local.LocalBackupManager
import com.echoflow.app.data.settings.SettingsRepository
import com.echoflow.app.data.update.AppUpdateManager
import com.echoflow.app.data.update.UpdateInfo
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 极简收口的 ABOUT 区块（独立低寄存器组件）：
 * 离线语音包、本地一键备份/恢复、检查更新与诊断信息复制全部收纳在一张分组卡片内。
 */
@Composable
fun SettingsAboutSection(
    settingsRepo: SettingsRepository,
    tts: TtsSpeaker,
    onFoundUpdate: (UpdateInfo) -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val colors = EchoTheme.colors
    val scope = rememberCoroutineScope()

    var checking by remember { mutableStateOf(false) }
    var showModelDialog by remember { mutableStateOf(false) }
    var modelRefreshTick by remember { mutableStateOf(0) }
    val missingBytes = remember(modelRefreshTick) { OfflineModelManager.totalMissingBytes(context) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                LocalBackupManager.exportBackup(context, uri)
                    .onSuccess { sum ->
                        onShowToast("已导出备份（${sum.snapCount} 张照片 · ${AppUpdateManager.formatMb(sum.sizeBytes)}）")
                    }
                    .onFailure { onShowToast("导出失败：${it.message}") }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                LocalBackupManager.importBackup(context, uri)
                    .onSuccess {
                        Toast.makeText(context, "备份已恢复，正在重启应用…", Toast.LENGTH_SHORT).show()
                        delay(600L)
                        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                        if (launch != null) {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            context.startActivity(launch)
                        }
                        Runtime.getRuntime().exit(0)
                    }
                    .onFailure { onShowToast(it.message ?: "恢复失败") }
            }
        }
    }

    if (showModelDialog) {
        OfflineModelDialog(
            tts = tts,
            onDismiss = {
                showModelDialog = false
                modelRefreshTick++
            },
            onCompleted = {
                showModelDialog = false
                modelRefreshTick++
            },
            onShowToast = onShowToast
        )
    }

    InsetGroupedSection(header = "ABOUT") {
        Column {
            // 1. 离线语音包
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showModelDialog = true }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("离线语音包", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (missingBytes == 0L) "已就绪 · 字幕识别 & 双语发声" else "待下载 · ${AppUpdateManager.formatMb(missingBytes)}",
                        color = if (missingBytes == 0L) colors.positive else colors.muted,
                        fontSize = 11.5.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .heightIn(min = 34.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceSubtle)
                        .padding(horizontal = 13.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (missingBytes == 0L) "管理" else "下载", color = colors.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                }
            }
            InsetDivider(indentStart = 18.dp)

            // 2. 本地数据一键备份 / 恢复
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("本地备份", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    Text("词库、热力图与照片一键打包", color = colors.muted, fontSize = 11.5.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceSubtle)
                            .clickable {
                                val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                                exportLauncher.launch("EchoFlow-backup-$stamp.zip")
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("导出", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceSubtle)
                            .clickable { importLauncher.launch(arrayOf("application/zip", "*/*")) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("恢复", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            InsetDivider(indentStart = 18.dp)

            // 3. 检查更新 & 一键复制诊断信息
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !checking) {
                        scope.launch {
                            checking = true
                            try {
                                settingsRepo.setLastUpdateCheckMs(System.currentTimeMillis())
                                AppUpdateManager.checkForUpdate(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                                    .onSuccess { info ->
                                        if (info != null) {
                                            settingsRepo.setIgnoredUpdateVersion("")
                                            onFoundUpdate(info)
                                        } else {
                                            onShowToast("当前已是最新版本（v${BuildConfig.VERSION_NAME}）")
                                        }
                                    }
                                    .onFailure { onShowToast("检查更新失败，请稍后重试") }
                            } finally {
                                checking = false
                            }
                        }
                    }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("检查更新", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "当前版本 v${BuildConfig.VERSION_NAME}",
                        color = colors.muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceSubtle)
                            .clickable {
                                clipboard.setText(AnnotatedString(AppUpdateManager.buildDiagnosticSummary(context)))
                                onShowToast("已复制诊断信息")
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("诊断", color = colors.muted, fontSize = 12.sp)
                    }
                    Box(
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceSubtle)
                            .padding(horizontal = 13.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (checking) {
                            CircularProgressIndicator(color = colors.cobalt, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                        } else {
                            Text("检查", color = colors.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}
