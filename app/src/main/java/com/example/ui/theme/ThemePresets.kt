package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

@Immutable
data class ThemePalette(
    val primary: Long,
    val secondary: Long,
    val tertiary: Long,
    val background: Long,
    val surface: Long,
    val headerStart: Long,
    val headerEnd: Long
)

@Immutable
data class TwinThemePreset(
    val id: String,
    val name: String,
    val dark: ThemePalette,
    val light: ThemePalette
)

/**
 * Material 3 color palettes starting with a clean, neutral single-accent default.
 */
object TwinThemePresets {
    val all: List<TwinThemePreset> = listOf(
        TwinThemePreset(
            id = "clean",
            name = "Clean",
            dark = ThemePalette(
                primary = 0xFF60A5FA,
                secondary = 0xFF60A5FA,
                tertiary = 0xFF93C5FD,
                background = 0xFF0E1116,
                surface = 0xFF171B22,
                headerStart = 0xFF141E30,
                headerEnd = 0xFF1E3A5F
            ),
            light = ThemePalette(
                primary = 0xFF1D4ED8,
                secondary = 0xFF1D4ED8,
                tertiary = 0xFF2563EB,
                background = 0xFFF4F6F9,
                surface = 0xFFFFFFFF,
                headerStart = 0xFF162544,
                headerEnd = 0xFF1D4ED8
            )
        ),
        TwinThemePreset(
            id = "twinn",
            name = "Violet",
            dark = ThemePalette(
                primary = 0xFFB9A3FF,
                secondary = 0xFF2EE6B6,
                tertiary = 0xFFFFB0CB,
                background = 0xFF0E0C18,
                surface = 0xFF1A162D,
                headerStart = 0xFF241663,
                headerEnd = 0xFF7C4DFF
            ),
            light = ThemePalette(
                primary = 0xFF5B30E0,
                secondary = 0xFF007A5E,
                tertiary = 0xFFC22563,
                background = 0xFFF5F1FF,
                surface = 0xFFFFFFFF,
                headerStart = 0xFF2A196E,
                headerEnd = 0xFF7C4DFF
            )
        ),
        TwinThemePreset(
            id = "midnight",
            name = "Midnight",
            dark = ThemePalette(
                primary = 0xFF7EB3FF,
                secondary = 0xFF5CE1C6,
                tertiary = 0xFFFF8A80,
                background = 0xFF060913,
                surface = 0xFF131722,
                headerStart = 0xFF0A1429,
                headerEnd = 0xFF1C3B75
            ),
            light = ThemePalette(
                primary = 0xFF2962FF,
                secondary = 0xFF00897B,
                tertiary = 0xFFD84315,
                background = 0xFFF0F4FF,
                surface = 0xFFFFFFFF,
                headerStart = 0xFF0D1B3D,
                headerEnd = 0xFF1E4499
            )
        ),
        TwinThemePreset(
            id = "ocean",
            name = "Ocean",
            dark = ThemePalette(
                primary = 0xFF4FC3F7,
                secondary = 0xFF80CBC4,
                tertiary = 0xFFFFCC80,
                background = 0xFF06131C,
                surface = 0xFF0F2330,
                headerStart = 0xFF01579B,
                headerEnd = 0xFF00ACC1
            ),
            light = ThemePalette(
                primary = 0xFF0277BD,
                secondary = 0xFF00796B,
                tertiary = 0xFFEF6C00,
                background = 0xFFEFF8FD,
                surface = 0xFFFFFFFF,
                headerStart = 0xFF01579B,
                headerEnd = 0xFF00ACC1
            )
        ),
        TwinThemePreset(
            id = "forest",
            name = "Emerald",
            dark = ThemePalette(
                primary = 0xFF7CE89E,
                secondary = 0xFFDCE775,
                tertiary = 0xFFFFB74D,
                background = 0xFF0A140D,
                surface = 0xFF15251A,
                headerStart = 0xFF145A32,
                headerEnd = 0xFF2ECC71
            ),
            light = ThemePalette(
                primary = 0xFF1E7E46,
                secondary = 0xFF7A7214,
                tertiary = 0xFFE65100,
                background = 0xFFF0F9F2,
                surface = 0xFFFFFFFF,
                headerStart = 0xFF145A32,
                headerEnd = 0xFF27AE60
            )
        ),
        TwinThemePreset(
            id = "sunset",
            name = "Sunset",
            dark = ThemePalette(
                primary = 0xFFFF9E80,
                secondary = 0xFFFFD180,
                tertiary = 0xFFF48FB1,
                background = 0xFF180C0D,
                surface = 0xFF291618,
                headerStart = 0xFFB71C1C,
                headerEnd = 0xFFFF6F00
            ),
            light = ThemePalette(
                primary = 0xFFBF360C,
                secondary = 0xFFB26A00,
                tertiary = 0xFFC2185B,
                background = 0xFFFFF4EF,
                surface = 0xFFFFFFFF,
                headerStart = 0xFFB71C1C,
                headerEnd = 0xFFFF6F00
            )
        ),
        TwinThemePreset(
            id = "rose",
            name = "Rose",
            dark = ThemePalette(
                primary = 0xFFF8BBD0,
                secondary = 0xFFCE93D8,
                tertiary = 0xFFFFE082,
                background = 0xFF170B12,
                surface = 0xFF281520,
                headerStart = 0xFF880E4F,
                headerEnd = 0xFFEC407A
            ),
            light = ThemePalette(
                primary = 0xFFC2185B,
                secondary = 0xFF7B1FA2,
                tertiary = 0xFFB28704,
                background = 0xFFFFF3F8,
                surface = 0xFFFFFFFF,
                headerStart = 0xFF880E4F,
                headerEnd = 0xFFEC407A
            )
        ),
        TwinThemePreset(
            id = "nord",
            name = "Nord",
            dark = ThemePalette(
                primary = 0xFF88C0D0,
                secondary = 0xFFA3BE8C,
                tertiary = 0xFFEBCB8B,
                background = 0xFF232833,
                surface = 0xFF2F3645,
                headerStart = 0xFF2E3440,
                headerEnd = 0xFF5E81AC
            ),
            light = ThemePalette(
                primary = 0xFF4C6E99,
                secondary = 0xFF4F7A3A,
                tertiary = 0xFFA87B12,
                background = 0xFFECEFF4,
                surface = 0xFFFFFFFF,
                headerStart = 0xFF3B4252,
                headerEnd = 0xFF5E81AC
            )
        ),
        TwinThemePreset(
            id = "cyberpunk",
            name = "Neon Pulse",
            dark = ThemePalette(
                primary = 0xFFFF5AE0,
                secondary = 0xFF00F0FF,
                tertiary = 0xFFF9F002,
                background = 0xFF090212,
                surface = 0xFF180A2B,
                headerStart = 0xFF3A0CA3,
                headerEnd = 0xFFE91E9E
            ),
            light = ThemePalette(
                primary = 0xFFC2009E,
                secondary = 0xFF007C8A,
                tertiary = 0xFF8A8200,
                background = 0xFFFFF2FC,
                surface = 0xFFFFFFFF,
                headerStart = 0xFF3A0CA3,
                headerEnd = 0xFFE91E9E
            )
        )
    )

    fun byId(id: String): TwinThemePreset = all.firstOrNull { it.id == id } ?: all.first()
}

private fun contrastRatio(fg: Color, bg: Color): Float {
    val l1 = maxOf(fg.luminance(), bg.luminance())
    val l2 = minOf(fg.luminance(), bg.luminance())
    return (l1 + 0.05f) / (l2 + 0.05f)
}

private fun readableOn(c: Color): Color {
    val darkInk = Color(0xFF0B1220)
    return if (contrastRatio(darkInk, c) >= contrastRatio(Color.White, c)) darkInk else Color.White
}

fun ThemePalette.toM3ColorScheme(): ColorScheme {
    val p = Color(primary)
    val s = Color(secondary)
    val t = Color(tertiary)
    val rawBg = Color(background)
    val rawSurf = Color(surface)
    val dark = rawBg.luminance() < 0.5f

    val bg = rawBg
    val surf = if (dark) rawSurf else Color.White
    val onBg = if (dark) Color(0xFFF1F3F7) else Color(0xFF11141A)
    val base = if (dark) darkColorScheme() else lightColorScheme()

    val primaryContainer = if (dark) lerp(p, bg, 0.62f) else lerp(p, Color.White, 0.80f)
    val secondaryContainer = if (dark) lerp(s, bg, 0.66f) else lerp(s, Color.White, 0.82f)
    val tertiaryContainer = if (dark) lerp(t, bg, 0.66f) else lerp(t, Color.White, 0.82f)

    return base.copy(
        primary = p,
        onPrimary = readableOn(p),
        primaryContainer = primaryContainer,
        onPrimaryContainer = if (dark) lerp(p, Color.White, 0.45f) else lerp(p, Color.Black, 0.35f),
        secondary = s,
        onSecondary = readableOn(s),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = if (dark) lerp(s, Color.White, 0.45f) else lerp(s, Color.Black, 0.35f),
        tertiary = t,
        onTertiary = readableOn(t),
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = if (dark) lerp(t, Color.White, 0.45f) else lerp(t, Color.Black, 0.35f),
        background = bg,
        onBackground = onBg,
        surface = surf,
        onSurface = onBg,
        surfaceVariant = if (dark) lerp(surf, onBg, 0.09f) else lerp(bg, onBg, 0.07f),
        onSurfaceVariant = if (dark) lerp(onBg, bg, 0.28f) else lerp(onBg, bg, 0.34f),
        surfaceContainerLowest = if (dark) lerp(bg, Color.Black, 0.35f) else lerp(bg, Color.Black, 0.04f),
        surfaceContainerLow = if (dark) lerp(bg, surf, 0.55f) else lerp(bg, Color.White, 0.45f),
        surfaceContainer = surf,
        surfaceContainerHigh = if (dark) lerp(surf, onBg, 0.06f) else lerp(surf, Color.White, 0.60f),
        surfaceContainerHighest = if (dark) lerp(surf, onBg, 0.12f) else Color.White,
        surfaceTint = p,
        outline = if (dark) lerp(onBg, bg, 0.48f) else lerp(onBg, bg, 0.55f),
        outlineVariant = if (dark) lerp(onBg, bg, 0.76f) else lerp(onBg, bg, 0.72f),
        error = if (dark) DarkDanger else LightDanger,
        onError = Color.White,
        errorContainer = if (dark) DarkDangerContainer else LightDangerContainer,
        onErrorContainer = if (dark) DarkDanger else LightDanger
    )
}
