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
    val backdropStyle: BackdropStyle = BackdropStyle.NONE,
    val glassCards: Boolean = false,
    val cardOutlines: Boolean = true,
    val floatingHeader: Boolean = false,
    val presetId: String = "clean"
)

val LightTwinSpaceColors = TwinSpaceColors(
    isDark = false,
    background = Color(0xFFF4F6F9),
    surface = Color(0xFFFFFFFF),
    surfaceSecondary = Color(0xFFE9EDF3),
    separator = Color(0xFFD0D7E2),
    labelPrimary = Color(0xFF11141A),
    labelSecondary = Color(0xFF4B5563),
    labelTertiary = Color(0xFF6B7280),
    accent = Color(0xFF1D4ED8),
    accentContainer = Color(0xFFE0ECFF),
    onAccentContainer = Color(0xFF0F2D6B),
    secondary = Color(0xFF1D4ED8),
    secondaryContainer = Color(0xFFE0ECFF),
    tertiary = Color(0xFF2563EB),
    success = LightSuccess,
    successContainer = LightSuccessContainer,
    warning = LightWarning,
    warningContainer = LightWarningContainer,
    danger = LightDanger,
    dangerContainer = LightDangerContainer
)

val DarkTwinSpaceColors = TwinSpaceColors(
    isDark = true,
    background = Color(0xFF0E1116),
    surface = Color(0xFF171B22),
    surfaceSecondary = Color(0xFF222833),
    separator = Color(0xFF313948),
    labelPrimary = Color(0xFFF1F3F7),
    labelSecondary = Color(0xFFB4BDCB),
    labelTertiary = Color(0xFF8892A4),
    accent = Color(0xFF60A5FA),
    accentContainer = Color(0xFF172C4D),
    onAccentContainer = Color(0xFFDCEBFF),
    secondary = Color(0xFF60A5FA),
    secondaryContainer = Color(0xFF172C4D),
    tertiary = Color(0xFF93C5FD),
    success = DarkSuccess,
    successContainer = DarkSuccessContainer,
    warning = DarkWarning,
    warningContainer = DarkWarningContainer,
    danger = DarkDanger,
    dangerContainer = DarkDangerContainer
)

val DefaultTwinSpaceVisuals = TwinSpaceVisuals(
    headerBrush = Brush.linearGradient(listOf(Color(0xFF162544), Color(0xFF1D4ED8))),
    headerStart = Color(0xFF162544),
    headerEnd = Color(0xFF1D4ED8)
)

val LocalTwinSpaceColors = staticCompositionLocalOf { LightTwinSpaceColors }
val LocalTwinSpaceVisuals = staticCompositionLocalOf { DefaultTwinSpaceVisuals }
