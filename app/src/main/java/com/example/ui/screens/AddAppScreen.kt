package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.InstalledAppSummary
import com.example.ui.components.AppIconView
import com.example.ui.components.BannerTone
import com.example.ui.components.EmptyStateView
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SkeletonRow
import com.example.ui.components.StatusBanner
import com.example.ui.components.ToggleRow
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@Composable
fun AddAppScreen(
    installedApps: List<InstalledAppSummary>,
    appIcons: Map<String, Bitmap>,
    showSystemApps: Boolean,
    canMutate: Boolean,
    probeBlockReason: String?,
    onBack: () -> Unit,
    onToggleSystemApps: (Boolean) -> Unit,
    onRequestIcon: (String) -> Unit,
    onOpenProbe: () -> Unit,
    onAddApp: (InstalledAppSummary) -> Unit,
    isLoading: Boolean = false
) {
    BackHandler(onBack = onBack)
    var query by remember { mutableStateOf("") }
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals

    val filtered = remember(installedApps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = Spacing.xxl
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item(key = "title") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = c.surface.copy(alpha = 0.82f),
                    border = if (visuals.cardOutlines) BorderStroke(1.dp, c.separator.copy(alpha = 0.45f)) else null
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("add_app_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), tint = c.accent)
                    }
                }
                Spacer(Modifier.width(Spacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.nav_add_app),
                        style = MaterialTheme.typography.headlineSmall,
                        color = c.labelPrimary
                    )
                    Text(
                        text = stringResource(R.string.add_explain_line),
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelSecondary
                    )
                }
            }
        }

        if (!canMutate && !probeBlockReason.isNullOrBlank()) {
            item(key = "probe_warn") {
                StatusBanner(
                    title = stringResource(R.string.banner_probe_blocked_title),
                    body = probeBlockReason,
                    tone = BannerTone.WARNING,
                    actionLabel = stringResource(R.string.banner_probe_action),
                    onAction = onOpenProbe,
                    modifier = Modifier.padding(bottom = Spacing.sm)
                )
            }
        }

        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.add_search_hint)) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = c.accent) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.cd_clear_search))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(Radii.pill),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = c.surface.copy(alpha = if (visuals.glassCards) 0.84f else 1f),
                    unfocusedContainerColor = c.surface.copy(alpha = if (visuals.glassCards) 0.78f else 1f),
                    focusedBorderColor = c.accent,
                    unfocusedBorderColor = c.separator.copy(alpha = if (visuals.cardOutlines) 0.55f else 0.25f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.sm)
                    .testTag("add_app_search")
            )
        }

        item(key = "sys_toggle") {
            GroupedCard(modifier = Modifier.padding(bottom = Spacing.sm)) {
                ToggleRow(
                    title = stringResource(R.string.add_show_system),
                    checked = showSystemApps,
                    onCheckedChange = onToggleSystemApps,
                    testTag = "toggle_system_apps"
                )
            }
        }

        if (isLoading && installedApps.isEmpty()) {
            item(key = "loading") {
                GroupedCard {
                    repeat(6) { idx ->
                        if (idx > 0) HairlineDivider()
                        SkeletonRow()
                    }
                }
            }
        } else if (filtered.isEmpty()) {
            item(key = "empty") {
                EmptyStateView(
                    icon = Icons.Rounded.Search,
                    title = "No matching apps",
                    body = "Try another name or turn on system apps."
                )
            }
        } else {
            // Virtualized rows keep scrolling and opening silky even with 300+ installed apps.
            itemsIndexed(
                items = filtered,
                key = { _, app -> app.packageName },
                contentType = { _, _ -> "installed_app_row" }
            ) { idx, app ->
                LaunchedEffect(app.packageName) { onRequestIcon(app.packageName) }
                val isFirst = idx == 0
                val isLast = idx == filtered.lastIndex
                val rowShape = RoundedCornerShape(
                    topStart = if (isFirst) Radii.xl else 0.dp,
                    topEnd = if (isFirst) Radii.xl else 0.dp,
                    bottomStart = if (isLast) Radii.xl else 0.dp,
                    bottomEnd = if (isLast) Radii.xl else 0.dp
                )
                val alreadyAdded = app.managedAccountCount > 0
                val surfaceColor = c.surface.copy(alpha = if (visuals.glassCards) 0.78f else 1f)

                Surface(
                    shape = rowShape,
                    color = surfaceColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (!isFirst) HairlineDivider(startIndent = 68.dp)
                        GroupedRow(
                            title = app.label,
                            subtitle = if (alreadyAdded) {
                                "Added · ${app.managedAccountCount} account${if (app.managedAccountCount == 1) "" else "s"}"
                            } else app.packageName,
                            leading = {
                                AppIconView(bitmap = appIcons[app.packageName], label = app.label, size = 40.dp)
                            },
                            trailing = {
                                if (alreadyAdded) {
                                    Surface(
                                        shape = RoundedCornerShape(Radii.pill),
                                        color = c.successContainer
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Rounded.Check, null, tint = c.success, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Added", style = MaterialTheme.typography.labelSmall, color = c.success)
                                        }
                                    }
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(Radii.pill),
                                        color = if (canMutate) c.accentContainer else c.surfaceSecondary
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                Icons.Rounded.Add,
                                                null,
                                                tint = if (canMutate) c.onAccentContainer else c.labelTertiary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                "Add",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (canMutate) c.onAccentContainer else c.labelTertiary
                                            )
                                        }
                                    }
                                }
                            },
                            onClick = if (!alreadyAdded && canMutate) ({ onAddApp(app) }) else null,
                            testTag = "add_row_${app.packageName}"
                        )
                    }
                }
            }
        }

        item(key = "bottom_spacer") { Spacer(Modifier.height(Spacing.md)) }
    }
}
