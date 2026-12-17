package io.tripventory.dashboard.application

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** A flown (COMPLETED or DIVERTED) flight reduced to what the Overview figures need. */
internal data class FlownFlight(
    val departure: Instant, val arrival: Instant, val originId: UUID, val destinationId: UUID,
    val originIata: String, val destinationIata: String, val km: Double, val carrier: String?,
    val scheduledDepartureDate: LocalDate
)

data class OverviewMonth(val month: Int, val flights: Int, val distanceKm: Double)
data class OverviewFlightHighlight(val originIata: String, val destinationIata: String, val distanceKm: Double, val date: String?)
data class OverviewTop(val label: String, val count: Int)

internal data class OverviewFlightSummary(
    val availableYears: Set<Int>,
    val flights: Int,
    val distanceKm: Double,
    val airports: Int,
    val minutesInAir: Long,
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
        var minutesInAir = 0L
        var longest: FlownFlight? = null
        var shortest: FlownFlight? = null

        for (flight in flights) {
            val departure = if (useScheduledLocalDate) flight.scheduledDepartureDate
                else flight.departure.atZone(zone).toLocalDate()
            years.add(departure.year)
            if (!inPeriod(departure.year)) continue

            flightCount++
            distanceKm += flight.km
            minutesInAir += Duration.between(flight.departure, flight.arrival).toMinutes().coerceAtLeast(0)
            val month = departure.monthValue - 1
            monthlyCounts[month]++
            monthlyDistances[month] += flight.km
            airportIds.add(flight.originId)
            airportIds.add(flight.destinationId)

            val originIata = flight.originIata
            val destinationIata = flight.destinationIata
            if (originIata.isNotBlank()) airportCounts.merge(originIata, 1, Int::plus)
            if (destinationIata.isNotBlank()) airportCounts.merge(destinationIata, 1, Int::plus)
            if (originIata.isNotBlank() && destinationIata.isNotBlank()) {
                val route = if (originIata <= destinationIata) originIata to destinationIata else destinationIata to originIata
                routeCounts.merge(route, 1, Int::plus)
            }
            flight.carrier?.takeIf(String::isNotBlank)?.let { carrierCounts.merge(it, 1, Int::plus) }

            if (flight.km > 0) {
                val previousLongest = longest
                val previousShortest = shortest
                if (previousLongest == null || flight.km > previousLongest.km ||
                    (flight.km == previousLongest.km && flight.departure < previousLongest.departure)) {
                    longest = flight
                }
                if (previousShortest == null || flight.km < previousShortest.km ||
                    (flight.km == previousShortest.km && flight.departure < previousShortest.departure)) {
                    shortest = flight
                }
            }
        }

        return OverviewFlightSummary(
            years, flightCount, distanceKm, airportIds.size, minutesInAir, carrierCounts.size,
            monthlyCounts.indices.map { OverviewMonth(it + 1, monthlyCounts[it], monthlyDistances[it]) },
            longest?.highlight(zone),
            shortest?.highlight(zone),
            top(airportCounts),
            top(routeCounts.mapKeys { (route, _) -> "${route.first}–${route.second}" }),
            top(carrierCounts),
        )
    }

    private fun top(counts: Map<String, Int>): OverviewTop? =
        counts.entries.minWithOrNull(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            ?.let { OverviewTop(it.key, it.value) }

    private fun FlownFlight.highlight(zone: ZoneId) =
        OverviewFlightHighlight(originIata, destinationIata, km, departure.atZone(zone).toLocalDate().toString())
}
