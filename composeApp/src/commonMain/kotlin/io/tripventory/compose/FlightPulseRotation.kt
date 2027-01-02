package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import io.tripventory.shared.api.RadarLegDto
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis
import io.tripventory.shared.flight.*
import kotlin.time.Instant
import kotlin.time.Duration.Companion.seconds

internal fun pulseTime(value: Long, zone: String): String {
    val instant = Instant.fromEpochMilliseconds(value)
    // The existing airport bridge also resolves named zones in browsers without a bundled tzdb.
    val offset = airportOffsetAt(instant, zone)
    val local = instant + (offset?.totalSeconds ?: 0).seconds
    return local.toString().take(16).replace('T', ' ') + if (offset == null) " UTC" else ""
}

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

internal fun SavedFlightOption.disputes(data: io.tripventory.shared.api.FlightDetailTimesDto?) =
    data?.radarMatch in setOf("SCHEDULE", "MARKETING") || (actualAircraftRegistration != null &&
        data?.registration != null && registrationKey(actualAircraftRegistration) != registrationKey(data.registration))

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
    val offline = LocalOffline.current
    val foreground = io.tripventory.compose.motion.rememberMotionAppLifecycle().current
    val clock = LocalPulseNow.current
    val observedClock = data?.radar?.observed ?: latest?.received
    val deadlines = listOfNotNull(latest?.received, data?.assignedAt, data?.radar?.observed,
        data?.radar?.inboundLeg()?.updated, data?.forecast?.issued).map { it + 300000L } +
        listOfNotNull(data?.radar?.historyUntil, data?.radar?.inboundLeg()?.stand?.plus(21600001L))
    var checked by remember(deadlines, foreground) { mutableLongStateOf(clock()) }
    LaunchedEffect(deadlines, foreground) {
        if (foreground.inForeground) for (stamp in deadlines.distinct().sorted()) {
            kotlinx.coroutines.delay((stamp - clock()).coerceAtLeast(0))
            checked = clock()
        }
    }
    LaunchedEffect(observedClock, foreground, offline) {
        while (offline && foreground.inForeground && observedClock != null) {
            val current = clock()
            kotlinx.coroutines.delay(nextRadarMinute(observedClock, current) - current)
            checked = clock()
        }
    }
    val now = maxOf(checked, pulseClock())
    val radar = data?.radar?.takeIf { now < (it.historyUntil ?: Long.MAX_VALUE) }
    val observed = radar?.observed ?: latest?.received
    val disputed = flight.disputes(data)
    val conflict = disputed || radar?.reason == "CONFLICT"
    val assignment = data?.assignedAt ?: latest?.received
    val assigned = radar?.reason != "HISTORY" && !(data?.radar != null && radar == null) && !conflict && data?.registration != null && assignment != null &&
        now - assignment in 0 until 300000L && radar?.reason != "HISTORY"
    val allLegs = radar?.legs.orEmpty().ifEmpty {
        data?.takeIf { it.radar == null || radar != null }?.rotations.orEmpty().map {
            RadarLegDto(it.number, it.from, it.to, departure = null, scheduledArrival = it.scheduledStand, stand = it.expectedStand)
        }
    }.asReversed()
    val candidate = if (radar == null) allLegs.firstOrNull() else radar.inboundLeg()
    val atStand = candidate?.status == "ARRIVED" && candidate.stand?.let { now - it in 0..21600000L } == true
    val fresh = !offline && !session.failed(flight.id) && !session.pending(flight.id) && data?.assignmentChanged != true && assigned && latest?.fresh(now) == true && observed != null &&
        (atStand || now - observed in 0 until 300000L && candidate?.updated?.let { now - it in 0 until 300000L } != false)
    val inbound = candidate?.takeIf { fresh && radar?.inbound != false && it.to == flight.originIata &&
        (it.stand ?: it.runway ?: it.scheduledArrival ?: now) >= now - 21600000L }
    val start = flight.scheduledDepartureInstant?.let(::parseInstantMillis)
    val zone = flight.departureZone
    fun city(code: String) = airports[code]?.cityName ?: code
    fun label(key: String) = strings.text("flight.radar_$key")
    fun time(value: Long) = pulseTime(value, zone).let {
        if (it.take(10) == pulseTime(start ?: now, zone).take(10)) it.substringAfter(' ') else it
    }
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
        offline -> label("offline")
        session.pending(flight.id) -> label("pending")
        session.failed(flight.id) -> label("error")
        disputed -> label("conflict")
        conflict -> label("legs_conflict")
        data == null && session.hydrated && session.states[flight.id]?.preferences?.enabled != true -> label("disabled")
        data == null || latest?.fresh(now) != true -> label("stale")
        data?.assignmentChanged == true -> label("swap")
        data?.registration == null -> label("waiting")
        radar?.reason in setOf("UNAVAILABLE", "EXPIRED") -> label("error")
        radar?.reason == "STALE" && assigned && radar.active != null -> label("old_status")
        radar?.reason in setOf("HISTORY", "STALE") || !assigned -> label("stale")
        radar?.reason == "UNCERTAIN" -> label("continuation")
        inbound == null -> label("unknown")
        inbound.status == "ARRIVED" && stand != null && stand <= now -> label("parked")
        else -> null
    }
    val canExpand = data != null && !disputed
    val colors = MaterialTheme.colorScheme
    PlatformBackHandler(expanded) { toggle(false) }
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent {
            if (expanded && it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                toggle(false)
                true
            } else false
        }) {
        val type = MaterialTheme.typography
        Column(Modifier.background(Brush.verticalGradient(listOf(colors.primaryContainer.copy(.52f),
            colors.surfaceContainerLow), endY = with(LocalDensity.current) { 240.dp.toPx() }))
            .padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
            Column(Modifier.fillMaxWidth().testTag("pulse-rotation")
                .semantics { if (canExpand) stateDescription = label(if (expanded) "expanded" else "collapsed") }
                .clickable(enabled = canExpand, role = Role.Button) { toggle(!expanded) }
                .padding(top = 4.dp)) {
                RadarHeading(strings.text(UiTextAviation.PULSE_ROTATION), expanded, canExpand)
                val summary: @Composable () -> Unit = {
                    Column {
                        if (headline != null) Text(headline, style = type.titleLarge,
                            color = if (data?.assignmentChanged == true) TripventorySemanticColors.warning else colors.onSurface)
                        else if (inbound != null) {
                            inbound.status?.let { Text(if (it == "DEPARTED") label("airborne") else pulseStatus(it, strings), style = type.labelLarge, color = colors.primary) }
                            RadarEndpoints(inbound.from, inbound.to, ::city)
                        }
                        if (offline && allLegs.isNotEmpty() && observed != null) {
                            val minutes = (now - observed) / 60000L
                            val age = if (minutes > 0) strings.text("flight.radar_age", minutes) else "< 1\u00a0min"
                            Text(label("saved_route") + " · " + age, Modifier.padding(top = 4.dp),
                                style = type.bodyMedium, color = colors.onSurfaceVariant)
                        }
                        if (stand == null) inbound?.runway?.let {
                            RadarMeasure(label("runway"), time(it), colors.onSurface, false)
                        }
                        if (margin != null && stand != null) {
                            val uncertain = range != null && range.first <= 0 && range.last >= 0 && range.first != range.last
                            val caption = label(when {
                                range == null -> "gap"
                                uncertain -> "uncertain"
                                range.last < 0 -> "deficit"
                                else -> "buffer"
                            })
                            val value = when {
                                range == null -> margin.available.toString()
                                uncertain -> "${range.first}…+${range.last}"
                                range.last < 0 -> kotlin.math.abs(requireNotNull(margin.typical)).toString()
                                else -> (if ((margin.typical ?: 0) > 0) "+" else "") + margin.typical
                            }
                            val ink = when {
                                range == null -> colors.onSurface
                                uncertain || range.last < 0 -> TripventorySemanticColors.warning
                                else -> TripventorySemanticColors.onSuccessContainer
                            }
                            Spacer(Modifier.height(16.dp))
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                                val required = measurer.measure("$value\u00a0min", type.headlineSmall, softWrap = false).size.width
                                val available = with(LocalDensity.current) { (maxWidth - 8.dp).toPx() * 1.2f / 2.2f }
                                if (required + 2 > available || maxWidth < 245.dp * LocalDensity.current.fontScale) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    RadarMeasure(label("stand"), (if (atStand) "" else "~") + time(stand), colors.onSurface, false)
                                    RadarMeasure(caption, "$value\u00a0min", ink, false)
                                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.weight(1f)) { RadarMeasure(label("stand"), (if (atStand) "" else "~") + time(stand), colors.onSurface, false) }
                                    Box(Modifier.weight(1.2f), contentAlignment = Alignment.TopEnd) {
                                        RadarMeasure(caption, "$value\u00a0min", ink, true)
                                    }
                                }
                            }
                        }
                    }
                }
                val profile: @Composable () -> Unit = {
                    if (!disputed && data != null && data.registration != null && expanded) {
                        RadarProfile(flight.aircraftTypeCode, data.aircraftModel, data.registration)
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (canExpand && expanded && data?.registration != null && maxWidth >= 620.dp * LocalDensity.current.fontScale)
                        Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { summary() }
                            Box(Modifier.weight(1.15f)) { profile() }
                        }
                    else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        summary()
                        profile()
                    }
                }
                if (data?.assignmentChanged == true && !disputed) Text(label("swap_note"),
                    Modifier.padding(top = 6.dp), style = type.bodyMedium, color = colors.onSurfaceVariant)
                if (data != null && !disputed) {
                    val info = listOfNotNull(data.aircraftModel.takeUnless { expanded && data.registration != null },
                        data.registration.takeUnless { expanded },
                        observed?.let {
                            val age = (now - it) / 60000L
                            if (age > 0) strings.text("flight.radar_age", age)
                            else listOfNotNull(radar?.source, time(it)).joinToString(" · ")
                        }).joinToString("  ·  ")
                    if (info.isNotEmpty() && !expanded && !(offline && allLegs.isNotEmpty())) Text(info, Modifier.padding(top = 12.dp),
                        color = colors.onSurfaceVariant, style = type.bodySmall)
                }
            }
            if (!expanded || data == null || disputed) return@Column
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = colors.outlineVariant)
            Spacer(Modifier.height(12.dp))
            if (margin != null && start != null && stand != null) {
                val planned = strings.text(UiTextAviation.PULSE_SCHEDULED)
                val date = pulseTime(start, zone).substringBefore(' ')
                val departure = if (date == pulseTime(stand, zone).substringBefore(' ')) time(start) else pulseTime(start, zone)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (turn != null) Text(label("gap") + "  " + margin.available + "\u00a0min", Modifier.padding(end = 8.dp), style = type.labelLarge)
                    Text("$planned  $departure", style = type.labelLarge)
                }
                if (turn != null) StandBar(margin.available, turn)
                if (turn != null) Text(label("turn") + "  " + turn.range.first + "–\u2060" + turn.range.last + "\u00a0min",
                    style = type.bodySmall, color = colors.secondary)
            } else if (inbound != null) Text(label("missing"), style = type.bodyMedium, color = colors.secondary)
            Spacer(Modifier.height(12.dp))
            data.forecast?.takeIf { fresh && inbound != null && now - it.issued in 0 until 300000L }?.let {
                Text(strings.text(UiTextAviation.PULSE_FORECAST) + " · " + pulseTime(it.departure, zone),
                    Modifier.testTag("pulse-forecast"), style = MaterialTheme.typography.titleMedium)
            }
            val own = flight.originIata.orEmpty() to flight.destinationIata.orEmpty()
            var limit by remember(session, flight.id, data.assignmentRevision) { mutableIntStateOf(3) }
            val recent = allLegs.filter { it.status == "ARRIVED" }
            val visible = recent.take(limit)
            val legs = allLegs.filter { it !in recent || it in visible }
            var selectedIndex by remember(session, flight.id, data.assignmentRevision, legs.map { listOf(it.number, it.departure, it.from, it.to, it.status) }, inbound?.departure, conflict, radar?.active) {
                val target = inbound ?: radar?.active?.let { radar.legs.getOrNull(it) }?.takeUnless { conflict }
                mutableStateOf(legs.indexOfFirst { it == target } + 1)
            }
            val routes = listOf(own) + legs.map { it.from to it.to }
            val focused = routes.getOrNull(selectedIndex) ?: own
            val chosen = legs.getOrNull(selectedIndex - 1)
            val drawableSelection = chosen?.status !in setOf("CANCELLED", "DIVERTED", "RETURNED")
            val airspace = RouteAirspace.current
            val map = remember(routes, legs, airports, airspace) {
                val drawable = listOf(own) + legs.filter { it.status !in setOf("CANCELLED", "DIVERTED", "RETURNED") }
                    .map { it.from to it.to }
                FlightRouteMapBuilder.build(drawable.map { FlightRouteInput("PLANNED", it.first, it.second) },
                    airspace = airspace, coordinateOf = { code -> airports[code]?.let {
                        GeoCoordinate.fromNullable(it.latitude, it.longitude)
                    } })
            }
            fun cities(from: String, to: String) = listOfNotNull(city(from), city(to)).joinToString(" – ").ifEmpty { null }
            val timeline: @Composable () -> Unit = {
                Column {
                    RadarRow("radar-own", selectedIndex == 0, flight.flightNumber, own.first, own.second,
                        listOfNotNull(label("own"), cities(own.first, own.second)).joinToString("  ·  ")) { selectedIndex = 0 }
                    RadarRange(recent.size, limit) { limit = it }
                    legs.forEachIndexed { index, leg ->
                        val where = airports[leg.to]?.timeZoneId ?: "UTC"
                        val at = leg.stand ?: leg.runway ?: leg.scheduledArrival
                        val delta = leg.stand?.let { actual -> leg.scheduledArrival?.let { (actual - it) / 60000 } }
                        val kind = when {
                            leg.stand != null -> label("stand")
                            leg.runway != null -> label("runway")
                            else -> strings.text(UiTextAviation.PULSE_SCHEDULED)
                        }
                        val details = listOfNotNull(cities(leg.from, leg.to), leg.status?.takeUnless { it == "ARRIVED" && leg.stand != null }?.let { if (it == "DEPARTED") label("airborne") else pulseStatus(it, strings) },
                            at?.let {
                                val local = pulseTime(it, where)
                                val sameDay = start != null && local.take(10) == pulseTime(start, zone).take(10)
                                val prefix = if (leg.stand != null && leg.status != "ARRIVED") " ~" else " "
                                kind + prefix + if (sameDay) local.substringAfter(' ') else local
                            },
                            where.takeIf { at != null && it != zone && !pulseTime(at, it).endsWith(" UTC") },
                            delta?.takeIf { it != 0L }?.let { (if (it > 0) "+" else "") + it + " min" })
                        RadarRow("radar-leg-$index", selectedIndex == index + 1, leg.number, leg.from, leg.to,
                            details.joinToString(" · ")) { selectedIndex = index + 1 }
                    }
                }
            }
            val route: @Composable () -> Unit = {
                if (!drawableSelection || focused.first !in map.airports || focused.second !in map.airports)
                    Text(label("no_route"), style = type.bodyMedium, color = colors.onSurfaceVariant)
                else if (map.routes.isNotEmpty()) RadarMap(map, focused, allLegs, flight.aircraftTypeCode,
                    !offline && !session.failed(flight.id) && !session.pending(flight.id) && assigned && !data.assignmentChanged && (radar?.decisionVersion == 0 || radar?.decisionVersion == 1 && radar.active != null),
                    now, if (session.radarUtc) "UTC" else zone, own, start, assignment, inbound != null,
                    chosen)
                chosen?.departure?.let { departure ->
                    val localZone = zone.takeIf { it != "UTC" && !pulseTime(departure, it).endsWith(" UTC") }
                    val utc = session.radarUtc || localZone == null
                    val fix = chosen.position?.reportedAt
                    fun stamp(value: Long) = if (utc) pulseTime(value, "UTC").removeSuffix(" UTC") + "\u00a0UTC" else time(value)
                    Column(Modifier.fillMaxWidth().testTag("radar-times")) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (localZone != null) {
                                FilterChip(selected = !utc, onClick = { session.radarUtc = false }, label = { Text(localZone) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("radar-local"))
                                FilterChip(selected = utc, onClick = { session.radarUtc = true }, label = { Text("UTC") },
                                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("radar-utc"))
                            }
                        }
                        Text(label("scheduled_out") + "  " + stamp(departure), style = type.bodySmall, color = colors.onSurfaceVariant)
                        if (fix != null) Text(label("fix") + "  " + stamp(fix), style = type.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            val key = registrationKey(data.registration).takeUnless { disputed }
            val history = remember(session, key) {
                session.history.filter { key != null && it.status == "COMPLETED" &&
                    registrationKey(it.actualAircraftRegistration) == key }.distinctBy { it.radarEventKey() }
                    .sortedByDescending { it.scheduledDepartureInstant?.let(::parseInstantMillis) }
            }
            val pastFlights: @Composable () -> Unit = {
                if (history.isNotEmpty()) {
                    var show by remember(key) { mutableStateOf(false) }
                    TextButton({ show = !show }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("radar-history"),
                        shape = MaterialTheme.shapes.small) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                // Let the whole count wrap without binding its opening bracket to a long word.
                                Text(label("history") + " (" + history.size + ")")
                                if (!show) Text(history.first().routeLabel + "  ·  " + history.first().scheduledDepartureLocal.orEmpty().take(10),
                                    color = colors.onSurfaceVariant, style = type.bodySmall)
                            }
                            androidx.compose.material3.Icon(if (show) TripventoryIcons.Collapse else TripventoryIcons.Expand,
                                label(if (show) "expanded" else "collapsed"), Modifier.padding(start = 12.dp).size(28.dp))
                        }
                    }
                    if (show) history.forEachIndexed { index, past ->
                        TextButton({ open?.invoke(past.id) }, enabled = open != null, shape = MaterialTheme.shapes.small,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("radar-history-row-$index")) {
                            Text(past.flightNumber + " · " + past.routeLabel + " · " + past.scheduledDepartureLocal.orEmpty().take(10),
                                color = if (open == null) colors.onSurfaceVariant else colors.primary)
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (legs.isEmpty()) Column {
                    if (!data.assignmentChanged && !session.pending(flight.id)) Text(label("unknown_note"),
                        color = colors.onSurfaceVariant, style = type.bodyMedium)
                    pastFlights()
                } else if (maxWidth >= 740.dp * LocalDensity.current.fontScale) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        timeline()
                        pastFlights()
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { route() }
                } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    route()
                    timeline()
                    pastFlights()
                }
            }
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val stamp = observed?.let { pulseTime(it, zone) }
                val age = observed?.takeIf { now - it >= 60000 }?.let { strings.text("flight.radar_age", (now - it) / 60000L) }
                val parts = listOfNotNull(radar?.source, stamp, zone.takeIf { stamp != null && !stamp.endsWith(" UTC") }, age)
                parts.forEachIndexed { index, part ->
                    val separator = if (index > 0 && part != zone) "·  " else ""
                    Text(separator + part, style = type.bodySmall, color = colors.onSurfaceVariant)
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
        val danger = turn != null && available < turn.range.first
        val accent = if (danger) TripventorySemanticColors.warning else colors.primary
        val track = 4.dp.toPx()
        drawLine(colors.outlineVariant, point(left), point(right), track, StrokeCap.Round)
        if (turn != null) {
            drawLine(accent.copy(.45f), point(0), point(turn.range.first.toLong()), track, StrokeCap.Round)
            drawLine(accent, point(turn.range.first.toLong()), point(turn.range.last.toLong()), track * 1.8f, StrokeCap.Round)
        }
        drawCircle(colors.onSurface, track, point(0))
        drawCircle(colors.surfaceContainerLow, track / 2, point(0))
        val end = point(available)
        drawLine(colors.onSurface, end - Offset(0f, track * 1.6f), end + Offset(0f, track * 1.6f),
            2.dp.toPx(), StrokeCap.Round)
    }
}

internal fun SavedFlightOption.radarEventKey(): String {
    val instant = scheduledDepartureInstant?.let(::parseInstantMillis) ?: return id
    if (originIata.isNullOrBlank() || destinationIata.isNullOrBlank() || flightNumber.isBlank()) return id
    return listOf(flightNumber.uppercase().filterNot(Char::isWhitespace), originIata, destinationIata, instant).joinToString("|")
}

@Composable
internal fun PulseMilestones(flight: SavedFlightOption, history: List<SavedFlightOption>, tail: String?, strings: UiStrings) {
    val start = flight.scheduledDepartureInstant?.let(::parseInstantMillis) ?: return
    if (flight.status !in setOf("PLANNED", "COMPLETED") || flight.dateOnly) return
    val previous = remember(history, flight) {
        history.filter { it.id != flight.id && it.status == "COMPLETED" &&
            (it.scheduledDepartureInstant?.let(::parseInstantMillis) ?: Long.MAX_VALUE) < start }.distinctBy { it.radarEventKey() }
    }
    val number = previous.size + 1
    val assigned = flight.actualAircraftRegistration ?: tail
    val last = assigned?.takeIf(String::isNotBlank)?.let { registration ->
        history.filter { it.status == "COMPLETED" && it.id != flight.id &&
            registrationKey(registration) != null && registrationKey(it.actualAircraftRegistration) == registrationKey(registration) }
            .mapNotNull { it.scheduledDepartureInstant?.let(::parseInstantMillis) }.filter { it < start }.maxOrNull()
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
