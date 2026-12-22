package com.example.ui.components

import android.graphics.drawable.Drawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.example.R
import com.example.root.RootEnvironment
import com.example.ui.theme.HeaderStyle
import com.example.ui.theme.LocalRootSpaceExtras
import com.example.ui.theme.LocalSemanticColors

/** Translucent glass/tonal expressive card (24.dp squircle, zero muddy drop shadows). */
@Composable
fun TwinnCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable ColumnScope.() -> Unit
) {
    val extras = LocalRootSpaceExtras.current
    Card(
        modifier = modifier,
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = if (extras.glassCards) container.copy(alpha = 0.78f) else container
        ),
        border = if (extras.outlines) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        } else null,
        content = content
    )
}

/** M3 Expressive / iOS grouped-list segment shape (large outer radius, tight inner radius, 2.dp gap). */
fun segmentedShape(index: Int, count: Int): RoundedCornerShape {
    val outer = 20.dp
    val inner = 6.dp
    return when {
        count <= 1 -> RoundedCornerShape(outer)
        index == 0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}

@Composable
fun SegmentedItemCard(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit
) {
    val extras = LocalRootSpaceExtras.current
    val shape = segmentedShape(index, count)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = if (extras.glassCards) container.copy(alpha = 0.78f) else container,
        border = if (extras.outlines) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        } else null,
        content = content
    )
}

val TightButtonPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ButtonRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp),
    content: @Composable FlowRowScope.() -> Unit
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = horizontalArrangement,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
fun OneLine(text: String) {
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun IconBubble(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(22.dp))
    }
}

/** Custom geometric dual-layer emblem for TwinSpace. */
@Composable
fun TwinSpaceEmblem(
    size: Dp = 48.dp,
    tint: Color = Color.White,
    accent: Color = MaterialTheme.colorScheme.secondary,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val r = CornerRadius(w * 0.26f, w * 0.26f)
        // Twin isolated layer (offset back-right)
        drawRoundRect(
            color = accent.copy(alpha = 0.88f),
            topLeft = Offset(w * 0.30f, h * 0.14f),
            size = Size(w * 0.56f, h * 0.56f),
            cornerRadius = r
        )
        // Primary container layer (front-left)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.14f, h * 0.30f),
            size = Size(w * 0.56f, h * 0.56f),
            cornerRadius = r
        )
        // Precision kernel indicator dot
        drawCircle(
            color = accent,
            radius = w * 0.09f,
            center = Offset(w * 0.42f, h * 0.58f)
        )
    }
}

/**
 * TwinSpace signature hero header card (TwinnDroid gradient/glass style + iOS typography polish).
 */
@Composable
fun HomeHeader(
    appCount: Int,
    containerCount: Int,
    environment: RootEnvironment,
    onAppearance: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extras = LocalRootSpaceExtras.current
    val scheme = MaterialTheme.colorScheme
    val semantic = LocalSemanticColors.current
    val onGradient = extras.headerStyle == HeaderStyle.GRADIENT
    val contentColor = if (onGradient) Color.White else scheme.onSurface
    val shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                when (extras.headerStyle) {
                    HeaderStyle.GRADIENT -> Modifier.background(extras.headerBrush)
                    HeaderStyle.GLASS -> Modifier.background(scheme.surfaceContainer.copy(alpha = 0.72f))
                    HeaderStyle.SOLID -> Modifier.background(scheme.surfaceContainer)
                }
            )
            .then(
                if (extras.outlines && !onGradient) {
                    Modifier.border(1.dp, scheme.outlineVariant.copy(alpha = 0.65f), shape)
                } else Modifier
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 20.dp, end = 10.dp, top = 14.dp, bottom = 22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (onGradient) Color.White.copy(alpha = 0.15f)
                        else scheme.primaryContainer
                    ),
                contentAlignment = Alignment.Center
            ) {
                TwinSpaceEmblem(
                    size = 34.dp,
                    tint = if (onGradient) Color.White else scheme.onPrimaryContainer,
                    accent = if (onGradient) semantic.liveGlow else scheme.primary
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = contentColor,
                    maxLines = 1
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val dotColor = when {
                        environment.isChecking -> semantic.info
                        environment.isRootGranted -> semantic.liveGlow
                        else -> semantic.warning
                    }
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    val summary = when {
                        environment.isChecking -> "Checking root…"
                        !environment.isRootGranted -> "Root access needed"
                        appCount == 0 -> "${environment.provider.displayName} · Zero-profile vault ready"
                        else -> "$appCount ${if (appCount == 1) "app" else "apps"} · $containerCount ${if (containerCount == 1) "container" else "containers"}"
                    }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.84f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onAppearance,
                modifier = Modifier.testTag("open_appearance_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Palette,
                    contentDescription = "Appearance",
                    tint = contentColor
                )
            }
            IconButton(
                onClick = onSettings,
                modifier = Modifier.testTag("open_settings_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = stringResource(R.string.nav_settings),
                    tint = contentColor
                )
            }
        }
    }
}

data class PillTabItem(
    val label: String,
    val icon: ImageVector,
    val tag: String
)

/**
 * Spring-animated 3-tab floating PillTabBar inspired by TwinnDroid + iOS capsule dock.
 */
@Composable
fun PillTabBar(
    tabs: List<PillTabItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val extras = LocalRootSpaceExtras.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEachIndexed { index, tab ->
            val isSel = index == selected
            val weight by animateFloatAsState(
                targetValue = if (isSel) 2.0f else 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "tabWeight"
            )
            val bg by animateColorAsState(
                targetValue = if (isSel) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer.copy(
                        alpha = if (extras.glassCards) 0.80f else 1f
                    )
                },
                label = "tabBg"
            )
            val fg by animateColorAsState(
                targetValue = if (isSel) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                label = "tabFg"
            )
            val iconScale by animateFloatAsState(
                targetValue = if (isSel) 1.08f else 1f,
                label = "tabIconScale"
            )
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(weight)
                    .height(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(bg)
                    .then(
                        if (extras.outlines || isSel) {
                            Modifier.border(
                                width = 1.dp,
                                color = if (isSel) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                },
                                shape = RoundedCornerShape(28.dp)
                            )
                        } else Modifier
                    )
                    .clickable(interactionSource = interaction, indication = ripple()) {
                        onSelect(index)
                    }
                    .testTag(tab.tag),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = fg,
                        modifier = Modifier.graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                    )
                    AnimatedVisibility(
                        visible = isSel,
                        enter = fadeIn() + expandHorizontally(),
                        exit = fadeOut() + shrinkHorizontally()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tab.label,
                                color = fg,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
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

@Composable
fun AppIconBadge(
    drawable: Drawable?,
    label: String,
    size: Dp = 46.dp,
    modifier: Modifier = Modifier
) {
    val bitmap = remember(drawable) {
        runCatching { drawable?.toBitmap(width = 112, height = 112)?.asImageBitmap() }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = stringResource(R.string.cd_app_icon),
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(14.dp))
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label.take(1).uppercase(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@Composable
fun StatusTag(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .padding(horizontal = 9.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1
        )
    }
}

@Composable
fun ExpressiveSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        thumbContent = if (checked) {
            {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize)
                )
            }
        } else null
    )
}

@Composable
fun RenameSlotDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(currentName) { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Rename container") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(28) },
                label = { Text(stringResource(R.string.container_slot_name_label)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_slot_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text.trim().ifEmpty { currentName }) },
                modifier = Modifier.testTag("rename_slot_confirm")
            ) {
                Text(stringResource(R.string.btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.btn_cancel)) }
        }
    )
}
