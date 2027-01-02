package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.globe.*
import io.tripventory.compose.map.FlightMapZoom
import io.tripventory.compose.map.FlightRouteGlobe
import io.tripventory.compose.map.FlightZoomedRouteMap
import io.tripventory.compose.map.flightRouteGlobeScene
import io.tripventory.shared.api.RadarLegDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.*
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import kotlinx.coroutines.delay

/** Newest first. A planned intermediate leg must not hide an aircraft already in flight. */
private fun activeLeg(legs: List<RadarLegDto>, now: Long): RadarLegDto? {
    val flying = legs.filter { it.status == "DEPARTED" }.singleOrNull() ?: return null
    if (legs.takeWhile { it !== flying }.any { it.status !in setOf("SCHEDULED", "CANCELLED") }) return null
    return flying.takeUnless { it.runway?.let { time -> time <= now } == true }
}

internal fun currentRadarLeg(legs: List<RadarLegDto>, now: Long): RadarLegDto? {
    val flying = activeLeg(legs, now) ?: return null
    val fix = flying.position ?: return null
    if (fix.reportedAt > now || now - fix.reportedAt !in 0L until 300000L ||
        GeoCoordinate.fromNullable(fix.latitude, fix.longitude) == null) return null
    return flying
}

internal fun radarAhead(
    legs: List<RadarLegDto>, own: Pair<String, String>, start: Long?, now: Long,
): List<String> {
    val active = activeLeg(legs, now)
    if (active == null && legs.any { it.status == "DEPARTED" }) return emptyList()
    val result = mutableListOf<String>()
    if (active != null) result.add(active.to)
    val next = legs.takeWhile { it !== active && it.status != "ARRIVED" }.asReversed()
    for (leg in next) {
        val scheduled = leg.status == "SCHEDULED" && (leg.departure ?: 0) > now
        val expected = leg.status == null && (leg.stand ?: 0) > now
        if (!scheduled && !expected) return result
        if (result.isEmpty()) result.add(leg.from)
        if (result.last() != leg.from) return result
        result.add(leg.to)
    }
    if (start != null && start > now) {
        if (result.isEmpty() && legs.firstOrNull()?.to == own.first) result.add(own.first)
        if (result.lastOrNull() == own.first) result.add(own.second)
    }
    return result
}

internal fun radarGlobeScene(
    map: FlightRouteMap, selected: Pair<String, String>, flying: RadarLegDto?, code: String?, airspace: FlightAirspace?,
    onward: List<String> = emptyList(),
): GlobeScene {
    val initial = flightRouteGlobeScene(map)
    val base = initial.copy(declutterStops = true, markers = initial.markers.sortedBy {
        when (it.label) {
            selected.first, selected.second -> 0
            flying?.from, flying?.to -> 1
            else -> 2
        }
    })
    val lines = base.routes.mapIndexed { index, line ->
        val route = map.routes[index]
        val pair = route.originIata to route.destinationIata
        when {
            flying != null && setOf(pair.first, pair.second) == setOf(flying.from, flying.to) ->
                line.copy(kind = GlobeRouteKind.MISSING_TELEMETRY)
            pair == selected || pair == (selected.second to selected.first) -> line
            onward.zipWithNext().any { it == pair || it == (pair.second to pair.first) } ->
                line.copy(kind = GlobeRouteKind.ONWARD)
            else -> line.copy(kind = GlobeRouteKind.CONTEXT_ESTIMATE)
        }
    }
    val fix = flying?.position ?: return base.copy(routes = lines)
    val here = GeoCoordinate.fromNullable(fix.latitude, fix.longitude) ?: return base.copy(routes = lines)
    val destination = map.airports[flying.to]
    val heading = fix.heading?.takeIf { it in 0.0..360.0 } ?: destination?.takeIf { it != here }?.let {
        FlightJourneyEngine.interpolateGreatCircle(here, it, 0.0).second
    } ?: 0.0
    val plane = GlobeAircraft(GlobeVector.of(here), heading, GlobeAircraftShape.forIcao(code), live = true)
    // Reuse route policy from the actual fix. There is no telemetry between the origin and this point.
    val remaining = if (destination == null || destination == here) emptyList() else {
        val path = FlightRouteMapBuilder.build(listOf(FlightRouteInput("PLANNED", flying.from, flying.to)),
            airspace = airspace) { if (it == flying.from) here else destination }
        flightRouteGlobeScene(path).routes.map { it.copy(kind = GlobeRouteKind.REMAINING) }
    }
    return base.copy(routes = lines + remaining, aircraft = plane)
}

/** Keep the selected route visible if the complete rotation extends past the horizon. */
internal fun radarGlobeFocus(scene: GlobeScene): List<GlobeVector> {
    val all = scene.routes.flatMap { it.points } + listOfNotNull(scene.aircraft?.position)
    if ((GlobeVector.boundingCap(all)?.second ?: 0.0) < 1.0) return all
    val selected = scene.routes.firstOrNull { it.kind == GlobeRouteKind.ESTIMATED }
    return selected?.points ?: scene.routes.firstOrNull { it.kind == GlobeRouteKind.REMAINING }?.points
        ?: scene.aircraft?.let { listOf(it.position) } ?: all
}

@Composable
internal fun RadarRange(count: Int, limit: Int, change: (Int) -> Unit) {
    if (count < 2) return
    FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(LocalUiStrings.current.text("flight.radar_recent"), Modifier.padding(end = 4.dp),
            style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (n in listOf(1, 3, 5).map { minOf(it, count) }.distinct()) {
                val active = n == minOf(count, limit)
                FilterChip(selected = active, onClick = { change(n) }, label = { Text(n.toString()) },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("radar-range-$n").semantics { selected = active })
            }
        }
    }
}

@Composable
internal fun RadarMap(
    map: FlightRouteMap, focused: Pair<String, String>, legs: List<RadarLegDto>, code: String?,
    fresh: Boolean, now: Long, zone: String, own: Pair<String, String>, start: Long?,
    assignedAt: Long?, routeFresh: Boolean, selectedLeg: RadarLegDto?,
) {
    val strings = LocalUiStrings.current
    fun label(key: String) = strings.text("flight.radar_" + key)
    val airspace = RouteAirspace.current
    val fixTime = legs.singleOrNull { it.status == "DEPARTED" }?.position?.reportedAt
    val clock = LocalPulseNow.current
    val foreground = rememberMotionAppLifecycle().current
    // The minute boundary belongs to the measurement, not to the wall clock.
    var measuredNow by remember(fixTime, assignedAt, foreground) { mutableLongStateOf(clock()) }
    LaunchedEffect(fixTime, assignedAt, foreground) {
        while (foreground.inForeground && fixTime != null) {
            val current = clock()
            val nextAge = nextRadarMinute(fixTime, current)
            val expiry = assignedAt?.plus(300000L)?.takeIf { it > current }
            delay(minOf(nextAge, expiry ?: Long.MAX_VALUE) - current)
            measuredNow = clock()
        }
    }
    val at = maxOf(now, measuredNow)
    val assigned = assignedAt != null && at - assignedAt in 0 until 300000L
    val flying = if (fresh && assigned && foreground.inForeground) currentRadarLeg(legs, at) else null
    val ahead = if (routeFresh && assigned) radarAhead(legs, own, start, at) else emptyList()
    val scene = remember(map, focused, flying, code, airspace, ahead) {
        radarGlobeScene(map, focused, flying, code, airspace, ahead)
    }
    val fix = flying?.position
    fun age(stamp: Long) = if (at - stamp < 60000) strings.text("cp.time.now") else strings.text("flight.radar_age", (at - stamp) / 60000L)
    fun local(stamp: Long) = pulseTime(stamp, zone).let { value ->
        val formatted = if (zone == "UTC") value.removeSuffix(" UTC") + " UTC" else value
        if (formatted.take(10) == pulseTime(at, zone).take(10)) formatted.substringAfter(' ') else formatted
    }
    val occurrence = selectedLeg?.number ?: label("own")
    // The same designator can fly the same pair twice. Both references come
    // from this snapshot, so only the exact selected leg owns the fix.
    val owner = if (flying == null || flying === selectedLeg) "" else
        " · " + flying.number + " · " + flying.from + " – " + flying.to +
            (flying.departure?.let { " · " + pulseTime(it, zone) } ?: "")
    val position = when {
        fix != null -> label("fix") + "  " + local(fix.reportedAt) + " · " + age(fix.reportedAt) + owner
        fixTime != null && fixTime <= at && at - fixTime >= 300000 ->
            label("old_fix") + "  " + local(fixTime) + " · " + age(fixTime)
        legs.none { it.status == "DEPARTED" } -> ""
        else -> label("no_fix")
    }
    val description = occurrence + "  ·  " + focused.first + " – " + focused.second
    val mapDescription = if (position.isEmpty()) description else "$description · $position"
    var flat by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    val expandFocus = remember { FocusRequester() }
    val manager = androidx.compose.ui.platform.LocalFocusManager.current
    val flatFocus = remember { FocusRequester() }
    var restoreFocus by remember { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(full, flat) {
        if (!full && !flat) {
            restoreFocus?.requestFocus()
            restoreFocus = null
        }
    }
    Column(Modifier.fillMaxWidth().testTag("radar-map-${focused.first}-${focused.second}"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(occurrence, Modifier.testTag("radar-occurrence"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(focused.first, style = MaterialTheme.typography.titleSmall)
                Icon(TripventoryIcons.Flight, null, Modifier.size(16.dp).graphicsLayer { rotationZ = 90f })
                Text(focused.second, style = MaterialTheme.typography.titleSmall)
            }
        }
        Text(label("estimate"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (position.isNotEmpty()) Text(position, Modifier.testTag("radar-position"), style = MaterialTheme.typography.labelLarge,
            color = if (fix == null) MaterialTheme.colorScheme.onSurfaceVariant else TripventorySemanticColors.onSuccessContainer)
        if (ahead.isNotEmpty()) Text(label("ahead") + "  " + ahead.joinToString(" – "), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary)
        if (full) {
            FlightRouteGlobe(map, mapDescription, radarScene = scene) {
                manager.clearFocus(force = true)
                restoreFocus = expandFocus
                full = false
            }
        } else if (flat) {
            FlightZoomedRouteMap(map, mapDescription, focus = focused,
                measurement = fix?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) },
                heading = scene.aircraft?.headingDegrees, openGlobe = {
                    manager.clearFocus(force = true)
                    restoreFocus = flatFocus
                    flat = false
                })
        } else {
            val camera = remember(map, focused) { GlobeCameraState() }
            var mode by remember(camera) { mutableStateOf(GlobeCameraMode.FIT) }
            val focus = remember(scene) { radarGlobeFocus(scene) }
            Box(Modifier.fillMaxWidth().height(302.dp).clip(MaterialTheme.shapes.medium)) {
                GlobeCanvas(scene, camera, mode, focus, mapDescription,
                    Modifier.fillMaxSize().testTag("radar-globe"), PaddingValues(18.dp, 44.dp, 18.dp, 66.dp),
                    easeAircraft = false, reducedMotion = true, onUserMove = { mode = GlobeCameraMode.FREE })
                if (scene.aircraft != null) FilledTonalIconButton({ mode = GlobeCameraMode.FOLLOW },
                    Modifier.align(Alignment.TopStart).size(48.dp).testTag("radar-locate")) {
                    Icon(TripventoryIcons.Flight, position, Modifier.graphicsLayer { rotationZ = 45f })
                }
                FilledTonalIconButton({
                    manager.clearFocus(force = true)
                    full = true
                }, Modifier.align(Alignment.TopEnd).size(48.dp).focusRequester(expandFocus).testTag("radar-expand")) {
                    Icon(TripventoryIcons.Expand, strings.text("flight.radar_full"))
                }
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton({
                        manager.clearFocus(force = true)
                        flat = true
                    }, Modifier.heightIn(min = 48.dp).focusRequester(flatFocus).testTag("radar-flat")) { Text("2D") }
                    FlightMapZoom("radar-zoom", { if (camera.zoom(it)) mode = GlobeCameraMode.FREE },
                        { mode = GlobeCameraMode.FIT })
                }
            }
        }
    }
}

internal fun nextRadarMinute(stamp: Long, now: Long): Long =
    if (now < stamp) stamp else stamp + ((now - stamp) / 60000L + 1L) * 60000L
