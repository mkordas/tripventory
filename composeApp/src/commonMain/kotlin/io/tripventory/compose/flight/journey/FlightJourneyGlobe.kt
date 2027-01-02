package io.tripventory.compose.flight.journey

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiStrings
import io.tripventory.compose.aircraft.AircraftActor
import io.tripventory.compose.aircraft.AircraftCast
import io.tripventory.compose.aircraft.AircraftFlights
import io.tripventory.compose.aircraft.AircraftMemoryEffect
import io.tripventory.compose.aircraft.rememberAircraftStudio
import io.tripventory.compose.airlineDepartureDate
import io.tripventory.compose.globe.GlobeAircraft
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
import io.tripventory.compose.globe.GlobeFlag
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
    val flownSource: PositionSource = source,
    val replaying: Boolean = false,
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
    val arrival = millis(journey.actualArrivalUtc ?: journey.revisedArrivalUtc ?: journey.scheduledArrivalUtc)
    // No reliable frame time: never present a guessed terminator as historical evidence.
    if (replayProgress != null) return journeySolarEpochMillis(true, replayRecordedAtUtc, journey.evaluatedAtUtc, ageSeconds)
    val finished = parseJourneyPhase(journey.phase) == FlightJourneyPhase.LANDED ||
        parsePositionSource(journey.positionSource) in setOf(PositionSource.RECORDED_TRAJECTORY, PositionSource.ESTIMATED_HISTORICAL_ROUTE)
    return if (finished) arrival else journeySolarEpochMillis(false, null, journey.evaluatedAtUtc, ageSeconds)
}

/** Only recorded or tracked positions may look recorded. Synthetic and schedule-based lines are always estimates. */
internal fun journeyFlownKind(source: PositionSource, isSynthetic: Boolean): GlobeRouteKind = when {
    isSynthetic -> GlobeRouteKind.ESTIMATED
    source == PositionSource.LIVE_OBSERVED -> GlobeRouteKind.LIVE
    source == PositionSource.LAST_KNOWN || source == PositionSource.RECORDED_TRAJECTORY -> GlobeRouteKind.RECORDED
    else -> GlobeRouteKind.ESTIMATED
}

/** @param flagOf flag of an airport by its code; null draws none. */
internal fun journeyGlobeScene(input: JourneyGlobeInput, territoryNames: Map<String, String> = emptyMap(), flagOf: (String) -> GlobeFlag? = { null }, actor: AircraftActor? = null): GlobeScene {
    val journey = input.journey
    val origin = journey.origin.vector()
    val planned = journey.destination.vector()
    val destination = effectiveDestination(journey).vector()
    val diverted = journey.actualDestination != null && planned != null && destination != planned
    val kind = journeyFlownKind(input.flownSource, input.isSynthetic)
    fun arc(from: GeoCoordinate, to: GeoCoordinate) = FlightRouteGeometry.greatCircle(from, to, maxStepDegrees = 2.0).map(GlobeVector::of)

    val routes = buildList {
        if (diverted && origin != null) add(GlobeRoute(arc(origin.toCoordinate(), planned.toCoordinate()), GlobeRouteKind.ORIGINAL_PLAN))
        val flown = input.flownSegments.filter { it.isNotEmpty() }
        for (segment in flown) if (segment.size > 1) add(GlobeRoute(segment.map(GlobeVector::of), kind))
        // The straight link across missing telemetry says only that both ends belong to the same flight.
        flown.zipWithNext { before, after -> add(GlobeRoute(listOf(GlobeVector.of(before.last()), GlobeVector.of(after.first())), GlobeRouteKind.MISSING_TELEMETRY)) }
        val here = input.aircraftPosition ?: origin?.toCoordinate()?.takeIf { flown.isEmpty() }
        if (journeyCanShowRemaining(journey, input.replaying, input.inGap) && here != null && destination != null) {
            val rest = arc(here, destination.toCoordinate())
            if (rest.size > 1 && GlobeVector.angle(rest.first(), rest.last()) > 1e-4) add(GlobeRoute(rest, GlobeRouteKind.REMAINING))
        }
    }
    val markers = buildList {
        origin?.let { add(GlobeMarker(it, GlobeMarkerKind.ORIGIN, journey.origin?.iataCode, journey.origin?.iataCode?.let(flagOf))) }
        destination?.let { add(GlobeMarker(it, GlobeMarkerKind.DESTINATION, effectiveDestination(journey)?.iataCode, effectiveDestination(journey)?.iataCode?.let(flagOf))) }
        if (diverted) add(GlobeMarker(planned, GlobeMarkerKind.ABANDONED, journey.destination?.iataCode, journey.destination?.iataCode?.let(flagOf)))
    }
    val aircraft = input.aircraftPosition?.let { at ->
        val position = GlobeVector.of(at)
        // Without a reported heading the nose follows the way to the destination, as on the flat map's route.
        val heading = input.aircraftHeading?.takeIf { it.isFinite() }?.let(FlightJourneyEngine::normalizeBearing) ?: destination?.takeIf { GlobeVector.angle(position, it) > 1e-4 }
            ?.let { FlightJourneyEngine.interpolateGreatCircle(at, it.toCoordinate(), 0.0).second } ?: 0.0
        GlobeAircraft(position, heading, journeyFlownKind(input.source, input.isSynthetic) == GlobeRouteKind.LIVE, actor)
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

/** The recorded aircraft of the journey in the colours of its airline, or null while its type is not known. */
@Composable
private fun rememberJourneyAircraft(journey: FlightJourneyDto): AircraftActor? {
    val studio = rememberAircraftStudio() ?: return null
    AircraftMemoryEffect()
    return produceState<AircraftActor?>(null, studio, journey.aircraftTypeCode, journey.aircraftRegistration, journey.flightNumber) {
        val date = airlineDepartureDate((journey.actualDepartureUtc ?: journey.scheduledDepartureUtc)?.take(10))
        val look = studio.resolver.flight(journey.aircraftTypeCode, journey.aircraftRegistration,
            AircraftFlights.carrier(studio, null, null, journey.flightNumber.orEmpty(), date), date)?.takeUnless { it.finOnly }
        value = look?.let { AircraftCast.prepare(studio, mapOf("" to it)).actors().getValue("") }
    }.value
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
    insets: PaddingValues = OVERLAY_INSETS,
    flags: Map<String, GlobeFlag> = emptyMap(),
    telemetry: @Composable () -> Unit = {},
) {
    var names by remember(strings.language) { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(strings.language) {
        TerritoryNames.ensureLoaded(strings.language)
        names = TerritoryNames.allFor(strings.language)
    }
    val actor = rememberJourneyAircraft(input.journey)
    val scene = remember(input, names, flags, actor) { journeyGlobeScene(input, names, flags::get, actor) }
    val routeFocus = remember(input.journey.origin, input.journey.destination, input.journey.actualDestination, route, track) {
        journeyGlobeFocus(input.journey, route, track)
    }
    val fallbackFocus = remember(scene.aircraft?.position.takeIf { routeFocus.isEmpty() }) {
        listOfNotNull(scene.aircraft?.position.takeIf { routeFocus.isEmpty() })
    }
    val focus = routeFocus.ifEmpty { fallbackFocus }
    val filming = cameraMode == JourneyCameraMode.CINEMATIC && replayProgress != null && scene.aircraft != null
    val radians = remember(route) { route.zipWithNext { a, b -> GlobeVector.angle(GlobeVector.of(a), GlobeVector.of(b)) }.sum() }

    // Fit only when the itinerary/viewport changes, not for each cinematic frame.
    val filmOverview = remember(focus, camera.viewport, filming) { if (filming && camera.viewport.isUsable) GlobeFraming.fit(focus, camera.viewport) else null }
    val film = remember(filmOverview, radians) { filmOverview?.let { GlobeRouteFilm(it, radians) } }
    val filmPose = remember(film, replayProgress, scene.aircraft, filming) {
        if (filming) scene.aircraft?.let { film?.poseAt(replayProgress ?: 0.0, it.position, it.headingDegrees) } else null
    }

    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    var bottomChromeHeight by remember { mutableStateOf(insets.calculateBottomPadding()) }
    Box(modifier.fillMaxSize()) {
        GlobeCanvas(
            scene = scene,
            camera = camera,
            mode = when (cameraMode) {
                JourneyCameraMode.FREE_EXPLORE -> GlobeCameraMode.FREE
                JourneyCameraMode.FIT_ROUTE -> GlobeCameraMode.FIT
                JourneyCameraMode.OVERVIEW -> GlobeCameraMode.OVERVIEW
                JourneyCameraMode.FOLLOW_AIRCRAFT -> GlobeCameraMode.FOLLOW
                JourneyCameraMode.CHASE_AIRCRAFT -> GlobeCameraMode.CHASE
                JourneyCameraMode.CINEMATIC -> if (filming) GlobeCameraMode.SCRIPT else GlobeCameraMode.FIT
            },
            focus = focus,
            description = description,
            insets = PaddingValues(
                start = insets.calculateStartPadding(direction),
                top = insets.calculateTopPadding(),
                end = insets.calculateEndPadding(direction),
                bottom = maxOf(insets.calculateBottomPadding(), bottomChromeHeight + 8.dp),
            ),
            style = style,
            onStyleUnavailable = onStyleUnavailable,
            reducedMotion = reducedMotion,
            easeAircraft = replayProgress == null,
            scriptPose = filmPose,
            onUserMove = { onCameraMode(JourneyCameraMode.FREE_EXPLORE) },
            modifier = Modifier.testTag("flight-journey-map"),
        )
        var cameraMenuOpen by remember { mutableStateOf(false) }
        val presentMode = cameraMode
        val label = when (presentMode) {
            JourneyCameraMode.CHASE_AIRCRAFT -> UiTextFlightJourney.CHASE
            JourneyCameraMode.FOLLOW_AIRCRAFT -> UiTextFlightJourney.FOLLOW
            JourneyCameraMode.OVERVIEW -> UiTextFlightJourney.WHOLE_EARTH
            JourneyCameraMode.CINEMATIC -> UiTextFlightJourney.CINEMATIC
            JourneyCameraMode.FREE_EXPLORE -> UiTextFlightJourney.FREE_CAMERA
            JourneyCameraMode.FIT_ROUTE -> UiTextFlightJourney.FIT_ROUTE
        }
        // A compact chip shares the bottom row with telemetry even at 360dp.
        // Leave the full natural-language label in accessibility and the menu.
        val shortLabel = when (presentMode) {
            JourneyCameraMode.CHASE_AIRCRAFT -> UiTextFlightJourney.CAMERA_SHORT_CHASE
            JourneyCameraMode.FOLLOW_AIRCRAFT -> UiTextFlightJourney.CAMERA_SHORT_FOLLOW
            JourneyCameraMode.OVERVIEW -> UiTextFlightJourney.CAMERA_SHORT_EARTH
            JourneyCameraMode.CINEMATIC -> UiTextFlightJourney.CAMERA_SHORT_FILM
            JourneyCameraMode.FREE_EXPLORE -> UiTextFlightJourney.CAMERA_SHORT_FREE
            JourneyCameraMode.FIT_ROUTE -> UiTextFlightJourney.CAMERA_SHORT_ROUTE
        }
        val cameraIcon = when (presentMode) {
            JourneyCameraMode.CHASE_AIRCRAFT -> JourneyGlobeIcons.Chase
            JourneyCameraMode.FOLLOW_AIRCRAFT -> TripventoryIcons.MyLocation
            JourneyCameraMode.OVERVIEW -> JourneyGlobeIcons.Earth
            JourneyCameraMode.CINEMATIC -> JourneyGlobeIcons.Film
            else -> TripventoryIcons.CenterFocusStrong
        }
        // Measure the actual camera chip first. The remaining width belongs to
        // telemetry; metrics can wrap rather than lose their units.
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onSizeChanged { bottomChromeHeight = with(density) { it.height.toDp() } }
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f, fill = false)) { telemetry() }
            Spacer(Modifier.width(8.dp))
            Box {
                GlobeMenuButton(cameraIcon, strings.text(shortLabel), strings.text(label), "journey-control-camera",
                    cameraMenuOpen, onClick = { cameraMenuOpen = true })
                DropdownMenu(expanded = cameraMenuOpen, onDismissRequest = { cameraMenuOpen = false }) {
                    @Composable
                    fun ModeItem(mode: JourneyCameraMode, tag: String, key: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
                        DropdownMenuItem(
                            text = { Text(strings.text(key)) },
                            onClick = { cameraMenuOpen = false; onCameraMode(mode) },
                            modifier = Modifier.testTag("journey-control-$tag").semantics { selected = presentMode == mode },
                            leadingIcon = { Icon(icon, null, tint = if (presentMode == mode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
                            trailingIcon = if (presentMode == mode) ({ Text("✓", color = MaterialTheme.colorScheme.primary) }) else null,
                        )
                    }
                    // The popup has its own layout root; its labels must stay out of the app-wide SelectionContainer,
                    // otherwise a mouse press on Web hangs the menu.
                    DisableSelection {
                        ModeItem(JourneyCameraMode.FIT_ROUTE, "fit-route", UiTextFlightJourney.FIT_ROUTE, TripventoryIcons.CenterFocusStrong)
                        ModeItem(JourneyCameraMode.OVERVIEW, "overview", UiTextFlightJourney.WHOLE_EARTH, JourneyGlobeIcons.Earth)
                        if (input.aircraftPosition != null) {
                            ModeItem(JourneyCameraMode.FOLLOW_AIRCRAFT, "follow", UiTextFlightJourney.FOLLOW, TripventoryIcons.MyLocation)
                            ModeItem(JourneyCameraMode.CHASE_AIRCRAFT, "chase", UiTextFlightJourney.CHASE, JourneyGlobeIcons.Chase)
                        }
                        ModeItem(JourneyCameraMode.FREE_EXPLORE, "free", UiTextFlightJourney.FREE_CAMERA, TripventoryIcons.CenterFocusStrong)
                    }
                }
            }
        }
    }
}

/** Space the overlays take from the globe: header and view options above, camera buttons at the end, telemetry below. */
private val OVERLAY_INSETS = PaddingValues(start = 12.dp, top = 132.dp, end = 60.dp, bottom = 64.dp)
