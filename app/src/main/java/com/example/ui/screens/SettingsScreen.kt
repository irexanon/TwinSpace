package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.AppThemeMode
import com.example.data.BackdropStyle
import com.example.data.SizeCacheStore
import com.example.data.SpacePreferences
import com.example.domain.ProbeGateState
import com.example.ui.components.ConnectedButtonGroup
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SectionHeader
import com.example.ui.components.ToggleRow
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.TwinThemePresets
import com.example.ui.theme.pressScale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    preferences: SpacePreferences,
    probeGate: ProbeGateState,
    trashCount: Int,
    trashBytes: Long,
    onBack: () -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onOpenAppearance: () -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onToggleHideInRecents: (Boolean) -> Unit,
    onToggleAutoLaunch: (Boolean) -> Unit,
    onToggleIsolateExt: (Boolean) -> Unit,
    onOpenBackups: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenAbout: () -> Unit
) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val currentTheme = AppThemeMode.fromKey(preferences.themeMode)
    val canIsolateExt = probeGate.canIsolateExternalBindMount
    val presetName = if (preferences.dynamicColor) {
        "Material You"
    } else {
        TwinThemePresets.byId(preferences.themePresetId).name
    }
    val backdropName = BackdropStyle.fromKey(preferences.backdropStyle).label

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = Spacing.xxl
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "title") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = c.surface.copy(alpha = 0.82f),
                    border = BorderStroke(1.dp, c.separator.copy(alpha = 0.45f))
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), tint = c.accent)
                    }
                }
                Spacer(Modifier.width(Spacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.nav_settings),
                        style = MaterialTheme.typography.headlineSmall,
                        color = c.labelPrimary
                    )
                    Text(
                        text = "Personalize look, security, and vault tools",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelSecondary
                    )
                }
            }
        }

        item(key = "appearance") {
            Column {
                SectionHeader(stringResource(R.string.settings_appearance))
                GroupedCard {
                    val cardInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Spacing.sm)
                            .pressScale(cardInteraction, targetScale = 0.98f)
                            .clip(RoundedCornerShape(Radii.md))
                            .background(visuals.headerBrush)
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(Radii.md))
                            .clickable(
                                interactionSource = cardInteraction,
                                indication = androidx.compose.material3.ripple(color = Color.White),
                                role = Role.Button,
                                onClick = onOpenAppearance
                            )
                            .heightIn(min = 84.dp)
                            .padding(Spacing.md)
                            .testTag("settings_appearance_row")
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Palette,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Spacer(Modifier.width(Spacing.sm))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_appearance),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        text = "Theme, colors, AMOLED black & backdrops",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.84f)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AppearanceMetaChip(text = presetName)
                                AppearanceMetaChip(text = "$backdropName backdrop")
                                if (preferences.pureBlack) {
                                    AppearanceMetaChip(text = "AMOLED Black")
                                }
                            }
                        }
                    }
                    Box(
                        modifier = Modifier.padding(
                            start = Spacing.sm,
                            end = Spacing.sm,
                            bottom = Spacing.sm
                        )
                    ) {
                        ConnectedButtonGroup(
                            options = AppThemeMode.entries,
                            selected = currentTheme,
                            labelOf = { it.label },
                            onSelect = onSelectTheme,
                            testTagPrefix = "theme_chip"
                        )
                    }
                }
            }
        }

        item(key = "security") {
            Column {
                SectionHeader(stringResource(R.string.settings_security))
                GroupedCard {
                    ToggleRow(
                        title = stringResource(R.string.settings_biometric_lock),
                        subtitle = stringResource(R.string.settings_biometric_lock_desc),
                        checked = preferences.biometricLockEnabled,
                        onCheckedChange = onToggleBiometric,
                        testTag = "toggle_biometric_lock"
                    )
                    HairlineDivider()
                    ToggleRow(
                        title = stringResource(R.string.settings_hide_recents),
                        subtitle = stringResource(R.string.settings_hide_recents_desc),
                        checked = preferences.hideInRecents,
                        onCheckedChange = onToggleHideInRecents,
                        testTag = "toggle_hide_in_recents"
                    )
                    HairlineDivider()
                    ToggleRow(
                        title = stringResource(R.string.settings_auto_launch),
                        checked = preferences.autoLaunchOnSwitch,
                        onCheckedChange = onToggleAutoLaunch,
                        testTag = "toggle_auto_launch"
                    )
                    HairlineDivider()
                    ToggleRow(
                        title = stringResource(R.string.settings_isolate_ext),
                        subtitle = if (canIsolateExt) {
                            "Also swap external app files by default"
                        } else {
                            "Unavailable: external check did not pass"
                        },
                        checked = preferences.isolateExternalByDefault && canIsolateExt,
                        enabled = canIsolateExt,
                        onCheckedChange = onToggleIsolateExt,
                        testTag = "toggle_isolate_ext"
                    )
                }
            }
        }

        item(key = "data") {
            Column {
                SectionHeader("Data")
                GroupedCard {
                    GroupedRow(
                        title = stringResource(R.string.settings_backups),
                        subtitle = "Password-encrypted export & restore",
                        leading = { SettingsIconBadge(Icons.Rounded.Backup, c.accent, c.accentContainer) },
                        showChevron = true,
                        onClick = onOpenBackups,
                        testTag = "settings_backups_row"
                    )
                    HairlineDivider(startIndent = 64.dp)
                    val trashSubtitle = if (trashCount == 0) {
                        "Empty"
                    } else {
                        "$trashCount item${if (trashCount == 1) "" else "s"} · ${SizeCacheStore.formatBytes(trashBytes)}"
                    }
                    GroupedRow(
                        title = stringResource(R.string.settings_trash),
                        subtitle = trashSubtitle,
                        leading = { SettingsIconBadge(Icons.Rounded.DeleteOutline, c.accent, c.accentContainer) },
                        showChevron = true,
                        onClick = onOpenTrash,
                        testTag = "settings_trash_row"
                    )
                }
            }
        }

        item(key = "system") {
            Column {
                SectionHeader("System")
                GroupedCard {
                    val diagSub = when {
                        probeGate.canMutateAccounts -> "Check passed · Last switch ${preferences.lastSwitchDurationMs} ms"
                        else -> "Compatibility check required"
                    }
                    GroupedRow(
                        title = stringResource(R.string.settings_diagnostics),
                        subtitle = diagSub,
                        leading = {
                            SettingsIconBadge(
                                icon = Icons.Rounded.Speed,
                                fg = if (probeGate.canMutateAccounts) c.success else c.warning,
                                bg = if (probeGate.canMutateAccounts) c.successContainer else c.warningContainer
                            )
                        },
                        showChevron = true,
                        onClick = onOpenDiagnostics,
                        testTag = "settings_diagnostics_row"
                    )
                    HairlineDivider(startIndent = 64.dp)
                    GroupedRow(
                        title = stringResource(R.string.settings_advanced),
                        subtitle = "Firewall, notifications, background limits, freeze",
                        leading = { SettingsIconBadge(Icons.Rounded.Build, c.accent, c.accentContainer) },
                        showChevron = true,
                        onClick = onOpenAdvanced,
                        testTag = "settings_advanced_row"
                    )
                    HairlineDivider(startIndent = 64.dp)
                    GroupedRow(
                        title = stringResource(R.string.settings_about),
                        subtitle = "Honest limits and version info",
                        leading = { SettingsIconBadge(Icons.Rounded.Info, c.labelSecondary, c.surfaceSecondary) },
                        showChevron = true,
                        onClick = onOpenAbout,
                        testTag = "settings_about_row"
                    )
                }
            }
        }

        item {
            Text(
                text = "HollowSpace ${BuildConfig.VERSION_NAME} · ${BuildConfig.APPLICATION_ID}",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
                modifier = Modifier.padding(horizontal = Spacing.sm)
            )
            Spacer(Modifier.height(Spacing.sm))
        }
    }
}

@Composable
private fun AppearanceMetaChip(text: String) {
    Surface(
        shape = RoundedCornerShape(Radii.pill),
        color = Color.White.copy(alpha = 0.16f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SettingsIconBadge(icon: ImageVector, fg: Color, bg: Color) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
    }
}
