package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.ProbeGateState
import com.example.ui.components.HairlineDivider
import com.example.ui.components.PrimaryButton
import com.example.ui.theme.AnimatedBackdrop
import com.example.ui.theme.Motion
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.rememberReducedMotion

/**
 * Guided 3-step onboarding over the live animated backdrop:
 * 1. Root access
 * 2. Compatibility check
 * 3. Good to know (clear risks & safety checklist) with Get started action
 */
@Composable
fun OnboardingScreen(
    rootGranted: Boolean,
    probeGate: ProbeGateState,
    onRequestRoot: () -> Unit,
    onOpenProbe: () -> Unit,
    onFinish: (goToAddApp: Boolean) -> Unit
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val reduced = rememberReducedMotion()

    BackHandler(enabled = step > 0) {
        step -= 1
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedBackdrop(style = visuals.backdropStyle)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = Spacing.maxContentWidth)
                    .fillMaxSize()
                    .padding(horizontal = Spacing.md, vertical = Spacing.lg),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top step indicator bar with optional Back button on Steps 2 & 3
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Spacing.touchMin),
                    contentAlignment = Alignment.Center
                ) {
                    if (step > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .clip(CircleShape)
                                .background(c.surface.copy(alpha = if (visuals.glassCards) 0.78f else 0.92f))
                        ) {
                            IconButton(
                                onClick = { step -= 1 },
                                modifier = Modifier.testTag("onboard_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = stringResource(R.string.cd_back),
                                    tint = c.labelPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        repeat(3) { i ->
                            val width by animateDpAsState(
                                targetValue = if (i == step) 32.dp else 8.dp,
                                animationSpec = if (reduced) tween(0) else Motion.expressiveDp,
                                label = "onboard_dot_$i"
                            )
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .height(8.dp)
                                    .width(width)
                                    .clip(CircleShape)
                                    .background(if (i <= step) c.accent else c.separator.copy(alpha = 0.55f))
                            )
                        }
                    }
                }

                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        if (reduced) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            val dir = if (targetState >= initialState) 1 else -1
                            (fadeIn(tween(Motion.FADE_MED_MS)) + slideInHorizontally { dir * (it / 8) }) togetherWith
                                (fadeOut(tween(Motion.FADE_SHORT_MS)) + slideOutHorizontally { -dir * (it / 8) })
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    label = "onboarding_step"
                ) { current ->
                    when (current) {
                        0 -> OnboardingHeroStep(
                            icon = Icons.Rounded.Security,
                            title = stringResource(R.string.onboard_root_title),
                            body = stringResource(R.string.onboard_root_body)
                        ) {
                            if (rootGranted) {
                                Spacer(Modifier.height(Spacing.md))
                                Surface(
                                    shape = RoundedCornerShape(Radii.pill),
                                    color = c.successContainer,
                                    border = BorderStroke(1.dp, c.success.copy(alpha = 0.35f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.CheckCircle, null, tint = c.success, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(Spacing.xs))
                                        Text("Root access granted", color = c.success, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }

                        1 -> OnboardingHeroStep(
                            icon = Icons.Rounded.VerifiedUser,
                            title = stringResource(R.string.onboard_probe_title),
                            body = stringResource(R.string.onboard_probe_body)
                        ) {
                            Spacer(Modifier.height(Spacing.md))
                            val statusText = when {
                                probeGate.canMutateAccounts -> "Compatibility check passed"
                                probeGate.cePassed && probeGate.dePassed -> "Reboot persistence check still required"
                                else -> "Not run yet — switching stays safely locked until it passes"
                            }
                            Surface(
                                shape = RoundedCornerShape(Radii.pill),
                                color = if (probeGate.canMutateAccounts) c.successContainer else c.warningContainer
                            ) {
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (probeGate.canMutateAccounts) c.success else c.warning,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                        }

                        else -> GoodToKnowStep()
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    when (step) {
                        0 -> {
                            PrimaryButton(
                                text = if (rootGranted) "Continue" else stringResource(R.string.onboard_root_btn),
                                onClick = { if (rootGranted) step = 1 else onRequestRoot() },
                                testTag = "onboard_root_button"
                            )
                            if (!rootGranted) {
                                TextButton(
                                    onClick = { step = 1 },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = Spacing.touchMin)
                                ) {
                                    Text(stringResource(R.string.onboard_skip_for_now), color = c.labelSecondary)
                                }
                            }
                        }

                        1 -> {
                            PrimaryButton(
                                text = if (probeGate.canMutateAccounts) "Continue" else stringResource(R.string.onboard_probe_btn),
                                onClick = { if (probeGate.canMutateAccounts) step = 2 else onOpenProbe() },
                                testTag = "onboard_probe_button"
                            )
                            if (!probeGate.canMutateAccounts) {
                                TextButton(
                                    onClick = { step = 2 },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = Spacing.touchMin)
                                ) {
                                    Text(
                                        stringResource(R.string.onboard_skip_for_now),
                                        color = c.labelSecondary
                                    )
                                }
                            }
                        }

                        else -> {
                            PrimaryButton(
                                text = stringResource(R.string.onboard_done_btn),
                                onClick = { onFinish(true) },
                                testTag = "onboard_finish_add_app"
                            )
                            TextButton(
                                onClick = { onFinish(false) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = Spacing.touchMin)
                                    .testTag("onboard_finish_accounts")
                            ) {
                                Text("Go to Accounts", color = c.labelSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingHeroStep(
    icon: ImageVector,
    title: String,
    body: String,
    extra: @Composable () -> Unit = {}
) {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(visuals.headerBrush)
                .border(1.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(40.dp)
            )
        }
        Spacer(Modifier.height(Spacing.lg))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = c.labelPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(Spacing.xs))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyLarge,
            color = c.labelSecondary,
            textAlign = TextAlign.Center
        )
        extra()
    }
}

@Composable
private fun GoodToKnowStep() {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val cardAlpha = when {
        !visuals.glassCards -> 1f
        c.isDark -> 0.84f
        else -> 0.92f
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        // Compact, sharp header so risks & guidance are visible immediately without scrolling
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(visuals.headerBrush)
                    .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.width(Spacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.onboard_limits_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = c.labelPrimary
                )
                Text(
                    text = stringResource(R.string.onboard_limits_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary
                )
            }
        }

        // Section 1: Clear Risks (amber warning tint)
        GuideSectionCard(
            badgeLabel = stringResource(R.string.onboard_section_risks),
            badgeIcon = Icons.Rounded.WarningAmber,
            toneColor = c.warning,
            toneContainer = c.warningContainer,
            surfaceColor = c.surface.copy(alpha = cardAlpha)
        ) {
            GuideItemRow(
                icon = Icons.Rounded.WarningAmber,
                iconTint = c.warning,
                iconBg = c.warningContainer,
                title = stringResource(R.string.onboard_risk_ban_title),
                body = stringResource(R.string.onboard_risk_ban_body)
            )
            HairlineDivider(startIndent = 64.dp)
            GuideItemRow(
                icon = Icons.Rounded.Smartphone,
                iconTint = c.warning,
                iconBg = c.warningContainer,
                title = stringResource(R.string.onboard_risk_device_title),
                body = stringResource(R.string.onboard_risk_device_body)
            )
            HairlineDivider(startIndent = 64.dp)
            GuideItemRow(
                icon = Icons.Rounded.Key,
                iconTint = c.warning,
                iconBg = c.warningContainer,
                title = stringResource(R.string.onboard_risk_keystore_title),
                body = stringResource(R.string.onboard_risk_keystore_body)
            )
        }

        // Section 2: Safe Practices & How It Works (emerald success tint)
        GuideSectionCard(
            badgeLabel = stringResource(R.string.onboard_section_do),
            badgeIcon = Icons.Rounded.CheckCircle,
            toneColor = c.success,
            toneContainer = c.successContainer,
            surfaceColor = c.surface.copy(alpha = cardAlpha)
        ) {
            GuideItemRow(
                icon = Icons.Rounded.CheckCircle,
                iconTint = c.success,
                iconBg = c.successContainer,
                title = stringResource(R.string.onboard_do_main_title),
                body = stringResource(R.string.onboard_do_main_body)
            )
            HairlineDivider(startIndent = 64.dp)
            GuideItemRow(
                icon = Icons.Rounded.Layers,
                iconTint = c.accent,
                iconBg = c.accentContainer,
                title = stringResource(R.string.onboard_do_active_title),
                body = stringResource(R.string.onboard_do_active_body)
            )
            HairlineDivider(startIndent = 64.dp)
            GuideItemRow(
                icon = Icons.Rounded.Shield,
                iconTint = c.success,
                iconBg = c.successContainer,
                title = stringResource(R.string.onboard_do_keep_title),
                body = stringResource(R.string.onboard_do_keep_body)
            )
        }
    }
}

@Composable
private fun GuideSectionCard(
    badgeLabel: String,
    badgeIcon: ImageVector,
    toneColor: Color,
    toneContainer: Color,
    surfaceColor: Color,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radii.lg),
        color = surfaceColor,
        border = BorderStroke(1.dp, toneColor.copy(alpha = 0.28f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Color-coded header strip so risk vs guidance stands out immediately
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(toneContainer.copy(alpha = 0.72f))
                    .padding(horizontal = Spacing.md, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = badgeIcon,
                    contentDescription = null,
                    tint = toneColor,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = toneColor
                )
            }
            content()
        }
    }
}

@Composable
private fun GuideItemRow(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    body: String
) {
    val c = TwinTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(Modifier.width(Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary
            )
        }
    }
}
