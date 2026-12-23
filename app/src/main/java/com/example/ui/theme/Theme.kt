package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.data.AppThemeMode
import com.example.data.BackdropStyle
import com.example.data.SpacePreferences

private val TwinSpaceShapes = Shapes(
    extraSmall = RoundedCornerShape(Radii.xs),
    small = RoundedCornerShape(Radii.sm),
    medium = RoundedCornerShape(Radii.md),
    large = RoundedCornerShape(Radii.lg),
    extraLarge = RoundedCornerShape(Radii.xl)
)

object TwinTheme {
    val colors: TwinSpaceColors
        @Composable
        @ReadOnlyComposable
        get() = LocalTwinSpaceColors.current

    val visuals: TwinSpaceVisuals
        @Composable
        @ReadOnlyComposable
        get() = LocalTwinSpaceVisuals.current
}

@Composable
fun TwinSpaceTheme(
    preferences: SpacePreferences = SpacePreferences(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val themeMode = AppThemeMode.fromKey(preferences.themeMode)
    val dark = when (themeMode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    val preset = TwinThemePresets.byId(preferences.themePresetId)
    val palette = if (dark) preset.dark else preset.light

    var scheme: ColorScheme
    val headerStart: Color
    val headerEnd: Color

    if (preferences.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        scheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        headerStart = lerp(scheme.primary, Color.Black, 0.52f)
        headerEnd = scheme.primary
    } else {
        scheme = palette.toM3ColorScheme()
        headerStart = Color(palette.headerStart)
        headerEnd = Color(palette.headerEnd)
    }

    if (preferences.pureBlack && dark) {
        scheme = scheme.copy(
            background = Color.Black,
            surface = Color(0xFF101016),
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0A0A10),
            surfaceContainer = Color(0xFF14141D),
            surfaceContainerHigh = Color(0xFF1C1C28)
        )
    }

    val isDarkResolved = scheme.background.luminance() < 0.5f
    val colors = TwinSpaceColors(
        isDark = isDarkResolved,
        background = scheme.background,
        surface = scheme.surfaceContainer,
        surfaceSecondary = scheme.surfaceVariant,
        separator = scheme.outlineVariant,
        labelPrimary = scheme.onBackground,
        labelSecondary = scheme.onSurfaceVariant,
        labelTertiary = scheme.outline,
        accent = scheme.primary,
        accentContainer = scheme.primaryContainer,
        onAccentContainer = scheme.onPrimaryContainer,
        secondary = scheme.secondary,
        secondaryContainer = scheme.secondaryContainer,
        tertiary = scheme.tertiary,
        success = if (isDarkResolved) DarkSuccess else LightSuccess,
        successContainer = if (isDarkResolved) DarkSuccessContainer else LightSuccessContainer,
        warning = if (isDarkResolved) DarkWarning else LightWarning,
        warningContainer = if (isDarkResolved) DarkWarningContainer else LightWarningContainer,
        danger = if (isDarkResolved) DarkDanger else LightDanger,
        dangerContainer = if (isDarkResolved) DarkDangerContainer else LightDangerContainer
    )

    val visuals = TwinSpaceVisuals(
        headerBrush = Brush.linearGradient(listOf(headerStart, headerEnd)),
        headerStart = headerStart,
        headerEnd = headerEnd,
        backdropStyle = BackdropStyle.fromKey(preferences.backdropStyle),
        glassCards = preferences.glassCards,
        cardOutlines = preferences.cardOutlines,
        floatingHeader = preferences.floatingHeader,
        presetId = preset.id
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDarkResolved
                isAppearanceLightNavigationBars = !isDarkResolved
            }
        }
    }

    CompositionLocalProvider(
        LocalTwinSpaceColors provides colors,
        LocalTwinSpaceVisuals provides visuals
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = TwinSpaceTypography,
            shapes = TwinSpaceShapes,
            content = content
        )
    }
}
