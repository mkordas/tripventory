package io.tripventory.countries.infrastructure.jdbc

import java.lang.reflect.Proxy
import java.sql.ResultSet
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class CountryFlightReadColumnsTest {
    @Test
    fun `every selected alias resolves once without assuming SQL order`() {
        val aliases = listOf("activity_id", "flight_status", "flight_number", "origin_airport_id", "destination_id", "destination_known", "coherent_duration", "carrier", "scheduled_dep_day", "dep_micros", "dep_day", "arr_micros", "arr_day", "time_precision", "departure_span_start", "departure_span_end", "mode")
        val positions = aliases.reversed().mapIndexed { index, alias -> alias to index + 1 }.toMap()
        val calls = mutableListOf<String>()
        val rs = Proxy.newProxyInstance(ResultSet::class.java.classLoader, arrayOf(ResultSet::class.java)) { _, method, args ->
            check(method.name == "findColumn")
            val alias = args!![0] as String
            calls.add(alias)
            positions.getValue(alias)
        } as ResultSet
        val columns = CountryFlightReadColumns(rs)
        assertEquals(aliases, calls)
        repeat(3000) {
            assertEquals(aliases.map { alias -> positions.getValue(alias) }, listOf(
                columns.id, columns.status, columns.flightNumber, columns.origin, columns.destination, columns.destinationKnown, columns.coherentDuration, columns.carrier, columns.scheduledDepartureDay, columns.departureMicros, columns.departureDay, columns.arrivalMicros, columns.arrivalDay, columns.precision, columns.spanStart, columns.spanEnd, columns.mode
            ))
        }
        assertEquals(aliases, calls)
    }
    @Test
    fun `identical flight days reuse the immutable date without conflating midnight or diverted dates`() {
        val departure = java.time.LocalDate.of(2024, 2, 29)
        val day = departure.toEpochDay()
        val arrival = reuseFlightDay(day + 1, day, departure)
        kotlin.test.assertEquals(java.time.LocalDate.of(2024, 3, 1), arrival)
        kotlin.test.assertSame(departure, reuseFlightDay(day, day, departure))
        kotlin.test.assertSame(arrival, reuseFlightDay(day + 1, day, departure, day + 1, arrival))
        kotlin.test.assertEquals(departure.minusDays(1), reuseFlightDay(day - 1, day, departure, day + 1, arrival))
        val beforeEpoch = java.time.LocalDate.of(1969, 12, 31)
        kotlin.test.assertSame(beforeEpoch, reuseFlightDay(-1, -1, beforeEpoch))
        kotlin.test.assertEquals(java.time.LocalDate.ofEpochDay(0), reuseFlightDay(0, -1, beforeEpoch))
    }

}
