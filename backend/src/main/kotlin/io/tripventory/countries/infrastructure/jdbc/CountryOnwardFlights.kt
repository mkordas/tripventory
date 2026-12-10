package io.tripventory.countries.infrastructure.jdbc

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

internal data class CountryDeparture(val id: UUID, val airportId: UUID, val at: Instant?, val date: LocalDate) {
    val sortAt: Instant = at ?: date.atStartOfDay().toInstant(ZoneOffset.UTC)
}

internal data class CountryArrival(val id: UUID, val at: Instant?, val date: LocalDate)

/**
 * The next departure is the earliest eligible one across all airports. Two timed events compare by
 * instant; when either time is missing, eligibility compares local dates. Ties use PostgreSQL UUID order.
 */
internal class CountryOnwardFlights(departures: List<CountryDeparture>, arrivals: List<CountryArrival>) {
    private val order = compareBy<CountryDeparture> { it.sortAt }.thenComparator { a, b ->
        compareUnsigned(a.id.mostSignificantBits, b.id.mostSignificantBits).takeIf { it != 0 }
            ?: compareUnsigned(a.id.leastSignificantBits, b.id.leastSignificantBits)
    }
    private val timed = departures.filter { it.at != null }.sortedWith(order)
    private val dateOnly = departures.filter { it.at == null }.sortedWith(order)
    private val nextForDateOnly = dateOnlyArrivals(departures, arrivals)

    fun next(arrival: CountryArrival): CountryDeparture? {
        val at = arrival.at ?: return nextForDateOnly[arrival.id]
        val nextTimed = firstEligible(timed, arrival.id) { it.sortAt >= at }
        val nextDateOnly = firstEligible(dateOnly, arrival.id) { it.date >= arrival.date }
        return earlier(nextTimed, nextDateOnly)
    }

    private inline fun firstEligible(
        departures: List<CountryDeparture>, excluded: UUID, eligible: (CountryDeparture) -> Boolean
    ): CountryDeparture? {
        var low = 0
        var high = departures.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (eligible(departures[middle])) high = middle else low = middle + 1
        }
        val first = departures.getOrNull(low)
        return if (first?.id == excluded) departures.getOrNull(low + 1) else first
    }

    // Sweep by local date, retaining the best two by the original instant/UUID order.
    // The second candidate matters when the earliest departure is the arrival's own flight.
    private fun dateOnlyArrivals(
        departures: List<CountryDeparture>, arrivals: List<CountryArrival>
    ): Map<UUID, CountryDeparture?> {
        val untimed = arrivals.filter { it.at == null }.sortedByDescending { it.date }
        if (untimed.isEmpty()) return emptyMap()
        val byDate = departures.sortedByDescending { it.date }
        var index = 0
        var first: CountryDeparture? = null
        var second: CountryDeparture? = null
        return untimed.associate { arrival ->
            while (index < byDate.size && byDate[index].date >= arrival.date) {
                val candidate = byDate[index++]
                val best = first
                if (best == null || order.compare(candidate, best) < 0) {
                    second = best
                    first = candidate
                } else {
                    second = earlier(second, candidate)
                }
            }
            arrival.id to if (first?.id == arrival.id) second else first
        }
    }

    private fun earlier(a: CountryDeparture?, b: CountryDeparture?): CountryDeparture? = when {
        a == null -> b
        b == null || order.compare(a, b) <= 0 -> a
        else -> b
    }

    private fun compareUnsigned(a: Long, b: Long) = java.lang.Long.compareUnsigned(a, b)
}
