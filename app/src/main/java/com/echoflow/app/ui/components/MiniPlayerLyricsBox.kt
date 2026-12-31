package com.echoflow.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.podcast.CacheTaskPhase
import com.echoflow.app.data.podcast.EpisodeCacheTask
import com.echoflow.app.data.podcast.TranscriptHelper

/**
 * 音乐软件风双语实时字幕视窗（独立低寄存器组件）：
 * - 有精准字幕时：自动滚动居中高亮当前英文 + 中文，点击任意一句直接跳转播放；
 * - 缓存/生成中：展示实时进度条胶囊；
 * - 未缓存时：精致单行引导胶囊，轻点后台同步缓存+生成双语。
 */
@Composable
fun MiniPlayerLyricsBox(
    isDark: Boolean,
    transcriptJson: String,
    activeSegIdx: Int,
    cacheTask: EpisodeCacheTask?,
    onSeekToMs: (Int) -> Unit,
    onRequestCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    val segments = remember(transcriptJson) { TranscriptHelper.parseSegments(transcriptJson) }
    val ink = if (isDark) Color(0xFFF4F5FB) else Color(0xFF121826)
    val accent = if (isDark) Color(0xFFE8C99B) else Color(0xFF2B5CE6)
    val pillBg = if (isDark) Color(0x1CFFFFFF) else Color(0xB8FFFFFF)

    if (segments.isEmpty()) {
        val isWorking = cacheTask != null &&
            (cacheTask.phase == CacheTaskPhase.DOWNLOADING || cacheTask.phase == CacheTaskPhase.GENERATING)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(pillBg)
                .clickable(enabled = !isWorking, onClick = onRequestCache)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isWorking) {
                val p = cacheTask!!.progress
                if (p >= 0f) {
                    CircularProgressIndicator(
                        progress = { p },
                        color = accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(15.dp)
                    )
                } else {
                    CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Text(
                    text = cacheTask.statusText,
                    color = accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text(
                    text = if (cacheTask?.phase == CacheTaskPhase.ERROR) "点击重试缓存双语字幕" else "一键缓存 · 开启双语实时字幕与伴读",
                    color = accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        return
    }

    val listState = rememberLazyListState()
    LaunchedEffect(activeSegIdx, segments.size) {
        if (activeSegIdx in segments.indices) {
            val target = (activeSegIdx - 1).coerceAtLeast(0)
            runCatching { listState.animateScrollToItem(target) }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(126.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isDark) Color(0x14FFFFFF) else Color(0x88FFFFFF))
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // 上下边缘柔和渐变淡出（Apple Music 歌词视窗质感）
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.16f to Color.Black,
                        0.84f to Color.Black,
                        1f to Color.Transparent
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(segments) { idx, seg ->
                val isCurrent = idx == activeSegIdx
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSeekToMs(seg.startMs.toInt()) }
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = seg.en,
                        color = ink.copy(alpha = if (isCurrent) 0.98f else 0.36f),
                        fontSize = if (isCurrent) 13.5.sp else 12.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (seg.zh.isNotBlank()) {
                        Text(
                            text = seg.zh,
                            color = if (isCurrent) accent else ink.copy(alpha = 0.28f),
                            fontSize = if (isCurrent) 12.sp else 11.sp,
                            fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        // 生成中时在右上角显示轻量百分比徽章（不遮挡已有歌词！）
        if (cacheTask != null && cacheTask.phase == CacheTaskPhase.GENERATING && cacheTask.progress >= 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(if (isDark) Color(0xCC16182C) else Color(0xE6FFFFFF))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "双语 ${(cacheTask.progress * 100).toInt()}%",
                    color = accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
