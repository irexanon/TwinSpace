package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppThemeMode
import com.example.data.BackdropStyle
import com.example.data.SizeCacheStore
import com.example.data.SpacePreferences
import com.example.domain.MigrationState
import com.example.domain.ProbeGateState
import com.example.ui.components.ConnectedButtonGroup
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SectionHeader
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.TwinThemePresets

@Composable
fun SettingsScreen(
    preferences: SpacePreferences,
    probeGate: ProbeGateState,
    trashCount: Int,
    trashBytes: Long,
    migrationState: MigrationState,
    onBack: () -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onOpenAppearance: () -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onToggleAutoLaunch: (Boolean) -> Unit,
    onToggleIsolateExt: (Boolean) -> Unit,
    onOpenBackups: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenMigration: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenAbout: () -> Unit
) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val currentTheme = AppThemeMode.fromKey(preferences.themeMode)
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
                    GroupedRow(
                        title = "Theme, Colors & Backgrounds",
                        subtitle = "$presetName · $backdropName backdrop",
                        leading = {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(visuals.headerBrush),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Palette, null, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        },
                        showChevron = true,
                        onClick = onOpenAppearance,
                        testTag = "settings_appearance_row"
                    )
                    HairlineDivider(startIndent = Spacing.md)
                    Box(modifier = Modifier.padding(Spacing.sm)) {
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
                    GroupedRow(
                        title = stringResource(R.string.settings_biometric_lock),
                        subtitle = stringResource(R.string.settings_biometric_lock_desc),
                        trailing = {
                            Switch(
                                checked = preferences.biometricLockEnabled,
                                onCheckedChange = onToggleBiometric,
                                modifier = Modifier.testTag("toggle_biometric_lock")
                            )
                        }
                    )
                    HairlineDivider()
                    GroupedRow(
                        title = stringResource(R.string.settings_auto_launch),
                        trailing = {
                            Switch(
                                checked = preferences.autoLaunchOnSwitch,
                                onCheckedChange = onToggleAutoLaunch
                            )
                        }
                    )
                    HairlineDivider()
                    GroupedRow(
                        title = stringResource(R.string.settings_isolate_ext),
                        subtitle = if (probeGate.canIsolateExternal) {
                            "Also swap external app files by default"
                        } else {
                            "Unavailable: external check did not pass"
                        },
                        trailing = {
                            Switch(
                                checked = preferences.isolateExternalByDefault && probeGate.canIsolateExternal,
                                enabled = probeGate.canIsolateExternal,
                                onCheckedChange = onToggleIsolateExt
                            )
                        }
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
                        leading = { SettingsIconBadge(Icons.Rounded.DeleteOutline, c.secondary, c.secondaryContainer) },
                        showChevron = true,
                        onClick = onOpenTrash,
                        testTag = "settings_trash_row"
                    )
                    if (migrationState.legacyVaultPresent) {
                        HairlineDivider(startIndent = 64.dp)
                        GroupedRow(
                            title = "Old vault migration",
                            subtitle = if (migrationState.completed) "Verified (old copy kept)" else "Manual copy & verify available",
                            leading = { SettingsIconBadge(Icons.Rounded.MoveToInbox, c.warning, c.warningContainer) },
                            showChevron = true,
                            onClick = onOpenMigration,
                            testTag = "settings_migration_row"
                        )
                    }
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
                text = "TwinSpace 1.0 · com.irexanon.twinspace",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
                modifier = Modifier.padding(horizontal = Spacing.sm)
            )
            Spacer(Modifier.height(Spacing.sm))
        }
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
