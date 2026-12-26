package io.tripventory.dashboard.application

import io.tripventory.shared.api.AnalyticsCoverageDto
import io.tripventory.shared.domain.analytics.*
import kotlinx.datetime.toKotlinLocalDate
import org.springframework.transaction.annotation.Isolation
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.StatisticsCoverage
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DateTimeException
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
    val visits: Int = 1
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
    val minutesCoverage: AnalyticsCoverageDto? = null
)

/** Summary, country stays and highlights use one origin-local analytics snapshot. */
@Service
class OverviewStatsService(private val loader: TravelAnalyticsFactsLoader) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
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
        val snapshot = loader.snapshot(userId, acceptLanguage, phaseObserver)
        val facts = snapshot.facts
        val period = when {
            year != null -> AnalyticsPeriod.Year(year)
            through != null -> AnalyticsPeriod.Through(through)
            else -> AnalyticsPeriod.Lifetime
        }
        val summary = TravelAnalytics.summarize(facts, period, today = java.time.LocalDate.now(zone).toKotlinLocalDate())
        val totals = summary.flights
        val flown = snapshot.flights.flights.asSequence().mapIndexed { index, flight ->
            val segment = facts.flights[index]
            FlownFlight(flight.departure, flight.arrival, flight.departureDate, flight.origin, flight.destination,
                segment.distanceKm?.toDouble(), flight.carrier, flight.scheduledDepartureDate, flight.timePrecision)
        }
        val flightStats = OverviewHighlights.summarize(flown, zone, inPeriod, useScheduledLocalDate = studioFlightCalendar)
        val years = flightStats.availableYears.toMutableSet()
        facts.evidence.forEach { it.span?.let { span -> years += span.start.year; years += span.end.year } }
        val airportsByCountry = mutableMapOf<UUID, MutableSet<String>>()
        snapshot.flights.landings.forEach { landing ->
            if (allTime || inPeriod(landing.arrivedOn.substringBefore('-').toIntOrNull())) {
                val iata = landing.destinationIata?.trim()?.uppercase()
                if (!iata.isNullOrEmpty()) {
                    airportsByCountry.getOrPut(landing.countryId) { mutableSetOf() }.add(iata)
                    landing.constituentId?.let { airportsByCountry.getOrPut(it) { mutableSetOf() }.add(iata) }
                }
            }
        }
        val entries = TravelAnalytics.items(facts, period, AnalyticsKind.COUNTRY, AnalyticsStatus.ALL)
            .filterIsInstance<AnalyticsEntityItem>().associateBy { UUID.fromString(it.entityId) }
        val total = snapshot.catalog.totalCount
        val visited = snapshot.catalog.countries.filter { it.geoEntityId in entries }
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
                    lastVisitedOn = entries.getValue(it.geoEntityId).lastDay?.toString(),
                    isoAlpha3 = it.isoAlpha3, categoryCodes = it.categoryCodes,
                    airportIatas = airportsByCountry[it.geoEntityId].orEmpty().sorted(), population = it.population, safetyLevel = it.safetyLevel,
                    visits = entries.getValue(it.geoEntityId).stays.coerceAtLeast(1)
                )
            },
            flights = totals.count,
            dateOnlyFlights = totals.dateOnly, monthOnlyFlights = totals.monthOnly, yearOnlyFlights = totals.yearOnly,
            possibleFlights = totals.possible,
            minutesCoverage = AnalyticsCoverageDto(totals.minutesCoverage.state.name, totals.minutesCoverage.missingCount),
            distanceKm = totals.distanceKm.toDouble(),
            distanceCoverage = flightStats.distanceCoverage,
            airports = summary.kinds.single { it.kind == AnalyticsKind.AIRPORT }.inPeriod,
            minutesInAir = totals.minutesInAir,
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

    private fun zone(requested: String?): ZoneId {
        val trimmed = requested?.trim()
        if (trimmed.isNullOrEmpty()) return ZoneOffset.UTC
        require(trimmed.length <= 80) { "Time zone identifier is too long" }
        return try { ZoneId.of(trimmed) } catch (_: DateTimeException) { throw IllegalArgumentException("Unsupported IANA time zone: $trimmed") }
    }
}
