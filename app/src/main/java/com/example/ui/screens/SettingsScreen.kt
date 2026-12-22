package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SpacePreferences
import com.example.root.AndroidSpace
import com.example.ui.components.ExpressiveSwitch
import com.example.ui.components.IconBubble
import com.example.ui.components.RenameSpaceDialog
import com.example.ui.components.SegmentedItemCard
import com.example.ui.components.TwinnCard
import com.example.ui.theme.ThemePresets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: SpacePreferences,
    spaces: List<AndroidSpace>,
    onBack: () -> Unit,
    onOpenAppearance: () -> Unit,
    onAutoTrimChange: (Boolean) -> Unit,
    onHideEssentialIconsChange: (Boolean) -> Unit,
    onShowSystemChange: (Boolean) -> Unit,
    onRenameSpace: (Int, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingSpace by remember { mutableStateOf<AndroidSpace?>(null) }
    val activePreset = ThemePresets.byId(preferences.themePresetId)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent
                ),
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Appearance shortcut
            item(key = "appearance") {
                TwinnCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenAppearance)
                            .padding(16.dp)
                            .testTag("settings_open_appearance"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconBubble(Icons.Rounded.Palette)
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Appearance", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${activePreset.name} · Animated backgrounds & glass cards",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Space Hygiene & Defaults (M3 Expressive grouped list — zero dividers)
            item(key = "engine_defaults") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_engine_defaults),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SettingsSwitchSegment(
                            index = 0,
                            count = 3,
                            icon = Icons.Rounded.AutoFixHigh,
                            title = stringResource(R.string.settings_auto_trim),
                            subtitle = stringResource(R.string.settings_auto_trim_desc),
                            checked = preferences.autoTrimBloat,
                            onCheckedChange = onAutoTrimChange,
                            tag = "setting_auto_trim"
                        )
                        SettingsSwitchSegment(
                            index = 1,
                            count = 3,
                            icon = Icons.Rounded.VisibilityOff,
                            title = stringResource(R.string.settings_hide_essential_icons),
                            subtitle = stringResource(R.string.settings_hide_essential_icons_desc),
                            checked = preferences.hideEssentialIcons,
                            onCheckedChange = onHideEssentialIconsChange,
                            tag = "setting_hide_essential_icons"
                        )
                        SettingsSwitchSegment(
                            index = 2,
                            count = 3,
                            icon = Icons.Rounded.Apps,
                            title = stringResource(R.string.settings_show_system),
                            subtitle = stringResource(R.string.settings_show_system_desc),
                            checked = preferences.showSystemApps,
                            onCheckedChange = onShowSystemChange,
                            tag = "setting_show_system"
                        )
                    }
                }
            }

            // Space nicknames
            if (spaces.isNotEmpty()) {
                item(key = "space_nicknames") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_rename_spaces),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 6.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            spaces.forEachIndexed { idx, space ->
                                SegmentedItemCard(index = idx, count = spaces.size) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { editingSpace = space }
                                            .padding(horizontal = 16.dp, vertical = 14.dp)
                                            .testTag("rename_space_${space.userId}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = space.displayName,
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            Text(
                                                text = "Profile #${space.userId} · ${space.type.label}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "Rename",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // About TwinSpace
            item(key = "about") {
                TwinnCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.settings_about),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            IconBubble(Icons.Rounded.Info)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${stringResource(R.string.app_name)} · ${stringResource(R.string.app_tagline)}",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = stringResource(R.string.settings_about_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingSpace?.let { target ->
        RenameSpaceDialog(
            currentName = target.displayName,
            onDismiss = { editingSpace = null },
            onConfirm = { newName ->
                onRenameSpace(target.userId, newName)
                editingSpace = null
            }
        )
    }
}

@Composable
private fun SettingsSwitchSegment(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    SegmentedItemCard(index = index, count = count) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ExpressiveSwitch(checked = checked, onCheckedChange = null)
        }
    }
}
