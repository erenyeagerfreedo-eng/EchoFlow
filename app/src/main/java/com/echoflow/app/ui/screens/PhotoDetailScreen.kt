package com.echoflow.app.ui.screens

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.echoflow.app.EchoApplication
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.local.PhotoSnapEntity
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.ui.components.PhotoScanOverlay
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 共享原图交互叠加层：
 * - 等比完整展示拍摄/历史原图
 * - 识别中在原图上直接播放 PhotoScanOverlay 扫描流光动效（无转圈）
 * - 识别完成原地弹出毛玻璃词泡，点击任意词泡自动朗读并在底部弹出高对比音标与中文浮卡
 */
@Composable
fun PhotoInteractiveOverlay(
    imageFile: File,
    cards: List<VocabCardEntity>,
    isAnalyzing: Boolean,
    settings: AppSettings,
    tts: TtsSpeaker,
    dao: EchoDao,
    topLeftLabel: String,
    bottomPadding: Dp,
    onTopLeftAction: () -> Unit,
    onPracticeWithPhoto: (String) -> Unit,
    sceneSummaryEn: String = ""
) {
    val colors = EchoTheme.colors
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var selectedCardId by remember(imageFile.absolutePath) { mutableStateOf<Long?>(null) }
    var selectedFallbackIdx by remember(imageFile.absolutePath) { mutableStateOf<Int?>(null) }
    var rackFocusEnabled by remember { mutableStateOf(false) }
    var fetchedExamples by remember(imageFile.absolutePath) { mutableStateOf<Map<String, Pair<String, String>>>(emptyMap()) }

    val selectedCard = remember(cards, selectedCardId, selectedFallbackIdx) {
        when {
            selectedCardId != null -> cards.firstOrNull { it.id == selectedCardId }
            selectedFallbackIdx != null -> cards.getOrNull(selectedFallbackIdx!!)
            else -> null
        }
    }

    // 首屏极速识别不等待例句；用户真正点中某条词泡时按需 0.5 秒补全自然口语例句
    LaunchedEffect(selectedCard?.id, selectedCard?.word) {
        val card = selectedCard ?: return@LaunchedEffect
        if (card.exampleEn.isNotBlank() || fetchedExamples.containsKey(card.word) || !settings.hasTextKey()) return@LaunchedEffect
        val apiClient = (context.applicationContext as? EchoApplication)?.apiClient ?: return@LaunchedEffect
        val res = apiClient.fetchWordExample(settings, card.word, card.zhMeaning)
        res.onSuccess { pair ->
            fetchedExamples = fetchedExamples + (card.word to pair)
            if (card.id > 0L) {
                dao.updateVocabCard(card.copy(exampleEn = pair.first, exampleZh = pair.second))
            }
        }
    }

    val imageAspect = remember(imageFile.absolutePath, imageFile.length()) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imageFile.absolutePath, opts)
        if (opts.outWidth > 0 && opts.outHeight > 0) {
            opts.outWidth.toFloat() / opts.outHeight.toFloat()
        } else {
            3f / 4f
        }
    }

    val imgBlurDp by animateDpAsState(
        targetValue = if (rackFocusEnabled && selectedCard != null && !isAnalyzing) 4.dp else 0.dp,
        animationSpec = tween(240),
        label = "photo_rack_focus_blur"
    )
    val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && imgBlurDp > 0.2.dp) {
        Modifier.blur(imgBlurDp)
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0B0F))
    ) {
        // 等比适配原图容器，确保竖图/横图/4:3 气泡坐标都精准贴合原图物体
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            val maxWPx = with(density) { maxWidth.toPx() }
            val maxHPx = with(density) { maxHeight.toPx() }
            val scaleFactor = if (maxWPx > 0f && maxHPx > 0f) {
                min(maxWPx / imageAspect, maxHPx)
            } else {
                0f
            }
            val fitW = with(density) { (scaleFactor * imageAspect).toDp() }
            val fitH = with(density) { scaleFactor.toDp() }

            Box(
                modifier = Modifier
                    .size(width = fitW.coerceAtLeast(1.dp), height = fitH.coerceAtLeast(1.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        selectedCardId = null
                        selectedFallbackIdx = null
                    }
            ) {
                AsyncImage(
                    model = imageFile,
                    contentDescription = sceneSummaryEn.ifBlank { "Captured photo" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(blurModifier)
                )

                if (rackFocusEnabled && selectedCard != null && !isAnalyzing) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.24f))
                    )
                }

                if (isAnalyzing) {
                    PhotoScanOverlay(modifier = Modifier.fillMaxSize())
                } else if (cards.isNotEmpty()) {
                    val marginPx = with(density) { 10.dp.toPx() }
                    val boxWPx = with(density) { fitW.toPx() }
                    val boxHPx = with(density) { fitH.toPx() }
                    val bubbleHeightPx = with(density) { 36.dp.toPx() }
                    val maxBubbleWDp = minOf(fitW * 0.70f, 212.dp)
                    val maxBubbleWPx = with(density) { maxBubbleWDp.toPx() }
                    val minBubbleWPx = with(density) { 86.dp.toPx() }
                    val anchorClearancePx = with(density) { 26.dp.toPx() }
                    val gapPx = with(density) { 10.dp.toPx() }
                    val hasAnySelection = selectedCard != null

                    val placements = remember(cards, boxWPx, boxHPx, maxBubbleWPx) {
                        BubbleLayoutSolver.solve(
                            anchors = cards.mapIndexed { idx, c ->
                                // 按真实字符数估算词泡宽度（含序号圆标 + 左右内边距，为大字号留余量）
                                val estTextPx = with(density) { (c.word.length * 8.3f).dp.toPx() }
                                val estChromePx = with(density) { 46.dp.toPx() }
                                val estW = (estTextPx + estChromePx).coerceIn(minBubbleWPx, maxBubbleWPx)
                                BubbleAnchorInput(
                                    id = if (c.id > 0L) c.id else -(idx + 1).toLong(),
                                    axFrac = (c.bboxXmin + c.bboxXmax) / 2f / 1000f,
                                    ayFrac = (c.bboxYmin + c.bboxYmax) / 2f / 1000f,
                                    estWidthPx = estW
                                )
                            },
                            boxWidthPx = boxWPx,
                            boxHeightPx = boxHPx,
                            bubbleWidthPx = with(density) { 128.dp.toPx() },
                            bubbleHeightPx = bubbleHeightPx,
                            marginPx = marginPx,
                            gapPx = gapPx,
                            anchorClearancePx = anchorClearancePx
                        )
                    }

                    // 选中与朗读共用回调
                    val selectAndSpeak: (Int, VocabCardEntity) -> Unit = { idx, card ->
                        if (card.id > 0L) {
                            selectedCardId = card.id
                            selectedFallbackIdx = null
                        } else {
                            selectedCardId = null
                            selectedFallbackIdx = idx
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        tts.speak(
                            text = card.word,
                            rateOverride = settings.ttsSpeed,
                            playingId = "photo_word_${card.id}",
                            speakerIdOverride = settings.voiceId
                        )
                    }

                    // 中层：双层高对比引导连线（先画深色外描边，再画亮白/钴蓝实线，精准接在气泡边缘）
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        if (size.minDimension <= 1f) return@Canvas
                        cards.forEachIndexed { idx, card ->
                            val place = placements.getOrNull(idx) ?: return@forEachIndexed
                            val isSelected = if (card.id > 0L) selectedCardId == card.id else selectedFallbackIdx == idx
                            val lineAlpha = if (!hasAnySelection || isSelected) 1f else 0.30f

                            // 连到词泡矩形离锚点最近的边缘点，避免线穿过文字
                            val hw = (place.widthPx / 2f).coerceAtLeast(1f)
                            val hh = (place.heightPx / 2f).coerceAtLeast(1f)
                            val edgeX = place.axPx.coerceIn(place.bxPx - hw, place.bxPx + hw)
                            val edgeY = place.ayPx.coerceIn(place.byPx - hh, place.byPx + hh)
                            val start = Offset(place.axPx, place.ayPx)
                            val end = Offset(edgeX, edgeY)

                            // 深色柔描边（保障木纹/浅白背景上依然锐利）
                            drawLine(
                                color = Color.Black.copy(alpha = 0.50f * lineAlpha),
                                start = start,
                                end = end,
                                strokeWidth = if (isSelected) 4.4.dp.toPx() else 3.2.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                            // 高亮内线
                            drawLine(
                                color = if (isSelected) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.92f * lineAlpha),
                                start = start,
                                end = end,
                                strokeWidth = if (isSelected) 2.4.dp.toPx() else 1.55.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                            if (isSelected) {
                                drawCircle(
                                    color = Color(0x5260A5FA),
                                    radius = 17.dp.toPx(),
                                    center = start
                                )
                            }
                        }
                    }

                    // 词泡层（左侧带序号圆标，未选中时柔和淡出，绝不挡住锚点靶点）
                    val marginIntPx = with(density) { 10.dp.roundToPx() }
                    cards.forEachIndexed { idx, card ->
                        val place = placements.getOrNull(idx)
                        val isSelected = if (card.id > 0L) selectedCardId == card.id else selectedFallbackIdx == idx
                        var appeared by remember(card.id, card.word) { mutableStateOf(false) }
                        LaunchedEffect(card.id, card.word) { appeared = true }
                        val bubbleScale by animateFloatAsState(
                            targetValue = when {
                                !appeared -> 0.55f
                                isSelected -> 1.06f
                                else -> 1.0f
                            },
                            animationSpec = spring(
                                dampingRatio = 0.68f,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "bubble_spring_${card.id}_$idx"
                        )
                        val bubbleAlpha by animateFloatAsState(
                            targetValue = if (!hasAnySelection || isSelected) 1f else 0.42f,
                            animationSpec = tween(180),
                            label = "bubble_alpha_${card.id}_$idx"
                        )
                        val cxFrac = ((card.bboxXmin + card.bboxXmax) / 2f / 1000f).coerceIn(0.08f, 0.92f)
                        val cyFrac = ((card.bboxYmin + card.bboxYmax) / 2f / 1000f).coerceIn(0.10f, 0.90f)

                        Box(
                            modifier = Modifier
                                .layout { measurable, constraints ->
                                    val maxBubbleConstraintPx = maxBubbleWPx.roundToInt().coerceAtLeast(1)
                                    val placeable = measurable.measure(
                                        constraints.copy(minWidth = 0, minHeight = 0, maxWidth = maxBubbleConstraintPx)
                                    )
                                    val boxW = constraints.maxWidth
                                    val boxH = constraints.maxHeight
                                    val maxX = (boxW - placeable.width - marginIntPx).coerceAtLeast(marginIntPx)
                                    val maxY = (boxH - placeable.height - marginIntPx).coerceAtLeast(marginIntPx)
                                    val targetBx = place?.bxPx ?: (cxFrac * boxW)
                                    val targetBy = place?.byPx ?: (cyFrac * boxH)
                                    val rawX = (targetBx - placeable.width / 2f).roundToInt()
                                    val rawY = (targetBy - placeable.height / 2f).roundToInt()
                                    val clampedX = rawX.coerceIn(marginIntPx, maxX)
                                    val clampedY = rawY.coerceIn(marginIntPx, maxY)
                                    layout(boxW, boxH) {
                                        placeable.placeRelative(clampedX, clampedY)
                                    }
                                }
                                .graphicsLayer {
                                    scaleX = bubbleScale
                                    scaleY = bubbleScale
                                    alpha = bubbleAlpha
                                }
                                .heightIn(min = 34.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) colors.cobalt else Color(0xE011141E))
                                .border(
                                    width = if (isSelected) 1.25.dp else 0.75.dp,
                                    color = if (isSelected) Color.White.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.36f),
                                    shape = CircleShape
                                )
                                .clickable { selectAndSpeak(idx, card) }
                                .padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(19.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) Color.White else Color.White.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        color = if (isSelected) colors.cobalt else Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                                Text(
                                    text = card.word,
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // 最高顶层：清晰编号靶点（永不被任何气泡遮挡，直接点靶点同样高亮并朗读）
                    cards.forEachIndexed { idx, card ->
                        val place = placements.getOrNull(idx) ?: return@forEachIndexed
                        val isSelected = if (card.id > 0L) selectedCardId == card.id else selectedFallbackIdx == idx
                        val pinAlpha by animateFloatAsState(
                            targetValue = if (!hasAnySelection || isSelected) 1f else 0.50f,
                            animationSpec = tween(180),
                            label = "pin_alpha_${card.id}_$idx"
                        )
                        val pinScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.18f else 1.0f,
                            animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                            label = "pin_scale_${card.id}_$idx"
                        )

                        Box(
                            modifier = Modifier
                                .layout { measurable, constraints ->
                                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                                    val x = (place.axPx - placeable.width / 2f).roundToInt()
                                        .coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0))
                                    val y = (place.ayPx - placeable.height / 2f).roundToInt()
                                        .coerceIn(0, (constraints.maxHeight - placeable.height).coerceAtLeast(0))
                                    layout(constraints.maxWidth, constraints.maxHeight) {
                                        placeable.placeRelative(x, y)
                                    }
                                }
                                .graphicsLayer {
                                    scaleX = pinScale
                                    scaleY = pinScale
                                    alpha = pinAlpha
                                }
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) colors.cobalt else Color(0xEB0F141F))
                                .border(1.6.dp, Color.White, CircleShape)
                                .clickable { selectAndSpeak(idx, card) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${idx + 1}",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // 极简悬浮顶栏
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .clip(CircleShape)
                    .background(Color(0xB811141E))
                    .border(0.6.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                    .clickable { onTopLeftAction() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = topLeftLabel,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = topLeftLabel,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            if (!isAnalyzing && cards.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(CircleShape)
                        .background(if (rackFocusEnabled) colors.cobalt else Color(0xB811141E))
                        .border(
                            0.6.dp,
                            if (rackFocusEnabled) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.22f),
                            CircleShape
                        )
                        .clickable { rackFocusEnabled = !rackFocusEnabled }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "f/1.8",
                        color = Color.White,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 底部悬浮高对比毛玻璃音标与中文卡片
        AnimatedVisibility(
            visible = selectedCard != null && !isAnalyzing,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.80f, stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { it / 2 }
            ) + fadeIn(tween(180)),
            exit = slideOutVertically(
                animationSpec = tween(180),
                targetOffsetY = { it / 2 }
            ) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = bottomPadding)
        ) {
            selectedCard?.let { card ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xEA121520))
                        .border(0.75.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(22.dp))
                        .padding(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = card.word,
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.3).sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                tts.speak(
                                    text = card.word,
                                    rateOverride = settings.ttsSpeed,
                                    playingId = "photo_word_${card.id}",
                                    speakerIdOverride = settings.voiceId
                                )
                            },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "朗读单词",
                                tint = Color(0xFF93C5FD),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        if (card.id > 0L) {
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        dao.updateVocabCard(card.copy(isStarred = !card.isStarred))
                                    }
                                },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = if (card.isStarred) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                    contentDescription = "收藏",
                                    tint = if (card.isStarred) Color(0xFF93C5FD) else Color.White.copy(alpha = 0.72f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (card.ipa.isNotBlank()) {
                            Text(
                                text = card.ipa,
                                color = Color(0xFF93C5FD),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp
                            )
                        }
                        Text(
                            text = card.zhMeaning,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    val shownExEn = card.exampleEn.ifBlank { fetchedExamples[card.word]?.first.orEmpty() }
                    val shownExZh = card.exampleZh.ifBlank { fetchedExamples[card.word]?.second.orEmpty() }
                    if (shownExEn.isNotBlank()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.5.dp)
                                .background(Color.White.copy(alpha = 0.14f))
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = shownExEn,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )
                        if (shownExZh.isNotBlank()) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = shownExZh,
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 12.5.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 42.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .border(0.6.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                .clickable {
                                    if (shownExEn.isNotBlank()) {
                                        tts.speak(
                                            text = shownExEn,
                                            rateOverride = settings.ttsSpeed,
                                            playingId = "photo_ex_${card.id}",
                                            speakerIdOverride = settings.voiceId
                                        )
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("读例句", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }

                        Row(
                            modifier = Modifier
                                .heightIn(min = 42.dp)
                                .clip(CircleShape)
                                .background(colors.cobalt)
                                .clickable {
                                    val words = cards.joinToString(", ") { "${it.word} (${it.zhMeaning})" }
                                    val ctx = "Scene: $sceneSummaryEn. Objects visible: $words"
                                    onPracticeWithPhoto(ctx)
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("看图聊两句", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PhotoDetailScreen(
    snapId: Long,
    settings: AppSettings,
    dao: EchoDao,
    tts: TtsSpeaker,
    onBack: () -> Unit,
    onPracticeWithPhoto: (photoContext: String) -> Unit
) {
    var snap by remember { mutableStateOf<PhotoSnapEntity?>(null) }
    LaunchedEffect(snapId) {
        snap = dao.getPhotoSnapById(snapId)
    }
    val cards by dao.observeVocabForPhoto(snapId).collectAsState(initial = emptyList())

    var didAutoRead by remember(snapId) { mutableStateOf(false) }
    LaunchedEffect(cards.size) {
        if (!didAutoRead && cards.isNotEmpty() && settings.autoReadPhotoWords) {
            didAutoRead = true
            tts.speakQueue(cards.map { it.word }, settings.ttsSpeed, speakerIdOverride = settings.voiceId)
        }
    }

    val currentSnap = snap
    if (currentSnap == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0B0F))
        )
        return
    }

    PhotoInteractiveOverlay(
        imageFile = File(currentSnap.imagePath),
        cards = cards,
        isAnalyzing = false,
        settings = settings,
        tts = tts,
        dao = dao,
        topLeftLabel = "返回",
        bottomPadding = 24.dp,
        onTopLeftAction = onBack,
        onPracticeWithPhoto = onPracticeWithPhoto,
        sceneSummaryEn = currentSnap.sceneSummaryEn
    )
}
