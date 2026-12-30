package com.echoflow.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class EchoPalette(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val hairline: Color,
    val ink: Color,
    val muted: Color,
    val subtleInk: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val cobalt: Color,
    val glassSurface: Color,
    val glassBorder: Color,
    val danger: Color,
    val positive: Color
)

// Swiss Monochrome Light (Linear / Arc / Things 3 discipline — ZERO orange/yellow!)
val LightPaperPalette = EchoPalette(
    isDark = false,
    canvas = Color(0xFFF6F6F8),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFEEEEF2),
    hairline = Color(0xFFE2E2E8),
    ink = Color(0xFF09090B),
    muted = Color(0xFF686870),
    subtleInk = Color(0xFF9A9AA4),
    accent = Color(0xFF111115),
    accentSoft = Color(0xFFE9EBF2),
    onAccent = Color(0xFFFFFFFF),
    cobalt = Color(0xFF2F6BFF),
    glassSurface = Color(0xE8F6F6F8),
    glassBorder = Color(0xCCFFFFFF),
    danger = Color(0xFFDC2626),
    positive = Color(0xFF15803D)
)

// Linear Obsidian Studio Dark (UI Moments aesthetic — luminous hairlines & cool ice micro-glow)
val DarkRadioPalette = EchoPalette(
    isDark = true,
    canvas = Color(0xFF08080A),
    surface = Color(0xFF121216),
    surfaceSubtle = Color(0xFF1B1B22),
    hairline = Color(0xFF25252E),
    ink = Color(0xFFF5F5F7),
    muted = Color(0xFF8E8E98),
    subtleInk = Color(0xFF5C5C66),
    accent = Color(0xFFF5F5F7),
    accentSoft = Color(0xFF22232D),
    onAccent = Color(0xFF08080A),
    cobalt = Color(0xFF60A5FA),
    glassSurface = Color(0xE6121216),
    glassBorder = Color(0x28FFFFFF),
    danger = Color(0xFFF87171),
    positive = Color(0xFF4ADE80)
)

val LocalEchoColors = staticCompositionLocalOf { LightPaperPalette }

object EchoTheme {
    val colors: EchoPalette
        @Composable get() = LocalEchoColors.current
}

val EchoTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.9).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.45).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum"
    )
)

val EchoShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun EchoFlowTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkRadioPalette else LightPaperPalette
    val m3Scheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            secondary = palette.cobalt,
            background = palette.canvas,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.muted,
            outline = palette.hairline,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            secondary = palette.cobalt,
            background = palette.canvas,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.muted,
            outline = palette.hairline,
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalEchoColors provides palette) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = EchoTypography,
            shapes = EchoShapes,
            content = content
        )
    }
}
