package io.tripventory.compose.wrapped

import io.tripventory.compose.AircraftTypeApi
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.wrapped.AtlasRings
import io.tripventory.shared.offline.airports.FlightEndpoints
import io.tripventory.shared.domain.AircraftRarity
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedAirport
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import io.tripventory.shared.domain.wrapped.WrappedSetProgress
import io.tripventory.shared.domain.wrapped.WrappedSpan
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** World sets with an unlocked trophy become Collection slides. Unresolved families are unknown, so they are left out. */
internal fun achievementsToSets(dto: AchievementsDto): List<WrappedSetProgress> = dto.families.filter { it.resolved }.mapNotNull { f ->
    val best = f.tiers.filter { it.unlocked }.maxByOrNull { it.tier.ordinal }?.tier ?: return@mapNotNull null
    val total = f.total ?: return@mapNotNull null
    WrappedSetProgress(f.familyId, f.titleKey, f.collected ?: 0, total, best)
}

/** Departure and arrival local days, in whichever order they fall (a westbound date-line crossing lands on an earlier date). */
internal fun flightSpan(departure: String, arrival: String): WrappedSpan? {
    val dep = WrappedSpan.of(departure) ?: return null
    val arr = WrappedSpan.of(arrival) ?: return dep
    return WrappedSpan(minOf(dep.start, arr.start), maxOf(dep.end, arr.end))
}

private val aircraftTierSerializer = MapSerializer(String.serializer(), String.serializer())

/** Preserve the last successful public aircraft catalogue projection on the account's device. */
internal suspend fun refreshWrappedAircraftTiers(readCache: OfflineReadCache, api: AircraftTypeApi?): Map<String, String>? {
    if (api == null) return null
    return io.tripventory.compose.cancellableRunCatching { api.types() }.getOrNull()?.let { types ->
        val tiers = types.mapNotNull { t -> AircraftRarity.of(t.produced, t.classic)?.tier?.let { t.icao to it.name } }.toMap()
        readCache.save(OfflineReadCache.KEY_WRAPPED_AIRCRAFT_TIERS, aircraftTierSerializer, tiers)
        tiers
    }
}

/** Builds the Wrapped input from the achievements response and the flights and airports already cached on the device. */
internal suspend fun loadWrappedInput(
    dto: AchievementsDto, readCache: OfflineReadCache, catalogue: AirportOfflineCatalogue?, aircraftTypeApi: AircraftTypeApi? = null,
    worldmarkOnly: Boolean = false
): WrappedInput {
    val airports = catalogue?.all().orEmpty()
    val byIata = if (worldmarkOnly) emptyMap() else airports.associateBy { it.iataCode }
    val ambiguousIata = airports.groupingBy { it.iataCode }.eachCount().filterValues { it > 1 }.keys
    val freshTiers = if (!worldmarkOnly) refreshWrappedAircraftTiers(readCache, aircraftTypeApi) else null
    val tiers = (freshTiers ?: readCache.load(OfflineReadCache.KEY_WRAPPED_AIRCRAFT_TIERS, aircraftTierSerializer)).orEmpty()
        .mapNotNull { (code, name) -> RarityTier.entries.firstOrNull { it.name == name }?.let { code to it } }.toMap()
    val cachedFlights = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()))
    val flown = cachedFlights.orEmpty()
        .filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
    val flights = flown.mapNotNull { a ->
        val destination = a.actualDestinationIata ?: a.flight.destinationIata
        val ym = a.flight.scheduledDeparture.localDateTime.take(7).split("-")
        val year = ym.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
        val month = ym.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return@mapNotNull null
        val from = if (worldmarkOnly) null else byIata[a.flight.originIata]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val to = if (worldmarkOnly) null else byIata[destination]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        WrappedFlight(
            year = year, month = month, originCode = a.flight.originIata, destinationCode = destination,
            flightNumber = a.flight.flightNumber, registration = a.actualAircraftRegistration,
            airline = a.flight.marketingCarrierCode ?: a.flight.operatingCarrierCode,
            aircraftType = a.flight.aircraftTypeCode, aircraftTier = a.flight.aircraftTypeCode?.let(tiers::get),
            distanceKm = if (from != null && to != null) FlightDistanceCalculator.greatCircleKm(from, to) else null,
            distanceHasAmbiguousEndpoints = a.flight.originIata in ambiguousIata || destination in ambiguousIata,
            span = if (worldmarkOnly) null else flightSpan(a.flight.scheduledDeparture.localDateTime, a.flight.scheduledArrival.localDateTime)
        )
    }
    val flownCodes = flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet()
    val wrappedAirports = airports.filter { it.iataCode in flownCodes }.map {
        WrappedAirport(
            code = it.iataCode, name = it.name, city = it.cityName, country = it.countryName, latitude = it.latitude, longitude = it.longitude,
            tier = if (it.isVaulted) null else it.rarityTier?.let { t -> RarityTier.entries.firstOrNull { e -> e.name == t } }, vaulted = it.isVaulted
        )
    }
    // The Worldmark uses all recorded airport evidence, independently of date parsing for timed Wrapped cards.
    val dateOnly = readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()))
    val timeline = readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()))
    val visits = if (timeline == null) readCache.load(OfflineReadCache.KEY_VISITS, ListSerializer(VisitEpisodeDto.serializer())) else null
    val knownAirportIds = airports.map { it.geoEntityId }.toSet()
    val groundIds = if (timeline != null) {
        timeline.filter { it.eventType == "VISIT" && it.source != "DERIVED_PROPAGATION" &&
            (it.entityType == "AIRPORT" || (it.entityType == null && it.geoEntityId in knownAirportIds)) }.map { it.geoEntityId }.toSet()
    } else visits.orEmpty().filter { it.geoEntityId in knownAirportIds }.map { it.geoEntityId }.toSet()
    val endpoints = cachedFlights.orEmpty().map { FlightEndpoints(it.status, it.flight.originIata, it.flight.destinationIata, it.actualDestinationIata) } +
        dateOnly.orEmpty().map { FlightEndpoints(it.status, it.originIata, it.destinationIata) }
    val airportCoverage = cachedFlights != null && dateOnly != null &&
        (timeline != null || visits != null) && (airports.isNotEmpty() || (endpoints.isEmpty() && timeline?.all { it.entityType != null } == true))
    val airportRing = AtlasRings.airportRing(airports, endpoints, groundIds, airportCoverage)
    val more = loadMoreInput(dto, readCache, worldmarkOnly)
    val videoCounts = if (worldmarkOnly) null else completedVideoFlightCounts(cachedFlights, dateOnly)
    val flightCoverage = if (cachedFlights != null && flights.size == flown.size) {
        WrappedReadCoverage.CACHED
    } else {
        WrappedReadCoverage.UNAVAILABLE
    }
    return more.copy(
        flights = flights, airports = wrappedAirports, sets = achievementsToSets(dto), worldmarkAirportRing = airportRing,
        motionCoverage = more.motionCoverage.copy(timedFlights = flightCoverage),
        videoFlightCountsByYear = videoCounts
    )
}

/** Both local sources must be present. Count each recorded segment once, without inventing a clock time. */
internal fun completedVideoFlightCounts(timed: List<FlightActivityDto>?, dateOnly: List<DateOnlyFlightDto>?): Map<Int, Long>? {
    if (timed == null || dateOnly == null) return null
    val yearsById = mutableMapOf<String, Int>()
    fun add(id: String, date: String): Boolean {
        val year = runCatching { kotlinx.datetime.LocalDate.parse(date.take(10)).year }.getOrNull()
            ?.takeIf { it in 1900..2100 } ?: return false
        if (id.isBlank()) return false
        val old = yearsById[id]
        if (old != null && old != year) return false
        yearsById[id] = year
        return true
    }
    for (flight in timed) if (flight.status == "COMPLETED" || flight.status == "DIVERTED") {
        if (!add(flight.id, flight.flight.scheduledDeparture.localDateTime)) return null
    }
    for (flight in dateOnly) if (flight.status == "COMPLETED" || flight.status == "DIVERTED") {
        if (!add(flight.id, flight.departureDate)) return null
    }
    return yearsById.values.groupingBy { it }.eachCount().mapValues { it.value.toLong() }
}
