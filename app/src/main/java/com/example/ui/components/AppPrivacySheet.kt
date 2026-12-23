package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.domain.ManagedAppRecord
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.viewmodel.AppPrivacyUi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPrivacySheet(
    app: ManagedAppRecord,
    privacy: AppPrivacyUi,
    onDismiss: () -> Unit,
    onToggleFreeze: () -> Unit,
    onForceStop: () -> Unit,
    onClearCache: () -> Unit,
    onToggleNetwork: (Boolean) -> Unit,
    onSetAppOp: (String, Boolean) -> Unit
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
                .verticalScroll(rememberScrollState())
                .padding(bottom = Spacing.xl)
        ) {
            Column(modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs)) {
                Text(app.label, style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
                Text(
                    "Advanced controls apply to the whole app install.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary
                )
            }
            Spacer(Modifier.height(Spacing.xs))

            ToggleRow(
                title = "Block internet access",
                subtitle = if (app.uid > 10000) "Uses kernel firewall rules for UID ${app.uid}" else "Unavailable",
                checked = privacy.isNetBlocked,
                enabled = app.uid > 10000,
                onCheckedChange = onToggleNetwork,
                testTag = "privacy_toggle_network"
            )
            HairlineDivider()
            ToggleRow(
                title = "Mute notifications",
                checked = privacy.isNotifMuted,
                onCheckedChange = { onSetAppOp("POST_NOTIFICATION", it) },
                testTag = "privacy_toggle_notifications"
            )
            HairlineDivider()
            ToggleRow(
                title = "Restrict background activity",
                checked = privacy.isBgRestricted,
                onCheckedChange = { onSetAppOp("RUN_IN_BACKGROUND", it) },
                testTag = "privacy_toggle_background"
            )
            HairlineDivider()
            ToggleRow(
                title = "Block clipboard reading",
                checked = privacy.isClipboardBlocked,
                onCheckedChange = { onSetAppOp("READ_CLIPBOARD", it) },
                testTag = "privacy_toggle_clipboard"
            )
            HairlineDivider()
            GroupedRow(
                title = if (app.isFrozen) "Unfreeze app" else "Freeze app",
                titleColor = if (app.isFrozen) c.success else c.accent,
                onClick = onToggleFreeze,
                testTag = "privacy_toggle_freeze"
            )
            HairlineDivider()
            GroupedRow(
                title = "Force stop",
                onClick = onForceStop,
                testTag = "privacy_force_stop"
            )
            HairlineDivider()
            GroupedRow(
                title = "Clear cache only",
                subtitle = "Removes temporary cache files, never account logins",
                onClick = onClearCache,
                testTag = "privacy_clear_cache"
            )
        }
    }
}
