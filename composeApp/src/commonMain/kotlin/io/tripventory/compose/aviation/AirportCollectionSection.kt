package io.tripventory.compose.aviation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AirportRarityBadge
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.passengersLine
import io.tripventory.shared.offline.airports.RarestVisitedAirports
import io.tripventory.shared.offline.airports.displayRarity

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportCollectionSection(
    state: AviationCollectionState,
    onOpenAirport: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val rarest = remember(state.airports, state.visitedAirportIds) {
        RarestVisitedAirports.top(state.airports, state.visitedAirportIds).take(6)
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth().testTag("airport-collection-section")) {
        if (rarest.isNotEmpty()) {
            Text(
                strings.text(UiTextWorld.RAREST_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effective = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = if (effective >= 880f) 3 else if (effective >= 560f) 2 else 1
                val spacing = 10.dp
                val cellWidth = (maxWidth - spacing * (columns - 1)) / columns
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    rarest.forEach { airport ->
                        val hasRarity = airport.displayRarity() != null
                        val border = if (hasRarity) {
                            io.tripventory.compose.airportRarityAccent(airport).copy(alpha = 0.45f)
                        } else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        Surface(
                            onClick = { onOpenAirport(airport.geoEntityId) },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, border),
                            modifier = Modifier.width(cellWidth).heightIn(min = 84.dp).testTag("rarest-airport-card-${airport.iataCode}"),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        airport.iataCode.ifBlank { airport.icaoCode ?: "—" },
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    AirportRarityBadge(airport)
                                }
                                Text(
                                    airport.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val location = listOfNotNull(airport.cityName, airport.countryName).distinct().joinToString(" · ")
                                if (location.isNotBlank()) {
                                    Text(
                                        location,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                airport.annualPassengers?.let { pax ->
                                    Text(
                                        strings.passengersLine(pax, airport.passengersYear),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AirportDirectory(state, onOpenAirport)
        if (state.airportAlbums.isNotEmpty()) {
            Text(
                strings.text(UiTextAviationCollection.ALBUMS_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 4.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.airportAlbums.forEach { album ->
                    AviationAlbumCard(
                        album = album,
                        onMemberClick = { member ->
                            member.entityId?.let(onOpenAirport)
                        },
                    )
                }
            }
        }
    }
}
