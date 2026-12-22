package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.CommandLogEntry
import com.example.ui.components.IconBubble
import com.example.ui.components.SegmentedItemCard
import com.example.ui.components.StatusTag
import com.example.ui.components.TwinnCard
import com.example.ui.theme.LocalSemanticColors
import com.example.viewmodel.TwinSpaceUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun EngineScreen(
    uiState: TwinSpaceUiState,
    commandLog: List<CommandLogEntry>,
    bottomBarInset: PaddingValues,
    onRefresh: () -> Unit,
    onStopAllManaged: () -> Unit,
    onVerifyVault: () -> Unit,
    onClearLog: () -> Unit,
    onCopiedLog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val env = uiState.environment
    val semantic = LocalSemanticColors.current
    val clipboard = LocalClipboardManager.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            bottom = bottomBarInset.calculateBottomPadding() + 96.dp
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "root_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 14.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Root Vault",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = "${env.androidVersion} · ${env.primaryAbi}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("engine_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh)
                    )
                }
            }
        }

        // 2x2 Telemetry grid
        item(key = "telemetry_grid") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryTile(
                        label = "SUPERUSER",
                        value = if (env.isRootGranted) env.provider.displayName else "Denied",
                        sub = env.suVersion,
                        accent = if (env.isRootGranted) semantic.success else semantic.warning,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryTile(
                        label = "CONTAINERS",
                        value = "${uiState.totalContainers}",
                        sub = "${uiState.managedApps.size} apps · Zero profiles",
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryTile(
                        label = "VAULT SIZE",
                        value = uiState.vaultSizeDisplay,
                        sub = "${uiState.backups.size} backup(s)",
                        accent = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryTile(
                        label = "SELINUX",
                        value = env.selinuxMode,
                        sub = "restorecon auto-sync",
                        accent = semantic.info,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // M3E grouped Vault Maintenance
        item(key = "vault_tools") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.engine_tools_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 6.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    VaultActionRow(
                        index = 0,
                        count = 3,
                        icon = Icons.Rounded.StopCircle,
                        title = stringResource(R.string.engine_stop_managed),
                        subtitle = stringResource(R.string.engine_stop_managed_desc),
                        enabled = env.isRootGranted,
                        onClick = onStopAllManaged,
                        tag = "vault_stop_all_button"
                    )
                    VaultActionRow(
                        index = 1,
                        count = 3,
                        icon = Icons.Rounded.VerifiedUser,
                        title = stringResource(R.string.engine_repair_vault),
                        subtitle = stringResource(R.string.engine_repair_vault_desc),
                        enabled = env.isRootGranted,
                        onClick = onVerifyVault,
                        tag = "vault_verify_button"
                    )
                    VaultActionRow(
                        index = 2,
                        count = 3,
                        icon = Icons.Rounded.Storage,
                        title = stringResource(R.string.engine_refresh_vault),
                        subtitle = stringResource(R.string.engine_refresh_vault_desc),
                        enabled = env.isRootGranted,
                        onClick = onRefresh,
                        tag = "vault_recalc_button"
                    )
                }
            }
        }

        // Live Root Audit Log
        item(key = "audit_log") {
            TwinnCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.engine_console_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${commandLog.size} command(s) recorded",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = {
                                val text = commandLog.joinToString("\n\n") { entry ->
                                    "# ${entry.command}\n[exit=${entry.exitCode} ${entry.durationMs}ms]\n${entry.outputPreview}"
                                }
                                clipboard.setText(AnnotatedString(text))
                                onCopiedLog()
                            },
                            enabled = commandLog.isNotEmpty(),
                            modifier = Modifier.testTag("copy_log_button")
                        ) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.engine_console_copy)
                            )
                        }
                        IconButton(
                            onClick = onClearLog,
                            enabled = commandLog.isNotEmpty(),
                            modifier = Modifier.testTag("clear_log_button")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteSweep,
                                contentDescription = stringResource(R.string.engine_console_clear)
                            )
                        }
                    }

                    if (commandLog.isEmpty()) {
                        Text(
                            text = stringResource(R.string.engine_console_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            commandLog.take(25).forEach { entry ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f))
                                        .padding(10.dp)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = fmt.format(Date(entry.timestampMs)),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            StatusTag(
                                                text = if (entry.isSuccess) "OK · ${entry.durationMs}ms" else "ERR ${entry.exitCode}",
                                                containerColor = if (entry.isSuccess) semantic.successContainer
                                                else MaterialTheme.colorScheme.errorContainer,
                                                contentColor = if (entry.isSuccess) semantic.success
                                                else MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                        Text(
                                            text = "$ ${entry.command}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (entry.outputPreview.isNotBlank()) {
                                            Text(
                                                text = entry.outputPreview,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryTile(
    label: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    TwinnCard(modifier = modifier, shape = RoundedCornerShape(22.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun VaultActionRow(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    SegmentedItemCard(index = index, count = count) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 13.dp)
                .testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBubble(
                icon = icon,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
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
