package io.tripventory.dashboard.application

import io.tripventory.countries.application.OverviewFlightRead
import io.tripventory.countries.application.landingDate
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.toKotlinLocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

class AnalyticsReadAllocationTest {
    @Test
    fun `canonical landing day equals the previous strict ISO date parser`() {
        // Every day in several representative Gregorian years, including century leap boundaries.
        for (year in listOf(0, 1900, 2000, 2024, 2100, 2200, 9999)) {
            var day = LocalDate.of(year, 1, 1)
            while (day.year == year) {
                val text = day.toString()
                val expected = WrappedSpan.day(LocalDate.parse(text).toKotlinLocalDate())
                assertEquals(expected to true, landingDate(text), text)
                day = day.plusDays(1)
            }
        }
        for (text in listOf("1900-02-29", "2100-02-29", "2024-02-30", "2024-04-31",
            "2024-00-01", "2024-13-01", "2024-01-00", "2024-01-32", "2024/01/01",
            "2024-0a-01", "２０２４-01-01", "2024-01-0١", "2024- 1-01", "+024-01-01")) {
            assertEquals(null to false, landingDate(text), text)
        }
        assertEquals(WrappedSpan.month(2024, 2) to false, landingDate("2024-02"))
        assertEquals(WrappedSpan.year(2024) to false, landingDate("2024"))
        assertEquals(null to false, landingDate("unknown"))
        assertEquals(null to false, landingDate("2024-13"))
    }

    @Test
    fun `endpoint strings are reused only within the snapshot without changing flight evidence`() {
        val origin = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val destination = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val day = LocalDate.of(2024, 2, 29)
        val row = OverviewFlightRead(
            departure = null, arrival = null, departureDate = day,
            origin = null, destination = null, carrier = null, scheduledDepartureDate = day,
            timePrecision = "DATE_ONLY", flightId = UUID.fromString("00000000-0000-4000-8000-000000000003"),
            originAirportId = origin, destinationAirportId = destination, arrivalDate = day,
        )
        val next = row.copy(flightId = UUID.fromString("00000000-0000-4000-8000-000000000004"),
            originAirportId = UUID.fromString(origin.toString()), destinationAirportId = UUID.fromString(destination.toString()))
        val memo = HashMap<UUID, String>()
        val first = analyticsFlight(row, 100.0, memo)
        val second = analyticsFlight(next, 100.0, memo)
        assertEquals(analyticsFlight(row, 100.0), first)
        assertEquals(analyticsFlight(next, 100.0), second)
        assertSame(first.originAirportId, second.originAirportId)
        assertSame(first.destinationAirportId, second.destinationAirportId)
        assertEquals(2, memo.size)
        val diverted = row.copy(diverted = true, destinationAirportId = null, arrivalDate = null)
        val unknown = analyticsFlight(diverted, 100.0, memo)
        assertEquals(analyticsFlight(diverted, 100.0), unknown)
        assertNull(unknown.destinationAirportId)
        assertNull(unknown.distanceKm)
        assertEquals(2, memo.size)
    }
}
