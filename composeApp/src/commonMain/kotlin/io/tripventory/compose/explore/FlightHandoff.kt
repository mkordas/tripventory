package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiStrings
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import io.tripventory.compose.briefingHistoryWasDenied
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.flight.preview.HandoffRoute
import io.tripventory.shared.flight.preview.HandoffSight
import io.tripventory.shared.flight.preview.HandoffView
import io.tripventory.shared.flight.preview.PreviewHandoff
import io.tripventory.shared.flight.preview.PreviewInput
import io.tripventory.shared.flight.preview.PreviewInputResult
import io.tripventory.shared.flight.preview.WindowAdviceCatalogue
import io.tripventory.shared.flight.preview.WindowAdviceSide
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.Instant as DateTimeInstant

/** Largest planned list shown in the compact panel. */
private const val MAX_PLANNED_ROWS = 5

internal val handoffPrivateScopes = listOf(
    OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE,
)

internal fun handoffReadCurrent(cache: OfflineReadCache, stamp: PrivateReadRevocations): Boolean =
    !briefingHistoryWasDenied(cache) && handoffPrivateScopes.all {
        stamp.currentFor(cache.privateReadRevocations.value, it) && !cache.privateReadDenied(it)
    }

internal fun handoffFlightReadCurrent(cache: OfflineReadCache, stamp: PrivateReadRevocations, id: String): Boolean {
    val scope = OfflineReadCache.flightJourneyReadScope(id)
    return handoffReadCurrent(cache, stamp) && stamp.currentFor(cache.privateReadRevocations.value, scope) &&
        !cache.privateReadDenied(scope)
}

/** The actual list is authorized under its producing cache and scope epochs, never a later render's stamp. */
internal data class HandoffProjection(
    val owner: OfflineReadCache,
    val stamp: PrivateReadRevocations,
    val routes: List<HandoffRoute>,
    val packGeneration: Long,
) {
    fun visible(cache: OfflineReadCache, now: Instant): List<HandoffRoute> =
        if (owner !== cache || !handoffReadCurrent(cache, stamp) || cache.flightPackAccess.value.generation != packGeneration) emptyList()
        else routes.filter { handoffFlightReadCurrent(cache, stamp, it.input.flightId) && it.inCurrentWindow(now) }

    fun canChoose(cache: OfflineReadCache, route: HandoffRoute, now: Instant): Boolean =
        route in visible(cache, now)

    fun canOpen(cache: OfflineReadCache, route: HandoffRoute, placeId: String, now: Instant): Boolean =
        canChoose(cache, route, now) && route.sights.any { it.placeId == placeId }
}

internal fun HandoffRoute.inCurrentWindow(now: Instant): Boolean = input.utcBounds?.let {
    val millis = now.toEpochMilliseconds()
    millis >= it.departureUtc.toEpochMilliseconds() && millis < it.arrivalUtc.toEpochMilliseconds()
} == true

internal suspend fun loadHandoffProjection(
    cache: OfflineReadCache,
    stamp: PrivateReadRevocations,
    source: suspend () -> List<HandoffRoute>,
): HandoffProjection? {
    currentCoroutineContext().ensureActive()
    if (!handoffReadCurrent(cache, stamp)) return null
    val packGeneration = cache.flightPackAccess.value.generation
    val routes = source()
    currentCoroutineContext().ensureActive()
    if (!handoffReadCurrent(cache, stamp) || cache.flightPackAccess.value.generation != packGeneration) return null
    return HandoffProjection(cache, stamp, routes.filter { handoffFlightReadCurrent(cache, stamp, it.input.flightId) }, packGeneration)
}

private fun AirportSnapshotEntryDto.point() = latitude?.let { lat -> longitude?.let { GeoPoint(lat, it) } }

/**
 * Flights from the offline cache whose scheduled window contains now, each with the shared engine's planned
 * sights. Works without a network; nothing is stored and no visit is credited.
 */
internal suspend fun loadHandoffRoutes(
    cache: OfflineReadCache,
    airports: AirportOfflineCatalogue?,
    places: PlaceOfflineCatalogue?,
    language: String,
    candidates: List<SavedFlightOption>,
    now: Instant = Clock.System.now(),
): List<HandoffRoute> = withContext(Dispatchers.Default) {
    val stamp = cache.privateReadRevocations.value
    if (!handoffReadCurrent(cache, stamp)) return@withContext emptyList()
    val packGeneration = cache.flightPackAccess.value.generation
    val routes = loadRoutes(cache, airports, places, language, candidates, now)
    currentCoroutineContext().ensureActive()
    routes.takeIf { handoffReadCurrent(cache, stamp) && cache.flightPackAccess.value.generation == packGeneration }
        .orEmpty().filter { handoffFlightReadCurrent(cache, stamp, it.input.flightId) }
}

/** Resolve only current timed history. Prepared packs are optional evidence, not authority to
 * resurrect a cancelled/revised/diverted flight or its old endpoint. */
private fun handoffAirportCode(value: String?) = value?.trim()?.uppercase()?.takeIf(String::isNotEmpty)

/** A prepared route may supply revised times only for the exact current recorded itinerary. */
internal fun currentHandoffPack(flight: FlightActivityDto, prepared: FlightJourneyDto?): FlightJourneyDto? {
    val origin = handoffAirportCode(flight.flight.originIata) ?: return null
    val scheduledDestination = handoffAirportCode(flight.flight.destinationIata) ?: return null
    val actualDestination = handoffAirportCode(flight.actualDestinationIata)
    return prepared?.takeIf {
        !it.isSynthetic && it.flightId == flight.id && it.status == flight.status && it.flightNumber == flight.flight.flightNumber &&
            handoffAirportCode(it.origin?.iataCode) == origin && handoffAirportCode(it.destination?.iataCode) == scheduledDestination &&
            handoffAirportCode(it.actualDestination?.iataCode) == actualDestination &&
            it.scheduledDepartureUtc == flight.flight.scheduledDeparture.instantUtc &&
            it.scheduledArrivalUtc == flight.flight.scheduledArrival.instantUtc &&
            it.actualDepartureUtc == flight.actualDeparture?.instantUtc && it.actualArrivalUtc == flight.actualArrival?.instantUtc
    }
}

internal fun handoffInput(
    flight: FlightActivityDto,
    prepared: FlightJourneyDto?,
    airportPoint: (String) -> GeoPoint?,
): PreviewInput? {
    // A completed or actually arrived flight has no forthcoming window sights.
    // A known diversion can still be followed before arrival, using its current endpoint.
    if (flight.status !in setOf("PLANNED", "DIVERTED") || flight.actualArrival != null) return null
    val origin = handoffAirportCode(flight.flight.originIata) ?: return null
    val scheduledDestination = handoffAirportCode(flight.flight.destinationIata) ?: return null
    val actualDestination = handoffAirportCode(flight.actualDestinationIata)
    val destination = if (flight.status == "DIVERTED") actualDestination ?: return null else scheduledDestination
    val journey = currentHandoffPack(flight, prepared)
    if (journey?.phase == "LANDED") return null
    val result = journey?.let { PreviewInput.from(it) as? PreviewInputResult.Ready }
        ?: PreviewInput.from(flight, airportPoint(origin), airportPoint(destination)) as? PreviewInputResult.Ready
    return result?.input?.takeIf { it.origin.iataCode == origin && it.destination.iataCode == destination }
}

private suspend fun loadRoutes(
    cache: OfflineReadCache,
    airports: AirportOfflineCatalogue?,
    places: PlaceOfflineCatalogue?,
    language: String,
    candidates: List<SavedFlightOption>,
    now: Instant,
): List<HandoffRoute> {
    if (candidates.isEmpty() || briefingHistoryWasDenied(cache)) return emptyList()
    val flights = cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
    val current = candidates.groupBy { it.id }.mapNotNull { (id, rows) -> rows.singleOrNull()?.let { id to it } }.toMap()
    val packs = cache.load(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer())).orEmpty()
        .groupBy { it.flightId }
    fun containsNow(from: String?, through: String?): Boolean = runCatching {
        val start = Instant.parse(from.orEmpty())
        val end = Instant.parse(through.orEmpty())
        now >= start && now < end
    }.getOrDefault(false)
    val eligible = flights.groupBy { it.id }.values.mapNotNull { rows ->
        val flight = rows.singleOrNull() ?: return@mapNotNull null
        val saved = current[flight.id] ?: return@mapNotNull null
        if (cache.privateReadDenied(OfflineReadCache.flightJourneyReadScope(flight.id))) return@mapNotNull null
        if (saved.dateOnly || saved.rowVersion != flight.rowVersion || saved.status != flight.status ||
            saved.originIata != flight.flight.originIata || saved.destinationIata != flight.flight.destinationIata ||
            saved.actualDestinationIata != flight.actualDestinationIata ||
            saved.scheduledDepartureInstant != flight.flight.scheduledDeparture.instantUtc ||
            saved.scheduledArrivalInstant != flight.flight.scheduledArrival.instantUtc) return@mapNotNull null
        val pack = packs[flight.id]?.singleOrNull()
        // Cheap clock prefilter before route geometry/catalogue advice. The exact validated
        // pack or current itinerary bounds still decide eligibility in inWindow below.
        if (!containsNow(flight.flight.scheduledDeparture.instantUtc, flight.flight.scheduledArrival.instantUtc) &&
            !containsNow(pack?.revisedDepartureUtc, pack?.revisedArrivalUtc)) return@mapNotNull null
        flight to pack
    }
    if (eligible.isEmpty()) return emptyList()
    // Do not guess reassigned IATA codes; a prepared pack with exact current identity can still identify its endpoint.
    val byIata = airports?.all().orEmpty().groupBy { it.iataCode.trim().uppercase() }
    val inputs = eligible.mapNotNull { (flight, pack) ->
        handoffInput(flight, pack) { code -> byIata[code]?.singleOrNull()?.point() }
    }
    val active = PreviewHandoff.inWindow(inputs, DateTimeInstant.fromEpochMilliseconds(now.toEpochMilliseconds()))
    if (active.isEmpty()) return emptyList()
    // Unknown catalogue coverage is not a verified empty list of sights.
    val local = places ?: return emptyList()
    val explore = local.exploreCatalogue(language) ?: return emptyList()
    val cities = local.curatedCities(explore.version) ?: return emptyList()
    val advice = WindowAdviceCatalogue(explore.places, cities)
    if (briefingHistoryWasDenied(cache)) return emptyList()
    return active.map { input -> PreviewHandoff.plan(input, advice.advice(input)).copy(flightNumber = current[input.flightId]?.flightNumber) }
}

private fun HandoffRoute.label() = listOfNotNull(flightNumber?.takeIf(String::isNotBlank),
    "${input.origin.iataCode} → ${input.destination.iataCode}").joinToString(" · ")

/** Opt-in offer, then the planned list "Coming up". The live position, never the plan, decides side and removal. */
@Composable
internal fun PlannedHandoff(
    routes: List<HandoffRoute>,
    chosen: HandoffRoute?,
    onChoose: (HandoffRoute?) -> Unit,
    position: GeoPoint?,
    course: Double?,
    strings: UiStrings,
    open: (String) -> Unit,
) {
    fun text(key: String, vararg args: Any) = strings.text("flight_journey.$key", *args)
    if (chosen == null) {
        if (routes.isEmpty()) return
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (routes.size > 1) {
                Text(text("planned_which"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            routes.forEach { route ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onChoose(route) }
                        .testTag("flight-window-planned-offer"),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(route.label(), style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Text(text("planned_offer"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        return
    }
    val view = PreviewHandoff.view(chosen, position, course)
    Column(Modifier.fillMaxWidth().testTag("flight-window-planned"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(text(if (view is HandoffView.Coming && !view.approximate) "planned_title" else "planned_route_title"),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(chosen.label(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { onChoose(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(text("planned_stop")) }
        }
        when (view) {
            HandoffView.OffRoute -> Text(
                text("planned_off_route"),
                Modifier.testTag("flight-window-planned-off-route"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            is HandoffView.Coming -> {
                if (view.approximate) {
                    Text(text("planned_approx"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (view.sights.isEmpty()) {
                    Text(text(if (view.approximate) "planned_route_empty" else "planned_none"),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val sights = view.sights.take(MAX_PLANNED_ROWS)
                if (sights.isNotEmpty()) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val columns = if (maxWidth >= 640.dp * LocalDensity.current.fontScale) 2 else 1
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            sights.chunked(columns).forEach { group ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    group.forEach { item ->
                                        Surface(Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                            Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                                PlannedRow(item, view.approximate, strings, open)
                                            }
                                        }
                                    }
                                    if (group.size < columns) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlannedRow(item: HandoffSight, approximate: Boolean, strings: UiStrings, open: (String) -> Unit) {
    val sight = item.sight
    val side = when (item.side) {
        WindowAdviceSide.LEFT -> strings.text("flight_journey.left")
        WindowAdviceSide.RIGHT -> strings.text("flight_journey.right")
        else -> null
    }
    val detail = when {
        (item.aheadMeters ?: 0.0) > 0.0 ->
            strings.text("flight_journey.planned_ahead", ((item.aheadMeters ?: 0.0) / 1000).roundToInt().toString())
        approximate && sight.approximateUtc != null -> {
            val hhmm = sight.approximateUtc.toString().substring(11, 16)
            strings.text("flight_journey.planned_time", strings.text(UiTextFlightJourney.UTC_SUFFIX, hhmm))
        }
        else -> null
    }
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { open(sight.placeId) }
            .testTag("flight-window-planned-sight-${sight.placeId}"),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(sight.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val line = listOfNotNull(side, detail).joinToString(" · ")
        if (line.isNotEmpty()) {
            Text(line, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.primary)
        }
    }
}
