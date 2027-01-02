package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.domain.AirportOption
import io.tripventory.shared.domain.FlightOption
import io.tripventory.shared.domain.SavedFlightOption



@Composable
internal fun AirportSuggestion(airport: AirportOption, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        // This is an action, not selectable prose. Do not let the app-wide text
        // selection container compete with a real click on either line of its label.
        DisableSelection {
            Column(Modifier.fillMaxWidth()) {
                Text("${airport.iataCode} · ${airport.name}", fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(airport.cityName, airport.countryName).joinToString(", "), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun FlightCandidateCard(option: FlightOption, isSaving: Boolean, strings: UiStrings, onSelect: () -> Unit) {
    Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(option.flightNumber, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${option.originIata} → ${option.destinationIata}", style = MaterialTheme.typography.titleMedium)
            }
            Text("${option.departureLabel}  ·  ${option.arrivalLabel}", style = MaterialTheme.typography.bodyLarge)
            if (option.dataQualityLabel.startsWith("SYNTHETIC")) {
                Text("${strings.text(UiText.DEMO_DATA)} · ${strings.text(UiText.NOT_REAL_SCHEDULE)}", color = TripventorySemanticColors.warning, style = MaterialTheme.typography.labelSmall)
            }
            Button(onClick = onSelect, enabled = !isSaving, modifier = Modifier.fillMaxWidth()) {
                Text(if (isSaving) strings.text(UiText.ADDING) else strings.text(UiText.ADD_FLIGHT_TO_LOG, option.flightNumber))
            }
        }
    }
}


internal data class FlightCompletionInput(
    val actualDepartureLocal: String,
    val actualDepartureOffset: String,
    val actualArrivalLocal: String,
    val actualArrivalOffset: String,
    val aircraftRegistration: String,
    val actualDestinationIata: String,
    val arrivalZone: String
)

internal fun AirportDto.toOption(): AirportOption? = iataCode
    ?.takeIf { it.matches(Regex("[A-Z0-9]{3}")) }
    ?.let { AirportOption(it, name, cityName, countryName) }
internal fun FlightCandidateDto.toOption(strings: UiStrings) = FlightOption(
    providerCode, candidateId, flightNumber,
    "$originIata · ${strings.dateTime(scheduledDeparture.localDateTime)} ${scheduledDeparture.timeZoneId}",
    "$destinationIata · ${strings.dateTime(scheduledArrival.localDateTime)} ${scheduledArrival.timeZoneId}",
    dataQualityLabel, originIata, destinationIata
)
internal fun FlightActivityDto.toSavedOption() = SavedFlightOption(
    id = id,
    flightNumber = flight.flightNumber,
    routeLabel = "${flight.originIata} → ${flight.destinationIata}",
    status = status,
    rowVersion = rowVersion,
    departureZone = flight.scheduledDeparture.timeZoneId,
    arrivalZone = flight.scheduledArrival.timeZoneId,
    actualDepartureLocal = actualDeparture?.localDateTime,
    actualDepartureOffset = actualDeparture?.utcOffset,
    actualArrivalLocal = actualArrival?.localDateTime,
    actualArrivalOffset = actualArrival?.utcOffset,
    actualAircraftRegistration = actualAircraftRegistration,
    actualDestinationIata = actualDestinationIata,
    scheduledDepartureLocal = flight.scheduledDeparture.localDateTime,
    scheduledArrivalLocal = flight.scheduledArrival.localDateTime,
    scheduledDestinationIata = flight.destinationIata,
    aircraftTypeCode = flight.aircraftTypeCode,
    actualDepartureZone = actualDeparture?.timeZoneId,
    actualArrivalZone = actualArrival?.timeZoneId,
    departureSource = provenance.actualDeparture,
    arrivalSource = provenance.actualArrival,
    aircraftSource = provenance.aircraftRegistration,
    destinationSource = provenance.actualDestination,
    manualCorrectionAt = manualCorrectionAt,
    originIata = flight.originIata,
    destinationIata = flight.destinationIata,
    scheduledDepartureOffset = flight.scheduledDeparture.utcOffset,
    scheduledArrivalOffset = flight.scheduledArrival.utcOffset,
    scheduledDepartureInstant = flight.scheduledDeparture.instantUtc,
    scheduledArrivalInstant = flight.scheduledArrival.instantUtc,
    routeOperatorCode = flight.routeOperator(),
    operatingCarrierCode = flight.operatingCarrierCode,
    carrierCode = flight.marketingCarrierCode ?: flight.operatingCarrierCode,
    firstTimeCountries = firstTimeCountries,
    firstTimeAirport = firstTimeAirport
)

/** A historical untimed flight (`DATE_ONLY`, `MONTH` or `YEAR`) as a list row: no clock time, zone or synthetic day is ever invented. */
internal fun DateOnlyFlightDto.toSavedOption() = SavedFlightOption(
    id = id,
    flightNumber = flightNumber.orEmpty(),
    routeLabel = "$originIata → ${actualDestinationIata?.takeIf { status == "DIVERTED" } ?: destinationIata}",
    status = status,
    rowVersion = rowVersion,
    departureZone = "",
    arrivalZone = "",
    actualDestinationIata = actualDestinationIata,
    scheduledDepartureLocal = departureDate,
    scheduledArrivalLocal = arrivalDate,
    scheduledDestinationIata = destinationIata,
    originIata = originIata,
    destinationIata = destinationIata,
    carrierCode = carrierCode,
    routeOperatorCode = airlineBrandCode(carrierCode, flightNumber.orEmpty()),
    dateOnly = true,
    timePrecision = timePrecision,
    departureSpanStart = departureSpanStart,
    departureSpanEnd = departureSpanEnd,
    firstTimeCountries = firstTimeCountries,
)

/** Timed and untimed historical flights in one list, newest departure span key first; ties keep the server order. */
internal fun mergeSavedFlights(timed: List<FlightActivityDto>, dateOnly: List<DateOnlyFlightDto>): List<SavedFlightOption> {
    val all = timed.map { it.toSavedOption() } + dateOnly.map { it.toSavedOption() }
    return if (dateOnly.isEmpty()) all else all.sortedByDescending {
        (it.actualDepartureLocal ?: it.scheduledDepartureLocal ?: it.departureSpanStart).orEmpty().take(10)
    }
}
