package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.domain.AccountColor
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateAccountSheet(
    appLabel: String,
    externalIsolationAvailable: Boolean,
    defaultIncludeExternal: Boolean,
    onDismiss: () -> Unit,
    onCreate: (name: String, colorKey: String, includeExternal: Boolean) -> Unit,
    title: String = "New account",
    subtitle: String = "Starts clean for $appLabel. Switch to it anytime to sign in.",
    submitLabel: String = "Create account",
    initialName: String = "",
    existingColorKeys: Set<String> = emptySet()
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember(initialName) { mutableStateOf(initialName) }
    val defaultColorKey = remember(existingColorKeys) {
        val preferredOrder = listOf(
            AccountColor.GREEN,
            AccountColor.PURPLE,
            AccountColor.ORANGE,
            AccountColor.TEAL,
            AccountColor.PINK,
            AccountColor.INDIGO,
            AccountColor.RED,
            AccountColor.BLUE
        )
        (preferredOrder.firstOrNull { it.key !in existingColorKeys } ?: AccountColor.GREEN).key
    }
    var selectedColor by remember(defaultColorKey) { mutableStateOf(defaultColorKey) }
    var includeExt by remember { mutableStateOf(defaultIncludeExternal && externalIsolationAvailable) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = TwinTheme.colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.md)
                .padding(bottom = Spacing.xl)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = TwinTheme.colors.labelPrimary
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TwinTheme.colors.labelSecondary
            )
            Spacer(Modifier.height(Spacing.md))

            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 28) name = it },
                label = { Text("Account name") },
                placeholder = { Text("e.g. Work, Personal, Alt") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        onCreate(name.trim().ifEmpty { "Account" }, selectedColor, includeExt && externalIsolationAvailable)
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("create_account_name_input")
            )

            Spacer(Modifier.height(Spacing.md))
            Text(
                text = "Color",
                style = MaterialTheme.typography.labelMedium,
                color = TwinTheme.colors.labelSecondary
            )
            Spacer(Modifier.height(Spacing.xs))
            ColorPickerRow(
                selectedKey = selectedColor,
                onSelect = { selectedColor = it }
            )

            Spacer(Modifier.height(Spacing.sm))
            ToggleRow(
                title = "Separate external files",
                subtitle = if (externalIsolationAvailable) {
                    "Also switch this app's Android/data folder."
                } else {
                    "Unavailable: external folder check did not pass."
                },
                checked = includeExt && externalIsolationAvailable,
                enabled = externalIsolationAvailable,
                onCheckedChange = { includeExt = it },
                modifier = Modifier.padding(horizontal = 0.dp)
            )

            Spacer(Modifier.height(Spacing.md))
            PrimaryButton(
                text = submitLabel,
                onClick = {
                    onCreate(name.trim().ifEmpty { "Account" }, selectedColor, includeExt && externalIsolationAvailable)
                },
                testTag = "create_account_submit"
            )
            Spacer(Modifier.height(Spacing.xs))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Spacing.touchMin)
            ) {
                Text("Cancel", color = TwinTheme.colors.labelSecondary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPickerRow(
    selectedKey: String,
    onSelect: (String) -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AccountColor.entries.forEach { color ->
            val isSelected = color.key == selectedKey
            Box(
                modifier = Modifier
                    .size(Spacing.touchMin)
                    .clip(CircleShape)
                    .semantics {
                        contentDescription = "${color.label} color"
                        selected = isSelected
                    }
                    .clickable(role = Role.RadioButton) { onSelect(color.key) },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(color.argb))
                        .then(
                            if (isSelected) Modifier.border(2.5.dp, TwinTheme.colors.labelPrimary, CircleShape)
                            else Modifier
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
