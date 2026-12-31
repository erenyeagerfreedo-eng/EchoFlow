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
 * - 未缓存完成时（或生成中）：展示精致进度胶囊或一键缓存按钮，绝不展示残缺碎句；
 * - 已完成时：柔和圆角高亮底衬 + 高对比英文/中文 + 自动滚动居中 + 点击任意句跳播。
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
    val isWorking = cacheTask != null &&
        (cacheTask.phase == CacheTaskPhase.DOWNLOADING || cacheTask.phase == CacheTaskPhase.GENERATING)

    if (segments.isEmpty() || isWorking) {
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
            if (isWorking && cacheTask != null) {
                val p = cacheTask.progress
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

    val safeActive = activeSegIdx.coerceIn(0, segments.lastIndex)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeActive)
    LaunchedEffect(safeActive, segments.size) {
        runCatching { listState.animateScrollToItem(safeActive) }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isDark) Color(0x14FFFFFF) else Color(0x88FFFFFF))
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.06f to Color.Black,
                        0.94f to Color.Black,
                        1f to Color.Transparent
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(segments) { idx, seg ->
                val isCurrent = idx == safeActive
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isCurrent) accent.copy(alpha = if (isDark) 0.16f else 0.10f)
                            else Color.Transparent
                        )
                        .clickable { onSeekToMs(seg.startMs.toInt()) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = seg.en,
                        color = ink.copy(alpha = if (isCurrent) 1.0f else 0.42f),
                        fontSize = if (isCurrent) 14.sp else 12.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        lineHeight = 19.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (seg.zh.isNotBlank()) {
                        Text(
                            text = seg.zh,
                            color = if (isCurrent) accent else ink.copy(alpha = 0.34f),
                            fontSize = if (isCurrent) 12.5.sp else 11.sp,
                            fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                            lineHeight = 17.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
