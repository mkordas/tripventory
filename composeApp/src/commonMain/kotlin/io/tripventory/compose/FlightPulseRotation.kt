package io.tripventory.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.map.FlightZoomedRouteMap
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis
import io.tripventory.shared.flight.*
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

internal fun pulseTime(value: Long, zone: String): String = runCatching {
    Instant.fromEpochMilliseconds(value).toLocalDateTime(TimeZone.of(zone)).toString().take(16).replace('T', ' ')
}.getOrElse { Instant.fromEpochMilliseconds(value).toString().take(16) + " UTC" }

internal fun pulseStatus(value: String?, strings: UiStrings): String = strings.text(when (value) {
    "CANCELLED" -> UiTextAviation.PULSE_CANCELLED
    "DIVERTED" -> UiTextAviation.PULSE_DIVERTED
    "RETURNED" -> UiTextAviation.PULSE_RETURNED
    "BOARDING" -> UiTextAviation.PULSE_BOARDING
    "DEPARTED" -> UiTextAviation.PULSE_DEPARTED
    "ARRIVED" -> UiTextAviation.PULSE_ARRIVED
    "SCHEDULED" -> UiTextAviation.PULSE_SCHEDULED
    else -> UiTextAviation.PULSE_UNKNOWN
})

@Composable
internal fun PulseRotation(flight: SavedFlightOption, airports: Map<String, AirportSnapshotEntryDto>, strings: UiStrings) {
    val session = LocalPulseSession.current ?: return
    val data = session.states[flight.id]?.reading ?: return
    val latest = session[flight] ?: return
    if (!latest.fresh(pulseClock()) || !latest.accepts(data)) return
    data.operationalStatus?.let { Text(pulseStatus(it, strings), style = MaterialTheme.typography.titleLarge) }
    val legs = data.rotations
    val inbound = legs.lastOrNull() ?: return
    val zone = flight.departureZone
    data.forecast?.let { forecast ->
        fun delta(at: Long, schedule: String?): String {
            val plan = schedule?.let(::parseInstantMillis) ?: return ""
            val minutes = (at - plan) / 60000
            return " (" + (if (minutes > 0) "+" else "") + minutes + " min)"
        }
        Text(strings.text(UiTextAviation.PULSE_FORECAST) + " · " + pulseTime(forecast.issued, zone) + " · " + zone,
            style = MaterialTheme.typography.labelLarge)
        Text(pulseTime(forecast.departure, zone) + delta(forecast.departure, flight.scheduledDepartureInstant),
            modifier = Modifier.testTag("pulse-forecast"), style = MaterialTheme.typography.titleLarge)
        forecast.arrival?.let { Text(pulseTime(it, flight.arrivalZone) + delta(it, flight.scheduledArrivalInstant) + " · " + flight.arrivalZone) }
        Text(strings.text(UiTextAviation.PULSE_EXPLANATION, forecast.turn, forecast.buffer))
    }
    var expanded by remember(flight.id, inbound.registration) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("pulse-rotation")) {
        Text(strings.text(UiTextAviation.PULSE_ROTATION))
    }
    if (!expanded) return
    Text(inbound.registration + " · " + strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED))
    legs.asReversed().forEach { leg ->
        val where = airports[leg.to]?.timeZoneId ?: "UTC"
        Text(leg.number + " · " + leg.from + " → " + leg.to + " · " + pulseTime(leg.expectedStand, where) + " · " + where,
            style = if (leg == inbound) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
    }
    val airspace = RouteAirspace.current ?: return
    val map = remember(legs, airports, airspace) {
        FlightRouteMapBuilder.build(legs.map { FlightRouteInput("PLANNED", it.from, it.to) }, airspace = airspace,
            coordinateOf = { code -> airports[code]?.let { a ->
                if (a.latitude != null && a.longitude != null) GeoCoordinate(a.latitude!!, a.longitude!!) else null
            } })
    }
    if (map.routes.isNotEmpty()) FlightZoomedRouteMap(map, strings.text(UiTextAviation.PULSE_ROTATION))
}

@Composable
internal fun PulseMilestones(flight: SavedFlightOption, history: List<SavedFlightOption>, tail: String?, strings: UiStrings) {
    val start = flight.scheduledDepartureInstant?.let(::parseInstantMillis) ?: return
    if (flight.status !in setOf("PLANNED", "COMPLETED") || flight.dateOnly) return
    val previous = remember(history, flight) {
        history.filter { it.id != flight.id && it.status == "COMPLETED" &&
            (it.scheduledDepartureInstant?.let(::parseInstantMillis) ?: Long.MAX_VALUE) < start }.distinctBy { it.id }
    }
    val number = previous.size + 1
    val assigned = flight.actualAircraftRegistration ?: tail
    val last = assigned?.takeIf(String::isNotBlank)?.let { registration ->
        previous.filter { it.actualAircraftRegistration.equals(registration, true) }
            .mapNotNull { it.scheduledDepartureInstant?.let(::parseInstantMillis) }.maxOrNull()
    }
    val label = when {
        history.any { it.status == "COMPLETED" && it.scheduledDepartureInstant == null } -> null
        number % 50 == 0 -> strings.text(UiTextAviation.PULSE_JUBILEE, number)
        last != null && start - last >= 86400000L -> strings.text(UiTextAviation.PULSE_RETURN, (start - last) / 86400000L)
        previous.none { it.originIata == flight.originIata && it.destinationIata == flight.destinationIata } ->
            strings.text(UiTextAviation.PULSE_ROUTE)
        else -> null
    }
    if (label != null) Text((if (flight.status == "PLANNED") strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED) + " · " else "") + label,
        color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
}
