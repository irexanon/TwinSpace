package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.AccountColor
import com.example.ui.theme.Motion
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinHaptics
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.pressScale
import com.example.ui.theme.rememberReducedMotion
import com.example.ui.theme.rememberTwinView

/**
 * Iconic TwinnDroid-inspired expressive hero header with luminous gradient,
 * frosted quick-action pills, and live vault readiness pill.
 */
@Composable
fun TwinHeroHeader(
    appCount: Int,
    accountCount: Int,
    isProtectedReady: Boolean,
    onOpenAppearance: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    applyStatusBarPadding: Boolean = true
) {
    val visuals = TwinTheme.visuals
    val shape = if (visuals.floatingHeader) {
        RoundedCornerShape(Radii.xl)
    } else {
        RoundedCornerShape(bottomStart = Radii.hero, bottomEnd = Radii.hero)
    }

    val outerMod = if (visuals.floatingHeader) {
        modifier
            .then(if (applyStatusBarPadding) Modifier.statusBarsPadding() else Modifier)
            .padding(horizontal = Spacing.md, vertical = Spacing.xs)
    } else {
        modifier
    }

    Box(
        modifier = outerMod
            .fillMaxWidth()
            .clip(shape)
            .background(visuals.headerBrush)
            .drawBehind {
                if (size.width <= 1f || size.height <= 1f) return@drawBehind
                // Soft ambient specular sheen in the upper-right for depth
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.20f), Color.Transparent),
                        center = Offset(size.width * 0.88f, size.height * 0.12f),
                        radius = size.width * 0.55f
                    ),
                    radius = size.width * 0.55f,
                    center = Offset(size.width * 0.88f, size.height * 0.12f)
                )
            }
            .then(
                if (visuals.cardOutlines) {
                    Modifier.border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.18f),
                        shape = shape
                    )
                } else Modifier
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!visuals.floatingHeader && applyStatusBarPadding) Modifier.statusBarsPadding() else Modifier)
                .padding(
                    start = Spacing.lg,
                    end = Spacing.sm,
                    top = Spacing.md,
                    bottom = if (visuals.floatingHeader) Spacing.md else Spacing.lg
                )
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Brand emblem pill
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                        .border(1.dp, Color.White.copy(alpha = 0.26f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Layers,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(Modifier.width(Spacing.sm))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val summaryText = if (appCount == 0) {
                        "One account per app runs at a time"
                    } else {
                        "$appCount app${if (appCount == 1) "" else "s"} · $accountCount account${if (accountCount == 1) "" else "s"}"
                    }
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.84f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Frosted Appearance quick action (48dp touch target)
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                ) {
                    IconButton(
                        onClick = onOpenAppearance,
                        modifier = Modifier.testTag("home_appearance_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = "Appearance",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                Spacer(Modifier.width(Spacing.xxs))

                // Frosted Settings quick action (48dp touch target)
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                ) {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("home_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.nav_settings),
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(Spacing.sm))

            // Compact expressive status pill inside hero header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                Surface(
                    shape = RoundedCornerShape(Radii.pill),
                    color = Color.Black.copy(alpha = 0.22f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = if (isProtectedReady) Color(0xFF69F0AE) else Color(0xFFFFD54F),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isProtectedReady) "Verified atomic vault" else "Device check required",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

data class ExpressiveNavTab(
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

/**
 * TwinnDroid × M3 Expressive expanding pill bottom navigation bar.
 * Selected pill smoothly widens with spring physics and reveals its label.
 * Always respects system navigation bar insets (`navigationBarsPadding`).
 */
@Composable
fun ExpressivePillNavBar(
    tabs: List<ExpressiveNavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val reduced = rememberReducedMotion()
    val view = rememberTwinView()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEachIndexed { idx, tab ->
            val selected = idx == selectedIndex
            val weight by animateFloatAsState(
                targetValue = if (selected) 2.15f else 1f,
                animationSpec = if (reduced) tween(0) else Motion.expressiveSpatial,
                label = "pill_tab_weight"
            )
            val bg by animateColorAsState(
                targetValue = if (selected) {
                    c.accentContainer
                } else {
                    c.surface.copy(alpha = if (visuals.glassCards) 0.78f else 0.96f)
                },
                animationSpec = tween(Motion.FADE_MED_MS),
                label = "pill_tab_bg"
            )
            val fg by animateColorAsState(
                targetValue = if (selected) c.onAccentContainer else c.labelSecondary,
                animationSpec = tween(Motion.FADE_MED_MS),
                label = "pill_tab_fg"
            )
            val borderColor by animateColorAsState(
                targetValue = if (selected) {
                    c.accent.copy(alpha = 0.65f)
                } else {
                    c.separator.copy(alpha = if (visuals.cardOutlines) 0.55f else 0.15f)
                },
                animationSpec = tween(Motion.FADE_MED_MS),
                label = "pill_tab_border"
            )
            val iconScale by animateFloatAsState(
                targetValue = if (selected && !reduced) 1.12f else 1f,
                animationSpec = if (reduced) tween(0) else Motion.expressiveSpatial,
                label = "pill_icon_scale"
            )
            val interaction = remember { MutableInteractionSource() }

            Box(
                modifier = Modifier
                    .weight(weight)
                    .height(56.dp)
                    .testTag(tab.testTag)
                    .pressScale(interaction, targetScale = 0.96f)
                    .clip(RoundedCornerShape(Radii.pill))
                    .background(bg)
                    .border(1.dp, borderColor, RoundedCornerShape(Radii.pill))
                    .clickable(
                        interactionSource = interaction,
                        indication = androidx.compose.material3.ripple(),
                        role = Role.Tab,
                        onClick = {
                            if (!selected) TwinHaptics.light(view)
                            onSelect(idx)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = Spacing.sm)
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = fg,
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                            }
                    )
                    AnimatedVisibility(
                        visible = selected,
                        enter = fadeIn(tween(Motion.FADE_SHORT_MS)) + expandHorizontally(),
                        exit = fadeOut(tween(Motion.FADE_SHORT_MS)) + shrinkHorizontally()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = fg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Material 3 Expressive (`m3e-canvas`) Connected Button Group:
 * Outer corners are full pills (`24.dp`), inner corners snap cleanly at `8.dp`,
 * and the selected item morphs smoothly into a full pill (`24.dp`) with spring physics.
 */
@Composable
fun <T> ConnectedButtonGroup(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String? = null
) {
    val c = TwinTheme.colors
    val reduced = rememberReducedMotion()
    val view = rememberTwinView()

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { idx, item ->
            val isSelected = item == selected
            val isFirst = idx == 0
            val isLast = idx == options.lastIndex

            val targetStart = if (isFirst || isSelected) 24.dp else 8.dp
            val targetEnd = if (isLast || isSelected) 24.dp else 8.dp

            val startRadius by animateDpAsState(
                targetValue = targetStart,
                animationSpec = if (reduced) tween(0) else Motion.expressiveDp,
                label = "cbg_start_$idx"
            )
            val endRadius by animateDpAsState(
                targetValue = targetEnd,
                animationSpec = if (reduced) tween(0) else Motion.expressiveDp,
                label = "cbg_end_$idx"
            )
            val bg by animateColorAsState(
                targetValue = if (isSelected) c.accentContainer else c.surfaceSecondary.copy(alpha = 0.72f),
                animationSpec = tween(Motion.FADE_SHORT_MS),
                label = "cbg_bg_$idx"
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) c.onAccentContainer else c.labelSecondary,
                animationSpec = tween(Motion.FADE_SHORT_MS),
                label = "cbg_fg_$idx"
            )

            val shape = RoundedCornerShape(
                topStart = startRadius,
                bottomStart = startRadius,
                topEnd = endRadius,
                bottomEnd = endRadius
            )
            val interaction = remember { MutableInteractionSource() }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Spacing.touchMin)
                    .then(
                        if (testTagPrefix != null) Modifier.testTag("${testTagPrefix}_${labelOf(item).lowercase()}")
                        else Modifier
                    )
                    .pressScale(interaction, targetScale = 0.96f)
                    .clip(shape)
                    .background(bg)
                    .then(
                        if (isSelected) Modifier.border(1.dp, c.accent.copy(alpha = 0.55f), shape)
                        else Modifier
                    )
                    .clickable(
                        interactionSource = interaction,
                        indication = androidx.compose.material3.ripple(),
                        role = Role.RadioButton,
                        onClick = {
                            if (!isSelected) TwinHaptics.light(view)
                            onSelect(item)
                        }
                    )
                    .padding(horizontal = Spacing.xs),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = labelOf(item),
                    style = MaterialTheme.typography.labelLarge,
                    color = fg,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = TwinTheme.colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}

/**
 * Translucent glassmorphic M3 Expressive card with optional luminous outline
 * so the animated canvas softly breathes behind content.
 */
@Composable
fun GroupedCard(
    modifier: Modifier = Modifier,
    containerColor: Color = TwinTheme.colors.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val alpha = when {
        !visuals.glassCards -> 1f
        c.isDark -> 0.78f
        else -> 0.88f
    }
    val borderStroke = if (visuals.cardOutlines) {
        BorderStroke(1.dp, c.separator.copy(alpha = if (c.isDark) 0.52f else 0.45f))
    } else null

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radii.lg),
        color = containerColor.copy(alpha = alpha),
        border = borderStroke,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
fun HairlineDivider(startIndent: Dp = Spacing.md) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent, end = Spacing.md),
        thickness = Spacing.hairline,
        color = TwinTheme.colors.separator.copy(alpha = 0.42f)
    )
}

@Composable
fun GroupedRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    titleColor: Color = TwinTheme.colors.labelPrimary,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    showChevron: Boolean = false,
    onClick: (() -> Unit)? = null,
    testTag: String? = null
) {
    val view = rememberTwinView()
    val interaction = remember { MutableInteractionSource() }
    val clickMod = if (onClick != null) {
        Modifier
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                role = Role.Button,
                onClick = {
                    TwinHaptics.light(view)
                    onClick()
                }
            )
    } else Modifier

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Spacing.touchMin + 8.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .then(clickMod)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(Spacing.sm))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TwinTheme.colors.labelSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(Spacing.xs))
            trailing()
        }
        if (showChevron) {
            Spacer(Modifier.width(Spacing.xxs))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = TwinTheme.colors.labelTertiary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

enum class BannerTone { INFO, SUCCESS, WARNING, DANGER }

@Composable
fun StatusBanner(
    title: String,
    body: String,
    tone: BannerTone,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    testTag: String? = null
) {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val (bg, fg, icon) = when (tone) {
        BannerTone.INFO -> Triple(c.accentContainer, c.accent, Icons.Rounded.Info)
        BannerTone.SUCCESS -> Triple(c.successContainer, c.success, Icons.Rounded.CheckCircle)
        BannerTone.WARNING -> Triple(c.warningContainer, c.warning, Icons.Rounded.WarningAmber)
        BannerTone.DANGER -> Triple(c.dangerContainer, c.danger, Icons.Rounded.ErrorOutline)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        shape = RoundedCornerShape(Radii.lg),
        color = bg.copy(alpha = if (visuals.glassCards) 0.86f else 1f),
        border = BorderStroke(1.dp, fg.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.padding(Spacing.md),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(fg.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(Spacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.labelPrimary
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary
                )
                if (actionLabel != null && onAction != null) {
                    Spacer(Modifier.height(Spacing.xs))
                    FilledTonalButton(
                        onClick = onAction,
                        shape = RoundedCornerShape(Radii.pill),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = fg.copy(alpha = 0.18f),
                            contentColor = fg
                        ),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(actionLabel, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun AccountAvatar(
    name: String,
    colorKey: String,
    size: Dp = 40.dp,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier
) {
    val bgColor = Color(AccountColor.fromKey(colorKey).argb)
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "A"
    Box(
        modifier = modifier
            .size(size)
            .then(
                if (highlighted) {
                    Modifier
                        .border(2.dp, bgColor.copy(alpha = 0.6f), CircleShape)
                        .padding(3.dp)
                } else Modifier
            )
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    listOf(bgColor, bgColor.copy(alpha = 0.78f))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun AppIconView(
    bitmap: Bitmap?,
    label: String,
    size: Dp = 42.dp,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.cd_app_icon),
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(TwinTheme.colors.accentContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                style = MaterialTheme.typography.titleMedium,
                color = TwinTheme.colors.onAccentContainer
            )
        }
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    testTag: String? = null
) {
    val c = TwinTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val container = if (destructive) c.danger else c.accent
    val contentCol = if (destructive) Color.White else MaterialTheme.colorScheme.onPrimary
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(Radii.pill),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = contentCol,
            disabledContainerColor = c.surfaceSecondary,
            disabledContentColor = c.labelTertiary
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .pressScale(interaction, targetScale = 0.98f)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun EmptyStateView(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.xl, vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(RoundedCornerShape(30.dp))
                .background(visuals.headerBrush)
                .border(1.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(30.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(44.dp)
            )
        }
        Spacer(Modifier.height(Spacing.lg))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = c.labelPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(Spacing.xs))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Spacing.lg))
            PrimaryButton(
                text = actionLabel,
                onClick = onAction,
                modifier = Modifier.width(230.dp),
                testTag = "empty_state_cta"
            )
        }
    }
}

@Composable
fun SkeletonRow(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(TwinTheme.colors.surfaceSecondary)
        )
        Spacer(Modifier.width(Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(Radii.pill))
                    .background(TwinTheme.colors.surfaceSecondary)
            )
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.28f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(Radii.pill))
                    .background(TwinTheme.colors.surfaceSecondary.copy(alpha = 0.65f))
            )
        }
    }
}

@Composable
fun LargeScreenTitle(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.xxs, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.displayLarge,
                color = TwinTheme.colors.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            AnimatedVisibility(visible = !subtitle.isNullOrBlank(), enter = fadeIn(), exit = fadeOut()) {
                Text(
                    text = subtitle.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = TwinTheme.colors.labelSecondary,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        trailing?.invoke()
    }
}
