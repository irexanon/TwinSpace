package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.data.SizeCacheStore
import com.example.domain.TrashItem
import com.example.domain.TrashOrigin
import com.example.ui.components.BannerTone
import com.example.ui.components.ConfirmSheet
import com.example.ui.components.EmptyStateView
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.StatusBanner
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import java.util.concurrent.TimeUnit

@Composable
fun TrashScreen(
    items: List<TrashItem>,
    totalBytes: Long,
    onBack: () -> Unit,
    onRestore: (TrashItem) -> Unit,
    onDeleteForever: (String) -> Unit,
    onEmptyTrash: () -> Unit,
    canMutate: Boolean = true,
    probeBlockReason: String? = null,
    onOpenProbe: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    var confirmEmpty by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<TrashItem?>(null) }
    val c = TwinTheme.colors

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = Spacing.xxl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.xxs, vertical = Spacing.xxs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("trash_back")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), tint = c.accent)
                }
                Spacer(Modifier.width(Spacing.xxs))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Trash", style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
                    Text(
                        if (items.isEmpty()) "7-day retention" else "${items.size} items · ${SizeCacheStore.formatBytes(totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelSecondary
                    )
                }
                if (items.isNotEmpty()) {
                    TextButton(
                        onClick = { confirmEmpty = true },
                        enabled = canMutate,
                        modifier = Modifier
                            .heightIn(min = Spacing.touchMin)
                            .testTag("trash_empty_button")
                    ) {
                        Text("Empty", color = if (canMutate) c.danger else c.labelTertiary)
                    }
                }
            }
        }

        if (!canMutate && !probeBlockReason.isNullOrBlank()) {
            item {
                StatusBanner(
                    title = "Trash actions locked until check passes",
                    body = probeBlockReason,
                    tone = BannerTone.WARNING,
                    actionLabel = stringResource(R.string.banner_probe_action),
                    onAction = onOpenProbe,
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        if (items.isEmpty()) {
            item {
                EmptyStateView(
                    icon = Icons.Rounded.DeleteOutline,
                    title = "Trash is empty",
                    body = "Deleted or reset accounts stay here for 7 days before automatic cleanup."
                )
            }
        } else {
            item {
                Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                    GroupedCard {
                        items.forEachIndexed { idx, item ->
                            if (idx > 0) HairlineDivider()
                            val daysLeft = TimeUnit.MILLISECONDS.toDays(
                                (item.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
                            ).coerceAtLeast(1L)
                            val canUndo = item.origin == TrashOrigin.DELETED_ACCOUNT && item.slotId.isNotBlank()
                            GroupedRow(
                                title = item.displayName,
                                subtitle = "${item.origin.label} · ${item.packageName} · ${SizeCacheStore.formatBytes(item.sizeBytes)} · ${daysLeft}d left",
                                trailing = {
                                    if (canUndo) {
                                        IconButton(
                                            onClick = { onRestore(item) },
                                            enabled = canMutate,
                                            modifier = Modifier.testTag("trash_restore_${item.trashId}")
                                        ) {
                                            Icon(
                                                Icons.Rounded.RestoreFromTrash,
                                                "Restore ${item.displayName}",
                                                tint = if (canMutate) c.accent else c.labelTertiary
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { deleteTarget = item },
                                        enabled = canMutate,
                                        modifier = Modifier.testTag("trash_delete_${item.trashId}")
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            "Delete ${item.displayName} forever",
                                            tint = if (canMutate) c.danger else c.labelTertiary
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmEmpty) {
        ConfirmSheet(
            title = "Empty Trash?",
            body = "Permanently deletes all ${items.size} items in Trash. This cannot be undone.",
            confirmLabel = "Empty Trash",
            destructive = true,
            onDismiss = { confirmEmpty = false },
            onConfirm = onEmptyTrash
        )
    }

    deleteTarget?.let { target ->
        ConfirmSheet(
            title = "Delete permanently?",
            body = "Removes ${target.displayName} from Trash immediately. This cannot be undone.",
            confirmLabel = "Delete forever",
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = { onDeleteForever(target.trashId) }
        )
    }
}
