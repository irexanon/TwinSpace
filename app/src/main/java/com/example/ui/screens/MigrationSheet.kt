package com.example.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.domain.MigrationState
import com.example.ui.components.BannerTone
import com.example.ui.components.PrimaryButton
import com.example.ui.components.StatusBanner
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MigrationSheet(
    state: MigrationState,
    canMutate: Boolean,
    onDismiss: () -> Unit,
    onStartMigration: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val c = TwinTheme.colors

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = Spacing.md)
                .padding(bottom = Spacing.xl)
        ) {
            Text(
                text = "Migrate old vault",
                style = MaterialTheme.typography.titleLarge,
                color = c.labelPrimary
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "TwinSpace found accounts from an older version in /data/adb/twinspace. Migration is always manual: it copies to the new verified location, checks file counts, sizes, and SHA-256 hashes, and keeps the old vault untouched until you choose to remove it.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary
            )
            if (state.lastError.isNotBlank()) {
                Spacer(Modifier.height(Spacing.sm))
                StatusBanner(
                    title = "Last run paused",
                    body = state.lastError,
                    tone = BannerTone.WARNING
                )
            }
            if (state.items.isNotEmpty()) {
                Spacer(Modifier.height(Spacing.sm))
                val done = state.items.count { it.isCompleted }
                Text(
                    text = "$done of ${state.items.size} account entries verified",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary
                )
            }
            Spacer(Modifier.height(Spacing.lg))
            PrimaryButton(
                text = when {
                    state.completed -> "Re-verify migration"
                    !canMutate -> "Pass compatibility check first"
                    state.items.isNotEmpty() -> "Resume migration"
                    else -> "Copy & verify old vault"
                },
                enabled = canMutate,
                onClick = {
                    onDismiss()
                    onStartMigration()
                },
                testTag = "migration_start_button"
            )
            Spacer(Modifier.height(Spacing.xs))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Spacing.touchMin)
            ) {
                Text("Not now", color = c.labelSecondary)
            }
        }
    }
}
