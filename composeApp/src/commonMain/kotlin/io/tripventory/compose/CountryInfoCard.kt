package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.CountryStatus
import io.tripventory.shared.domain.TravelSafety

/** What the card offers below the country's facts. */
internal sealed interface CountryCardActions {
    /** A country already in the flag collection: facts only. */
    data object None : CountryCardActions

    /**
     * A country picked on the map: it explains that visits are best recorded through flights and trips and links to both. When
     * [onMarkVisited] is set (marking by hand is on and the country is not counted yet) a small secondary action marks it directly.
     */
    class Record(
        val onAddFlight: () -> Unit,
        val onAddTrip: () -> Unit,
        val onMarkVisited: (() -> Unit)?,
        val marking: Boolean,
        val onOpenSettings: (() -> Unit)?
    ) : CountryCardActions
}

/**
 * The card for one country, shared by the flag collection and the map: the flag, name, rarity tier, how many tourists
 * reach it a year, whether it is on the user's map, and (map only) how best to record a visit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryInfoCard(
    country: CountryItemDto,
    actions: CountryCardActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Set when the Overview shows one year and the country was visited, but in another year (it is grey on that year's map). */
    notVisitedInYear: Int? = null,
    /** Set for a country picked on the map: whether it counts under the user's definition and quick ways to change that. */
    definition: CountryDefinitionUi? = null,
    /** How many times the country was visited in the period; shown as a ×2, ×3... badge from two on. */
    visits: Int = 1,
    /** The name of the country a dependent territory belongs to, when the catalogue knows it. */
    dependentOf: String? = null
) {
    val strings = LocalUiStrings.current
    val rarity = CountryRarity.of(country.annualVisitors)
    val accent = rarity?.accent() ?: MaterialTheme.colorScheme.outline
    val shape = RoundedCornerShape(22.dp)
    // A still outer glow in the rarity colour: the rarer the country, the wider it spreads. It never moves.
    val glow = when (rarity) {
        CountryRarity.MYTHIC -> 22.dp
        CountryRarity.LEGENDARY -> 18.dp
        CountryRarity.EPIC -> 14.dp
        CountryRarity.RARE -> 11.dp
        CountryRarity.UNCOMMON -> 8.dp
        CountryRarity.COMMON, null -> 5.dp
    }
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)),
        modifier = modifier.fillMaxWidth().shadow(glow, shape, clip = false, ambientColor = accent.copy(alpha = 0.55f), spotColor = accent.copy(alpha = 0.75f))
            .testTag("overview-country-panel")
    ) {
        Column(Modifier.background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.16f), accent.copy(alpha = 0.0f)))).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier.size(width = 64.dp, height = 52.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) { CountryFlag(country, Modifier.size(width = 36.dp, height = 24.dp)) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(country.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("overview-country-name"))
                        if (visits >= 2) Text(
                            "×$visits", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = accent,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 2.dp)
                                .testTag("overview-country-visits")
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (rarity != null) RarityBadge(rarity)
                        StatusPill(visited = country.visited, onMapOtherYear = notVisitedInYear != null, strings = strings)
                        CountryStatus.of(country.categoryCodes).forEach { status ->
                            Text(
                                if (status == CountryStatus.DEPENDENT && dependentOf != null) strings.text(UiText.OVERVIEW_DEPENDENT_OF, dependentOf) else strings.text(status.labelKey()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                                    .padding(horizontal = 10.dp, vertical = 3.dp).testTag("overview-country-status")
                            )
                        }
                    }
                }
                TextButton(onClick = onClose, modifier = Modifier.semantics { contentDescription = strings.text(UiText.OVERVIEW_COUNTRY_CLOSE) }.testTag("overview-country-close")) { Text("✕") }
            }
            CountryFactsRow(country.population, country.annualVisitors, accent)
            TravelSafety.of(country.safetyLevel)?.let { TravelSafetyBadge(it) }
            definition?.let { CountryDefinitionSection(it) }
            if (notVisitedInYear != null) {
                Text(
                    strings.text(UiText.OVERVIEW_COUNTRY_VISITED_OTHER_YEAR, notVisitedInYear),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("overview-country-other-year")
                )
            } else if (country.visited && country.lastVisitedOn != null) {
                Text(
                    strings.text(UiText.OVERVIEW_LAST_VISIT, strings.date(country.lastVisitedOn!!)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (actions is CountryCardActions.Record) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        androidx.compose.material3.Icon(StatIcons.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
                        Text(
                            strings.text(UiText.OVERVIEW_COUNTRY_RECORD_TIP),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(start = 8.dp).testTag("overview-country-record-tip")
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = actions.onAddFlight, modifier = Modifier.testTag("overview-add-flight")) { Text("✈️  " + strings.text(UiText.OVERVIEW_COUNTRY_ADD_FLIGHT)) }
                    OutlinedButton(onClick = actions.onAddTrip, modifier = Modifier.testTag("overview-add-trip")) { Text("🧭  " + strings.text(UiText.OVERVIEW_COUNTRY_ADD_TRIP)) }
                    actions.onMarkVisited?.let { mark ->
                        TextButton(onClick = mark, enabled = !actions.marking, modifier = Modifier.testTag("overview-mark-visited")) {
                            Text(strings.text(UiText.OVERVIEW_COUNTRY_MARK_MANUAL), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                actions.onOpenSettings?.let { open ->
                    Text(strings.text(UiText.COUNTRY_DERIVED_NOTE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = open, modifier = Modifier.testTag("overview-open-settings")) { Text(strings.text(UiText.OVERVIEW_OPEN_SETTINGS)) }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(visited: Boolean, onMapOtherYear: Boolean, strings: UiStrings) {
    val visited = visited || onMapOtherYear
    val color = if (visited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f)) {
        Text(
            (if (visited) "✓ " else "") + strings.text(if (onMapOtherYear) UiText.OVERVIEW_COUNTRY_ON_MAP else if (visited) UiText.OVERVIEW_COUNTRY_VISITED else UiText.OVERVIEW_COUNTRY_NOT_VISITED),
            style = MaterialTheme.typography.labelMedium,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}
