package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.domain.ManagedAppRecord
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoveAppSheet(
    app: ManagedAppRecord,
    onDismiss: () -> Unit,
    onConfirmRemove: (keepSlotId: String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedSlotId by remember(app.packageName) { mutableStateOf(app.activeSlotId) }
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
                .padding(horizontal = Spacing.md)
                .padding(bottom = Spacing.xl)
        ) {
            Text(
                text = "Remove ${app.label}?",
                style = MaterialTheme.typography.titleLarge,
                color = c.labelPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Pick which account stays active in the app. All other accounts will be moved to Trash for 7 days.",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary
            )
            Spacer(Modifier.height(Spacing.md))

            app.slots.forEachIndexed { idx, slot ->
                if (idx > 0) HairlineDivider(startIndent = 52.dp)
                val isSelected = selectedSlotId == slot.id
                GroupedRow(
                    title = slot.name,
                    subtitle = if (slot.id == app.activeSlotId) "Currently active" else "Parked in vault",
                    leading = { AccountAvatar(name = slot.name, colorKey = slot.colorKey, size = 32.dp) },
                    trailing = {
                        RadioButton(
                            selected = isSelected,
                            onClick = null
                        )
                    },
                    onClick = { selectedSlotId = slot.id },
                    modifier = Modifier.semantics { selected = isSelected },
                    testTag = "remove_keep_${slot.id}"
                )
            }

            Spacer(Modifier.height(Spacing.lg))
            PrimaryButton(
                text = "Keep selected & remove app",
                destructive = true,
                onClick = { onConfirmRemove(selectedSlotId) },
                testTag = "confirm_remove_app_button"
            )
            Spacer(Modifier.height(Spacing.xs))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Spacing.touchMin)
            ) {
                Text("Cancel", color = c.labelSecondary)
            }
        }
    }
}
