package com.example.ui.theme

import androidx.compose.runtime.Immutable

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light");

    companion object {
        fun fromKey(key: String): ThemeMode = entries.firstOrNull { it.name == key } ?: DARK
    }
}

enum class HeaderStyle(val label: String) {
    GRADIENT("Gradient"),
    GLASS("Glass"),
    SOLID("Solid");

    companion object {
        fun fromKey(key: String): HeaderStyle = entries.firstOrNull { it.name == key } ?: GRADIENT
    }
}

enum class BgAnimation(val label: String) {
    SPACE("Space"),
    AURORA("Aurora"),
    PARTICLES("Particles"),
    WAVES("Waves"),
    CIRCLES("Circles"),
    NONE("None");

    companion object {
        fun fromKey(key: String): BgAnimation = entries.firstOrNull { it.name == key } ?: SPACE
    }
}

@Immutable
data class Palette(
    val primary: Long,
    val secondary: Long,
    val tertiary: Long,
    val background: Long,
    val surface: Long,
    val headerStart: Long,
    val headerEnd: Long
)

@Immutable
data class ThemePreset(
    val id: String,
    val name: String,
    val dark: Palette,
    val light: Palette
)

object ThemePresets {
    val all = listOf(
        ThemePreset(
            id = "twinn",
            name = "Twinn Violet",
            dark = Palette(0xFFB9A3FF, 0xFF2EE6B6, 0xFFFFB0CB, 0xFF0F0D1A, 0xFF1C1830, 0xFF1E1450, 0xFF7C4DFF),
            light = Palette(0xFF5B30E0, 0xFF006B54, 0xFFB4245E, 0xFFFCF8FF, 0xFFF0EBF8, 0xFF1E1450, 0xFF7C4DFF)
        ),
        ThemePreset(
            id = "midnight",
            name = "Midnight AMOLED",
            dark = Palette(0xFF82B1FF, 0xFF64FFDA, 0xFFFF8A80, 0xFF05070D, 0xFF131722, 0xFF0D1B3D, 0xFF2962FF),
            light = Palette(0xFF2962FF, 0xFF00897B, 0xFFD32F2F, 0xFFF7F9FF, 0xFFE8EEFB, 0xFF0D1B3D, 0xFF2962FF)
        ),
        ThemePreset(
            id = "emerald",
            name = "Emerald Core",
            dark = Palette(0xFF34D399, 0xFF38BDF8, 0xFFFBBF24, 0xFF091112, 0xFF132022, 0xFF064E3B, 0xFF10B981),
            light = Palette(0xFF047857, 0xFF0369A1, 0xFFB45309, 0xFFF4FBF8, 0xFFE5F3ED, 0xFF064E3B, 0xFF10B981)
        ),
        ThemePreset(
            id = "ocean",
            name = "Ocean",
            dark = Palette(0xFF4FC3F7, 0xFF80CBC4, 0xFFFFCC80, 0xFF06131C, 0xFF10242F, 0xFF01579B, 0xFF00ACC1),
            light = Palette(0xFF0277BD, 0xFF00796B, 0xFFEF6C00, 0xFFF3FAFE, 0xFFE1F1F8, 0xFF01579B, 0xFF00ACC1)
        ),
        ThemePreset(
            id = "sunset",
            name = "Sunset",
            dark = Palette(0xFFFF9E80, 0xFFFFD180, 0xFFF48FB1, 0xFF1A0E0E, 0xFF2A1818, 0xFFB71C1C, 0xFFFF6F00),
            light = Palette(0xFFD84315, 0xFFB26A00, 0xFFC2185B, 0xFFFFF8F4, 0xFFFBE9E0, 0xFFB71C1C, 0xFFFF6F00)
        ),
        ThemePreset(
            id = "dracula",
            name = "Dracula",
            dark = Palette(0xFFBD93F9, 0xFF50FA7B, 0xFFFF79C6, 0xFF1E1F29, 0xFF282A36, 0xFF282A36, 0xFF6272A4),
            light = Palette(0xFF7C4DD6, 0xFF1E8F45, 0xFFC2367F, 0xFFF8F8F2, 0xFFECECF4, 0xFF282A36, 0xFF6272A4)
        ),
        ThemePreset(
            id = "matcha",
            name = "Matcha",
            dark = Palette(0xFFA8C686, 0xFFE8D8A8, 0xFFF2A07B, 0xFF10140C, 0xFF1C2316, 0xFF2F4A22, 0xFF7A9A55),
            light = Palette(0xFF4E6E31, 0xFF7A6A2E, 0xFFB5532A, 0xFFFBFCF5, 0xFFEDF1E3, 0xFF2F4A22, 0xFF7A9A55)
        ),
        ThemePreset(
            id = "nord",
            name = "Nord",
            dark = Palette(0xFF88C0D0, 0xFFA3BE8C, 0xFFEBCB8B, 0xFF242933, 0xFF323947, 0xFF3B4252, 0xFF5E81AC),
            light = Palette(0xFF5E81AC, 0xFF4F7A3A, 0xFFA87B12, 0xFFECEFF4, 0xFFE5E9F0, 0xFF3B4252, 0xFF5E81AC)
        )
    )

    fun byId(id: String): ThemePreset = all.firstOrNull { it.id == id } ?: all.first()
}
