package com.example.ui.screens

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppThemeMode
import com.example.data.BackdropStyle
import com.example.data.SpacePreferences
import com.example.ui.components.ConnectedButtonGroup
import com.example.ui.components.GroupedCard
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SectionHeader
import com.example.ui.components.ToggleRow
import com.example.ui.components.TwinHeroHeader
import com.example.ui.theme.Motion
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.TwinThemePreset
import com.example.ui.theme.TwinThemePresets
import com.example.ui.theme.pressScale
import com.example.ui.theme.rememberReducedMotion

/**
 * Appearance settings screen with clean defaults and optional animated backdrops.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceScreen(
    preferences: SpacePreferences,
    onBack: () -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectPreset: (String) -> Unit,
    onSelectBackdrop: (BackdropStyle) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onTogglePureBlack: (Boolean) -> Unit,
    onToggleGlassCards: (Boolean) -> Unit,
    onToggleCardOutlines: (Boolean) -> Unit,
    onToggleFloatingHeader: (Boolean) -> Unit
) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors
    val currentMode = AppThemeMode.fromKey(preferences.themeMode)
    val currentBackdrop = BackdropStyle.fromKey(preferences.backdropStyle)
    val reduced = rememberReducedMotion()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = Spacing.xxl
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "topbar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = c.surface,
                    border = BorderStroke(1.dp, c.separator.copy(alpha = 0.5f))
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("appearance_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), tint = c.accent)
                    }
                }
                Spacer(Modifier.width(Spacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Appearance", style = MaterialTheme.typography.headlineSmall, color = c.labelPrimary)
                    Text("Theme mode, accent color, and optional backdrop", style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
                }
            }
        }

        // Non-interactive preview of the Home header (no dead action buttons)
        item(key = "live_preview") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radii.xl))
            ) {
                TwinHeroHeader(
                    appCount = 3,
                    accountCount = 7,
                    isProtectedReady = true,
                    onOpenAppearance = {},
                    onOpenSettings = {},
                    applyStatusBarPadding = false,
                    showActions = false
                )
            }
        }

        item(key = "mode") {
            Column {
                SectionHeader("Theme mode")
                GroupedCard {
                    Box(modifier = Modifier.padding(Spacing.sm)) {
                        ConnectedButtonGroup(
                            options = AppThemeMode.entries,
                            selected = currentMode,
                            labelOf = { it.label },
                            onSelect = onSelectThemeMode,
                            testTagPrefix = "appearance_mode"
                        )
                    }
                }
            }
        }

        item(key = "palettes") {
            Column {
                SectionHeader("Accent palette")
                GroupedCard {
                    Column(
                        modifier = Modifier.padding(Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                    ) {
                        TwinThemePresets.all.chunked(2).forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                            ) {
                                rowPresets.forEach { preset ->
                                    val selected = !preferences.dynamicColor && preferences.themePresetId == preset.id
                                    PresetSwatchCard(
                                        preset = preset,
                                        isDark = c.isDark,
                                        selected = selected,
                                        onClick = { onSelectPreset(preset.id) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (rowPresets.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "backdrop") {
            Column {
                SectionHeader("Animated backdrop (optional)")
                GroupedCard {
                    Column(modifier = Modifier.padding(Spacing.sm)) {
                        Text(
                            text = "Off by default. Pauses automatically when system reduced motion is enabled.",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelSecondary,
                            modifier = Modifier.padding(horizontal = Spacing.xxs, vertical = Spacing.xxs)
                        )
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = Spacing.xs),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BackdropStyle.entries.forEach { style ->
                                val isSelected = currentBackdrop == style
                                val bg by animateColorAsState(
                                    targetValue = if (isSelected) c.accentContainer else c.surfaceSecondary.copy(alpha = 0.65f),
                                    animationSpec = if (reduced) tween(0) else tween(Motion.FADE_SHORT_MS),
                                    label = "bg_chip"
                                )
                                val fg by animateColorAsState(
                                    targetValue = if (isSelected) c.onAccentContainer else c.labelSecondary,
                                    animationSpec = if (reduced) tween(0) else tween(Motion.FADE_SHORT_MS),
                                    label = "fg_chip"
                                )
                                val interaction = remember { MutableInteractionSource() }
                                Surface(
                                    shape = RoundedCornerShape(Radii.pill),
                                    color = bg,
                                    border = if (isSelected) BorderStroke(1.5.dp, c.accent) else BorderStroke(1.dp, c.separator.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .heightIn(min = Spacing.touchMin)
                                        .pressScale(interaction)
                                        .semantics { selected = isSelected }
                                        .testTag("backdrop_${style.key.lowercase()}")
                                        .clickable(
                                            interactionSource = interaction,
                                            indication = androidx.compose.material3.ripple(),
                                            role = Role.RadioButton,
                                            onClick = { onSelectBackdrop(style) }
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (isSelected) {
                                            Icon(Icons.Rounded.Check, null, tint = fg, modifier = Modifier.size(16.dp))
                                        }
                                        Text(
                                            text = style.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = fg,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "surface_toggles") {
            Column {
                SectionHeader("Surfaces & header")
                GroupedCard {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        ToggleRow(
                            title = "Material You (Dynamic Color)",
                            subtitle = "Match your phone wallpaper palette",
                            checked = preferences.dynamicColor,
                            onCheckedChange = onToggleDynamicColor,
                            testTag = "toggle_dynamic_color"
                        )
                        HairlineDivider()
                    }
                    ToggleRow(
                        title = "Pure Black (AMOLED)",
                        subtitle = "True black background in dark mode",
                        checked = preferences.pureBlack,
                        onCheckedChange = onTogglePureBlack,
                        testTag = "toggle_pure_black"
                    )
                    HairlineDivider()
                    ToggleRow(
                        title = "Translucent cards",
                        subtitle = "Let an enabled animated backdrop subtly show through",
                        checked = preferences.glassCards,
                        onCheckedChange = onToggleGlassCards,
                        testTag = "toggle_glass_cards"
                    )
                    HairlineDivider()
                    ToggleRow(
                        title = "Card outlines",
                        subtitle = "Show subtle borders around cards",
                        checked = preferences.cardOutlines,
                        onCheckedChange = onToggleCardOutlines,
                        testTag = "toggle_card_outlines"
                    )
                    HairlineDivider()
                    ToggleRow(
                        title = "Floating home header",
                        subtitle = "Inset rounded header banner on the home screen",
                        checked = preferences.floatingHeader,
                        onCheckedChange = onToggleFloatingHeader,
                        testTag = "toggle_floating_header"
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetSwatchCard(
    preset: TwinThemePreset,
    isDark: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = TwinTheme.colors
    val palette = if (isDark) preset.dark else preset.light
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)

    Surface(
        shape = shape,
        color = if (selected) c.accentContainer.copy(alpha = 0.65f) else c.surfaceSecondary.copy(alpha = 0.55f),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) c.accent else c.separator.copy(alpha = 0.4f)
        ),
        modifier = modifier
            .heightIn(min = 66.dp)
            .pressScale(interaction)
            .semantics { this.selected = selected }
            .testTag("preset_${preset.id}")
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                role = Role.RadioButton,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(palette.headerStart), Color(palette.headerEnd))
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                } else {
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(Color(palette.primary))
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = preset.name,
                style = MaterialTheme.typography.labelLarge,
                color = c.labelPrimary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
