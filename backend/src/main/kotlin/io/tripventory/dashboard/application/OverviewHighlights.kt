package io.tripventory.dashboard.application

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** A flown (COMPLETED or DIVERTED) flight reduced to what the Overview figures need. */
internal data class FlownFlight(
    val departure: Instant, val arrival: Instant, val originId: UUID, val destinationId: UUID,
    val originIata: String, val destinationIata: String, val km: Double, val carrier: String?
)

data class OverviewMonth(val month: Int, val flights: Int, val distanceKm: Double)
data class OverviewFlightHighlight(val originIata: String, val destinationIata: String, val distanceKm: Double, val date: String?)
data class OverviewTop(val label: String, val count: Int)

/**
 * Pure derivations over the flown flights of the selected period: the 12-month chart and the "favourites" tiles.
 * Distances are the same airport-to-airport great-circle estimates as the headline figures. Ties are broken by label so the
 * result never depends on query order.
 */
internal object OverviewHighlights {
    /** Twelve entries, January to December; all time sums the same calendar month of every year. */
    fun monthly(flights: List<FlownFlight>, zone: ZoneId): List<OverviewMonth> {
        val byMonth = flights.groupBy { it.departure.atZone(zone).monthValue }
        return (1..12).map { month ->
            val inMonth = byMonth[month].orEmpty()
            OverviewMonth(month, inMonth.size, inMonth.sumOf { it.km })
        }
    }

    fun longest(flights: List<FlownFlight>, zone: ZoneId): OverviewFlightHighlight? =
        flights.filter { it.km > 0.0 }.maxWithOrNull(compareBy<FlownFlight> { it.km }.thenByDescending { it.departure })?.highlight(zone)

    fun shortest(flights: List<FlownFlight>, zone: ZoneId): OverviewFlightHighlight? =
        flights.filter { it.km > 0.0 }.minWithOrNull(compareBy<FlownFlight> { it.km }.thenBy { it.departure })?.highlight(zone)

    /** The airport used most often as a departure or arrival; a flight between two visits of it counts each end. */
    fun topAirport(flights: List<FlownFlight>): OverviewTop? =
        top(flights.flatMap { listOf(it.originIata, it.destinationIata) })

    /** The airport pair flown most often, in either direction, written `AAA–BBB` with the codes in alphabetical order. */
    fun topRoute(flights: List<FlownFlight>): OverviewTop? =
        top(flights.filter { it.originIata.isNotBlank() && it.destinationIata.isNotBlank() }.map { listOf(it.originIata, it.destinationIata).sorted().joinToString("–") })

    fun topAirline(flights: List<FlownFlight>): OverviewTop? = top(flights.mapNotNull { it.carrier })

    private fun top(labels: List<String>): OverviewTop? =
        labels.filter { it.isNotBlank() }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .firstOrNull()?.let { OverviewTop(it.key, it.value) }

    private fun FlownFlight.highlight(zone: ZoneId) =
        OverviewFlightHighlight(originIata, destinationIata, km, departure.atZone(zone).toLocalDate().toString())
}
