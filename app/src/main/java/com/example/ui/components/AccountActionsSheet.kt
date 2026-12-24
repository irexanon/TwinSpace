package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.domain.AccountSlot
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountActionsSheet(
    appLabel: String,
    slot: AccountSlot,
    isActive: Boolean,
    canMutate: Boolean,
    canDelete: Boolean = !isActive,
    onDismiss: () -> Unit,
    onUpdateAppearance: (name: String, colorKey: String) -> Unit,
    onDuplicate: () -> Unit,
    onExportBackup: () -> Unit,
    onAddShortcut: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
    onOpenProbe: () -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editing by remember { mutableStateOf(false) }
    var draftName by remember(slot.name) { mutableStateOf(slot.name) }
    var draftColor by remember(slot.colorKey) { mutableStateOf(slot.colorKey) }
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AccountAvatar(name = slot.name, colorKey = slot.colorKey, size = 40.dp)
                Spacer(Modifier.width(Spacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = slot.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = c.labelPrimary
                    )
                    Text(
                        text = if (isActive) "$appLabel · Active" else appLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isActive) c.success else c.labelSecondary
                    )
                }
            }

            if (editing) {
                Column(modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { if (it.length <= 28) draftName = it },
                        label = { Text("Account name") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                onUpdateAppearance(draftName.trim().ifEmpty { slot.name }, draftColor)
                                onDismiss()
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    ColorPickerRow(
                        selectedKey = draftColor,
                        onSelect = { draftColor = it }
                    )
                    Spacer(Modifier.height(Spacing.md))
                    PrimaryButton(
                        text = "Save changes",
                        onClick = {
                            onUpdateAppearance(draftName.trim().ifEmpty { slot.name }, draftColor)
                            onDismiss()
                        },
                        testTag = "save_account_appearance"
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    TextButton(
                        onClick = { editing = false },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Spacing.touchMin)
                    ) {
                        Text("Back", color = c.labelSecondary)
                    }
                }
            } else {
                val openProbe: () -> Unit = {
                    onDismiss()
                    onOpenProbe()
                }
                Spacer(Modifier.height(Spacing.xs))
                GroupedRow(
                    title = "Rename & color",
                    subtitle = if (canMutate) null else "Finish compatibility check first",
                    titleColor = if (canMutate) c.labelPrimary else c.labelTertiary,
                    leading = {
                        Icon(
                            Icons.Rounded.Edit,
                            null,
                            tint = if (canMutate) c.accent else c.labelTertiary,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    showChevron = !canMutate,
                    onClick = if (canMutate) ({ editing = true }) else openProbe,
                    testTag = "action_rename_account"
                )
                HairlineDivider(startIndent = 54.dp)
                GroupedRow(
                    title = "Duplicate account",
                    subtitle = if (canMutate) "Copy into a new account slot" else "Finish compatibility check first",
                    titleColor = if (canMutate) c.labelPrimary else c.labelTertiary,
                    leading = {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            null,
                            tint = if (canMutate) c.accent else c.labelTertiary,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    showChevron = !canMutate,
                    onClick = if (canMutate) ({ onDismiss(); onDuplicate() }) else openProbe,
                    testTag = "action_duplicate_account"
                )
                HairlineDivider(startIndent = 54.dp)
                GroupedRow(
                    title = "Export encrypted backup",
                    subtitle = "Save a password-protected archive",
                    leading = { Icon(Icons.Rounded.Backup, null, tint = c.accent, modifier = Modifier.size(22.dp)) },
                    onClick = { onDismiss(); onExportBackup() },
                    testTag = "action_backup_account"
                )
                HairlineDivider(startIndent = 54.dp)
                GroupedRow(
                    title = "Add home shortcut",
                    subtitle = "Switch straight to ${slot.name}",
                    leading = { Icon(Icons.Rounded.PushPin, null, tint = c.accent, modifier = Modifier.size(22.dp)) },
                    onClick = { onDismiss(); onAddShortcut() },
                    testTag = "action_shortcut_account"
                )
                HairlineDivider(startIndent = 54.dp)
                GroupedRow(
                    title = "Reset account data",
                    subtitle = if (canMutate) {
                        "Moves data to Trash without erasing shared keys"
                    } else {
                        "Finish compatibility check first"
                    },
                    titleColor = if (canMutate) c.warning else c.labelTertiary,
                    leading = {
                        Icon(
                            Icons.Rounded.RestartAlt,
                            null,
                            tint = if (canMutate) c.warning else c.labelTertiary,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    showChevron = !canMutate,
                    onClick = if (canMutate) ({ onDismiss(); onReset() }) else openProbe,
                    testTag = "action_reset_account"
                )
                if (canDelete) {
                    HairlineDivider(startIndent = 54.dp)
                    GroupedRow(
                        title = "Move to Trash",
                        subtitle = if (canMutate) {
                            "Kept for 7 days so you can undo"
                        } else {
                            "Finish compatibility check first"
                        },
                        titleColor = if (canMutate) c.danger else c.labelTertiary,
                        leading = {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                null,
                                tint = if (canMutate) c.danger else c.labelTertiary,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        showChevron = !canMutate,
                        onClick = if (canMutate) ({ onDismiss(); onDelete() }) else openProbe,
                        testTag = "action_delete_account"
                    )
                }
            }
        }
    }
}
