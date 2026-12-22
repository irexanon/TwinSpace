package com.example.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.ContainerSlot
import com.example.root.ManagedApp
import com.example.ui.components.AppIconBadge
import com.example.ui.components.HomeHeader
import com.example.ui.components.IconBubble
import com.example.ui.components.SegmentedItemCard
import com.example.ui.components.StatusTag
import com.example.ui.components.TwinnCard
import com.example.ui.theme.LocalSemanticColors
import com.example.viewmodel.TwinSpaceUiState

@Composable
fun ContainersScreen(
    uiState: TwinSpaceUiState,
    bottomBarInset: PaddingValues,
    getAppIcon: (String) -> Drawable?,
    onOpenAppearance: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestRoot: () -> Unit,
    onNavigateToAddApp: () -> Unit,
    onAddSlot: (ManagedApp) -> Unit,
    onOpenApp: (ManagedApp) -> Unit,
    onSwitchSlot: (ManagedApp, ContainerSlot) -> Unit,
    onInspectSlot: (ManagedApp, ContainerSlot) -> Unit,
    onInspectAppPrivacy: (ManagedApp) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            bottom = bottomBarInset.calculateBottomPadding() + 96.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "home_header") {
            HomeHeader(
                appCount = uiState.managedApps.size,
                containerCount = uiState.totalContainers,
                environment = uiState.environment,
                onAppearance = onOpenAppearance,
                onSettings = onOpenSettings
            )
        }

        if (!uiState.environment.isChecking && !uiState.environment.isRootGranted) {
            item(key = "root_banner") {
                RootWarningCard(
                    onRequestRoot = onRequestRoot,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }

        if (uiState.managedApps.isEmpty() && !uiState.isLoading) {
            item(key = "empty_containers") {
                EmptyContainersCard(
                    enabled = uiState.environment.isRootGranted,
                    onAddApp = onNavigateToAddApp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }

        items(
            items = uiState.managedApps,
            key = { it.packageName }
        ) { app ->
            ManagedAppCard(
                app = app,
                icon = getAppIcon(app.packageName),
                onAddSlot = { onAddSlot(app) },
                onOpenApp = { onOpenApp(app) },
                onSwitchSlot = { slot -> onSwitchSlot(app, slot) },
                onInspectSlot = { slot -> onInspectSlot(app, slot) },
                onInspectPrivacy = { onInspectAppPrivacy(app) },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

@Composable
private fun ManagedAppCard(
    app: ManagedApp,
    icon: Drawable?,
    onAddSlot: () -> Unit,
    onOpenApp: () -> Unit,
    onSwitchSlot: (ContainerSlot) -> Unit,
    onInspectSlot: (ContainerSlot) -> Unit,
    onInspectPrivacy: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = LocalSemanticColors.current

    TwinnCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("managed_app_card_${app.packageName}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Clean minimal app header (no "2 containers" or "+ Slot" clutter)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AppIconBadge(drawable = icon, label = app.label, size = 44.dp)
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
                    if (app.isFrozen || app.isNetBlocked) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (app.isFrozen) {
                                StatusTag(
                                    text = "Frozen",
                                    containerColor = semantic.warningContainer,
                                    contentColor = semantic.warning
                                )
                            }
                            if (app.isNetBlocked) {
                                StatusTag(
                                    text = "Offline",
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
                FilledTonalIconButton(
                    onClick = onAddSlot,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.testTag("add_slot_button_${app.packageName}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Add account"
                    )
                }
                IconButton(
                    onClick = onInspectPrivacy,
                    modifier = Modifier.testTag("privacy_button_${app.packageName}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = "App privacy & controls",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Clean 1-tap account rows: tapping any row launches that account immediately
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                app.slots.forEachIndexed { idx, slot ->
                    AccountLaunchRow(
                        index = idx,
                        count = app.slots.size,
                        slot = slot,
                        isFrozen = app.isFrozen,
                        onLaunchAccount = {
                            if (slot.isActive) onOpenApp() else onSwitchSlot(slot)
                        },
                        onMore = { onInspectSlot(slot) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountLaunchRow(
    index: Int,
    count: Int,
    slot: ContainerSlot,
    isFrozen: Boolean,
    onLaunchAccount: () -> Unit,
    onMore: () -> Unit
) {
    val semantic = LocalSemanticColors.current
    val containerColor = if (slot.isActive) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

    SegmentedItemCard(
        index = index,
        count = count,
        container = containerColor
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !isFrozen, onClick = onLaunchAccount)
                .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
                .testTag("slot_row_${slot.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (slot.isActive) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(semantic.liveGlow)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = slot.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (slot.isActive) {
                        StatusTag(
                            text = "Active",
                            containerColor = semantic.successContainer,
                            contentColor = semantic.success
                        )
                    }
                }
                val metaText = slot.sizeDisplay.ifBlank {
                    if (slot.isActive) "Tap to open" else "New account · Tap to open"
                }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        if (slot.isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.surfaceContainerHighest
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    tint = if (slot.isActive) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }

            IconButton(
                onClick = onMore,
                modifier = Modifier.testTag("slot_more_button_${slot.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Account options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun EmptyContainersCard(
    enabled: Boolean,
    onAddApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    TwinnCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBubble(
                icon = Icons.Rounded.Layers,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = "Unlimited accounts. Zero profiles.",
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Add any app to create and switch between unlimited accounts in one tap — without Work Profiles or system bloat.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onAddApp,
                enabled = enabled,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .height(50.dp)
                    .testTag("empty_add_first_app_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Add your first app")
            }
        }
    }
}

@Composable
private fun RootWarningCard(
    onRequestRoot: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = LocalSemanticColors.current
    TwinnCard(
        modifier = modifier.fillMaxWidth(),
        container = semantic.warningContainer.copy(alpha = 0.85f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconBubble(
                    icon = Icons.Rounded.Shield,
                    containerColor = semantic.warning.copy(alpha = 0.18f),
                    contentColor = semantic.warning
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.root_required_banner_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = semantic.warning
                    )
                    Text(
                        text = stringResource(R.string.root_required_banner_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            FilledTonalButton(
                onClick = onRequestRoot,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("request_root_button")
            ) {
                Text(stringResource(R.string.root_request_action))
            }
        }
    }
}
