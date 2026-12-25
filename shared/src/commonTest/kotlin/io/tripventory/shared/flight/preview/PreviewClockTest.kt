package io.tripventory.shared.flight.preview

import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PreviewClockTest {
    @Test
    fun `maps a midpoint across midnight UTC`() {
        val position = PreviewClock.at(
            departureUtc = Instant.parse("2026-12-31T23:30:00Z"),
            arrivalUtc = Instant.parse("2027-01-01T00:30:00Z"),
            distanceFraction = 0.5,
        )

        assertEquals(0.5, position.distanceFraction)
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), position.approximateUtc)
    }

    @Test
    fun `maps a leap-day boundary`() {
        val position = PreviewClock.at(
            departureUtc = Instant.parse("2028-02-28T23:30:00Z"),
            arrivalUtc = Instant.parse("2028-02-29T00:30:00Z"),
            distanceFraction = 0.5,
        )

        assertEquals(Instant.parse("2028-02-29T00:00:00Z"), position.approximateUtc)
    }

    @Test
    fun `a reverse seek clamps to departure`() {
        val position = PreviewClock.at(
            departureUtc = Instant.parse("2026-12-24T07:00:00Z"),
            arrivalUtc = Instant.parse("2026-12-24T09:00:00Z"),
            distanceFraction = -0.25,
        )

        assertEquals(0.0, position.distanceFraction)
        assertEquals(Instant.parse("2026-12-24T07:00:00Z"), position.approximateUtc)
    }

    @Test
    fun `unknown arrival returns only the fraction`() {
        val position = PreviewClock.at(bounds = null, distanceFraction = 0.75)

        assertEquals(0.75, position.distanceFraction)
        assertNull(position.approximateUtc)
    }

    @Test
    fun `equal bounds return only the fraction`() {
        val instant = Instant.parse("2026-12-24T07:00:00Z")
        val position = PreviewClock.at(
            departureUtc = instant,
            arrivalUtc = instant,
            distanceFraction = 0.5,
        )

        assertEquals(0.5, position.distanceFraction)
        assertNull(position.approximateUtc)
    }

    @Test
    fun `maps a UTC date-line crossing`() {
        val position = PreviewClock.at(
            departureUtc = Instant.parse("2026-12-24T23:00:00Z"),
            arrivalUtc = Instant.parse("2026-12-25T01:00:00Z"),
            distanceFraction = 0.5,
        )

        assertEquals(Instant.parse("2026-12-25T00:00:00Z"), position.approximateUtc)
    }
}
