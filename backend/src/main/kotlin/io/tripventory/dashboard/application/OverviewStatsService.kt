package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryEvidenceReader
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsItemKind
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import io.tripventory.shared.domain.analytics.AnalyticsEntityItem
import io.tripventory.shared.domain.analytics.TravelAnalytics
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.StatisticsCoverage
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

data class OverviewStatsCountry(
    val isoAlpha2: String?,
    val name: String,
    val flagEmoji: String?,
    val geoEntityId: UUID? = null,
    val mapKey: String? = null,
    val flagAssetKey: String? = null,
    val annualVisitors: Long? = null,
    val lastVisitedOn: String? = null,
    val isoAlpha3: String? = null,
    val categoryCodes: List<String> = emptyList(),
    /** IATA codes of the airports the user has landed at in this country, so the client can pick the flights that involve it. */
    val airportIatas: List<String> = emptyList(),
    val population: Long? = null,
    val safetyLevel: Int? = null,
    /** How many times the user visited it in the period (counted landings; at least 1 for a visited country). */
    val visits: Int = 1,
    val visitsAtLeast: Boolean = false,
)

data class OverviewStats(
    /** Calendar year of the figures, or null for all time. */
    val year: Int?,
    /** Era scrubber: cumulative figures up to and including this year (undated trips and visits excluded), or null. */
    val through: Int? = null,
    val availableYears: List<Int>,
    val visitedCountries: Int,
    val totalCountries: Int,
    val worldPercent: Double,
    val worldPercentCoverage: StatisticsCoverage,
    val countries: List<OverviewStatsCountry>,
    val flights: Int,
    val distanceKm: Double,
    val distanceCoverage: StatisticsCoverage,
    val airports: Int,
    val minutesInAir: Long,
    val timeInAirCoverage: StatisticsCoverage,
    val airlines: Int,
    /** Always 12 entries: the months of the selected year, or the same month summed over every year for all time. */
    val monthly: List<OverviewMonth> = emptyList(),
    val longestFlight: OverviewFlightHighlight? = null,
    val shortestFlight: OverviewFlightHighlight? = null,
    val topAirport: OverviewTop? = null,
    val topRoute: OverviewTop? = null,
    val topAirline: OverviewTop? = null,
    val dateOnlyFlights: Int = 0,
    val monthOnlyFlights: Int = 0,
    val yearOnlyFlights: Int = 0,
    val possibleFlights: Int = 0,
    val minutesCoverage: StatisticsCoverage = timeInAirCoverage,
)

/**
 * Figures for the Overview strip under the map. Flights counted are the flown ones (COMPLETED, DIVERTED); a flight belongs to the
 * calendar year of its effective departure in the caller's time zone (same policy as the other statistics). Distance is the
 * airport-to-airport great-circle estimate; time in air is effective arrival minus effective departure. Countries follow the
 * user's counting rules (listed rarest first by estimated tourist arrivals): all time uses the visited countries, a single year only those reached that year by a counted landing, a dated trip stop or a dated visit (undated trips and visits count for all time only).
 * With `through` (the Era scrubber) everything is cumulative: every flight, landing, trip stop and visit dated in that year or
 * earlier counts, so the map and tiles show the world as it stood at the end of that year; undated items still count for all time only.
 */
@Service
class OverviewStatsService(
    private val countries: CountryCatalogService,
    private val footprint: UserFootprintService,
    private val countryEvidence: CountryEvidenceReader,
) {
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    fun stats(
        userId: UUID,
        requestedTimeZone: String?,
        year: Int?,
        acceptLanguage: String?,
        through: Int? = null,
        studioFlightCalendar: Boolean = false,
        phaseObserver: ((String, Long) -> Unit)? = null,
    ): OverviewStats {
        require(year == null || year in 1900..2200) { "Year must be between 1900 and 2200" }
        require(through == null || through in 1900..2200) { "Through year must be between 1900 and 2200" }
        require(year == null || through == null) { "Use either year or through, not both" }
        // Which calendar years the figures cover: all (null period), exactly [year], or every year up to [through].
        val inPeriod: (Int?) -> Boolean = when {
            year != null -> { y -> y == year }
            through != null -> { y -> y != null && y <= through }
            else -> { _ -> true }
        }
        val allTime = year == null && through == null
        val zone = zone(requestedTimeZone)
        val (countryOptions, flightOverview) = phase(phaseObserver, "flight-read") { countries.overviewFlights(userId) }
        val landings = flightOverview.landings
        val period = when { year != null -> AnalyticsPeriod.Year(year); through != null -> AnalyticsPeriod.Through(through); else -> AnalyticsPeriod.Lifetime }
        val sources = phase(phaseObserver, "non-flight-sources") {
            countryEvidence.read(userId, countryOptions, landings, footprint.analyticsProjection(userId))
        }
        val (flightStats, airportEvidence) = phase(phaseObserver, "flight-summary") {
            val routeDistances = mutableMapOf<Pair<UUID?, UUID?>, Double?>()
            val flights = flightOverview.flights.map { flight ->
                val origin = flight.origin
                val destination = flight.destination
                val route = flight.originAirportId to flight.destinationAirportId
                if (!routeDistances.containsKey(route)) routeDistances[route] = FlightDistanceCalculator.tryGreatCircleKm(
                    origin?.latitude, origin?.longitude, destination?.latitude, destination?.longitude,
                )
                val km = routeDistances[route]
                analyticsFlight(flight, km) to FlownFlight(flight.departure, flight.arrival, flight.departureDate,
                    origin, destination, km, flight.carrier, flight.scheduledDepartureDate, flight.timePrecision,
                    flight.originAirportId, flight.destinationAirportId, flight.coherentDuration)
            }
            OverviewHighlights.summarize(flights.asSequence().map { it.second }, zone, inPeriod, useScheduledLocalDate = studioFlightCalendar) to
                airportAnalyticsEvidence(flightOverview, flights.map { it.first })
        }
        val years = flightStats.availableYears.toMutableSet()
        (sources + airportEvidence).mapNotNull { it.span }.forEach { span -> years += (span.start.year..span.end.year).filter { it in 1900..2200 } }
        val airportRows = TravelAnalytics.items(AnalyticsFacts(evidence = airportEvidence), period, AnalyticsItemKind.AIRPORT, AnalyticsStatus.ALL)
            .map { it as AnalyticsEntityItem }
        val iataById = buildMap {
            flightOverview.flights.forEach { flight ->
                flight.origin?.let { put(it.id.toString(), it.iata) }
                flight.destination?.let { put(it.id.toString(), it.iata) }
            }
        }
        val topAirport = airportRows.mapNotNull { row ->
            iataById[row.entityId]?.takeIf(String::isNotBlank)?.let { it to checkNotNull(row.movements) }
        }.groupingBy { it.first }.fold(0) { count, item -> count + item.second }.entries
            .minWithOrNull(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            ?.let { OverviewTop(it.key, it.value) }
        val countryRows = TravelAnalytics.items(AnalyticsFacts(evidence = sources), period, AnalyticsItemKind.COUNTRY, AnalyticsStatus.ALL)
            .map { it as AnalyticsEntityItem }.associateBy { UUID.fromString(it.entityId) }
        val lastExactDays = sources.filter { source ->
            source.exactDays && source.span?.let { span ->
                when { year != null -> span.start.year == year && span.end.year == year; through != null -> span.end.year <= through; else -> true }
            } == true
        }.groupBy { UUID.fromString(it.entityId) }.mapValues { (_, rows) -> rows.mapNotNull { it.span?.end }.maxOrNull()?.toString() }
        val airportsByCountry = mutableMapOf<UUID, MutableSet<String>>()
        val landingById = landings.associateBy { it.flightId.toString() }
        landings.forEach { landing ->
            if (allTime || inPeriod(landingYear(landing.arrivedOn))) {
                landing.destinationIata?.trim()?.uppercase()?.takeIf(String::isNotBlank)?.let { iata ->
                    landing.countryEntityIds.forEach { id -> airportsByCountry.getOrPut(id) { mutableSetOf() }.add(iata) }
                }
            }
        }
        // Propagated qualifying landings follow the same selected country evidence.
        sources.filter { it.source.factKind == io.tripventory.shared.domain.footprint.EvidenceSourceKind.FLIGHT }.forEach { evidence ->
            val landing = landingById[evidence.source.id] ?: return@forEach
            if (allTime || inPeriod(landingYear(landing.arrivedOn))) landing.destinationIata?.takeIf(String::isNotBlank)?.let { iata ->
                airportsByCountry.getOrPut(UUID.fromString(evidence.entityId)) { mutableSetOf() }.add(iata)
            }
        }
        val (total, visited) = phase(phaseObserver, "country-catalog") {
            countries.overviewCountries(userId, acceptLanguage, countryOptions, landings,
                countryRows.keys, includeStoredVisits = false, readLifetimeLastVisit = false)
        }
        return OverviewStats(
            year = year,
            through = through,
            availableYears = years.sortedDescending(),
            visitedCountries = visited.size,
            totalCountries = total,
            worldPercent = if (total == 0) 0.0 else Math.round(visited.size * 1000.0 / total) / 10.0,
            worldPercentCoverage = StatisticsCoverage.COMPLETE,
            countries = CountryRarity.rarestFirst(visited, { it.annualVisitors }, { it.name }).map {
                OverviewStatsCountry(
                    isoAlpha2 = it.isoAlpha2, name = it.name, flagEmoji = it.flagEmoji, geoEntityId = it.geoEntityId, mapKey = it.mapKey,
                    flagAssetKey = it.flagAssetKey, annualVisitors = it.annualVisitors,
                    lastVisitedOn = lastExactDays[it.geoEntityId],
                    isoAlpha3 = it.isoAlpha3, categoryCodes = it.categoryCodes,
                    airportIatas = airportsByCountry[it.geoEntityId].orEmpty().sorted(), population = it.population, safetyLevel = it.safetyLevel,
                    visits = countryRows.getValue(it.geoEntityId).stays,
                    visitsAtLeast = countryRows.getValue(it.geoEntityId).staysAtLeast
                )
            },
            flights = flightStats.flights,
            distanceKm = flightStats.distanceKm,
            distanceCoverage = flightStats.distanceCoverage,
            airports = airportRows.size,
            minutesInAir = flightStats.minutesInAir,
            timeInAirCoverage = flightStats.timeInAirCoverage,
            airlines = flightStats.airlines,
            monthly = flightStats.monthly,
            longestFlight = flightStats.longestFlight,
            shortestFlight = flightStats.shortestFlight,
            topAirport = topAirport,
            topRoute = flightStats.topRoute,
            topAirline = flightStats.topAirline,
            dateOnlyFlights = flightStats.dateOnlyFlights,
            monthOnlyFlights = flightStats.monthOnlyFlights,
            yearOnlyFlights = flightStats.yearOnlyFlights,
            minutesCoverage = flightStats.timeInAirCoverage,
        )
    }

    /** Optional in-process diagnostics; normal requests do not read a clock for these phases. */
    private inline fun <T> phase(noinline observer: ((String, Long) -> Unit)?, name: String, block: () -> T): T {
        if (observer == null) return block()
        val start = System.nanoTime()
        return block().also { observer(name, System.nanoTime() - start) }
    }

    private fun landingYear(arrivedOn: String): Int? = arrivedOn.substringBefore('-').toIntOrNull()

    private fun zone(requested: String?): ZoneId {
        val trimmed = requested?.trim()
        if (trimmed.isNullOrEmpty()) return ZoneOffset.UTC
        require(trimmed.length <= 80) { "Time zone identifier is too long" }
        return try { ZoneId.of(trimmed) } catch (_: DateTimeException) { throw IllegalArgumentException("Unsupported IANA time zone: $trimmed") }
    }
}
