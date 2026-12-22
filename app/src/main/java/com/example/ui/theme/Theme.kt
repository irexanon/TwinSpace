package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.data.SpacePreferences

@Immutable
data class SemanticColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val liveGlow: Color
)

@Immutable
data class RootSpaceExtras(
    val headerBrush: Brush,
    val headerStart: Color,
    val headerEnd: Color,
    val bgAnimation: BgAnimation = BgAnimation.SPACE,
    val headerStyle: HeaderStyle = HeaderStyle.GRADIENT,
    val outlines: Boolean = true,
    val glassCards: Boolean = true
)

val LocalSemanticColors = staticCompositionLocalOf {
    SemanticColors(
        success = Color(0xFF34D399),
        successContainer = Color(0xFF0A3327),
        warning = Color(0xFFFBBF24),
        warningContainer = Color(0xFF3B2809),
        info = Color(0xFF38BDF8),
        infoContainer = Color(0xFF0E2B42),
        liveGlow = Color(0xFF2EE6B6)
    )
}

val LocalRootSpaceExtras = staticCompositionLocalOf {
    RootSpaceExtras(
        headerBrush = Brush.linearGradient(listOf(Color(0xFF1E1450), Color(0xFF7C4DFF))),
        headerStart = Color(0xFF1E1450),
        headerEnd = Color(0xFF7C4DFF)
    )
}

// Material 3 Expressive rounded geometry
val RootSpaceShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private fun readableOn(c: Color): Color =
    if (c.luminance() > 0.45f) Color(0xFF111116) else Color.White

fun Palette.toColorScheme(): ColorScheme {
    val p = Color(primary)
    val s = Color(secondary)
    val t = Color(tertiary)
    val rawBg = Color(background)
    val rawSurf = Color(surface)
    val dark = rawBg.luminance() < 0.5f

    val bg = if (dark) rawBg else lerp(rawBg, Color(0xFFE4E2EC), 0.55f)
    val surf = if (dark) rawSurf else lerp(bg, Color.White, 0.72f)
    val onBg = if (dark) Color(0xFFE9E4F5) else Color(0xFF1A1A24)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val primaryContainer = lerp(p, bg, if (dark) 0.58f else 0.78f)
    val secondaryContainer = lerp(s, bg, if (dark) 0.62f else 0.80f)
    val tertiaryContainer = lerp(t, bg, if (dark) 0.62f else 0.80f)

    return base.copy(
        primary = p,
        onPrimary = readableOn(p),
        primaryContainer = primaryContainer,
        onPrimaryContainer = readableOn(primaryContainer),
        secondary = s,
        onSecondary = readableOn(s),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = readableOn(secondaryContainer),
        tertiary = t,
        onTertiary = readableOn(t),
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = readableOn(tertiaryContainer),
        background = bg,
        onBackground = onBg,
        surface = bg,
        onSurface = onBg,
        surfaceVariant = if (dark) lerp(surf, onBg, 0.08f) else lerp(bg, onBg, 0.06f),
        onSurfaceVariant = if (dark) lerp(onBg, bg, 0.28f) else lerp(onBg, bg, 0.34f),
        surfaceContainerLowest = if (dark) lerp(bg, Color.Black, 0.35f) else lerp(bg, Color.Black, 0.04f),
        surfaceContainerLow = if (dark) lerp(bg, surf, 0.5f) else lerp(bg, Color.White, 0.45f),
        surfaceContainer = surf,
        surfaceContainerHigh = if (dark) lerp(surf, onBg, 0.06f) else lerp(surf, Color.White, 0.55f),
        surfaceContainerHighest = if (dark) lerp(surf, onBg, 0.12f) else Color.White,
        surfaceTint = p,
        inverseSurface = onBg,
        inverseOnSurface = bg,
        outline = if (dark) lerp(onBg, bg, 0.48f) else lerp(onBg, bg, 0.56f),
        outlineVariant = if (dark) lerp(onBg, bg, 0.76f) else lerp(onBg, bg, 0.72f)
    )
}

@Composable
fun RootSpaceTheme(
    preferences: SpacePreferences = SpacePreferences(),
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val mode = ThemeMode.fromKey(preferences.themeMode)
    val useDark = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val preset = ThemePresets.byId(preferences.themePresetId)
    val palette = if (useDark) preset.dark else preset.light

    var scheme = palette.toColorScheme()
    if (preferences.pureBlack && useDark) {
        scheme = scheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = lerp(Color.Black, scheme.surfaceContainer, 0.5f),
            inverseOnSurface = Color.Black
        )
    }

    val headerStart = Color(palette.headerStart)
    val headerEnd = Color(palette.headerEnd)
    val extras = RootSpaceExtras(
        headerBrush = Brush.linearGradient(listOf(headerStart, headerEnd)),
        headerStart = headerStart,
        headerEnd = headerEnd,
        bgAnimation = BgAnimation.fromKey(preferences.bgAnimation),
        headerStyle = HeaderStyle.fromKey(preferences.headerStyle),
        outlines = preferences.cardOutlines,
        glassCards = preferences.glassCards
    )

    val semantic = if (useDark) {
        SemanticColors(
            success = Color(0xFF34D399),
            successContainer = Color(0xFF0A3327),
            warning = Color(0xFFFBBF24),
            warningContainer = Color(0xFF3A280A),
            info = Color(0xFF60A5FA),
            infoContainer = Color(0xFF102A45),
            liveGlow = Color(0xFF2EE6B6)
        )
    } else {
        SemanticColors(
            success = Color(0xFF047857),
            successContainer = Color(0xFFD1FAE5),
            warning = Color(0xFFB45309),
            warningContainer = Color(0xFFFEF3C7),
            info = Color(0xFF0369A1),
            infoContainer = Color(0xFFE0F2FE),
            liveGlow = Color(0xFF059669)
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !useDark
                isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    CompositionLocalProvider(
        LocalSemanticColors provides semantic,
        LocalRootSpaceExtras provides extras
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = RootSpaceTypography,
            shapes = RootSpaceShapes,
            content = content
        )
    }
}
