package com.example.ui.components

import android.graphics.drawable.Drawable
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentPasteOff
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.AppIsolationState
import com.example.root.ManagedApp
import com.example.ui.theme.LocalSemanticColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPrivacySheet(
    app: ManagedApp,
    icon: Drawable?,
    isolation: AppIsolationState,
    isLoadingIsolation: Boolean,
    onDismiss: () -> Unit,
    onLaunch: () -> Unit,
    onToggleFreeze: () -> Unit,
    onForceStop: () -> Unit,
    onClearCache: () -> Unit,
    onSetNetworkBlocked: (Boolean) -> Unit,
    onSetNotificationMuted: (Boolean) -> Unit,
    onSetBackgroundRestricted: (Boolean) -> Unit,
    onSetClipboardBlocked: (Boolean) -> Unit,
    onUnenroll: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semantic = LocalSemanticColors.current
    var confirmRemove by remember { mutableStateOf(false) }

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
                AppIconBadge(drawable = icon, label = app.label, size = 50.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${app.packageName} · UID ${if (app.uid > 0) app.uid else "—"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        app.activeSlot?.let { active ->
                            StatusTag(
                                text = "Active: ${active.name}",
                                containerColor = semantic.successContainer,
                                contentColor = semantic.success
                            )
                        }
                        if (app.isFrozen) {
                            StatusTag(
                                text = "Frozen",
                                containerColor = semantic.warningContainer,
                                contentColor = semantic.warning
                            )
                        }
                    }
                }
            }

            // Dual primary actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        onDismiss()
                        onLaunch()
                    },
                    enabled = !app.isFrozen,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("privacy_launch_button")
                ) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.action_launch))
                }
                FilledTonalButton(
                    onClick = onToggleFreeze,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("privacy_freeze_button")
                ) {
                    Icon(
                        imageVector = if (app.isFrozen) Icons.Rounded.PlayArrow else Icons.Rounded.AcUnit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        stringResource(
                            if (app.isFrozen) R.string.action_unfreeze else R.string.action_freeze
                        )
                    )
                }
            }

            // Secondary utilities
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onForceStop,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("privacy_stop_button")
                ) {
                    Icon(Icons.Rounded.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    OneLine(stringResource(R.string.action_force_stop))
                }
                OutlinedButton(
                    onClick = onClearCache,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("privacy_cache_button")
                ) {
                    Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    OneLine(stringResource(R.string.action_clear_cache))
                }
            }

            // Kernel & AppOps Privacy group
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.isolation_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp)
                )
                if (isLoadingIsolation) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PrivacyToggleRow(
                        index = 0,
                        count = 4,
                        icon = Icons.Rounded.WifiOff,
                        title = stringResource(R.string.iso_network_block),
                        subtitle = stringResource(R.string.iso_network_block_desc),
                        checked = isolation.isNetBlocked,
                        onCheckedChange = onSetNetworkBlocked,
                        tag = "toggle_net_block"
                    )
                    PrivacyToggleRow(
                        index = 1,
                        count = 4,
                        icon = Icons.Rounded.NotificationsOff,
                        title = stringResource(R.string.iso_mute_notif),
                        subtitle = stringResource(R.string.iso_mute_notif_desc),
                        checked = isolation.isNotifMuted,
                        onCheckedChange = onSetNotificationMuted,
                        tag = "toggle_mute_notif"
                    )
                    PrivacyToggleRow(
                        index = 2,
                        count = 4,
                        icon = Icons.Rounded.BatterySaver,
                        title = stringResource(R.string.iso_restrict_bg),
                        subtitle = stringResource(R.string.iso_restrict_bg_desc),
                        checked = isolation.isBgRestricted,
                        onCheckedChange = onSetBackgroundRestricted,
                        tag = "toggle_restrict_bg"
                    )
                    PrivacyToggleRow(
                        index = 3,
                        count = 4,
                        icon = Icons.Rounded.ContentPasteOff,
                        title = stringResource(R.string.iso_block_clipboard),
                        subtitle = stringResource(R.string.iso_block_clipboard_desc),
                        checked = isolation.isClipboardBlocked,
                        onCheckedChange = onSetClipboardBlocked,
                        tag = "toggle_block_clipboard"
                    )
                }
            }

            OutlinedButton(
                onClick = { confirmRemove = true },
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("privacy_unenroll_button")
            ) {
                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("Remove from TwinSpace")
            }

            Spacer(Modifier.height(10.dp))
        }
    }

    if (confirmRemove) {
        val parkedCount = (app.slots.size - 1).coerceAtLeast(0)
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Remove ${app.label}?") },
            text = {
                Text(
                    buildString {
                        append("Your currently active account (${app.activeSlot?.name ?: "Main"}) stays completely untouched on User 0.")
                        if (parkedCount > 0) {
                            append(" However, $parkedCount parked container(s) in the vault will be permanently deleted.")
                        }
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemove = false
                        onUnenroll()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.btn_cancel)) }
            }
        )
    }
}

@Composable
private fun PrivacyToggleRow(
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
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBubble(
                icon = icon,
                containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = if (checked) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant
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
