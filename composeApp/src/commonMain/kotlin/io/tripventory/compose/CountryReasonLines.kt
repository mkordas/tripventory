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
import io.tripventory.shared.api.CountryFlightReasonsDto

/** "Counted because of flight LX1328 (KRK → ZRH)": every flight behind a visited country, the first few shown. */
@Composable
internal fun CountryReasonLines(reasons: CountryFlightReasonsDto?, strings: UiStrings, onOpenFlight: ((String) -> Unit)?) {
    if (reasons == null) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.testTag("country-reasons")) {
        if (reasons.flights.isEmpty()) {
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
        if (reasons.flights.size > 3) Text(strings.text(UiTextWorld.COUNTRIES_REASON_MORE, reasons.flights.size - 3), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
