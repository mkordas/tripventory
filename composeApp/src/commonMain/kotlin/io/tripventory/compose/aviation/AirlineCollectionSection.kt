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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightAirlineBrandRow
import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.airlineDepartureDate

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirlineCollectionSection(
    state: AviationCollectionState,
    onFilterByAirline: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val journal = LocalJournal.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().testTag("airline-collection-section")) {
        if (state.airlines.isEmpty()) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    strings.text(UiTextAviationCollection.AIRLINES_EMPTY),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            return@Column
        }

        AirlineAlbums(state)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val effective = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = if (effective >= 880f) 3 else if (effective >= 560f) 2 else 1
            val spacing = 10.dp
            val cellWidth = (maxWidth - spacing * (columns - 1)) / columns
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                state.airlines.forEach { airline ->
                    val latestDate = airlineDepartureDate(airline.latestFlownDate)
                    val resolved = FlightReferenceNames.airlineIdentity(airline.code, "", latestDate)
                    val isCeased = airline.isHistorical
                    Surface(
                        onClick = { if (journal != null) journal.airline = airline.eraKey else onFilterByAirline(airline.code) },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isCeased) TripventorySemanticColors.achievement.copy(alpha = 0.40f)
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                        ),
                        modifier = Modifier.width(cellWidth).heightIn(min = 88.dp).testTag("airline-card-${airline.code}"),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (resolved != null) {
                                FlightAirlineBrandRow(resolved, latestDate, airline.name)
                            } else {
                                Text(
                                    airline.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    strings.text(UiTextAviationCollection.AIRLINES_FLIGHTS, airline.flights),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TripventorySemanticColors.success,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (airline.aircraftTypes.isNotEmpty()) {
                                    Text(
                                        strings.text(UiTextAviationCollection.AIRLINES_TYPES, airline.aircraftTypes.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isCeased) {
                                    Text(
                                        strings.text(UiTextAviationCollection.AIRLINES_HISTORICAL),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TripventorySemanticColors.achievement,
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
