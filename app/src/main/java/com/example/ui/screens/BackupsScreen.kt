package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.BannerTone
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.HollowTopBar
import com.example.ui.components.StatusBanner
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@Composable
fun BackupsScreen(
    canMutate: Boolean,
    probeBlockReason: String?,
    onBack: () -> Unit,
    onOpenProbe: () -> Unit,
    onImportBackup: () -> Unit
) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = Spacing.xxl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item {
            HollowTopBar(
                title = "Encrypted backups",
                subtitle = "Password-protected offline archives",
                onBack = onBack,
                backTestTag = "backups_back",
                modifier = Modifier.padding(horizontal = Spacing.md)
            )
        }

        if (!canMutate && !probeBlockReason.isNullOrBlank()) {
            item {
                StatusBanner(
                    title = "Restore locked until check passes",
                    body = probeBlockReason,
                    tone = BannerTone.WARNING,
                    actionLabel = stringResource(R.string.banner_probe_action),
                    onAction = onOpenProbe,
                    modifier = Modifier.padding(horizontal = Spacing.md)
                )
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                GroupedCard {
                    GroupedRow(
                        title = "Restore from encrypted file",
                        subtitle = if (canMutate) {
                            "Always creates a new account — never overwrites your current login"
                        } else {
                            "Finish compatibility check before restoring"
                        },
                        titleColor = if (canMutate) c.labelPrimary else c.labelTertiary,
                        leading = {
                            Icon(
                                Icons.Rounded.FileOpen,
                                null,
                                tint = if (canMutate) c.accent else c.labelTertiary,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        showChevron = true,
                        onClick = if (canMutate) onImportBackup else onOpenProbe,
                        testTag = "backups_restore_button"
                    )
                    HairlineDivider(startIndent = 54.dp)
                    GroupedRow(
                        title = "How to export a backup",
                        subtitle = "Long-press any account pill on Home (or tap ⋯ on an app → account ⋯) and choose Export encrypted backup.",
                        leading = { Icon(Icons.Rounded.Lock, null, tint = c.labelSecondary, modifier = Modifier.size(22.dp)) }
                    )
                }
            }
        }

        item {
            Text(
                text = "Encryption: AES-256-GCM chunked stream with PBKDF2-HMAC-SHA256 (600,000 iterations) and a unique random salt per file. Caches are excluded. Cloud backup is disabled for this app.",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
                modifier = Modifier.padding(horizontal = Spacing.xl)
            )
        }
    }
}
