package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SizeCacheStore
import com.example.domain.AccountColor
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
import com.example.ui.components.PillSearchBar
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
    onOpenProbe: () -> Unit,
    onDismissRecovery: () -> Unit,
    onDismissRevertedNotice: () -> Unit = {},
    onCopyDiagnosticReport: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
    onAddApp: () -> Unit,
    onQuickAddAccount: (ManagedAppRecord) -> Unit = {},
    onLaunchApp: (ManagedAppRecord) -> Unit = {},
    onOpenAppDetail: (ManagedAppRecord) -> Unit,
    onSwitchAccount: (ManagedAppRecord, AccountSlot) -> Unit,
    onReturnToMain: (ManagedAppRecord) -> Unit = {},
    onOpenAccountActions: (ManagedAppRecord, AccountSlot) -> Unit
) {
    val c = TwinTheme.colors
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val showSearch = managedApps.size >= 5
    val effectiveQuery = if (showSearch) searchQuery.trim() else ""
    val filteredApps = remember(managedApps, effectiveQuery) {
        if (effectiveQuery.isEmpty()) {
            managedApps
        } else {
            val q = effectiveQuery.lowercase()
            managedApps.filter { app ->
                app.label.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q) ||
                    app.slots.any { it.name.lowercase().contains(q) }
            }
        }
    }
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "hero_header") {
            TwinHeroHeader(
                appCount = managedApps.size,
                accountCount = totalAccounts,
                isProtectedReady = rootGranted && probeGate.canMutateAccounts,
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

        if (showSearch && !isLoading) {
            item(key = "home_search") {
                PillSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = stringResource(R.string.accounts_search_hint),
                    inputTestTag = "home_search_input",
                    clearTestTag = "home_search_clear",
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
        } else if (filteredApps.isEmpty()) {
            item(key = "search_empty") {
                GroupedCard(modifier = Modifier.padding(horizontal = Spacing.md)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Spacing.lg),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.accounts_search_empty),
                            style = MaterialTheme.typography.titleMedium,
                            color = c.labelPrimary
                        )
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.heightIn(min = Spacing.touchMin)
                        ) {
                            Text(stringResource(R.string.cd_clear_search), color = c.accent)
                        }
                    }
                }
            }
        } else {
            items(filteredApps, key = { it.packageName }) { app ->
                HomeManagedAppCard(
                    app = app,
                    icon = appIcons[app.packageName],
                    canMutate = probeGate.canMutateFor(app.switchMode),
                    switchProgress = switchProgress,
                    verifiedPulseKey = verifiedPulseKey,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedContentScope = animatedContentScope,
                    onLaunch = { onLaunchApp(app) },
                    onOpenManage = { onOpenAppDetail(app) },
                    onQuickAddAccount = { onQuickAddAccount(app) },
                    onOpenProbe = onOpenProbe,
                    onSwitchAccount = { slot -> onSwitchAccount(app, slot) },
                    onReturnToMain = { onReturnToMain(app) },
                    onOpenAccountActions = { slot -> onOpenAccountActions(app, slot) },
                    modifier = Modifier
                        .padding(horizontal = Spacing.md)
                        .animateItem()
                )
            }
        }
    }
}

@Composable
internal fun AppStoreOpenPill(
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val c = TwinTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radii.pill)
    val bg = if (enabled) {
        c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f)
    } else {
        c.surfaceSecondary.copy(alpha = 0.6f)
    }
    val fg = if (enabled) c.accent else c.labelTertiary

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .pressScale(interaction, targetScale = 0.94f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .height(32.dp)
                .clip(shape)
                .background(bg)
                .padding(horizontal = 15.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.accounts_open),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = fg,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun HomeManagedAppCard(
    app: ManagedAppRecord,
    icon: Bitmap?,
    canMutate: Boolean,
    switchProgress: SwitchProgressUi?,
    verifiedPulseKey: String?,
    sharedTransitionScope: SharedTransitionScope?,
    animatedContentScope: AnimatedContentScope?,
    onLaunch: () -> Unit,
    onOpenManage: () -> Unit,
    onQuickAddAccount: () -> Unit,
    onOpenProbe: () -> Unit,
    onSwitchAccount: (AccountSlot) -> Unit,
    onReturnToMain: () -> Unit,
    onOpenAccountActions: (AccountSlot) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = TwinTheme.colors
    val activeSlot = remember(app.slots, app.activeSlotId) {
        app.slots.firstOrNull { it.id == app.activeSlotId }
    }
    val activeSize = remember(activeSlot?.cachedSizeBytes) {
        SizeCacheStore.formatBytes(activeSlot?.cachedSizeBytes ?: -1L)
    }
    val isOnSecondary = app.activeSlotId != "main"
    val secondaryLabel = stringResource(R.string.accounts_secondary_active)
    val subtitleText = when {
        app.isFrozen && activeSize.isNotBlank() -> "Frozen · $activeSize"
        app.isFrozen -> "Frozen"
        isOnSecondary && activeSize.isNotBlank() -> "$secondaryLabel · $activeSize"
        isOnSecondary -> secondaryLabel
        activeSize.isNotBlank() -> activeSize
        else -> "${app.slots.size} account${if (app.slots.size == 1) "" else "s"}"
    }
    val showStatusDot = app.isFrozen || isOnSecondary
    val statusDotColor = if (app.isFrozen) c.warning else c.success

    GroupedCard(modifier = modifier) {
        // Top row: App icon, full untrimmed title + crisp single-line metadata, compact Open pill, subtle Manage menu
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("app_section_${app.packageName}")
                .padding(start = Spacing.md, end = 4.dp, top = 12.dp, bottom = 4.dp),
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
                bitmap = icon,
                label = app.label,
                size = 44.dp,
                modifier = iconModifier
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (showStatusDot) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(statusDotColor)
                        )
                    }
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            app.isFrozen -> c.warning
                            isOnSecondary -> c.success
                            else -> c.labelSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            AppStoreOpenPill(
                enabled = !app.isFrozen && switchProgress == null,
                onClick = onLaunch,
                testTag = "home_open_${app.packageName}"
            )
            IconButton(
                onClick = onOpenManage,
                modifier = Modifier.testTag("manage_${app.packageName}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreHoriz,
                    contentDescription = stringResource(R.string.cd_manage_app),
                    tint = c.labelSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Bottom strip: sleek proportional one-tap account switcher pills + consistent Add pill
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            contentPadding = PaddingValues(horizontal = Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(app.slots, key = { "${app.packageName}_${it.id}" }) { slot ->
                val isActive = slot.id == app.activeSlotId
                val isSwitchingThis = switchProgress != null &&
                    switchProgress.packageName == app.packageName &&
                    switchProgress.targetSlotId == slot.id
                val isVerifiedPulse = verifiedPulseKey == "${app.packageName}::${slot.id}" && isActive
                AccountSwitcherPill(
                    slot = slot,
                    isActive = isActive,
                    isSwitching = isSwitchingThis,
                    switchStageLabel = if (isSwitchingThis) switchProgress.stage.label else null,
                    showVerifiedPulse = isVerifiedPulse,
                    onTap = { onSwitchAccount(slot) },
                    onLongPress = { onOpenAccountActions(slot) },
                    testTag = "account_row_${app.packageName}_${slot.id}"
                )
            }
            item(key = "add_${app.packageName}") {
                AddAccountPill(
                    enabled = canMutate,
                    onClick = if (canMutate) onQuickAddAccount else onOpenProbe,
                    testTag = "home_add_account_${app.packageName}"
                )
            }
        }

        // Contextual footer: only shown when a secondary account is mounted in bind-mount mode
        if (app.switchMode == SwitchEngineMode.BIND_MOUNT && isOnSecondary) {
            val isReturningThis = switchProgress != null &&
                switchProgress.packageName == app.packageName &&
                switchProgress.targetSlotId == "main"
            val interaction = remember { MutableInteractionSource() }
            HairlineDivider(startIndent = 0.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Spacing.touchMin)
                    .background(c.accentContainer.copy(alpha = if (c.isDark) 0.22f else 0.30f))
                    .clickable(
                        interactionSource = interaction,
                        indication = androidx.compose.material3.ripple(),
                        enabled = switchProgress == null && canMutate,
                        role = Role.Button,
                        onClick = onReturnToMain
                    )
                    .padding(horizontal = Spacing.md, vertical = 10.dp)
                    .testTag("home_return_to_main_${app.packageName}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (isReturningThis) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = c.accent
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(
                        text = stringResource(R.string.accounts_returning_to_main),
                        style = MaterialTheme.typography.labelLarge,
                        color = c.accent
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        tint = c.accent,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_return_to_main),
                        style = MaterialTheme.typography.labelLarge,
                        color = c.accent
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountSwitcherPill(
    slot: AccountSlot,
    isActive: Boolean,
    isSwitching: Boolean,
    switchStageLabel: String?,
    showVerifiedPulse: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    testTag: String
) {
    val c = TwinTheme.colors
    val reduced = rememberReducedMotion()
    val interaction = remember { MutableInteractionSource() }
    val slotColor = Color(AccountColor.fromKey(slot.colorKey).argb)
    val onAccent = MaterialTheme.colorScheme.onPrimary

    val pillBg by animateColorAsState(
        targetValue = when {
            isSwitching -> c.accentContainer
            isActive -> c.accent
            else -> c.surfaceSecondary.copy(alpha = if (c.isDark) 0.80f else 0.90f)
        },
        animationSpec = if (reduced) tween(0) else tween(Motion.FADE_MED_MS),
        label = "pill_bg"
    )
    val pillContent by animateColorAsState(
        targetValue = when {
            isSwitching -> c.onAccentContainer
            isActive -> onAccent
            else -> c.labelPrimary
        },
        animationSpec = if (reduced) tween(0) else tween(Motion.FADE_MED_MS),
        label = "pill_fg"
    )
    val pulseScale by animateFloatAsState(
        targetValue = if (isActive && showVerifiedPulse && !reduced) 1.05f else 1f,
        animationSpec = if (reduced) tween(0) else if (showVerifiedPulse) Motion.emphasisSpring else tween(Motion.FADE_SHORT_MS),
        label = "pill_pulse"
    )

    val shape = RoundedCornerShape(Radii.pill)
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .scale(pulseScale)
            .pressScale(interaction, targetScale = 0.95f)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .height(34.dp)
                .clip(shape)
                .background(pillBg)
                .then(
                    if (isSwitching) {
                        Modifier.border(1.dp, c.accent.copy(alpha = 0.55f), shape)
                    } else Modifier
                )
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when {
                isSwitching -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 2.dp,
                        color = c.accent
                    )
                }
                isActive -> {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = onAccent,
                        modifier = Modifier.size(14.dp)
                    )
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(slotColor)
                    )
                }
            }
            Text(
                text = if (isSwitching && !switchStageLabel.isNullOrBlank()) switchStageLabel else slot.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                color = pillContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AddAccountPill(
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val c = TwinTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radii.pill)
    val bg = if (enabled) {
        c.accent.copy(alpha = if (c.isDark) 0.14f else 0.10f)
    } else {
        c.surfaceSecondary.copy(alpha = if (c.isDark) 0.55f else 0.72f)
    }
    val fg = if (enabled) c.accent else c.labelTertiary

    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .pressScale(interaction, targetScale = 0.95f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .height(34.dp)
                .clip(shape)
                .background(bg)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.accounts_add_slot),
                tint = fg,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.accounts_add_short),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = fg,
                maxLines = 1
            )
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
        targetValue = if (isActive && showVerifiedPulse && !reduced) 1.18f else 1f,
        animationSpec = if (reduced) tween(0) else if (showVerifiedPulse) Motion.emphasisSpring else tween(Motion.FADE_SHORT_MS),
        label = "verified_check_scale"
    )
    val rowBg by animateColorAsState(
        targetValue = when {
            isSwitching -> c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f)
            isActive -> c.accent.copy(alpha = if (c.isDark) 0.11f else 0.08f)
            else -> Color.Transparent
        },
        animationSpec = if (reduced) tween(0) else tween(Motion.FADE_MED_MS),
        label = "slot_row_bg"
    )
    val sizeText = SizeCacheStore.formatBytes(slot.cachedSizeBytes)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .testTag(testTag)
            .background(rowBg)
            .combinedClickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                onClick = onTap,
                onLongClick = onMore
            )
            .padding(start = Spacing.md, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccountAvatar(
            name = slot.name,
            colorKey = slot.colorKey,
            size = 38.dp,
            highlighted = isActive
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = slot.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val metaLine = when {
                isSwitching && !switchStageLabel.isNullOrBlank() -> switchStageLabel
                isActive && sizeText.isNotBlank() -> "Active · $sizeText"
                isActive -> "Active"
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        AnimatedVisibility(visible = isSwitching) {
            CircularProgressIndicator(
                modifier = Modifier
                    .padding(horizontal = Spacing.xs)
                    .size(18.dp),
                strokeWidth = 2.dp,
                color = c.accent
            )
        }
        AnimatedVisibility(visible = !isSwitching && isActive) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = stringResource(R.string.accounts_active),
                tint = c.accent,
                modifier = Modifier
                    .padding(end = 2.dp)
                    .scale(checkScale)
                    .size(20.dp)
            )
        }
        IconButton(onClick = onMore) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(R.string.cd_account_options),
                tint = c.labelSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
