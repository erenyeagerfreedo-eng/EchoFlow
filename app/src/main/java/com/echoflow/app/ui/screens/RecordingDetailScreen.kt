package com.echoflow.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.echoflow.app.data.audio.ChineseVoiceSpeaker
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.caption.AudioSliceTranscriber
import com.echoflow.app.data.caption.TranscriptFormatter
import com.echoflow.app.data.caption.TranscriptSegment
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.podcast.ShadowingRecorder
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.service.EchoPlaybackBus
import com.echoflow.app.service.EchoPlaybackService
import com.echoflow.app.ui.components.DetentSpeedSlider
import com.echoflow.app.ui.components.MorphingSearchPill
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File

@Composable
fun RecordingDetailScreen(
    entry: AudioEntryEntity,
    settings: AppSettings,
    dao: EchoDao,
    tts: TtsSpeaker,
    onBack: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val segments = remember(entry.id, entry.transcriptJson) {
        mutableStateListOf<TranscriptSegment>().apply {
            addAll(parseTranscriptSegments(entry.transcriptJson))
        }
    }
    var segToDelete by remember { mutableStateOf<TranscriptSegment?>(null) }
    var preparingBilingual by remember { mutableStateOf(false) }
    var prepProgressPct by remember { mutableIntStateOf(0) }
    var prepProgressText by remember { mutableStateOf("") }
    val apiClient = remember { AiApiClient(dao, com.echoflow.app.data.settings.SettingsRepository(context)) }
    val chineseSpeaker = remember { ChineseVoiceSpeaker(context, settings.externalTtsPackage) }
    val isRemoteUrl = entry.audioPathOrUrl.startsWith("http")
    val hasMediaSource = remember(entry.audioPathOrUrl) {
        isRemoteUrl || (entry.audioPathOrUrl.startsWith("/") && File(entry.audioPathOrUrl).exists())
    }

    val playback by EchoPlaybackBus.state.collectAsState()
    val isCurrentServiceTrack = hasMediaSource && playback.audioSource == entry.audioPathOrUrl

    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var onlyGrabbed by remember { mutableStateOf(false) }
    var blindMode by remember { mutableStateOf(false) }
    val revealedIndices = remember { mutableStateListOf<Int>() }
    var loopCurrentSeg by remember { mutableStateOf(isCurrentServiceTrack && playback.loopCurrentSeg) }
    var activeSegIdx by remember { mutableIntStateOf(if (isCurrentServiceTrack) playback.activeSegIdx else 0) }
    var speed by remember { mutableFloatStateOf(if (isCurrentServiceTrack) playback.speed else settings.ttsSpeed) }

    var ttsPlaying by remember { mutableStateOf(false) }
    var ttsSandwichStatus by remember { mutableStateOf<String?>(null) }

    val isPlaying = if (hasMediaSource) (isCurrentServiceTrack && playback.isPlaying) else ttsPlaying
    val positionMs = if (isCurrentServiceTrack) playback.positionMs else 0
    val durationMs = if (isCurrentServiceTrack && playback.durationMs > 0) playback.durationMs else entry.durationMs.toInt().coerceAtLeast(1000)
    val sandwichStatus = if (isCurrentServiceTrack) playback.sandwichStatus else ttsSandwichStatus

    LaunchedEffect(playback.errorMessage, isCurrentServiceTrack) {
        if (isCurrentServiceTrack && !playback.errorMessage.isNullOrBlank()) {
            onShowToast(playback.errorMessage!!)
        }
    }
    LaunchedEffect(playback.revealedSegIndices, isCurrentServiceTrack) {
        if (isCurrentServiceTrack) {
            playback.revealedSegIndices.forEach { idx ->
                if (idx !in revealedIndices) revealedIndices.add(idx)
            }
        }
    }
    LaunchedEffect(playback.activeSegIdx, isCurrentServiceTrack) {
        if (isCurrentServiceTrack) activeSegIdx = playback.activeSegIdx
    }

    val shadowRecorder = remember { ShadowingRecorder(scope) }
    var isRecordingShadow by remember { mutableStateOf(false) }
    val shadowFile = remember { File(context.filesDir, "shadow/shadow_latest.wav") }
    var isComparing by remember { mutableStateOf(false) }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            EchoPlaybackService.pauseForShadowing()
            isRecordingShadow = true
            shadowRecorder.start(shadowFile) { err ->
                isRecordingShadow = false
                onShowToast(err)
            }
        } else {
            onShowToast("需要麦克风权限才能跟读录音")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            shadowRecorder.stop()
            chineseSpeaker.shutdown()
        }
    }

    val filtered = remember(segments, searchQuery, onlyGrabbed) {
        val q = searchQuery.trim().lowercase()
        segments.filter { seg ->
            val starOk = !onlyGrabbed || seg.isGrabbed
            val qOk = q.isEmpty() || seg.en.lowercase().contains(q) || seg.zh.lowercase().contains(q)
            starOk && qOk
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(colors.canvas)) {
        RecordingDetailHeader(
            title = entry.title,
            subtitle = entry.subtitle,
            searchExpanded = searchExpanded,
            searchQuery = searchQuery,
            onBack = onBack,
            onExpandedChange = { searchExpanded = it },
            onQueryChange = { searchQuery = it }
        )

        RecordingPlayerCard(
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            hasMediaSource = hasMediaSource,
            speed = speed,
            bilingualMode = segments.any { it.zh.isNotBlank() } && (if (isCurrentServiceTrack) playback.bilingualMode else settings.bilingualCompanion),
            sandwichStatus = sandwichStatus ?: (if (isCurrentServiceTrack) playback.companionStatus else null),
            blindMode = blindMode,
            loopCurrentSeg = loopCurrentSeg,
            isRecordingShadow = isRecordingShadow,
            isComparing = isComparing,
            onToggleBilingual = { next ->
                val hasZh = segments.any { it.zh.isNotBlank() }
                if (next && !hasZh) {
                    EchoPlaybackService.setBilingualMode(context, false)
                    onShowToast("当前单集未缓存双语字幕，已自动切回纯英")
                } else {
                    EchoPlaybackService.setBilingualMode(context, next)
                }
            },
            onTogglePlay = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (hasMediaSource) {
                    if (isCurrentServiceTrack) EchoPlaybackService.togglePlayPause(context)
                    else EchoPlaybackService.loadAndPlay(context, entry, entry.transcriptJson, speed)
                } else if (ttsPlaying) {
                    tts.stop()
                    ttsPlaying = false
                } else {
                    val pairs = segments.map { it.en to it.zh }
                    if (pairs.isNotEmpty()) {
                        ttsPlaying = true
                        tts.setOnStateChanged { ttsPlaying = false }
                        if (settings.bilingualCompanion && pairs.any { it.second.isNotBlank() }) {
                            tts.speakBilingualQueue(
                                pairs = pairs,
                                rateOverride = speed,
                                speakerIdOverride = settings.voiceId,
                                onSpeakChinese = { zh -> chineseSpeaker.speakChineseUnified(zh, settings, tts) }
                            )
                        } else {
                            tts.speakQueue(pairs.map { it.first }, speed, speakerIdOverride = settings.voiceId)
                        }
                    }
                }
            },
            onSeek = { targetMs ->
                if (hasMediaSource && isCurrentServiceTrack) {
                    EchoPlaybackService.seekTo(context, targetMs)
                }
            },
            onTriggerSandwich = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (hasMediaSource) {
                    if (!isCurrentServiceTrack) {
                        EchoPlaybackService.loadAndPlay(context, entry, entry.transcriptJson, speed)
                    }
                    EchoPlaybackService.triggerSandwich(context)
                } else {
                    val seg = segments.getOrNull(activeSegIdx) ?: return@RecordingPlayerCard
                    val capturedIdx = activeSegIdx
                    scope.launch {
                        runTtsSandwichRescue(
                            seg = seg,
                            settings = settings,
                            dao = dao,
                            tts = tts,
                            chineseSpeaker = chineseSpeaker,
                            onStatus = { ttsSandwichStatus = it },
                            onReveal = {
                                if (capturedIdx !in revealedIndices) revealedIndices.add(capturedIdx)
                            }
                        )
                    }
                }
            },
            onToggleBlind = {
                blindMode = !blindMode
                revealedIndices.clear()
            },
            onToggleLoop = {
                loopCurrentSeg = !loopCurrentSeg
                EchoPlaybackService.setLoopCurrentSegment(loopCurrentSeg)
            },
            onToggleShadowRecord = {
                if (isRecordingShadow) {
                    shadowRecorder.stop()
                    isRecordingShadow = false
                    onShowToast("已录下跟读，点右侧「交替对比」听差距")
                } else {
                    val ok = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (ok) {
                        EchoPlaybackService.pauseForShadowing()
                        isRecordingShadow = true
                        shadowRecorder.start(shadowFile) { err ->
                            isRecordingShadow = false
                            onShowToast(err)
                        }
                    } else {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            },
            onAlternatingCompare = {
                if (isComparing) return@RecordingPlayerCard
                if (!shadowFile.exists()) {
                    onShowToast("先按「跟读」录一句你的声音再对比")
                    return@RecordingPlayerCard
                }
                isComparing = true
                scope.launch {
                    try {
                        runAlternatingCompare(
                            context = context,
                            entry = entry,
                            hasMediaSource = hasMediaSource,
                            isCurrentServiceTrack = isCurrentServiceTrack,
                            seg = segments.getOrNull(activeSegIdx),
                            shadowFile = shadowFile,
                            speed = speed
                        )
                    } finally {
                        isComparing = false
                    }
                }
            },
            onSpeedChange = { newSpeed ->
                speed = newSpeed
                if (hasMediaSource && isCurrentServiceTrack) {
                    EchoPlaybackService.setSpeed(context, newSpeed)
                }
            }
        )

        // 本地已缓存音频：未生成显示一键生成；已有字幕时也提供极简「重生成双语」刷新旧碎句
        if (!isRemoteUrl && hasMediaSource) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.surface)
                    .border(0.6.dp, colors.cobalt.copy(alpha = 0.24f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (preparingBilingual) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(prepProgressText.ifBlank { "准备中…" }, color = colors.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        Text("$prepProgressPct%", color = colors.cobalt, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { (prepProgressPct / 100f).coerceIn(0f, 1f) },
                        color = colors.cobalt,
                        trackColor = colors.surfaceSubtle,
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (segments.isEmpty()) "连续听译 + AI 润色双语" else "共 ${segments.size} 句 · 静音谷底吸附",
                            color = colors.muted,
                            fontSize = 12.sp
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (segments.isEmpty()) colors.cobalt else colors.surfaceSubtle)
                                .clickable {
                                    preparingBilingual = true
                                    prepProgressPct = 1
                                    prepProgressText = "连续听译识别中…"
                                    scope.launch {
                                        val res = AudioSliceTranscriber.prepareBilingualTranscript(
                                            context = context,
                                            filePath = entry.audioPathOrUrl,
                                            settings = settings,
                                            apiClient = apiClient,
                                            dao = dao,
                                            onProgress = { pct, msg ->
                                                prepProgressPct = pct
                                                prepProgressText = msg
                                            },
                                            onSegmentsUpdated = { updated ->
                                                val updatedJson = serializeTranscriptSegments(updated)
                                                if (entry.id > 0L) {
                                                    dao.updateAudioTranscript(entry.id, updatedJson)
                                                }
                                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                    EchoPlaybackService.updateLiveTranscriptForMatch(
                                                        localPath = entry.audioPathOrUrl,
                                                        remoteUrl = entry.audioPathOrUrl,
                                                        title = entry.title,
                                                        transcriptJson = updatedJson
                                                    )
                                                    segments.clear()
                                                    segments.addAll(updated)
                                                }
                                            }
                                        )
                                        preparingBilingual = false
                                        res.fold(
                                            onSuccess = { all ->
                                                onShowToast("已生成 ${all.size} 句精准双语，可开启中英伴听")
                                            },
                                            onFailure = { err ->
                                                onShowToast(err.message ?: "生成双语失败")
                                            }
                                        )
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (segments.isEmpty()) "生成精准双语" else "重生成双语",
                                color = if (segments.isEmpty()) androidx.compose.ui.graphics.Color.White else colors.ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        RecordingTranscriptSection(
            segments = segments,
            filtered = filtered,
            isRemoteUrl = isRemoteUrl,
            isCurrentServiceTrack = isCurrentServiceTrack,
            positionMs = positionMs,
            onlyGrabbed = onlyGrabbed,
            blindMode = blindMode,
            revealedIndices = revealedIndices,
            onToggleOnlyGrabbed = { onlyGrabbed = !onlyGrabbed },
            onShowToast = onShowToast,
            onSegmentClick = { idx, seg, obscured ->
                activeSegIdx = idx
                if (obscured) revealedIndices.add(idx)
                if (hasMediaSource) {
                    if (!isCurrentServiceTrack) {
                        EchoPlaybackService.loadAndPlay(context, entry, entry.transcriptJson, speed)
                    }
                    EchoPlaybackService.seekTo(context, seg.startMs.toInt().coerceIn(0, durationMs))
                    if (!EchoPlaybackBus.state.value.isPlaying) {
                        EchoPlaybackService.togglePlayPause(context)
                    }
                } else {
                    tts.speak(seg.en, speed, speakerIdOverride = settings.voiceId)
                }
            },
            onSegmentLongClick = { seg ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                segToDelete = seg
            },
            modifier = Modifier.weight(1f)
        )
    }

    segToDelete?.let { seg ->
        DeleteSegmentDialog(
            segment = seg,
            onConfirm = {
                segToDelete = null
                segments.remove(seg)
                if (entry.id > 0L) {
                    val updatedJson = serializeTranscriptSegments(segments)
                    scope.launch { dao.updateAudioTranscript(entry.id, updatedJson) }
                }
                onShowToast("已删除句子")
            },
            onDismiss = { segToDelete = null }
        )
    }
}

@Composable
private fun RecordingDetailHeader(
    title: String,
    subtitle: String,
    searchExpanded: Boolean,
    searchQuery: String,
    onBack: () -> Unit,
    onExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit
) {
    val colors = EchoTheme.colors
    val topTint by animateColorAsState(
        targetValue = colors.surface,
        animationSpec = tween(350),
        label = "rec_tint"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(topTint)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.ink)
        }
        if (!searchExpanded) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = colors.ink, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(subtitle, color = colors.muted, fontSize = 11.5.sp, maxLines = 1)
            }
        }
        MorphingSearchPill(
            expanded = searchExpanded,
            query = searchQuery,
            placeholder = "搜索英文或中文...",
            onExpandedChange = onExpandedChange,
            onQueryChange = onQueryChange,
            modifier = if (searchExpanded) Modifier.weight(1f).padding(end = 8.dp) else Modifier.padding(end = 8.dp)
        )
    }
}

@Composable
private fun RecordingPlayerCard(
    isPlaying: Boolean,
    positionMs: Int,
    durationMs: Int,
    hasMediaSource: Boolean,
    speed: Float,
    bilingualMode: Boolean,
    sandwichStatus: String?,
    blindMode: Boolean,
    loopCurrentSeg: Boolean,
    isRecordingShadow: Boolean,
    isComparing: Boolean,
    onToggleBilingual: (Boolean) -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Int) -> Unit,
    onTriggerSandwich: () -> Unit,
    onToggleBlind: () -> Unit,
    onToggleLoop: () -> Unit,
    onToggleShadowRecord: () -> Unit,
    onAlternatingCompare: () -> Unit,
    onSpeedChange: (Float) -> Unit
) {
    val colors = EchoTheme.colors
    var showMoreControls by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(colors.surface)
            .border(0.5.dp, colors.hairline, RoundedCornerShape(22.dp))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(colors.ink)
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = colors.canvas,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                var draggingMs by remember(durationMs) { mutableStateOf<Float?>(null) }
                val safeMax = durationMs.toFloat().coerceAtLeast(1f)
                val sliderValue = (draggingMs ?: positionMs.toFloat()).coerceIn(0f, safeMax)
                Slider(
                    value = sliderValue,
                    onValueChange = { draggingMs = it },
                    onValueChangeFinished = {
                        val target = draggingMs
                        draggingMs = null
                        if (target != null) onSeek(target.toInt())
                    },
                    valueRange = 0f..safeMax,
                    enabled = hasMediaSource,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.ink,
                        activeTrackColor = colors.cobalt,
                        inactiveTrackColor = colors.surfaceSubtle
                    ),
                    modifier = Modifier.height(24.dp)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(sliderValue.toLong()), color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    Text(formatTime(durationMs.toLong()), color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .weight(1.4f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSubtle)
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(CircleShape)
                        .background(if (bilingualMode) colors.ink else colors.surfaceSubtle)
                        .clickable { onToggleBilingual(true) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "中英伴听",
                        color = if (bilingualMode) colors.canvas else colors.muted,
                        fontSize = 12.sp,
                        fontWeight = if (bilingualMode) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(CircleShape)
                        .background(if (!bilingualMode) colors.ink else colors.surfaceSubtle)
                        .clickable { onToggleBilingual(false) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "纯英精听",
                        color = if (!bilingualMode) colors.canvas else colors.muted,
                        fontSize = 12.sp,
                        fontWeight = if (!bilingualMode) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
            PlayerActionChip(
                label = "三明治",
                icon = Icons.Rounded.Replay5,
                active = sandwichStatus != null,
                onClick = onTriggerSandwich,
                modifier = Modifier.weight(0.75f)
            )
        }

        sandwichStatus?.let { status ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(status, color = colors.cobalt, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, maxLines = 2)
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { showMoreControls = !showMoreControls }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = String.format("倍速 %.2fx · 更多控制", speed),
                color = colors.muted,
                fontSize = 12.sp
            )
            Icon(
                imageVector = if (showMoreControls) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (showMoreControls) "收起" else "展开",
                tint = colors.subtleInk,
                modifier = Modifier.size(18.dp)
            )
        }

        AnimatedVisibility(
            visible = showMoreControls,
            enter = fadeIn(tween(160)) + expandVertically(tween(200)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(180))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(modifier = Modifier.height(6.dp))
                DetentSpeedSlider(speed = speed, onSpeedChange = onSpeedChange)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayerActionChip(
                        label = if (blindMode) "盲听中" else "盲听",
                        icon = if (blindMode) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        active = blindMode,
                        onClick = onToggleBlind,
                        modifier = Modifier.weight(1f)
                    )
                    PlayerActionChip(
                        label = "循环",
                        icon = Icons.Rounded.RepeatOne,
                        active = loopCurrentSeg,
                        onClick = onToggleLoop,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayerActionChip(
                        label = if (isRecordingShadow) "停录跟读" else "跟读录音",
                        icon = if (isRecordingShadow) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        active = isRecordingShadow,
                        onClick = onToggleShadowRecord,
                        modifier = Modifier.weight(1f)
                    )
                    PlayerActionChip(
                        label = if (isComparing) "对比中..." else "交替对比",
                        icon = Icons.AutoMirrored.Rounded.CompareArrows,
                        active = isComparing,
                        onClick = onAlternatingCompare,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordingTranscriptSection(
    segments: List<TranscriptSegment>,
    filtered: List<TranscriptSegment>,
    isRemoteUrl: Boolean,
    isCurrentServiceTrack: Boolean,
    positionMs: Int,
    onlyGrabbed: Boolean,
    blindMode: Boolean,
    revealedIndices: List<Int>,
    onToggleOnlyGrabbed: () -> Unit,
    onShowToast: (String) -> Unit,
    onSegmentClick: (Int, TranscriptSegment, Boolean) -> Unit,
    onSegmentLongClick: (TranscriptSegment) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current

    Column(modifier = modifier) {
        if (segments.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("全文 ${segments.size} 句", color = colors.subtleInk, fontSize = 11.5.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "复制全文",
                        color = colors.cobalt,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                val full = TranscriptFormatter.formatAll(segments, includeChinese = true)
                                if (full.isNotBlank()) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    clipboard.setText(AnnotatedString(full))
                                    onShowToast("已复制全部 ${segments.size} 句字幕")
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                    Text(
                        text = if (onlyGrabbed) "★ 只看抓句" else "全部句子",
                        color = if (onlyGrabbed) colors.cobalt else colors.muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onToggleOnlyGrabbed)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 36.dp, top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            if (filtered.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (isRemoteUrl) "在线纯英播放 · 缓存后可生成精准双语" else "无匹配字幕",
                            color = colors.muted,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                itemsIndexed(filtered) { idx, seg ->
                    val isCurrent = isCurrentServiceTrack && positionMs in seg.startMs..seg.endMs
                    val obscured = blindMode && idx !in revealedIndices
                    TranscriptSegmentRow(
                        seg = seg,
                        isCurrent = isCurrent,
                        obscured = obscured,
                        onClick = { onSegmentClick(idx, seg, obscured) },
                        onLongClick = { onSegmentLongClick(seg) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TranscriptSegmentRow(
    seg: TranscriptSegment,
    isCurrent: Boolean,
    obscured: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val colors = EchoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isCurrent) colors.accentSoft else colors.surface)
            .border(
                width = if (isCurrent) 0.9.dp else 0.5.dp,
                color = if (isCurrent) colors.cobalt else colors.hairline,
                shape = RoundedCornerShape(16.dp)
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(seg.startMs), color = if (isCurrent) colors.cobalt else colors.subtleInk, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
            if (seg.isGrabbed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Star, contentDescription = null, tint = colors.cobalt, modifier = Modifier.size(12.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("抓句", color = colors.cobalt, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        AnimatedContent(
            targetState = obscured,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
            label = "blind_reveal"
        ) { hide ->
            if (hide) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceSubtle),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text("  盲听遮罩 · 轻点揭晓字幕", color = colors.subtleInk, fontSize = 12.sp)
                }
            } else {
                Column {
                    Text(seg.en, color = colors.ink, fontSize = 14.5.sp, lineHeight = 21.sp)
                    if (seg.zh.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(seg.zh, color = colors.muted, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteSegmentDialog(
    segment: TranscriptSegment,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = EchoTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.muted,
        title = { Text("删除这条句子？", fontWeight = FontWeight.SemiBold) },
        text = { Text(segment.en.take(60)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("删除", color = colors.danger, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.muted)
            }
        }
    )
}

@Composable
private fun PlayerActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(CircleShape)
            .background(if (active) colors.ink else colors.surfaceSubtle)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = if (active) colors.canvas else colors.ink, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text(label, color = if (active) colors.canvas else colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

private suspend fun runTtsSandwichRescue(
    seg: TranscriptSegment,
    settings: AppSettings,
    dao: EchoDao,
    tts: TtsSpeaker,
    chineseSpeaker: ChineseVoiceSpeaker,
    onStatus: (String?) -> Unit,
    onReveal: () -> Unit
) {
    dao.insertVocabCards(
        listOf(
            VocabCardEntity(
                sourceType = "GRABBED",
                word = seg.en.take(44),
                ipa = "",
                zhMeaning = seg.zh.ifBlank { "来自三明治精听标星" },
                exampleEn = seg.en,
                exampleZh = seg.zh,
                isStarred = true
            )
        )
    )
    onStatus("三明治 1/3 · 0.75x 慢速重听")
    tts.speak(seg.en, rateOverride = 0.75f, speakerIdOverride = settings.voiceId)
    delay(3200L)
    onReveal()
    val zhLine = seg.zh.trim()
    if (zhLine.isNotEmpty()) {
        onStatus("三明治 2/3 · $zhLine")
        chineseSpeaker.speakChineseUnified(zhLine, settings, tts)
    } else {
        onStatus("三明治 2/3 · 揭晓原句")
        delay(1200L)
    }
    onStatus("三明治 3/3 · 1.0x 原速复听")
    tts.speak(seg.en, rateOverride = 1.0f, speakerIdOverride = settings.voiceId)
    delay(2500L)
    onStatus(null)
}

private suspend fun runAlternatingCompare(
    context: Context,
    entry: AudioEntryEntity,
    hasMediaSource: Boolean,
    isCurrentServiceTrack: Boolean,
    seg: TranscriptSegment?,
    shadowFile: File,
    speed: Float
) {
    EchoPlaybackService.pauseForShadowing()
    if (hasMediaSource && seg != null) {
        if (!isCurrentServiceTrack) {
            EchoPlaybackService.loadAndPlay(context, entry, entry.transcriptJson, speed)
        }
        EchoPlaybackService.seekTo(context, seg.startMs.toInt())
        if (!EchoPlaybackBus.state.value.isPlaying) EchoPlaybackService.togglePlayPause(context)
        delay((seg.endMs - seg.startMs).coerceIn(1800L, 6000L))
        EchoPlaybackService.pauseForShadowing()
    }
    delay(380L)
    val userPlayer = try {
        MediaPlayer().apply { setDataSource(shadowFile.absolutePath); prepare(); start() }
    } catch (_: Exception) { null }
    if (userPlayer != null) {
        delay(userPlayer.duration.toLong().coerceIn(800L, 8000L))
        try { userPlayer.release() } catch (_: Exception) {}
    }
    delay(380L)
    if (hasMediaSource && seg != null) {
        EchoPlaybackService.seekTo(context, seg.startMs.toInt())
        EchoPlaybackService.togglePlayPause(context)
        delay((seg.endMs - seg.startMs).coerceIn(1800L, 6000L))
        EchoPlaybackService.pauseForShadowing()
    }
}

private fun parseTranscriptSegments(rawJson: String): List<TranscriptSegment> {
    return try {
        val arr = Json.parseToJsonElement(rawJson).jsonArray
        arr.mapIndexedNotNull { idx, elem ->
            val obj = elem.jsonObject
            val en = obj["en"]?.jsonPrimitive?.content ?: return@mapIndexedNotNull null
            val zh = obj["zh"]?.jsonPrimitive?.content ?: ""
            val start = obj["startMs"]?.jsonPrimitive?.longOrNull ?: (idx * 6000L)
            val end = obj["endMs"]?.jsonPrimitive?.longOrNull ?: (start + 5500L)
            val grabbed = obj["isGrabbed"]?.jsonPrimitive?.booleanOrNull ?: false
            val clip = obj["clipPath"]?.jsonPrimitive?.content
            TranscriptSegment(startMs = start, endMs = end, en = en, zh = zh, isGrabbed = grabbed, clipPath = clip)
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return String.format("%02d:%02d", totalSec / 60L, totalSec % 60L)
}

private fun serializeTranscriptSegments(list: List<TranscriptSegment>): String {
    return buildJsonArray {
        list.forEach { seg ->
            add(buildJsonObject {
                put("startMs", seg.startMs)
                put("endMs", seg.endMs)
                put("en", seg.en)
                put("zh", seg.zh)
                put("isGrabbed", seg.isGrabbed)
                seg.clipPath?.let { put("clipPath", it) }
            })
        }
    }.toString()
}
