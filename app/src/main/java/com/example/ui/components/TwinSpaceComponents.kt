package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.AccountColor
import com.example.ui.theme.DarkSuccess
import com.example.ui.theme.DarkWarning
import com.example.ui.theme.LightDanger
import com.example.ui.theme.Motion
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.pressScale
import com.example.ui.theme.rememberReducedMotion

/**
 * Compact hero header banner modeled after TwinnDroid's HomeHeader.
 */
@Composable
fun TwinHeroHeader(
    appCount: Int,
    accountCount: Int,
    isProtectedReady: Boolean = true,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    applyStatusBarPadding: Boolean = true,
    showActions: Boolean = true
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
            .then(
                if (visuals.cardOutlines) {
                    Modifier.border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.16f),
                        shape = shape
                    )
                } else Modifier
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!visuals.floatingHeader && applyStatusBarPadding) Modifier.statusBarsPadding() else Modifier)
                .padding(
                    start = Spacing.md,
                    end = Spacing.sm,
                    top = 10.dp,
                    bottom = if (visuals.floatingHeader) 12.dp else 16.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground_art),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(13.dp))
            )

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                val summaryText = if (appCount == 0) {
                    "One account active at a time"
                } else {
                    "$appCount app${if (appCount == 1) "" else "s"} · $accountCount account${if (accountCount == 1) "" else "s"}"
                }
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (showActions) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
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
        }
    }
}

/**
 * Connected segmented button group with 48dp minimum touch targets and TalkBack selection semantics.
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
                animationSpec = if (reduced) tween(0) else tween(Motion.FADE_SHORT_MS),
                label = "cbg_bg_$idx"
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) c.onAccentContainer else c.labelSecondary,
                animationSpec = if (reduced) tween(0) else tween(Motion.FADE_SHORT_MS),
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
                    .semantics { this.selected = isSelected }
                    .clickable(
                        interactionSource = interaction,
                        indication = androidx.compose.material3.ripple(),
                        role = Role.RadioButton,
                        onClick = { onSelect(item) }
                    )
                    .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = labelOf(item),
                    style = MaterialTheme.typography.labelLarge,
                    color = fg,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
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
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}

/**
 * Grouped surface card. Opaque by default; translucent only when user enables Glass Cards.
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
        c.isDark -> 0.80f
        else -> 0.90f
    }
    val borderStroke = if (visuals.cardOutlines) {
        BorderStroke(1.dp, c.separator.copy(alpha = if (c.isDark) 0.52f else 0.55f))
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
        color = TwinTheme.colors.separator.copy(alpha = 0.45f)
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
    maxSubtitleLines: Int = 5,
    onClick: (() -> Unit)? = null,
    testTag: String? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val clickMod = if (onClick != null) {
        Modifier
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                role = Role.Button,
                onClick = onClick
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
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TwinTheme.colors.labelSecondary,
                    maxLines = maxSubtitleLines,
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

/**
 * Accessible switch row where the entire row acts as a single merged TalkBack toggle target.
 */
@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    testTag: String? = null
) {
    val c = TwinTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Spacing.touchMin + 8.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) c.labelPrimary else c.labelTertiary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(Spacing.sm))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled
        )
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

    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radii.lg)
    val clickMod = if (onAction != null) {
        Modifier
            .pressScale(interaction, targetScale = 0.985f)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                role = Role.Button,
                onClick = onAction
            )
    } else Modifier

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        shape = shape,
        color = bg.copy(alpha = if (visuals.glassCards) 0.86f else 1f),
        border = BorderStroke(1.dp, fg.copy(alpha = if (c.isDark) 0.24f else 0.28f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .then(clickMod)
                .padding(horizontal = Spacing.sm, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(fg.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (body.isNotBlank()) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.width(Spacing.xs))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radii.pill))
                        .background(fg.copy(alpha = if (c.isDark) 0.20f else 0.15f))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = fg,
                        maxLines = 1
                    )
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
                    listOf(bgColor, bgColor.copy(alpha = 0.82f))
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
    val container = if (destructive) LightDanger else c.accent
    val contentCol = if (destructive) Color.White else MaterialTheme.colorScheme.onPrimary
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(Radii.pill),
        contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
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
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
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
                .size(84.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(visuals.headerBrush)
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(26.dp)),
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
                modifier = Modifier.widthIn(min = 200.dp, max = 320.dp),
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

/**
 * Unified top navigation bar for all sub-screens.
 * Circular 48dp back target, crisp bold title, optional subtitle, and optional trailing actions.
 */
@Composable
fun HollowTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    backTestTag: String? = null,
    applyStatusBarPadding: Boolean = false,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyStatusBarPadding) Modifier.statusBarsPadding() else Modifier)
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = c.surface.copy(alpha = if (visuals.glassCards) 0.80f else 0.92f),
            border = BorderStroke(1.dp, c.separator.copy(alpha = if (visuals.cardOutlines) 0.45f else 0.30f))
        ) {
            IconButton(
                onClick = onBack,
                modifier = if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = c.accent,
                    modifier = Modifier.size(21.dp)
                )
            }
        }
        Spacer(Modifier.width(Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(Spacing.xs))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
                content = trailing
            )
        }
    }
}

/**
 * Shared iOS-inspired pill search bar used on Home and Add App screens.
 */
@Composable
fun PillSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    inputTestTag: String? = null,
    clearTestTag: String? = null
) {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Spacing.touchMin),
        shape = RoundedCornerShape(Radii.pill),
        color = c.surface.copy(alpha = if (visuals.glassCards) 0.84f else 1f),
        border = if (visuals.cardOutlines) BorderStroke(1.dp, c.separator.copy(alpha = 0.48f)) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.md, end = Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = c.labelTertiary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(Spacing.xs))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.labelTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.labelPrimary),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (inputTestTag != null) Modifier.testTag(inputTestTag) else Modifier)
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = if (clearTestTag != null) Modifier.testTag(clearTestTag) else Modifier
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_clear_search),
                        tint = c.labelSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

