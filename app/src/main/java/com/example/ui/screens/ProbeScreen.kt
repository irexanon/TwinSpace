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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.ProbeGateState
import com.example.root.CompatibilityProbe
import com.example.root.CompatibilityProbeReport
import com.example.root.ProbeStatus
import com.example.root.RebootPersistenceState
import com.example.root.RebootVerifyReport
import com.example.ui.components.BannerTone
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBanner
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinMonoFamily
import com.example.ui.theme.TwinTheme

@Composable
fun ProbeScreen(
    isProbing: Boolean,
    probeGate: ProbeGateState,
    report: CompatibilityProbeReport?,
    rebootState: RebootPersistenceState?,
    rebootVerifyReport: RebootVerifyReport?,
    onBack: () -> Unit,
    onRunProbe: () -> Unit,
    onPrepareReboot: () -> Unit,
    onVerifyReboot: () -> Unit,
    onCleanupReboot: () -> Unit,
    onCopiedReport: () -> Unit
) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors
    val context = LocalContext.current

    val copyableText = remember(report, rebootVerifyReport) {
        report?.copy(rebootVerify = rebootVerifyReport ?: report.rebootVerify)
            ?.let(CompatibilityProbe::formatReport)
            ?: rebootVerifyReport?.let { rv ->
                buildString {
                    appendLine("=== TwinSpace Reboot Persistence Check ===")
                    appendLine("Prepared Boot ID: ${rv.preparedBootId}")
                    appendLine("Current  Boot ID: ${rv.currentBootId}")
                    appendLine("Device rebooted:  ${rv.didReboot}")
                    rv.entries.forEach { e ->
                        appendLine("- [${e.status}] ${e.label} expected=(${e.expectedDev}:${e.expectedIno}) actual=(${e.actualDev}:${e.actualIno}) | ${e.detail}")
                    }
                }
            }
    }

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
                Text(
                    stringResource(R.string.probe_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = c.labelPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (!copyableText.isNullOrBlank()) {
                    TextButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("TwinSpace Probe Report", copyableText))
                            onCopiedReport()
                        },
                        modifier = Modifier
                            .heightIn(min = Spacing.touchMin)
                            .testTag("probe_copy_report")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, tint = c.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy", color = c.accent)
                    }
                }
            }
        }

        item {
            val readySummary = buildList {
                if (probeGate.canUseBindMount) add("Safe Bind-Mount")
                if (probeGate.canMutateRename) add("Stealth Rename")
            }.joinToString(" + ")
            StatusBanner(
                title = if (probeGate.canMutateAccounts) "Device check passed" else stringResource(R.string.probe_safety_title),
                body = if (probeGate.canMutateAccounts) {
                    val extNote = if (probeGate.canIsolateExternal) {
                        "External folder isolation is also ready."
                    } else {
                        "External isolation is disabled because the external check did not pass."
                    }
                    "Ready modes: $readySummary. $extNote"
                } else stringResource(R.string.probe_safety_body),
                tone = if (probeGate.canMutateAccounts) BannerTone.SUCCESS else BannerTone.INFO,
                modifier = Modifier.padding(horizontal = Spacing.md)
            )
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                PrimaryButton(
                    text = if (isProbing) "Running check…" else stringResource(R.string.probe_run_action),
                    enabled = !isProbing,
                    onClick = onRunProbe,
                    testTag = "probe_run_button"
                )
                if (isProbing) {
                    Spacer(Modifier.height(Spacing.xs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
                        Spacer(Modifier.width(Spacing.xs))
                        Text("Testing dummy folders via native syscalls…", style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
                    }
                }
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader(stringResource(R.string.probe_reboot_title))
                GroupedCard {
                    Column(modifier = Modifier.padding(Spacing.md)) {
                        Text(
                            stringResource(R.string.probe_reboot_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelSecondary
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                        ) {
                            OutlinedButton(
                                onClick = onPrepareReboot,
                                enabled = !isProbing,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = Spacing.touchMin)
                                    .testTag("probe_prepare_reboot")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Prepare", maxLines = 2)
                            }
                            OutlinedButton(
                                onClick = onVerifyReboot,
                                enabled = !isProbing && rebootState != null,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = Spacing.touchMin)
                                    .testTag("probe_verify_reboot")
                            ) {
                                Icon(Icons.Rounded.RestartAlt, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Verify", maxLines = 2)
                            }
                        }
                        if (rebootState != null) {
                            TextButton(
                                onClick = onCleanupReboot,
                                enabled = !isProbing,
                                colors = ButtonDefaults.textButtonColors(contentColor = c.labelSecondary),
                                modifier = Modifier
                                    .heightIn(min = Spacing.touchMin)
                                    .testTag("probe_cleanup_reboot")
                            ) {
                                Text("Clean up test files")
                            }
                        }
                    }

                    val rv = rebootVerifyReport ?: report?.rebootVerify
                    if (rv != null) {
                        HairlineDivider()
                        GroupedRow(
                            title = if (rv.didReboot) "Device reboot detected" else "Waiting for reboot",
                            subtitle = "Prepared ${rv.preparedBootId.take(8)} · Current ${rv.currentBootId.take(8)}"
                        )
                        rv.entries.forEach { e ->
                            HairlineDivider()
                            GroupedRow(
                                title = e.label,
                                subtitle = e.detail,
                                trailing = {
                                    Icon(
                                        imageVector = if (e.status == ProbeStatus.PASS) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                        contentDescription = e.status.name,
                                        tint = when (e.status) {
                                            ProbeStatus.PASS -> c.success
                                            ProbeStatus.SKIPPED -> c.warning
                                            else -> c.danger
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        if (report != null) {
            item {
                Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                    SectionHeader("Results")
                    GroupedCard {
                        report.pairs.forEachIndexed { idx, pair ->
                            if (idx > 0) HairlineDivider()
                            Column(modifier = Modifier.padding(Spacing.md)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = pair.key.uppercase(),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = c.labelPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = pair.overallStatus.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (pair.overallStatus == ProbeStatus.PASS) c.success else c.danger
                                    )
                                }
                                Text(
                                    text = if (pair.key == "bind") {
                                        "mountZygote=${pair.plainRenameOk} · unmountZygote=${pair.noReplaceOk} · extBind=${pair.exchangeOk}"
                                    } else {
                                        "sameDev=${pair.sameDevice} · plain=${pair.plainRenameOk} · noReplace=${pair.noReplaceOk} · exchange=${pair.exchangeOk}"
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = TwinMonoFamily),
                                    color = c.labelSecondary
                                )
                                if (!pair.failureReason.isNullOrBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = pair.failureReason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = c.danger
                                    )
                                }
                                pair.steps.forEach { step ->
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "[${step.status}] ${step.title} · ${step.errnoName} (${step.errno})",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = TwinMonoFamily),
                                        color = when (step.status) {
                                            ProbeStatus.PASS -> c.success
                                            ProbeStatus.STOPPED, ProbeStatus.SKIPPED -> c.warning
                                            ProbeStatus.FAIL -> c.danger
                                        }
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
