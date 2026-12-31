package com.echoflow.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.podcast.EpisodeCachePipeline
import com.echoflow.app.data.podcast.EpisodeCacheTask
import com.echoflow.app.data.podcast.TranscriptHelper
import com.echoflow.app.service.EchoPlaybackService
import com.echoflow.app.service.PlaybackSnapshot
import com.echoflow.app.ui.theme.EchoTheme
import kotlin.math.abs

private val WAVE_HEIGHTS = floatArrayOf(
    0.18f, 0.28f, 0.42f, 0.30f, 0.56f, 0.72f, 0.48f, 0.34f, 0.64f, 0.88f,
    0.66f, 0.40f, 0.54f, 0.96f, 0.78f, 0.52f, 0.38f, 0.70f, 0.92f, 0.60f,
    0.44f, 0.82f, 1.00f, 0.74f, 0.50f, 0.68f, 0.86f, 0.58f, 0.36f, 0.76f,
    0.62f, 0.46f, 0.80f, 0.54f, 0.38f, 0.48f, 0.30f, 0.20f
)

/**
 * 全局常驻悬浮播放器（暗色发光月相 / 亮色晨曦暖日 + Soundscape 对称光波进度条）。
 * 严格拆分为 5 个极简低寄存器组件，彻底杜绝 Compose VerifyError。
 */
@Composable
fun GlobalMiniPlayerOverlay(
    playback: PlaybackSnapshot,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onOpenTranscript: () -> Unit,
    onSpeedPersist: (Float) -> Unit,
    onRequestBilingualCache: (() -> Unit)? = null,
    onOpenFullScreenLyrics: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isDark = EchoTheme.colors.isDark
    val durationMs = playback.durationMs.coerceAtLeast(1000)
    val progress = (playback.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    var showSpeedSlider by remember { mutableStateOf(false) }
    val allTasks by EpisodeCachePipeline.tasks.collectAsState()
    val activeCacheTask = remember(allTasks, playback.audioSource, playback.title) {
        allTasks[playback.audioSource] ?: allTasks.values.firstOrNull { it.title == playback.title && playback.title.isNotBlank() }
    }
    val isCacheWorking = activeCacheTask != null &&
        (activeCacheTask.phase == com.echoflow.app.data.podcast.CacheTaskPhase.DOWNLOADING ||
            activeCacheTask.phase == com.echoflow.app.data.podcast.CacheTaskPhase.GENERATING)
    val effectiveBilingual = playback.bilingualMode && playback.hasBilingualTranscript && !isCacheWorking
    val parsedSegs = remember(playback.transcriptJson) { TranscriptHelper.parseSegments(playback.transcriptJson) }
    val currentSeg = parsedSegs.getOrNull(playback.activeSegIdx)
    val collapsedLyricLine = if (playback.isPlaying && currentSeg != null && !isCacheWorking) {
        if (currentSeg.zh.isNotBlank() && effectiveBilingual) currentSeg.zh else currentSeg.en
    } else null

    Box(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = 0.84f, stiffness = 420f))
    ) {
        AnimatedContent(
            targetState = expanded,
            transitionSpec = {
                (fadeIn(tween(190))) togetherWith (fadeOut(tween(120)))
            },
            label = "mini_player_morph"
        ) { isExpanded ->
            if (!isExpanded) {
                MiniPlayerCollapsedBar(
                    isDark = isDark,
                    title = playback.title.ifBlank { "Echo FM" },
                    bilingualMode = effectiveBilingual,
                    isPlaying = playback.isPlaying,
                    isLoading = playback.isLoading,
                    progress = progress,
                    statusText = when {
                        playback.isLoading -> "缓冲中…"
                        !playback.errorMessage.isNullOrBlank() -> playback.errorMessage
                        else -> playback.sandwichStatus ?: playback.companionStatus ?: activeCacheTask?.statusText ?: collapsedLyricLine
                    },
                    onExpand = { onExpandedChange(true) },
                    onToggleMode = {
                        val wantBilingual = !effectiveBilingual
                        if (wantBilingual && (!playback.hasBilingualTranscript || isCacheWorking)) {
                            EchoPlaybackService.setBilingualMode(context, false)
                            onRequestBilingualCache?.invoke()
                        } else {
                            EchoPlaybackService.setBilingualMode(context, wantBilingual)
                        }
                    },
                    onTogglePlay = { EchoPlaybackService.togglePlayPause(context) }
                )
            } else {
                MiniPlayerExpandedCard(
                    isDark = isDark,
                    playback = playback,
                    progress = progress,
                    effectiveBilingual = effectiveBilingual,
                    cacheTask = activeCacheTask,
                    showSpeedSlider = showSpeedSlider,
                    onCollapse = {
                        showSpeedSlider = false
                        onExpandedChange(false)
                    },
                    onSeekFraction = { frac ->
                        EchoPlaybackService.seekTo(context, (frac * durationMs).toInt())
                    },
                    onSeekToMs = { targetMs ->
                        EchoPlaybackService.seekTo(context, targetMs)
                    },
                    onOpenFullScreenLyrics = { onOpenFullScreenLyrics?.invoke() },
                    onRequestCache = { onRequestBilingualCache?.invoke() },
                    onSetMode = { bilingual ->
                        if (bilingual && (!playback.hasBilingualTranscript || isCacheWorking)) {
                            EchoPlaybackService.setBilingualMode(context, false)
                            onRequestBilingualCache?.invoke()
                        } else {
                            EchoPlaybackService.setBilingualMode(context, bilingual)
                        }
                    },
                    onRewind5s = { EchoPlaybackService.rewindSeconds(context, 5) },
                    onTogglePlay = { EchoPlaybackService.togglePlayPause(context) },
                    onTriggerSandwich = { EchoPlaybackService.triggerSandwich(context) },
                    onToggleSpeedSlider = { showSpeedSlider = !showSpeedSlider },
                    onSpeedChange = { newSpeed ->
                        EchoPlaybackService.setSpeed(context, newSpeed)
                        onSpeedPersist(newSpeed)
                    },
                    onOpenTranscript = {
                        showSpeedSlider = false
                        onExpandedChange(false)
                        onOpenTranscript()
                    }
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerCollapsedBar(
    isDark: Boolean,
    title: String,
    bilingualMode: Boolean,
    isPlaying: Boolean,
    isLoading: Boolean,
    progress: Float,
    statusText: String?,
    onExpand: () -> Unit,
    onToggleMode: () -> Unit,
    onTogglePlay: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val playInteraction = remember { MutableInteractionSource() }
    val bg = if (isDark) Color(0xE614162A) else Color(0xEBFFFFFF)
    val rim = if (isDark) Color(0x2EFFFFFF) else Color(0xEBFFFFFF)
    val ink = if (isDark) Color(0xFFF4F5FB) else Color(0xFF121826)
    val muted = if (isDark) Color(0xFF9CA3C4) else Color(0xFF5D687E)
    val accent = if (isDark) Color(0xFFE8C99B) else Color(0xFF2B5CE6)
    val pillBg = if (isDark) Color(0x29E8C99B) else Color(0x1A2B5CE6)
    val playBg = if (isDark) Color(0xFFEED3A8) else Color(0xFF121826)
    val playInk = if (isDark) Color(0xFF16142A) else Color.White

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (isDark) 18.dp else 14.dp,
                shape = RoundedCornerShape(20.dp),
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.14f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.62f else 0.16f)
            )
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .border(0.6.dp, rim, RoundedCornerShape(20.dp))
            .clickable(onClick = onExpand)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CelestialPhaseOrbCanvas(
                isDark = isDark,
                progress = progress,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusText ?: if (bilingualMode) "中英伴听" else "纯英精听",
                    color = if (statusText != null) accent else muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .height(28.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .clickable(onClick = onToggleMode)
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (bilingualMode) "中英" else "纯英",
                    color = accent,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .pressScale(playInteraction, 0.88f)
                    .clip(CircleShape)
                    .background(playBg)
                    .clickable(
                        interactionSource = playInteraction,
                        indication = null
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePlay()
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = playInk,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        tint = playInk,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        // 底部极细进度光丝
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .height(2.dp)
                .clip(CircleShape)
                .background(if (isDark) Color(0x28FFFFFF) else Color(0x18121826))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0.01f, 1f))
                    .height(2.dp)
                    .background(accent)
            )
        }
    }
}

@Composable
private fun MiniPlayerExpandedCard(
    isDark: Boolean,
    playback: PlaybackSnapshot,
    progress: Float,
    effectiveBilingual: Boolean,
    cacheTask: EpisodeCacheTask?,
    showSpeedSlider: Boolean,
    onCollapse: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onSeekToMs: (Int) -> Unit,
    onOpenFullScreenLyrics: () -> Unit,
    onRequestCache: () -> Unit,
    onSetMode: (Boolean) -> Unit,
    onRewind5s: () -> Unit,
    onTogglePlay: () -> Unit,
    onTriggerSandwich: () -> Unit,
    onToggleSpeedSlider: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onOpenTranscript: () -> Unit
) {
    val bgBrush = if (isDark) {
        Brush.verticalGradient(listOf(Color(0xF716172E), Color(0xFA0F1120)))
    } else {
        Brush.verticalGradient(listOf(Color(0xF7EEF5FF), Color(0xFAFFF7EE)))
    }
    val rim = if (isDark) Color(0x3DFFFFFF) else Color(0xF5FFFFFF)
    val ink = if (isDark) Color(0xFFF4F5FB) else Color(0xFF121826)
    val muted = if (isDark) Color(0xFF9CA3C4) else Color(0xFF5D687E)
    val accent = if (isDark) Color(0xFFE8C99B) else Color(0xFF2B5CE6)
    val pillBg = if (isDark) Color(0x18FFFFFF) else Color(0xB8FFFFFF)
    val playBrush = if (isDark) {
        Brush.linearGradient(listOf(Color(0xFFFFF3DC), Color(0xFFE4BE8A)))
    } else {
        Brush.linearGradient(listOf(Color(0xFF1E2538), Color(0xFF0D111C)))
    }
    val playInk = if (isDark) Color(0xFF16142A) else Color.White
    // 展开态不再重复显示 companionStatus 中文两行，避免与下方字幕卡重复拥挤
    val liveStatus = when {
        playback.isLoading -> "缓冲中…"
        !playback.errorMessage.isNullOrBlank() -> playback.errorMessage
        else -> playback.sandwichStatus
    }
    val haptic = LocalHapticFeedback.current
    val expandedPlayInteraction = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 24.dp,
                shape = RoundedCornerShape(28.dp),
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.65f else 0.18f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.72f else 0.22f)
            )
            .clip(RoundedCornerShape(28.dp))
            .background(bgBrush)
            .border(0.75.dp, rim, RoundedCornerShape(28.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* 消费点击，避免穿透 */ }
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        val latestOnCollapse by rememberUpdatedState(onCollapse)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    var totalDrag = 0f
                    detectVerticalDragGestures(
                        onDragStart = { totalDrag = 0f },
                        onVerticalDrag = { _, dragAmount ->
                            if (dragAmount > 0f) totalDrag += dragAmount
                        },
                        onDragEnd = {
                            if (totalDrag > 96f) latestOnCollapse()
                            totalDrag = 0f
                        }
                    )
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CelestialPhaseOrbCanvas(
                isDark = isDark,
                progress = progress,
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(20.dp))
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = playback.title.ifBlank { "Echo FM" },
                    color = ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!liveStatus.isNullOrBlank()) {
                    Text(
                        text = liveStatus,
                        color = accent,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .clickable(onClick = onCollapse),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "收起", tint = muted, modifier = Modifier.size(18.dp))
            }
        }

        // 清爽单句双语卡（不截断 "..."），轻点进入整屏大字滚动字幕页
        MiniPlayerLyricsBox(
            isDark = isDark,
            transcriptJson = playback.transcriptJson,
            activeSegIdx = playback.activeSegIdx,
            cacheTask = cacheTask,
            onOpenFullScreen = onOpenFullScreenLyrics,
            onRequestCache = onRequestCache
        )

        // 对称光波进度条（拖动时 60fps 预览，松手或点按时只发一次精准跳转）
        var draggingFraction by remember(playback.audioSource) { mutableStateOf<Float?>(null) }
        val durationMs = playback.durationMs.coerceAtLeast(1000)
        val displayProgress = draggingFraction ?: progress
        val displayPosMs = if (draggingFraction != null) {
            (draggingFraction!! * durationMs).toInt()
        } else {
            playback.positionMs
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SymmetricWaveformScrubber(
                progress = displayProgress,
                isDark = isDark,
                onDragPreview = { draggingFraction = it },
                onSeekFraction = { frac ->
                    draggingFraction = null
                    onSeekFraction(frac)
                },
                modifier = Modifier.fillMaxWidth().height(42.dp)
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmtMmSs(displayPosMs), color = muted, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                Text(fmtMmSs(playback.durationMs), color = muted, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
            }
        }

        // 二选一核心模式胶囊（无多余小字）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(pillBg)
                .padding(3.dp)
        ) {
            listOf(true to "中英伴听", false to "纯英精听").forEach { (isBilingual, label) ->
                val active = effectiveBilingual == isBilingual
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(if (active) (if (isDark) Color(0xFFF4F5FB) else Color(0xFF121826)) else Color.Transparent)
                        .clickable { onSetMode(isBilingual) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (active) (if (isDark) Color(0xFF121326) else Color.White) else muted,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }

        // 三颗核心控键
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .clickable(onClick = onRewind5s),
                contentAlignment = Alignment.Center
            ) {
                Text("-5s", color = ink, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.width(22.dp))
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .pressScale(expandedPlayInteraction, 0.90f)
                    .clip(CircleShape)
                    .background(playBrush)
                    .clickable(
                        interactionSource = expandedPlayInteraction,
                        indication = null
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePlay()
                    },
                contentAlignment = Alignment.Center
            ) {
                if (playback.isLoading) {
                    CircularProgressIndicator(
                        color = playInk,
                        strokeWidth = 2.4.dp,
                        modifier = Modifier.size(22.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playback.isPlaying) "暂停" else "播放",
                        tint = playInk,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(22.dp))
            Row(
                modifier = Modifier
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(if (playback.sandwichStatus != null) accent.copy(alpha = 0.20f) else pillBg)
                    .clickable(onClick = onTriggerSandwich)
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Rounded.Replay5, contentDescription = null, tint = if (playback.sandwichStatus != null) accent else ink, modifier = Modifier.size(16.dp))
                Text("三明治", color = if (playback.sandwichStatus != null) accent else ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        // 可折叠的自由倍速滑块（不删原功能，按需展开）
        AnimatedVisibility(
            visible = showSpeedSlider,
            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
        ) {
            DetentSpeedSlider(speed = playback.speed, onSpeedChange = onSpeedChange)
        }

        // 底部一行：倍速展开按钮 + 完整文稿
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (showSpeedSlider) accent.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable(onClick = onToggleSpeedSlider)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = String.format("%.2fx ▾", playback.speed),
                    color = if (showSpeedSlider) accent else ink,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onOpenTranscript)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("文稿", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun CelestialPhaseOrbCanvas(
    isDark: Boolean,
    progress: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val p = progress.coerceIn(0.05f, 1f)

        if (isDark) {
            val cy = h / 2f
            val r = w * 0.31f
            drawRect(Color(0xFF171934))
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x66FDE0B2), Color(0x288B80F9), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = w * 0.56f
                ),
                radius = w * 0.56f,
                center = Offset(cx, cy)
            )
            // 暗面底球
            drawCircle(color = Color(0xFF1F2342), radius = r, center = Offset(cx, cy))
            // 发光月面（随播放进度由娥眉盈满至满月）
            val fullMoon = Path().apply { addOval(Rect(Offset(cx, cy), r)) }
            val shadowShift = (p * 2f - 0.1f) * r * 1.15f
            val shadowCircle = Path().apply {
                addOval(Rect(Offset(cx - shadowShift, cy), r * 0.98f))
            }
            val litPath = if (p >= 0.94f) {
                fullMoon
            } else {
                Path().apply { op(fullMoon, shadowCircle, PathOperation.Difference) }
            }
            drawPath(
                path = litPath,
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFFFF8E7), Color(0xFFF5DEC0), Color(0xFFCDB498)),
                    center = Offset(cx + r * 0.25f, cy - r * 0.25f),
                    radius = r * 1.25f
                )
            )
            drawCircle(
                color = Color(0x38FFF5E0),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx())
            )
        } else {
            val horizonY = h * 0.68f
            val sunR = w * 0.22f
            val sunY = h * 0.72f - p * h * 0.30f
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFFCFE2FF), Color(0xFFEDF3FF), Color(0xFFFFE4C8))
                )
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xB8FFC682), Color(0x5CFED7B4), Color.Transparent),
                    center = Offset(cx, sunY),
                    radius = w * 0.56f
                ),
                radius = w * 0.56f,
                center = Offset(cx, sunY)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFFFFDF5), Color(0xFFFFD39E), Color(0xFFF5A572)),
                    center = Offset(cx, sunY - sunR * 0.2f),
                    radius = sunR * 1.15f
                ),
                radius = sunR,
                center = Offset(cx, sunY)
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xE0EBF3FF), Color(0xEBC4D6F8)),
                    startY = horizonY,
                    endY = h
                ),
                topLeft = Offset(0f, horizonY),
                size = Size(w, h - horizonY)
            )
            drawLine(
                color = Color.White.copy(alpha = 0.88f),
                start = Offset(w * 0.12f, horizonY),
                end = Offset(w * 0.88f, horizonY),
                strokeWidth = 1.dp.toPx()
            )
            if (w >= 50f) {
                drawRoundRect(
                    color = Color(0x7AFFC082),
                    topLeft = Offset(cx - sunR * 0.72f, horizonY + h * 0.05f),
                    size = Size(sunR * 1.44f, h * 0.032f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
            }
        }
    }
}

@Composable
private fun SymmetricWaveformScrubber(
    progress: Float,
    isDark: Boolean,
    onDragPreview: (Float?) -> Unit,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = if (isDark) Color(0xFFE8C99B) else Color(0xFF2B5CE6)
    val headColor = if (isDark) Color(0xFFFFF6E3) else Color(0xFF1D4ED8)
    val restColor = if (isDark) Color(0x3DC4CCF0) else Color(0x26111826)
    val latestOnSeek by rememberUpdatedState(onSeekFraction)
    val latestOnPreview by rememberUpdatedState(onDragPreview)
    var localDrag by remember { mutableStateOf<Float?>(null) }

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        latestOnSeek((offset.x / size.width).coerceIn(0f, 1f))
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (size.width > 0) {
                            val f = (offset.x / size.width).coerceIn(0f, 1f)
                            localDrag = f
                            latestOnPreview(f)
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (size.width > 0) {
                            val f = (change.position.x / size.width).coerceIn(0f, 1f)
                            localDrag = f
                            latestOnPreview(f)
                        }
                    },
                    onDragEnd = {
                        val finalFrac = localDrag
                        localDrag = null
                        latestOnPreview(null)
                        if (finalFrac != null) {
                            latestOnSeek(finalFrac)
                        }
                    },
                    onDragCancel = {
                        localDrag = null
                        latestOnPreview(null)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.minDimension <= 1f) return@Canvas
            val activeProgress = localDrag ?: progress
            val count = WAVE_HEIGHTS.size
            val slot = size.width / count
            val barW = (slot * 0.56f).coerceAtLeast(2.dp.toPx())
            val activeIdx = (activeProgress * count).toInt()
            val cy = size.height / 2f

            WAVE_HEIGHTS.forEachIndexed { idx, amp ->
                val barH = (size.height * (0.20f + amp * 0.76f))
                val x = idx * slot + (slot - barW) / 2f
                val color = when {
                    abs(idx - activeIdx) <= 1 && idx <= activeIdx -> headColor
                    idx <= activeIdx -> activeColor
                    else -> restColor
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, cy - barH / 2f),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                )
            }
        }
    }
}

private fun fmtMmSs(ms: Int): String {
    val sec = (ms / 1000).coerceAtLeast(0)
    return String.format("%02d:%02d", sec / 60, sec % 60)
}
