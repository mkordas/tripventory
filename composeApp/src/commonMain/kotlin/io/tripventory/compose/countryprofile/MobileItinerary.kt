package io.tripventory.compose.countryprofile

import androidx.compose.runtime.*
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.lens.LocalTripSources
import io.tripventory.compose.explore.lens.plannedTripAirport
import io.tripventory.shared.api.RoadTripCityStopDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.connect.DataRequest
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.datetime.*
import kotlin.time.Instant
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

internal data class MobileLeg(val flight: SavedFlightOption, val stop: DataRequest, val city: String?, val transit: Boolean,
    val nextId: String? = null, val groundTransfer: Boolean = false)

internal fun shortMobileTransit(arrival: Instant, departure: Instant): Boolean =
    departure > arrival && departure - arrival <= 6.hours

// The browser uses Intl for IANA zones. A missing timezone database must never drop an entire flight.
internal fun Instant.mobileDay(zone: String): LocalDate? =
    io.tripventory.compose.platformDateInZone(toEpochMilliseconds(), zone)?.let { LocalDate.parse(it) }

internal fun SavedFlightOption.mobileArrival(): Instant? {
    val actual = actualArrivalLocal
    if (actual == null && scheduledArrivalInstant != null) return Instant.parse(requireNotNull(scheduledArrivalInstant))
    val local = LocalDateTime.parse(actual ?: scheduledArrivalLocal ?: return null)
    val offset = if (actual != null) actualArrivalOffset else scheduledArrivalOffset
    return if (!offset.isNullOrBlank()) local.toInstant(UtcOffset.parse(offset))
        else local.toInstant(TimeZone.of(actualArrivalZone ?: arrivalZone))
}

/** Require an unambiguous country. A nearby coastline is not evidence of island coverage. */
@Composable
internal fun mobileItinerary(directory: TravellerDirectory): List<MobileLeg> {
    val sources = LocalTripSources.current ?: return emptyList()
    if (sources.planned.isEmpty() || directory.countries.isEmpty()) return emptyList()
    val revision by sources.airports.revision.collectAsState()
    return key(sources, directory, revision) {
        produceState(emptyList<MobileLeg>()) {
            val airports = cancellableRunCatching { sources.airports.all() }.getOrNull() ?: return@produceState
            val legs = sources.planned.filterNot { it.dateOnly || it.status in setOf("CANCELLED", "CANCELED") }
                .sortedBy { it.scheduledDepartureInstant?.let { raw -> runCatching { Instant.parse(raw) }.getOrNull() } }
            value = legs.mapIndexedNotNull { i, flight ->
                val code = flight.actualDestinationIata ?: flight.scheduledDestinationIata ?: flight.destinationIata
                val airport = plannedTripAirport(airports, code) ?: return@mapIndexedNotNull null
                val country = directory.countries.singleOrNull { airport.countryName in it.countryNames }
                    ?: return@mapIndexedNotNull null
                runCatching {
                    val zone = flight.actualArrivalZone ?: flight.arrivalZone
                    val arrival = flight.mobileArrival() ?: return@runCatching null
                    if (arrival < Clock.System.now()) return@runCatching null
                    val following = legs.getOrNull(i + 1)
                    // Different airports in the same country are a stay, never a sterile connection.
                    val next = following?.takeIf {
                        it.originIata == code || plannedTripAirport(airports, it.originIata)?.countryName == airport.countryName
                    }
                    val departure = next?.scheduledDepartureInstant?.let { Instant.parse(it) }
                    if (departure != null && departure <= arrival) return@runCatching null
                    val transit = departure != null && next?.originIata == code && shortMobileTransit(arrival, departure)
                    val first = arrival.mobileDay(zone) ?: return@runCatching null
                    val days = departure?.let { first.daysUntil(requireNotNull(it.mobileDay(zone))) + 1 } ?: 3
                    val hour = arrival.epochSeconds / 3600
                    MobileLeg(flight, DataRequest(country.key, days, 1, hour, localDay = first,
                        endHour = departure?.let { (it.epochSeconds + 3599) / 3600 }), airport.cityName, transit, following?.id, next != null && next.originIata != code)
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
        zone = first.flight.actualArrivalZone ?: first.flight.arrivalZone, itinerary = legs)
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
            if (previous.nextId != null && previous.nextId != leg.flight.id) break
            if (airport == null || airport == home || (!previous.groundTransfer && airport != leg.flight.originIata) ||
                previous.stop.endHour == null || requireNotNull(previous.stop.endHour) > requireNotNull(leg.stop.startHour) + 1) break
        }
        // A return closes this journey. Its departure may belong to a completely different trip.
        val destination = leg.flight.actualDestinationIata ?: leg.flight.scheduledDestinationIata
            ?: leg.flight.destinationIata
        if (previous != null && destination == home) break
        result.add(leg)
    }
    return result.filterNot { it.transit }
}

/** Resolve only explicit, dated stays. Never bridge an unknown country or guess from a GPS point. */
internal fun roadDataStops(
    stops: List<RoadTripCityStopDto>, directory: TravellerDirectory, today: LocalDate,
): List<DataRequest> {
    val result = mutableListOf<DataRequest>()
    var last: LocalDate? = null
    val stays = stops.filterNot { it.transit }.sortedBy { it.ordinal }
    if (stays.distinctBy { it.ordinal }.size != stays.size) return emptyList()
    for (stop in stays) {
        val end = stop.departureOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return emptyList()
        if (end < today) continue
        val arrival = stop.arrivalOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return emptyList()
        if (end < arrival || last?.let { arrival < it } == true) return emptyList()
        val country = directory.countries.singleOrNull { choice ->
            stop.countryNames.isNotEmpty() && stop.countryNames.all { it.isNotBlank() && it in choice.countryNames }
        } ?: return emptyList()
        val first = maxOf(today, arrival)
        val previous = result.lastOrNull()
        val join = previous?.key == country.key && last?.let { it.daysUntil(first) in 0..1 } == true
        val start = if (join) requireNotNull(result.removeAt(result.lastIndex).localDay) else first
        val days = start.daysUntil(end) + 1
        if (days !in 1..365) return emptyList()
        result.add(DataRequest(country.key, days, 1, start.toEpochDays().toLong() * 24, localDay = start))
        last = end
    }
    return result
}

@Composable
internal fun RoadMobileData(
    trip: RoadTripDto, cache: io.tripventory.shared.offline.OfflineReadCache,
    api: io.tripventory.compose.TravelDataApi?,
) {
    if (trip.cityStops.isEmpty() || trip.status in setOf("CANCELLED", "CANCELED", "DELETED")) return
    val directory = travellerDirectory(cache)
    val today = Clock.System.now().mobileDay("UTC") ?: return
    val route = remember(trip.cityStops, directory, today) { roadDataStops(trip.cityStops, directory, today) }
    val first = route.firstOrNull() ?: return
    val country = directory.countries.single { it.key == first.key }
    val state = remember(trip.id, route, cache, api) {
        MobileState(cache, api).apply {
            arrival = first.localDay
            days = first.days
            stops.value = route.drop(1)
        }
    }
    LoadRoamingRules(state, cache)
    MobileDataCard(country.key, country.name, state, directory, zone = country.zone)
}
