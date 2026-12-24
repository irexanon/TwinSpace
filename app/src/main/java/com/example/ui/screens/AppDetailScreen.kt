package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.AccountSlot
import com.example.domain.ManagedAppRecord
import com.example.domain.SwitchEngineMode
import com.example.ui.components.AppIconView
import com.example.ui.components.BannerTone
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBanner
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.viewmodel.SwitchProgressUi

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AppDetailScreen(
    app: ManagedAppRecord,
    icon: Bitmap?,
    switchProgress: SwitchProgressUi?,
    verifiedPulseKey: String?,
    canMutate: Boolean,
    sharedTransitionScope: SharedTransitionScope?,
    animatedContentScope: AnimatedContentScope?,
    onBack: () -> Unit,
    onLaunchApp: () -> Unit = {},
    onAddAccount: () -> Unit,
    onSwitchAccount: (AccountSlot) -> Unit,
    onAccountActions: (AccountSlot) -> Unit,
    onOpenAdvancedControls: () -> Unit,
    onRemoveApp: () -> Unit,
    showRevertedToMainNotice: Boolean = false,
    onDismissRevertedNotice: () -> Unit = {},
    onReturnToMain: () -> Unit = {},
    probeBlockReason: String? = null,
    onOpenProbe: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = Spacing.xxl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "topbar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = c.surface.copy(alpha = 0.86f),
                    border = BorderStroke(1.dp, c.separator.copy(alpha = 0.35f))
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = c.accent
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                val iconMod = if (sharedTransitionScope != null && animatedContentScope != null) {
                    with(sharedTransitionScope) {
                        Modifier.sharedElement(
                            sharedContentState = rememberSharedContentState(key = "icon_${app.packageName}"),
                            animatedVisibilityScope = animatedContentScope
                        )
                    }
                } else Modifier
                AppIconView(bitmap = icon, label = app.label, size = 40.dp, modifier = iconMod)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleLarge,
                        color = c.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitleText = buildString {
                        append("${app.slots.size} account${if (app.slots.size == 1) "" else "s"}")
                        if (app.switchMode == SwitchEngineMode.RENAME) append(" · Legacy Rename")
                    }
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(Spacing.xs))
                AppStoreOpenPill(
                    enabled = !app.isFrozen && switchProgress == null,
                    onClick = onLaunchApp,
                    testTag = "detail_open_${app.packageName}"
                )
            }
        }

        if (showRevertedToMainNotice && app.switchMode == SwitchEngineMode.BIND_MOUNT && app.activeSlotId == "main") {
            item(key = "reverted_main_notice") {
                StatusBanner(
                    title = stringResource(R.string.banner_reverted_main_title),
                    body = stringResource(R.string.banner_reverted_main_body),
                    tone = BannerTone.INFO,
                    actionLabel = "Dismiss",
                    onAction = onDismissRevertedNotice,
                    testTag = "detail_banner_reverted_to_main",
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        if (!canMutate && !probeBlockReason.isNullOrBlank()) {
            item(key = "probe_warn") {
                StatusBanner(
                    title = stringResource(R.string.banner_probe_blocked_title),
                    body = probeBlockReason,
                    tone = BannerTone.WARNING,
                    actionLabel = stringResource(R.string.banner_probe_action),
                    onAction = onOpenProbe,
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        if (app.switchMode == SwitchEngineMode.BIND_MOUNT && app.activeSlotId != "main") {
            item(key = "return_to_main") {
                val isReturning = switchProgress != null &&
                    switchProgress.packageName == app.packageName &&
                    switchProgress.targetSlotId == "main"
                OutlinedButton(
                    onClick = onReturnToMain,
                    enabled = canMutate && switchProgress == null,
                    shape = RoundedCornerShape(Radii.pill),
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = c.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.md)
                        .heightIn(min = Spacing.touchMin)
                        .testTag("return_to_main_button")
                ) {
                    if (isReturning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = c.accent
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Text(stringResource(R.string.accounts_returning_to_main))
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Text(stringResource(R.string.action_return_to_main))
                    }
                }
            }
        }

        item(key = "accounts") {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader("Accounts")
                GroupedCard {
                    app.slots.forEachIndexed { idx, slot ->
                        if (idx > 0) HairlineDivider(startIndent = 66.dp)
                        val isActive = slot.id == app.activeSlotId
                        val isSwitching = switchProgress != null &&
                            switchProgress.packageName == app.packageName &&
                            switchProgress.targetSlotId == slot.id
                        AccountSlotRow(
                            slot = slot,
                            isActive = isActive,
                            isSwitching = isSwitching,
                            switchStageLabel = if (isSwitching) switchProgress.stage.label else null,
                            showVerifiedPulse = verifiedPulseKey == "${app.packageName}::${slot.id}" && isActive,
                            onTap = { onSwitchAccount(slot) },
                            onMore = { onAccountActions(slot) },
                            testTag = "detail_account_${slot.id}"
                        )
                    }
                    HairlineDivider(startIndent = 66.dp)
                    GroupedRow(
                        title = stringResource(R.string.accounts_add_slot),
                        subtitle = if (canMutate) null else stringResource(R.string.detail_requires_check),
                        titleColor = if (canMutate) c.accent else c.labelSecondary,
                        leading = {
                            Icon(
                                Icons.Rounded.Add,
                                null,
                                tint = if (canMutate) c.accent else c.labelTertiary,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        showChevron = !canMutate,
                        onClick = if (canMutate) onAddAccount else onOpenProbe,
                        testTag = "detail_add_account"
                    )
                }
            }
        }

        item(key = "controls") {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader("App tools")
                GroupedCard {
                    GroupedRow(
                        title = "Privacy & freeze controls",
                        subtitle = "Firewall, mute alerts, background limits, force stop",
                        leading = { Icon(Icons.Rounded.Tune, null, tint = c.accent, modifier = Modifier.size(22.dp)) },
                        showChevron = true,
                        onClick = onOpenAdvancedControls
                    )
                }
            }
        }

        item(key = "remove_section") {
            GroupedCard(modifier = Modifier.padding(horizontal = Spacing.md)) {
                GroupedRow(
                    title = stringResource(R.string.action_remove_app),
                    subtitle = if (canMutate) {
                        "Keep one account live; others move to Trash"
                    } else {
                        stringResource(R.string.detail_requires_check)
                    },
                    titleColor = if (canMutate) c.danger else c.labelSecondary,
                    leading = {
                        Icon(
                            Icons.Rounded.DeleteSweep,
                            null,
                            tint = if (canMutate) c.danger else c.labelTertiary,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    showChevron = !canMutate,
                    onClick = if (canMutate) onRemoveApp else onOpenProbe,
                    testTag = "detail_remove_app"
                )
            }
        }

        item(key = "footer") {
            val pkgMeta = if (app.versionName.isNotBlank()) {
                "${app.packageName} · v${app.versionName}"
            } else {
                app.packageName
            }
            val modeExplain = if (app.switchMode == SwitchEngineMode.BIND_MOUNT) {
                stringResource(R.string.detail_footer_bind_mount)
            } else {
                stringResource(R.string.detail_footer_rename)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = pkgMeta,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = modeExplain,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary
                )
            }
            Spacer(Modifier.height(Spacing.md))
        }
    }
}
