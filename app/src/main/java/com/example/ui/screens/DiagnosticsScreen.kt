package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.ProbeGateState
import com.example.root.DiagnosticLogEntry
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SectionHeader
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinMonoFamily
import com.example.ui.theme.TwinTheme

@Composable
fun DiagnosticsScreen(
    rootGranted: Boolean,
    rootProvider: String,
    probeGate: ProbeGateState,
    lastSwitchDurationMs: Long,
    logs: List<DiagnosticLogEntry>,
    onBack: () -> Unit,
    onOpenProbe: () -> Unit,
    onRunRecovery: () -> Unit,
    onClearLogs: () -> Unit
) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors
    val context = LocalContext.current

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
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), tint = c.accent)
                }
                Spacer(Modifier.width(Spacing.xxs))
                Text("Diagnostics", style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader("Status")
                GroupedCard {
                    GroupedRow(
                        title = "Root access",
                        subtitle = if (rootGranted) rootProvider.ifBlank { "Granted" } else "Not granted"
                    )
                    HairlineDivider()
                    GroupedRow(
                        title = "Compatibility check",
                        subtitle = when {
                            probeGate.canMutateAccounts && probeGate.canIsolateExternal -> "Passed (CE, DE, external, reboot)"
                            probeGate.canMutateAccounts -> "Passed (CE, DE, reboot · external disabled)"
                            else -> probeGate.blockReason().orEmpty()
                        }
                    )
                    HairlineDivider()
                    GroupedRow(
                        title = "Last switch duration",
                        subtitle = if (lastSwitchDurationMs > 0L) "$lastSwitchDurationMs ms (excluding app launch)" else "No switch recorded yet"
                    )
                }
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader("Tools")
                GroupedCard {
                    GroupedRow(
                        title = "Compatibility probe",
                        subtitle = "Run dummy-folder rename tests and reboot persistence check",
                        leading = { Icon(Icons.Rounded.VerifiedUser, null, tint = c.accent, modifier = Modifier.size(22.dp)) },
                        showChevron = true,
                        onClick = onOpenProbe,
                        testTag = "diagnostics_open_probe"
                    )
                    HairlineDivider(startIndent = 54.dp)
                    GroupedRow(
                        title = "Run recovery check",
                        subtitle = "Check journal and complete or roll back any interrupted move",
                        leading = { Icon(Icons.Rounded.Healing, null, tint = c.accent, modifier = Modifier.size(22.dp)) },
                        onClick = onRunRecovery,
                        testTag = "diagnostics_run_recovery"
                    )
                }
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader(
                    title = "Redacted log",
                    trailing = {
                        Row {
                            if (logs.isNotEmpty()) {
                                TextButton(onClick = {
                                    val text = logs.joinToString("\n") {
                                        "[${it.timestamp}] ${if (it.success) "OK" else "FAIL"} ${it.action} ${it.detail}"
                                    }
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("TwinSpace Log", text))
                                }) {
                                    Text("Copy", color = c.accent)
                                }
                                TextButton(onClick = onClearLogs) {
                                    Text("Clear", color = c.labelSecondary)
                                }
                            }
                        }
                    }
                )
                GroupedCard {
                    if (logs.isEmpty()) {
                        GroupedRow(title = "No events yet", subtitle = "Logs never include account names, passwords, or private files.")
                    } else {
                        logs.take(30).forEachIndexed { idx, entry ->
                            if (idx > 0) HairlineDivider()
                            Column(modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs)) {
                                Text(
                                    text = "${entry.timestamp} · ${entry.action}",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = TwinMonoFamily),
                                    color = if (entry.success) c.labelPrimary else c.danger
                                )
                                if (entry.detail.isNotBlank()) {
                                    Text(
                                        text = entry.detail,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = c.labelSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
