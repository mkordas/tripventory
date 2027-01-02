package io.tripventory.compose.wrapped

import io.tripventory.compose.AircraftTypeApi
import io.tripventory.compose.UiLanguage
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.map.countryNameLocalizer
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
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import io.tripventory.shared.domain.wrapped.WrappedAnnualInput
import io.tripventory.shared.domain.wrapped.toWrappedAnnualInput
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
internal fun flightSpan(departure: String?, arrival: String?): WrappedSpan? {
    val dep = WrappedSpan.of(departure) ?: return null
    val arr = WrappedSpan.of(arrival) ?: return null
    return WrappedSpan(minOf(dep.start, arr.start), maxOf(dep.end, arr.end))
}

private val aircraftTierSerializer = MapSerializer(String.serializer(), String.serializer())

/** Preserve the last successful public aircraft catalogue projection on the account's device. */
internal suspend fun refreshWrappedAircraftTiers(
    readCache: OfflineReadCache, api: AircraftTypeApi?, onLabels: ((Map<String, String>) -> Unit)? = null
): Map<String, String>? {
    if (api == null) return null
    return io.tripventory.compose.cancellableRunCatching { api.types() }.getOrNull()?.let { types ->
        onLabels?.invoke(types.associate { it.icao to it.label })
        val tiers = types.mapNotNull { t -> AircraftRarity.of(t.produced, t.classic)?.tier?.let { t.icao to it.name } }.toMap()
        readCache.save(OfflineReadCache.KEY_WRAPPED_AIRCRAFT_TIERS, aircraftTierSerializer, tiers)
        tiers
    }
}

/** Builds the Wrapped input from the achievements response and the flights and airports already cached on the device. */
internal suspend fun loadWrappedInput(
    dto: AchievementsDto, readCache: OfflineReadCache, catalogue: AirportOfflineCatalogue?, aircraftTypeApi: AircraftTypeApi? = null,
    worldmark: WorldmarkPlaces? = null, language: UiLanguage = UiLanguages.fromTag("en")
): WrappedInput {
    val worldmarkOnly = worldmark != null
    val localize = countryNameLocalizer(language)
    val airports = catalogue?.all().orEmpty().map { it.copy(countryName = it.countryName?.let(localize)) }
    val byIata = if (worldmarkOnly) emptyMap() else airports.associateBy { it.iataCode }
    val ambiguousIata = airports.groupingBy { it.iataCode }.eachCount().filterValues { it > 1 }.keys
    val freshTiers = if (!worldmarkOnly) refreshWrappedAircraftTiers(readCache, aircraftTypeApi) else null
    val tiers = (freshTiers ?: readCache.load(OfflineReadCache.KEY_WRAPPED_AIRCRAFT_TIERS, aircraftTierSerializer)).orEmpty()
        .mapNotNull { (code, name) -> RarityTier.entries.firstOrNull { it.name == name }?.let { code to it } }.toMap()
    val cachedFlights = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()))
    val flown = cachedFlights.orEmpty()
        .filter { it.inWrapped() }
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
            span = if (worldmarkOnly) null else a.journeySpan()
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
        dateOnly.orEmpty().map { FlightEndpoints(it.status, it.originIata, it.destinationIata,
            if (it.status == "DIVERTED") it.actualDestinationIata else null) }
    val airportCoverage = cachedFlights != null && dateOnly != null &&
        (timeline != null || visits != null) && (airports.isNotEmpty() || (endpoints.isEmpty() && timeline?.all { it.entityType != null } == true))
    val evidence = AtlasRings.airportEvidence(airports, endpoints, groundIds, airportCoverage)
    // The verified snapshot is the checklist. Keep historical ground visits in both sides of the fraction.
    val airportRing = if (knownAirportIds.isNotEmpty()) {
        evidence.ring.copy(total = knownAirportIds.size + evidence.ids.count { it !in knownAirportIds })
    } else evidence.ring
    val flownCodes = if (worldmarkOnly) emptySet() else flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet()
    val members = if (worldmarkOnly) {
        airports.filter { it.geoEntityId in evidence.ids }.distinctBy { it.geoEntityId }
    } else airports.filter { it.iataCode in flownCodes }
    worldmark?.airports?.addAll(members)
    val wrappedAirports = members.map {
        WrappedAirport(
            code = it.iataCode, name = it.name, city = it.cityName, country = it.countryName, latitude = it.latitude, longitude = it.longitude,
            tier = if (it.isVaulted) null else it.rarityTier?.let { t -> RarityTier.entries.firstOrNull { e -> e.name == t } }, vaulted = it.isVaulted
        )
    }
    // An airport that disappeared from the catalogue can still be named by its explicit visit.
    val missingAirports = if (worldmarkOnly && members.size < evidence.ids.size) {
        val missing = evidence.ids - members.map { it.geoEntityId }.toSet()
        timeline.orEmpty().filter { it.geoEntityId in missing && it.eventType == "VISIT" }
            .distinctBy { it.geoEntityId }.map {
                worldmark?.missingAirports?.put(it.geoEntityId, it.placeName)
                WrappedAirport(code = "", name = it.placeName)
            }
    } else emptyList()
    val more = loadMoreInput(dto, readCache, worldmark, language, countryNameLocalizer(language, cachedSourceMayBeLocalized = true))
    val videoHistory = if (worldmarkOnly) null else completedVideoFlightHistory(cachedFlights, dateOnly) { origin, destination ->
        if (origin in ambiguousIata || destination in ambiguousIata) null else {
            val from = byIata[origin]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
            val to = byIata[destination]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
            if (from != null && to != null) FlightDistanceCalculator.greatCircleKm(from, to) else null
        }
    }
    val flightCoverage = if (cachedFlights != null && flights.size == flown.size) {
        WrappedReadCoverage.CACHED
    } else {
        WrappedReadCoverage.UNAVAILABLE
    }
    return more.copy(
        flights = flights, airports = wrappedAirports + missingAirports, sets = achievementsToSets(dto), worldmarkAirportRing = airportRing,
        aircraftCatalogue = io.tripventory.compose.FlightReferenceNames.aircraftCatalogue()?.keys.orEmpty(),
        motionCoverage = more.motionCoverage.copy(timedFlights = flightCoverage),
        videoFlightCountsByYear = videoHistory?.counts,
        videoFlightDistancesByYear = videoHistory?.distances.orEmpty()
    )
}

internal data class VideoFlightHistory(val counts: Map<Int, Long>, val distances: Map<Int, Double?>)

internal fun completedVideoFlightCounts(timed: List<FlightActivityDto>?, dateOnly: List<DateOnlyFlightDto>?): Map<Int, Long>? =
    completedVideoFlightHistory(timed, dateOnly) { _, _ -> null }?.counts

/** One deduplicated population for both local video metrics. Missing or conflicting routes invalidate only distance. */
internal fun completedVideoFlightHistory(
    timed: List<FlightActivityDto>?, dateOnly: List<DateOnlyFlightDto>?,
    distance: (String, String) -> Double?,
): VideoFlightHistory? {
    if (timed == null || dateOnly == null) return null
    data class Segment(val year: Int, val origin: String, val destination: String, val conflict: Boolean = false)
    val byId = mutableMapOf<String, Segment>()
    fun add(id: String, date: String, origin: String, destination: String): Boolean {
        val year = runCatching { kotlinx.datetime.LocalDate.parse(date.take(10)).year }.getOrNull()
            ?.takeIf { it in 1900..2100 } ?: return false
        if (id.isBlank()) return false
        val old = byId[id]
        if (old != null && old.year != year) return false
        byId[id] = if (old == null) Segment(year, origin, destination)
            else old.copy(conflict = old.conflict || old.origin != origin || old.destination != destination)
        return true
    }
    for (flight in timed) if (flight.status == "COMPLETED" || flight.status == "DIVERTED") {
        if (!add(flight.id, flight.flight.scheduledDeparture.localDateTime, flight.flight.originIata,
                flight.actualDestinationIata ?: flight.flight.destinationIata)) return null
    }
    for (flight in dateOnly) if (flight.status == "COMPLETED" || flight.status == "DIVERTED") {
        val date = flight.departureDate ?: flight.departureSpanStart ?: return null
        val dest = flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" } ?: flight.destinationIata
        if (!add(flight.id, date, flight.originIata, dest)) return null
    }
    val years = byId.values.groupBy { it.year }
    return VideoFlightHistory(years.mapValues { it.value.size.toLong() }, years.mapValues { (_, segments) ->
        val distances = segments.map { segment ->
            if (segment.conflict) null else distance(segment.origin, segment.destination)?.takeIf { it.isFinite() && it >= 0 }
        }
        if (distances.any { it == null }) null else distances.filterNotNull().sum()
    })
}

/** Makes one analytics read for a year deck and maps it to an allowlisted aggregate (TV-1138). */
internal suspend fun loadWrappedAnnualInput(
    api: TravelDataApi,
    year: Int
): WrappedAnnualInput? {
    val dto = cancellableRunCatching {
        api.travelAnalytics(TravelAnalyticsPeriodRequest(year = year), compare = true)
    }.getOrNull() ?: return null
    return dto.toWrappedAnnualInput(year)
}

@androidx.compose.runtime.Composable
internal fun rememberAnnualWrappedInputs(
    input: WrappedInput,
    year: Int?,
    api: TravelDataApi,
    accountNamespace: String
): WrappedInput {
    val state = androidx.compose.runtime.remember(api, accountNamespace, input) {
        androidx.compose.runtime.mutableStateOf<Map<Int, WrappedAnnualInput>>(input.annualByYear)
    }
    val loaded = state.value
    val activeKey = androidx.compose.runtime.remember(api, accountNamespace, input, year) { Any() }
    val currentKey = androidx.compose.runtime.rememberUpdatedState(activeKey)
    androidx.compose.runtime.LaunchedEffect(year, api, accountNamespace, input) {
        if (year != null && year !in state.value) {
            val result = loadWrappedAnnualInput(api, year)
            if (currentKey.value === activeKey && result != null) {
                state.value = state.value + (year to result)
            }
        }
    }
    return androidx.compose.runtime.remember(input, loaded) {
        if (loaded.isEmpty() || loaded == input.annualByYear) input
        else input.copy(annualByYear = loaded)
    }
}
