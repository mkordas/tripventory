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
        val counts = IntArray(12)
        val distances = DoubleArray(12)
        flights.forEach { flight ->
            val index = flight.departure.atZone(zone).monthValue - 1
            counts[index]++
            distances[index] += flight.km
        }
        return counts.indices.map { OverviewMonth(it + 1, counts[it], distances[it]) }
    }

    fun longest(flights: List<FlownFlight>, zone: ZoneId): OverviewFlightHighlight? =
        flights.asSequence().filter { it.km > 0.0 }.maxWithOrNull(compareBy<FlownFlight> { it.km }.thenByDescending { it.departure })?.highlight(zone)

    fun shortest(flights: List<FlownFlight>, zone: ZoneId): OverviewFlightHighlight? =
        flights.asSequence().filter { it.km > 0.0 }.minWithOrNull(compareBy<FlownFlight> { it.km }.thenBy { it.departure })?.highlight(zone)

    /** The airport used most often as a departure or arrival; a flight between two visits of it counts each end. */
    fun topAirport(flights: List<FlownFlight>): OverviewTop? {
        val counts = mutableMapOf<String, Int>()
        flights.forEach { flight ->
            if (flight.originIata.isNotBlank()) counts.merge(flight.originIata, 1, Int::plus)
            if (flight.destinationIata.isNotBlank()) counts.merge(flight.destinationIata, 1, Int::plus)
        }
        return top(counts)
    }

    /** The airport pair flown most often, in either direction, written `AAA–BBB` with the codes in alphabetical order. */
    fun topRoute(flights: List<FlownFlight>): OverviewTop? {
        val counts = mutableMapOf<String, Int>()
        flights.forEach { flight ->
            val from = flight.originIata
            val to = flight.destinationIata
            if (from.isNotBlank() && to.isNotBlank()) {
                val label = if (from <= to) "$from–$to" else "$to–$from"
                counts.merge(label, 1, Int::plus)
            }
        }
        return top(counts)
    }

    fun topAirline(flights: List<FlownFlight>): OverviewTop? =
        top(flights.asSequence().mapNotNull { it.carrier }.filter { it.isNotBlank() }.groupingBy { it }.eachCount())

    private fun top(counts: Map<String, Int>): OverviewTop? =
        counts.entries.minWithOrNull(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            ?.let { OverviewTop(it.key, it.value) }

    private fun FlownFlight.highlight(zone: ZoneId) =
        OverviewFlightHighlight(originIata, destinationIata, km, departure.atZone(zone).toLocalDate().toString())
}
