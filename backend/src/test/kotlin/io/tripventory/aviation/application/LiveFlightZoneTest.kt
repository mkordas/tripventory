package io.tripventory.aviation.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZoneOffset

class LiveFlightZoneTest {
    @Test
    fun `first valid scheduled or airport zone wins before UTC fallback`() {
        val berlin = ZoneId.of("Europe/Berlin")
        val london = ZoneId.of("Europe/London")
        assertEquals(berlin, resolveLiveFlightZone("Europe/Berlin", "Europe/London"))
        for (invalid in listOf(null, "", "  ", "Not/AZone")) {
            assertEquals(london, resolveLiveFlightZone(invalid, "Europe/London"))
        }
        assertEquals(ZoneOffset.UTC, resolveLiveFlightZone("Not/AZone", null))
    }
}
