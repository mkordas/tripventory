package io.tripventory.compose.story

import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryReconstructionDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryFlightReviewTest {
    private fun flight(from: String, to: String, date: String) = StoryFlightDraftDto(
        clientKey = "$from-$to", originAirportId = from, destinationAirportId = to,
        departureDate = date, timePrecision = "DATE_ONLY"
    )

    private val flights = listOf(
        flight("KRK", "BER", "2018-01-12"), flight("BER", "OSL", "2018-01-12"),
        flight("OSL", "BER", "2018-02-06"), flight("BER", "KRK", "2018-02-06")
    )

    @Test
    fun onlyAConnectedRoundTripGetsDirectionLabels() {
        assertEquals(2, flights.roundTripSplit())
        assertNull(flights.drop(1).roundTripSplit())
        assertNull(flights.filterIndexed { index, _ -> index != 2 }.roundTripSplit())
        assertNull(flights.map { it.copy(timePrecision = "YEAR") }.roundTripSplit())
        assertNull(flights.map { it.copy(included = false) }.roundTripSplit())
    }

    @Test
    fun missingRoutesBlockSaveUntilEachIsSuppliedAndNonFlightWarningsSurvive() {
        val first = "Krakow → Berlin"
        val last = "Berlin → Krakow"
        val initial = StoryReconstructionDto(
            standaloneFlights = flights.subList(1, 3), unresolvedMentions = listOf(first, last, "Museum")
        )
        assertTrue(initial.hasMissingFlight())
        val partial = initial.withAddedFlight(flights.last(), last)
        assertTrue(partial.hasMissingFlight())
        val complete = partial.withAddedFlight(flights.first(), first)
        assertFalse(complete.hasMissingFlight())
        assertEquals(listOf("Museum"), complete.unresolvedMentions)
        assertEquals(flights, complete.standaloneFlights)
    }
}
