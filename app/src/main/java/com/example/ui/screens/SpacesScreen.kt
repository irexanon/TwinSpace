package com.example.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.AndroidSpace
import com.example.root.SpaceApp
import com.example.ui.components.AppIconBadge
import com.example.ui.components.HomeHeader
import com.example.ui.components.OneLine
import com.example.ui.components.RenameSpaceDialog
import com.example.ui.components.StatusTag
import com.example.ui.components.TightButtonPadding
import com.example.ui.components.TwinSpaceEmblem
import com.example.ui.components.TwinnCard
import com.example.ui.theme.LocalRootSpaceExtras
import com.example.ui.theme.LocalSemanticColors
import com.example.viewmodel.RootSpaceUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpacesScreen(
    uiState: RootSpaceUiState,
    getAppIcon: (String) -> Drawable?,
    onOpenAppearance: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
    onSelectSpace: (Int) -> Unit,
    onOpenCreateSpace: () -> Unit,
    onRenameSpace: (Int, String) -> Unit,
    onToggleVaultLock: (AndroidSpace) -> Unit,
    onTrimSpaceBloat: (AndroidSpace) -> Unit,
    onRestorePlayStore: (AndroidSpace) -> Unit,
    onDeleteSpace: (AndroidSpace) -> Unit,
    onFreezeMarked: (Int) -> Unit,
    onCleanRam: (Int) -> Unit,
    onPickApkForSpace: (Int) -> Unit,
    onOpenClonerForSpace: (Int) -> Unit,
    onLaunchApp: (SpaceApp) -> Unit,
    onInspectApp: (SpaceApp) -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingDeleteSpace by remember { mutableStateOf<AndroidSpace?>(null) }
    var renamingSpace by remember { mutableStateOf<AndroidSpace?>(null) }
    val activeSpace = uiState.activeSpace
    val semantic = LocalSemanticColors.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // TwinSpace signature hero header
        item(key = "header") {
            HomeHeader(
                spaceCount = uiState.spaces.size,
                clonedCount = uiState.totalClonedApps,
                environment = uiState.environment,
                onAppearance = onOpenAppearance,
                onSettings = onOpenSettings
            )
        }

        // Compact root warning card when unrooted
        if (!uiState.environment.isChecking && !uiState.environment.isRootGranted) {
            item(key = "root_warn") {
                RootWarningCard(
                    onRequestRoot = onRefresh,
                    modifier = Modifier.animateItem()
                )
            }
        }

        // FlowRow Space selector pills (never fights HorizontalPager swipe)
        if (uiState.spaces.isNotEmpty()) {
            item(key = "space_chips") {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    uiState.spaces.forEach { space ->
                        val selected = space.userId == activeSpace?.userId
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectSpace(space.userId) },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                space.isVaultLocked -> semantic.warning
                                                space.isRunning -> semantic.liveGlow
                                                else -> MaterialTheme.colorScheme.outline
                                            }
                                        )
                                )
                            },
                            label = {
                                Text(text = space.displayName, maxLines = 1)
                            },
                            modifier = Modifier.testTag("space_chip_${space.userId}")
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = onOpenCreateSpace,
                        label = { Text(stringResource(R.string.space_new)) },
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.testTag("create_space_chip")
                    )
                }
            }
        }

        when {
            uiState.isLoadingSpaces && uiState.spaces.isEmpty() -> {
                item(key = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 64.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            activeSpace == null -> {
                item(key = "empty_spaces") {
                    SpacesEmptyState(
                        isRootGranted = uiState.environment.isRootGranted,
                        onCreateSpace = onOpenCreateSpace,
                        onRefresh = onRefresh
                    )
                }
            }

            else -> {
                // iOS Control Center style Active Space Card
                item(key = "space_overview_${activeSpace.userId}") {
                    SpaceControlCard(
                        space = activeSpace,
                        isRootGranted = uiState.environment.isRootGranted,
                        onAddApps = { onOpenClonerForSpace(activeSpace.userId) },
                        onToggleVaultLock = { onToggleVaultLock(activeSpace) },
                        onTrimBloat = { onTrimSpaceBloat(activeSpace) },
                        onInstallApk = { onPickApkForSpace(activeSpace.userId) },
                        onCleanRam = { onCleanRam(activeSpace.userId) },
                        onFreezeMarked = { onFreezeMarked(activeSpace.userId) },
                        onRestorePlayStore = { onRestorePlayStore(activeSpace) },
                        onRename = { renamingSpace = activeSpace },
                        onDelete = { pendingDeleteSpace = activeSpace }
                    )
                }

                // Section Header for Apps
                if (uiState.spaceApps.isNotEmpty()) {
                    item(key = "apps_section_label") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Cloned Apps",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Tap any app for privacy & controls",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                when {
                    uiState.isLoadingSpaces -> {
                        item(key = "apps_loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }

                    uiState.spaceApps.isEmpty() -> {
                        item(key = "space_empty_apps") {
                            TwinnCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                shape = RoundedCornerShape(22.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.space_empty_title),
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = stringResource(R.string.space_empty_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        items(
                            items = uiState.spaceApps,
                            key = { "${it.userId}:${it.packageName}" }
                        ) { app ->
                            CleanSpaceAppRow(
                                app = app,
                                icon = getAppIcon(app.packageName),
                                isRootGranted = uiState.environment.isRootGranted,
                                onOpen = { onLaunchApp(app) },
                                onInspect = { onInspectApp(app) },
                                modifier = Modifier.animateItem(
                                    fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    placementSpec = spring(
                                        stiffness = Spring.StiffnessMediumLow,
                                        visibilityThreshold = IntOffset.VisibilityThreshold
                                    )
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    renamingSpace?.let { target ->
        RenameSpaceDialog(
            currentName = target.displayName,
            onDismiss = { renamingSpace = null },
            onConfirm = { newName ->
                renamingSpace = null
                onRenameSpace(target.userId, newName)
            }
        )
    }

    pendingDeleteSpace?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSpace = null },
            shape = RoundedCornerShape(28.dp),
            title = { Text(stringResource(R.string.space_delete_confirm_title, target.displayName)) },
            text = { Text(stringResource(R.string.space_delete_confirm_body, target.userId)) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteSpace = null
                        onDeleteSpace(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.btn_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSpace = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}

@Composable
private fun SpacesEmptyState(
    isRootGranted: Boolean,
    onCreateSpace: () -> Unit,
    onRefresh: () -> Unit
) {
    val extras = LocalRootSpaceExtras.current
    val semantic = LocalSemanticColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(112.dp)
                .clip(CircleShape)
                .background(extras.headerBrush),
            contentAlignment = Alignment.Center
        ) {
            TwinSpaceEmblem(size = 64.dp, tint = Color.White, accent = semantic.liveGlow)
        }
        Spacer(Modifier.height(22.dp))
        Text(
            text = "Zero-bloat spaces, ready",
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (isRootGranted) {
                "Create a clean space to clone apps with original signatures, automatic system-bloat cleanup, and 1-tap Stealth Vault hiding."
            } else {
                "Grant root permission via Magisk, KernelSU, or APatch to create clean isolated spaces and clone apps natively."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(22.dp))
        if (isRootGranted) {
            Button(
                onClick = onCreateSpace,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .height(50.dp)
                    .testTag("empty_create_space_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Create first space")
            }
        } else {
            FilledTonalButton(
                onClick = onRefresh,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .height(50.dp)
                    .testTag("empty_request_root_button")
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.root_request_action))
            }
        }
    }
}

@Composable
private fun RootWarningCard(
    onRequestRoot: () -> Unit,
    modifier: Modifier = Modifier
) {
    TwinnCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        container = MaterialTheme.colorScheme.errorContainer
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Security,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.root_required_banner_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = "Grant root in Magisk, KernelSU, or APatch to unlock clean OS spaces.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                )
            }
            TextButton(
                onClick = onRequestRoot,
                modifier = Modifier.testTag("grant_root_button")
            ) {
                Text("Retry", color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

/**
 * iOS Control Center inspired Space Card:
 * Clear identity header + 3 intuitive action tiles (Add Apps · Vault Lock · Trim Bloat).
 */
@Composable
private fun SpaceControlCard(
    space: AndroidSpace,
    isRootGranted: Boolean,
    onAddApps: () -> Unit,
    onToggleVaultLock: () -> Unit,
    onTrimBloat: () -> Unit,
    onInstallApk: () -> Unit,
    onCleanRam: () -> Unit,
    onFreezeMarked: () -> Unit,
    onRestorePlayStore: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val semantic = LocalSemanticColors.current

    TwinnCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = space.displayName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        StatusTag(
                            text = space.type.label,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        space.isVaultLocked -> semantic.warning
                                        space.isRunning -> semantic.liveGlow
                                        else -> MaterialTheme.colorScheme.outline
                                    }
                                )
                        )
                        val statusLine = when {
                            space.isVaultLocked -> "Vault Locked · Hidden from drawer · ${space.appCount} apps"
                            space.isRunning -> "Active · ${space.appCount} ${if (space.appCount == 1) "app" else "apps"}"
                            else -> "Paused · ${space.appCount} ${if (space.appCount == 1) "app" else "apps"}"
                        }
                        Text(
                            text = statusLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { menu = true },
                        modifier = Modifier.testTag("space_overflow_menu")
                    ) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "Space options")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Install APK file") },
                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) },
                            enabled = isRootGranted,
                            onClick = { menu = false; onInstallApk() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.space_clean_ram)) },
                            leadingIcon = { Icon(Icons.Rounded.CleaningServices, null) },
                            enabled = isRootGranted,
                            onClick = { menu = false; onCleanRam() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.space_freeze_marked)) },
                            leadingIcon = { Icon(Icons.Rounded.AcUnit, null) },
                            enabled = isRootGranted,
                            onClick = { menu = false; onFreezeMarked() }
                        )
                        DropdownMenuItem(
                            text = { Text("Restore Play Store icon") },
                            leadingIcon = { Icon(Icons.Rounded.Shop, null) },
                            enabled = isRootGranted,
                            onClick = { menu = false; onRestorePlayStore() }
                        )
                        DropdownMenuItem(
                            text = { Text("Rename space") },
                            leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
                            onClick = { menu = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete space", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error)
                            },
                            enabled = isRootGranted,
                            onClick = { menu = false; onDelete() }
                        )
                    }
                }
            }

            // 3-Tile iOS Control Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ControlActionTile(
                    icon = Icons.Rounded.Add,
                    label = "Add Apps",
                    emphasized = true,
                    enabled = true,
                    onClick = onAddApps,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("clone_into_space_button")
                )
                ControlActionTile(
                    icon = if (space.isVaultLocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                    label = if (space.isVaultLocked) "Unlock Vault" else "Vault Lock",
                    emphasized = false,
                    accentOverride = if (space.isVaultLocked) semantic.warning else null,
                    enabled = isRootGranted,
                    onClick = onToggleVaultLock,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("space_vault_lock_button")
                )
                ControlActionTile(
                    icon = Icons.Rounded.AutoFixHigh,
                    label = "Trim Bloat",
                    emphasized = false,
                    enabled = isRootGranted,
                    onClick = onTrimBloat,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("space_trim_bloat_button")
                )
            }
        }
    }
}

@Composable
private fun ControlActionTile(
    icon: ImageVector,
    label: String,
    emphasized: Boolean,
    enabled: Boolean,
    accentOverride: Color? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val container = when {
        emphasized -> MaterialTheme.colorScheme.primaryContainer
        accentOverride != null -> accentOverride.copy(alpha = 0.16f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = when {
        emphasized -> MaterialTheme.colorScheme.onPrimaryContainer
        accentOverride != null -> accentOverride
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        color = container,
        border = BorderStroke(
            width = 1.dp,
            color = if (emphasized) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Ultra-clean iOS-style cloned app row: squircle icon, title, smart status subtitle, single Open pill.
 * Tap anywhere on the card for the full Privacy, Firewall, Freeze & Backup Inspector Sheet.
 */
@Composable
private fun CleanSpaceAppRow(
    app: SpaceApp,
    icon: Drawable?,
    isRootGranted: Boolean,
    onOpen: () -> Unit,
    onInspect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = LocalSemanticColors.current

    TwinnCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onInspect)
            .testTag("space_app_card_${app.packageName}"),
        shape = RoundedCornerShape(22.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconBadge(drawable = icon, label = app.label, size = 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    when {
                        app.isFrozen -> StatusTag(
                            text = "Hidden & Frozen",
                            containerColor = semantic.infoContainer,
                            contentColor = semantic.info
                        )
                        app.isNetBlocked -> StatusTag(
                            text = "Offline",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                        app.isRunning -> StatusTag(
                            text = "Running",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        else -> Text(
                            text = app.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(
                onClick = onOpen,
                enabled = isRootGranted,
                shape = RoundedCornerShape(999.dp),
                contentPadding = TightButtonPadding,
                modifier = Modifier.testTag("launch_app_${app.packageName}")
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                OneLine("Open")
            }
        }
    }
}
