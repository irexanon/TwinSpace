package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.domain.ManagedAppRecord
import com.example.ui.components.AppIconView
import com.example.ui.components.EmptyStateView
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.HollowTopBar
import com.example.ui.components.SectionHeader
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@Composable
fun AdvancedScreen(
    managedApps: List<ManagedAppRecord>,
    appIcons: Map<String, Bitmap>,
    onBack: () -> Unit,
    onStopAllManaged: () -> Unit,
    onOpenAppControls: (ManagedAppRecord) -> Unit
) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors
    val hasApps = managedApps.isNotEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = Spacing.xxl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item {
            HollowTopBar(
                title = "Advanced",
                subtitle = "Per-app firewall, notifications & freeze",
                onBack = onBack,
                backTestTag = "advanced_back",
                modifier = Modifier.padding(horizontal = Spacing.md)
            )
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader("Maintenance")
                GroupedCard {
                    GroupedRow(
                        title = "Stop all managed apps",
                        subtitle = if (hasApps) {
                            "Force-stops active apps before rebooting or backing up"
                        } else {
                            "Add an app first to use maintenance controls"
                        },
                        titleColor = if (hasApps) c.labelPrimary else c.labelTertiary,
                        leading = {
                            Icon(
                                Icons.Rounded.StopCircle,
                                null,
                                tint = if (hasApps) c.accent else c.labelTertiary,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        onClick = if (hasApps) onStopAllManaged else null,
                        testTag = "advanced_stop_all"
                    )
                }
            }
        }

        if (hasApps) {
            item {
                Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                    SectionHeader("Per-app firewall, notifications & freeze")
                    GroupedCard {
                        managedApps.forEachIndexed { idx, app ->
                            if (idx > 0) HairlineDivider(startIndent = 64.dp)
                            val tags = buildList {
                                if (app.isFrozen) add("Frozen")
                                if (app.isNetBlocked) add("Offline")
                            }
                            GroupedRow(
                                title = app.label,
                                subtitle = tags.joinToString(" · ").ifBlank { "Standard access" },
                                leading = { AppIconView(appIcons[app.packageName], app.label, 34.dp) },
                                showChevron = true,
                                onClick = { onOpenAppControls(app) },
                                testTag = "advanced_app_${app.packageName}"
                            )
                        }
                    }
                }
            }
        } else {
            item {
                EmptyStateView(
                    icon = Icons.Rounded.Tune,
                    title = "No managed apps yet",
                    body = "Once you add an app from Accounts, its firewall, notification, background, and freeze controls appear here."
                )
            }
        }
    }
}
