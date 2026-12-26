package io.tripventory.compose.wrapped.film

import io.tripventory.compose.RouteAirspace
import io.tripventory.compose.airlineBrandCode
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.routeOperator
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.shared.domain.wrapped.TravelFilmPlanner
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer

/** Reads only what the app already cached on this device. Nothing is requested, uploaded or stored for the film. */
internal suspend fun loadTravelFilms(
    readCache: OfflineReadCache, timed: List<FlightActivityDto>?, dateOnly: List<DateOnlyFlightDto>?, airports: List<AirportSnapshotEntryDto>,
): TravelFilmHistory {
    val trips = readCache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()))
    val listed = readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())?.countries.orEmpty()
    // The catalogue lists every country with its flag. The bundled English names only fill gaps, so a name can still be translated.
    cancellableRunCatching { TerritoryNames.ensureLoaded("en") }
    val known = listed.mapTo(hashSetOf()) { it.name.trim().lowercase() }
    val bundled = TerritoryNames.allFor(io.tripventory.compose.UiLanguages.fromTag("en"))
        .filterValues { it.trim().lowercase() !in known }.map { (key, name) -> CountryItemDto(key, name, mapKey = key) }
    return TravelFilmPlanner.plan(timed, dateOnly, trips, airports, listed + bundled,
        RouteAirspace.load(), { it.flight.routeOperator() }, { airlineBrandCode(it.carrierCode, it.flightNumber.orEmpty()) })
}
