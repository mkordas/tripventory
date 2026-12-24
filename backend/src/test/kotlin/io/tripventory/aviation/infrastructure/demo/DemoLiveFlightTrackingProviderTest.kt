package io.tripventory.aviation.infrastructure.demo

import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.geography.domain.Airport
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoLiveFlightTrackingProviderTest {
    private val krk = Airport(UUID.randomUUID(), "KRK", "EPKK", "Krakow", "Krakow", "Poland", 50.0777, 19.7848, "ACTIVE", "Europe/Warsaw")
    private val cdg = Airport(UUID.randomUUID(), "CDG", "LFPG", "Charles de Gaulle", "Paris", "France", 49.0097, 2.5479, "ACTIVE", "Europe/Paris")
    private val dep = Instant.parse("2026-12-22T10:00:00Z")
    private val arr = Instant.parse("2026-12-22T12:30:00Z")

    private fun ctx(status: String, number: String = "LO3004") = LiveFlightLookupContext(
        key = LiveFlightKey(number, dep.atZone(ZoneOffset.UTC).toLocalDate(), "KRK", "CDG", dep),
        origin = krk, destination = cdg,
        scheduledDepartureAt = dep, scheduledArrivalAt = arr,
        flightStatus = status, departureLocalDate = dep.atZone(ZoneOffset.UTC).toLocalDate()
    )

    @Test
    fun `cancelled flight returns null and active or completed flights return synthetic telemetry`() {
        val mid = DemoLiveFlightTrackingProvider(Clock.fixed(dep.plusSeconds(3600), ZoneOffset.UTC))
        assertNull(mid.fetch(ctx("CANCELLED")))

        val active = assertNotNull(mid.fetch(ctx("PLANNED")))
        assertEquals("DEMO_SYNTHETIC", active.providerCode)
        assertEquals("ENROUTE", active.operationalStatus)
        assertTrue(active.historicalTrack.size >= 2)
        assertTrue(active.aircraftRegistration?.startsWith("SYN-") == true)
        assertTrue(!active.aircraftRegistration.contains("--"))

        val done = assertNotNull(DemoLiveFlightTrackingProvider(Clock.fixed(arr.plusSeconds(600), ZoneOffset.UTC)).fetch(ctx("COMPLETED")))
        assertEquals("ARRIVED", done.operationalStatus)
        assertEquals(37, done.historicalTrack.size)
    }
}
