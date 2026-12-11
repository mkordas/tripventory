package io.tripventory.countries

import io.tripventory.countries.infrastructure.jdbc.CountryArrival
import io.tripventory.countries.infrastructure.jdbc.CountryDeparture
import io.tripventory.countries.infrastructure.jdbc.CountryOnwardFlights
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random

class CountryOnwardFlightsTest {
    @Test
    fun `indexed lookup matches the original eligibility and ordering for mixed flight dates`() {
        val random = Random(291)
        val start = LocalDate.of(2026, 1, 1)
        val airport = UUID(0, 0)
        fun date() = start.plusDays(random.nextLong(7))
        fun instant(date: LocalDate): Instant? = if (random.nextBoolean()) null else
            date.atStartOfDay().toInstant(ZoneOffset.UTC).plusSeconds(random.nextLong(-3600, 25 * 3600))
        val departures = List(250) {
            val date = date()
            CountryDeparture(UUID(random.nextLong(), random.nextLong()), airport, instant(date), date)
        } + listOf(
            CountryDeparture(UUID(0, 1), airport, null, start),
            CountryDeparture(UUID(-1, -1), airport, null, start),
        )
        val arrivals = departures.map {
            val date = date()
            CountryArrival(it.id, instant(date), date)
        } + listOf(CountryArrival(UUID(0, 1), null, start), CountryArrival(UUID(0, 2), null, start))
        val distinctArrivals = arrivals.associateBy { it.id }.values.toList()
        val index = CountryOnwardFlights(departures, distinctArrivals)
        val order = compareBy<CountryDeparture>({ it.at ?: it.date.atStartOfDay().toInstant(ZoneOffset.UTC) }, { it.id.toString() })

        distinctArrivals.forEach { arrival ->
            val expected = departures.filter { departure ->
                departure.id != arrival.id &&
                    (if (arrival.at != null && departure.at != null) departure.at >= arrival.at else departure.date >= arrival.date)
            }.minWithOrNull(order)
            assertEquals(expected, index.next(arrival), arrival.toString())
        }
    }
}
