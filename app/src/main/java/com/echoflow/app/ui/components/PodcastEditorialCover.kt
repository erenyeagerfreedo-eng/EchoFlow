package com.echoflow.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.echoflow.app.data.podcast.PodcastCategory
import com.echoflow.app.data.podcast.PodcastFeed

private enum class EditorialLayout { KINFOLK, MONOCLE, SWISS }

private data class CoverSpec(
    val layout: EditorialLayout,
    val issue: String,
    val region: String,
    val kicker: String,
    val accent: Color,
    val scene: String
)

private fun coverSpecFor(feed: PodcastFeed): CoverSpec = when (feed.id) {
    "a1_slow" -> CoverSpec(EditorialLayout.KINFOLK, "A1", "SLOW", "START", Color(0xFF059669), "botanical")
    "beginner_lang" -> CoverSpec(EditorialLayout.SWISS, "EASY", "US", "LEARN", Color(0xFF0D9488), "latte")
    "slow_shadow" -> CoverSpec(EditorialLayout.MONOCLE, "ECHO", "EN", "SHADOW", Color(0xFF10B981), "blinds")
    "voa_learning" -> CoverSpec(EditorialLayout.SWISS, "VOA", "US", "SLOW", Color(0xFF2563EB), "architecture")
    "bbc_englishwespeak" -> CoverSpec(EditorialLayout.MONOCLE, "UK", "BBC", "IDIOM", Color(0xFFB91C1C), "london")
    "all_ears" -> CoverSpec(EditorialLayout.KINFOLK, "NO. 01", "US", "DAILY", Color(0xFFB45309), "blinds")
    "culips" -> CoverSpec(EditorialLayout.MONOCLE, "ISSUE 14", "US", "LIVING", Color(0xFF6EE7B7), "botanical")
    "espresso" -> CoverSpec(EditorialLayout.SWISS, "08′", "US", "SHORT", Color(0xFF9A3412), "latte")
    "bbc_6min" -> CoverSpec(EditorialLayout.SWISS, "06′", "UK", "BBC", Color(0xFFB91C1C), "rain")
    "bbc_globalnews" -> CoverSpec(EditorialLayout.SWISS, "24H", "UK", "GLOBAL", Color(0xFFDC2626), "citylight")
    "npr_upfirst" -> CoverSpec(EditorialLayout.KINFOLK, "AM·05", "US", "NEWS", Color(0xFF1D4ED8), "architecture")
    "wait_wait" -> CoverSpec(EditorialLayout.MONOCLE, "LIVE", "US", "QUIZ", Color(0xFFF59E0B), "stage")
    "smartless" -> CoverSpec(EditorialLayout.SWISS, "HAHA", "US", "COMEDY", Color(0xFF7C3AED), "spotlight")
    "cbb" -> CoverSpec(EditorialLayout.MONOCLE, "IMPROV", "US", "SHOW", Color(0xFFEC4899), "spotlight")
    "lukes" -> CoverSpec(EditorialLayout.KINFOLK, "NO. 88", "UK", "HUMOUR", Color(0xFF4338CA), "london")
    "fish" -> CoverSpec(EditorialLayout.SWISS, "04", "UK", "FACTS", Color(0xFF0369A1), "stage")
    "conan" -> CoverSpec(EditorialLayout.MONOCLE, "VOL. 09", "US", "TALK", Color(0xFFFCD34D), "spotlight")
    "hard_fork" -> CoverSpec(EditorialLayout.SWISS, "AI", "US", "NYT", Color(0xFF0F766E), "glass")
    "waveform" -> CoverSpec(EditorialLayout.MONOCLE, "STUDIO", "US", "GEAR", Color(0xFF60A5FA), "studio")
    "lex_fridman" -> CoverSpec(EditorialLayout.KINFOLK, "DEEP", "US", "AI", Color(0xFF334155), "dusk")
    "ted_daily" -> CoverSpec(EditorialLayout.SWISS, "TED", "INTL", "IDEAS", Color(0xFFDC2626), "stage")
    "this_american_life" -> CoverSpec(EditorialLayout.KINFOLK, "ACT I", "US", "STORY", Color(0xFFB45309), "dusk")
    "99pi" -> CoverSpec(EditorialLayout.KINFOLK, "99%", "US", "DESIGN", Color(0xFFB45309), "blinds")
    else -> when (feed.category) {
        PodcastCategory.BEGINNER -> CoverSpec(EditorialLayout.KINFOLK, "EASY", "EN", "SLOW", Color(0xFF059669), "botanical")
        PodcastCategory.DAILY -> CoverSpec(EditorialLayout.KINFOLK, "DAILY", "EN", "ECHO", Color(0xFFB45309), "blinds")
        PodcastCategory.NEWS -> CoverSpec(EditorialLayout.SWISS, "NEWS", "EN", "PRESS", Color(0xFFB91C1C), "rain")
        PodcastCategory.TALK -> CoverSpec(EditorialLayout.MONOCLE, "TALK", "EN", "SHOW", Color(0xFFFCD34D), "spotlight")
        PodcastCategory.TECH -> CoverSpec(EditorialLayout.SWISS, "TECH", "EN", "LAB", Color(0xFF0F766E), "glass")
        PodcastCategory.STORIES -> CoverSpec(EditorialLayout.KINFOLK, "STORY", "EN", "READ", Color(0xFF1D4ED8), "dusk")
    }
}

/**
 * 真实杂志装帧播客封面（Kinfolk 留白画册 / Monocle 全出血胶片报头 / Bloomberg 瑞士网格）：
 * - 有官方高清封面图（Apple CDN）时直接套入杂志报头与书脊折痕框架
 * - 离线无图时呈现多层光学散景 / 百叶窗暖光 / 建筑切光画窗，彻底告别单调色块
 */
@Composable
fun PodcastEditorialCover(
    feed: PodcastFeed,
    selected: Boolean,
    artworkUrl: String = feed.artworkUrl,
    modifier: Modifier = Modifier
) {
    val spec = coverSpecFor(feed)
    val shape = RoundedCornerShape(12.dp)
    val words = feed.name.split(" ")
    val headLine = if (words.size >= 2) words.take(2).joinToString(" ") else feed.name
    val tailLine = if (words.size > 2) words.drop(2).joinToString(" ") else feed.level

    Box(
        modifier = modifier
            .shadow(
                elevation = if (selected) 16.dp else 7.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (selected) 0.34f else 0.18f),
                spotColor = Color.Black.copy(alpha = if (selected) 0.38f else 0.22f)
            )
            .clip(shape)
            .border(
                width = if (selected) 1.dp else 0.6.dp,
                color = if (selected) Color.White.copy(alpha = 0.72f) else Color(0x261C1917),
                shape = shape
            )
    ) {
        when (spec.layout) {
            EditorialLayout.KINFOLK -> {
                // 版式 A：骨白纸底 + 衬线大报头 + 内嵌摄影画窗
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFF6F2EA))
                        .padding(start = 13.dp, end = 9.dp, top = 9.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = spec.issue,
                                color = Color(0xFF57534E),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 8.sp,
                                letterSpacing = 0.8.sp
                            )
                            Text(
                                text = spec.region,
                                color = spec.accent,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        HorizontalDivider(thickness = 0.6.dp, color = Color(0x331C1917))
                        Spacer(modifier = Modifier.height(5.dp))
                        Text(
                            text = headLine,
                            color = Color(0xFF1C1917),
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            lineHeight = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = tailLine,
                            color = Color(0xFF57534E),
                            fontFamily = FontFamily.Serif,
                            fontStyle = FontStyle.Italic,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(3.dp))
                            .border(0.5.dp, Color(0x221C1917), RoundedCornerShape(3.dp))
                    ) {
                        EditorialPhotoWindow(scene = spec.scene, artworkUrl = artworkUrl)
                    }
                    Spacer(modifier = Modifier.height(5.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${feed.level} · ${feed.accent}",
                            color = Color(0xFF78716C),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 8.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(spec.accent)
                            )
                        }
                    }
                }
            }

            EditorialLayout.MONOCLE -> {
                // 版式 B：全出血暗房胶片摄影 + 跨幅大报头 + 底部版记
                Box(modifier = Modifier.fillMaxSize().background(Color(0xFF121318))) {
                    EditorialPhotoWindow(scene = spec.scene, artworkUrl = artworkUrl)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0x9E000000),
                                        Color(0x14000000),
                                        Color(0xC9000000)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 13.dp, end = 9.dp, top = 9.dp, bottom = 9.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = spec.issue,
                                    color = Color.White.copy(alpha = 0.80f),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 8.sp,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    text = spec.kicker,
                                    color = Color.White.copy(alpha = 0.80f),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 8.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = headLine.uppercase(),
                                color = Color.White,
                                fontWeight = FontWeight.Black,
                                fontSize = 15.sp,
                                lineHeight = 16.sp,
                                letterSpacing = (-0.3).sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column {
                            HorizontalDivider(thickness = 0.6.dp, color = Color.White.copy(alpha = 0.30f))
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = tailLine,
                                color = Color.White.copy(alpha = 0.94f),
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${feed.level} · ${feed.accent}",
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 8.sp,
                                    maxLines = 1
                                )
                                if (selected) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(spec.accent)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            EditorialLayout.SWISS -> {
                // 版式 C：瑞士网格期刊封面 + 顶部细色条 + 大字刊号索引
                Column(modifier = Modifier.fillMaxSize().background(Color(0xFFFDFCFB))) {
                    Box(modifier = Modifier.fillMaxWidth().height(3.5.dp).background(spec.accent))
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 13.dp, end = 9.dp, top = 7.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
                                Text(
                                    text = spec.kicker,
                                    color = spec.accent,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
                                )
                                Text(
                                    text = feed.name,
                                    color = Color(0xFF111317),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp,
                                    lineHeight = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = spec.issue,
                                color = Color(0xFF111317),
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                lineHeight = 18.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(5.dp))
                        HorizontalDivider(thickness = 0.5.dp, color = Color(0x28111317))
                        Spacer(modifier = Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .border(0.5.dp, Color(0x22111317))
                        ) {
                            EditorialPhotoWindow(scene = spec.scene, artworkUrl = artworkUrl)
                        }
                        Spacer(modifier = Modifier.height(5.dp))
                        HorizontalDivider(thickness = 0.5.dp, color = Color(0x28111317))
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${feed.level} · ${feed.accent}",
                                color = Color(0xFF57534E),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 8.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = spec.region,
                                color = spec.accent,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // 实体杂志书脊折痕光影（每张封面统一左侧 5dp 压痕）
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(start = 5.dp)
                .width(3.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0x2B000000),
                            Color(0x38FFFFFF),
                            Color(0x10000000)
                        )
                    )
                )
        )
    }
}

@Composable
private fun EditorialPhotoWindow(
    scene: String,
    artworkUrl: String
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // 离线兜底：光学散景/光影画幅 Canvas（所有 Canvas 首行守卫尺寸防崩）
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.minDimension <= 1f) return@Canvas
            val w = size.width
            val h = size.height
            when (scene) {
                "blinds" -> {
                    drawRect(
                        Brush.linearGradient(listOf(Color(0xFFE9DFCF), Color(0xFFCEBA9F), Color(0xFF8C6B4B)))
                    )
                    for (i in 0..7) {
                        val y = h * (i * 0.14f)
                        drawLine(
                            color = Color(0x6EFFF7DF),
                            start = Offset(-w * 0.1f, y + h * 0.12f),
                            end = Offset(w * 1.1f, y - h * 0.10f),
                            strokeWidth = (h * 0.055f).coerceAtLeast(4f)
                        )
                    }
                    drawOval(
                        color = Color(0x363E2818),
                        topLeft = Offset(w * 0.44f, h * 0.72f),
                        size = Size(w * 0.42f, h * 0.12f)
                    )
                    drawRoundRect(
                        brush = Brush.horizontalGradient(listOf(Color(0xFFFAF6EE), Color(0xFFDDD1BE), Color(0xFFA69378))),
                        topLeft = Offset(w * 0.50f, h * 0.46f),
                        size = Size(w * 0.28f, h * 0.34f),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                }
                "botanical" -> {
                    drawRect(
                        Brush.linearGradient(listOf(Color(0xFF1D332B), Color(0xFF2E5144), Color(0xFF0F1C17)))
                    )
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x52E8F5D4), Color.Transparent), center = Offset(w * 0.76f, h * 0.24f), radius = w * 0.36f),
                        radius = w * 0.36f, center = Offset(w * 0.76f, h * 0.24f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x3AC4E8BE), Color.Transparent), center = Offset(w * 0.28f, h * 0.46f), radius = w * 0.30f),
                        radius = w * 0.30f, center = Offset(w * 0.28f, h * 0.46f)
                    )
                    drawOval(color = Color(0x880A1812), topLeft = Offset(-w * 0.1f, h * 0.68f), size = Size(w * 0.56f, h * 0.22f))
                    drawOval(color = Color(0x700A1812), topLeft = Offset(w * 0.52f, h * 0.58f), size = Size(w * 0.56f, h * 0.26f))
                }
                "latte" -> {
                    drawRect(Brush.verticalGradient(listOf(Color(0xFF4A2B1D), Color(0xFF8A5236), Color(0xFF2D170E))))
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x94FFDCAA), Color.Transparent), center = Offset(w * 0.75f, h * 0.28f), radius = w * 0.65f),
                        radius = w * 0.65f, center = Offset(w * 0.75f, h * 0.28f)
                    )
                    val r = minOf(w, h) * 0.34f
                    val c = Offset(w * 0.55f, h * 0.58f)
                    drawCircle(color = Color(0xFFF5ECE0), radius = r, center = c)
                    drawCircle(color = Color(0xFF8C5638), radius = r * 0.80f, center = c)
                    drawOval(color = Color(0xFFF2E5D5), topLeft = Offset(c.x - r * 0.36f, c.y - r * 0.22f), size = Size(r * 0.72f, r * 0.38f))
                }
                "rain", "citylight" -> {
                    drawRect(Brush.verticalGradient(listOf(Color(0xFF141923), Color(0xFF253145), Color(0xFF0A0D13))))
                    val bokeh = listOf(
                        Triple(0.28f, 0.32f, Color(0x6EFFC478)),
                        Triple(0.72f, 0.42f, Color(0x62F87171)),
                        Triple(0.54f, 0.64f, Color(0x5C93C5FD)),
                        Triple(0.80f, 0.76f, Color(0x52FDE047)),
                        Triple(0.20f, 0.72f, Color(0x4DFB923C))
                    )
                    bokeh.forEach { (fx, fy, col) ->
                        val rad = minOf(w, h) * 0.24f
                        drawCircle(
                            brush = Brush.radialGradient(listOf(col, Color.Transparent), center = Offset(w * fx, h * fy), radius = rad),
                            radius = rad, center = Offset(w * fx, h * fy)
                        )
                    }
                }
                "spotlight", "stage" -> {
                    drawRect(Brush.verticalGradient(listOf(Color(0xFF0C0A09), Color(0xFF1C1612), Color(0xFF090706))))
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x96FDD78C), Color(0x36D98C3C), Color.Transparent), center = Offset(w * 0.50f, h * 0.24f), radius = h * 0.68f),
                        radius = h * 0.68f, center = Offset(w * 0.50f, h * 0.24f)
                    )
                    drawRoundRect(
                        color = Color(0xB80F0B09),
                        topLeft = Offset(w * 0.44f, h * 0.52f),
                        size = Size(w * 0.12f, h * 0.16f),
                        cornerRadius = CornerRadius(12f, 12f)
                    )
                    drawRect(color = Color(0xB80F0B09), topLeft = Offset(w * 0.49f, h * 0.66f), size = Size(w * 0.025f, h * 0.34f))
                }
                "studio" -> {
                    drawRect(Brush.linearGradient(listOf(Color(0xFF272930), Color(0xFF15171C), Color(0xFF090A0D))))
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x7A60A5FA), Color.Transparent), center = Offset(w * 0.78f, h * 0.32f), radius = w * 0.62f),
                        radius = w * 0.62f, center = Offset(w * 0.78f, h * 0.32f)
                    )
                    drawCircle(color = Color(0x28FFFFFF), radius = minOf(w, h) * 0.30f, center = Offset(w * 0.54f, h * 0.58f), style = Stroke(width = 8f))
                    drawCircle(color = Color(0x5493C5FD), radius = minOf(w, h) * 0.21f, center = Offset(w * 0.54f, h * 0.58f), style = Stroke(width = 2f))
                }
                "dusk" -> {
                    drawRect(Brush.verticalGradient(listOf(Color(0xFF1B2542), Color(0xFF594256), Color(0xFFD98C5F), Color(0xFF2B222A))))
                    drawCircle(color = Color(0xADFFE6BE), radius = minOf(w, h) * 0.16f, center = Offset(w * 0.52f, h * 0.66f))
                }
                else -> {
                    // architecture / glass / london
                    drawRect(Brush.linearGradient(listOf(Color(0xFFE7E9ED), Color(0xFFC4CBD4), Color(0xFF5F6B7A))))
                    drawRect(color = Color(0xB83E4856), topLeft = Offset(0f, h * 0.38f), size = Size(w * 0.56f, h * 0.62f))
                    drawRect(color = Color(0x66FFFFFF), topLeft = Offset(w * 0.56f, h * 0.20f), size = Size(w * 0.44f, h * 0.38f))
                }
            }
        }

        // 有官方高清封面图（Apple CDN 600×600）时覆盖渲染真实摄影图
        if (artworkUrl.startsWith("http")) {
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
