package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectingFlightSpeechTest {
    private val firstDay = "2024-02-29"
    private val secondDay = "2024-03-01"

    @TestFactory
    fun spokenConnections() = listOf(
        "Lot z KRK przez FRA do JFK",
        "Dodaj lot z KRK do JFK przez FRA",
        "Zapisz lot z KRK do JFK via FRA",
        "Dodaj mój lot z KRK do JFK z przesiadką w FRA",
        "Lot z KRK z przesiadką we FRA do JFK",
        "Dodaj mi lot z KRK przez FRA do JFK",
        "Dodaj proszę lot z KRK do FRA a potem do JFK",
        "Leciałam z KRK do FRA i dalej do JFK",
        "Poleciałem z KRK do FRA, stamtąd do JFK",
        "Lecialem z KRK przez FRA do JFK",
        "Lot z KRK do FRA, następnie z FRA do JFK",
        "Lot z KRK do FRA i z FRA do JFK"
    ).flatMap { route ->
        listOf("29 lutego 2024", "29.02.2024", firstDay).map { day ->
            val text = "$route $day, a powrót przez AMS do KRK 1 marca 2024"
            DynamicTest.dynamicTest(text) {
                val result = FlightSegmentReconstructor.normalize(text, ExtractedStory())
                assertEquals(listOf("KRK-FRA", "FRA-JFK", "JFK-AMS", "AMS-KRK"),
                    result.standaloneFlights.map { "${it.originIata}-${it.destinationIata}" })
                assertEquals(listOf(firstDay, firstDay, secondDay, secondDay), result.standaloneFlights.map { it.departureDate })
                assertTrue(result.standaloneFlights.none { it.requiresConfirmation })
            }
        }
    }

    @TestFactory
    fun multipleHubsAndSpokenNames() = listOf(
        "Lot z Krakowa przez Dubaj do Kolombo 29 lutego 2024" to "Krakowa|Dubaj|Kolombo",
        "Lot z Nowego Jorku do Buenos Aires z przesiadką w São Paulo 29 lutego 2024" to "Nowego Jorku|São Paulo|Buenos Aires",
        "Lot z JFK przez LHR i FRA do KRK 29 lutego 2024" to "JFK|LHR|FRA|KRK",
        "Lot z JFK do KRK przez LHR oraz FRA 29 lutego 2024" to "JFK|LHR|FRA|KRK",
        "Lot z JFK do KRK z przesiadkami w LHR i FRA 29 lutego 2024" to "JFK|LHR|FRA|KRK",
        "Lot z JFK przez LHR przez FRA do KRK 29 lutego 2024" to "JFK|LHR|FRA|KRK",
        "Lot z JFK do LHR a następnie z LGW do KRK 29 lutego 2024" to "JFK|LHR/LGW|KRK",
        "Flight from New York via London to Buenos Aires on February 29, 2024" to "New York|London|Buenos Aires",
        "I flew from JFK to KRK via LHR and FRA on 29 February 2024" to "JFK|LHR|FRA|KRK",
        "Flight from JFK to KRK with a layover in LHR on 2024-02-29" to "JFK|LHR|KRK",
        "Flight from JFK to LHR then from LGW to KRK on 2024-02-29" to "JFK|LHR/LGW|KRK",
        "Dodaj lot 29 lutego 2024 z JFK przez LHR do KRK" to "JFK|LHR|KRK",
        "Flight on February 29, 2024 from JFK via LHR to KRK" to "JFK|LHR|KRK"
    ).map { (text, stops) ->
        DynamicTest.dynamicTest(text) {
            val parsed = requireNotNull(FlightCommandReader.parse(text))
            assertEquals(stops.split('|').zipWithNext { a, b -> a.substringAfter('/') to b.substringBefore('/') },
                parsed.map { it.from to it.to })
            assertTrue(parsed.all { it.date == firstDay && text.contains(it.evidence) })
        }
    }

    @TestFactory
    fun doNotRewriteUncertainOrMixedNarratives() = listOf(
        "Lot z KRK do JFK bez przesiadki",
        "Lot z KRK do JFK odwołany",
        "Lot z KRK do JFK nie odbył się",
        "Lot z KRK do JFK albo BOS",
        "Lot z KRK do JFK miał być",
        "Lot z KRK do JFK z noclegiem w AMS",
        "Lot z KRK przez AMS do JFK i zwiedzanie miasta",
        "Lot z KRK do JFK z przesiadką w",
        "Lot z KRK przez FRA",
        "Lot z KRK do JFK i pociąg do BOS",
        "Lot z KRK do JFK, powrót",
        "Lot z KRK do JFK przez 2 dni",
        "Lot z KRK do JFK od 20 do",
        "Lot z KRK do JFK 31 lutego 2024 i do BOS",
        "Lot z KRK do JFK 28.02.2024 –",
        "Flight from KRK to JFK was cancelled",
        "Flight from KRK to JFK or BOS",
        "Flight from KRK to JFK via",
        "Flight from KRK to JFK and stayed in Paris"
    ).map { phrase ->
        val text = "$phrase " + if (phrase.startsWith("Flight")) "on February 29, 2024" else "29 lutego 2024"
        DynamicTest.dynamicTest(text) {
            assertNull(FlightCommandReader.parse(text))
            val mixed = ExtractedStory(standaloneVisits = listOf(ExtractedStoryVisit("Museum")))
            assertEquals(mixed, FlightSegmentReconstructor.normalize(text, mixed))
        }
    }

    @Test
    fun overnightConnectionChangesYearAndDoesNotInventGroundTransfer() {
        val text = "Lot z KRK do LHR 31 grudnia 2023 i z LGW do JFK 1 stycznia 2024 oraz powrót do KRK 7 stycznia 2024"
        val segments = requireNotNull(FlightCommandReader.parse(text))
        assertEquals(listOf("KRK-LHR", "LGW-JFK", "JFK-KRK"), segments.map { "${it.from}-${it.to}" })
        assertEquals(listOf("2023-12-31", "2024-01-01", "2024-01-07"), segments.map { it.date })
        assertEquals(listOf(false, false, true), segments.map { it.returning })
    }

    @Test
    fun repeatedRoutesUseMatchingDatesEvenWhenProviderReversesOrder() {
        val text = "Lot z KRK do FRA i do KRK 29 lutego 2024 i z KRK do FRA 1 marca 2024"
        val first = ExtractedFlight(originIata = "KRK", destinationIata = "FRA", departureDate = firstDay, flightNumber = "LH1")
        val next = first.copy(departureDate = secondDay, flightNumber = "LH2")
        val result = FlightSegmentReconstructor.normalize(text, ExtractedStory(standaloneFlights = listOf(next, first)))
        assertEquals(listOf("LH1", null, "LH2"), result.standaloneFlights.map { it.flightNumber })
        assertEquals(listOf(firstDay, firstDay, secondDay), result.standaloneFlights.map { it.departureDate })
    }

    @TestFactory
    fun permutationsOfPartialProviderResults() = (0..15).flatMap { mask ->
        val codes = listOf("KRK", "FRA", "JFK", "AMS", "KRK")
        val flights = codes.zipWithNext { from, to -> ExtractedFlight(originIata = from, destinationIata = to) }
        val present = flights.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
        listOf(present, present.reversed()).distinct().map { order ->
            DynamicTest.dynamicTest("coverage $mask, first ${order.firstOrNull()?.originIata}") {
                val text = "Dodaj lot z KRK do JFK przez FRA 29 lutego 2024 i powrót z JFK przez AMS do KRK 1 marca 2024"
                val story = ExtractedStory(journeys = listOf(ExtractedJourney(flights = order,
                    visits = listOf(ExtractedStoryVisit("FRA")))), standaloneFlights = order.take(1))
                val result = FlightSegmentReconstructor.normalize(text, story)
                assertTrue(result.journeys.isEmpty() && result.standaloneVisits.isEmpty())
                assertEquals(flights.map { it.originIata to it.destinationIata },
                    result.standaloneFlights.map { it.originIata to it.destinationIata })
                assertEquals(listOf(firstDay, firstDay, secondDay, secondDay), result.standaloneFlights.map { it.departureDate })
            }
        }
    }

    @TestFactory
    fun explicitReverseRouteNeverAddsAFlightBetweenAirports() = listOf(
        "Lot z KRK do LHR, potem z LGW przez DXB do CMB 29 lutego 2024 i powrót tą samą trasą 1 marca 2024",
        "Poleciałam z KRK do LHR i z LGW do CMB przez DXB 29.02.2024, wróciłam tak samo 01.03.2024",
        "Flight from KRK to LHR then from LGW via DXB to CMB on February 29, 2024 and return the same way on March 1, 2024"
    ).map { text ->
        DynamicTest.dynamicTest(text) {
            val result = requireNotNull(FlightCommandReader.parse(text))
            assertEquals(listOf("KRK-LHR", "LGW-DXB", "DXB-CMB", "CMB-DXB", "DXB-LGW", "LHR-KRK"),
                result.map { "${it.from}-${it.to}" })
            assertTrue(result.take(3).all { it.date == firstDay && !it.returning })
            assertTrue(result.drop(3).all { it.date == secondDay && it.returning })
        }
    }

    @TestFactory
    fun moreReturnPhrases() = listOf(
        "a wróciłem przez AMS do KRK",
        "i powrót z przesiadką w AMS do KRK",
        "z powrotem przez AMS do KRK",
        "w drodze powrotnej przez AMS do KRK",
        "powrót z JFK do KRK z przesiadką w AMS"
    ).map { phrase ->
        DynamicTest.dynamicTest(phrase) {
            val text = "Leciałem z KRK przez FRA do JFK 29 lutego 2024 $phrase 1 marca 2024."
            val result = requireNotNull(FlightCommandReader.parse(text))
            assertEquals(listOf("KRK-FRA", "FRA-JFK", "JFK-AMS", "AMS-KRK"), result.map { "${it.from}-${it.to}" })
        }
    }

    @Test
    fun reserveTheOnlyDatedCandidateForItsOwnDay() {
        val text = "Lot z KRK do FRA i do KRK 29 lutego 2024 i z KRK do FRA 1 marca 2024"
        val flight = ExtractedFlight(originIata = "KRK", destinationIata = "FRA", departureDate = secondDay, flightNumber = "LH2")
        val result = FlightSegmentReconstructor.normalize(text, ExtractedStory(standaloneFlights = listOf(flight)))
        assertEquals(listOf(null, null, "LH2"), result.standaloneFlights.map { it.flightNumber })
    }

    @Test
    fun sevenSegmentsWithThreeDifferentDepartureDates() {
        val text = "Lot z KRK przez FRA do SIN 28 lutego 2024, dalej przez SYD do AKL 29 lutego 2024 " +
            "oraz powrót z AKL przez DXB i WAW do KRK 1 marca 2024"
        val legs = requireNotNull(FlightCommandReader.parse(text))
        assertEquals(listOf("KRK-FRA", "FRA-SIN", "SIN-SYD", "SYD-AKL", "AKL-DXB", "DXB-WAW", "WAW-KRK"),
            legs.map { "${it.from}-${it.to}" })
        assertEquals(listOf("2024-02-28", "2024-02-28", firstDay, firstDay, secondDay, secondDay, secondDay),
            legs.map { it.date })
    }

    @TestFactory
    fun incompleteRoutesAndVisitEvidenceStayWithTheProvider() = listOf(
        "Lot z KRK przez FRA do FRA 29 lutego 2024",
        "Lot z KRK przez FRA do JFK przez AMS 29 lutego 2024",
        "Lot z KRK do JFK 29 lutego 2024 i powrót 1 marca 2024",
        "Lot z KRK do JFK 29 lutego 2024 i powrót tą samą trasą",
        "Lot z KRK do JFK 29 lutego 2024 i powrót tą samą trasą po zwiedzaniu 1 marca 2024",
        "Leciałem z KRK do JFK przez FRA, gdzie spędziłem noc 29 lutego 2024",
        "Lot z KRK do JFK przez FRA 29.02.2023",
        "Lot z KRK do JFK przez FRA 29.02.2024 do 01.03.2024",
        "Lot z KRK do JFK z przesiadką w AMS i noclegiem 29 lutego 2024",
        "Flight from KRK to JFK with a layover in LHR and a visit to London on 2024-02-29"
    ).map { text -> DynamicTest.dynamicTest(text) { assertNull(FlightCommandReader.parse(text)) } }
}
