package com.example.ui.screens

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
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.ProbeGateState
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.PrimaryButton
import com.example.ui.theme.AnimatedBackdrop
import com.example.ui.theme.Motion
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.rememberReducedMotion

/**
 * Guided 4-step expressive onboarding over the live animated backdrop:
 * 1. Root access
 * 2. Compatibility check
 * 3. Honest limits in plain words
 * 4. Add first app
 */
@Composable
fun OnboardingScreen(
    rootGranted: Boolean,
    probeGate: ProbeGateState,
    onRequestRoot: () -> Unit,
    onOpenProbe: () -> Unit,
    onFinish: (goToAddApp: Boolean) -> Unit
) {
    var step by remember { mutableIntStateOf(0) }
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val reduced = rememberReducedMotion()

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
                // Spring-animated expressive step pill indicators
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    repeat(4) { i ->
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

                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        if (reduced) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            (fadeIn(tween(Motion.FADE_MED_MS)) + slideInHorizontally { it / 8 }) togetherWith
                                (fadeOut(tween(Motion.FADE_SHORT_MS)) + slideOutHorizontally { -it / 8 })
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    label = "onboarding_step"
                ) { current ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = Spacing.xl),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val icon: ImageVector = when (current) {
                            0 -> Icons.Rounded.Security
                            1 -> Icons.Rounded.VerifiedUser
                            2 -> Icons.Rounded.Info
                            else -> Icons.Rounded.Apps
                        }
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .background(visuals.headerBrush)
                                .border(1.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(28.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(42.dp)
                            )
                        }
                        Spacer(Modifier.height(Spacing.lg))

                        when (current) {
                            0 -> {
                                Text(
                                    text = stringResource(R.string.onboard_root_title),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = c.labelPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(Spacing.xs))
                                Text(
                                    text = stringResource(R.string.onboard_root_body),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = c.labelSecondary,
                                    textAlign = TextAlign.Center
                                )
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
                            1 -> {
                                Text(
                                    text = stringResource(R.string.onboard_probe_title),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = c.labelPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(Spacing.xs))
                                Text(
                                    text = stringResource(R.string.onboard_probe_body),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = c.labelSecondary,
                                    textAlign = TextAlign.Center
                                )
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
                            2 -> {
                                Text(
                                    text = stringResource(R.string.onboard_limits_title),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = c.labelPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(Spacing.md))
                                GroupedCard {
                                    GroupedRow(
                                        title = "One account at a time",
                                        subtitle = stringResource(R.string.limit_one_active),
                                        maxSubtitleLines = 8
                                    )
                                    HairlineDivider()
                                    GroupedRow(
                                        title = "Shared device identity",
                                        subtitle = stringResource(R.string.limit_device_ids),
                                        maxSubtitleLines = 8
                                    )
                                    HairlineDivider()
                                    GroupedRow(
                                        title = "Ban and logout risk",
                                        subtitle = stringResource(R.string.limit_ban_logout),
                                        titleColor = c.warning,
                                        maxSubtitleLines = 8
                                    )
                                    HairlineDivider()
                                    GroupedRow(
                                        title = "Hardware-bound logins",
                                        subtitle = stringResource(R.string.limit_keystore),
                                        maxSubtitleLines = 8
                                    )
                                    HairlineDivider()
                                    GroupedRow(
                                        title = "System accounts",
                                        subtitle = stringResource(R.string.limit_account_manager),
                                        maxSubtitleLines = 8
                                    )
                                    HairlineDivider()
                                    GroupedRow(
                                        title = "Keep HollowSpace installed",
                                        subtitle = stringResource(R.string.limit_keep_twinspace),
                                        maxSubtitleLines = 8
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = stringResource(R.string.onboard_done_title),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = c.labelPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(Spacing.xs))
                                Text(
                                    text = stringResource(R.string.onboard_done_body),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = c.labelSecondary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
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
                            TextButton(
                                onClick = { step = 2 },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = Spacing.touchMin)
                            ) {
                                Text(
                                    if (probeGate.canMutateAccounts) "Next" else stringResource(R.string.onboard_skip_for_now),
                                    color = c.labelSecondary
                                )
                            }
                        }
                        2 -> {
                            PrimaryButton(
                                text = stringResource(R.string.onboard_limits_btn),
                                onClick = { step = 3 },
                                testTag = "onboard_limits_continue"
                            )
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
