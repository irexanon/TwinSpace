package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SizeCacheStore
import com.example.domain.AccountSlot
import com.example.domain.ManagedAppRecord
import com.example.domain.ProbeGateState
import com.example.domain.SwitchEngineMode
import com.example.ui.components.AccountAvatar
import com.example.ui.components.AppIconView
import com.example.ui.components.BannerTone
import com.example.ui.components.EmptyStateView
import com.example.ui.components.GroupedCard
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SkeletonRow
import com.example.ui.components.StatusBanner
import com.example.ui.components.TwinHeroHeader
import com.example.ui.theme.Motion
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.pressScale
import com.example.ui.theme.rememberReducedMotion
import com.example.viewmodel.RecoveryNeededUi
import com.example.viewmodel.SwitchProgressUi

@OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun AccountsScreen(
    isLoading: Boolean,
    rootGranted: Boolean,
    legacyComExampleInstalled: Boolean,
    probeGate: ProbeGateState,
    rootServiceError: String? = null,
    recoveryBanner: String?,
    recoveryNeeded: RecoveryNeededUi? = null,
    revertedToMainPackages: Set<String> = emptySet(),
    managedApps: List<ManagedAppRecord>,
    appIcons: Map<String, Bitmap>,
    switchProgress: SwitchProgressUi?,
    verifiedPulseKey: String?,
    sharedTransitionScope: SharedTransitionScope?,
    animatedContentScope: AnimatedContentScope?,
    onRequestRoot: () -> Unit,
    onRetryBootstrap: () -> Unit = {},
    onOpenAppearance: () -> Unit,
    onOpenProbe: () -> Unit,
    onDismissRecovery: () -> Unit,
    onDismissRevertedNotice: () -> Unit = {},
    onCopyDiagnosticReport: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
    onAddApp: () -> Unit,
    onQuickAddAccount: (ManagedAppRecord) -> Unit = {},
    onOpenAppDetail: (ManagedAppRecord) -> Unit,
    onSwitchAccount: (ManagedAppRecord, AccountSlot) -> Unit,
    onReturnToMain: (ManagedAppRecord) -> Unit = {},
    onOpenAccountActions: (ManagedAppRecord, AccountSlot) -> Unit
) {
    val c = TwinTheme.colors
    val totalAccounts = remember(managedApps) { managedApps.sumOf { it.slots.size } }
    val revertedApps = remember(managedApps, revertedToMainPackages) {
        managedApps.filter {
            it.switchMode == SwitchEngineMode.BIND_MOUNT &&
                it.activeSlotId == "main" &&
                it.packageName in revertedToMainPackages
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("accounts_list"),
        contentPadding = PaddingValues(bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "hero_header") {
            TwinHeroHeader(
                appCount = managedApps.size,
                accountCount = totalAccounts,
                isProtectedReady = rootGranted && probeGate.canMutateAccounts,
                onOpenAppearance = onOpenAppearance,
                onOpenSettings = onOpenSettings
            )
        }

        if (legacyComExampleInstalled) {
            item(key = "banner_legacy_pkg") {
                StatusBanner(
                    title = stringResource(R.string.banner_legacy_pkg_title),
                    body = stringResource(R.string.banner_legacy_pkg_body),
                    tone = BannerTone.DANGER,
                    testTag = "banner_legacy_pkg",
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        if (!rootGranted && !isLoading) {
            item(key = "banner_root") {
                StatusBanner(
                    title = "Root access needed",
                    body = "Allow root access from Magisk, KernelSU, or APatch to manage your apps.",
                    tone = BannerTone.WARNING,
                    actionLabel = "Grant root",
                    onAction = onRequestRoot,
                    testTag = "banner_root_needed",
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        } else if (!probeGate.canMutateAccounts && !isLoading) {
            item(key = "banner_probe") {
                StatusBanner(
                    title = stringResource(R.string.banner_probe_blocked_title),
                    body = probeGate.blockReason().orEmpty(),
                    tone = BannerTone.WARNING,
                    actionLabel = stringResource(R.string.banner_probe_action),
                    onAction = onOpenProbe,
                    testTag = "banner_probe_blocked",
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        } else if (probeGate.canMutateAccounts && !probeGate.canIsolateExternal) {
            item(key = "banner_ext") {
                StatusBanner(
                    title = stringResource(R.string.banner_ext_disabled_title),
                    body = stringResource(R.string.banner_ext_disabled_body),
                    tone = BannerTone.INFO,
                    testTag = "banner_ext_disabled",
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        if (!rootServiceError.isNullOrBlank() && !isLoading) {
            item(key = "banner_root_service_error") {
                StatusBanner(
                    title = "Could not load accounts",
                    body = rootServiceError,
                    tone = BannerTone.WARNING,
                    actionLabel = "Retry",
                    onAction = onRetryBootstrap,
                    testTag = "banner_root_service_error",
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        if (recoveryNeeded != null) {
            item(key = "banner_recovery_needed") {
                StatusBanner(
                    title = recoveryNeeded.title,
                    body = recoveryNeeded.summary,
                    tone = BannerTone.DANGER,
                    actionLabel = "Copy report",
                    onAction = { onCopyDiagnosticReport(recoveryNeeded.diagnosticReport) },
                    testTag = "banner_recovery_needed",
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        } else if (!recoveryBanner.isNullOrBlank()) {
            item(key = "banner_recovery") {
                StatusBanner(
                    title = "Recovered cleanly",
                    body = recoveryBanner,
                    tone = BannerTone.SUCCESS,
                    actionLabel = "Dismiss",
                    onAction = onDismissRecovery,
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        if (revertedApps.isNotEmpty() && !isLoading) {
            item(key = "banner_reverted_main") {
                val names = revertedApps.joinToString(", ") { it.label }
                StatusBanner(
                    title = "${stringResource(R.string.banner_reverted_main_title)} · $names",
                    body = stringResource(R.string.banner_reverted_main_body),
                    tone = BannerTone.INFO,
                    actionLabel = "Dismiss",
                    onAction = onDismissRevertedNotice,
                    testTag = "banner_reverted_to_main",
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        if (isLoading) {
            item(key = "skeleton") {
                GroupedCard(modifier = Modifier.padding(horizontal = Spacing.md)) {
                    repeat(4) { i ->
                        if (i > 0) HairlineDivider()
                        SkeletonRow()
                    }
                }
            }
        } else if (managedApps.isEmpty()) {
            item(key = "empty") {
                EmptyStateView(
                    icon = Icons.Rounded.Apps,
                    title = stringResource(R.string.accounts_empty_title),
                    body = stringResource(R.string.accounts_empty_body),
                    actionLabel = stringResource(R.string.accounts_empty_cta),
                    onAction = onAddApp
                )
            }
        } else {
            items(managedApps, key = { it.packageName }) { app ->
                GroupedCard(
                    modifier = Modifier
                        .padding(horizontal = Spacing.md)
                        .animateItem()
                ) {
                    // Expressive app header row inside the card
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("app_section_${app.packageName}")
                            .padding(start = Spacing.md, end = Spacing.sm, top = Spacing.md, bottom = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val iconModifier = if (sharedTransitionScope != null && animatedContentScope != null) {
                            with(sharedTransitionScope) {
                                Modifier.sharedElement(
                                    sharedContentState = rememberSharedContentState(key = "icon_${app.packageName}"),
                                    animatedVisibilityScope = animatedContentScope
                                )
                            }
                        } else Modifier

                        AppIconView(
                            bitmap = appIcons[app.packageName],
                            label = app.label,
                            size = 44.dp,
                            modifier = iconModifier
                        )
                        Spacer(Modifier.width(Spacing.sm))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.titleMedium,
                                color = c.labelPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val activeName = app.slots.firstOrNull { it.id == app.activeSlotId }?.name
                            val sub = buildString {
                                append("${app.slots.size} account${if (app.slots.size == 1) "" else "s"}")
                                if (!activeName.isNullOrBlank()) append(" · $activeName")
                                if (app.isFrozen) append(" · Frozen")
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (app.isFrozen) c.warning else c.labelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (probeGate.canMutateFor(app.switchMode)) {
                            FilledTonalIconButton(
                                onClick = { onQuickAddAccount(app) },
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = c.accentContainer.copy(alpha = 0.72f),
                                    contentColor = c.onAccentContainer
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("home_add_account_${app.packageName}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.accounts_add_slot),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        FilledTonalButton(
                            onClick = { onOpenAppDetail(app) },
                            shape = RoundedCornerShape(Radii.pill),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = c.accentContainer.copy(alpha = 0.72f),
                                contentColor = c.onAccentContainer
                            ),
                            modifier = Modifier
                                .heightIn(min = Spacing.touchMin)
                                .testTag("manage_${app.packageName}")
                        ) {
                            Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Manage", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    HairlineDivider(startIndent = Spacing.md)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        app.slots.forEach { slot ->
                            val isActive = slot.id == app.activeSlotId
                            val isSwitchingThis = switchProgress != null &&
                                switchProgress.packageName == app.packageName &&
                                switchProgress.targetSlotId == slot.id
                            val isVerifiedPulse = verifiedPulseKey == "${app.packageName}::${slot.id}" && isActive
                            AccountSlotRow(
                                slot = slot,
                                isActive = isActive,
                                isSwitching = isSwitchingThis,
                                switchStageLabel = if (isSwitchingThis) switchProgress.stage.label else null,
                                showVerifiedPulse = isVerifiedPulse,
                                onTap = { onSwitchAccount(app, slot) },
                                onMore = { onOpenAccountActions(app, slot) },
                                testTag = "account_row_${app.packageName}_${slot.id}"
                            )
                        }
                    }

                    if (app.switchMode == SwitchEngineMode.BIND_MOUNT && app.activeSlotId != "main") {
                        val isReturningThis = switchProgress != null &&
                            switchProgress.packageName == app.packageName &&
                            switchProgress.targetSlotId == "main"
                        HairlineDivider(startIndent = Spacing.md)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Spacing.sm, vertical = Spacing.xs)
                        ) {
                            OutlinedButton(
                                onClick = { onReturnToMain(app) },
                                enabled = switchProgress == null && probeGate.canMutateFor(app.switchMode),
                                shape = RoundedCornerShape(Radii.md),
                                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = c.accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = Spacing.touchMin)
                                    .testTag("home_return_to_main_${app.packageName}")
                            ) {
                                if (isReturningThis) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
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
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AccountSlotRow(
    slot: AccountSlot,
    isActive: Boolean,
    isSwitching: Boolean,
    switchStageLabel: String?,
    showVerifiedPulse: Boolean,
    onTap: () -> Unit,
    onMore: () -> Unit,
    testTag: String
) {
    val reduced = rememberReducedMotion()
    val interaction = remember { MutableInteractionSource() }
    val c = TwinTheme.colors
    val checkScale by animateFloatAsState(
        targetValue = if (isActive && showVerifiedPulse && !reduced) 1.14f else 1f,
        animationSpec = if (reduced) tween(0) else if (showVerifiedPulse) Motion.emphasisSpring else tween(Motion.FADE_SHORT_MS),
        label = "verified_check_scale"
    )
    val rowBg by animateColorAsState(
        targetValue = when {
            isSwitching -> c.accentContainer.copy(alpha = 0.55f)
            isActive -> c.accentContainer.copy(alpha = if (c.isDark) 0.42f else 0.55f)
            else -> Color.Transparent
        },
        animationSpec = if (reduced) tween(0) else tween(Motion.FADE_MED_MS),
        label = "slot_row_bg"
    )
    val sizeText = SizeCacheStore.formatBytes(slot.cachedSizeBytes)
    val rowShape = RoundedCornerShape(18.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .testTag(testTag)
            .pressScale(interaction, targetScale = 0.98f)
            .clip(rowShape)
            .background(rowBg)
            .then(
                if (isActive || isSwitching) {
                    Modifier.border(1.dp, c.accent.copy(alpha = 0.32f), rowShape)
                } else Modifier
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                onClick = onTap,
                onLongClick = onMore
            )
            .padding(start = Spacing.sm, end = Spacing.xxs, top = Spacing.xs, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccountAvatar(
            name = slot.name,
            colorKey = slot.colorKey,
            size = 40.dp,
            highlighted = isActive
        )
        Spacer(Modifier.width(Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = slot.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                color = c.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val metaLine = when {
                isSwitching && !switchStageLabel.isNullOrBlank() -> switchStageLabel
                isActive && sizeText.isNotBlank() -> "Running · $sizeText"
                isActive -> "Active account"
                sizeText.isNotBlank() -> "Parked · $sizeText"
                else -> "Tap to switch"
            }
            Text(
                text = metaLine,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    isSwitching -> c.accent
                    isActive -> c.success
                    else -> c.labelSecondary
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        AnimatedVisibility(visible = isSwitching) {
            CircularProgressIndicator(
                modifier = Modifier
                    .padding(horizontal = Spacing.xs)
                    .size(20.dp),
                strokeWidth = 2.2.dp,
                color = c.accent
            )
        }
        AnimatedVisibility(visible = !isSwitching && isActive) {
            Surface(
                shape = RoundedCornerShape(Radii.pill),
                color = c.accent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.35f)),
                modifier = Modifier
                    .padding(end = Spacing.xxs)
                    .scale(checkScale)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = c.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = stringResource(R.string.accounts_active),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.accent
                    )
                }
            }
        }
        IconButton(onClick = onMore) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(R.string.cd_account_options),
                tint = c.labelSecondary
            )
        }
    }
}
