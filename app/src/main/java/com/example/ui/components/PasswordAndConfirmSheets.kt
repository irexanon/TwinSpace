package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordSheet(
    title: String,
    description: String,
    actionLabel: String,
    requireConfirm: Boolean = false,
    minLength: Int = if (requireConfirm) 8 else 1,
    onDismiss: () -> Unit,
    onSubmit: (CharArray) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pw by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val pwTooShort = pw.isNotEmpty() && pw.length < minLength
    val confirmMismatch = requireConfirm && confirm.isNotEmpty() && confirm != pw
    val valid = pw.length >= minLength && (!requireConfirm || pw == confirm)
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
            Text(title, style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
            Spacer(Modifier.height(Spacing.xxs))
            Text(description, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
            Spacer(Modifier.height(Spacing.md))
            OutlinedTextField(
                value = pw,
                onValueChange = { pw = it },
                label = {
                    Text(if (minLength > 1) "Password ($minLength+ characters)" else "Password")
                },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                isError = pwTooShort,
                supportingText = if (pwTooShort) ({ Text("Enter at least $minLength characters") }) else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("backup_password_input")
            )
            if (requireConfirm) {
                Spacer(Modifier.height(Spacing.sm))
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("Confirm password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    isError = confirmMismatch,
                    supportingText = if (confirmMismatch) ({ Text("Passwords do not match") }) else null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(Spacing.lg))
            PrimaryButton(
                text = actionLabel,
                enabled = valid,
                onClick = {
                    val chars = pw.toCharArray()
                    pw = ""
                    confirm = ""
                    onSubmit(chars)
                },
                testTag = "backup_password_submit"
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmSheet(
    title: String,
    body: String,
    confirmLabel: String,
    destructive: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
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
                .padding(horizontal = Spacing.md)
                .padding(bottom = Spacing.xl)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
            Spacer(Modifier.height(Spacing.xs))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            Spacer(Modifier.height(Spacing.lg))
            PrimaryButton(
                text = confirmLabel,
                destructive = destructive,
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                testTag = "confirm_sheet_primary"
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
