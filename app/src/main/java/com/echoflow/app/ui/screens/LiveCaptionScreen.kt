package com.echoflow.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.echoflow.app.data.caption.CaptureSource
import com.echoflow.app.data.caption.LiveCaptionBus
import com.echoflow.app.data.caption.LiveTranslator
import com.echoflow.app.data.caption.TranscriptFormatter
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.SettingsRepository
import com.echoflow.app.service.LiveCaptionService
import com.echoflow.app.ui.components.ElasticUnderlineTabs
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch

@Composable
fun LiveCaptionScreen(
    settings: AppSettings,
    settingsRepo: SettingsRepository,
    apiClient: AiApiClient,
    onBack: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val colors = EchoTheme.colors

    val state by LiveCaptionBus.state.collectAsState()
    val listState = rememberLazyListState()

    var selectedSourceIdx by remember {
        mutableIntStateOf(if (state.source == CaptureSource.SYSTEM_AUDIO) 0 else 1)
    }
    var overlayAllowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var mlkitReady by remember { mutableStateOf(false) }
    var downloadingMlkit by remember { mutableStateOf(false) }

    val translator = remember { LiveTranslator(apiClient) }
    DisposableEffect(Unit) {
        onDispose { translator.close() }
    }
    LaunchedEffect(Unit) {
        mlkitReady = translator.isOfflineModelReady()
    }
    LaunchedEffect(Unit) {
        LiveCaptionBus.events.collect { msg -> onShowToast(msg) }
    }
    LaunchedEffect(state.segments.size) {
        if (state.segments.isNotEmpty()) {
            listState.animateScrollToItem(state.segments.lastIndex)
        }
    }

    // Re-check overlay permission when returning from system settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayAllowed = Settings.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun launchService(source: CaptureSource, resultCode: Int = 0, projData: Intent? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val intent = Intent(context, LiveCaptionService::class.java).apply {
            action = LiveCaptionService.ACTION_START
            putExtra(LiveCaptionService.EXTRA_SOURCE, source.name)
            putExtra(LiveCaptionService.EXTRA_SHOW_OVERLAY, overlayAllowed)
            if (projData != null) {
                putExtra(LiveCaptionService.EXTRA_RESULT_CODE, resultCode)
                putExtra(LiveCaptionService.EXTRA_PROJECTION_DATA, projData)
            }
        }
        ContextCompat.startForegroundService(context, intent)
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchService(CaptureSource.MICROPHONE)
        else onShowToast("需要麦克风权限才能采集外界音")
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            launchService(CaptureSource.SYSTEM_AUDIO, res.resultCode, res.data)
        } else {
            onShowToast("已取消系统内录授权")
        }
    }

    fun startSelectedSource() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val source = if (selectedSourceIdx == 0) CaptureSource.SYSTEM_AUDIO else CaptureSource.MICROPHONE
        if (source == CaptureSource.SYSTEM_AUDIO) {
            val pm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(pm.createScreenCaptureIntent())
        } else {
            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (hasMic) launchService(CaptureSource.MICROPHONE)
            else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.ink)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("实时字幕与全程录制", color = colors.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (state.isRunning) "${state.source.label} · ${formatMs(state.elapsedMs)}" else "离线识别免费 · 停止时可选保存",
                    color = if (state.isRunning) colors.accent else colors.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp
                )
            }
            // 极简单个按钮一键切换双语 / 纯英字幕
            Box(
                modifier = Modifier
                    .padding(end = 10.dp)
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(if (settings.captionBilingual) colors.accentSoft else colors.surfaceSubtle)
                    .border(0.6.dp, if (settings.captionBilingual) colors.cobalt.copy(alpha = 0.4f) else colors.hairline, CircleShape)
                    .clickable {
                        val next = !settings.captionBilingual
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch { settingsRepo.setCaptionBilingual(next) }
                        if (state.isRunning) {
                            context.startService(
                                Intent(context, LiveCaptionService::class.java)
                                    .setAction(LiveCaptionService.ACTION_SET_BILINGUAL)
                                    .putExtra(LiveCaptionService.EXTRA_BILINGUAL, next)
                            )
                        }
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (settings.captionBilingual) "双语" else "纯英",
                    color = if (settings.captionBilingual) colors.cobalt else colors.ink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Source switcher with ElasticUnderlineTabs
        Box(modifier = Modifier.padding(horizontal = 20.dp)) {
            ElasticUnderlineTabs(
                tabs = listOf("系统内录", "外界麦克风"),
                selectedIndex = selectedSourceIdx,
                onSelect = { idx ->
                    if (!state.isRunning) selectedSourceIdx = idx
                    else onShowToast("请先停止当前录制再切换音源")
                }
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Compact readiness & permissions card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(colors.surface)
                .border(0.5.dp, colors.hairline, RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Overlay permission row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (!overlayAllowed) {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("全局悬浮字幕条", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (overlayAllowed) "已授权 · 看视频时实时悬浮并可「抓句」" else "点此授权，即可在其他 App 上显示双语字幕",
                        color = colors.muted,
                        fontSize = 12.sp
                    )
                }
                if (overlayAllowed) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = colors.positive, modifier = Modifier.size(20.dp))
                } else {
                    Text("去授权", color = colors.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))

            // Offline ASR info
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("离线流式英文识别", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("已内置 Zipformer-EN 20M int8（0 元离线）", color = colors.muted, fontSize = 12.sp)
                }
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = colors.positive, modifier = Modifier.size(20.dp))
            }

            // Dual translation engine row (only shown in bilingual mode)
            if (settings.captionBilingual) {
                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("中文字幕翻译", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            when {
                                settings.captionTranslateMode == "CLOUD_AI" -> "云端 Qwen-Flash 精译（更地道）"
                                mlkitReady -> "ML Kit 离线英中已就绪（0 元）"
                                else -> "可一键下载离线包（~30MB），或切云端精译"
                            },
                            color = colors.muted,
                            fontSize = 12.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!mlkitReady) {
                            if (downloadingMlkit) {
                                CircularProgressIndicator(color = colors.accent, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.accentSoft)
                                        .clickable {
                                            downloadingMlkit = true
                                            scope.launch {
                                                val res = translator.downloadOfflineModel()
                                                downloadingMlkit = false
                                                res.fold(
                                                    onSuccess = {
                                                        mlkitReady = true
                                                        onShowToast("离线英中翻译包已下载完成")
                                                    },
                                                    onFailure = {
                                                        onShowToast("离线包下载失败，可先切云端或稍后重试")
                                                    }
                                                )
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, tint = colors.accent, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("下载离线包", color = colors.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        Text(
                            text = if (settings.captionTranslateMode == "CLOUD_AI") "切离线" else "切云端",
                            color = colors.muted,
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surfaceSubtle)
                                .clickable {
                                    val next = if (settings.captionTranslateMode == "CLOUD_AI") "OFFLINE_FIRST" else "CLOUD_AI"
                                    scope.launch { settingsRepo.setCaptionTranslateMode(next) }
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Primary controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!state.isRunning) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .clickable { startSelectedSource() },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.FiberManualRecord, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("开始录制与实时字幕", color = colors.onAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Row(
                    modifier = Modifier
                        .weight(0.9f)
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceSubtle)
                        .border(0.6.dp, colors.hairline, CircleShape)
                        .clickable {
                            context.startService(
                                Intent(context, LiveCaptionService::class.java).setAction(LiveCaptionService.ACTION_STOP_DISCARD)
                            )
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, tint = colors.ink, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("停止", color = colors.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier
                        .weight(1.1f)
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(colors.danger)
                        .clickable {
                            context.startService(
                                Intent(context, LiveCaptionService::class.java).setAction(LiveCaptionService.ACTION_STOP)
                            )
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("保存入库", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (state.isRunning) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(colors.accentSoft)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            context.startService(
                                Intent(context, LiveCaptionService::class.java).setAction(LiveCaptionService.ACTION_GRAB_SENTENCE)
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = "抓这句", tint = colors.accent, modifier = Modifier.size(22.dp))
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(colors.surface)
                        .border(0.5.dp, colors.hairline, CircleShape)
                        .clickable {
                            context.startService(
                                Intent(context, LiveCaptionService::class.java).setAction(LiveCaptionService.ACTION_TOGGLE_OVERLAY)
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Layers,
                        contentDescription = "开关悬浮条",
                        tint = if (state.overlayEnabled) colors.accent else colors.muted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Live scrolling bilingual transcript log
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(colors.surface)
                .border(0.5.dp, colors.hairline, RoundedCornerShape(22.dp))
        ) {
            if (state.segments.isEmpty() && state.currentEn.isBlank()) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (state.isRunning) state.statusMessage else "开始后，双语字幕会实时滚动在此",
                        color = colors.ink,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "提示：极少数加密视频 App 会禁用系统内录，届时切到「外界麦克风」外放也能无缝抓字幕。",
                        color = colors.muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            } else {
                val totalCount = TranscriptFormatter.countSentences(state.segments, state.currentEn)
                Column(modifier = Modifier.fillMaxSize()) {
                    // Persistent Copy-All toolbar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "累计 $totalCount 句 · 点单句可复制",
                            color = colors.muted,
                            fontSize = 12.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceSubtle)
                                    .clickable {
                                        val txt = TranscriptFormatter.formatAll(state.segments, state.currentEn, state.currentZh, includeChinese = false)
                                        if (txt.isNotBlank()) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            clipboard.setText(AnnotatedString(txt))
                                            onShowToast("已复制全部 $totalCount 句英文")
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("仅英文", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            Row(
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clip(CircleShape)
                                    .background(colors.cobalt)
                                    .clickable {
                                        val txt = TranscriptFormatter.formatAll(state.segments, state.currentEn, state.currentZh, includeChinese = settings.captionBilingual)
                                        if (txt.isNotBlank()) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            clipboard.setText(AnnotatedString(txt))
                                            onShowToast("已复制全部 $totalCount 句${if (settings.captionBilingual) "双语" else "英文"}字幕")
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("复制全部", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))

                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(state.segments) { seg ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (seg.isGrabbed) colors.accentSoft else colors.surfaceSubtle)
                                    .clickable {
                                        val single = if (settings.captionBilingual && seg.zh.isNotBlank()) "${seg.en}\n${seg.zh}" else seg.en
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        clipboard.setText(AnnotatedString(single))
                                        onShowToast("已复制该句")
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formatMs(seg.startMs),
                                        color = colors.subtleInk,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp
                                    )
                                    if (seg.isGrabbed) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Rounded.Star, contentDescription = null, tint = colors.cobalt, modifier = Modifier.size(12.dp))
                                            Spacer(modifier = Modifier.width(3.dp))
                                            Text("已抓句", color = colors.cobalt, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(seg.en, color = colors.ink, fontSize = 14.5.sp, lineHeight = 21.sp)
                                if (settings.captionBilingual && seg.zh.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(seg.zh, color = colors.muted, fontSize = 13.sp, lineHeight = 19.sp)
                                }
                            }
                        }
                        if (state.currentEn.isNotBlank()) {
                            item {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Text("LIVE", color = colors.cobalt, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                    Text(state.currentEn, color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    if (settings.captionBilingual && state.currentZh.isNotBlank()) {
                                        Text(state.currentZh, color = colors.muted, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format("%02d:%02d", min, sec)
}
