package com.echoflow.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.podcast.CacheTaskPhase
import com.echoflow.app.data.podcast.EpisodeCacheTask
import com.echoflow.app.data.podcast.TranscriptHelper

/**
 * 悬浮播放器清爽单句字幕卡（不硬塞窄滚动框、不截断 "..."）：
 * 完整展示当前 1 句英文 + 中文，轻点直接展开网易云/Apple Music 风全屏双语字幕页。
 */
@Composable
fun MiniPlayerLyricsBox(
    isDark: Boolean,
    transcriptJson: String,
    activeSegIdx: Int,
    cacheTask: EpisodeCacheTask?,
    onOpenFullScreen: () -> Unit,
    onRequestCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    val segments = remember(transcriptJson) { TranscriptHelper.parseSegments(transcriptJson) }
    val ink = if (isDark) Color(0xFFF4F5FB) else Color(0xFF121826)
    val accent = if (isDark) Color(0xFFE8C99B) else Color(0xFF2B5CE6)
    val cardBg = if (isDark) Color(0x17FFFFFF) else Color(0xA6FFFFFF)
    val isWorking = cacheTask != null &&
        (cacheTask.phase == CacheTaskPhase.DOWNLOADING || cacheTask.phase == CacheTaskPhase.GENERATING)

    if (segments.isEmpty() || isWorking) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(cardBg)
                .clickable(enabled = !isWorking, onClick = onRequestCache)
                .padding(horizontal = 12.dp, vertical = 10.dp),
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
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text(
                    text = if (cacheTask?.phase == CacheTaskPhase.ERROR) "点击重试缓存双语字幕" else "一键缓存 · 开启双语字幕与伴读",
                    color = accent,
                    fontSize = 12.sp,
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
    val curSeg = segments[safeActive]

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .clickable(onClick = onOpenFullScreen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = curSeg.en,
                color = ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 20.sp,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Rounded.OpenInFull,
                contentDescription = "全屏字幕",
                tint = ink.copy(alpha = 0.42f),
                modifier = Modifier.padding(top = 2.dp).size(15.dp)
            )
        }
        if (curSeg.zh.isNotBlank()) {
            Text(
                text = curSeg.zh,
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 19.sp
            )
        }
    }
}
