package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
                subtitle = if (app.uid > 10000) "Blocks Wi-Fi and mobile data for this app" else "Unavailable for this app",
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
                subtitle = if (app.isFrozen) "Re-enable this app so it can launch again" else "Temporarily disable until you unfreeze it",
                titleColor = if (app.isFrozen) c.success else c.accent,
                leading = {
                    Icon(
                        imageVector = Icons.Rounded.AcUnit,
                        contentDescription = null,
                        tint = if (app.isFrozen) c.success else c.accent,
                        modifier = Modifier.size(21.dp)
                    )
                },
                onClick = onToggleFreeze,
                testTag = "privacy_toggle_freeze"
            )
            HairlineDivider(startIndent = 52.dp)
            GroupedRow(
                title = "Force stop",
                subtitle = "Immediately stop background processes",
                leading = {
                    Icon(
                        imageVector = Icons.Rounded.StopCircle,
                        contentDescription = null,
                        tint = c.labelSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                },
                onClick = onForceStop,
                testTag = "privacy_force_stop"
            )
            HairlineDivider(startIndent = 52.dp)
            GroupedRow(
                title = "Clear cache only",
                subtitle = "Removes temporary cache files, never account logins",
                leading = {
                    Icon(
                        imageVector = Icons.Rounded.CleaningServices,
                        contentDescription = null,
                        tint = c.labelSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                },
                onClick = onClearCache,
                testTag = "privacy_clear_cache"
            )
        }
    }
}
