package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto

/** Unvisited countries, the most visited (easiest to reach) first; countries without an estimate come last, then by name. */
internal fun easiestFirst(countries: List<CountryItemDto>): List<CountryItemDto> =
    countries.sortedWith(compareByDescending<CountryItemDto> { it.annualVisitors ?: -1L }.thenBy { it.name.lowercase() })

/** The page behind the "world visited" banner: every country still missing under the user's country settings, easiest first. */
@Composable
internal fun UnvisitedCountriesPage(unvisited: List<CountryItemDto>, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val sorted = remember(unvisited) { easiestFirst(unvisited) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(22.dp),
        modifier = modifier.fillMaxWidth().testTag("overview-unvisited")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack, modifier = Modifier.testTag("overview-unvisited-back")) { Text("‹  " + strings.text(UiText.OVERVIEW_UNVISITED_BACK)) }
            Text("${strings.text(UiText.OVERVIEW_UNVISITED_TITLE)} · ${sorted.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiText.OVERVIEW_UNVISITED_SUBTITLE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (sorted.isEmpty()) Text(strings.text(UiText.OVERVIEW_UNVISITED_NONE), modifier = Modifier.testTag("overview-unvisited-none"))
            sorted.forEachIndexed { index, country ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("overview-unvisited-row"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CountryFlag(country, Modifier.size(width = 36.dp, height = 26.dp))
                    Column(Modifier.weight(1f)) {
                        Text(country.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(strings.visitorsLine(country.annualVisitors), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    io.tripventory.shared.domain.CountryRarity.of(country.annualVisitors)?.let { RarityBadge(it) }
                }
            }
        }
    }
}
