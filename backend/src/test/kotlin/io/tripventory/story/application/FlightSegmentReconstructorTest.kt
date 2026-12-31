package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedLeg
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit
import io.tripventory.intelligence.application.StoryIntent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FlightSegmentReconstructorTest {
    private fun airportCodes(place: String): List<String> = when (place.lowercase()) {
        "oslo" -> listOf("OSL")
        "berlin" -> listOf("BER")
        "londyn", "london" -> listOf("LHR", "LGW")
        "monachium", "munich" -> listOf("MUC")
        "dubaj", "dubai" -> listOf("DXB", "DWC")
        "kolombo", "colombo" -> listOf("CMB")
        else -> emptyList()
    }

    @Test
    fun conflictingAirportCannotBeSavedThroughDuplicateLegOrExplicitCode() {
        val flight = ExtractedFlight(
            originPlace = "Dubai", originIata = "BER", destinationPlace = "Colombo", destinationIata = "CMB"
        )
        val story = ExtractedStory(
            journeys = listOf(ExtractedJourney(
                legs = listOf(ExtractedLeg(originPlace = "Dubai", destinationPlace = "Colombo")),
                flights = listOf(flight)
            )),
            unresolvedMentions = listOf("other", "Dubai → Colombo", "DXB -> CMB", "Dubai → Colombo")
        )
        val result = FlightSegmentReconstructor.normalize("Lot z Dubaju do Kolombo 2 maja 2024", story, ::airportCodes)
        assertTrue(result.standaloneFlights.single().requiresConfirmation)
        assertEquals("Dubaju", result.standaloneFlights.single().originPlace)
        val explicit = FlightSegmentReconstructor.normalize("Lot z BER do CMB 2 maja 2024", story, ::airportCodes)
        assertTrue(explicit.standaloneFlights.single().requiresConfirmation)
        assertEquals("BER", explicit.standaloneFlights.single().originPlace)
    }

    @Test
    fun spokenCodesMatchNamedEndpointsAndPreserveUnrelatedText() {
        val flight = ExtractedFlight(
            originPlace = "Dubai", originIata = "DXB", destinationPlace = "Colombo", destinationIata = "CMB"
        )
        val story = ExtractedStory(
            standaloneFlights = listOf(flight),
            unresolvedMentions = listOf("DXB → CMB", "other", "Dubai → Colombo", "DXB → CMB")
        )
        val result = FlightSegmentReconstructor.normalize("Lot z DXB do CMB 2 maja 2024", story, ::airportCodes)
        assertEquals(listOf(flight.copy(originMention = "DXB", destinationMention = "CMB", departureDate = "2024-05-02")), result.standaloneFlights)
        assertEquals(story.unresolvedMentions, result.unresolvedMentions)
    }

    @Test
    fun noisyDubaiConnectionMatchesCodeOnlyFlightsAndMixedPolishSpellings() {
        val outbound = ExtractedFlight(originPlace = "Krakow", destinationPlace = "Dubaj")
        val connection = ExtractedFlight(originIata = "DXB", destinationIata = "CMB")
        val returning = ExtractedFlight(originIata = "CMB", destinationIata = "DXB")
        val home = ExtractedFlight(originPlace = "Dubai", destinationPlace = "Kraków")
        val story = ExtractedStory(standaloneFlights = listOf(home, returning, outbound, connection))
        val result = FlightSegmentReconstructor.normalize(
            "No-daj mój lot z Krakowa do Dubaju, który wylot do Colombo 12 stycznia 2018 " +
                "oraz powrotny z Kolombo do Dubaju i z Dubai do Krakowa 6 lutego 2018.",
            story, ::airportCodes
        )
        assertTrue(result.unresolvedMentions.isEmpty())
        assertEquals(
            listOf(
                outbound.copy(originPlace = "Kraków", departureDate = "2018-01-12"),
                connection.copy(originMention = "Dubaju", destinationMention = "Colombo", departureDate = "2018-01-12"),
                returning.copy(originMention = "Kolombo", destinationMention = "Dubaju", departureDate = "2018-02-06"),
                home.copy(departureDate = "2018-02-06")
            ),
            result.standaloneFlights
        )
    }

    @Test
    fun matchesNamedExonymsWithoutChangingProviderEnglishNames() {
        val first = ExtractedFlight(originPlace = "London", destinationPlace = "Munich")
        val second = ExtractedFlight(originPlace = "Munich", destinationPlace = "Dubai")
        val result = FlightSegmentReconstructor.normalize(
            "Lot z Londynu do Monachium i z Monachium do Dubaju 9 września 2020",
            ExtractedStory(standaloneFlights = listOf(second, first)), ::airportCodes
        )
        assertEquals(listOf(first, second).map { it.copy(departureDate = "2020-09-09") }, result.standaloneFlights)
        assertTrue(result.unresolvedMentions.isEmpty())
    }

    @Test
    fun matchesReversedFlightsBeforeApplyingSpokenDatesAndDropsUnsupportedTimes() {
        val outbound = ExtractedFlight(originPlace = "Warszawa", destinationPlace = "Berlin", flightNumber = "LO123")
        val inbound = ExtractedFlight(originPlace = "Berlin", destinationPlace = "Warszawa", flightNumber = "LO124")
        val story = ExtractedStory(
            journeys = listOf(ExtractedJourney(flights = listOf(inbound.copy(arrivalDate = "2026-03-01")))),
            standaloneFlights = listOf(outbound.copy(
                departureDate = "2026-03-01", arrivalDate = "2026-03-02", departureTime = "23:00", arrivalTime = "01:00"
            ))
        )
        val result = FlightSegmentReconstructor.normalize(
            "No daj moj lot z Warszawy do Berlina 29. lutego 2024 r., i powrot z Berlina do Warszawy 2 pazdziernika 2024 roku.",
            story
        )
        assertEquals(
            listOf(outbound.copy(departureDate = "2024-02-29"), inbound.copy(departureDate = "2024-10-02")),
            result.standaloneFlights
        )
        assertTrue(result.unresolvedMentions.isEmpty())
    }

    @Test
    fun missingConnectionAndWrongRouteSurfaceWithoutEndpointVisits() {
        val first = ExtractedFlight(originPlace = "Krakow", destinationPlace = "Berlin")
        val story = ExtractedStory(
            journeys = listOf(ExtractedJourney(
                visits = listOf(ExtractedStoryVisit("Berlin")),
                legs = listOf(ExtractedLeg(originPlace = "Krakow", destinationPlace = "Berlin")),
                flights = listOf(first, ExtractedFlight(originPlace = "Berlin", destinationPlace = "Paris"))
            )),
            standaloneVisits = listOf(ExtractedStoryVisit("Oslo")),
            unresolvedMentions = listOf("other")
        )
        val text = "Dodaj lot z Krakowa do Berlina i dalej do Oslo 8 marca 2024"
        val result = FlightSegmentReconstructor.normalize(text, story)
        assertEquals(listOf(first.copy(originPlace = "Kraków", departureDate = "2024-03-08")), result.standaloneFlights.filterNot { it.requiresConfirmation })
        assertEquals("Berlina", result.standaloneFlights.last().originPlace)
        assertEquals(listOf("other"), result.unresolvedMentions)
        assertTrue(result.journeys.isEmpty())
        assertTrue(result.standaloneVisits.isEmpty())
        assertEquals(story, FlightSegmentReconstructor.normalize("$text. Zwiedziłem Oslo.", story))
        assertEquals(
            listOf("Krakowa → Berlina", "Berlina → Oslo"),
            FlightSegmentReconstructor.normalize(text, ExtractedStory()).standaloneFlights.filter { it.requiresConfirmation }.map { "${it.originPlace} → ${it.destinationPlace}" }
        )
    }

    @Test
    fun recoversMissingConnectionOnlyForAnEntireFlightCommand() {
        val flight = ExtractedFlight(originPlace = "Berlin", destinationPlace = "Oslo", destinationIata = "OSL")
        val journey = ExtractedJourney(
            visits = listOf(ExtractedStoryVisit("Berlin")),
            legs = listOf(
                ExtractedLeg(originPlace = "Krakow", destinationPlace = "Berlin"),
                ExtractedLeg(originPlace = "Berlin", destinationPlace = "Oslo")
            ),
            flights = listOf(flight)
        )
        val story = ExtractedStory(journeys = listOf(journey))
        val command = "Dodaj lot z Krakowa do Berlina i z Berlina do Oslo 8 marca 2024"
        val result = FlightSegmentReconstructor.normalize(command, story)
        assertEquals(
            listOf(
                ExtractedFlight(originPlace = "Kraków", destinationPlace = "Berlin", departureDate = "2024-03-08"),
                flight.copy(departureDate = "2024-03-08")
            ),
            result.standaloneFlights
        )
        assertEquals(story, FlightSegmentReconstructor.normalize("$command. Zwiedziłem też Berlin.", story))
        assertEquals(story, FlightSegmentReconstructor.normalize(command.replace("8 marca", "31 lutego"), story))
        assertEquals(story, FlightSegmentReconstructor.normalize("Odwołany $command", story))
    }


    @Test
    fun semanticIntentWorksWithoutACommandGrammarAndRespectsMixedStories() {
        val flight = ExtractedFlight(originPlace = "Buenos Aires", destinationPlace = "New York")
        val story = ExtractedStory(intent = StoryIntent.FLIGHTS_ONLY, journeys = listOf(ExtractedJourney(flights = listOf(flight))))
        val text = "Volé de Buenos Aires a Nueva York"
        val result = FlightSegmentReconstructor.normalize(text, story)
        assertEquals(listOf(flight), result.standaloneFlights)
        assertTrue(result.journeys.isEmpty())
        val connection = ExtractedLeg(travelMode = "FLIGHT", originPlace = "New York", destinationPlace = "Berlin")
        val legs = listOf(connection.copy(originPlace = "Buenos Aires", destinationPlace = "New York"), connection)
        val partial = story.copy(journeys = listOf(story.journeys.single().copy(legs = legs)))
        val rebuilt = FlightSegmentReconstructor.normalize("Volé de Buenos Aires a Nueva York y luego a Berlín", partial)
        assertEquals(listOf("New York", "Berlin"), rebuilt.standaloneFlights.map { it.destinationPlace })
        val mixed = story.copy(standaloneVisits = listOf(ExtractedStoryVisit("Nueva York")))
        assertEquals(mixed, FlightSegmentReconstructor.normalize(text, mixed))
    }

    @Test
    fun repeatedUnresolvedSegmentsRetainEachOccurrenceAcrossChunks() {
        val part = FlightSegmentReconstructor.normalize(
            "Flight from New York to Los Angeles on January 8, 2019", ExtractedStory()
        )
        val flights = StoryTextSegmenter.merge(listOf(part, part)).standaloneFlights
        assertEquals(2, flights.size)
        assertTrue(flights.all { it.requiresConfirmation && it.departureDate == "2019-01-08" })
    }
}
