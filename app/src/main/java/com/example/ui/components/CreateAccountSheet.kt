package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
    onCreate: (name: String, colorKey: String, includeExternal: Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }
    var selectedColor by remember { mutableStateOf(AccountColor.BLUE.key) }
    var includeExt by remember { mutableStateOf(defaultIncludeExternal && externalIsolationAvailable) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = TwinTheme.colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md)
                .padding(bottom = Spacing.xl)
        ) {
            Text(
                text = "New account",
                style = MaterialTheme.typography.titleLarge,
                color = TwinTheme.colors.labelPrimary
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Starts clean for $appLabel. Switch to it anytime to sign in.",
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

            Spacer(Modifier.height(Spacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Separate external files",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (externalIsolationAvailable) TwinTheme.colors.labelPrimary else TwinTheme.colors.labelTertiary
                    )
                    Text(
                        text = if (externalIsolationAvailable) {
                            "Also switch this app's Android/data folder."
                        } else {
                            "Unavailable: external folder check did not pass."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TwinTheme.colors.labelSecondary
                    )
                }
                Spacer(Modifier.width(Spacing.sm))
                Switch(
                    checked = includeExt && externalIsolationAvailable,
                    enabled = externalIsolationAvailable,
                    onCheckedChange = { includeExt = it }
                )
            }

            Spacer(Modifier.height(Spacing.lg))
            PrimaryButton(
                text = "Create account",
                onClick = {
                    onCreate(name.trim().ifEmpty { "Account" }, selectedColor, includeExt && externalIsolationAvailable)
                },
                testTag = "create_account_submit"
            )
        }
    }
}

@Composable
fun ColorPickerRow(
    selectedKey: String,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        AccountColor.entries.forEach { color ->
            val selected = color.key == selectedKey
            Box(
                modifier = Modifier
                    .size(Spacing.touchMin)
                    .clip(CircleShape)
                    .clickable(role = Role.RadioButton) { onSelect(color.key) },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(color.argb))
                        .then(
                            if (selected) Modifier.border(2.5.dp, TwinTheme.colors.labelPrimary, CircleShape)
                            else Modifier
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = color.label,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
