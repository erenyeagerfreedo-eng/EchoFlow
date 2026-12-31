package com.echoflow.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.podcast.TranscriptHelper
import com.echoflow.app.service.EchoPlaybackService
import com.echoflow.app.service.PlaybackSnapshot
import com.echoflow.app.ui.theme.EchoTheme

/**
 * 网易云 / Apple Music 风整屏大字双语滚动字幕页（独立低寄存器组件）：
 * 空间宽松绝不截断，当前句居中高亮，点击任意一句直接跳转播放。
 */
@Composable
fun FullScreenLyricsSheet(
    playback: PlaybackSnapshot,
    onClose: () -> Unit,
    onToggleMode: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val isDark = EchoTheme.colors.isDark
    val bgBrush = if (isDark) {
        Brush.verticalGradient(listOf(Color(0xFF141830), Color(0xFF0A0D18)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEEF4FF), Color(0xFFFFF8F0)))
    }
    val ink = if (isDark) Color(0xFFF4F6FB) else Color(0xFF121826)
    val muted = if (isDark) Color(0xFF98A3C4) else Color(0xFF5D687E)
    val accent = if (isDark) Color(0xFFE8C99B) else Color(0xFF2B5CE6)
    val pillBg = if (isDark) Color(0x1EFFFFFF) else Color(0xB8FFFFFF)

    val segments = remember(playback.transcriptJson) { TranscriptHelper.parseSegments(playback.transcriptJson) }
    val safeActive = if (segments.isEmpty()) 0 else playback.activeSegIdx.coerceIn(0, segments.lastIndex)
    val durationMs = playback.durationMs.coerceAtLeast(1000)
    val effectiveBilingual = playback.bilingualMode && playback.hasBilingualTranscript

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (safeActive - 2).coerceAtLeast(0))
    LaunchedEffect(safeActive, segments.size) {
        if (segments.isNotEmpty()) {
            val target = (safeActive - 2).coerceAtLeast(0)
            runCatching { listState.animateScrollToItem(target) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 顶部栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "收起", tint = ink, modifier = Modifier.size(22.dp))
            }
            Text(
                text = playback.title.ifBlank { "双语字幕" },
                color = ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (effectiveBilingual) accent.copy(alpha = 0.2f) else pillBg)
                    .clickable { onToggleMode(!effectiveBilingual) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (effectiveBilingual) "中英伴听" else "纯英精听",
                    color = if (effectiveBilingual) accent else muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // 整屏宽松双语歌词列表
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = 36.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            itemsIndexed(segments) { idx, seg ->
                val isCurrent = idx == safeActive
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isCurrent) accent.copy(alpha = if (isDark) 0.14f else 0.09f) else Color.Transparent)
                        .clickable { EchoPlaybackService.seekTo(context, seg.startMs.toInt()) }
                        .padding(horizontal = 14.dp, vertical = if (isCurrent) 12.dp else 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = seg.en,
                        color = ink.copy(alpha = if (isCurrent) 1f else 0.42f),
                        fontSize = if (isCurrent) 19.sp else 15.5.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        lineHeight = if (isCurrent) 27.sp else 22.sp
                    )
                    if (seg.zh.isNotBlank()) {
                        Text(
                            text = seg.zh,
                            color = if (isCurrent) accent else ink.copy(alpha = 0.34f),
                            fontSize = if (isCurrent) 16.sp else 13.5.sp,
                            fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                            lineHeight = 23.sp
                        )
                    }
                }
            }
        }

        // 底部紧凑播控条（拖动预览，松手一次性精准跳转）
        var draggingFraction by remember(playback.audioSource) { mutableStateOf<Float?>(null) }
        val sliderValue = draggingFraction ?: (playback.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val displayPosMs = if (draggingFraction != null) {
            (draggingFraction!! * durationMs).toInt()
        } else {
            playback.positionMs
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Slider(
                value = sliderValue,
                onValueChange = { frac -> draggingFraction = frac.coerceIn(0f, 1f) },
                onValueChangeFinished = {
                    val target = draggingFraction
                    draggingFraction = null
                    if (target != null) {
                        EchoPlaybackService.seekTo(context, (target * durationMs).toInt())
                    }
                },
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = ink.copy(alpha = 0.16f)
                ),
                modifier = Modifier.fillMaxWidth().height(28.dp)
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmtTime(displayPosMs), color = muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(fmtTime(durationMs), color = muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(pillBg)
                        .clickable { EchoPlaybackService.rewindSeconds(context, 5) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("-5s", color = ink, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(modifier = Modifier.width(24.dp))
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(if (isDark) Color(0xFFEED3A8) else Color(0xFF121826))
                        .clickable { EchoPlaybackService.togglePlayPause(context) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playback.isPlaying) "暂停" else "播放",
                        tint = if (isDark) Color(0xFF16142A) else Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.width(24.dp))
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(CircleShape)
                        .background(if (playback.sandwichStatus != null) accent.copy(alpha = 0.22f) else pillBg)
                        .clickable { EchoPlaybackService.triggerSandwich(context) }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.Replay5, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
                    Text("三明治", color = ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private fun fmtTime(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return String.format("%02d:%02d", total / 60, total % 60)
}
