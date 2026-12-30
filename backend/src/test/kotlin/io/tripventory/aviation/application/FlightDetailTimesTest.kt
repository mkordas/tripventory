package io.tripventory.aviation.application

import io.tripventory.aviation.domain.DateOnlyFlight
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.common.NotFoundException
import io.tripventory.shared.api.FlightDetailTimesDto
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FlightDetailTimesTest {
    private val flights = mock(FlightActivityRepository::class.java)
    private val owner = UUID.randomUUID()
    private val id = UUID.randomUUID()
    private val airports = UUID.randomUUID() to UUID.randomUUID()
    private val date = LocalDate.parse("2024-01-03")
    private val saved = DateOnlyFlight(id, owner, "SYNTH", "zz 123", "ZZ", "BCN", "HEL", date, date, Instant.EPOCH)
    private val calls = AtomicInteger()
    private val expected = FlightDetailTimesDto(scheduledDeparture = "2024-01-03T00:05")
    private val service = FlightDetailTimes(flights, listOf(FlightDetailTimesProvider { leg ->
        assertEquals(DetailLeg("ZZ123", date, "BCN", "HEL", airports), leg)
        calls.incrementAndGet()
        expected
    }))

    @Test
    fun concurrentOpensCoalesceAndCacheNeverBypassesOwnership() {
        `when`(flights.findDateOnlyByIdForUser(owner, id)).thenReturn(saved)
        `when`(flights.scheduledAirportIds(owner, id)).thenReturn(airports)
        val workers = Executors.newFixedThreadPool(4)
        try {
            val results = List(8) { workers.submit<FlightDetailTimesDto> { service.refresh(owner, id) } }
            results.forEach { assertEquals(expected, it.get(5, TimeUnit.SECONDS)) }
        } finally {
            workers.shutdownNow()
        }
        assertFailsWith<NotFoundException> { service.refresh(UUID.randomUUID(), id) }
        `when`(flights.findDateOnlyByIdForUser(owner, id)).thenReturn(null)
        assertFailsWith<NotFoundException> { service.refresh(owner, id) }
        assertEquals(1, calls.get())
    }

    @Test
    fun punctualitySharesPublicNumberCohortButNeverBypassesOwnership() {
        val secondId = UUID.randomUUID()
        `when`(flights.findDateOnlyByIdForUser(owner, id)).thenReturn(saved)
        `when`(flights.scheduledAirportIds(owner, id)).thenReturn(airports)
        `when`(flights.findDateOnlyByIdForUser(owner, secondId)).thenReturn(saved.copy(id = secondId,
            departureDate = date.plusDays(2), arrivalDate = date.plusDays(2)))
        `when`(flights.scheduledAirportIds(owner, secondId)).thenReturn(airports)
        val median = FlightDetailTimesDto(delaysAvailable = true)
        val providerCalls = mutableListOf<DetailLeg>()
        val scoped = FlightDetailTimes(flights, listOf(FlightDetailTimesProvider { leg ->
            providerCalls += leg
            if (leg.delays) median else expected
        }))
        assertEquals(median, scoped.refresh(owner, id, delays = true))
        assertEquals(median, scoped.refresh(owner, secondId, delays = true))
        assertFailsWith<NotFoundException> { scoped.refresh(UUID.randomUUID(), secondId, delays = true) }
        assertEquals(expected, scoped.refresh(owner, id))
        assertEquals(expected, scoped.refresh(owner, secondId))
        assertEquals(3, providerCalls.size)
        assertEquals(1, providerCalls.count { it.delays })
    }

    @Test
    fun noSpendForUnknownAirportsMalformedNumbersDiversionsOrCoarseDates() {
        `when`(flights.findDateOnlyByIdForUser(owner, id)).thenReturn(saved)
        assertEquals(FlightDetailTimesDto(), service.refresh(owner, id))
        `when`(flights.scheduledAirportIds(owner, id)).thenReturn(airports)
        for (flight in listOf(
            saved.copy(flightNumber = null), saved.copy(flightNumber = "123456"),
            saved.copy(flightNumber = "ZZ123/ABC"), saved.copy(flightNumber = "ZZ12345"),
            saved.copy(status = FlightStatus.DIVERTED),
            saved.copy(timePrecision = FlightTimePrecision.MONTH, departureDate = null, arrivalDate = null,
                departureSpanStart = date.withDayOfMonth(1), departureSpanEnd = date.withDayOfMonth(31)),
        )) {
            `when`(flights.findDateOnlyByIdForUser(owner, id)).thenReturn(flight)
            assertEquals(FlightDetailTimesDto(), service.refresh(owner, id))
        }
        assertEquals(0, calls.get())
    }
}
