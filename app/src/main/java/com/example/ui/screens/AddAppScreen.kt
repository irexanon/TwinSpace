package com.example.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.root.InstalledHostApp
import com.example.root.ManagedApp
import com.example.ui.components.AppIconBadge
import com.example.ui.components.OneLine
import com.example.ui.components.SegmentedItemCard
import com.example.ui.components.TightButtonPadding
import com.example.viewmodel.TwinSpaceUiState

@Composable
fun AddAppScreen(
    uiState: TwinSpaceUiState,
    showSystemApps: Boolean,
    bottomBarInset: PaddingValues,
    getAppIcon: (String) -> Drawable?,
    onQueryChange: (String) -> Unit,
    onToggleShowSystem: (Boolean) -> Unit,
    onEnrollApp: (InstalledHostApp) -> Unit,
    onAddSlotForManaged: (ManagedApp) -> Unit,
    modifier: Modifier = Modifier
) {
    val managedByPkg = remember(uiState.managedApps) {
        uiState.managedApps.associateBy { it.packageName }
    }
    val filteredApps = remember(uiState.hostApps, uiState.addQuery) {
        val q = uiState.addQuery.trim().lowercase()
        if (q.isEmpty()) uiState.hostApps
        else uiState.hostApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            bottom = bottomBarInset.calculateBottomPadding() + 96.dp
        ),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        item(key = "add_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.nav_add),
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = "Containerize any installed app on User 0 — your existing login stays untouched as Main.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = uiState.addQuery,
                    onValueChange = onQueryChange,
                    placeholder = { Text(stringResource(R.string.add_search_hint)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = if (uiState.addQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cd_clear_search)
                                )
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_app_search_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    FilterChip(
                        selected = showSystemApps,
                        onClick = { onToggleShowSystem(!showSystemApps) },
                        label = { Text(stringResource(R.string.add_show_system)) },
                        modifier = Modifier.testTag("toggle_system_apps_chip")
                    )
                    Text(
                        text = "${filteredApps.size} apps",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        itemsIndexed(
            items = filteredApps,
            key = { _, app -> app.packageName }
        ) { index, hostApp ->
            val existing = managedByPkg[hostApp.packageName]
            HostAppPickerRow(
                index = index,
                count = filteredApps.size,
                app = hostApp,
                icon = getAppIcon(hostApp.packageName),
                isRootGranted = uiState.environment.isRootGranted,
                onAction = {
                    if (existing != null) onAddSlotForManaged(existing)
                    else onEnrollApp(hostApp)
                }
            )
        }
    }
}

@Composable
private fun HostAppPickerRow(
    index: Int,
    count: Int,
    app: InstalledHostApp,
    icon: Drawable?,
    isRootGranted: Boolean,
    onAction: () -> Unit
) {
    SegmentedItemCard(index = index, count = count) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp)
                .testTag("host_app_row_${app.packageName}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AppIconBadge(drawable = icon, label = app.label, size = 44.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleSmall,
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
            FilledTonalButton(
                onClick = onAction,
                enabled = isRootGranted,
                shape = RoundedCornerShape(14.dp),
                contentPadding = TightButtonPadding,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("enroll_button_${app.packageName}")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                OneLine(if (app.existingSlotCount > 0) "${app.existingSlotCount} · Slot" else "Add")
            }
        }
    }
}
