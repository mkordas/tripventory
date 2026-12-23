package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.SavedFlightOption

/** Records what actually happened on a flight (real times, aircraft, diversion) or marks it cancelled. Lives on the flight page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightActualEditor(
    flight: SavedFlightOption,
    strings: UiStrings,
    onComplete: (SavedFlightOption, FlightCompletionInput) -> Unit,
    onCancel: (SavedFlightOption) -> Unit,
    compact: Boolean = false
) {
    if (flight.status == "CANCELLED") return
    val canChangeStatus = flight.status != "COMPLETED" && flight.status != "DIVERTED"
    val canEditDiversion = canChangeStatus || flight.status == "DIVERTED"
    val hasActualDetails = listOf(flight.actualDepartureLocal, flight.actualArrivalLocal, flight.actualAircraftRegistration, flight.actualDestinationIata).any { !it.isNullOrBlank() }
    var editing by remember(flight.id) { mutableStateOf(false) }
    var departureLocal by remember(flight.id) { mutableStateOf(flight.actualDepartureLocal.orEmpty()) }
    var departureOffset by remember(flight.id) { mutableStateOf(flight.actualDepartureOffset.orEmpty()) }
    var arrivalLocal by remember(flight.id) { mutableStateOf(flight.actualArrivalLocal.orEmpty()) }
    var arrivalOffset by remember(flight.id) { mutableStateOf(flight.actualArrivalOffset.orEmpty()) }
    var aircraft by remember(flight.id) { mutableStateOf(flight.actualAircraftRegistration.orEmpty()) }
    var divertedTo by remember(flight.id, flight.rowVersion) { mutableStateOf(flight.actualDestinationIata.orEmpty().takeIf { canEditDiversion }.orEmpty()) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (editing) 12.dp else 2.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(onClick = { editing = !editing }, modifier = (if (compact) Modifier else Modifier.fillMaxWidth()).heightIn(min = 48.dp).testTag("flight-actual-toggle")) {
                if (!compact && !editing) Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
                Text(strings.text(when {
                    editing -> UiTextAviation.ACTUAL_DETAILS_CLOSE
                    hasActualDetails -> UiTextAviation.ACTUAL_DETAILS_EDIT
                    else -> UiTextAviation.ACTUAL_DETAILS_OPEN
                }))
            }
            if (compact && canChangeStatus) TextButton(onClick = { onCancel(flight) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(strings.text(UiText.MARK_CANCELLED)) }
        }
        if (editing) {
            Text(strings.text(UiTextAviation.ACTUAL_DEPARTURE, flight.departureZone), style = MaterialTheme.typography.labelMedium)
            OutlinedTextField(departureLocal, { departureLocal = it }, label = { Text(strings.text(UiText.LOCAL_DEPARTURE_FORMAT)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-departure-local"))
            OutlinedTextField(departureOffset, { departureOffset = it }, label = { Text(strings.text(UiText.UTC_OFFSET)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-departure-offset"))
            Text(strings.text(UiTextAviation.ACTUAL_ARRIVAL, flight.arrivalZone), style = MaterialTheme.typography.labelMedium)
            OutlinedTextField(arrivalLocal, { arrivalLocal = it }, label = { Text(strings.text(UiText.LOCAL_ARRIVAL_FORMAT)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-arrival-local"))
            OutlinedTextField(arrivalOffset, { arrivalOffset = it }, label = { Text(strings.text(UiText.UTC_OFFSET)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-arrival-offset"))
            OutlinedTextField(aircraft, { aircraft = it }, label = { Text(strings.text(UiText.AIRCRAFT_OPTIONAL)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-registration"))
            if (canEditDiversion) OutlinedTextField(divertedTo, { divertedTo = it.uppercase().take(3) }, label = { Text(strings.text(UiText.DIVERTED_IATA)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-destination"))
            Button(
                onClick = { onComplete(flight, FlightCompletionInput(departureLocal, departureOffset, arrivalLocal, arrivalOffset, aircraft, divertedTo)) },
                enabled = departureLocal.isNotBlank() && departureOffset.isNotBlank() && arrivalLocal.isNotBlank() && arrivalOffset.isNotBlank() &&
                    (divertedTo.isBlank() && flight.status != "DIVERTED" || divertedTo.matches(Regex("[A-Z]{3}"))),
                modifier = Modifier.fillMaxWidth().testTag("flight-actual-save")
            ) { Text(if (divertedTo.isBlank()) strings.text(UiText.SAVE_COMPLETED) else strings.text(UiText.SAVE_DIVERTED)) }
        }
        if (!compact && canChangeStatus) {
            TextButton(
                onClick = { onCancel(flight) },
                modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(strings.text(UiText.MARK_CANCELLED), style = MaterialTheme.typography.labelMedium) }
        }
    }
}
