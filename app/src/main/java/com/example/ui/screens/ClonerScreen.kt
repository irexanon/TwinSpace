package com.example.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.HostAppInfo
import com.example.ui.components.AppIconBadge
import com.example.ui.components.IconBubble
import com.example.ui.components.StatusTag
import com.example.ui.components.TwinnCard
import com.example.viewmodel.RootSpaceUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClonerScreen(
    uiState: RootSpaceUiState,
    showSystemApps: Boolean,
    getAppIcon: (String) -> Drawable?,
    onQueryChange: (String) -> Unit,
    onSelectTargetSpace: (Int) -> Unit,
    onCreateSpaceClick: () -> Unit,
    onToggleShowSystem: (Boolean) -> Unit,
    onToggleBatchPackage: (String) -> Unit,
    onClearSelection: () -> Unit,
    onBatchClone: (List<String>, Int) -> Unit,
    onPickApk: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val filteredApps = remember(uiState.hostApps, uiState.clonerQuery) {
        val q = uiState.clonerQuery.trim()
        if (q.isEmpty()) uiState.hostApps
        else uiState.hostApps.filter {
            it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
        }
    }
    val targetSpaceId = uiState.clonerTargetSpaceId
    val targetSpace = uiState.spaces.firstOrNull { it.userId == targetSpaceId }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(bottom = if (uiState.selectedBatchPackages.isNotEmpty()) 96.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // TwinnDroid AppListPage title header
            item(key = "title") {
                Column(
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 6.dp)
                ) {
                    Text(
                        text = "Add apps",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = if (targetSpace != null) {
                            "Clone installed apps or install an APK into ${targetSpace.displayName}"
                        } else {
                            "Create a space first, then pick apps to clone natively"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Target Space chips (FlowRow so it never fights horizontal pager swipe!)
            item(key = "target_chips") {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    uiState.spaces.forEach { space ->
                        FilterChip(
                            selected = space.userId == targetSpaceId,
                            onClick = { onSelectTargetSpace(space.userId) },
                            label = { Text(space.displayName) },
                            modifier = Modifier.testTag("target_space_chip_${space.userId}")
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = onCreateSpaceClick,
                        label = { Text(stringResource(R.string.space_new)) },
                        leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)) },
                        modifier = Modifier.testTag("cloner_create_space_button")
                    )
                }
            }

            // TwinnDroid "From APK file" card
            item(key = "from_apk") {
                TwinnCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = targetSpaceId != null && uiState.environment.isRootGranted) {
                                targetSpaceId?.let(onPickApk)
                            }
                            .padding(16.dp)
                            .testTag("cloner_install_apk_button"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconBubble(Icons.Rounded.FolderOpen)
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "From APK file",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (targetSpace != null) {
                                    "Install an external .apk directly into ${targetSpace.displayName}"
                                } else {
                                    "Create a space to install external .apk files"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // TwinnDroid pill Search bar + Show system chip
            item(key = "search") {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    OutlinedTextField(
                        value = uiState.clonerQuery,
                        onValueChange = onQueryChange,
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (uiState.clonerQuery.isNotEmpty()) {
                                IconButton(onClick = { onQueryChange("") }) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cd_clear_search)
                                    )
                                }
                            }
                        },
                        placeholder = { Text(stringResource(R.string.cloner_search_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f),
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloner_search_input")
                    )
                    Spacer(Modifier.height(6.dp))
                    FilterChip(
                        selected = showSystemApps,
                        onClick = { onToggleShowSystem(!showSystemApps) },
                        label = { Text(stringResource(R.string.cloner_show_system)) },
                        modifier = Modifier.testTag("toggle_system_apps_chip")
                    )
                }
            }

            // Installed Host Apps List
            items(filteredApps, key = { it.packageName }) { hostApp ->
                val isSelected = hostApp.packageName in uiState.selectedBatchPackages
                val alreadyInTarget = targetSpaceId != null && targetSpaceId in hostApp.clonedInSpaceIds
                HostAppCard(
                    app = hostApp,
                    icon = getAppIcon(hostApp.packageName),
                    selected = isSelected,
                    alreadyInTarget = alreadyInTarget,
                    onToggleSelect = { onToggleBatchPackage(hostApp.packageName) },
                    modifier = Modifier.animateItem(
                        placementSpec = spring(
                            stiffness = Spring.StiffnessMediumLow,
                            visibilityThreshold = IntOffset.VisibilityThreshold
                        )
                    )
                )
            }
        }

        // Expressive Floating Batch Clone Bar
        AnimatedVisibility(
            visible = uiState.selectedBatchPackages.isNotEmpty(),
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                tonalElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = onClearSelection,
                        modifier = Modifier.testTag("batch_clear_button")
                    ) {
                        Text(stringResource(R.string.cloner_clear_selection))
                    }
                    Button(
                        onClick = {
                            if (targetSpaceId != null) {
                                onBatchClone(uiState.selectedBatchPackages.toList(), targetSpaceId)
                            } else {
                                onCreateSpaceClick()
                            }
                        },
                        enabled = uiState.environment.isRootGranted && targetSpaceId != null,
                        modifier = Modifier.testTag("batch_clone_confirm_button")
                    ) {
                        Text(stringResource(R.string.cloner_batch_clone, uiState.selectedBatchPackages.size))
                    }
                }
            }
        }
    }
}

@Composable
private fun HostAppCard(
    app: HostAppInfo,
    icon: Drawable?,
    selected: Boolean,
    alreadyInTarget: Boolean,
    onToggleSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    TwinnCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onToggleSelect)
            .testTag("host_app_row_${app.packageName}"),
        shape = RoundedCornerShape(20.dp),
        container = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggleSelect() }
            )
            Spacer(Modifier.width(4.dp))
            AppIconBadge(drawable = icon, label = app.label, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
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
            if (alreadyInTarget) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Already cloned in target space",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            } else if (app.splitCount > 0) {
                StatusTag(
                    text = "${app.splitCount + 1} splits",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}
