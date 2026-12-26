package io.tripventory.dashboard.application

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import io.tripventory.countries.application.FlightAirportRead
import io.tripventory.shared.domain.StatisticsCoverage
import io.tripventory.shared.domain.StatisticsCoverageState

/** A flown (COMPLETED or DIVERTED) flight reduced to what the Overview figures need. */
internal data class FlownFlight(
    val departure: Instant?, val arrival: Instant?, val departureDate: LocalDate,
    val origin: FlightAirportRead?, val destination: FlightAirportRead?, val km: Double?, val carrier: String?,
    val scheduledDepartureDate: LocalDate, val precision: String = "EXACT_INSTANT"
)

data class OverviewMonth(val month: Int, val flights: Int, val distanceKm: Double)
data class OverviewFlightHighlight(val originIata: String, val destinationIata: String, val distanceKm: Double, val date: String?)
data class OverviewTop(val label: String, val count: Int)

internal data class OverviewFlightSummary(
    val availableYears: Set<Int>,
    val flights: Int,
    val distanceKm: Double,
    val distanceCoverage: StatisticsCoverage,
    val airports: Int,
    val minutesInAir: Long,
    val timeInAirCoverage: StatisticsCoverage,
    val airlines: Int,
    val monthly: List<OverviewMonth>,
    val longestFlight: OverviewFlightHighlight?,
    val shortestFlight: OverviewFlightHighlight?,
    val topAirport: OverviewTop?,
    val topRoute: OverviewTop?,
    val topAirline: OverviewTop?,
)

/** Flight totals, monthly chart and favourites all share the same selected period and departure time zone. */
internal object OverviewHighlights {
    fun summarize(
        flights: Sequence<FlownFlight>,
        zone: ZoneId,
        inPeriod: (Int) -> Boolean = { true },
        useScheduledLocalDate: Boolean = false,
    ): OverviewFlightSummary {
        val years = mutableSetOf<Int>()
        val airportIds = mutableSetOf<UUID>()
        val airportCounts = mutableMapOf<String, Int>()
        val routeCounts = mutableMapOf<Pair<String, String>, Int>()
        val carrierCounts = mutableMapOf<String, Int>()
        val monthlyCounts = IntArray(12)
        val monthlyDistances = DoubleArray(12)
        var flightCount = 0
        var distanceKm = 0.0
        var knownDistances = 0
        var missingDistances = 0
        var minutesInAir = 0L
        var knownAirTimes = 0
        var missingAirTimes = 0
        var longest: FlownFlight? = null
        var shortest: FlownFlight? = null
        var longestDay: LocalDate? = null
        var shortestDay: LocalDate? = null

        val byDepartureWithinDay = compareBy<FlownFlight>(
            { it.departure == null }, { it.departure },
            { it.origin?.iata.orEmpty() }, { it.destination?.iata.orEmpty() },
        )
        fun earlier(flight: FlownFlight, day: LocalDate, previous: FlownFlight, previousDay: LocalDate?): Boolean {
            val byDay = day.compareTo(checkNotNull(previousDay))
            return byDay < 0 || (byDay == 0 && byDepartureWithinDay.compare(flight, previous) < 0)
        }
        for (flight in flights) {
            val departure = flight.calendarDay(zone, useScheduledLocalDate)
            years.add(departure.year)
            if (!inPeriod(departure.year)) continue

            flightCount++
            flight.km?.let {
                distanceKm += it
                knownDistances++
            } ?: missingDistances++
            if (flight.departure != null && flight.arrival != null) {
                minutesInAir += Duration.between(flight.departure, flight.arrival).toMinutes().coerceAtLeast(0)
                knownAirTimes++
            } else missingAirTimes++
            val month = departure.monthValue - 1
            if (flight.precision != "YEAR") {
                monthlyCounts[month]++
                monthlyDistances[month] += flight.km ?: 0.0
            }
            flight.origin?.let { airportIds.add(it.id) }
            flight.destination?.let { airportIds.add(it.id) }

            val originIata = flight.origin?.iata.orEmpty()
            val destinationIata = flight.destination?.iata.orEmpty()
            if (originIata.isNotBlank()) airportCounts.merge(originIata, 1, Int::plus)
            if (destinationIata.isNotBlank()) airportCounts.merge(destinationIata, 1, Int::plus)
            if (originIata.isNotBlank() && destinationIata.isNotBlank()) {
                val route = if (originIata <= destinationIata) originIata to destinationIata else destinationIata to originIata
                routeCounts.merge(route, 1, Int::plus)
            }
            flight.carrier?.takeIf(String::isNotBlank)?.let { carrierCounts.merge(it, 1, Int::plus) }

            val km = flight.km
            if (km != null && km > 0.0) {
                val previousLongest = longest
                val previousShortest = shortest
                val longestKm = previousLongest?.km
                val shortestKm = previousShortest?.km
                if (previousLongest == null || longestKm == null || km > longestKm ||
                    (km == longestKm && earlier(flight, departure, previousLongest, longestDay))) {
                    longest = flight
                    longestDay = departure
                }
                if (previousShortest == null || shortestKm == null || km < shortestKm ||
                    (km == shortestKm && earlier(flight, departure, previousShortest, shortestDay))) {
                    shortest = flight
                    shortestDay = departure
                }
            }
        }

        return OverviewFlightSummary(
            years, flightCount, distanceKm,
            StatisticsCoverage.fromInputs(knownDistances, missingDistances),
            airportIds.size, minutesInAir,
            StatisticsCoverage.fromInputs(knownAirTimes, missingAirTimes), carrierCounts.size,
            monthlyCounts.indices.map { OverviewMonth(it + 1, monthlyCounts[it], monthlyDistances[it]) },
            longest?.highlight(checkNotNull(longestDay)),
            shortest?.highlight(checkNotNull(shortestDay)),
            top(airportCounts),
            top(routeCounts.mapKeys { (route, _) -> "${route.first}–${route.second}" }),
            top(carrierCounts),
        )
    }

    private fun top(counts: Map<String, Int>): OverviewTop? =
        counts.entries.minWithOrNull(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            ?.let { OverviewTop(it.key, it.value) }

    private fun FlownFlight.calendarDay(zone: ZoneId, useScheduledLocalDate: Boolean): LocalDate =
        departureDate

    private fun FlownFlight.highlight(day: LocalDate) = km?.let { knownKm ->
        OverviewFlightHighlight(
            origin?.iata.orEmpty(), destination?.iata.orEmpty(), knownKm,
            day.toString().takeUnless { precision == "MONTH" || precision == "YEAR" },
        )
    }
}
