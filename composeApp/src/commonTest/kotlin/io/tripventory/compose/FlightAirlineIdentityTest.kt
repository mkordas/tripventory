package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertEquals

class FlightAirlineIdentityTest {
    @Test
    fun bundledMarksAreAvailableForTheCuratedCarriers() {
        for (code in listOf("AF", "AY", "DL", "KL", "LO", "LX", "U2")) {
            assertNotNull(flightAirlineMarkResource(code, "${code}123", "2026-12-14T12:30"))
        }
    }

    @Test
    fun explicitCodeTakesPrecedenceAndUnknownCodeDoesNotGuess() {
        val lot = flightAirlineMarkResource("LO", "LO123", "2026-12-14")
        assertNotNull(lot)
        assertEquals(lot, flightAirlineMarkResource(" lo ", "AF123", "2026-12-14"))
        assertNull(flightAirlineMarkResource("XX", "LO123", "2026-12-14"))
        assertNull(flightAirlineMarkResource("LOT", "LO123", "2026-12-14"))
    }

    @Test
    fun numberedFlightFallbackIsStrict() {
        assertNotNull(flightAirlineMarkResource(null, "u2 123", "2026-12-14"))
        assertNotNull(flightAirlineMarkResource(null, "LO123A", "2026-12-14"))
        assertNull(flightAirlineMarkResource(null, "LO", "2026-12-14"))
        assertNull(flightAirlineMarkResource(null, "LOT123", "2026-12-14"))
        assertNull(flightAirlineMarkResource(null, "XX123", "2026-12-14"))
    }

    @Test
    fun historicalOrMissingDateDoesNotShowCurrentMark() {
        assertNull(flightAirlineMarkResource("LX", "LX123", "2001-12-14"))
        assertNull(flightAirlineMarkResource("LO", "LO123", null))
        assertNull(flightAirlineMarkResource("LO", "LO123", "2026-02-31"))
        assertNotNull(flightAirlineMarkResource("LO", "LO123", "2010-01-01"))
    }
}
