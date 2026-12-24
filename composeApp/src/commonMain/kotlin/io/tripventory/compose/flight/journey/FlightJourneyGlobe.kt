package io.tripventory.compose.flight.journey

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiStrings
import io.tripventory.compose.globe.GlobeAircraft
import io.tripventory.compose.globe.GlobeAircraftShape
import io.tripventory.compose.globe.GlobeCameraMode
import io.tripventory.compose.globe.GlobeCameraState
import io.tripventory.compose.globe.GlobeCanvas
import io.tripventory.compose.globe.GlobeFraming
import io.tripventory.compose.globe.GlobeMarker
import io.tripventory.compose.globe.GlobeMarkerKind
import io.tripventory.compose.globe.GlobeRoute
import io.tripventory.compose.globe.GlobeRouteFilm
import io.tripventory.compose.globe.GlobeRouteKind
import io.tripventory.compose.globe.GlobeScene
import io.tripventory.compose.globe.GlobeStyle
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteGeometry
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.journey.FlightJourneyPhase
import io.tripventory.shared.flight.journey.PositionSource
import kotlin.time.Instant

/** What the journey screen already worked out for this instant; the globe derives no flight facts of its own. */
internal class JourneyGlobeInput(
    val journey: FlightJourneyDto,
    val source: PositionSource,
    val isSynthetic: Boolean,
    val aircraftPosition: GeoCoordinate?,
    val aircraftHeading: Double?,
    val flownSegments: List<List<GeoCoordinate>>,
    val inGap: Boolean,
    /** From [journeyGlobeInstant]; null when day and night are switched off or the instant is unknown. */
    val sunEpochMs: Long?,
)

private fun FlightJourneyAirportDto?.vector(): GlobeVector? =
    this?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }?.let(GlobeVector::of)

/**
 * The moment the globe depicts, or null when the flight gives no usable time. A finished flight is lit as it was then,
 * not as the Earth is now. [replayProgress] is null outside replay.
 */
internal fun journeyGlobeInstant(journey: FlightJourneyDto, replayRecordedAtUtc: String?, replayProgress: Double?, ageSeconds: Long): Long? {
    fun millis(value: String?) = value?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }
    millis(replayRecordedAtUtc)?.let { return it }
    val departure = millis(journey.actualDepartureUtc ?: journey.revisedDepartureUtc ?: journey.scheduledDepartureUtc)
    val arrival = millis(journey.actualArrivalUtc ?: journey.revisedArrivalUtc ?: journey.scheduledArrivalUtc)
    if (replayProgress != null) {
        if (departure == null || arrival == null || arrival <= departure) return null
        return departure + ((arrival - departure) * replayProgress.coerceIn(0.0, 1.0)).toLong()
    }
    val finished = parseJourneyPhase(journey.phase) == FlightJourneyPhase.LANDED ||
        parsePositionSource(journey.positionSource) in setOf(PositionSource.RECORDED_TRAJECTORY, PositionSource.ESTIMATED_HISTORICAL_ROUTE)
    return if (finished) arrival else millis(journey.evaluatedAtUtc)?.plus(ageSeconds * 1000)
}

/** Only recorded or tracked positions may look recorded. Synthetic and schedule-based lines are always estimates. */
internal fun journeyFlownKind(source: PositionSource, isSynthetic: Boolean): GlobeRouteKind = when {
    isSynthetic -> GlobeRouteKind.ESTIMATED
    source == PositionSource.LIVE_OBSERVED -> GlobeRouteKind.LIVE
    source == PositionSource.LAST_KNOWN || source == PositionSource.RECORDED_TRAJECTORY -> GlobeRouteKind.RECORDED
    else -> GlobeRouteKind.ESTIMATED
}

internal fun journeyGlobeScene(input: JourneyGlobeInput, territoryNames: Map<String, String> = emptyMap()): GlobeScene {
    val journey = input.journey
    val origin = journey.origin.vector()
    val planned = journey.destination.vector()
    val destination = effectiveDestination(journey).vector()
    val diverted = journey.actualDestination != null && planned != null && destination != planned
    val kind = journeyFlownKind(input.source, input.isSynthetic)
    fun arc(from: GeoCoordinate, to: GeoCoordinate) = FlightRouteGeometry.greatCircle(from, to, maxStepDegrees = 2.0).map(GlobeVector::of)

    val routes = buildList {
        if (diverted && origin != null) add(GlobeRoute(arc(origin.toCoordinate(), planned.toCoordinate()), GlobeRouteKind.ORIGINAL_PLAN))
        val flown = input.flownSegments.filter { it.isNotEmpty() }
        for (segment in flown) if (segment.size > 1) add(GlobeRoute(segment.map(GlobeVector::of), kind))
        // The straight link across missing telemetry says only that both ends belong to the same flight.
        flown.zipWithNext { before, after -> add(GlobeRoute(listOf(GlobeVector.of(before.last()), GlobeVector.of(after.first())), GlobeRouteKind.MISSING_TELEMETRY)) }
        val here = input.aircraftPosition ?: origin?.toCoordinate()?.takeIf { flown.isEmpty() }
        if (!input.inGap && here != null && destination != null) {
            val rest = arc(here, destination.toCoordinate())
            if (rest.size > 1 && GlobeVector.angle(rest.first(), rest.last()) > 1e-4) add(GlobeRoute(rest, GlobeRouteKind.REMAINING))
        }
    }
    val markers = buildList {
        origin?.let { add(GlobeMarker(it, GlobeMarkerKind.ORIGIN, journey.origin?.iataCode)) }
        destination?.let { add(GlobeMarker(it, GlobeMarkerKind.DESTINATION, effectiveDestination(journey)?.iataCode)) }
        if (diverted) add(GlobeMarker(planned, GlobeMarkerKind.ABANDONED, journey.destination?.iataCode))
    }
    val aircraft = input.aircraftPosition?.let { at ->
        val position = GlobeVector.of(at)
        // Without a reported heading the nose follows the way to the destination, as on the flat map's route.
        val heading = input.aircraftHeading ?: destination?.takeIf { GlobeVector.angle(position, it) > 1e-4 }
            ?.let { FlightJourneyEngine.interpolateGreatCircle(at, it.toCoordinate(), 0.0).second } ?: 0.0
        GlobeAircraft(position, heading, GlobeAircraftShape.forIcao(journey.aircraftTypeCode), kind == GlobeRouteKind.LIVE)
    }
    return GlobeScene(
        routes, markers, aircraft,
        subsolarPoint = input.sunEpochMs?.let { GlobeVector.of(FlightJourneyEngine.subsolarPoint(it)) },
        territoryNames = territoryNames,
    )
}

/** Points the whole-route view must contain: both itineraries and every recorded position. */
internal fun journeyGlobeFocus(journey: FlightJourneyDto, route: List<GeoCoordinate>, track: List<GeoCoordinate>): List<GlobeVector> {
    val points = route + track + listOfNotNull(journey.origin, journey.destination, journey.actualDestination)
        .mapNotNull { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
    return points.map(GlobeVector::of)
}

/** Three-dimensional counterpart of [LiveFlightMapCanvas], driven by the same screen state. */
@Composable
internal fun FlightJourneyGlobe(
    input: JourneyGlobeInput,
    route: List<GeoCoordinate>,
    track: List<GeoCoordinate>,
    camera: GlobeCameraState,
    style: GlobeStyle,
    onStyleUnavailable: () -> Unit,
    cameraMode: JourneyCameraMode,
    onCameraMode: (JourneyCameraMode) -> Unit,
    replayProgress: Double?,
    reducedMotion: Boolean,
    description: String,
    strings: UiStrings,
    modifier: Modifier = Modifier,
) {
    var names by remember(strings.language) { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(strings.language) {
        TerritoryNames.ensureLoaded(strings.language)
        names = TerritoryNames.allFor(strings.language)
    }
    val scene = remember(input, names) { journeyGlobeScene(input, names) }
    val focus = remember(input.journey.origin, input.journey.destination, input.journey.actualDestination, route, track) {
        journeyGlobeFocus(input.journey, route, track)
    }
    val filming = cameraMode == JourneyCameraMode.CINEMATIC && replayProgress != null && scene.aircraft != null
    val radians = remember(route) { route.zipWithNext { a, b -> GlobeVector.angle(GlobeVector.of(a), GlobeVector.of(b)) }.sum() }

    Box(modifier.fillMaxSize()) {
        GlobeCanvas(
            scene = scene,
            camera = camera,
            mode = when (cameraMode) {
                JourneyCameraMode.FREE_EXPLORE -> GlobeCameraMode.FREE
                JourneyCameraMode.FIT_ROUTE -> GlobeCameraMode.FIT
                JourneyCameraMode.FOLLOW_AIRCRAFT -> GlobeCameraMode.FOLLOW
                JourneyCameraMode.CHASE_AIRCRAFT -> GlobeCameraMode.CHASE
                JourneyCameraMode.CINEMATIC -> if (filming) GlobeCameraMode.SCRIPT else GlobeCameraMode.FIT
            },
            focus = focus,
            description = description,
            insets = OVERLAY_INSETS,
            style = style,
            onStyleUnavailable = onStyleUnavailable,
            reducedMotion = reducedMotion,
            easeAircraft = replayProgress == null,
            script = if (!filming) null else ({
                val aircraft = camera.aircraft ?: scene.aircraft
                GlobeFraming.fit(focus, camera.viewport)?.let { overview ->
                    aircraft?.let { GlobeRouteFilm(overview, radians).poseAt(replayProgress ?: 0.0, it.position, it.headingDegrees) }
                }
            }),
            onUserMove = { onCameraMode(JourneyCameraMode.FREE_EXPLORE) },
            modifier = Modifier.testTag("flight-journey-map"),
        )
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (input.aircraftPosition != null) {
                GlobeControl(JourneyGlobeIcons.Chase, strings.text(UiTextFlightJourney.CHASE), "journey-control-chase",
                    cameraMode == JourneyCameraMode.CHASE_AIRCRAFT) { onCameraMode(JourneyCameraMode.CHASE_AIRCRAFT) }
                GlobeControl(TripventoryIcons.MyLocation, strings.text(UiTextFlightJourney.FOLLOW), "journey-control-follow",
                    cameraMode == JourneyCameraMode.FOLLOW_AIRCRAFT) { onCameraMode(JourneyCameraMode.FOLLOW_AIRCRAFT) }
            }
            GlobeControl(TripventoryIcons.CenterFocusStrong, strings.text(UiTextFlightJourney.FIT_ROUTE), "journey-control-fit-route",
                cameraMode == JourneyCameraMode.FIT_ROUTE) { onCameraMode(JourneyCameraMode.FIT_ROUTE) }
        }
    }
}

/** Space the overlays take from the globe: header and view options above, camera buttons at the end, telemetry below. */
private val OVERLAY_INSETS = PaddingValues(start = 12.dp, top = 132.dp, end = 60.dp, bottom = 64.dp)
