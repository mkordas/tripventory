package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CountryRarity

/** Flags shown before "show all"; the rarest come first, so the collapsed view is the interesting part. */
internal const val COLLAPSED_FLAG_COUNT = 36

/** Countries listed rarest first (unknown estimates last), then by name. */
internal fun rarestFirst(countries: List<OverviewStatsCountryDto>): List<OverviewStatsCountryDto> =
    CountryRarity.rarestFirst(countries, { it.annualVisitors }, { it.name })

/**
 * The visited countries as a collectible flag shelf, rarest first. Each flag is framed in its rarity colour. On the web,
 * hovering a flag names the country; everywhere, touching it (long-press shows the same name) opens a card with the facts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlagCollection(countries: List<OverviewStatsCountryDto>, modifier: Modifier = Modifier) {
    if (countries.isEmpty()) return
    val strings = LocalUiStrings.current
    val sorted = remember(countries) { rarestFirst(countries).map { it to it.toCountryItem() } }
    var expanded by remember { mutableStateOf(false) }
    var selectedId by remember(countries) { mutableStateOf<String?>(null) }
    val shown = if (expanded) sorted else sorted.take(COLLAPSED_FLAG_COUNT)
    val tierCounts = remember(sorted) { sorted.groupingBy { CountryRarity.of(it.first.annualVisitors) }.eachCount() }
    val selected = sorted.firstOrNull { it.second.geoEntityId == selectedId }?.second

    Column(modifier.fillMaxWidth().testTag("overview-flag-collection"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(strings.text(UiText.OVERVIEW_FLAGS_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CountryRarity.entries.forEach { tier ->
                val count = tierCounts[tier] ?: 0
                if (count > 0) Text(
                    text = "${strings.text(tier.labelKey())} · $count",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = androidx.compose.ui.graphics.lerp(tier.accent(), MaterialTheme.colorScheme.onSurface, 0.35f),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(tier.accent().copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 3.dp)
                        .testTag("overview-flag-tier-${tier.name.lowercase()}")
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("overview-stats-flags")) {
            shown.forEach { (dto, item) ->
                FlagChip(dto, item, selected = item.geoEntityId == selectedId) { selectedId = if (selectedId == item.geoEntityId) null else item.geoEntityId }
            }
        }
        if (sorted.size > COLLAPSED_FLAG_COUNT) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("overview-flags-toggle")) {
                Text(if (expanded) strings.text(UiText.OVERVIEW_FLAGS_SHOW_LESS) else strings.text(UiText.OVERVIEW_FLAGS_SHOW_ALL, sorted.size))
            }
        }
        if (selected != null) CountryInfoCard(selected, CountryCardActions.None, onClose = { selectedId = null })
        else Text(strings.text(UiText.OVERVIEW_FLAGS_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(strings.text(UiText.OVERVIEW_RARITY_NOTE), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlagChip(dto: OverviewStatsCountryDto, item: CountryItemDto, selected: Boolean, onClick: () -> Unit) {
    val strings = LocalUiStrings.current
    val rarity = CountryRarity.of(dto.annualVisitors)
    val accent = rarity?.accent() ?: MaterialTheme.colorScheme.outline
    val shape = RoundedCornerShape(12.dp)
    val tooltip = listOfNotNull(dto.name, rarity?.let { strings.text(it.labelKey()) }, strings.visitorsLine(dto.annualVisitors)).joinToString(" · ")
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(tooltip) } },
        state = rememberTooltipState()
    ) {
        Box(
            Modifier.size(width = 48.dp, height = 40.dp).clip(shape)
                .background(accent.copy(alpha = if (rarity == CountryRarity.LEGENDARY) 0.22f else 0.12f))
                .border(if (selected) 3.dp else if (rarity == CountryRarity.LEGENDARY) 2.dp else 1.5.dp, if (selected) MaterialTheme.colorScheme.primary else accent.copy(alpha = 0.85f), shape)
                .semantics { role = Role.Button }
                .clickable(onClick = onClick)
                .testTag("overview-flag-${item.isoAlpha2 ?: item.mapKey}"),
            contentAlignment = Alignment.Center
        ) { CountryFlag(item, Modifier.size(width = 28.dp, height = 20.dp)) }
    }
}
