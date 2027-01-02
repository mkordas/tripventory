package io.tripventory.compose.wrapped.film

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.tripventory.compose.RouteAirspace
import io.tripventory.compose.PrivateHistoryProjection
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.compose.briefingHistoryWasDenied
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.tripventory.compose.airlineBrandCode
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.routeOperator
import io.tripventory.compose.map.CountryNameAliases
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.compose.globe.GlobeAircraftShape
import io.tripventory.shared.domain.wrapped.TravelFilmCraft
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.shared.domain.wrapped.TravelFilmPlanner
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.serialization.builtins.ListSerializer

/** Reads only what the app already cached on this device. Nothing is requested, uploaded or stored for the film. */
internal suspend fun loadTravelFilms(
    readCache: OfflineReadCache, timed: List<FlightActivityDto>?, dateOnly: List<DateOnlyFlightDto>?, airports: List<AirportSnapshotEntryDto>,
    flightId: String? = null,
): TravelFilmHistory {
    val trips = readCache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()))
    val listed = readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())?.countries.orEmpty()
    // The catalogue lists every country with its flag. The bundled English names only fill gaps, so a name can still be translated.
    cancellableRunCatching { TerritoryNames.ensureLoaded("en") }
    val known = listed.mapTo(hashSetOf()) { it.name.trim().lowercase() }
    // Airport countries use GeoNames spellings, which the packs do not always share.
    val aliases = cancellableRunCatching { CountryNameAliases.load() }.getOrDefault(emptyMap())
    val bundled = (TerritoryNames.allFor(io.tripventory.compose.UiLanguages.fromTag("en")).map { (key, name) -> name.trim().lowercase() to (key to name) }
        .filterNot { it.first in aliases }.map { it.second } + aliases.map { (name, key) -> key to name })
        .filter { (_, name) -> name.trim().lowercase() !in known }
        .map { (key, name) -> CountryItemDto(key, name, mapKey = key, flagEmoji = io.tripventory.compose.globe.isoFlagEmoji(key)) }
    val units = TravelFilmUnits(cancellableRunCatching { WorldMapData.ensureLoaded() }.getOrDefault(emptyList()))
    return if (flightId != null) TravelFilmPlanner.flight(flightId, timed, dateOnly, airports, listed + bundled,
        RouteAirspace.load(), { it.flight.routeOperator() }, { airlineBrandCode(it.carrierCode, it.flightNumber.orEmpty()) }, units::name, { travelFilmCraft(it.flight.aircraftTypeCode) })
    else TravelFilmPlanner.plan(timed, dateOnly, trips, airports, listed + bundled,
        RouteAirspace.load(), { it.flight.routeOperator() }, { airlineBrandCode(it.carrierCode, it.flightNumber.orEmpty()) }, units::name, { travelFilmCraft(it.flight.aircraftTypeCode) })
}

/** The class of an ICAO aircraft type, following the shapes of the flight globe. Null for a type they do not know. */
internal fun travelFilmCraft(designator: String?): TravelFilmCraft? {
    if (designator?.trim()?.uppercase()?.matches(COMMUTERS) == true) return TravelFilmCraft.LIGHT_AIRCRAFT
    return when (GlobeAircraftShape.forIcao(designator)) {
        GlobeAircraftShape.LIGHT_PROPELLER -> TravelFilmCraft.LIGHT_AIRCRAFT
        GlobeAircraftShape.TURBOPROP -> TravelFilmCraft.TURBOPROP
        GlobeAircraftShape.AIRBUS_A320, GlobeAircraftShape.BOEING_737, GlobeAircraftShape.REGIONAL_JET -> TravelFilmCraft.JET
        GlobeAircraftShape.AIRBUS_A330, GlobeAircraftShape.AIRBUS_A350, GlobeAircraftShape.AIRBUS_A380,
        GlobeAircraftShape.BOEING_747, GlobeAircraftShape.BOEING_777, GlobeAircraftShape.BOEING_787 -> TravelFilmCraft.WIDE_BODY
        GlobeAircraftShape.GENERIC_JET -> null
    }
}

/** Aircraft for up to about 20 people that fly between islands and small airfields. */
private val COMMUTERS = Regex("DHC[236]|BN2[PT]|TRIS|C402|C404|C408|P212|P68|L410|B190|BE99|SW4|JS31|D228|E110|C2[01]8")

/** Reads the films again with the flights and airports that the device holds now. */
internal suspend fun loadTravelFilms(readCache: OfflineReadCache, catalogue: AirportOfflineCatalogue): TravelFilmHistory = loadTravelFilms(
    readCache,
    readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())),
    readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())),
    catalogue.all(),
)

internal val travelFilmPrivateKeys = listOf(
    OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE,
    OfflineReadCache.KEY_ROAD_TRIPS, OfflineReadCache.KEY_COUNTRIES_PROGRESS,
)

/** A queued playback/export callback cannot survive disposal of its owner or route. */
internal class TravelFilmViewLifetime(private val ownerCurrent: () -> Boolean) {
    private var active = true
    fun current(): Boolean {
        if (active && !ownerCurrent()) active = false
        return active
    }
    fun retire() { active = false }
}

private fun filmStillAuthorized(
    cache: OfflineReadCache, stamp: PrivateReadRevocations, lifetime: TravelFilmViewLifetime?,
): Boolean = lifetime?.current() != false && cache.privateFlightHistoryStorageAvailable &&
    cache.travelFilmHistoryWritesCurrent &&
    !briefingHistoryWasDenied(cache) && travelFilmPrivateKeys.all { key ->
        !cache.privateReadDenied(key) && stamp.currentFor(cache.privateReadRevocations.value, key)
    }

internal data class AuthorizedTravelFilmProjection(
    val projection: PrivateHistoryProjection<TravelFilmHistory>,
    val historyRevision: Long,
    val lifetime: TravelFilmViewLifetime? = null,
) {
    fun visible(cache: OfflineReadCache): TravelFilmHistory? =
        if (cache.travelFilmHistoryRevision.value != historyRevision ||
            !filmStillAuthorized(cache, projection.stamp, lifetime)) null
        else projection.visible(cache, travelFilmPrivateKeys)
}

/** Replan from the current authorized local sources only; never republish an earlier epoch. */
internal suspend fun loadAuthorizedTravelFilms(
    cache: OfflineReadCache, catalogue: AirportOfflineCatalogue?, stamp: PrivateReadRevocations,
    historyRevision: Long = cache.travelFilmHistoryRevision.value,
    lifetime: TravelFilmViewLifetime? = null,
    flightId: String? = null,
): AuthorizedTravelFilmProjection? {
    fun current() = filmStillAuthorized(cache, stamp, lifetime) && cache.travelFilmHistoryRevision.value == historyRevision
    if (!current()) return null
    val airports = catalogue?.all().orEmpty()
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    val timed = cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()))
    val dateOnly = cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()))
    val history = loadTravelFilms(cache, timed, dateOnly, airports, flightId)
    currentCoroutineContext().ensureActive()
    val result = AuthorizedTravelFilmProjection(PrivateHistoryProjection(cache, stamp, history), historyRevision, lifetime)
    return result.takeIf { it.visible(cache) != null }
}

/** With [flightId], only the film of that flight. Catalogue and saved-history arrival can replan local bytes, including an initially empty film shelf. */
@Composable
internal fun rememberTravelFilms(
    readCache: OfflineReadCache, catalogue: AirportOfflineCatalogue?, ownerCurrent: () -> Boolean,
    flightId: String? = null,
): AuthorizedTravelFilmProjection? {
    val lifetime = remember(readCache, catalogue, ownerCurrent, flightId) { TravelFilmViewLifetime(ownerCurrent) }
    DisposableEffect(lifetime) { onDispose { lifetime.retire() } }
    val frame = privateHistoryFrame(readCache, travelFilmPrivateKeys)
    val stamp = readCache.privateReadRevocations.value
    val revision = catalogue?.revision?.collectAsState()?.value
    val historyRevision by readCache.travelFilmHistoryRevision.collectAsState()
    val authorized = filmStillAuthorized(readCache, stamp, lifetime)
    var projection by remember(lifetime) { mutableStateOf<AuthorizedTravelFilmProjection?>(null) }
    LaunchedEffect(lifetime, revision, historyRevision, frame.key, frame.denied, authorized) {
        if (frame.denied || !filmStillAuthorized(readCache, stamp, lifetime)) {
            projection = null
            return@LaunchedEffect
        }
        val next = cancellableRunCatching {
            loadAuthorizedTravelFilms(readCache, catalogue, stamp, historyRevision, lifetime, flightId)
        }.getOrNull()
        currentCoroutineContext().ensureActive()
        if (readCache.travelFilmHistoryRevision.value == historyRevision &&
            next?.visible(readCache) != null) projection = next
    }
    return projection?.takeIf { it.visible(readCache) != null }
}
