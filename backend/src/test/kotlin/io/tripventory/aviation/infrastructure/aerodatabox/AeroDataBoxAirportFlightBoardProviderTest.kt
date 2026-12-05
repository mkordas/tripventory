package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.geography.domain.Airport
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.http.MediaType
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent
import org.springframework.test.web.client.response.MockRestResponseCreators.withServerError
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AeroDataBoxAirportFlightBoardProviderTest {
    private val krk = Airport(
        geoEntityId = UUID.randomUUID(),
        iataCode = "KRK",
        icaoCode = "EPKK",
        name = "Kraków Airport",
        cityName = "Kraków",
        countryName = "Poland",
        latitude = 50.0777,
        longitude = 19.7848,
        lifecycleStatus = "ACTIVE",
        timeZoneId = "Europe/Warsaw"
    )

    @Test
    fun `maps Both direction payload, keeps codeshares on display board, excludes codeshares from delay index, and caches 45 seconds`() {
        val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
        val server = MockRestServiceServer.bindTo(builder).build()
        val expectedUrl = "https://api.aerodatabox.com/flights/airports/icao/EPKK/2026-12-05T09%3A00/2026-12-05T21%3A00" +
            "?direction=Both&withLeg=true&withCancelled=true&withCodeshared=true&withCargo=false&withPrivate=false"
        server.expect(ExpectedCount.once(), requestTo(expectedUrl))
            .andRespond(
                withSuccess(
                    """
                    {
                      "departures": [
                        {
                          "number": "LO 3902",
                          "codeshareStatus": "IsOperator",
                          "status": "Delayed",
                          "airline": { "name": "LOT Polish Airlines" },
                          "departure": {
                            "scheduledTime": { "local": "2026-12-05 10:00+01:00" },
                            "revisedTime": { "local": "2026-12-05 10:25+01:00" },
                            "terminal": "T1",
                            "gate": "14"
                          },
                          "arrival": {
                            "airport": { "iata": "WAW", "name": "Warsaw Chopin" }
                          }
                        },
                        {
                          "number": "LH 5712",
                          "codeshareStatus": "IsCodeshared",
                          "status": "Delayed",
                          "airline": { "name": "Lufthansa" },
                          "departure": {
                            "scheduledTime": { "local": "2026-12-05 10:00+01:00" },
                            "revisedTime": { "local": "2026-12-05 10:25+01:00" },
                            "terminal": "T1",
                            "gate": "14"
                          },
                          "arrival": {
                            "airport": { "iata": "WAW", "name": "Warsaw Chopin" }
                          }
                        }
                      ],
                      "arrivals": [
                        {
                          "number": "BA 872",
                          "codeshareStatus": "IsOperator",
                          "status": "Arrived",
                          "airline": { "name": "British Airways" },
                          "departure": {
                            "airport": { "iata": "LHR", "name": "London Heathrow" }
                          },
                          "arrival": {
                            "scheduledTime": { "local": "2026-12-05 11:30+01:00" },
                            "revisedTime": { "local": "2026-12-05 11:30+01:00" },
                            "terminal": "T1"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                    MediaType.APPLICATION_JSON
                )
            )

        val clock = MutableClock(Instant.parse("2026-12-05T10:00:00Z")) // 11:00 Europe/Warsaw
        val provider = AeroDataBoxAirportFlightBoardProvider(builder.build(), clock)

        val board = provider.load(krk)
        assertNotNull(board)
        assertEquals("AERODATABOX", board.sourceCode)
        assertEquals(2, board.departures.size)
        assertFalse(board.departures[0].isCodeshare)
        assertTrue(board.departures[1].isCodeshare)
        assertEquals(25, board.departures[0].delayMinutes)
        assertEquals("WAW", board.departures[0].otherAirportCode)
        assertEquals("T1", board.departures[0].terminal)
        assertEquals("14", board.departures[0].gate)
        assertEquals(1, board.arrivals.size)

        // Operating flights only: LO 3902 (delayed) + BA 872 (arrived on time) = 1 of 2 (50%), not 2 of 3 (66%).
        val delayIndex = board.delayIndex
        assertNotNull(delayIndex)
        assertEquals(2, delayIndex.totalFlights)
        assertEquals(1, delayIndex.disruptedFlights)
        assertEquals(50, delayIndex.disruptedPercentage)
        assertEquals(25, delayIndex.averageDelayMinutes)

        // Within 45s TTL returns cached response without hitting server again.
        clock.advanceSeconds(30)
        assertEquals(board, provider.load(krk))
        server.verify()
    }

    @Test
    fun `returns null on provider errors and returns empty board without delay index on empty responses`() {
        val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
        val server = MockRestServiceServer.bindTo(builder).build()
        val expectedUrl = "https://api.aerodatabox.com/flights/airports/icao/EPKK/2026-12-05T09%3A00/2026-12-05T21%3A00" +
            "?direction=Both&withLeg=true&withCancelled=true&withCodeshared=true&withCargo=false&withPrivate=false"
        server.expect(ExpectedCount.once(), requestTo(expectedUrl)).andRespond(withServerError())
        server.expect(ExpectedCount.once(), requestTo(expectedUrl)).andRespond(withNoContent())

        val clock = MutableClock(Instant.parse("2026-12-05T10:00:00Z"))
        val provider = AeroDataBoxAirportFlightBoardProvider(builder.build(), clock)

        assertNull(provider.load(krk))
        val emptyBoard = provider.load(krk)
        assertNotNull(emptyBoard)
        assertTrue(emptyBoard.departures.isEmpty())
        assertTrue(emptyBoard.arrivals.isEmpty())
        assertNull(emptyBoard.delayIndex)
        server.verify()
    }

    @Test
    fun `flight board provider bean remains disabled by default unless property is enabled`() {
        ApplicationContextRunner()
            .withUserConfiguration(AeroDataBoxConfiguration::class.java, AeroDataBoxAirportFlightBoardConfiguration::class.java)
            .run { context ->
                assertFalse(context.containsBean("aeroDataBoxAirportFlightBoardProvider"))
            }
    }

    private class MutableClock(
        private var current: Instant,
        private val zoneId: ZoneId = ZoneId.of("UTC"),
        private val instantSupplier: (() -> Instant)? = null
    ) : Clock() {
        fun advanceSeconds(seconds: Long) {
            current = current.plusSeconds(seconds)
        }

        override fun getZone(): ZoneId = zoneId
        override fun withZone(zone: ZoneId): Clock = MutableClock(current, zone) { instant() }
        override fun instant(): Instant = instantSupplier?.invoke() ?: current
    }
}
