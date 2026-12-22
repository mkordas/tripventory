package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SavedFlightFilterTest {
    private fun flight(id: String, number: String, from: String, to: String, date: String, status: String = "COMPLETED", aircraft: String? = null, carrier: String? = null, diverted: String? = null) =
        SavedFlightOption(
            id = id, flightNumber = number, routeLabel = "$from $to", status = status, departureZone = "UTC", arrivalZone = "UTC",
            scheduledDepartureLocal = "${date}T08:00:00", originIata = from, destinationIata = to,
            aircraftTypeCode = aircraft, carrierCode = carrier, actualDestinationIata = diverted
        )

    private val flights = listOf(
        flight("1", "LH1363", "KRK", "FRA", "2022-05-01", aircraft = "A320"),
        flight("2", "LO282", "WAW", "JFK", "2023-06-02", aircraft = "B789", status = "PLANNED"),
        flight("3", "LH400", "FRA", "JFK", "2022-07-03", aircraft = "B744", diverted = "BOS", status = "DIVERTED")
    )
    private val country = mapOf("KRK" to "Poland", "WAW" to "Poland", "FRA" to "Germany", "JFK" to "United States", "BOS" to "United States")

    private fun ids(filter: SavedFlightFilter) = filter.apply(flights) { country[it] }.map { it.id }

    @Test
    fun `no filter keeps every flight and reports no active filters`() {
        assertEquals(listOf("1", "2", "3"), ids(SavedFlightFilter()))
        assertFalse(SavedFlightFilter().hasActiveFilters)
    }

    @Test
    fun `clear and whitespace only search visit no rows of a long history`() {
        var accesses = 0
        val largeHistory = object : AbstractList<SavedFlightOption>() {
            override val size = 5_000
            override fun get(index: Int): SavedFlightOption {
                require(index in indices)
                accesses++
                return flights[index % flights.size]
            }
        }
        assertSame(largeHistory, SavedFlightFilter().apply(largeHistory))
        assertSame(largeHistory, SavedFlightFilter(query = " \t\n ").apply(largeHistory))
        assertEquals(0, accesses)

        val matching = SavedFlightFilter(statuses = setOf("PLANNED")).apply(largeHistory)
        assertEquals(5_000, accesses)
        assertEquals(1_667, matching.size)
        assertTrue(matching.all { it.status == "PLANNED" })
    }

    @Test
    fun `each filter narrows the list and they combine`() {
        assertEquals(listOf("1", "3"), ids(SavedFlightFilter(year = 2022)))
        assertEquals(listOf("1", "3"), ids(SavedFlightFilter(airline = "LH")))
        assertEquals(listOf("2"), ids(SavedFlightFilter(airline = "LO")))
        assertEquals(listOf("3"), ids(SavedFlightFilter(from = "FRA")))
        assertEquals(listOf("2"), ids(SavedFlightFilter(to = "JFK")))
        assertEquals(listOf("1", "3"), ids(SavedFlightFilter(airport = "FRA")))
        assertEquals(listOf("1", "2"), ids(SavedFlightFilter(country = "Poland")))
        assertEquals(listOf("2"), ids(SavedFlightFilter(status = "PLANNED")))
        assertEquals(listOf("3"), ids(SavedFlightFilter(aircraft = "B744")))
        assertEquals(listOf("3"), ids(SavedFlightFilter(year = 2022, airline = "LH", country = "United States")))
        assertTrue(SavedFlightFilter(year = 2022).hasActiveFilters)
    }

    @Test
    fun `a diverted flight counts where it landed and the free text matches number route and airline`() {
        assertEquals(listOf("3"), ids(SavedFlightFilter(to = "BOS")))
        assertEquals(listOf("1"), ids(SavedFlightFilter(query = " lh13 ")))
        assertEquals(listOf("1"), ids(SavedFlightFilter(query = "krk fra")))
        assertEquals(listOf("2"), ids(SavedFlightFilter(query = "waw")))
    }

    @Test
    fun `menu values come from the flights the user has`() {
        assertEquals(listOf(2023, 2022), SavedFlightFilter.years(flights))
        assertEquals(listOf("LH", "LO"), SavedFlightFilter.airlines(flights))
        assertEquals(listOf("BOS", "FRA", "JFK", "KRK", "WAW"), SavedFlightFilter.airports(flights))
        assertEquals(listOf("A320", "B744", "B789"), SavedFlightFilter.aircraft(flights))
    }

    @Test
    fun `a flight without number or carrier adds no blank airline option`() {
        val unknown = flight("4", "", "KRK", "FRA", "2019-08-14")
        assertEquals(listOf("LH", "LO"), SavedFlightFilter.airlines(flights + unknown))
    }
}
