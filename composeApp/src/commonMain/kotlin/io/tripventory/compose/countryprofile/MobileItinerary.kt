package io.tripventory.compose.countryprofile

import androidx.compose.runtime.*
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.lens.LocalTripSources
import io.tripventory.compose.explore.lens.plannedTripAirport
import io.tripventory.shared.connect.DataRequest
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.datetime.*
import kotlin.time.Instant
import kotlin.time.Clock

internal data class MobileLeg(val flight: SavedFlightOption, val stop: DataRequest, val city: String?, val transit: Boolean)

/** Require an unambiguous country. A nearby coastline is not evidence of island coverage. */
@Composable
internal fun mobileItinerary(directory: TravellerDirectory): List<MobileLeg> {
    val sources = LocalTripSources.current ?: return emptyList()
    if (sources.planned.isEmpty() || directory.countries.isEmpty()) return emptyList()
    val revision by sources.airports.revision.collectAsState()
    return key(sources, directory, revision) {
        produceState(emptyList<MobileLeg>()) {
            val airports = cancellableRunCatching { sources.airports.all() }.getOrNull() ?: return@produceState
            val legs = sources.planned.filterNot { it.dateOnly }.sortedBy { it.scheduledDepartureInstant }
            value = legs.mapIndexedNotNull { i, flight ->
                val code = flight.actualDestinationIata ?: flight.scheduledDestinationIata ?: flight.destinationIata
                val airport = plannedTripAirport(airports, code) ?: return@mapIndexedNotNull null
                val country = directory.countries.singleOrNull { airport.countryName in it.countryNames }
                    ?: return@mapIndexedNotNull null
                runCatching {
                    val zone = TimeZone.of(flight.actualArrivalZone ?: flight.arrivalZone)
                    val arrival = flight.actualArrivalLocal?.let { LocalDateTime.parse(it).toInstant(zone) }
                        ?: flight.scheduledArrivalInstant?.let { Instant.parse(it) }
                        ?: LocalDateTime.parse(requireNotNull(flight.scheduledArrivalLocal)).toInstant(zone)
                    if (arrival < Clock.System.now()) return@runCatching null
                    val next = legs.getOrNull(i + 1)?.takeIf { it.originIata == code }
                    val departure = next?.scheduledDepartureInstant?.let { Instant.parse(it) }
                    if (departure != null && departure <= arrival) return@runCatching null
                    val transit = departure != null && (departure - arrival).inWholeMinutes <= 360
                    val first = arrival.toLocalDateTime(zone).date
                    val days = departure?.let { first.daysUntil(it.toLocalDateTime(zone).date) + 1 } ?: 3
                    val hour = arrival.epochSeconds / 3600
                    MobileLeg(flight, DataRequest(country.key, days, 1, hour, localDay = first,
                        endHour = departure?.let { (it.epochSeconds + 3599) / 3600 }), airport.cityName, transit)
                }.getOrNull()
            }
        }.value
    }
}

@Composable
internal fun plannedMobileState(legs: List<MobileLeg>, cache: io.tripventory.shared.offline.OfflineReadCache?): MobileState {
    val api = LocalTripSources.current?.api
    val state = remember(legs, api, cache, LocalTripSources.current?.account) {
        MobileState(cache, api).apply {
            days = legs.first().stop.days
            stops.value = legs.drop(1).map { it.stop }
        }
    }
    LoadRoamingRules(state, cache)
    return state
}

@Composable
internal fun PlannedMobileData(flight: SavedFlightOption, cache: io.tripventory.shared.offline.OfflineReadCache?) {
    val directory = travellerDirectory(cache)
    val legs = mobileItinerary(directory).dropWhile { it.flight.id != flight.id }.connectedJourney()
    val first = legs.firstOrNull() ?: return
    val country = directory.countries.singleOrNull { it.key == first.stop.key } ?: return
    MobileDataCard(country.key, country.name, plannedMobileState(legs, cache), directory,
        zone = TimeZone.of(first.flight.actualArrivalZone ?: first.flight.arrivalZone), itinerary = legs)
}

/** Never append an unrelated future journey to the current purchase decision. */
internal fun List<MobileLeg>.connectedJourney(): List<MobileLeg> {
    if (firstOrNull()?.transit == true) return emptyList()
    val home = firstOrNull()?.flight?.originIata ?: return take(1)
    val result = mutableListOf<MobileLeg>()
    for (leg in this) {
        val previous = result.lastOrNull()
        if (previous != null) {
            val airport = previous.flight.actualDestinationIata ?: previous.flight.scheduledDestinationIata
                ?: previous.flight.destinationIata
            if (airport == null || airport == home || airport != leg.flight.originIata ||
                previous.stop.endHour == null || requireNotNull(previous.stop.endHour) > requireNotNull(leg.stop.startHour) + 1) break
        }
        result.add(leg)
    }
    return result.filterNot { it.transit }
}
