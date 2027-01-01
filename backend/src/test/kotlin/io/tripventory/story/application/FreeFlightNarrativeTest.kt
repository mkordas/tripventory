package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedLeg
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit
import io.tripventory.intelligence.application.ExtractedSuppressed
import io.tripventory.intelligence.application.StoryIntent
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic transcripts. Positive examples must produce routes even when the provider misses every flight. */
class FreeFlightNarrativeTest {
    private val viaBerlin = listOf("Krakowa" to "Berlina", "Berlina" to "Oslo")

    @TestFactory
    fun spokenLayovers() = listOf(
        "Pamiętam, że leciałem",
        "No więc, poleciałam",
        "Najpierw polecieliśmy",
        "Leciałyśmy",
        "No i lecieliśmy",
        "Pamietam ze lecialam",
        "Wylecieliśmy"
    ).flatMap { beginning ->
        listOf(
            "a stamtąd do Oslo",
            "i później do Oslo",
            "i dalej samolotem do Oslo",
            "a potem polecieliśmy do Oslo",
            "tam mieliśmy przesiadkę i dalej do Oslo",
            "tam tylko się przesiadłam i poleciałam do Oslo",
            "a stamtąd już bezpośrednio do Oslo"
        ).map { continuation ->
            val text = "$beginning z Krakowa do Berlina, $continuation 7 maja 2019."
            dynamicTest(text) {
                val legs = requireNotNull(FlightCommandReader.parse(text))
                assertEquals(viaBerlin, legs.map { it.from to it.to })
                assertTrue(legs.all { it.date == "2019-05-07" && it.evidence in text })
            }
        }
    }

    @TestFactory
    fun conversationalDates() = listOf(
        "To było 7 maja 2019 roku. Lecieliśmy z Krakowa do Berlina, a stamtąd do Oslo.",
        "7 maja 2019 poleciałem z Krakowa do Berlina i potem do Oslo.",
        "Siódmego maja 2019 leciałam z Krakowa do Berlina, a dalej do Oslo.",
        "Pamiętam, że 7 maja 2019 roku lecieliśmy z Krakowa do Berlina i do Oslo.",
        "Leciałem siódmego maja 2019 z Krakowa do Berlina i dalej do Oslo.",
        "Z Krakowa do Berlina i dalej do Oslo polecieliśmy 7 maja 2019.",
        "No więc, 07.05.2019 wyleciałam z Krakowa do Berlina. Stamtąd poleciałam do Oslo.",
        "Leciałem z Krakowa do Berlina i do Oslo siódmego maja 2019 roku.",
        "Najpierw leciałam z Krakowa do Berlina, a potem do Oslo. To było 7 maja 2019."
    ).map { text ->
        dynamicTest(text) {
            val result = FlightSegmentReconstructor.normalize(text, ExtractedStory())
            assertEquals(viaBerlin, result.standaloneFlights.map { it.originPlace to it.destinationPlace })
            assertTrue(result.standaloneFlights.all { it.departureDate == "2019-05-07" && it.requiresConfirmation })
        }
    }

    @TestFactory
    fun multiSentenceReturns() = listOf(
        "Wróciliśmy" to "tą samą trasą",
        "Wracałyśmy" to "przez BER do KRK",
        "A z powrotem lecieliśmy" to "przez BER do KRK",
        "W drodze powrotnej poleciałam" to "do BER, a stamtąd do KRK",
        "No i wróciłam" to "tak samo",
        "Potem wracałem" to "z OSL przez BER do KRK"
    ).map { (verb, route) ->
        val text = "Pamiętam, że polecieliśmy z KRK przez BER do OSL 31 grudnia 2018. $verb $route pierwszego stycznia 2019."
        dynamicTest(text) {
            val result = FlightSegmentReconstructor.normalize(text, ExtractedStory())
            assertEquals(listOf("KRK-BER", "BER-OSL", "OSL-BER", "BER-KRK"),
                result.standaloneFlights.map { "${it.originIata}-${it.destinationIata}" })
            assertEquals(listOf("2018-12-31", "2018-12-31", "2019-01-01", "2019-01-01"),
                result.standaloneFlights.map { it.departureDate })
        }
    }

    @TestFactory
    fun spokenDayNumbers() = listOf(
        "pierwszego" to "01", "drugiego" to "02", "trzeciego" to "03", "dziewiątego" to "09",
        "dziesiątego" to "10", "jedenastego" to "11", "dwunastego" to "12", "piętnastego" to "15",
        "dziewiętnastego" to "19", "dwudziestego" to "20", "dwudziestego pierwszego" to "21",
        "dwudziestego ósmego" to "28", "trzydziestego" to "30", "trzydziestego pierwszego" to "31"
    ).map { (spoken, day) ->
        val text = "Leciałem z Krakowa przez Berlin do Oslo $spoken sierpnia 2015."
        dynamicTest(text) {
            val parsed = requireNotNull(FlightCommandReader.parse(text))
            assertEquals(listOf("2015-08-$day", "2015-08-$day"), parsed.map { it.date })
        }
    }

    @TestFactory
    fun preserveMixedTripsAndUncertainEvidence() = listOf(
        "Leciałem z Krakowa do Berlina i tam zostaliśmy na noc 7 maja 2019.",
        "Leciałam z Krakowa do Berlina i pospacerowałam po mieście 7 maja 2019.",
        "Lecieliśmy z Krakowa do Berlina, potem pociągiem do Oslo 7 maja 2019.",
        "Pamiętam, że poleciałam z Krakowa do Berlina i zwiedziłam muzeum 7 maja 2019.",
        "No więc lecieliśmy z Krakowa do Berlina, stamtąd autobusem do Oslo 7 maja 2019.",
        "Leciałem z Krakowa do Berlina chyba 7 maja 2019.",
        "Leciałem z Krakowa do Berlina około 7 maja 2019.",
        "Leciałem z Krakowa do Berlina chyba przez Oslo 7 maja 2019.",
        "Leciałam z Krakowa do Berlina dopiero po południu 7 maja 2019.",
        "Leciałem z Krakowa do Berlina rano 7 maja 2019.",
        "Leciałem z Krakowa do Berlina służbowo 7 maja 2019.",
        "Leciałem z Krakowa do Berlina z rodziną 7 maja 2019.",
        "Poleciałem z Krakowa do Berlina jednak nie 7 maja 2019.",
        "Leciałem z Krakowa do Berlina czy może do Oslo 7 maja 2019?",
        "Leciałam z Krakowa do Berlina, nie, przepraszam, do Oslo 7 maja 2019.",
        "Leciałem z Krakowa do Berlina znaczy do Oslo 7 maja 2019.",
        "Mieliśmy lecieć z Krakowa do Berlina 7 maja 2019, ale lot odwołali.",
        "Pamiętam, że nie polecieliśmy z Krakowa do Berlina 7 maja 2019.",
        "To było trzydziestego pierwszego kwietnia 2019. Leciałam z Krakowa do Berlina.",
        "Leciałem z Krakowa do Berlina dwudziestego jedenastego maja 2019.",
        "Leciałem z Krakowa do Berlina między 7 a 9 maja 2019.",
        "Leciałem z Krakowa do Berlina od siódmego do dziewiątego maja 2019.",
        "W Berlinie zmieniliśmy tylko terminal, nie wychodziliśmy do miasta.",
        "Polecieliśmy z Krakowa do Berlina 7 maja 2019. Potem już nie pamiętam dokąd.",
        "Leciałam z Krakowa do Berlina gdzieś w maju 2019.",
        "We flew from Krakow to Berlin probably on May 7, 2019.",
        "I flew from Krakow to Berlin last summer. The return flight was cancelled."
    ).map { text ->
        dynamicTest(text) {
            assertNull(FlightCommandReader.parse(text))
            val story = ExtractedStory(intent = StoryIntent.MIXED,
                journeys = listOf(ExtractedJourney(visits = listOf(ExtractedStoryVisit("Berlin")))))
            assertEquals(story, FlightSegmentReconstructor.normalize(text, story))
        }
    }

    @Test
    fun retrospectiveWithExplicitEarlierDepartureUsesTravelOrder() {
        val text = "Zacznę od powrotu. Z Oslo przez Berlin do Krakowa wracaliśmy 10 maja 2019. " +
            "Wcześniej, 7 maja 2019, polecieliśmy z Krakowa przez Wiedeń do Oslo."
        val flights = listOf("OSL" to "BER", "BER" to "KRK", "KRK" to "VIE", "VIE" to "OSL").mapIndexed { i, pair ->
            ExtractedFlight(originIata = pair.first, destinationIata = pair.second,
                departureDate = if (i < 2) "2019-05-10" else "2019-05-07")
        }
        val story = ExtractedStory(intent = StoryIntent.FLIGHTS_ONLY, standaloneFlights = flights)
        assertEquals(flights.drop(2) + flights.take(2), FlightSegmentReconstructor.normalize(text, story).standaloneFlights)
        val incomplete = story.copy(standaloneFlights = flights.dropLast(1) + flights.last().copy(departureDate = null))
        assertEquals(incomplete, FlightSegmentReconstructor.normalize(text, incomplete))
    }

    @Test
    fun correctedDestinationDoesNotRestoreTheRetractedFlight() {
        val text = "Poleciałam z Krakowa do Berlina, nie, pomyliłam się, jednak do Oslo 7 maja 2019."
        val corrected = ExtractedStory(
            intent = StoryIntent.FLIGHTS_ONLY,
            standaloneFlights = listOf(ExtractedFlight(originIata = "KRK", destinationIata = "OSL", departureDate = "2019-05-07")),
            suppressed = listOf(ExtractedSuppressed("Berlina", "NEGATED"))
        )
        assertEquals(corrected, FlightSegmentReconstructor.normalize(text, corrected))
    }

    @Test
    fun preserveAnIndependentStayAndTrainAfterAFlight() {
        val text = "Do Berlina przyleciałam z Krakowa. Zostałam dwa dni, potem do Drezna już pociągiem."
        val trip = ExtractedJourney(
            flights = listOf(ExtractedFlight(originIata = "KRK", destinationIata = "BER")),
            visits = listOf(ExtractedStoryVisit("Berlina")),
            legs = listOf(ExtractedLeg("TRAIN", originPlace = "Berlin", destinationPlace = "Dresden"))
        )
        val mixed = ExtractedStory(intent = StoryIntent.MIXED, journeys = listOf(trip))
        assertEquals(mixed, FlightSegmentReconstructor.normalize(text, mixed))
    }

    @TestFactory
    fun twoSentenceMemories() = listOf(
        "Pamiętam jak lecieliśmy z Krakowa do Berlina. Tam przesiedliśmy się w samolot do Oslo 7 maja 2019.",
        "No więc siódmego maja 2019 wyleciałem z Krakowa do Berlina. Tam przesiadłem się i poleciałem do Oslo.",
        "Najpierw leciałam z Krakowa do Berlina. Tam przesiadłam się na lot do Oslo 7 maja 2019.",
        "Pamiętam, że leciałyśmy z Krakowa do Berlina. Tam przesiadłyśmy się i dalej do Oslo 7 maja 2019.",
        "To było 7 maja 2019. Wylecieliśmy z Krakowa do Berlina. Z Berlina polecieliśmy do Oslo.",
        "Siódmego maja 2019 roku poleciałam z Krakowa do Berlina. Z Berlina już bezpośrednio do Oslo.",
        "Najpierw z Krakowa polecieliśmy do Berlina, a później z Berlina do Oslo siódmego maja 2019.",
        "Pamiętam, że z Krakowa lecieliśmy do Berlina, a stamtąd do Oslo 7 maja 2019."
    ).map { text ->
        dynamicTest(text) {
            val result = requireNotNull(FlightCommandReader.parse(text))
            assertEquals(viaBerlin, result.map { it.from to it.to })
            assertTrue(result.all { it.date == "2019-05-07" })
        }
    }

    @TestFactory
    fun neverTurnACompanionOrAnAsideIntoAnExtraDestination() = listOf(
        "Lecieliśmy z Krakowa do Berlina, ale dalej do Oslo już tylko brat 7 maja 2019.",
        "Leciałam z Krakowa do Berlina sama 7 maja 2019.",
        "Poleciałem z Krakowa do Berlina chyba jednak przez Pragę 7 maja 2019.",
        "Z Krakowa pociągiem do Berlina, a stamtąd polecieliśmy do Oslo 7 maja 2019.",
        "Pamiętam, że z Krakowa do Berlina jechaliśmy autobusem, a potem polecieliśmy do Oslo 7 maja 2019.",
        "Leciałem z Krakowa do Berlina zawodowo 7 maja 2019.",
        "Leciałem z Krakowa do Berlina pierwszy raz 7 maja 2019.",
        "Leciałam z Krakowa do Berlina wczoraj 7 maja 2019.",
        "Lecieliśmy z Krakowa do Berlina razem 7 maja 2019.",
        "Lecieliśmy z Krakowa do Berlina. Tam przesiadłem się do pociągu do Oslo 7 maja 2019.",
        "Z Krakowa do Berlina i dalej do Oslo 7 maja 2019.",
        "Z Krakowa do Berlina na pewno nie polecieliśmy 7 maja 2019."
    ).map { text -> dynamicTest(text) { assertNull(FlightCommandReader.parse(text)) } }

    @TestFactory
    fun elapsedTimeIsNotALayover() = listOf("godzinę", "dwie godziny", "45 minut", "pół godziny").map { duration ->
        val text = "7 maja 2019 lecieliśmy z Krakowa do Berlina przez $duration."
        dynamicTest(text) {
            val result = FlightSegmentReconstructor.normalize(text, ExtractedStory()) {
                when (it) {
                    "kraków" -> listOf("KRK")
                    "berlin" -> listOf("BER")
                    else -> emptyList()
                }
            }
            val flight = result.standaloneFlights.single()
            assertEquals("KRK", flight.originIata)
            assertEquals("BER", flight.destinationIata)
            assertEquals("2019-05-07", flight.departureDate)
        }
    }

    @TestFactory
    fun transitDoesNotSuppressFlightLegs() = listOf("TRANSIT_ONLY", "CANCELLED", "NEGATED", "HYPOTHETICAL", "PLANNED_EXCLUDED").map { reason ->
        dynamicTest(reason) {
            val story = ExtractedStory(suppressed = listOf(ExtractedSuppressed("FRA", reason)))
            val text = "Lot z KRK przez FRA do JFK 7 maja 2019 i powrót tą samą trasą 10 maja 2019"
            val result = FlightSegmentReconstructor.normalize(text, story)
            if (reason == "TRANSIT_ONLY") {
                assertEquals(listOf("KRK-FRA", "FRA-JFK", "JFK-FRA", "FRA-KRK"),
                    result.standaloneFlights.map { "${it.originIata}-${it.destinationIata}" })
                assertTrue(result.standaloneVisits.isEmpty() && result.journeys.isEmpty())
                assertEquals(story.suppressed, result.suppressed)
            } else assertEquals(story, result)
        }
    }

    @TestFactory
    fun groundTransportDoesNotBecomeAFlight() = mapOf(
        "koleją" to "TRAIN", "promem" to "FERRY", "taksówką" to "CAR"
    ).map { (word, mode) ->
        val text = "Leciałem z Gdańska do Sztokholmu, a potem z Turku do Helsinek $word 7 maja 2019"
        dynamicTest(text) {
            assertNull(FlightCommandReader.parse(text))
            val trip = ExtractedJourney(
                flights = listOf(ExtractedFlight(originIata = "GDN", destinationIata = "ARN")),
                legs = listOf(ExtractedLeg(mode, originPlace = "Turku", destinationPlace = "Helsinki"))
            )
            val story = ExtractedStory(journeys = listOf(trip), intent = StoryIntent.MIXED)
            assertEquals(story, FlightSegmentReconstructor.normalize(text, story))
            val ambiguous = text.replace(" $word", "")
            assertEquals(2, requireNotNull(FlightCommandReader.parse(ambiguous)).size)
            assertEquals(story, FlightSegmentReconstructor.normalize(ambiguous, story))
        }
    }

    @Test
    fun unverifiedHubCannotReplaceACorrectDirectFlight() {
        val story = ExtractedStory(standaloneFlights = listOf(ExtractedFlight(originIata = "KRK", destinationIata = "BER")))
        val text = "7 maja 2019 lecieliśmy z Krakowa do Berlina przez burzę."
        assertEquals(story, FlightSegmentReconstructor.normalize(text, story))
    }

    @Test
    fun unrelatedVisitCannotBeDroppedByACompleteCommand() {
        val story = ExtractedStory(standaloneVisits = listOf(ExtractedStoryVisit("Oslo")))
        assertEquals(story, FlightSegmentReconstructor.normalize("Lot z KRK do BER 7 maja 2019", story))
    }

    @Test
    fun screenshotWithPartialAndIncorrectlyDatedExtraction() {
        val text = "No-daj mój lot z Krakowa do Dubaju, który wylot do Colombo 19 stycznia 2006 " +
            "oraz powrotny z Colombo do Dubaju i z Dubaju do Krakowa 2 lutego 2006."
        val journey = ExtractedJourney(
            visits = listOf("Dubaju", "Colombo", "Dubaju").map { ExtractedStoryVisit(it) },
            legs = listOf("Krakow", "Dubai", "Colombo", "Dubai", "Krakow").zipWithNext { a, b ->
                ExtractedLeg(originPlace = a, destinationPlace = b)
            },
            flights = listOf(
                ExtractedFlight(originIata = "DXB", destinationIata = "CMB", departureDate = "2026-01-19"),
                ExtractedFlight(originIata = "CMB", destinationIata = "DXB", departureDate = "2026-02-02")
            )
        )
        val result = FlightSegmentReconstructor.normalize(text, ExtractedStory(journeys = listOf(journey))) {
            when (it) {
                "kraków", "krakow" -> listOf("KRK")
                "dubaj", "dubai" -> listOf("DXB")
                "colombo" -> listOf("CMB")
                else -> emptyList()
            }
        }
        assertTrue(result.journeys.isEmpty() && result.standaloneVisits.isEmpty())
        assertEquals(listOf("2006-01-19", "2006-01-19", "2006-02-02", "2006-02-02"),
            result.standaloneFlights.map { it.departureDate })
        assertTrue(result.standaloneFlights.none { it.requiresConfirmation })
    }
}
