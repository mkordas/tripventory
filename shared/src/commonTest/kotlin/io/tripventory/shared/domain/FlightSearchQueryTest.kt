package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertFailsWith

class FlightSearchQueryTest {
    @Test
    fun `valid route and leap date are accepted`() {
        FlightSearchQuery("KRK", "FRA", "2028-02-29")
    }

    @Test
    fun `same origin and destination are rejected`() {
        assertFailsWith<IllegalArgumentException> { FlightSearchQuery("KRK", "KRK", "2028-02-29") }
    }

    @Test
    fun `lowercase or malformed IATA is rejected by shared normalized contract`() {
        assertFailsWith<IllegalArgumentException> { FlightSearchQuery("krk", "FRA", "2028-02-29") }
        assertFailsWith<IllegalArgumentException> { FlightSearchQuery("KR", "FRA", "2028-02-29") }
        assertFailsWith<IllegalArgumentException> { FlightSearchQuery("K R", "FRA", "2028-02-29") }
    }

    @Test
    fun `invalid calendar dates are rejected`() {
        listOf("2027-02-29", "2027-13-01", "2027-04-31", "2027-00-10", "2027-01-00", "not-a-date")
            .forEach { date -> assertFailsWith<IllegalArgumentException> { FlightSearchQuery("KRK", "FRA", date) } }
    }

    @Test
    fun `date outside supported travel history range is rejected`() {
        assertFailsWith<IllegalArgumentException> { FlightSearchQuery("KRK", "FRA", "1800-01-01") }
        assertFailsWith<IllegalArgumentException> { FlightSearchQuery("KRK", "FRA", "2201-01-01") }
    }
}
