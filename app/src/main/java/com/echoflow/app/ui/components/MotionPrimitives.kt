package com.echoflow.app.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// ─────────────────────────────────────────────────────────────────────────────
// UI Moments: Luminous Specular Surface + Tactile Spring Press Scale
// ─────────────────────────────────────────────────────────────────────────────
fun Modifier.luminousSurface(cornerRadius: Dp = 20.dp): Modifier = composed {
    val colors = EchoTheme.colors
    val shape = RoundedCornerShape(cornerRadius)
    val rimBrush = if (colors.isDark) {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.03f))
        )
    } else {
        SolidColor(colors.hairline)
    }
    this
        .clip(shape)
        .background(colors.surface)
        .border(if (colors.isDark) 0.7.dp else 0.5.dp, rimBrush, shape)
}

fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.965f
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "press_scale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
fun InsetGroupedSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    content: @Composable () -> Unit
) {
    val colors = EchoTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        if (!header.isNullOrBlank()) {
            Text(
                text = header,
                color = colors.muted,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.6.sp,
                modifier = Modifier.padding(start = 14.dp, bottom = 8.dp)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .luminousSurface(20.dp)
        ) {
            content()
        }
    }
}

@Composable
fun InsetDivider(indentStart: Dp = 16.dp) {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = EchoTheme.colors.hairline,
        modifier = Modifier.padding(start = indentStart)
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// UI Moments: BloomingToggle — springy capsule switch with blooming core
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun BloomingToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.cobalt else colors.surfaceSubtle,
        animationSpec = tween(220),
        label = "bloom_track"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 21.dp else 3.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 560f),
        label = "bloom_offset"
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (checked) 22.dp else 20.dp,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "bloom_width"
    )

    Box(
        modifier = modifier
            .width(46.dp)
            .height(27.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(0.5.dp, if (checked) colors.cobalt else colors.hairline, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(thumbWidth)
                .height(21.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// UI Moments: RadialArcGauge — precision tick ring + spring sweep arc
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun RadialArcGauge(
    progress: Float,
    centerText: String,
    subText: String,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val animProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 180f),
        label = "arc_progress"
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.minDimension <= 1f) return@Canvas
            val strokeW = 5.5.dp.toPx()
            val inset = strokeW * 1.4f
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            val topLeft = Offset(inset, inset)
            val startAngle = 140f
            val totalSweep = 260f

            // Precision micro-ticks around perimeter
            val cx = size.width / 2f
            val cy = size.height / 2f
            val tickR = size.minDimension / 2f - 2.dp.toPx()
            for (i in 0..26) {
                val deg = startAngle + (totalSweep / 26f) * i
                val rad = deg * PI.toFloat() / 180f
                val inner = tickR - if (i % 13 == 0) 5.dp.toPx() else 2.5.dp.toPx()
                drawLine(
                    color = colors.hairline.copy(alpha = if (i / 26f <= animProgress) 0.9f else 0.45f),
                    start = Offset(cx + cos(rad) * inner, cy + sin(rad) * inner),
                    end = Offset(cx + cos(rad) * tickR, cy + sin(rad) * tickR),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // Track arc
            drawArc(
                color = colors.surfaceSubtle,
                startAngle = startAngle,
                sweepAngle = totalSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )
            // Active sweep arc
            if (animProgress > 0.005f) {
                drawArc(
                    color = colors.cobalt,
                    startAngle = startAngle,
                    sweepAngle = totalSweep * animProgress,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = centerText,
                color = colors.ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp
            )
            Text(
                text = subText,
                color = colors.subtleInk,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// UI Moments: ReactiveEqualizer — driven by playback state or live mic RMS
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ReactiveEqualizer(
    active: Boolean,
    color: Color,
    amplitude: Float = 0.7f,
    modifier: Modifier = Modifier
) {
    val trans = rememberInfiniteTransition(label = "eq")
    val bars = listOf(0.38f, 0.92f, 0.54f, 1.0f, 0.64f).mapIndexed { i, peak ->
        trans.animateFloat(
            initialValue = 0.2f,
            targetValue = peak,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 420 + i * 95, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "eq_$i"
        )
    }
    Row(
        modifier = modifier.height(20.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        bars.forEachIndexed { idx, anim ->
            val h = if (active) (18f * anim.value * amplitude.coerceIn(0.35f, 1f)).dp else (4 + (idx % 3) * 3).dp
            Box(
                modifier = Modifier
                    .width(2.4.dp)
                    .height(h)
                    .clip(CircleShape)
                    .background(if (active) color else color.copy(alpha = 0.36f))
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Obsidian Vinyl / Acoustic Aperture Artwork (ZERO orange/brown!)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun AcousticHeroArtwork(
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val trans = rememberInfiniteTransition(label = "hero_art")
    val pulse by trans.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isPlaying) 1900 else 5200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "hero_pulse"
    )
    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val w = size.width
        val h = size.height
        val cx = w * 0.80f
        val cy = h * 0.36f

        // Sculpted obsidian-slate nocturnal gradient
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF0E1016), Color(0xFF151924), Color(0xFF090A0D)),
                start = Offset(0f, 0f),
                end = Offset(w, h)
            )
        )
        // Subtle cool cobalt-platinum ambient light falloff
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFF60A5FA).copy(alpha = 0.24f + 0.12f * pulse),
                    Color(0xFF2F6BFF).copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = size.maxDimension * 0.60f
            ),
            radius = size.maxDimension * 0.60f,
            center = Offset(cx, cy)
        )
        // Crisp platinum concentric vinyl-acoustic rings
        val baseR = size.minDimension * 0.20f
        for (i in 1..5) {
            val r = baseR * i * (0.72f + 0.03f * pulse)
            drawCircle(
                color = Color.White.copy(alpha = (0.16f - i * 0.025f).coerceAtLeast(0.03f)),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 0.9.dp.toPx())
            )
        }
        // Subtle luminous rim bottom scrim for crisp typography
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.50f)),
                startY = h * 0.45f,
                endY = h
            )
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 01. ElasticUnderlineTabs — Dual-spring trailing/leading underline indicator
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ElasticUnderlineTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val tabBounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    var previousIndex by remember { mutableIntStateOf(selectedIndex) }

    val targetBounds = tabBounds[selectedIndex] ?: (0f to 0f)
    val movingRight = selectedIndex >= previousIndex

    val leadingSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 620f)
    val trailingSpring = spring<Float>(dampingRatio = 0.78f, stiffness = 290f)

    val startX by animateFloatAsState(
        targetValue = targetBounds.first,
        animationSpec = if (movingRight) trailingSpring else leadingSpring,
        label = "elastic_start"
    )
    val endX by animateFloatAsState(
        targetValue = targetBounds.second,
        animationSpec = if (movingRight) leadingSpring else trailingSpring,
        label = "elastic_end"
    )

    Box(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { idx, label ->
                val isSelected = idx == selectedIndex
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) colors.ink else colors.muted,
                    animationSpec = tween(180),
                    label = "tab_text_color"
                )
                Box(
                    modifier = Modifier
                        .onGloballyPositioned { coords ->
                            val x = coords.positionInParent().x
                            val w = coords.size.width.toFloat()
                            tabBounds[idx] = x to (x + w)
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (idx != selectedIndex) {
                                previousIndex = selectedIndex
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            }
                        }
                        .padding(vertical = 10.dp)
                ) {
                    Text(
                        text = label,
                        color = textColor,
                        fontSize = 14.5.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        letterSpacing = (-0.2).sp
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(0.5.dp)
                .background(colors.hairline)
        )
        if (endX > startX) {
            val leftDp = with(density) { startX.toDp() }
            val widthDp = with(density) { (endX - startX).coerceAtLeast(12f).toDp() }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = leftDp)
                    .width(widthDp)
                    .height(2.2.dp)
                    .clip(CircleShape)
                    .background(colors.cobalt)
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 02. EdgeFadingLazyRow — Alpha fade only on edges that can still scroll
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun EdgeFadingLazyRow(
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    fadeWidth: Dp = 28.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(10.dp),
    content: LazyListScope.() -> Unit
) {
    val showLeftFade by remember { derivedStateOf { listState.canScrollBackward } }
    val showRightFade by remember { derivedStateOf { listState.canScrollForward } }
    val leftAlpha by animateFloatAsState(if (showLeftFade) 1f else 0f, tween(200), label = "fade_l")
    val rightAlpha by animateFloatAsState(if (showRightFade) 1f else 0f, tween(200), label = "fade_r")

    LazyRow(
        state = listState,
        contentPadding = contentPadding,
        horizontalArrangement = horizontalArrangement,
        modifier = modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                val fadePx = fadeWidth.toPx().coerceAtMost(size.width / 3f)
                if (leftAlpha > 0.01f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black.copy(alpha = 1f - leftAlpha), Color.Black),
                            startX = 0f,
                            endX = fadePx
                        ),
                        size = Size(fadePx, size.height),
                        blendMode = BlendMode.DstIn
                    )
                }
                if (rightAlpha > 0.01f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black, Color.Black.copy(alpha = 1f - rightAlpha)),
                            startX = size.width - fadePx,
                            endX = size.width
                        ),
                        topLeft = Offset(size.width - fadePx, 0f),
                        size = Size(fadePx, size.height),
                        blendMode = BlendMode.DstIn
                    )
                }
            },
        content = content
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// 03 & 04. CollapsingLargeTopBar — Large landmark title morphing to frosted bar
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun CollapsingLargeTopBar(
    title: String,
    subtitle: String,
    collapseFraction: Float,
    modifier: Modifier = Modifier,
    tintColor: Color? = null,
    actions: @Composable () -> Unit = {}
) {
    val colors = EchoTheme.colors
    val clamped = collapseFraction.coerceIn(0f, 1f)
    val baseBg = tintColor ?: colors.canvas
    val animatedTint by animateColorAsState(
        targetValue = baseBg,
        animationSpec = tween(420),
        label = "topbar_tint"
    )
    val barBg = if (clamped > 0.05f) {
        colors.glassSurface.copy(alpha = 0.88f + 0.08f * clamped)
    } else {
        animatedTint.copy(alpha = if (tintColor != null) 0.12f else 0f)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(barBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = if (clamped > 0.5f) 10.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = colors.ink,
                    fontSize = (28f - 10f * clamped).sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.6 + 0.35 * clamped).sp,
                    maxLines = 1
                )
            }
            actions()
        }

        AnimatedVisibility(
            visible = clamped < 0.7f && subtitle.isNotBlank(),
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140))
        ) {
            Text(
                text = subtitle,
                color = colors.subtleInk,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 0.8.sp,
                modifier = Modifier
                    .alpha((1f - clamped * 1.4f).coerceIn(0f, 1f))
                    .padding(start = 20.dp, end = 20.dp, bottom = 10.dp)
            )
        }

        if (clamped > 0.15f) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline.copy(alpha = clamped))
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 05. MorphingSearchPill — Single icon morphs smoothly into search field
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun MorphingSearchPill(
    expanded: Boolean,
    query: String,
    placeholder: String,
    onExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val targetWidthFraction by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "search_morph"
    )
    val height by animateDpAsState(
        targetValue = if (expanded) 40.dp else 36.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "search_height"
    )

    if (!expanded && targetWidthFraction < 0.05f) {
        Box(
            modifier = modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(colors.surface)
                .border(0.5.dp, colors.hairline, CircleShape)
                .clickable { onExpandedChange(true) },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = colors.ink, modifier = Modifier.size(18.dp))
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth(0.22f + 0.78f * targetWidthFraction)
                .height(height)
                .clip(CircleShape)
                .background(colors.surface)
                .border(0.5.dp, colors.hairline, CircleShape)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.muted, modifier = Modifier.size(17.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(placeholder, color = colors.subtleInk, fontSize = 13.sp, maxLines = 1)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = colors.ink, fontSize = 13.5.sp),
                    cursorBrush = SolidColor(colors.cobalt),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            IconButton(
                onClick = {
                    onQueryChange("")
                    onExpandedChange(false)
                },
                modifier = Modifier.size(26.dp)
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "收起搜索", tint = colors.muted, modifier = Modifier.size(15.dp))
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// AuroraStudioBackdrop — Dual-theme airy drifting mist (Daylight / Midnight)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun AuroraStudioBackdrop(
    isDark: Boolean,
    boosted: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "aurora_studio")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (boosted) 6400 else 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "aurora_drift"
    )
    val glowScale by animateFloatAsState(
        targetValue = if (boosted) 1.18f else 1.0f,
        animationSpec = spring(stiffness = 180f),
        label = "aurora_boost"
    )

    val bgBrush = Brush.verticalGradient(
        if (isDark) listOf(Color(0xFF101524), Color(0xFF0C101B), Color(0xFF090C15))
        else listOf(Color(0xFFF3F6FD), Color(0xFFF7F8FC), Color(0xFFEEF2FB))
    )

    Box(modifier = modifier.background(bgBrush)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.minDimension <= 1f) return@Canvas
            val w = size.width
            val h = size.height

            val blobACenter = Offset(
                x = w * 0.16f + cos(drift) * w * 0.08f,
                y = h * 0.24f + sin(drift) * h * 0.04f
            )
            val blobARad = w * 0.52f * glowScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isDark) Color(0x3D60A5FA) else Color(0x282F6BFF),
                        Color.Transparent
                    ),
                    center = blobACenter,
                    radius = blobARad
                ),
                radius = blobARad,
                center = blobACenter
            )

            val blobBCenter = Offset(
                x = w * 0.88f + sin(drift * 0.85f) * w * 0.08f,
                y = h * 0.36f + cos(drift * 0.85f) * h * 0.05f
            )
            val blobBRad = w * 0.50f * glowScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isDark) Color(0x2A38BDF8) else Color(0x2438BDF8),
                        Color.Transparent
                    ),
                    center = blobBCenter,
                    radius = blobBRad
                ),
                radius = blobBRad,
                center = blobBCenter
            )

            val blobCCenter = Offset(
                x = w * 0.48f + cos(drift * 1.15f) * w * 0.06f,
                y = h * 0.72f + sin(drift * 1.15f) * h * 0.04f
            )
            val blobCRad = w * 0.46f * glowScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isDark) Color(0x22818CF8) else Color(0xD8FFFFFF),
                        Color.Transparent
                    ),
                    center = blobCCenter,
                    radius = blobCRad
                ),
                radius = blobCRad,
                center = blobCCenter
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// VoiceOrb — Living pearl-cobalt orb with sonar ripples & 16 orbit particles
// ─────────────────────────────────────────────────────────────────────────────
enum class OrbState { IDLE, LISTENING, THINKING, SPEAKING }

@Composable
fun VoiceOrb(
    state: OrbState,
    accentColor: Color,
    modifier: Modifier = Modifier,
    amplitude: Float = 0f,
    isDark: Boolean = EchoTheme.colors.isDark
) {
    val transition = rememberInfiniteTransition(label = "voice_orb")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    OrbState.IDLE -> 3200
                    OrbState.LISTENING -> 980
                    OrbState.THINKING -> 1400
                    OrbState.SPEAKING -> 860
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state == OrbState.THINKING) 2600 else 9600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_rotation"
    )
    val ripplePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    OrbState.LISTENING, OrbState.SPEAKING -> 1850
                    OrbState.THINKING -> 2600
                    OrbState.IDLE -> 3800
                },
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_ripple"
    )

    val baseEnergy = when (state) {
        OrbState.IDLE -> 0.24f
        OrbState.LISTENING -> (0.58f + amplitude.coerceIn(0f, 1f) * 0.42f)
        OrbState.THINKING -> 0.60f
        OrbState.SPEAKING -> 0.92f
    }
    val energy by animateFloatAsState(
        targetValue = baseEnergy,
        animationSpec = spring(stiffness = 240f),
        label = "orb_energy"
    )
    val boosted = state == OrbState.LISTENING || state == OrbState.SPEAKING

    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val cx = size.width / 2f
        val cy = size.height / 2f
        val baseR = size.minDimension * 0.24f

        // 1. Expanding Sonar Echo Ripples
        val rippleCount = if (boosted) 3 else 2
        for (i in 0 until rippleCount) {
            val cycle = (ripplePhase + i.toFloat() / rippleCount) % 1f
            val r = baseR * (1.08f + cycle * (if (boosted) 1.02f else 0.78f))
            val alpha = (1f - cycle) * (if (boosted) 0.46f else 0.22f)
            drawCircle(
                color = accentColor.copy(alpha = alpha),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = if (boosted) 1.6.dp.toPx() else 1.dp.toPx())
            )
        }

        // 2. Ambient Halo
        val glowR = baseR * (1.55f + 0.24f * pulse * energy)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accentColor.copy(alpha = if (isDark) 0.26f + 0.16f * energy else 0.20f + 0.12f * energy),
                    Color(0xFF38BDF8).copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = glowR * 1.25f
            ),
            radius = glowR * 1.25f,
            center = Offset(cx, cy)
        )

        // 3. Organic Wave Rings
        val rotRad = rotation * PI.toFloat() / 180f
        for (ring in 0..1) {
            val rimPath = Path()
            val steps = 56
            val ringR = baseR * (1.16f + ring * 0.18f)
            for (i in 0..steps) {
                val angle = (i.toFloat() / steps) * 2f * PI.toFloat()
                val w1 = sin(angle * (3 + ring) + rotRad * (if (ring == 0) 1f else -1.2f))
                val w2 = cos(angle * 5f - rotRad * 1.4f)
                val r = ringR + energy * 5.dp.toPx() * (w1 * 0.65f + w2 * 0.35f)
                val x = cx + cos(angle) * r
                val y = cy + sin(angle) * r
                if (i == 0) rimPath.moveTo(x, y) else rimPath.lineTo(x, y)
            }
            rimPath.close()
            drawPath(
                path = rimPath,
                color = if (ring == 0) {
                    if (isDark) Color.White.copy(alpha = 0.72f) else accentColor.copy(alpha = 0.56f)
                } else {
                    accentColor.copy(alpha = 0.38f + 0.22f * pulse)
                },
                style = Stroke(width = if (ring == 0) 1.6.dp.toPx() else 1.1.dp.toPx())
            )
        }

        // 4. Liquid Pearl-Cobalt Core Sphere
        val coreR = baseR * (0.94f + 0.07f * pulse * energy)
        drawCircle(
            brush = Brush.radialGradient(
                colors = if (isDark) {
                    listOf(Color.White, Color(0xFF93C5FD), accentColor, Color(0xFF101A36))
                } else {
                    listOf(Color.White, Color(0xFFDCE8FF), accentColor, Color(0xFF1E3A8A))
                },
                center = Offset(cx - coreR * 0.26f, cy - coreR * 0.28f),
                radius = coreR * 1.45f
            ),
            radius = coreR,
            center = Offset(cx, cy)
        )

        // Specular pearl glint
        drawCircle(
            color = Color.White.copy(alpha = 0.56f),
            radius = coreR * 0.22f,
            center = Offset(cx - coreR * 0.30f, cy - coreR * 0.32f)
        )

        // 5. 16 Orbiting Acoustic Micro-Particles
        val pSpeedMult = if (state == OrbState.THINKING) 2.0f else if (boosted) 1.4f else 1.0f
        for (i in 0 until 16) {
            val baseAngle = (i / 16f) * (2f * PI).toFloat()
            val dir = if (i % 2 == 0) 1f else -1f
            val a = baseAngle + rotRad * dir * pSpeedMult * (0.55f + (i % 3) * 0.18f)
            val radOffset = ((i % 3) - 1) * 7.dp.toPx()
            val pPulse = sin(rotRad * 2f + i * 0.7f) * (if (boosted) 6.dp.toPx() else 2.5.dp.toPx())
            val pr = baseR * 1.62f + radOffset + pPulse
            val px = cx + cos(a) * pr
            val py = cy + sin(a) * pr
            val alpha = 0.30f + 0.48f * (0.5f + 0.5f * sin(rotRad * 2f + i))
            drawCircle(
                color = if (isDark) Color(0xFFBFDBFE).copy(alpha = alpha) else accentColor.copy(alpha = alpha * 0.78f),
                radius = (1.5f + (i % 3) * 0.55f).dp.toPx(),
                center = Offset(px, py)
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// HarmonicSpectrumRibbon — 17-bar mirror-symmetric acoustic wave beneath orb
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun HarmonicSpectrumRibbon(
    state: OrbState,
    accentColor: Color,
    modifier: Modifier = Modifier,
    amplitude: Float = 0f,
    isDark: Boolean = EchoTheme.colors.isDark
) {
    val transition = rememberInfiniteTransition(label = "harmonic_spec")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    OrbState.LISTENING, OrbState.SPEAKING -> 1100
                    OrbState.THINKING -> 1600
                    OrbState.IDLE -> 3000
                },
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "spec_phase"
    )
    val boosted = state == OrbState.LISTENING || state == OrbState.SPEAKING
    val ampBoost = if (state == OrbState.LISTENING) 0.55f + amplitude.coerceIn(0f, 1f) * 0.45f else 1f

    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val barCount = 17
        val gap = size.width / (barCount + 1)
        val midY = size.height / 2f
        val barW = 3.2.dp.toPx()

        for (i in 0 until barCount) {
            val dist = abs(i - (barCount - 1) / 2f) / ((barCount - 1) / 2f)
            val env = 1f - dist * 0.62f
            val hFrac = when (state) {
                OrbState.IDLE -> 0.16f + (0.5f + 0.5f * sin(phase - i * 0.42f)) * 0.22f * env
                OrbState.THINKING -> 0.20f + (0.5f + 0.5f * sin(phase * 2f - i * 0.65f)) * 0.46f * env
                OrbState.LISTENING -> 0.20f + abs(sin(phase * 2f + i * 0.58f) * cos(phase - i * 0.31f)) * 0.80f * env * ampBoost
                OrbState.SPEAKING -> 0.20f + (0.5f + 0.5f * sin(phase * 2f + i * 0.48f)) * 0.72f * env
            }
            val barH = (size.height * hFrac).coerceAtLeast(3.dp.toPx())
            val x = gap * (i + 1) - barW / 2f
            val color = when {
                boosted -> accentColor.copy(alpha = 0.52f + env * 0.42f)
                isDark -> Color(0xFF94A3B8).copy(alpha = 0.36f + env * 0.34f)
                else -> Color(0xFF475569).copy(alpha = 0.26f + env * 0.30f)
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(x, midY - barH / 2f),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// DetentSpeedSlider — Precision ruler ticks + haptic detents
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun DetentSpeedSlider(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    val detents = listOf(0.75f, 1.0f, 1.25f)
    var lastDetent by remember { mutableFloatStateOf(speed) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "朗读语速", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                text = String.format("%.2fx", speed),
                color = colors.cobalt,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = speed,
            onValueChange = { raw ->
                val snapped = detents.firstOrNull { abs(raw - it) < 0.03f } ?: raw
                if (snapped in detents && snapped != lastDetent) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    lastDetent = snapped
                } else if (snapped !in detents) {
                    lastDetent = snapped
                }
                onSpeedChange(snapped)
            },
            valueRange = 0.6f..1.4f,
            colors = SliderDefaults.colors(
                thumbColor = colors.ink,
                activeTrackColor = colors.cobalt,
                inactiveTrackColor = colors.hairline
            )
        )
        // Precision tick ruler beneath slider
        Canvas(modifier = Modifier.fillMaxWidth().height(8.dp).padding(horizontal = 10.dp)) {
            val ticks = 16
            for (i in 0..ticks) {
                val x = size.width * (i.toFloat() / ticks)
                val isMajor = i % 4 == 0
                drawLine(
                    color = if (isMajor) colors.muted else colors.hairline,
                    start = Offset(x, 0f),
                    end = Offset(x, if (isMajor) 7.dp.toPx() else 3.5.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0.6x", color = colors.subtleInk, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
            Text("0.75x", color = colors.subtleInk, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
            Text("1.0x", color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
            Text("1.25x", color = colors.subtleInk, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
            Text("1.4x", color = colors.subtleInk, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// SwipeableDiagnosisStack — Physical draggable card stack (Bencho inspired)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun <T> SwipeableDiagnosisStack(
    items: List<T>,
    onEmptyReset: () -> Unit,
    modifier: Modifier = Modifier,
    cardContent: @Composable (item: T, index: Int, total: Int) -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var currentIndex by remember(items) { mutableIntStateOf(0) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val animOffsetX by animateFloatAsState(
        targetValue = offsetX,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
        label = "card_x"
    )
    val animOffsetY by animateFloatAsState(
        targetValue = offsetY,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
        label = "card_y"
    )

    val colors = EchoTheme.colors
    if (items.isEmpty()) return

    if (currentIndex >= items.size) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .luminousSurface(22.dp)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("本轮卡片已全部翻阅", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "重新翻一遍",
                    color = colors.cobalt,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            currentIndex = 0
                            offsetX = 0f
                            offsetY = 0f
                            onEmptyReset()
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
        return
    }

    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val visibleIndices = (currentIndex until minOf(currentIndex + 3, items.size)).reversed()
        visibleIndices.forEach { idx ->
            val depth = idx - currentIndex
            val isTop = depth == 0
            val scale = 1f - depth * 0.045f
            val yShift = depth * 12f
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationY = yShift * density + if (isTop) animOffsetY * 0.2f else 0f
                        translationX = if (isTop) animOffsetX else 0f
                        rotationZ = if (isTop) (animOffsetX / 36f).coerceIn(-12f, 12f) else 0f
                    }
                    .then(
                        if (isTop) {
                            Modifier.pointerInput(currentIndex) {
                                detectDragGestures(
                                    onDragEnd = {
                                        if (abs(offsetX) > 220f) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch {
                                                currentIndex += 1
                                                offsetX = 0f
                                                offsetY = 0f
                                            }
                                        } else {
                                            offsetX = 0f
                                            offsetY = 0f
                                        }
                                    },
                                    onDragCancel = { offsetX = 0f; offsetY = 0f },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        offsetX += dragAmount.x
                                        offsetY += dragAmount.y
                                    }
                                )
                            }
                        } else Modifier
                    )
            ) {
                cardContent(items[idx], idx, items.size)
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// FoxMascot — Sleek monochrome headphone fox with cool cobalt micro-accent
// ─────────────────────────────────────────────────────────────────────────────
enum class FoxMood { MORNING, FOCUSED, COZY_NIGHT, PROUD }

@Composable
fun FoxMascot(mood: FoxMood, modifier: Modifier = Modifier) {
    val colors = EchoTheme.colors
    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val s = size.minDimension / 108f
        fun px(v: Float) = v * s

        val arcPath = Path().apply {
            moveTo(px(27f), px(55f))
            cubicTo(px(27f), px(35f), px(39f), px(23f), px(54f), px(23f))
            cubicTo(px(69f), px(23f), px(81f), px(35f), px(81f), px(55f))
        }
        drawPath(arcPath, color = colors.ink, style = Stroke(width = px(4.5f), cap = StrokeCap.Round))

        val leftEar = Path().apply { moveTo(px(37f), px(47f)); lineTo(px(40f), px(32f)); lineTo(px(50f), px(40f)); close() }
        val rightEar = Path().apply { moveTo(px(71f), px(47f)); lineTo(px(68f), px(32f)); lineTo(px(58f), px(40f)); close() }
        drawPath(leftEar, color = colors.ink)
        drawPath(rightEar, color = colors.ink)

        val face = Path().apply {
            moveTo(px(35f), px(54f))
            cubicTo(px(35f), px(43f), px(43f), px(38f), px(54f), px(38f))
            cubicTo(px(65f), px(38f), px(73f), px(43f), px(73f), px(54f))
            cubicTo(px(73f), px(68f), px(63f), px(75f), px(54f), px(79f))
            cubicTo(px(45f), px(75f), px(35f), px(68f), px(35f), px(54f))
            close()
        }
        drawPath(face, color = if (colors.isDark) Color(0xFFF5F5F7) else Color(0xFFFFFFFF))
        drawPath(face, color = colors.ink, style = Stroke(width = px(2.4f)))

        val eyeColor = Color(0xFF09090B)
        when (mood) {
            FoxMood.COZY_NIGHT -> {
                drawPath(Path().apply { moveTo(px(43f), px(57f)); quadraticTo(px(47f), px(60f), px(51f), px(57f)) }, eyeColor, style = Stroke(px(2.2f), cap = StrokeCap.Round))
                drawPath(Path().apply { moveTo(px(57f), px(57f)); quadraticTo(px(61f), px(60f), px(65f), px(57f)) }, eyeColor, style = Stroke(px(2.2f), cap = StrokeCap.Round))
            }
            FoxMood.MORNING, FoxMood.PROUD -> {
                drawPath(Path().apply { moveTo(px(43f), px(57f)); quadraticTo(px(47f), px(52f), px(51f), px(57f)) }, eyeColor, style = Stroke(px(2.2f), cap = StrokeCap.Round))
                drawPath(Path().apply { moveTo(px(57f), px(57f)); quadraticTo(px(61f), px(52f), px(65f), px(57f)) }, eyeColor, style = Stroke(px(2.2f), cap = StrokeCap.Round))
            }
            FoxMood.FOCUSED -> {
                drawCircle(eyeColor, radius = px(2.5f), center = Offset(px(47f), px(56f)))
                drawCircle(eyeColor, radius = px(2.5f), center = Offset(px(61f), px(56f)))
            }
        }
        drawCircle(colors.cobalt, radius = px(2.6f), center = Offset(px(54f), px(65f)))
        drawRoundRect(colors.cobalt, Offset(px(22f), px(45f)), Size(px(13f), px(22f)), CornerRadius(px(6f), px(6f)))
        drawRoundRect(colors.cobalt, Offset(px(73f), px(45f)), Size(px(13f), px(22f)), CornerRadius(px(6f), px(6f)))
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// MonochromeHeatmap — Refined circular dot rhythm grid (zero blocky squares!)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun MonochromeHeatmap(
    levels: List<Int>,
    modifier: Modifier = Modifier,
    columns: Int = 14,
    rows: Int = 4
) {
    val colors = EchoTheme.colors
    val totalCells = columns * rows
    val padded = List(maxOf(0, totalCells - levels.size)) { 0 } + levels.takeLast(totalCells)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        for (r in 0 until rows) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (c in 0 until columns) {
                    val level = padded.getOrElse(c * rows + r) { 0 }
                    val dotColor = when {
                        level <= 0 -> colors.surfaceSubtle
                        level == 1 -> colors.cobalt.copy(alpha = 0.28f)
                        level == 2 -> colors.cobalt.copy(alpha = 0.60f)
                        else -> colors.cobalt
                    }
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Apple HIG v1.2: Z-Axis Modal Pushback (ref. emilkowalski/skills apple-design)
// ─────────────────────────────────────────────────────────────────────────────
fun Modifier.zAxisPushback(active: Boolean): Modifier = composed {
    val scale by animateFloatAsState(
        targetValue = if (active) 0.935f else 1f,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 360f),
        label = "z_push_scale"
    )
    val shiftDp by animateDpAsState(
        targetValue = if (active) 10.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 360f),
        label = "z_push_y"
    )
    val cornerDp by animateDpAsState(
        targetValue = if (active) 24.dp else 0.dp,
        animationSpec = tween(260),
        label = "z_push_corner"
    )
    val blurDp by animateDpAsState(
        targetValue = if (active) 3.dp else 0.dp,
        animationSpec = tween(240),
        label = "z_push_blur"
    )

    val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurDp > 0.2.dp) {
        Modifier.blur(blurDp)
    } else {
        Modifier
    }

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationY = shiftDp.toPx()
        }
        .clip(RoundedCornerShape(cornerDp))
        .then(blurMod)
}

// ─────────────────────────────────────────────────────────────────────────────
// Apple HIG v1.2: Native iOS Segmented Control (44dp touch height + spring thumb)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun AppleSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    if (options.isEmpty()) return
    val safeIdx = selectedIndex.coerceIn(0, options.lastIndex)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceSubtle)
            .border(0.5.dp, colors.hairline, RoundedCornerShape(12.dp))
            .padding(3.dp)
    ) {
        val segW = maxWidth / options.size
        val thumbOffset by animateDpAsState(
            targetValue = segW * safeIdx,
            animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f),
            label = "seg_thumb"
        )

        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(segW)
                .fillMaxHeight()
                .shadow(
                    elevation = if (colors.isDark) 4.dp else 3.dp,
                    shape = RoundedCornerShape(9.dp),
                    ambientColor = Color.Black.copy(alpha = 0.14f),
                    spotColor = Color.Black.copy(alpha = 0.12f)
                )
                .clip(RoundedCornerShape(9.dp))
                .background(if (colors.isDark) Color(0xFF282B36) else Color.White)
                .border(
                    width = 0.5.dp,
                    color = if (colors.isDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.04f),
                    shape = RoundedCornerShape(9.dp)
                )
        )

        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { idx, label ->
                val selected = idx == safeIdx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (!selected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (selected) colors.ink else colors.muted,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Apple HIG v1.2: Borderless Inset Form Row (replaces heavy Material OutlinedTextField)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun AppleInsetTextFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    isPassword: Boolean = false,
    showPassword: Boolean = false,
    onTogglePassword: (() -> Unit)? = null
) {
    val colors = EchoTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = colors.muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(86.dp),
            maxLines = 1
        )
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty() && placeholder.isNotBlank()) {
                Text(
                    text = placeholder,
                    color = colors.subtleInk,
                    fontSize = 14.sp,
                    maxLines = 1
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                visualTransformation = if (isPassword && !showPassword) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = TextStyle(
                    color = colors.ink,
                    fontSize = 14.5.sp,
                    fontFamily = if (isPassword) FontFamily.Monospace else FontFamily.SansSerif
                ),
                cursorBrush = SolidColor(colors.cobalt),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (isPassword && onTogglePassword != null) {
            IconButton(onClick = onTogglePassword, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = "显示/隐藏",
                    tint = colors.muted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Apple Spatial Depth v1.2: 3-Layer Scroll-Parallax Hero Card + Stacked Deck
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun SpatialDepthHeroCard(
    badge: String,
    title: String,
    subtitle: String,
    isPlaying: Boolean,
    scrollOffsetPx: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val clampedScroll = scrollOffsetPx.coerceIn(0f, 360f)

    val transition = rememberInfiniteTransition(label = "spatial_hero")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isPlaying) 9000 else 18000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "disc_spin"
    )

    Box(modifier = modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        // Recessed stacked card peeking underneath for physical Z-depth
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(0.92f)
                .height(48.dp)
                .offset(y = 10.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    if (colors.isDark) Color(0xFF1A2236).copy(alpha = 0.72f)
                    else Color(0xFF94A3B8).copy(alpha = 0.34f)
                )
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(226.dp)
                .pressScale(interaction, 0.975f)
                .shadow(
                    elevation = 22.dp,
                    shape = RoundedCornerShape(28.dp),
                    ambientColor = Color(0xFF1E3A8A).copy(alpha = 0.42f),
                    spotColor = Color(0xFF1E3A8A).copy(alpha = 0.50f)
                )
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF25488A), Color(0xFF111B36), Color(0xFF070B16)),
                        center = Offset(720f, 160f),
                        radius = 860f
                    )
                )
                .border(
                    width = 0.85.dp,
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.32f), Color.White.copy(alpha = 0.06f))
                    ),
                    shape = RoundedCornerShape(28.dp)
                )
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
        ) {
            // Z-0 Far Bokeh Layer (0.14x parallax)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationY = clampedScroll * 0.14f }
            ) {
                if (size.minDimension <= 1f) return@Canvas
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0x6660A5FA), Color.Transparent),
                        center = Offset(size.width * 0.80f, size.height * 0.24f),
                        radius = size.width * 0.46f
                    ),
                    radius = size.width * 0.46f,
                    center = Offset(size.width * 0.80f, size.height * 0.24f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0x4038BDF8), Color.Transparent),
                        center = Offset(size.width * 0.18f, size.height * 0.90f),
                        radius = size.width * 0.42f
                    ),
                    radius = size.width * 0.42f,
                    center = Offset(size.width * 0.18f, size.height * 0.90f)
                )
            }

            // Z-1 Mid Editorial Watermark (0.24x parallax, tucked BEHIND foreground glass disc!)
            Text(
                text = "FM",
                color = Color.White.copy(alpha = 0.13f),
                fontSize = 96.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-4).sp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 18.dp, top = 26.dp)
                    .graphicsLayer { translationY = clampedScroll * 0.24f }
            )

            // Z-2 Foreground Translucent Glass Acoustic Disc (-0.08x counter parallax)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 22.dp, top = 42.dp)
                    .size(106.dp)
                    .graphicsLayer { translationY = -clampedScroll * 0.08f }
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color.White.copy(alpha = 0.26f), Color(0xFF60A5FA).copy(alpha = 0.10f))
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.36f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .size(84.dp)
                        .graphicsLayer { rotationZ = spin }
                ) {
                    if (size.minDimension <= 1f) return@Canvas
                    val r = size.minDimension / 2f
                    drawCircle(
                        color = Color.White.copy(alpha = 0.35f),
                        radius = r * 0.88f,
                        style = Stroke(width = 1.dp.toPx())
                    )
                    drawCircle(
                        color = Color(0xFF7DD3FC).copy(alpha = 0.82f),
                        radius = r * 0.56f,
                        style = Stroke(width = 1.6.dp.toPx())
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.90f),
                        radius = 3.5.dp.toPx(),
                        center = Offset(center.x + r * 0.56f, center.y)
                    )
                    drawCircle(color = Color.White, radius = r * 0.21f)
                    drawCircle(color = Color(0xFF2563EB), radius = r * 0.10f)
                }
            }

            // Top Meta Row
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.13f))
                        .border(0.6.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = badge,
                        color = Color.White.copy(alpha = 0.90f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        letterSpacing = 0.6.sp
                    )
                }
                ReactiveEqualizer(active = isPlaying, color = Color(0xFF7DD3FC))
            }

            // Bottom Title + Refracting White Glass Play Lens (48dp HIG touch target)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 14.dp)) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 26.sp,
                        letterSpacing = (-0.4).sp,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.74f),
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .shadow(10.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.35f))
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(listOf(Color.White, Color(0xFFE3ECFF)))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        tint = Color(0xFF0B1224),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

/**
 * 原图识物扫描流光动效（Apple Visual Intelligence 风格）
 * 无转圈，直接在原图上呈现柔和扫描光带、边缘呼吸光晕与微星点闪烁。
 */
@Composable
fun PhotoScanOverlay(
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "photo_scan_overlay")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1550, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scan_sweep"
    )
    val edgePulse by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scan_edge_pulse"
    )
    val sparkPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "scan_spark_phase"
    )

    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val w = size.width
        val h = size.height

        // 轻微压暗一层极薄冷雾，突出光带质感而不遮挡原图
        drawRect(color = Color(0x1F0B1224))

        // 纵向柔和扫描光带（冰蓝白光晕 + 细亮扫描线）
        val lineY = h * (0.08f + 0.84f * sweep)
        val bandHeight = (h * 0.16f).coerceAtLeast(36f)
        val bandTop = (lineY - bandHeight / 2f).coerceAtLeast(0f)
        val bandBottom = (lineY + bandHeight / 2f).coerceAtMost(h)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0x3860A5FA),
                    Color(0x52E0F2FE),
                    Color(0x3860A5FA),
                    Color.Transparent
                ),
                startY = bandTop,
                endY = bandBottom
            ),
            topLeft = Offset(0f, bandTop),
            size = Size(w, (bandBottom - bandTop).coerceAtLeast(1f))
        )

        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0xB893C5FD),
                    Color.White.copy(alpha = 0.92f),
                    Color(0xB893C5FD),
                    Color.Transparent
                )
            ),
            start = Offset(0f, lineY),
            end = Offset(w, lineY),
            strokeWidth = 1.5.dp.toPx()
        )

        // 四周柔和呼吸描边
        val edgeStroke = 2.5.dp.toPx()
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0xFF60A5FA).copy(alpha = edgePulse * 0.78f),
                    Color.White.copy(alpha = edgePulse * 0.56f),
                    Color(0xFF38BDF8).copy(alpha = edgePulse * 0.72f)
                )
            ),
            topLeft = Offset(edgeStroke / 2f, edgeStroke / 2f),
            size = Size((w - edgeStroke).coerceAtLeast(1f), (h - edgeStroke).coerceAtLeast(1f)),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = edgeStroke)
        )

        // 3 颗错峰闪烁的微星光点
        val sparks = listOf(
            Triple(0.32f, 0.36f, 0f),
            Triple(0.66f, 0.48f, 2.1f),
            Triple(0.47f, 0.65f, 4.2f)
        )
        sparks.forEach { (fx, fy, offset) ->
            val alpha = ((sin(sparkPhase + offset) + 1f) * 0.5f).coerceIn(0f, 1f)
            val cx = w * fx
            val cy = h * fy
            drawCircle(
                color = Color(0xFFBAE6FD).copy(alpha = alpha * 0.45f),
                radius = 7.dp.toPx(),
                center = Offset(cx, cy)
            )
            drawCircle(
                color = Color.White.copy(alpha = alpha * 0.90f),
                radius = 2.2.dp.toPx(),
                center = Offset(cx, cy)
            )
        }
    }
}
