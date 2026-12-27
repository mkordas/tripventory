package io.tripventory.compose

import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlightCsvExportTest {
    private val flight = SavedFlightOption(
        id = "TEST", flightNumber = "LO123", routeLabel = "", status = "COMPLETED",
        departureZone = "Europe/Warsaw", arrivalZone = "Europe/London",
        originIata = "WAW", destinationIata = "LHR", carrierCode = "LO",
        scheduledDepartureLocal = "2024-01-03T22:30", scheduledArrivalLocal = "2024-01-04T00:15",
        scheduledDepartureInstant = "2024-01-03T21:30:00Z", scheduledArrivalInstant = "2024-01-04T00:15:00Z"
    )

    @Test fun onlyFlownSegmentsAndActualDiversion() {
        val diverted = flight.copy(status = "DIVERTED", actualDestinationIata = "STN",
            actualDepartureLocal = "2024-01-04T00:10", actualDepartureOffset = "+01:00",
            actualArrivalLocal = "2024-01-04T02:11", actualArrivalOffset = "Z")
        val rows = listOf(flight, diverted) + listOf("PLANNED", "CANCELLED", "UNCONFIRMED", "UNKNOWN").map { flight.copy(status = it) }
        assertEquals("Date,Flight number,From,To,Dep time,Arr time,Duration\r\n" +
            "2024-01-03,LO123,WAW,LHR,22:30,00:15,2:45\r\n2024-01-04,LO123,WAW,STN,00:10,02:11,3:01\r\n",
            FlightCsvFormat.FR24.render(rows))
        assertEquals(2, rows.count(FlightCsvFormat.OPEN_FLIGHTS::includes))
        assertTrue(FlightCsvFormat.OPEN_FLIGHTS.render(rows).contains("2024-01-04,WAW,STN,LO123,LO,,3:01,"))
    }


    @Test fun recordedPartialClocksAreNotReplacedByScheduledClocks() {
        val departureOnly = flight.copy(
            actualDepartureLocal = "2024-01-04T00:10", actualDepartureOffset = "+01:00",
        )
        val arrivalOnly = flight.copy(
            actualArrivalLocal = "2024-01-04T02:11", actualArrivalOffset = "Z",
        )
        val csv = FlightCsvFormat.FR24.render(listOf(departureOnly, arrivalOnly))
        assertEquals(
            listOf("2024-01-04,LO123,WAW,LHR,00:10,,", "2024-01-03,LO123,WAW,LHR,,02:11,"),
            csv.trimEnd().lines().drop(1),
        )
        assertTrue(FlightCsvFormat.OPEN_FLIGHTS.render(listOf(departureOnly)).contains("2024-01-04,WAW,LHR,LO123,LO,,,"))
    }

    @Test fun unknownDiversionNeverUsesScheduledArrival() {
        val diverted = flight.copy(status = "DIVERTED")
        assertEquals("2024-01-03,LO123,WAW,,,,",
            FlightCsvFormat.FR24.render(listOf(diverted)).substringAfter("\r\n").trimEnd())
    }

    @Test fun preservesPrecisionAndMissingNumber() {
        val day = flight.copy(dateOnly = true, timePrecision = "DATE_ONLY", scheduledDepartureLocal = "2020-03-01",
            scheduledArrivalLocal = null, flightNumber = "", carrierCode = null)
        val month = day.copy(timePrecision = "MONTH", scheduledDepartureLocal = null, departureSpanStart = "2020-03-01")
        val rows = listOf(day, month, month.copy(timePrecision = "YEAR", departureSpanStart = "2019-01-01"))
        assertEquals("2020-03-01,,WAW,LHR,,,", FlightCsvFormat.FR24.render(rows).substringAfter("\r\n").trimEnd())
        val open = FlightCsvFormat.OPEN_FLIGHTS.render(rows).trimEnd().lines()
        assertEquals(listOf("Date", "2020-03-01", "2020-03", "2019"), open.map { it.substringBefore(',') })
        assertTrue(open.all { it.split(',').size == 15 })
    }

    @Test fun completedFlightIgnoresStaleActualDestination() {
        val completed = flight.copy(status = "COMPLETED", actualDestinationIata = "STN")
        assertEquals(
            "2024-01-03,LO123,WAW,LHR,22:30,00:15,2:45",
            FlightCsvFormat.FR24.render(listOf(completed)).substringAfter("\r\n").trimEnd(),
        )
        assertTrue(FlightCsvFormat.OPEN_FLIGHTS.render(listOf(completed)).contains("2024-01-03,WAW,LHR,LO123,LO,,2:45,"))
    }

    @Test fun protectsSpreadsheetCellsAndQuotesSpecialCharacters() {
        val row = flight.copy(flightNumber = " \t=1+1", actualAircraftRegistration = "EX,\"A\"\nB")
        val csv = FlightCsvFormat.OPEN_FLIGHTS.render(listOf(row))
        assertTrue(csv.contains(",' \t=1+1,"))
        assertTrue(csv.contains("\"EX,\"\"A\"\"\nB\""))

        val cases = listOf(
            "+1+1" to ",'+1+1,",
            "-1+1" to ",'-1+1,",
            "@SUM(A1)" to ",'@SUM(A1),",
            "\tfoo" to ",'\tfoo,",
            "\rbar" to ",\"'\rbar\",",
            "\uFEFF=1+1" to ",'\uFEFF=1+1,",
            "\u00A0=1+1" to ",'\u00A0=1+1,",
        )
        for ((raw, expected) in cases) {
            val rendered = FlightCsvFormat.OPEN_FLIGHTS.render(listOf(flight.copy(flightNumber = raw)))
            assertTrue(rendered.contains(expected), "Expected $expected in $rendered")
        }
    }
}
