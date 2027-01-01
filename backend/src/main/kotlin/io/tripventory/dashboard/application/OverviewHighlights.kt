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
    val scheduledDepartureDate: LocalDate,
    val timePrecision: String = "EXACT_INSTANT",
    val originAirportId: UUID? = origin?.id,
    val destinationAirportId: UUID? = destination?.id,
    val coherentDuration: Boolean = true,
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
    val dateOnlyFlights: Int,
    val monthOnlyFlights: Int,
    val yearOnlyFlights: Int,
)

/** Flight totals, monthly chart and favourites all share the same selected period and departure time zone. */
internal object OverviewHighlights {
    fun summarize(
        flights: Sequence<FlownFlight>,
        zone: ZoneId,
        inPeriod: (Int) -> Boolean = { true },
        useScheduledLocalDate: Boolean = false,
        /** Month and custom range: the flight's whole recorded span must lie inside these inclusive local days. */
        within: ClosedRange<LocalDate>? = null,
    ): OverviewFlightSummary {
        val years = mutableSetOf<Int>()
        val airportIds = mutableSetOf<UUID>()
        val airportCounts = mutableMapOf<String, Int>()
        val routeCounts = mutableMapOf<Pair<String, String>, Int>()
        val carrierCounts = mutableMapOf<String, Int>()
        val monthlyCounts = IntArray(12)
        val monthlyDistances = DoubleArray(12)
        var flightCount = 0
        var dateOnlyFlights = 0
        var monthOnlyFlights = 0
        var yearOnlyFlights = 0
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
            if (within != null && !spanWithin(departure, flight.timePrecision, within)) continue

            flightCount++
            when (flight.timePrecision) {
                "DATE_ONLY" -> dateOnlyFlights++
                "MONTH" -> monthOnlyFlights++
                "YEAR" -> yearOnlyFlights++
            }
            flight.km?.let {
                distanceKm += it
                knownDistances++
            } ?: missingDistances++
            val airMinutes = if (flight.timePrecision == "EXACT_INSTANT" && flight.coherentDuration && flight.departure != null && flight.arrival != null)
                Duration.between(flight.departure, flight.arrival).toMinutes().takeIf { it >= 0 } else null
            if (airMinutes != null) { minutesInAir += airMinutes; knownAirTimes++ } else missingAirTimes++
            if (flight.timePrecision != "YEAR") {
                val month = departure.monthValue - 1
                monthlyCounts[month]++
                monthlyDistances[month] += flight.km ?: 0.0
            }
            flight.originAirportId?.let(airportIds::add)
            flight.destinationAirportId?.let(airportIds::add)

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
            top(carrierCounts), dateOnlyFlights, monthOnlyFlights, yearOnlyFlights,
        )
    }

    /** A MONTH or YEAR record is never narrowed to its placeholder day. */
    internal fun spanWithin(day: LocalDate, timePrecision: String, range: ClosedRange<LocalDate>): Boolean {
        val start = when (timePrecision) {
            "YEAR" -> day.withDayOfYear(1)
            "MONTH" -> day.withDayOfMonth(1)
            else -> day
        }
        val end = when (timePrecision) {
            "YEAR" -> day.withDayOfYear(day.lengthOfYear())
            "MONTH" -> day.withDayOfMonth(day.lengthOfMonth())
            else -> day
        }
        return start >= range.start && end <= range.endInclusive
    }

    private fun top(counts: Map<String, Int>): OverviewTop? =
        counts.entries.minWithOrNull(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            ?.let { OverviewTop(it.key, it.value) }

    private fun FlownFlight.calendarDay(zone: ZoneId, useScheduledLocalDate: Boolean): LocalDate =
        departureDate // both modes use recorded effective origin-local date, never device timezone

    private fun FlownFlight.highlight(day: LocalDate) = km?.let { knownKm ->
        OverviewFlightHighlight(
            origin?.iata.orEmpty(), destination?.iata.orEmpty(), knownKm,
            when (timePrecision) {
                "YEAR" -> day.year.toString()
                "MONTH" -> day.toString().take(7)
                else -> day.toString()
            },
        )
    }
}
