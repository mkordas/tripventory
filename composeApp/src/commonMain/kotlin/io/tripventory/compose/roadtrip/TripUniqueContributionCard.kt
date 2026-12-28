package io.tripventory.compose.roadtrip

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.TripUniqueContributionDto
import io.tripventory.shared.api.TripUniqueItemDto

/** Hidden when the completed trip added nothing unique. Each row names the stop that credited the place. */
@Composable
internal fun TripUniqueContributionCard(
    contribution: TripUniqueContributionDto,
    strings: UiStrings,
    onOpenPlace: ((String) -> Unit)? = null,
) {
    if (contribution.countries.isEmpty() && contribution.cities.isEmpty()) return
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().testTag("road-trip-unique-contribution"),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                strings.text(UiTextWorld.ROAD_ONLY_THIS_TRIP),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }.testTag("road-trip-unique-contribution-title"),
            )
            Text(
                strings.text(UiTextWorld.ROAD_ONLY_THIS_TRIP_HELP),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val countries = strings.text(UiTextWorld.EXPLORE_CAT_COUNTRIES)
                val cities = strings.text(UiTextWorld.EXPLORE_CAT_CITIES)
                if (maxWidth >= 560.dp && contribution.countries.isNotEmpty() && contribution.cities.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        UniqueGroup(countries, contribution.countries, "country", strings, onOpenPlace, Modifier.weight(1f))
                        UniqueGroup(cities, contribution.cities, "city", strings, onOpenPlace, Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        UniqueGroup(countries, contribution.countries, "country", strings, onOpenPlace)
                        UniqueGroup(cities, contribution.cities, "city", strings, onOpenPlace)
                    }
                }
            }
        }
    }
}

@Composable
private fun UniqueGroup(
    title: String,
    items: List<TripUniqueItemDto>,
    kind: String,
    strings: UiStrings,
    onOpenPlace: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        items.forEach { item ->
            UniqueItemRow(item, strings, "road-trip-unique-$kind-${item.entityId}", onOpenPlace)
        }
    }
}

@Composable
private fun UniqueItemRow(
    item: TripUniqueItemDto,
    strings: UiStrings,
    tag: String,
    onOpenPlace: ((String) -> Unit)?,
) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(
            if (onOpenPlace != null) Modifier.clickable { onOpenPlace(item.entityId) } else Modifier
        ).testTag(tag),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(item.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        Text(
            if (item.name == item.stopName) strings.text(UiTextWorld.ROAD_ONLY_THIS_TRIP_STOP)
            else strings.text(UiTextWorld.ROAD_ONLY_THIS_TRIP_FROM, item.stopName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
