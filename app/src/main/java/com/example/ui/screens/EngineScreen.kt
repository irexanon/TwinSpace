package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.CommandLogEntry
import com.example.ui.components.IconBubble
import com.example.ui.components.OneLine
import com.example.ui.components.SegmentedItemCard
import com.example.ui.components.StatusTag
import com.example.ui.components.TwinnCard
import com.example.ui.theme.LocalSemanticColors
import com.example.viewmodel.RootSpaceUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun EngineScreen(
    uiState: RootSpaceUiState,
    commandLog: List<CommandLogEntry>,
    onRecheckRoot: () -> Unit,
    onInstallModule: () -> Unit,
    onRemoveModule: () -> Unit,
    onTrimAllBloat: () -> Unit,
    onVaultLockAll: () -> Unit,
    onCleanRamAll: () -> Unit,
    onBoostMaxUsers: () -> Unit,
    onClearLog: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val env = uiState.environment
    val quotas = uiState.profileQuotas
    val semantic = LocalSemanticColors.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        item(key = "title") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp, top = 20.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Root Engine",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = if (env.isRootGranted) {
                            "${env.provider.displayName} active · ${env.androidVersion}"
                        } else {
                            "System telemetry & Magisk/KernelSU module"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRecheckRoot,
                    modifier = Modifier.testTag("recheck_root_button")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.cd_refresh))
                }
            }
        }

        // 2x2 Live Telemetry Grid
        item(key = "stats") {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatTileCard(
                        label = "SUPERUSER",
                        value = env.provider.displayName,
                        sub = env.suVersion,
                        emphasize = env.isRootGranted,
                        modifier = Modifier.weight(1f)
                    )
                    StatTileCard(
                        label = "PROFILE SLOTS",
                        value = "${uiState.spaces.size} / ${env.maxUsers}",
                        sub = quotas.totalProfileSummary,
                        emphasize = false,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatTileCard(
                        label = "SELINUX",
                        value = env.selinuxMode,
                        sub = env.primaryAbi,
                        emphasize = false,
                        modifier = Modifier.weight(1f)
                    )
                    StatTileCard(
                        label = "MODULES",
                        value = env.moduleCount.toString(),
                        sub = "/data/adb/modules",
                        emphasize = false,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Featured Systemless Magisk / KernelSU Companion Module Card
        item(key = "magisk_module") {
            TwinnCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        IconBubble(icon = Icons.Rounded.Extension)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Zero-Bloat Systemless Module",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            StatusTag(
                                text = if (quotas.moduleInstalled) "Installed in /data/adb/modules" else "Not installed",
                                containerColor = if (quotas.moduleInstalled) semantic.infoContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (quotas.moduleInstalled) semantic.info
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text(
                        text = "Writes a lightweight Magisk/KernelSU/APatch module that persists max_users=32 on boot and injects AOSP sysconfig rules so new Clone Spaces spawn without OEM bloat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onInstallModule,
                            enabled = env.isRootGranted,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("install_magisk_module_button")
                        ) {
                            OneLine(if (quotas.moduleInstalled) "Reinstall Module" else "Install Module")
                        }
                        if (quotas.moduleInstalled) {
                            OutlinedButton(
                                onClick = onRemoveModule,
                                enabled = env.isRootGranted,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("remove_magisk_module_button")
                            ) {
                                OneLine("Remove")
                            }
                        }
                    }
                }
            }
        }

        // Global Root Actions (M3 Expressive grouped list — zero dividers)
        item(key = "tools") {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.engine_tools_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 6.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    EngineToolSegment(
                        index = 0,
                        count = 4,
                        icon = Icons.Rounded.AutoFixHigh,
                        title = stringResource(R.string.engine_trim_all),
                        subtitle = stringResource(R.string.engine_trim_all_desc),
                        enabled = env.isRootGranted,
                        onClick = onTrimAllBloat,
                        tag = "tool_trim_all_bloat"
                    )
                    EngineToolSegment(
                        index = 1,
                        count = 4,
                        icon = Icons.Rounded.Lock,
                        title = stringResource(R.string.engine_vault_lock_all),
                        subtitle = stringResource(R.string.engine_vault_lock_all_desc),
                        enabled = env.isRootGranted,
                        onClick = onVaultLockAll,
                        tag = "tool_vault_lock_all"
                    )
                    EngineToolSegment(
                        index = 2,
                        count = 4,
                        icon = Icons.Rounded.CleaningServices,
                        title = stringResource(R.string.engine_ram_clean_all),
                        subtitle = stringResource(R.string.engine_ram_clean_all_desc),
                        enabled = env.isRootGranted,
                        onClick = onCleanRamAll,
                        tag = "tool_ram_clean_all"
                    )
                    EngineToolSegment(
                        index = 3,
                        count = 4,
                        icon = Icons.Rounded.GroupAdd,
                        title = stringResource(R.string.engine_boost_users),
                        subtitle = stringResource(R.string.engine_boost_users_desc),
                        enabled = env.isRootGranted,
                        onClick = onBoostMaxUsers,
                        tag = "tool_boost_users"
                    )
                }
            }
        }

        // Live Root Audit Log header
        item(key = "console_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.engine_console_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        val text = commandLog.joinToString("\n\n") { entry ->
                            "# ${entry.command} [exit=${entry.exitCode}, ${entry.durationMs}ms]\n${entry.outputPreview}"
                        }
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("TwinSpace Audit Log", text))
                        onNotify("Audit log copied")
                    },
                    enabled = commandLog.isNotEmpty(),
                    modifier = Modifier.testTag("copy_console_log_button")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.engine_console_copy))
                }
                IconButton(
                    onClick = onClearLog,
                    enabled = commandLog.isNotEmpty(),
                    modifier = Modifier.testTag("clear_console_log_button")
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.engine_console_clear))
                }
            }
        }

        if (commandLog.isEmpty()) {
            item(key = "console_empty") {
                TwinnCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text(
                        text = stringResource(R.string.engine_console_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(commandLog, key = { it.id }) { entry ->
                CommandLogCard(entry = entry)
            }
        }
    }
}

@Composable
private fun StatTileCard(
    label: String,
    value: String,
    sub: String,
    emphasize: Boolean,
    modifier: Modifier = Modifier
) {
    TwinnCard(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        container = if (emphasize) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainer
    ) {
        val primaryText = if (emphasize) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
        val secondaryText = if (emphasize) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
        else MaterialTheme.colorScheme.onSurfaceVariant

        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = secondaryText
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EngineToolSegment(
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
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBubble(icon = icon)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onClick,
                enabled = enabled,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.testTag(tag)
            ) {
                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Run")
            }
        }
    }
}

@Composable
private fun CommandLogCard(entry: CommandLogEntry) {
    val semantic = LocalSemanticColors.current
    val timeStr = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    TwinnCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(18.dp),
        container = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "$timeStr · ${entry.durationMs}ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                StatusTag(
                    text = if (entry.isSuccess) "EXIT 0" else "EXIT ${entry.exitCode}",
                    containerColor = if (entry.isSuccess) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.errorContainer,
                    contentColor = if (entry.isSuccess) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onErrorContainer
                )
            }
            Text(
                text = "# ${entry.command}",
                style = MaterialTheme.typography.labelMedium,
                color = if (entry.isSuccess) MaterialTheme.colorScheme.primary else semantic.warning
            )
            if (entry.outputPreview.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            MaterialTheme.colorScheme.surfaceContainer,
                            RoundedCornerShape(10.dp)
                        )
                        .padding(10.dp)
                ) {
                    Text(
                        text = entry.outputPreview,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
