package com.example.ui.components

import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentPasteOff
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.AppIsolationState
import com.example.root.DataSnapshot
import com.example.root.SpaceApp
import com.example.viewmodel.RootSpaceViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * iOS-inspired App Control & Isolation Sheet.
 * Consolidates Launch, Freeze/Hide, Utility actions, Kernel/AppOps Privacy switches,
 * and contextual App Data Backups (replacing the standalone Snapshots tab).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppInspectorSheet(
    app: SpaceApp,
    spaceName: String,
    icon: Drawable?,
    isolation: AppIsolationState,
    appSnapshots: List<DataSnapshot>,
    isLoadingIsolation: Boolean,
    isRootGranted: Boolean,
    onDismiss: () -> Unit,
    onLaunch: () -> Unit,
    onToggleFreeze: () -> Unit,
    onForceStop: () -> Unit,
    onClearCache: () -> Unit,
    onClearData: () -> Unit,
    onBackupData: () -> Unit,
    onRestoreSnapshot: (DataSnapshot) -> Unit,
    onDeleteSnapshot: (DataSnapshot) -> Unit,
    onUninstall: () -> Unit,
    onToggleNetwork: (Boolean) -> Unit,
    onToggleNotifMute: (Boolean) -> Unit,
    onToggleBgRestrict: (Boolean) -> Unit,
    onToggleClipboard: (Boolean) -> Unit,
    onToggleAutoFreezeMark: (Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmWipe by remember { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf(false) }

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
            // Identity header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AppIconBadge(drawable = icon, label = app.label, size = 58.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = spaceName.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Primary dual hero actions (Open + Freeze & Hide)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        onDismiss()
                        onLaunch()
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("sheet_launch_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    OneLine(stringResource(R.string.action_launch))
                }
                FilledTonalButton(
                    onClick = onToggleFreeze,
                    enabled = isRootGranted,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("sheet_freeze_button")
                ) {
                    Icon(
                        imageVector = if (app.isFrozen) Icons.Rounded.WbSunny else Icons.Rounded.AcUnit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    OneLine(
                        stringResource(
                            if (app.isFrozen) R.string.action_unfreeze else R.string.action_freeze
                        )
                    )
                }
            }

            // 3-Tile iOS Utility Strip (Force Stop · Clear Cache · Reset Data)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UtilityTile(
                    icon = Icons.Rounded.StopCircle,
                    label = "Force Stop",
                    enabled = isRootGranted,
                    onClick = onForceStop,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sheet_force_stop_button")
                )
                UtilityTile(
                    icon = Icons.Rounded.CleaningServices,
                    label = "Clear Cache",
                    enabled = isRootGranted,
                    onClick = onClearCache,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sheet_clear_cache_button")
                )
                UtilityTile(
                    icon = Icons.Rounded.DeleteSweep,
                    label = "Reset Data",
                    enabled = isRootGranted,
                    onClick = { confirmWipe = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sheet_wipe_data_button")
                )
            }

            // Privacy & Kernel Controls (M3E grouped segmented cards — zero dividers!)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.isolation_section_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (isLoadingIsolation) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    IsolationToggleSegment(
                        index = 0,
                        count = 5,
                        icon = Icons.Rounded.WifiOff,
                        title = stringResource(R.string.iso_network_block),
                        subtitle = stringResource(R.string.iso_network_block_desc),
                        checked = isolation.isNetBlocked,
                        enabled = isRootGranted && app.uid > 10000,
                        onCheckedChange = onToggleNetwork,
                        tag = "toggle_network_block"
                    )
                    IsolationToggleSegment(
                        index = 1,
                        count = 5,
                        icon = Icons.Rounded.NotificationsOff,
                        title = stringResource(R.string.iso_mute_notif),
                        subtitle = stringResource(R.string.iso_mute_notif_desc),
                        checked = isolation.isNotifMuted,
                        enabled = isRootGranted,
                        onCheckedChange = onToggleNotifMute,
                        tag = "toggle_mute_notif"
                    )
                    IsolationToggleSegment(
                        index = 2,
                        count = 5,
                        icon = Icons.Rounded.PowerSettingsNew,
                        title = stringResource(R.string.iso_restrict_bg),
                        subtitle = stringResource(R.string.iso_restrict_bg_desc),
                        checked = isolation.isBgRestricted,
                        enabled = isRootGranted,
                        onCheckedChange = onToggleBgRestrict,
                        tag = "toggle_restrict_bg"
                    )
                    IsolationToggleSegment(
                        index = 3,
                        count = 5,
                        icon = Icons.Rounded.ContentPasteOff,
                        title = stringResource(R.string.iso_block_clipboard),
                        subtitle = stringResource(R.string.iso_block_clipboard_desc),
                        checked = isolation.isClipboardBlocked,
                        enabled = isRootGranted,
                        onCheckedChange = onToggleClipboard,
                        tag = "toggle_block_clipboard"
                    )
                    IsolationToggleSegment(
                        index = 4,
                        count = 5,
                        icon = Icons.Rounded.Layers,
                        title = stringResource(R.string.iso_auto_freeze),
                        subtitle = stringResource(R.string.iso_auto_freeze_desc),
                        checked = app.isAutoFreezeMarked,
                        enabled = true,
                        onCheckedChange = onToggleAutoFreezeMark,
                        tag = "toggle_auto_freeze"
                    )
                }
            }

            // Contextual App Data Backups (scoped to this app — clean, zero separate tab clutter!)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Local Data Backups",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                val totalRows = 1 + appSnapshots.size
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SegmentedItemCard(index = 0, count = totalRows) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = isRootGranted, onClick = onBackupData)
                                .padding(horizontal = 16.dp, vertical = 13.dp)
                                .testTag("sheet_snapshot_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Backup,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Back up logins & data now", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "Saves /data/user/${app.userId}/${app.packageName} locally",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    appSnapshots.forEachIndexed { i, snap ->
                        val formattedTime = remember(snap.timestampMs) {
                            SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date(snap.timestampMs))
                        }
                        SegmentedItemCard(index = i + 1, count = totalRows) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = formattedTime,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = RootSpaceViewModel.formatBytes(snap.sizeBytes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { onRestoreSnapshot(snap) },
                                    enabled = isRootGranted,
                                    contentPadding = TightButtonPadding
                                ) {
                                    Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    OneLine("Restore")
                                }
                                IconButton(onClick = { onDeleteSnapshot(snap) }) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete backup",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Destructive Remove CTA
            OutlinedButton(
                onClick = { confirmUninstall = true },
                enabled = isRootGranted,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("sheet_uninstall_space_button")
            ) {
                Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_uninstall_space))
            }
        }
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Reset ${app.label}?") },
            text = { Text("Clears all logins and data inside $spaceName only. Your main phone app is untouched.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmWipe = false
                        onClearData()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirmWipe = false }) { Text(stringResource(R.string.btn_cancel)) }
            }
        )
    }

    if (confirmUninstall) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Remove ${app.label}?") },
            text = { Text("Removes this clone and its data from $spaceName. Your main phone app stays installed.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmUninstall = false
                        onUninstall()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstall = false }) { Text(stringResource(R.string.btn_cancel)) }
            }
        )
    }
}

@Composable
private fun UtilityTile(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun IsolationToggleSegment(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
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
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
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
