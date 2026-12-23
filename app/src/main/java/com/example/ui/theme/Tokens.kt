package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.BackdropStyle

/**
 * Single source of truth for Material 3 Expressive spacing, radii,
 * semantic colors, and TwinnDroid-inspired visual tokens.
 */
object Spacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
    val touchMin = 48.dp
    val hairline = 0.75.dp
    val maxContentWidth = 660.dp
}

object Radii {
    val xs = 8.dp
    val sm = 12.dp
    val md = 18.dp
    val lg = 24.dp
    val xl = 28.dp
    val hero = 32.dp
    val pill = 999.dp
}

@Immutable
data class TwinSpaceColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceSecondary: Color,
    val separator: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val accent: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val secondary: Color,
    val secondaryContainer: Color,
    val tertiary: Color,
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerContainer: Color
)

@Immutable
data class TwinSpaceVisuals(
    val headerBrush: Brush,
    val headerStart: Color,
    val headerEnd: Color,
    val backdropStyle: BackdropStyle = BackdropStyle.AURORA,
    val glassCards: Boolean = true,
    val cardOutlines: Boolean = true,
    val floatingHeader: Boolean = false,
    val presetId: String = "twinn"
)

val LightTwinSpaceColors = TwinSpaceColors(
    isDark = false,
    background = LightBackground,
    surface = LightSurface,
    surfaceSecondary = LightSurfaceSecondary,
    separator = LightSeparator,
    labelPrimary = LightLabelPrimary,
    labelSecondary = LightLabelSecondary,
    labelTertiary = LightLabelTertiary,
    accent = Color(0xFF5B30E0),
    accentContainer = Color(0xFFE9E0FF),
    onAccentContainer = Color(0xFF281270),
    secondary = Color(0xFF007A5E),
    secondaryContainer = Color(0xFFD6F7EE),
    tertiary = Color(0xFFC22563),
    success = LightSuccess,
    successContainer = LightSuccessContainer,
    warning = LightWarning,
    warningContainer = LightWarningContainer,
    danger = LightDanger,
    dangerContainer = LightDangerContainer
)

val DarkTwinSpaceColors = TwinSpaceColors(
    isDark = true,
    background = Color(0xFF0E0C18),
    surface = Color(0xFF1A162D),
    surfaceSecondary = Color(0xFF272242),
    separator = Color(0xFF393259),
    labelPrimary = Color(0xFFECE8F7),
    labelSecondary = Color(0xFFB4AECB),
    labelTertiary = Color(0xFF8C86A8),
    accent = Color(0xFFB9A3FF),
    accentContainer = Color(0xFF2E225B),
    onAccentContainer = Color(0xFFECE5FF),
    secondary = Color(0xFF2EE6B6),
    secondaryContainer = Color(0xFF123A33),
    tertiary = Color(0xFFFFB0CB),
    success = DarkSuccess,
    successContainer = DarkSuccessContainer,
    warning = DarkWarning,
    warningContainer = DarkWarningContainer,
    danger = DarkDanger,
    dangerContainer = DarkDangerContainer
)

val DefaultTwinSpaceVisuals = TwinSpaceVisuals(
    headerBrush = Brush.linearGradient(listOf(Color(0xFF241663), Color(0xFF7C4DFF))),
    headerStart = Color(0xFF241663),
    headerEnd = Color(0xFF7C4DFF)
)

val LocalTwinSpaceColors = staticCompositionLocalOf { DarkTwinSpaceColors }
val LocalTwinSpaceVisuals = staticCompositionLocalOf { DefaultTwinSpaceVisuals }
