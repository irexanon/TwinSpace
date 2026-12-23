package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.ui.components.GroupedCard
import com.example.ui.components.GroupedRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SectionHeader
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinTheme

@Composable
fun AboutLimitsScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val c = TwinTheme.colors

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
                Text("About and limits", style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader("How TwinSpace works")
                GroupedCard {
                    GroupedRow(
                        title = "One install, original signature",
                        subtitle = "Apps are never repackaged, cloned, or run inside a virtual machine. Only one account per app runs at a time."
                    )
                    HairlineDivider()
                    GroupedRow(
                        title = "Atomic folder moves",
                        subtitle = "TwinSpace moves folders by rename with a recovery journal and never silently copies or deletes user data."
                    )
                }
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = Spacing.md)) {
                SectionHeader("Honest limitations")
                GroupedCard {
                    GroupedRow(title = "One active account at a time", subtitle = stringResource(R.string.limit_one_active))
                    HairlineDivider()
                    GroupedRow(title = "Shared device identifiers", subtitle = stringResource(R.string.limit_device_ids))
                    HairlineDivider()
                    GroupedRow(title = "Hardware keystore keys", subtitle = stringResource(R.string.limit_keystore))
                    HairlineDivider()
                    GroupedRow(title = "System accounts", subtitle = stringResource(R.string.limit_account_manager))
                }
            }
        }
    }
}
