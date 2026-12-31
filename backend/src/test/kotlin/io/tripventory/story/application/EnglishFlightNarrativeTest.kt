package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedLeg
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit
import io.tripventory.intelligence.application.StoryIntent
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnglishFlightNarrativeTest {
    private fun checkRoute(text: String, expected: List<String>, story: ExtractedStory = ExtractedStory()) {
        val result = FlightSegmentReconstructor.normalize(text, story)
        assertEquals(StoryIntent.FLIGHTS_ONLY, result.intent)
        assertTrue(result.journeys.isEmpty() && result.standaloneVisits.isEmpty())
        assertEquals(expected, result.standaloneFlights.map { "${it.originIata}-${it.destinationIata} ${it.departureDate}" })
        assertTrue(result.standaloneFlights.none { it.requiresConfirmation })
        assertTrue(requireNotNull(FlightCommandReader.parse(text)).all { it.evidence in text })
    }

    @TestFactory
    fun spokenDates() = listOf(
        "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth",
        "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth",
        "eighteenth", "nineteenth", "twentieth", "twenty first", "twenty-second", "twenty third",
        "twenty-fourth", "twenty fifth", "twenty-sixth", "twenty seventh", "twenty-eighth", "twenty ninth",
        "thirtieth", "thirty-first"
    ).mapIndexed { i, day ->
        val date = "2021-07-" + (i + 1).toString().padStart(2, '0')
        val text = when (i % 3) {
            0 -> "On the $day of July 2021, I flew from BOS via AMS to NBO."
            1 -> "We flew from BOS to NBO with a layover in AMS on July $day, 2021."
            else -> "I remember flying from BOS to AMS and then on to NBO on $day July 2021."
        }
        dynamicTest(text) { checkRoute(text, listOf("BOS-AMS $date", "AMS-NBO $date")) }
    }

    @TestFactory
    fun memoriesOfConnections() = listOf(
        "I remember we flew from SEA to HND and then to SYD on March 2, 2020.",
        "We flew from SEA to HND. From there we flew to SYD on 2 March 2020.",
        "I flew from SEA to HND, then I caught a flight to SYD on March 2nd 2020.",
        "On March 2, 2020 we flew from SEA to SYD via HND.",
        "We flew from SEA to HND and flew on to SYD on March 2, 2020.",
        "I took a flight from SEA to SYD with a connection in HND on 2020-03-02.",
        "We flew from SEA to HND and then flew from HND to SYD on March 2 2020.",
        "I flew from SEA to HND, then connected to SYD on March 2nd, 2020.",
        "My flight from SEA to SYD had a layover in HND on March 2 2020.",
        "I remember flying from SEA to SYD via HND on the second of March 2020.",
        "We flew from SEA to HND. Then we flew to SYD on March second 2020.",
        "We flew from SEA to HND and caught a connecting flight to SYD on 2nd March 2020."
    ).map { text -> dynamicTest(text) { checkRoute(text, listOf("SEA-HND 2020-03-02", "HND-SYD 2020-03-02")) } }

    @TestFactory
    fun outboundAndReturn() = listOf(
        "I flew from KRK via DXB to CMB on January 19, 2006. I flew back the same way on February 2, 2006.",
        "We flew from KRK to CMB via DXB on 19 January 2006 and returned via DXB to KRK on 2 February 2006.",
        "I took a flight from KRK to DXB and then to CMB on January nineteenth 2006 and flew back via DXB to KRK on February second 2006.",
        "I flew from KRK to CMB with a layover in DXB on January 19th 2006. We came back the same way on February 2nd 2006.",
        "We flew from KRK to DXB and on to CMB on 2006-01-19. Our return flight from CMB to KRK via DXB was on 2006-02-02.",
        "I flew from KRK via DXB to CMB on January 19 2006 and back from CMB via DXB to KRK on February 2 2006."
    ).map { text ->
        dynamicTest(text) {
            val partial = ExtractedStory(journeys = listOf(ExtractedJourney(
                visits = listOf(ExtractedStoryVisit("DXB"), ExtractedStoryVisit("CMB")),
                flights = listOf(ExtractedFlight(originIata = "DXB", destinationIata = "CMB", departureDate = "2026-01-19"))
            )))
            checkRoute(text, listOf("KRK-DXB 2006-01-19", "DXB-CMB 2006-01-19", "CMB-DXB 2006-02-02", "DXB-KRK 2006-02-02"), partial)
        }
    }

    @Test
    fun changeOfAirportAndSeparateDays() {
        checkRoute("We flew from BOS to LHR on December 31st 2023. Then we flew from LGW via DXB to BKK on January 1st 2024.",
            listOf("BOS-LHR 2023-12-31", "LGW-DXB 2024-01-01", "DXB-BKK 2024-01-01"))
    }

    @TestFactory
    fun avoidOverwritingOtherMemories() = listOf(
        "I flew from JFK to LHR by mistake, I meant CDG on June 1 2020.",
        "I flew from JFK to LHR and then to Paris by train on June 1 2020.",
        "We flew from JFK to LHR and then to Dover by taxi on June 1 2020.",
        "I flew from JFK to LHR and on to Dublin by ferry on June 1 2020.",
        "I flew from JFK to LHR for seven hours on June 1 2020.",
        "We flew from JFK to LHR non-stop for work on June 1 2020.",
        "We almost flew from JFK to LHR on June 1 2020.",
        "I remember flying from JFK to LHR sometime in June 2020.",
        "I remember we flew from JFK to LHR on the thirty first of June 2020.",
        "We flew from JFK to LHR on February twenty-ninth 2019.",
        "I flew from JFK to LHR on 03/04/2020.",
        "I flew from JFK to LHR on July 2nd or 3rd 2020.",
        "I flew from JFK to LHR on July 2nd 2020 and stayed in London.",
        "I flew from JFK to LHR on July 2nd 2020. My return flight was cancelled.",
        "I flew from JFK to LHR on June 1 2020 and might fly back on June 4 2020.",
        "We flew from JFK to LHR on June 1 2020 and drove back to York on June 4 2020."
    ).map { text ->
        dynamicTest(text) {
            assertNull(FlightCommandReader.parse(text))
            val mixed = ExtractedStory(intent = StoryIntent.MIXED, journeys = listOf(ExtractedJourney(
                visits = listOf(ExtractedStoryVisit("London")), legs = listOf(ExtractedLeg("TRAIN"))
            )))
            assertEquals(mixed, FlightSegmentReconstructor.normalize(text, mixed))
        }
    }

    @TestFactory
    fun cityNamesWithConnections() = listOf(
        "I flew from San Francisco to Cape Town via Doha on the twenty ninth of February 2024.",
        "On February 29th 2024, we flew from San Francisco via Doha to Cape Town.",
        "I remember flying from San Francisco to Doha and on to Cape Town on 29 February 2024.",
        "I flew from San Francisco to Cape Town with a connection in Doha on February the twenty-ninth 2024.",
        "We flew from San Francisco to Doha, then caught a flight to Cape Town on 2024-02-29.",
        "I remember we flew from San Francisco to Doha. From there I flew to Cape Town on February 29, 2024.",
        "We took a flight from San Francisco to Doha and then flew to Cape Town on 29th February 2024.",
        "My flight from San Francisco to Cape Town had a layover in Doha on February twenty ninth 2024."
    ).map { text ->
        dynamicTest(text) {
            val codes = mapOf("san francisco" to "SFO", "doha" to "DOH", "cape town" to "CPT")
            val result = FlightSegmentReconstructor.normalize(text, ExtractedStory()) { listOfNotNull(codes[it]) }
            assertEquals(listOf("SFO-DOH", "DOH-CPT"), result.standaloneFlights.map { "${it.originIata}-${it.destinationIata}" })
            assertTrue(result.standaloneFlights.all { !it.requiresConfirmation && it.departureDate == "2024-02-29" })
        }
    }

    @TestFactory
    fun differentReturnHub() = listOf(
        "We flew back from NRT via YVR to JFK",
        "I returned via YVR to JFK",
        "I came back from NRT to JFK via YVR",
        "Then we flew back to JFK with a layover in YVR",
        "Our return flight from NRT to JFK via YVR was",
        "The flight back from NRT via YVR to JFK was"
    ).map { back ->
        val text = "We flew from JFK via SEA to NRT on December 31, 2023. $back on January 8, 2024."
        dynamicTest(text) {
            checkRoute(text, listOf("JFK-SEA 2023-12-31", "SEA-NRT 2023-12-31", "NRT-YVR 2024-01-08", "YVR-JFK 2024-01-08"))
        }
    }

    private val first = ExtractedFlight(originIata = "JFK", destinationIata = "LHR", flightNumber = "BA178")
    private val second = ExtractedFlight(originIata = "LHR", destinationIata = "CDG", flightNumber = "BA304")

    @TestFactory
    fun retainFlightNumbersWhenResolvingReferences() = listOf(
        "I flew from JFK to LHR and from there to CDG on May 1, 2020.",
        "I flew from JFK to LHR. From there on to CDG on May 1, 2020.",
        "I flew from jfk to lhr and on to cdg on May 1, 2020.",
        "I flew from Jfk via lhr to Cdg on May 1, 2020.",
        "On 2020-05-01 I flew from JFK to LHR and from there to CDG."
    ).map { text ->
        dynamicTest(text) {
            val story = ExtractedStory(standaloneFlights = listOf(second, first))
            val result = FlightSegmentReconstructor.normalize(text, story)
            assertEquals(listOf("BA178", "BA304"), result.standaloneFlights.map { it.flightNumber })
            checkRoute(text, listOf("JFK-LHR 2020-05-01", "LHR-CDG 2020-05-01"), story)
        }
    }

    @TestFactory
    fun purposeAndModifiersDoNotCreateFlights() = listOf(
        "to LHR nonstop", "to LHR non-stop", "directly to LHR", "to LHR direct",
        "to LHR to see my family", "to LHR to work", "to LHR to attend a conference"
    ).map { tail ->
        val text = "I flew from JFK $tail on May 1, 2020."
        dynamicTest(text) {
            checkRoute(text, listOf("JFK-LHR 2020-05-01"))
            val story = ExtractedStory(standaloneFlights = listOf(first))
            assertEquals("BA178", FlightSegmentReconstructor.normalize(text, story).standaloneFlights.single().flightNumber)
        }
    }

    @TestFactory
    fun uncertainInterpretationKeepsTheOriginalFlight() = listOf(
        "I flew from JFK to LHR to negotiate a contract on May 1, 2020.",
        "I flew from JFK to LHR economy class on May 1, 2020.",
        "I flew from JFK to LHR via AMS on May 1, 2020 and flew back on May 3, 2020.",
        "I flew from JFK to LHR on May 1 and flew back on February 30."
    ).map { text ->
        dynamicTest(text) {
            val story = ExtractedStory(standaloneFlights = listOf(first))
            assertEquals(story, FlightSegmentReconstructor.normalize(text, story))
        }
    }

    @TestFactory
    fun implicitReturn() = listOf("flew back", "came back home", "flew back home", "back home").map { back ->
        val text = "I flew from JFK to LHR on May 1 and $back on May 3."
        dynamicTest(text) {
            checkRoute(text, listOf("JFK-LHR 05-01", "LHR-JFK 05-03"))
            checkRoute(text.replace("May 1", "May 1 2020").replace("May 3", "May 3 2020"),
                listOf("JFK-LHR 2020-05-01", "LHR-JFK 2020-05-03"))
        }
    }

    @Test
    fun repeatedLeadingDatesKeepTheirOwnEvidence() {
        val text = "On May 1 2020 I flew from JFK to LHR. On May 2 2020 I flew from LHR to CDG."
        checkRoute(text, listOf("JFK-LHR 2020-05-01", "LHR-CDG 2020-05-02"))
        assertEquals(text.dropLast(1).split(". "), requireNotNull(FlightCommandReader.parse(text)).map { it.evidence })
    }

    @Test
    fun twoTrailingDatesDoNotBecomeLeadingDates() {
        checkRoute("I flew from JFK to LHR on May 1 2020. I flew from LHR to CDG on May 2 2020.",
            listOf("JFK-LHR 2020-05-01", "LHR-CDG 2020-05-02"))
    }

    @Test
    fun unverifiedPurposeDoesNotCreateAnAirportWithNoProvider() {
        val text = "I flew from JFK to LHR to negotiate a contract on May 1 2020."
        assertTrue(FlightSegmentReconstructor.normalize(text, ExtractedStory()).standaloneFlights.isEmpty())
        checkRoute("I flew from JFK to LHR to CDG on May 1 2020.", listOf("JFK-LHR 2020-05-01", "LHR-CDG 2020-05-01"))
    }

    @Test
    fun implicitReturnKeepsConflictingConnectionsForReview() {
        val flights = listOf(first, second, ExtractedFlight(originIata = "CDG", destinationIata = "JFK"))
        val result = FlightSegmentReconstructor.normalize(
            "I flew from JFK to LHR on May 1 2020 and flew back on May 3 2020.",
            ExtractedStory(standaloneFlights = flights)
        )
        assertEquals(flights.map { it.destinationIata }, result.standaloneFlights.map { it.destinationIata })
        assertEquals(listOf(false, true, true), result.standaloneFlights.map { it.requiresConfirmation })
    }

    @TestFactory
    fun independentRoundTrips() = listOf(
        "I flew from JFK to LHR on May 1 2020 and back on May 3 2020. I flew from CDG to BER on June 1 2021 and back on June 2 2021.",
        "Lot z JFK do LHR 1 maja 2020 i powrót tą samą trasą 3 maja 2020. Lot z CDG do BER 1 czerwca 2021 i powrót tą samą trasą 2 czerwca 2021."
    ).map { text -> dynamicTest(text) {
        checkRoute(text, listOf("JFK-LHR 2020-05-01", "LHR-JFK 2020-05-03", "CDG-BER 2021-06-01", "BER-CDG 2021-06-02"))
    } }
}
