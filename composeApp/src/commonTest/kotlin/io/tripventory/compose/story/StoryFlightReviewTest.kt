package io.tripventory.compose.story

import io.tripventory.shared.api.AirportOptionDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryMissingFlightDto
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
    fun onlyMixedJourneysAndVisitsOfferAPeriodAlongsideFlights() {
        val air = StoryLegDraftDto("leg", travelMode = "FLIGHT")
        assertFalse(offersJourneyPeriod(true, false, emptyList()))
        assertFalse(offersJourneyPeriod(false, false, listOf(air)))
        assertFalse(offersJourneyPeriod(true, false, listOf(air.copy(travelMode = "UNKNOWN"))))
        assertTrue(offersJourneyPeriod(true, true, listOf(air)))
        assertTrue(offersJourneyPeriod(true, false, listOf(air.copy(travelMode = "TRAIN"))))
        assertTrue(offersJourneyPeriod(false, true, emptyList()))
    }

    @Test
    fun flightRangesBlockSaveWithoutRejectingOvernightFlightsOrHistoricalPrecision() {
        val flight = flights.first()
        for (precision in listOf("DATE_RANGE", "MONTH_RANGE", "YEAR_RANGE")) {
            val invalid = flight.copy(timePrecision = precision)
            assertTrue(StoryReconstructionDto(standaloneFlights = listOf(invalid)).hasInvalidFlightDate())
            val group = StoryJourneyDraftDto("j", "Flights", flights = listOf(invalid))
            assertTrue(StoryReconstructionDto(journeys = listOf(group)).hasInvalidFlightDate())
            assertFalse(StoryReconstructionDto(journeys = listOf(group.copy(included = false))).hasInvalidFlightDate())
        }
        assertTrue(flight.copy(departureDate = "2018-01-12..2018-01-15").invalidFlightDate)
        assertFalse(flight.copy(arrivalDate = "2018-01-13").invalidFlightDate)
        assertFalse(flight.copy(timePrecision = "MONTH", departureDate = "2018-01-01").invalidFlightDate)
        assertFalse(flight.copy(timePrecision = "YEAR", knownYear = 2018, departureDate = null).invalidFlightDate)
    }

    @Test
    fun onlyIncludedFlightsWithUnselectedAirportOptionsBlockSaving() {
        val options = listOf(AirportOptionDto("DXB", "DXB", "Dubai"), AirportOptionDto("DWC", "DWC", "Al Maktoum"))
        val inbound = flights.first().copy(destinationAirportId = null, destinationLabel = "Dubai", destinationOptions = options)
        val onward = flights[1].copy(originAirportId = null, originLabel = "Dubai", originOptions = options)
        val review = StoryReconstructionDto(standaloneFlights = listOf(inbound, onward) + flights.drop(2))
        assertEquals(4, review.standaloneFlights.size)
        assertTrue(review.hasPendingAirportChoice())
        val selected = inbound.copy(destinationAirportId = "DXB", destinationIata = "DXB")
        assertFalse(review.copy(standaloneFlights = listOf(selected, onward.copy(included = false))).hasPendingAirportChoice())
        assertFalse(inbound.copy(destinationOptions = emptyList()).needsAirportChoice)
        val journey = StoryJourneyDraftDto("j", "Connection", flights = listOf(onward))
        assertTrue(StoryReconstructionDto(journeys = listOf(journey)).hasPendingAirportChoice())
        assertFalse(StoryReconstructionDto(journeys = listOf(journey.copy(included = false))).hasPendingAirportChoice())
    }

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
        val first = StoryMissingFlightDto("first", "Krakow", "Berlin", "2018-01-12")
        val last = StoryMissingFlightDto("last", "Berlin", "Krakow", "2018-02-06")
        val initial = StoryReconstructionDto(
            standaloneFlights = flights.subList(1, 3),
            missingFlights = listOf(first, last), unresolvedMentions = listOf("Museum")
        )
        assertTrue(initial.hasMissingFlight())
        val partial = initial.withAddedFlight(flights.last(), last)
        assertTrue(partial.hasMissingFlight())
        val complete = partial.withAddedFlight(flights.first(), first)
        assertFalse(complete.hasMissingFlight())
        assertEquals(listOf("Museum"), complete.unresolvedMentions)
        assertEquals(flights, complete.standaloneFlights)
    }

    @Test
    fun repairingOneDuplicatePreservesTheOtherAndIgnoresArrowsInFreeText() {
        val first = StoryMissingFlightDto("one", "Kraków", "Berlin", "2018-01-12")
        val second = first.copy(clientKey = "two")
        val notes = listOf("Museum → Gallery")
        val initial = StoryReconstructionDto(missingFlights = listOf(first, second), unresolvedMentions = notes)
        val partial = initial.withAddedFlight(flights.first(), second)
        assertEquals(listOf(first), partial.missingFlights)
        assertTrue(partial.hasMissingFlight())
        val complete = partial.withAddedFlight(flights.first().copy(clientKey = "another"), first)
        assertFalse(complete.hasMissingFlight())
        assertEquals(notes, complete.unresolvedMentions)
        assertEquals(2, complete.standaloneFlights.size)
    }

    @Test
    fun unknownYearBlocksSaveUntilACalendarDateIsComplete() {
        val partial = flights.first().copy(departureDate = null, knownMonthDay = "02-29", yearUnknown = true)
        val story = StoryReconstructionDto(standaloneFlights = listOf(partial))
        assertTrue(story.hasInvalidFlightDate())
        assertNull(completeFlightDate("2023", "02-29"))
        assertNull(completeFlightDate("0000", "02-29"))
        assertEquals("2024-02-29", completeFlightDate("2024", "02-29"))
        assertFalse(story.copy(standaloneFlights = listOf(partial.copy(included = false))).hasInvalidFlightDate())
    }

    @Test
    fun restoreSameDaySegmentsBySourcePositionEvenWhenRepairedBackwards() {
        val missing = (0..2).map { StoryMissingFlightDto("m$it", "A", "B", "2018-01-12", sourceIndex = it) }
        val story = missing.reversed().fold(StoryReconstructionDto(missingFlights = missing)) { current, route ->
            current.withAddedFlight(flights.first().copy(clientKey = route.clientKey), route)
        }
        assertEquals(listOf("m0", "m1", "m2"), story.standaloneFlights.map { it.clientKey })
        assertFalse(story.hasMissingFlight())
    }

    @Test
    fun excludedJourneyDoesNotBlockOtherFlights() {
        val missing = StoryMissingFlightDto("m", "A", "B", journeyClientKey = "j")
        val story = StoryReconstructionDto(standaloneFlights = flights,
            journeys = listOf(StoryJourneyDraftDto("j", "Trip", included = false)), missingFlights = listOf(missing))
        assertFalse(story.hasMissingFlight())
        assertEquals(story, story.withAddedFlight(flights.first(), missing))
    }

    @Test
    fun missingHistoricalFlightKeepsItsPrecision() {
        val year = repairDraft("a", "2006", "2024-01-01")
        val month = repairDraft("b", "2006-02", "2024-01-01")
        assertEquals("YEAR", year.timePrecision)
        assertEquals(2006, year.knownYear)
        assertEquals("MONTH", month.timePrecision)
        assertTrue(month.dayUnknown)
        assertFalse(year.invalidFlightDate || month.invalidFlightDate)
        assertTrue(repairDraft("c", null, "2024-01-01").invalidFlightDate)
    }
}
