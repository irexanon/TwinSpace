package com.example.ui.components

import android.graphics.drawable.Drawable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.ContainerSlot
import com.example.root.ManagedApp
import com.example.root.SlotBackup
import com.example.ui.theme.LocalSemanticColors
import com.example.viewmodel.TwinSpaceViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlotActionsSheet(
    app: ManagedApp,
    slot: ContainerSlot,
    icon: Drawable?,
    backups: List<SlotBackup>,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onSwitch: () -> Unit,
    onRename: (String) -> Unit,
    onBackup: () -> Unit,
    onDeleteBackup: (SlotBackup) -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semantic = LocalSemanticColors.current
    var showRename by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val slotBackups = remember(backups, app.packageName, slot.id) {
        backups.filter { it.packageName == app.packageName && it.slotId == slot.id }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppIconBadge(drawable = icon, label = app.label, size = 48.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = slot.name,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        StatusTag(
                            text = if (slot.isActive) "Active" else "Parked",
                            containerColor = if (slot.isActive) semantic.successContainer
                            else MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = if (slot.isActive) semantic.success
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = buildString {
                            append(app.label)
                            if (slot.sizeDisplay.isNotBlank()) append(" · ${slot.sizeDisplay}")
                            if (slot.includeExternal) append(" · +Android/data")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Primary Hero CTA
            if (slot.isActive) {
                Button(
                    onClick = {
                        onDismiss()
                        onOpen()
                    },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("slot_sheet_open_button")
                ) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Open ${app.label}")
                }
            } else {
                Button(
                    onClick = {
                        onDismiss()
                        onSwitch()
                    },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("slot_sheet_switch_button")
                ) {
                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Switch to ${slot.name}")
                }
            }

            // Grouped management actions
            val actionCount = if (slot.isActive) 3 else 4
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SlotActionRow(
                    index = 0,
                    count = actionCount,
                    icon = Icons.Rounded.DriveFileRenameOutline,
                    title = "Rename container",
                    subtitle = "Change label without touching app data",
                    onClick = { showRename = true },
                    tag = "slot_action_rename"
                )
                SlotActionRow(
                    index = 1,
                    count = actionCount,
                    icon = Icons.Rounded.Archive,
                    title = "Back up container (.tar.gz)",
                    subtitle = "Save a local archive of this account's data",
                    onClick = onBackup,
                    tag = "slot_action_backup"
                )
                SlotActionRow(
                    index = 2,
                    count = actionCount,
                    icon = Icons.Rounded.RestartAlt,
                    title = "Reset to fresh state",
                    subtitle = "Wipe login & app data inside this slot only",
                    tint = semantic.warning,
                    onClick = { confirmReset = true },
                    tag = "slot_action_reset"
                )
                if (!slot.isActive) {
                    SlotActionRow(
                        index = 3,
                        count = actionCount,
                        icon = Icons.Rounded.DeleteOutline,
                        title = "Delete parked container",
                        subtitle = "Permanently remove this slot from the vault",
                        tint = MaterialTheme.colorScheme.error,
                        onClick = { confirmDelete = true },
                        tag = "slot_action_delete"
                    )
                }
            }

            if (slotBackups.isNotEmpty()) {
                val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Saved backups (${slotBackups.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        slotBackups.forEachIndexed { idx, backup ->
                            SegmentedItemCard(index = idx, count = slotBackups.size) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = fmt.format(Date(backup.timestampMs)),
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = "${TwinSpaceViewModel.formatBytes(backup.sizeBytes)} · ${backup.fileName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = { onDeleteBackup(backup) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = stringResource(R.string.btn_delete),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (slot.isActive && app.slots.size > 1) {
                Text(
                    text = "Switch to another container first if you want to delete this active slot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            Spacer(Modifier.height(10.dp))
        }
    }

    if (showRename) {
        RenameSlotDialog(
            currentName = slot.name,
            onDismiss = { showRename = false },
            onConfirm = { newName ->
                showRename = false
                onRename(newName)
            }
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Reset ${slot.name}?") },
            text = {
                Text("This clears all saved logins and data inside \"${slot.name}\" for ${app.label}. Other containers are untouched.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmReset = false
                        onReset()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.btn_cancel)) }
            }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Delete ${slot.name}?") },
            text = {
                Text("Permanently remove \"${slot.name}\" and all data stored inside it from the TwinSpace vault?")
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) { Text(stringResource(R.string.btn_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.btn_cancel)) }
            }
        )
    }
}

@Composable
private fun SlotActionRow(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
    tag: String
) {
    SegmentedItemCard(index = index, count = count) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 13.dp)
                .testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBubble(
                icon = icon,
                containerColor = tint.copy(alpha = 0.14f),
                contentColor = tint
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (tint == MaterialTheme.colorScheme.error) tint else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
