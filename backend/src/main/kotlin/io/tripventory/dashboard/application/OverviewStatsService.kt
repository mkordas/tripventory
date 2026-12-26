package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.FlightLanding
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.StatisticsCoverage
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.shared.mappamundi.MappaEpisode
import io.tripventory.shared.mappamundi.mappaTotals
import kotlinx.datetime.toKotlinLocalDate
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
    val topAirline: OverviewTop? = null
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
    private val footprint: UserFootprintService
) {
    private val continents by lazy { ContinentCatalogLoader.loadResource() }

    @Transactional(readOnly = true)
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
        val (countryOptions, flightOverview) = phase(phaseObserver, "flight-read") { countries.overviewFlights(userId, includeMeasuredStays = allTime) }
        val landings = flightOverview.landings
        val routeDistances = mutableMapOf<Pair<UUID, UUID>, Double?>()
        val flown = flightOverview.flights.asSequence().map { flight ->
            val origin = flight.origin
            val destination = flight.destination
            val km = if (origin != null && destination != null) {
                val route = origin.id to destination.id
                if (!routeDistances.containsKey(route)) {
                    routeDistances[route] = FlightDistanceCalculator.tryGreatCircleKm(
                        origin.latitude, origin.longitude, destination.latitude, destination.longitude
                    )
                }
                routeDistances[route]
            } else null
            FlownFlight(flight.departure, flight.arrival, flight.departureDate, origin, destination, km, flight.carrier, flight.scheduledDepartureDate)
        }
        val presence = phase(phaseObserver, "non-flight-sources") {
            footprint.overviewPresence(userId, flightOverview.footprintAirportIds, lifetime = allTime)
        }
        val sources = presence.dates
        val measuredStays = mutableMapOf<UUID, MutableList<MappaEpisode>>()
        val firstLanding = mutableMapOf<UUID, Int>()
        // Studio flight cards use the scheduled origin-local date. Country visits retain their existing landing/visit calendar.
        val flightStats = phase(phaseObserver, "flight-summary") { OverviewHighlights.summarize(flown, zone, inPeriod, useScheduledLocalDate = studioFlightCalendar) }
        val years = flightStats.availableYears.toMutableSet()
        sources.values.forEach { list -> list.forEach { it?.year?.let(years::add) } }

        val airportsByCountry = mutableMapOf<UUID, MutableSet<String>>()
        val flightVisits = mutableMapOf<UUID, Int>()
        val lastInPeriod = mutableMapOf<UUID, String>()
        fun creditLanding(landing: FlightLanding, country: UUID, iata: String?, yearOfArrival: Int?) {
            if (!iata.isNullOrEmpty()) airportsByCountry.getOrPut(country) { mutableSetOf() }.add(iata)
            if (landing.counted) {
                flightVisits.merge(country, 1, Int::plus)
                if (allTime) {
                    // The flight projection emits one landing per segment, credited once per distinct
                    // unit below. Avoid parsing thousands of dates for open-ended stays.
                    if (yearOfArrival != null && yearOfArrival < (firstLanding[country] ?: Int.MAX_VALUE)) {
                        firstLanding[country] = yearOfArrival
                    }
                    val end = flightOverview.knownStayEnds[landing.flightId]
                    if (end != null && landing.arrivedOn.length == 10) {
                        val start = kotlinx.datetime.LocalDate.parse(landing.arrivedOn)
                        measuredStays.getOrPut(country) { mutableListOf() }.add(
                            MappaEpisode(start.year, start, end.toKotlinLocalDate())
                        )
                    }
                }
                if (through != null) lastInPeriod.merge(country, landing.arrivedOn, ::maxOf)
            }
        }
        // Only airports reached in the selected period contribute to the rarity filter.
        landings.forEach { landing ->
            val yearOfArrival = landingYear(landing.arrivedOn)
            if (landing.counted && yearOfArrival != null) years.add(yearOfArrival)
            if (allTime || inPeriod(yearOfArrival)) {
                val iata = landing.destinationIata?.trim()?.uppercase()
                creditLanding(landing, landing.countryId, iata, yearOfArrival)
                landing.constituentId?.takeIf { it != landing.countryId }?.let { creditLanding(landing, it, iata, yearOfArrival) }
            }
        }
        // Trips and visits count alongside flights; an undated trip or visit only counts for "all time".
        val sourceVisits = sources.entries.associate { (id, dates) ->
            // The all-time view includes every resolved entry, even an undated one.
            UUID.fromString(id) to if (allTime) dates.size else dates.count { inPeriod(it?.year) }
        }
        val sourceCountryIds = sourceVisits.filterValues { it > 0 }.keys
        val candidateIds = if (allTime) sourceCountryIds else sourceCountryIds + flightVisits.keys
        val (total, visited) = phase(phaseObserver, "country-catalog") {
            countries.overviewCountries(
                userId, acceptLanguage, countryOptions, landings, candidateIds, allTime,
                // Era already computes the latest in-period dates from canonical sources below.
                readLifetimeLastVisit = through == null,
            )
        }
        // In the Era view the last visit is the latest one up to the chosen year.
        if (through != null) sources.forEach { (id, list) ->
            list.asSequence().filterNotNull().filter { inPeriod(it.year) }.maxOrNull()?.let { date ->
                lastInPeriod.merge(UUID.fromString(id), date.toString(), ::maxOf)
            }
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
                val id = it.geoEntityId.toString()
                OverviewStatsCountry(
                    isoAlpha2 = it.isoAlpha2, name = it.name, flagEmoji = it.flagEmoji, geoEntityId = it.geoEntityId, mapKey = it.mapKey,
                    flagAssetKey = it.flagAssetKey, annualVisitors = it.annualVisitors,
                    lastVisitedOn = if (through == null) it.lastVisitedOn else lastInPeriod[it.geoEntityId],
                    isoAlpha3 = it.isoAlpha3, categoryCodes = it.categoryCodes,
                    airportIatas = airportsByCountry[it.geoEntityId].orEmpty().sorted(), population = it.population, safetyLevel = it.safetyLevel,
                    visits = ((flightVisits[it.geoEntityId] ?: 0) + (sourceVisits[it.geoEntityId] ?: 0)).coerceAtLeast(1),
                    mappa = if (!allTime) null else {
                        val measured = measuredStays[it.geoEntityId].orEmpty()
                        val open = (flightVisits[it.geoEntityId] ?: 0) - measured.size
                        val visits = presence.episodes[id].orEmpty()
                        // Avoid copying episode lists for the common cases where only one source contributes.
                        val episodes = when {
                            visits.isEmpty() -> measured
                            measured.isEmpty() -> visits
                            else -> visits + measured
                        }
                        val totals = mappaTotals(
                            episodes,
                            presence.discoveries[id].orEmpty().size,
                            it.isoAlpha3?.let { code -> continents.assignmentOf(code)?.productContinent?.name },
                        )
                        val firstMeasured = totals.firstYear
                        val firstFlight = firstLanding[it.geoEntityId]
                        val firstYear = when {
                            firstMeasured == null -> firstFlight
                            firstFlight == null -> firstMeasured
                            else -> minOf(firstMeasured, firstFlight)
                        }
                        totals.copy(
                            episodes = totals.episodes + open, visits = totals.visits + open,
                            firstYear = firstYear
                        )
                    },
                )
            },
            flights = flightStats.flights,
            distanceKm = flightStats.distanceKm,
            distanceCoverage = flightStats.distanceCoverage,
            airports = flightStats.airports,
            minutesInAir = flightStats.minutesInAir,
            timeInAirCoverage = flightStats.timeInAirCoverage,
            airlines = flightStats.airlines,
            monthly = flightStats.monthly,
            longestFlight = flightStats.longestFlight,
            shortestFlight = flightStats.shortestFlight,
            topAirport = flightStats.topAirport,
            topRoute = flightStats.topRoute,
            topAirline = flightStats.topAirline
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
