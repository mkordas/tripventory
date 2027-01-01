package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryEvidenceReader
import io.tripventory.countries.application.FlightLanding
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.TravelAnalytics
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.StatisticsCoverage
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.shared.mappamundi.mappaTotals
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import kotlinx.datetime.toKotlinLocalDate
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
    /** Absent on period reads and older cached responses. */
    val mappa: io.tripventory.shared.mappamundi.MappaMundiTotals? = null,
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
    /** Month or custom range: the inclusive local days of the figures, or null for other periods. */
    val from: String? = null,
    val to: String? = null,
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
    private val countryEvidence: CountryEvidenceReader,
) {
    private val continents by lazy { ContinentCatalogLoader.loadResource() }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    fun stats(
        userId: UUID,
        requestedTimeZone: String?,
        year: Int?,
        acceptLanguage: String?,
        through: Int? = null,
        studioFlightCalendar: Boolean = false,
        phaseObserver: ((String, Long) -> Unit)? = null,
        from: String? = null,
        to: String? = null,
    ): OverviewStats {
        require(year == null || year in 1900..2200) { "Year must be between 1900 and 2200" }
        require(through == null || through in 1900..2200) { "Through year must be between 1900 and 2200" }
        require(year == null || through == null) { "Use either year or through, not both" }
        val range = overviewRange(from, to)
        require(range == null || (year == null && through == null)) { "Use one period form" }
        // Which calendar years the figures cover: all (null period), exactly [year], or every year up to [through].
        val inPeriod: (Int?) -> Boolean = when {
            year != null -> { y -> y == year }
            through != null -> { y -> y != null && y <= through }
            range != null -> { y -> y != null && y >= range.start.year && y <= range.endInclusive.year }
            else -> { _ -> true }
        }
        val allTime = year == null && through == null && range == null
        val zone = zone(requestedTimeZone)
        val (countryOptions, flightOverview) = phase(phaseObserver, "flight-read") { countries.overviewFlights(userId, includeMeasuredStays = allTime) }
        val landings = flightOverview.landings
        val period = when {
            year != null -> AnalyticsPeriod.Year(year)
            through != null -> AnalyticsPeriod.Through(through)
            range != null -> AnalyticsPeriod.Range(range.start.toKotlinLocalDate(), range.endInclusive.toKotlinLocalDate())
            else -> AnalyticsPeriod.Lifetime
        }
        val presence = phase(phaseObserver, "non-flight-sources") {
            countryEvidence.readOverview(userId, countryOptions, landings,
                flightOverview.footprintAirportIds.takeIf { allTime }, flightOverview.knownStayEnds)
        }
        val sources = presence.evidence
        val (flightStats, airportSummary) = phase(phaseObserver, "flight-summary") {
            val routeDistances = mutableMapOf<Pair<UUID?, UUID?>, Double?>()
            val flights = flightOverview.flights.asSequence().map { flight ->
                val origin = flight.origin
                val destination = flight.destination
                val route = flight.originAirportId to flight.destinationAirportId
                if (!routeDistances.containsKey(route)) routeDistances[route] = FlightDistanceCalculator.tryGreatCircleKm(
                    origin?.latitude, origin?.longitude, destination?.latitude, destination?.longitude,
                )
                FlownFlight(flight.departure, flight.arrival, flight.departureDate,
                    origin, destination, routeDistances[route], flight.carrier, flight.scheduledDepartureDate, flight.timePrecision,
                    flight.originAirportId, flight.destinationAirportId, flight.coherentDuration)
            }
            OverviewHighlights.summarize(flights, zone, inPeriod, useScheduledLocalDate = studioFlightCalendar, within = range) to
                overviewAirportCounts(flightOverview, period)
        }
        val years = flightStats.availableYears.toMutableSet()
        fun collectYears(events: List<io.tripventory.shared.domain.analytics.AnalyticsEvidence>) {
            for (event in events) {
                val span = event.span ?: continue
                for (y in maxOf(1900, span.start.year)..minOf(2200, span.end.year)) years.add(y)
            }
        }
        collectYears(sources)
        years.addAll(airportSummary.years)
        val airportMovements = airportSummary.movements
        val iataById = airportSummary.iataById
        val topAirport = airportMovements.mapNotNull { (id, movements) ->
            iataById[id]?.takeIf(String::isNotBlank)?.let { it to movements }
        }.groupingBy { it.first }.fold(0) { count, item -> count + item.second }.entries
            .minWithOrNull(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            ?.let { OverviewTop(it.key, it.value) }
        val countryRows = TravelAnalytics.countryOverview(AnalyticsFacts(evidence = sources), period)
        val countryIds = countryRows.keys.associateWith(UUID::fromString)
        val airportsByCountry = overviewAirportIatas(landings, sources, countryIds) { date ->
            allTime || (inPeriod(landingYear(date)) && (range == null || arrivalWithin(date, range)))
        }
        val (total, visited) = phase(phaseObserver, "country-catalog") {
            countries.overviewCountries(userId, acceptLanguage, countryOptions, landings,
                countryIds.values.toSet(), includeStoredVisits = false, readLifetimeLastVisit = false)
        }
        return OverviewStats(
            year = year,
            through = through,
            from = range?.start?.toString(),
            to = range?.endInclusive?.toString(),
            availableYears = years.sortedDescending(),
            visitedCountries = visited.size,
            totalCountries = total,
            worldPercent = if (total == 0) 0.0 else Math.round(visited.size * 1000.0 / total) / 10.0,
            worldPercentCoverage = StatisticsCoverage.COMPLETE,
            countries = CountryRarity.rarestFirst(visited, { it.annualVisitors }, { it.name }).map {
                val id = it.geoEntityId.toString()
                OverviewStatsCountry(
                    isoAlpha2 = it.isoAlpha2, name = it.name, flagEmoji = it.flagEmoji, geoEntityId = it.geoEntityId, mapKey = it.mapKey,
                    flagAssetKey = it.flagAssetKey, annualVisitors = it.annualVisitors,
                    lastVisitedOn = countryRows.getValue(it.geoEntityId.toString()).lastExactDay?.toString(),
                    isoAlpha3 = it.isoAlpha3, categoryCodes = it.categoryCodes,
                    airportIatas = airportsByCountry[it.geoEntityId].orEmpty().sorted(), population = it.population, safetyLevel = it.safetyLevel,
                    visits = countryRows.getValue(it.geoEntityId.toString()).stays,
                    visitsAtLeast = countryRows.getValue(it.geoEntityId.toString()).staysAtLeast,
                    mappa = if (allTime) mappaTotals(
                        presence.episodes[id].orEmpty(),
                        presence.discoveries[id].orEmpty().size,
                        it.isoAlpha3?.let { code -> continents.assignmentOf(code)?.productContinent?.name },
                    ) else null,
                )
            },
            flights = flightStats.flights,
            distanceKm = flightStats.distanceKm,
            distanceCoverage = flightStats.distanceCoverage,
            airports = airportMovements.size,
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

    private fun overviewRange(from: String?, to: String?): ClosedRange<LocalDate>? {
        if (from == null && to == null) return null
        fun day(value: String?): LocalDate {
            val text = requireNotNull(value) { "from and to are required together" }
            require(Regex("\\d{4}-\\d{2}-\\d{2}").matches(text)) { "Invalid ISO date" }
            val date = try { LocalDate.parse(text) } catch (_: DateTimeException) { throw IllegalArgumentException("Invalid ISO date") }
            require(date.year in 1900..2200) { "Date year must be between 1900 and 2200" }
            return date
        }
        val start = day(from)
        val end = day(to)
        require(start <= end) { "from must not be after to" }
        return start..end
    }

    /** A coarse arrival (month or year) counts only when all of it fits the range. */
    private fun arrivalWithin(arrivedOn: String, range: ClosedRange<LocalDate>): Boolean {
        val parts = arrivedOn.take(10).split('-')
        val year = parts.getOrNull(0)?.toIntOrNull() ?: return false
        val month = parts.getOrNull(1)?.toIntOrNull()
        val day = parts.getOrNull(2)?.toIntOrNull()
        val start = LocalDate.of(year, month ?: 1, day ?: 1)
        val end = when {
            day != null -> start
            month != null -> start.withDayOfMonth(start.lengthOfMonth())
            else -> start.withDayOfYear(start.lengthOfYear())
        }
        return start >= range.start && end <= range.endInclusive
    }

    private fun landingYear(arrivedOn: String): Int? = arrivedOn.substringBefore('-').toIntOrNull()

    private fun zone(requested: String?): ZoneId {
        val trimmed = requested?.trim()
        if (trimmed.isNullOrEmpty()) return ZoneOffset.UTC
        require(trimmed.length <= 80) { "Time zone identifier is too long" }
        return try { ZoneId.of(trimmed) } catch (_: DateTimeException) { throw IllegalArgumentException("Unsupported IANA time zone: $trimmed") }
    }
}

/** Index only the requested period. Each flight has one landing, but can credit several ancestors. */
internal fun overviewAirportIatas(
    landings: List<FlightLanding>,
    sources: List<AnalyticsEvidence>,
    countryIds: Map<String, UUID>,
    includes: (String) -> Boolean,
): Map<UUID, Set<String>> {
    val result = mutableMapOf<UUID, MutableSet<String>>()
    val destinations = HashMap<String, String>()
    for (landing in landings) {
        val raw = landing.destinationIata ?: continue
        if (raw.isBlank() || !includes(landing.arrivedOn)) continue
        val iata = raw.trim().uppercase()
        result.getOrPut(landing.countryId) { mutableSetOf() }.add(iata)
        landing.constituentId?.let { result.getOrPut(it) { mutableSetOf() }.add(iata) }
        destinations[landing.flightId.toString()] = raw
    }
    for (event in sources) {
        if (event.source.factKind != EvidenceSourceKind.FLIGHT) continue
        val country = countryIds[event.entityId] ?: continue
        val iata = destinations[event.source.id] ?: continue
        result.getOrPut(country) { mutableSetOf() }.add(iata)
    }
    return result
}
