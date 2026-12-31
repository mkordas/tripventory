package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalDensity
import io.tripventory.shared.api.RadarLegDto
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextDecoration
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
internal fun PulseRotation(
    flight: SavedFlightOption, airports: Map<String, AirportSnapshotEntryDto>, strings: UiStrings,
    expanded: Boolean, toggle: (Boolean) -> Unit, open: ((String) -> Unit)?,
) {
    val session = LocalPulseSession.current ?: return
    if (flight.status != "PLANNED" || flight.actualDepartureLocal != null || flight.dateOnly) return
    val latest = session[flight]
    val data = latest?.detail
    if (data?.operationalStatus in setOf("DEPARTED", "CANCELLED", "DIVERTED", "RETURNED", "ARRIVED")) return
    val now = pulseClock()
    val radar = data?.radar
    val observed = radar?.observed ?: latest?.received
    val atStand = radar?.legs?.lastOrNull()?.let { leg ->
        leg.status == "ARRIVED" && leg.stand?.let { now - it in 0..21600000L } == true && radar.inbound
    } == true
    val fresh = latest?.fresh(now) == true && observed != null && (atStand || now - observed in 0 until 300000L) &&
        data?.assignedAt?.let { now - it in 0 until 300000L } != false
    val legs = radar?.legs.orEmpty().ifEmpty {
        data?.rotations.orEmpty().map {
            RadarLegDto(it.number, it.from, it.to, departure = null, scheduledArrival = it.scheduledStand, stand = it.expectedStand)
        }
    }.asReversed()
    val inbound = legs.firstOrNull()?.takeIf { fresh && radar?.inbound != false && it.to == flight.originIata &&
        (it.stand ?: it.runway ?: it.scheduledArrival ?: now) >= now - 21600000L }
    val start = flight.scheduledDepartureInstant?.let(::parseInstantMillis)
    val zone = flight.departureZone
    fun port(code: String) = airports[code]?.cityName?.let { "$code · $it" } ?: code
    fun label(key: String) = strings.text("flight.radar_$key")
    fun time(value: Long) = pulseTime(value, zone).substringAfter(' ')
    val stand = inbound?.stand
    val turn = radar?.takeIf { now - it.observed in 0 until 300000L }?.let { r ->
        val low = r.turnLow ?: return@let null
        val high = r.turnHigh ?: return@let null
        val median = r.turnTypical?.takeIf { it in low..high && low > 0 } ?: return@let null
        PulseDuration(low..high, median)
    }
    val margin = if (stand != null && start != null) {
        val window = data?.rotations?.lastOrNull()?.let { PulseWindow(it.earliestStand, it.expectedStand, it.latestStand) }
        standMargin(start, window ?: PulseWindow.exact(stand), turn)
    } else null
    val range = margin?.range
    val headline = when {
        !fresh -> label("stale")
        data?.assignmentChanged == true -> label("swap")
        data?.registration == null -> label("waiting")
        inbound == null -> label("stale")
        inbound.status == "ARRIVED" && stand != null && stand <= now -> label("parked")
        else -> port(inbound.from) + "  >  " + port(inbound.to)
    }
    val colors = MaterialTheme.colorScheme
    PlatformBackHandler(expanded) { toggle(false) }
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceVariant,
        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent {
            if (expanded && it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                toggle(false)
                true
            } else false
        }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { toggle(!expanded) }, enabled = data != null, shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pulse-rotation")) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(strings.text(UiTextAviation.PULSE_ROTATION) + if (expanded) "  -" else if (data != null) "  +" else "",
                        color = if (data != null) colors.primary else colors.onSurfaceVariant)
                    Text(headline, color = colors.onSurface, style = MaterialTheme.typography.titleLarge)
                    if (margin != null && stand != null) {
                        val value = when {
                            range == null -> label("gap") + " " + margin.available
                            range.first <= 0 && range.last >= 0 -> label("uncertain") + " " + range.first + "…+" + range.last
                            else -> label("buffer") + " ~" + (if ((margin.typical ?: 0) > 0) "+" else "") + margin.typical
                        }
                        Text(label("stand") + " ~" + time(stand) + " · $value min", color = colors.onSurface)
                    }
                    if (data != null) Text(listOfNotNull(data.aircraftModel, data.registration,
                        observed?.let { pulseTime(it, zone) }, radar?.source).joinToString(" · "),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!expanded || data == null) return@Column
            RadarArtwork(flight.aircraftTypeCode, data.aircraftModel)
            if (margin != null && start != null && stand != null) {
                Text(label("stand") + " " + pulseTime(stand, zone) + "  >  " +
                    strings.text(UiTextAviation.PULSE_SCHEDULED) + " " + pulseTime(start, zone) + " · " + zone)
                if (turn != null) Text(label("turn") + " " + turn.range.first + "–" + turn.range.last + " min")
                StandBar(margin.available, turn)
            } else Text(label("missing"))
            data.forecast?.takeIf { fresh && now - it.issued in 0 until 300000L }?.let {
                Text(strings.text(UiTextAviation.PULSE_FORECAST) + " · " + pulseTime(it.departure, zone),
                    Modifier.testTag("pulse-forecast"), style = MaterialTheme.typography.titleMedium)
            }
            val own = flight.originIata.orEmpty() to flight.destinationIata.orEmpty()
            var selectedIndex by remember(session, flight.id, data.assignmentRevision, legs.map { it.number }) {
                mutableStateOf(if (inbound != null) 1 else 0)
            }
            var more by remember(session, flight.id, data.assignmentRevision) { mutableStateOf(false) }
            val routes = listOf(own) + legs.map { it.from to it.to }
            val focused = routes.getOrNull(selectedIndex) ?: own
            val airspace = RouteAirspace.current
            val map = remember(routes, airports, airspace) {
                FlightRouteMapBuilder.build(routes.map { FlightRouteInput("PLANNED", it.first, it.second) },
                    airspace = airspace, coordinateOf = { code -> airports[code]?.let {
                        GeoCoordinate.fromNullable(it.latitude, it.longitude)
                    } })
            }
            val timeline: @Composable () -> Unit = {
                Column {
                    TextButton({ selectedIndex = 0 }, Modifier.heightIn(min = 48.dp).semantics { selected = selectedIndex == 0 }.testTag("radar-own"), shape = MaterialTheme.shapes.small) {
                        Text(label("own") + " · " + flight.flightNumber + " · " + own.first + "  >  " + own.second,
                            color = if (selectedIndex == 0) colors.primary else colors.onSurface,
                            textDecoration = if (selectedIndex == 0) TextDecoration.Underline else null)
                    }
                    legs.take(if (more) 5 else 2).forEachIndexed { index, leg ->
                        val where = airports[leg.to]?.timeZoneId ?: "UTC"
                        val at = leg.stand ?: leg.runway ?: leg.scheduledArrival
                        val delta = leg.stand?.let { actual -> leg.scheduledArrival?.let { (actual - it) / 60000 } }
                        val kind = when {
                            leg.stand != null -> label("stand")
                            leg.runway != null -> label("runway")
                            else -> strings.text(UiTextAviation.PULSE_SCHEDULED)
                        }
                        TextButton({ selectedIndex = index + 1 }, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics { selected = selectedIndex == index + 1 }.testTag("radar-leg-$index")) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(leg.number + " · " + port(leg.from) + "  >  " + port(leg.to),
                                    textDecoration = if (selectedIndex == index + 1) TextDecoration.Underline else null,
                                    color = if (selectedIndex == index + 1) colors.primary else colors.onSurface)
                                leg.status?.let { Text(pulseStatus(it, strings), color = colors.onSurfaceVariant) }
                                if (at != null) Text(kind + " " + pulseTime(at, where) + " · " + where +
                                    (delta?.takeIf { it != 0L }?.let { "  " + (if (it > 0) "+" else "") + it + " min" } ?: ""),
                                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant)
                            }
                        }
                    }
                    if (!more && legs.size > 2) TextButton({ more = true }, Modifier.heightIn(min = 48.dp)) {
                        Text(strings.text("entity.set_show_more"))
                    }
                }
            }
            val route: @Composable () -> Unit = {
                if (map.routes.isNotEmpty()) FlightZoomedRouteMap(map, focused.first + "  >  " + focused.second,
                    Modifier.testTag("radar-map-${focused.first}-${focused.second}"), focus = focused)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 740.dp * LocalDensity.current.fontScale) Row {
                    Box(Modifier.weight(1f)) { timeline() }
                    Box(Modifier.weight(1f)) { route() }
                } else Column { timeline(); route() }
            }
            val key = registrationKey(flight.actualAircraftRegistration ?: data.registration)
            val history = remember(session, key) {
                session.history.filter { key != null && it.status == "COMPLETED" &&
                    registrationKey(it.actualAircraftRegistration) == key }.distinctBy { it.id }
                    .sortedByDescending { it.scheduledDepartureInstant?.let(::parseInstantMillis) }
            }
            if (history.isNotEmpty()) {
                var show by remember(key) { mutableStateOf(false) }
                TextButton({ show = !show }, Modifier.heightIn(min = 48.dp)) {
                    Text(label("history") + " · " + history.size + " · " + history.first().routeLabel +
                        " · " + history.first().scheduledDepartureLocal.orEmpty().take(10))
                }
                if (show) history.forEach { past ->
                    TextButton({ open?.invoke(past.id) }, enabled = open != null, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(past.flightNumber + " · " + past.routeLabel + " · " + past.scheduledDepartureLocal.orEmpty().take(10))
                    }
                }
            }
        }
    }
}

@Composable
private fun StandBar(available: Long, turn: PulseDuration?) {
    val colors = MaterialTheme.colorScheme
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(24.dp)) {
        val left = minOf(0L, available)
        val right = maxOf(1L, available, turn?.range?.last?.toLong() ?: 0L)
        fun x(value: Long) = 4.dp.toPx() + (size.width - 8.dp.toPx()) * (value - left) / (right - left)
        fun point(value: Long) = androidx.compose.ui.geometry.Offset(x(value), size.height / 2)
        drawLine(colors.onSurfaceVariant, point(left), point(right), 2.dp.toPx())
        if (turn != null) drawLine(colors.primary, point(turn.range.first.toLong()), point(turn.range.last.toLong()), 9.dp.toPx())
        drawCircle(colors.onSurface, 4.dp.toPx(), point(0))
        drawLine(colors.onSurface, androidx.compose.ui.geometry.Offset(x(available), 0f),
            androidx.compose.ui.geometry.Offset(x(available), size.height), 3.dp.toPx())
    }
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

@Composable
internal fun rememberRadarExpansion(flight: SavedFlightOption, blocked: Boolean): Pair<Boolean, (Boolean) -> Unit> {
    val session = LocalPulseSession.current
    val detail = session?.get(flight)?.detail
    val eligible = !blocked && detail != null && flight.actualDepartureLocal == null && !flight.dateOnly &&
        detail.operationalStatus !in setOf("DEPARTED", "CANCELLED", "DIVERTED", "RETURNED", "ARRIVED")
    var expanded by remember(session, flight.id, flight.rowVersion, detail?.assignmentRevision, detail?.registration, eligible) {
        mutableStateOf(false)
    }
    return (eligible && expanded) to { expanded = it }
}
