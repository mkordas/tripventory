package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.FlightOption
import io.tripventory.shared.domain.SavedFlightOption

@Composable
internal fun SavedFlightCard(
    flight: SavedFlightOption,
    strings: UiStrings,
    api: FlightApi,
    onComplete: (SavedFlightOption, FlightCompletionInput) -> Unit,
    onCancel: (SavedFlightOption) -> Unit
) {
    var editing by remember(flight.id) { mutableStateOf(false) }
    var departureLocal by remember(flight.id) { mutableStateOf(flight.actualDepartureLocal.orEmpty()) }
    var departureOffset by remember(flight.id) { mutableStateOf(flight.actualDepartureOffset.orEmpty()) }
    var arrivalLocal by remember(flight.id) { mutableStateOf(flight.actualArrivalLocal.orEmpty()) }
    var arrivalOffset by remember(flight.id) { mutableStateOf(flight.actualArrivalOffset.orEmpty()) }
    var aircraft by remember(flight.id) { mutableStateOf(flight.actualAircraftRegistration.orEmpty()) }
    var divertedTo by remember(flight.id) { mutableStateOf(flight.actualDestinationIata.orEmpty()) }
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(flight.flightNumber, fontWeight = FontWeight.SemiBold)
                    Text(flight.routeLabel, style = MaterialTheme.typography.bodySmall)
                }
                Text(localizedFlightStatus(strings, flight.status), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
            FlightDetailSummary(flight, strings)
            if (flight.status != "CANCELLED") {
                OutlinedButton(onClick = { editing = !editing }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (editing) strings.text(UiText.ACTUAL_DETAILS_CLOSE) else strings.text(UiText.ACTUAL_DETAILS_OPEN))
                }
                if (editing) {
                    Text(strings.text(UiText.ACTUAL_DEPARTURE, flight.departureZone), style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(departureLocal, { departureLocal = it }, label = { Text(strings.text(UiText.LOCAL_DEPARTURE_FORMAT)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-departure-local"))
                    OutlinedTextField(departureOffset, { departureOffset = it }, label = { Text(strings.text(UiText.UTC_OFFSET)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-departure-offset"))
                    Text(strings.text(UiText.ACTUAL_ARRIVAL, flight.arrivalZone), style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(arrivalLocal, { arrivalLocal = it }, label = { Text(strings.text(UiText.LOCAL_ARRIVAL_FORMAT)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-arrival-local"))
                    OutlinedTextField(arrivalOffset, { arrivalOffset = it }, label = { Text(strings.text(UiText.UTC_OFFSET)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-arrival-offset"))
                    OutlinedTextField(aircraft, { aircraft = it }, label = { Text(strings.text(UiText.AIRCRAFT_OPTIONAL)) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(divertedTo, { divertedTo = it.uppercase() }, label = { Text(strings.text(UiText.DIVERTED_IATA)) }, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = { onComplete(flight, FlightCompletionInput(departureLocal, departureOffset, arrivalLocal, arrivalOffset, aircraft, divertedTo)) },
                        enabled = departureLocal.isNotBlank() && departureOffset.isNotBlank() && arrivalLocal.isNotBlank() && arrivalOffset.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (divertedTo.isBlank()) strings.text(UiText.SAVE_COMPLETED) else strings.text(UiText.SAVE_DIVERTED)) }
                }
                TextButton(onClick = { onCancel(flight) }) { Text(strings.text(UiText.MARK_CANCELLED)) }
            }
            FlightCorrectionHistoryPanel(flight.id, api, strings, flight.rowVersion)
        }
    }
}
