package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryReasonsDto

/** "Counted because of flight LX1328 (KRK → ZRH)": every flight, road trip and visit behind a visited country, the first few shown. */
@Composable
internal fun CountryReasonLines(
    reasons: CountryReasonsDto?,
    strings: UiStrings,
    onOpenFlight: ((String) -> Unit)?,
    onOpenTrip: ((String) -> Unit)? = null,
    onOpenVisit: ((String) -> Unit)? = null,
) {
    if (reasons == null) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.testTag("country-reasons")) {
        if (reasons.otherSources) {
            Text(strings.text(UiTextWorld.COUNTRIES_REASON_OTHER), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        reasons.flights.take(3).forEach { flight ->
            val label = strings.text(UiTextWorld.COUNTRIES_REASON_FLIGHT, flight.flightNumber, "${flight.originIata.orEmpty()} → ${flight.destinationIata.orEmpty()}")
            if (onOpenFlight != null) {
                TextButton(onClick = { onOpenFlight(flight.flightId) }, modifier = Modifier.testTag("country-reason-${flight.flightId}")) {
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
            } else Text(label, style = MaterialTheme.typography.bodySmall)
        }
        reasons.trips.take(2).forEach { trip ->
            val label = strings.text(UiTextWorld.COUNTRIES_REASON_TRIP, trip.title)
            if (onOpenTrip != null) {
                TextButton(onClick = { onOpenTrip(trip.tripId) }, modifier = Modifier.testTag("country-reason-trip-${trip.tripId}")) {
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
            } else Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("country-reason-trip-${trip.tripId}"))
        }
        reasons.visits.take(2).forEach { visit ->
            val label = strings.text(UiTextWorld.COUNTRIES_REASON_VISIT, visit.placeName)
            if (onOpenVisit != null) {
                TextButton(onClick = { onOpenVisit(visit.visitId) }, modifier = Modifier.testTag("country-reason-visit-${visit.visitId}")) {
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
            } else Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("country-reason-visit-${visit.visitId}"))
        }
        if (reasons.flights.size > 3) Text(strings.text(UiTextWorld.COUNTRIES_REASON_MORE, reasons.flights.size - 3), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
