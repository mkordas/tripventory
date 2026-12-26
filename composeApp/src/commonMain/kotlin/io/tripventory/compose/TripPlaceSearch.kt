package io.tripventory.compose

import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.api.PlaceDto

/** Search by IATA/ICAO from the first keystrokes, even before the first airport snapshot arrives. */
internal suspend fun searchTripAirports(
    query: String, directory: AirportDirectoryApi?, catalogue: AirportOfflineCatalogue?,
): List<AirportDirectoryItemDto> =
    cancellableRunCatching { directory?.searchDirectory(query, 12) }.getOrNull()
        ?: cancellableRunCatching { catalogue?.search(query, 12) }.getOrNull().orEmpty().map {
            AirportDirectoryItemDto(geoEntityId = it.geoEntityId, iataCode = it.iataCode, icaoCode = it.icaoCode,
                name = it.name, countryName = it.countryName, latitude = it.latitude, longitude = it.longitude,
                lifecycleStatus = it.lifecycleStatus)
        }

/** Keep an exact code first and interleave equally good matches so large cities cannot crowd out sights. */
internal fun tripPlaceMatches(
    query: String,
    groups: List<List<PlaceDto>>,
    airports: List<AirportDirectoryItemDto>,
): List<PlaceDto> {
    val exactAirport = airports.firstOrNull { it.iataCode.equals(query, true) || it.icaoCode.equals(query, true) }
    val airportPlaces = airports.map {
        PlaceDto(it.geoEntityId, "AIRPORT", listOfNotNull(it.iataCode ?: it.icaoCode, it.name).joinToString(" · "), it.lifecycleStatus,
            it.latitude, it.longitude, it.countryName)
    }
    val ranked = (groups + listOf(airportPlaces)).flatMap { group -> group.mapIndexed { index, place -> index to place } }
        .filter { it.second.entityType in stopTypes }
        .sortedWith(compareBy<Pair<Int, PlaceDto>> { (index, place) ->
            when {
                place.geoEntityId == exactAirport?.geoEntityId -> -1
                place.name.equals(query, true) -> 0
                // The server ranks aliases before prefixes, even when the displayed name is translated.
                index == 0 -> 1
                place.name.startsWith(query, true) -> 1
                else -> 2
            }
        }.thenBy { it.first })
    return ranked.map { it.second }.distinctBy { it.geoEntityId }.take(12)
}

private val stopTypes = setOf("CITY", "AIRPORT", "ATTRACTION")
