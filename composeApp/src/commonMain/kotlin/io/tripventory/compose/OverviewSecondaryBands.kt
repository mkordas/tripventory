package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.achievements.VaultDomain
import io.tripventory.compose.achievements.VaultEntry
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.offline.airports.AirportWorldSet

private fun OverviewSection.icon(): ImageVector = when (this) {
    OverviewSection.ACTIVE_WORLD_SETS -> StatIcons.Public
    OverviewSection.RARITY_VAULT_PREVIEW -> TripventoryIcons.Trophy
    OverviewSection.MONTHLY_CHART -> StatIcons.CalendarMonth
    OverviewSection.MARGIN_NOTE -> StatIcons.CalendarMonth
}

private fun AirportWorldSet.overviewTitleKey(): String = when (this) {
    AirportWorldSet.MEGA_HUBS -> UiTextAviation.SET_MEGA_HUBS
    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextAviation.SET_EXTREME
    AirportWorldSet.POLAR_RUNWAYS -> UiTextAviation.SET_POLAR
    AirportWorldSet.VAULTED_LEGENDS -> UiTextAviation.SET_VAULTED
}

private fun AirportWorldSet.overviewAccent(): Color = when (this) {
    AirportWorldSet.MEGA_HUBS -> RarityTier.RARE.accent()
    AirportWorldSet.EXTREME_APPROACHES_STOL -> RarityTier.EPIC.accent()
    AirportWorldSet.POLAR_RUNWAYS -> RarityTier.LEGENDARY.accent()
    AirportWorldSet.VAULTED_LEGENDS -> RarityTier.MYTHIC.accent()
}

/** Compact toolbar with pill-shaped switches to show or hide secondary Overview bands (TV-245). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverviewSectionSwitches(
    prefs: OverviewSectionPrefs,
    onToggle: (OverviewSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val visibleCount = OverviewSection.entries.count { prefs.isVisible(it) }
    val totalCount = OverviewSection.entries.size

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag("overview-section-switches")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.text(UiTextWorld.OVERVIEW_SECTIONS_LABEL),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (visibleCount > 0) primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = "$visibleCount/$totalCount",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (visibleCount > 0) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OverviewSection.entries.forEach { section ->
                    val selected = prefs.isVisible(section)
                    FilterChip(
                        selected = selected,
                        onClick = { onToggle(section) },
                        shape = RoundedCornerShape(50),
                        leadingIcon = {
                            Icon(
                                imageVector = section.icon(),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        trailingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        } else null,
                        label = {
                            Text(
                                text = strings.text(section.labelKey),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedContainerColor = primary.copy(alpha = 0.14f),
                            selectedLabelColor = primary,
                            selectedLeadingIconColor = primary,
                            selectedTrailingIconColor = primary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = primary.copy(alpha = 0.45f),
                            borderWidth = 1.dp,
                            selectedBorderWidth = 1.dp
                        ),
                        modifier = Modifier.testTag(section.toggleTestTag)
                    )
                }
            }
        }
    }
}

/** Secondary Overview band showing progress across curated Airport World Sets. */
@Composable
internal fun OverviewActiveWorldSetsBand(
    sets: List<AirportSetProgress>,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val accent = MaterialTheme.colorScheme.secondary

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag(OverviewSection.ACTIVE_WORLD_SETS.bandTestTag)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BandHeader(
                icon = StatIcons.Public,
                iconTint = accent,
                title = strings.text(UiTextWorld.OVERVIEW_SECTION_WORLD_SETS)
            )
            if (sets.isEmpty()) {
                BandCallout(strings.text(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY))
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 520.dp) 2 else 1
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        sets.chunked(columns).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                row.forEach { set ->
                                    WorldSetMiniCard(set, Modifier.weight(1f).fillMaxHeight())
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldSetMiniCard(set: AirportSetProgress, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val accent = set.set.overviewAccent()
    val ratio = if (set.total <= 0) 0f else (set.done.toFloat() / set.total.toFloat()).coerceIn(0f, 1f)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.24f)),
        modifier = modifier.testTag("overview-world-set-${set.set.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.text(set.set.overviewTitleKey()),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = strings.text(UiTextAviation.SETS_PROGRESS, set.done, set.total),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            LinearProgressIndicator(
                progress = { ratio },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                color = accent,
                trackColor = accent.copy(alpha = 0.14f)
            )
            if (set.visited.isNotEmpty()) {
                val preview = set.visited.take(6).joinToString(" · ") { it.iataCode }
                val suffix = if (set.visited.size > 6) " +${set.visited.size - 6}" else ""
                Text(
                    text = preview + suffix,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Secondary Overview band previewing top Epic..Mythic and VAULTED highlights from the Rarity Vault. */
@Composable
internal fun OverviewRarityVaultPreviewBand(
    vault: Map<VaultDomain, List<VaultEntry>>?,
    loaded: Boolean,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val gold = RarityTier.LEGENDARY.accent()
    val highlights = remember(vault) {
        VaultDomain.entries.flatMap { domain -> vault?.get(domain).orEmpty() }
            .sortedWith(compareByDescending<VaultEntry> { it.tier.ordinal }.thenByDescending { it.vaulted })
            .take(5)
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, gold.copy(alpha = 0.28f)),
        modifier = modifier.fillMaxWidth().testTag(OverviewSection.RARITY_VAULT_PREVIEW.bandTestTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(gold.copy(alpha = 0.09f), Color.Transparent)))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BandHeader(
                icon = TripventoryIcons.Trophy,
                iconTint = gold,
                title = strings.text(UiTextWorld.OVERVIEW_SECTION_RARITY_VAULT)
            )
            when {
                !loaded -> BandCallout(strings.text(UiTextAchievements.LOADING))
                vault == null -> BandCallout(strings.text(UiTextWorld.OVERVIEW_RARITY_VAULT_UNAVAILABLE))
                highlights.isEmpty() -> BandCallout(strings.text(UiTextAchievements.VAULT_EMPTY))
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    highlights.forEach { entry ->
                        val tierAccent = entry.tier.accent()
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = tierAccent.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, tierAccent.copy(alpha = 0.26f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RarityBadge(entry.tier)
                                Text(
                                    text = strings.text(entry.family.titleKey),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (entry.vaulted) {
                                    val mythic = RarityTier.MYTHIC.accent()
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = mythic.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = strings.text(UiTextAchievements.VAULTED),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = mythic,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BandHeader(icon: ImageVector, iconTint: Color, title: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).background(iconTint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun BandCallout(message: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        )
    }
}
