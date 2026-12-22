package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WorkOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.ProfileSlotQuota
import com.example.root.SpaceCreationMode
import com.example.ui.theme.LocalSemanticColors

/**
 * iOS-inspired ModalBottomSheet for creating a clean zero-bloat space.
 * Surfaces live AOSP profile slot availability and beginner-friendly presets.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateSpaceSheet(
    quotas: ProfileSlotQuota,
    defaultAutoTrim: Boolean,
    defaultHideEssentialIcons: Boolean,
    suggestedName: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, mode: SpaceCreationMode, autoTrim: Boolean, hideEssentialIcons: Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val initialMode = remember(quotas) {
        when {
            quotas.cloneAvailable -> SpaceCreationMode.CLONE_SPACE
            quotas.privateAvailable -> SpaceCreationMode.PRIVATE_VAULT
            quotas.managedAvailable -> SpaceCreationMode.WORK_SANDBOX
            else -> SpaceCreationMode.CLONE_SPACE
        }
    }

    var name by remember { mutableStateOf(suggestedName) }
    var selectedMode by remember { mutableStateOf(initialMode) }
    var autoTrim by remember { mutableStateOf(defaultAutoTrim) }
    var hideEssentialIcons by remember { mutableStateOf(defaultHideEssentialIcons) }

    val quickNames = remember { listOf("Alt Social", "Gaming", "Work", "Private") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Sheet Title
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.space_create_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "Isolated Android profile with original app signatures and zero OEM bloat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Space name + quick preset chips
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(30) },
                    label = { Text(stringResource(R.string.space_name_label)) },
                    placeholder = { Text(stringResource(R.string.space_name_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_space_name_input")
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    quickNames.forEach { preset ->
                        FilterChip(
                            selected = name.equals(preset, ignoreCase = true),
                            onClick = { name = preset },
                            label = { Text(preset) }
                        )
                    }
                }
            }

            // Profile Type Picker (M3 Expressive grouped segmented list with live quota badges)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Profile Architecture",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val modes = SpaceCreationMode.entries
                    modes.forEachIndexed { idx, mode ->
                        val available = quotas.isAvailable(mode)
                        val icon = when (mode) {
                            SpaceCreationMode.CLONE_SPACE -> Icons.Rounded.Layers
                            SpaceCreationMode.PRIVATE_VAULT -> Icons.Rounded.Lock
                            SpaceCreationMode.WORK_SANDBOX -> Icons.Rounded.WorkOutline
                        }
                        ProfileModeSegment(
                            index = idx,
                            count = modes.size,
                            icon = icon,
                            title = mode.title,
                            subtitle = mode.subtitle,
                            quotaLabel = quotas.quotaLabel(mode),
                            available = available,
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            tag = "mode_${mode.name.lowercase()}"
                        )
                    }
                }
            }

            // Zero-Bloat Hygiene Toggles
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Zero-Bloat Hygiene",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SheetToggleSegment(
                        index = 0,
                        count = 2,
                        icon = Icons.Rounded.AutoFixHigh,
                        title = stringResource(R.string.settings_auto_trim),
                        subtitle = stringResource(R.string.settings_auto_trim_desc),
                        checked = autoTrim,
                        onCheckedChange = { autoTrim = it },
                        tag = "create_toggle_auto_trim"
                    )
                    SheetToggleSegment(
                        index = 1,
                        count = 2,
                        icon = Icons.Rounded.VisibilityOff,
                        title = stringResource(R.string.settings_hide_essential_icons),
                        subtitle = stringResource(R.string.settings_hide_essential_icons_desc),
                        checked = hideEssentialIcons,
                        enabled = autoTrim,
                        onCheckedChange = { hideEssentialIcons = it },
                        tag = "create_toggle_hide_icons"
                    )
                }
            }

            // Primary CTA
            Button(
                onClick = {
                    onConfirm(
                        name.trim().ifEmpty { suggestedName },
                        selectedMode,
                        autoTrim,
                        hideEssentialIcons
                    )
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("confirm_create_space_button")
            ) {
                Text(
                    text = stringResource(R.string.btn_create),
                    style = MaterialTheme.typography.titleSmall
                )
            }
        }
    }
}

@Composable
private fun ProfileModeSegment(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    quotaLabel: String,
    available: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    val semantic = LocalSemanticColors.current
    val shape = segmentedShape(index, count)
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainer,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBubble(
                icon = icon,
                containerColor = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (selected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurface
                    )
                    StatusTag(
                        text = quotaLabel,
                        containerColor = if (available) semantic.infoContainer else MaterialTheme.colorScheme.errorContainer,
                        contentColor = if (available) semantic.info else MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SheetToggleSegment(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    SegmentedItemCard(index = index, count = count) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onCheckedChange
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked && enabled) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ExpressiveSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    }
}
