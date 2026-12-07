package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightNumberInputTest {
    @Test
    fun `flight numbers are recognised with or without a space and in any case`() {
        listOf("LH1363", "lh 1363", " DS1283 ", "U2 1234", "TV1001", "BA12A").forEach { assertTrue(FlightNumberInput.isFlightNumber(it), it) }
        assertEquals("LH1363", FlightNumberInput.normalize(" lh 1363 "))
    }

    @Test
    fun `airports cities and partial input keep the airport flow`() {
        listOf("KRK", "krk", "Kraków", "Frankfurt", "FRA · Frankfurt Airport", "LH", "LH1", "", "12345678").forEach {
            assertFalse(FlightNumberInput.isFlightNumber(it), it)
        }
    }
}
