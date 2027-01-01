package io.tripventory.story.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class FlightCommandReaderTest {
    @Test
    fun noisyPolishSpeechPreservesOriginalNamesAndDirectionEvidence() {
        val outbound = "No-daj mój lot z Krakowa do Dubaju, który wylot do Colombo 12 stycznia 2018"
        val inbound = "oraz powrotny z Kolombo do Dubaju i z Dubai do Krakowa 6 lutego 2018"
        assertEquals(
            listOf(
                SpokenSegment("Krakowa", "Dubaju", "2018-01-12", outbound, false),
                SpokenSegment("Dubaju", "Colombo", "2018-01-12", outbound, false),
                SpokenSegment("Kolombo", "Dubaju", "2018-02-06", inbound, true),
                SpokenSegment("Dubai", "Krakowa", "2018-02-06", inbound, true)
            ),
            FlightCommandReader.parse("$outbound $inbound.")
        )
    }

    @Test
    fun polishVariantsAllowAccentsSpeechPunctuationAndMultiwordStops() {
        val command = "No daj moj lot ze Starego Miasta do Nowego Jorku 29. lutego 2024 r., " +
            "i powrot z JFK do WAW 2 pazdziernika 2024 roku."
        val segments = requireNotNull(FlightCommandReader.parse(command))
        assertEquals(listOf("Starego Miasta", "JFK"), segments.map { it.from })
        assertEquals(listOf("Nowego Jorku", "WAW"), segments.map { it.to })
        assertEquals(listOf("2024-02-29", "2024-10-02"), segments.map { it.date })
        assertEquals(listOf(false, true), segments.map { it.returning })
    }

    @Test
    fun connectedPolishCommandsKeepExplicitOriginsAndInheritOmittedOnes() {
        val routes = listOf(
            "Dodaj lot z Krakowa do Berlina i z Berlina do Oslo",
            "Zapisz moje loty z Krakowa do Berlina oraz kolejny lot do Oslo",
            "Lot z Krakowa do Berlina, następnie wylot do Oslo",
            "Lot z Krakowa do Berlina i dalej do Oslo",
            "Lot z Krakowa do Berlina potem do Oslo"
        )
        for (route in routes) {
            val text = "$route 8 marca 2024"
            assertEquals(
                listOf(
                    SpokenSegment("Krakowa", "Berlina", "2024-03-08", text, false),
                    SpokenSegment("Berlina", "Oslo", "2024-03-08", text, false)
                ),
                FlightCommandReader.parse(text), text
            )
        }
    }

    @Test
    fun englishCommandsSupportBothDateOrdersAndReturnConnections() {
        val outbound = "Add my flights from New York to São Paulo, then to Buenos Aires on July 1st, 2023"
        val inbound = "and return flight from Buenos Aires to JFK on 11 July 2023"
        assertEquals(
            listOf(
                SpokenSegment("New York", "São Paulo", "2023-07-01", outbound, false),
                SpokenSegment("São Paulo", "Buenos Aires", "2023-07-01", outbound, false),
                SpokenSegment("Buenos Aires", "JFK", "2023-07-11", inbound, true)
            ),
            FlightCommandReader.parse("$outbound, $inbound.")
        )
    }

    @Test
    fun isoDatesAndExplicitChangesOfAirportPreserveCase() {
        val text = "Log flight from St. John's to London Heathrow and from LGW to Paris-Orly on 2024-02-29"
        assertEquals(
            listOf(
                SpokenSegment("St. John's", "London Heathrow", "2024-02-29", text, false),
                SpokenSegment("LGW", "Paris-Orly", "2024-02-29", text, false)
            ),
            FlightCommandReader.parse(text)
        )
    }

    @Test
    fun skipsInvalidDatesIncompleteDirectionsAndMixedStoriesAsAWhole() {
        for (text in listOf(
            "Lot z Krakowa do Berlina 31 lutego 2024",
            "Flight from JFK to LHR on February 29, 2023",
            "Flight from JFK to LHR on 2024-04-31",
            "Flight from JFK to LHR on May 11st 2024",
            "Flight from JFK to LHR on May 2024",
            "Lot do Berlina 8 marca 2024",
            "Lot z Krakowa do Berlina 8 marca 2024 oraz powrót z Berlina do Krakowa",
            "Flight from JFK to LHR on May 1 2023 and return from LHR to JFK on June 31 2023",
            "Odwołany lot z Krakowa do Berlina 8 marca 2024",
            "Lot z Krakowa do Berlina 8 marca 2024. Zwiedziłem też Berlin.",
            "Lot z Krakowa do Berlina i odwiedziłam muzeum 8 marca 2024",
            "Flight from New York to London and stayed in Paris on May 1 2024",
            "Flight from New York to London, visited a museum on May 1 2024",
            "I visited Paris. Add flight from JFK to CDG on May 1 2024",
            "Flight from JFK to CDG on May 1 2024. I stayed three days."
        )) assertNull(FlightCommandReader.parse(text), text)
    }
}
